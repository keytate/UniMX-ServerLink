import { EventEmitter } from "node:events";
import {
  createHmac,
  randomUUID
} from "node:crypto";
import type {
  KeyValueStore,
  Logger,
  MessageSender,
  OutgoingMessage
} from "@qq-bot/plugin-sdk";
import { SQLiteStore } from "@qq-bot/storage-sqlite";
import { describe, expect, it } from "vitest";
import { parseConfig } from "./config.js";
import {
  BridgeConnection,
  ServerLinkGateway
} from "./gateway.js";
import {
  canonicalJson,
  createEnvelope,
  frameEnvelope,
  parseEnvelope,
  signEnvelope,
  verifyEnvelope
} from "./protocol.js";
import {
  parseV1Snapshot,
  StatsReceiver,
  verifyV1Snapshot,
  type StoredServerStats
} from "./stats-receiver.js";

const GOLDEN_SECRET = Buffer.from(
  "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f",
  "hex"
);

class TestLogger implements Logger {
  public debug(): void {}
  public info(): void {}
  public warn(): void {}
  public error(): void {}
  public child(): Logger {
    return this;
  }
}

class TestStore implements KeyValueStore {
  private readonly values = new Map<string, unknown>();

  public async get<T>(key: string): Promise<T | undefined> {
    return this.values.get(key) as T | undefined;
  }

  public async set<T>(key: string, value: T): Promise<void> {
    this.values.set(key, structuredClone(value));
  }

  public async delete(key: string): Promise<boolean> {
    return this.values.delete(key);
  }

  public async update<T>(
    key: string,
    updater: (current: T | undefined) => T | undefined
  ): Promise<T | undefined> {
    const next = updater(this.values.get(key) as T | undefined);
    if (next === undefined) this.values.delete(key);
    else this.values.set(key, structuredClone(next));
    return next;
  }
}

class FakeTlsSocket extends EventEmitter {
  public destroyed = false;
  public readonly writes: Buffer[] = [];

  public setTimeout(): this {
    return this;
  }

  public write(value: Buffer): boolean {
    this.writes.push(Buffer.from(value));
    return true;
  }

  public destroy(): this {
    if (!this.destroyed) {
      this.destroyed = true;
      this.emit("close");
    }
    return this;
  }

  public end(value?: Buffer): this {
    if (value) this.writes.push(Buffer.from(value));
    this.destroy();
    return this;
  }
}

function decodedWrite(socket: FakeTlsSocket, index: number) {
  const frame = socket.writes[index]!;
  expect(frame.readUInt32BE(0)).toBe(frame.byteLength - 4);
  return parseEnvelope(frame.subarray(4));
}

async function settle(): Promise<void> {
  await new Promise<void>((resolve) => setImmediate(resolve));
  await new Promise<void>((resolve) => setImmediate(resolve));
}

interface TestV1Player {
  uuid: string;
  name: string;
  stats: Record<string, number>;
}

function v1Frame(options: {
  snapshotId?: string;
  timestamp: number;
  nonceByte: number;
  players: TestV1Player[];
  replaceSigningInput?: (value: string) => string;
}): Buffer {
  const unsigned = JSON.stringify({
    protocolVersion: 1,
    type: "snapshot",
    serverId: "atm10-main",
    snapshotId: options.snapshotId ?? randomUUID(),
    timestamp: options.timestamp,
    nonce: Buffer.alloc(16, options.nonceByte).toString("base64"),
    players: options.players
  });
  const signingInput = options.replaceSigningInput
    ? options.replaceSigningInput(unsigned)
    : unsigned;
  const signature = createHmac("sha256", GOLDEN_SECRET)
    .update(signingInput)
    .digest("base64");
  return Buffer.from(
    `${signingInput.slice(0, -1)},"signature":${JSON.stringify(signature)}}`,
    "utf8"
  );
}

function testPlayer(name: string, value: number): TestV1Player {
  return {
    uuid: randomUUID(),
    name,
    stats: {
      playTimeTicks: value,
      deaths: value,
      mobKills: value,
      playerKills: value,
      blocksMined: value,
      blockItemUses: value,
      distanceCentimeters: value
    }
  };
}

describe("protocol v2", () => {
  it("matches the Java golden HMAC vector", () => {
    const envelope = signEnvelope(
      {
        protocolVersion: 2,
        messageId: "018f0000-0000-7000-8000-000000000002",
        type: "chat.qq_to_minecraft",
        serverId: "atm10-main",
        timestamp: 1_785_391_200,
        expiresAt: 1_785_391_260,
        payload: {
          groupId: "123456",
          senderId: "42",
          senderName: "测试者",
          text: "你好 👋"
        }
      },
      GOLDEN_SECRET
    );

    expect(envelope.signature).toBe(
      "uhFAAR6BP6qW/wkgF66Fc3FOpfVqknq71ySxWknEazU="
    );
    expect(verifyEnvelope(envelope, GOLDEN_SECRET)).toBe(true);
  });

  it("sorts by Unicode code points and uses plain number notation", () => {
    expect(canonicalJson({ "\u{10000}": 1e21, "\uffff": 1e-7 })).toBe(
      "{\"￿\":0.0000001,\"𐀀\":1000000000000000000000}"
    );
  });

  it("rejects unknown envelope fields", () => {
    const envelope = createEnvelope(
      "ping",
      "atm10-main",
      {},
      GOLDEN_SECRET
    );
    const body = Buffer.from(
      JSON.stringify({ ...envelope, unexpected: true }),
      "utf8"
    );
    expect(() => parseEnvelope(body)).toThrow(
      "envelope fields do not match protocol v2"
    );
  });
});

describe("Gateway session", () => {
  it("authenticates, bridges both directions and suppresses replays", async () => {
    const config = parseConfig({
      tlsCertPath: "/unused/cert.pem",
      tlsKeyPath: "/unused/key.pem",
      servers: {
        "atm10-main": {
          groupId: "group-stable-id",
          conversationId: "group-openid",
          hmacSecret: GOLDEN_SECRET.toString("base64")
        }
      }
    });
    const sent: OutgoingMessage[] = [];
    const messages = {
      async send(message: OutgoingMessage) {
        sent.push(message);
        return {
          platform: "test",
          scope: message.scope,
          conversationId: message.conversationId,
          id: `sent-${sent.length}`,
          timestamp: new Date()
        };
      }
    } as unknown as MessageSender;
    const logger = new TestLogger();
    const gateway = new ServerLinkGateway(
      config,
      messages,
      new TestStore(),
      logger
    );
    const socket = new FakeTlsSocket();
    const connection = new BridgeConnection(
      socket as never,
      gateway,
      config,
      logger
    );
    connection.start();

    const hello = createEnvelope(
      "session.hello",
      "atm10-main",
      {},
      GOLDEN_SECRET
    );
    socket.emit("data", frameEnvelope(hello, config.maxFrameBytes));
    await settle();

    expect(connection.isReady).toBe(true);
    expect(decodedWrite(socket, 0).type).toBe("session.ready");

    const minecraftChat = createEnvelope(
      "chat.minecraft_to_qq",
      "atm10-main",
      {
        playerUuid: randomUUID(),
        playerName: "Steve",
        text: "你好"
      },
      GOLDEN_SECRET
    );
    const chatFrame = frameEnvelope(minecraftChat, config.maxFrameBytes);
    socket.emit("data", chatFrame);
    await settle();

    expect(sent).toEqual([
      expect.objectContaining({
        conversationId: "group-openid",
        scope: "group",
        content: "服务器消息 - Steve：你好",
        delivery: expect.objectContaining({ type: "active" })
      })
    ]);
    expect(decodedWrite(socket, 1).payload).toMatchObject({
      messageId: minecraftChat.messageId,
      status: "accepted"
    });

    socket.emit("data", chatFrame);
    await settle();
    expect(sent).toHaveLength(1);
    expect(decodedWrite(socket, 2).payload).toMatchObject({
      messageId: minecraftChat.messageId,
      status: "duplicate"
    });

    const binding = gateway.bindingForConversation("group-openid")!;
    const pending = gateway.sendToMinecraft(
      binding,
      "qq-user",
      "测试者",
      "来自 QQ"
    );
    const outbound = decodedWrite(socket, 3);
    expect(outbound.type).toBe("chat.qq_to_minecraft");
    expect(outbound.payload).toEqual({
      groupId: "group-stable-id",
      senderId: "qq-user",
      senderName: "测试者",
      text: "来自 QQ"
    });

    const ack = createEnvelope(
      "ack",
      "atm10-main",
      {
        messageId: outbound.messageId,
        status: "accepted",
        reasonCode: ""
      },
      GOLDEN_SECRET
    );
    socket.emit("data", frameEnvelope(ack, config.maxFrameBytes));
    await expect(pending).resolves.toMatchObject({ status: "accepted" });
    connection.close();
  });
});

describe("protocol v1 statistics receiver", () => {
  it("reconstructs the exact Java v1 signing input", () => {
    const snapshotId = "018f0000-0000-7000-8000-000000000001";
    const unsigned =
      "{\"protocolVersion\":1,\"type\":\"snapshot\",\"serverId\":\"atm10-main\"," +
      "\"snapshotId\":\"018f0000-0000-7000-8000-000000000001\"," +
      "\"timestamp\":1785391200,\"nonce\":\"MDEyMzQ1Njc4OWFiY2RlZg==\"," +
      "\"players\":[{\"uuid\":\"8667ba71-b85a-4004-af54-457a9734eed7\"," +
      "\"name\":\"Steve\",\"stats\":{\"playTimeTicks\":1728000,\"deaths\":5," +
      "\"mobKills\":362,\"playerKills\":2,\"blocksMined\":18293," +
      "\"blockItemUses\":7362,\"distanceCentimeters\":123456}}]}";
    const signature = createHmac("sha256", GOLDEN_SECRET)
      .update(unsigned)
      .digest("base64");
    const frame = Buffer.from(
      `${unsigned.slice(0, -1)},"signature":${JSON.stringify(signature)}}`
    );
    const parsed = parseV1Snapshot(frame, 1000);

    expect(parsed.snapshot.snapshotId).toBe(snapshotId);
    expect(parsed.signingInput.toString("utf8")).toBe(unsigned);
    expect(verifyV1Snapshot(parsed, GOLDEN_SECRET)).toBe(true);
  });

  it("verifies the exact signed-long representation", () => {
    const frame = v1Frame({
      timestamp: Math.floor(Date.now() / 1000),
      nonceByte: 1,
      players: [testPlayer("LongStats", 1)],
      replaceSigningInput: (value) =>
        value.replace(
          "\"playTimeTicks\":1",
          "\"playTimeTicks\":9223372036854775807"
        )
    });
    const parsed = parseV1Snapshot(frame, 1000);

    expect(parsed.snapshot.players[0]?.stats.playTimeTicks).toBe(
      "9223372036854775807"
    );
    expect(verifyV1Snapshot(parsed, GOLDEN_SECRET)).toBe(true);
  });

  it("atomically keeps offline rows and rejects snapshot and nonce replays", async () => {
    const config = parseConfig({
      tlsCertPath: "/unused/cert.pem",
      tlsKeyPath: "/unused/key.pem",
      servers: {
        "atm10-main": {
          groupId: "group-id",
          hmacSecret: GOLDEN_SECRET.toString("base64")
        }
      }
    });
    const store = new SQLiteStore(":memory:");
    const receiver = new StatsReceiver(config, store, new TestLogger());
    const now = Math.floor(Date.now() / 1000);
    const alex = testPlayer("Alex", 10);
    const steve = testPlayer("Steve", 20);
    const firstId = randomUUID();
    const resolveSecret = () => GOLDEN_SECRET;

    await expect(
      receiver.receive(
        v1Frame({
          snapshotId: firstId,
          timestamp: now - 1,
          nonceByte: 2,
          players: [alex]
        }),
        resolveSecret
      )
    ).resolves.toMatchObject({ status: "accepted" });
    await expect(
      receiver.receive(
        v1Frame({
          timestamp: now,
          nonceByte: 3,
          players: [steve]
        }),
        resolveSecret
      )
    ).resolves.toMatchObject({ status: "accepted" });
    await expect(
      receiver.receive(
        v1Frame({
          snapshotId: firstId,
          timestamp: now,
          nonceByte: 4,
          players: [steve]
        }),
        resolveSecret
      )
    ).resolves.toMatchObject({ status: "duplicate" });
    await expect(
      receiver.receive(
        v1Frame({
          timestamp: now,
          nonceByte: 3,
          players: [steve]
        }),
        resolveSecret
      )
    ).resolves.toMatchObject({ status: "duplicate" });

    const stored = await store.get<StoredServerStats>("stats:atm10-main");
    expect(Object.values(stored!.players).map((player) => player.name).sort())
      .toEqual(["Alex", "Steve"]);
    expect(stored!.latestOnlineUuids).toEqual([steve.uuid]);
    store.close();
  });

  it("returns invalid_payload only after authenticating malformed content", async () => {
    const config = parseConfig({
      tlsCertPath: "/unused/cert.pem",
      tlsKeyPath: "/unused/key.pem",
      servers: {
        "atm10-main": {
          groupId: "group-id",
          hmacSecret: GOLDEN_SECRET.toString("base64")
        }
      }
    });
    const receiver = new StatsReceiver(
      config,
      new TestStore(),
      new TestLogger()
    );
    const malformed = v1Frame({
      timestamp: Math.floor(Date.now() / 1000),
      nonceByte: 6,
      players: [testPlayer("InvalidStats", 1)],
      replaceSigningInput: (value) =>
        value.replace("\"deaths\":1", "\"deaths\":-1")
    });

    await expect(
      receiver.receive(malformed, () => GOLDEN_SECRET)
    ).resolves.toMatchObject({ status: "invalid_payload" });
    await expect(
      receiver.receive(malformed, () => Buffer.alloc(32, 9))
    ).resolves.toMatchObject({ status: "unauthorized" });
  });

  it("multiplexes a v1 one-shot upload on the v2 TLS listener", async () => {
    const config = parseConfig({
      tlsCertPath: "/unused/cert.pem",
      tlsKeyPath: "/unused/key.pem",
      servers: {
        "atm10-main": {
          groupId: "group-id",
          hmacSecret: GOLDEN_SECRET.toString("base64")
        }
      }
    });
    const store = new TestStore();
    const messages = {} as MessageSender;
    const logger = new TestLogger();
    const gateway = new ServerLinkGateway(config, messages, store, logger);
    const socket = new FakeTlsSocket();
    const connection = new BridgeConnection(
      socket as never,
      gateway,
      config,
      logger
    );
    connection.start();
    const body = v1Frame({
      timestamp: Math.floor(Date.now() / 1000),
      nonceByte: 5,
      players: [testPlayer("ReceiverTest", 30)]
    });
    const framed = Buffer.alloc(body.byteLength + 4);
    framed.writeUInt32BE(body.byteLength, 0);
    body.copy(framed, 4);
    socket.emit("data", framed);
    await settle();

    expect(socket.destroyed).toBe(true);
    const ackFrame = socket.writes[0]!;
    const ack = JSON.parse(ackFrame.subarray(4).toString("utf8")) as {
      status: string;
    };
    expect(ack.status).toBe("accepted");
    await expect(gateway.getStats("atm10-main")).resolves.toMatchObject({
      latestOnlineUuids: expect.any(Array)
    });
  });
});
