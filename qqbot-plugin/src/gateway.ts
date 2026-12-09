import { readFile } from "node:fs/promises";
import { createServer, type Server, type TLSSocket } from "node:tls";
import type {
  KeyValueStore,
  Logger,
  MessageSender
} from "@qq-bot/plugin-sdk";
import {
  formatMessage,
  sanitizeText,
  type ServerLinkPluginConfig
} from "./config.js";
import {
  createEnvelope,
  frameEnvelope,
  parseAck,
  parseEnvelope,
  ProtocolError,
  verifyEnvelope,
  type AckPayload,
  type AckStatus,
  type Envelope
} from "./protocol.js";
import {
  frameV1Ack,
  StatsReceiver,
  type StoredServerStats
} from "./stats-receiver.js";

interface PendingAck {
  resolve: (ack: AckPayload) => void;
  reject: (error: Error) => void;
  timer: NodeJS.Timeout;
}

interface RuntimeServerBinding {
  serverId: string;
  groupId: string;
  conversationId: string;
  secret: Buffer;
  minecraftToQqFormat: string;
}

export class GatewayUnavailableError extends Error {
  public constructor(message: string) {
    super(message);
    this.name = "GatewayUnavailableError";
  }
}

function safeErrorName(error: unknown): string {
  return error instanceof Error ? error.name : "UnknownError";
}

function safeTlsError(error: unknown): {
  error: string;
  code?: string;
  reason?: string;
} {
  const details: { error: string; code?: string; reason?: string } = {
    error: safeErrorName(error)
  };
  if (typeof error !== "object" || error === null) return details;
  for (const field of ["code", "reason"] as const) {
    const value = Reflect.get(error, field);
    if (
      typeof value === "string" &&
      value.length > 0 &&
      value.length <= 160 &&
      /^[A-Za-z0-9 _.:/-]+$/u.test(value)
    ) {
      details[field] = value;
    }
  }
  return details;
}

function exactFields(
  value: Record<string, unknown>,
  fields: readonly string[]
): boolean {
  const keys = Object.keys(value);
  return keys.length === fields.length &&
    keys.every((key) => fields.includes(key));
}

export class ServerLinkGateway {
  private server: Server | undefined;
  private readonly connections = new Set<BridgeConnection>();
  private readonly ready = new Map<string, BridgeConnection>();
  private readonly replay = new Map<string, number>();
  private readonly bindings = new Map<string, RuntimeServerBinding>();
  private readonly statsReceiver: StatsReceiver;

  public constructor(
    private readonly config: ServerLinkPluginConfig,
    private readonly messages: MessageSender,
    store: KeyValueStore,
    private readonly logger: Logger
  ) {
    this.statsReceiver = new StatsReceiver(config, store, logger);
    for (const binding of Object.values(config.servers)) {
      this.bindings.set(binding.serverId, {
        serverId: binding.serverId,
        groupId: binding.groupId,
        conversationId: binding.conversationId,
        minecraftToQqFormat: binding.minecraftToQqFormat,
        secret: Buffer.from(binding.hmacSecret, "base64")
      });
    }
  }

  public async start(): Promise<void> {
    if (this.server) return;
    const [cert, key] = await Promise.all([
      readFile(this.config.tlsCertPath),
      readFile(this.config.tlsKeyPath)
    ]);
    const server = createServer(
      {
        cert,
        key,
        minVersion: "TLSv1.2",
        // Node 24/OpenSSL 3.5 may prefer post-quantum-only defaults that
        // predate Java 21 support. Keep standard forward-secret groups
        // available because Minecraft 1.21.1 runs on Java 21.
        ecdhCurve: "X25519MLKEM768:X25519:P-256:P-384",
        requestCert: false
      },
      (socket) => this.accept(socket)
    );
    server.on("tlsClientError", (error) => {
      this.logger.warn(
        safeTlsError(error),
        "ServerLink TLS client rejected"
      );
    });
    await new Promise<void>((resolve, reject) => {
      const onError = (error: Error) => {
        server.off("listening", onListening);
        reject(error);
      };
      const onListening = () => {
        server.off("error", onError);
        resolve();
      };
      server.once("error", onError);
      server.once("listening", onListening);
      server.listen(this.config.listenPort, this.config.listenHost);
    });
    server.on("error", (error) => {
      this.logger.error(
        { error: safeErrorName(error) },
        "ServerLink Gateway listener failed"
      );
    });
    this.server = server;
    this.logger.info(
      {
        host: this.config.listenHost,
        port: this.config.listenPort,
        bindings: this.bindings.size
      },
      "ServerLink Gateway listening"
    );
  }

  public async stop(): Promise<void> {
    const server = this.server;
    this.server = undefined;
    for (const connection of [...this.connections]) {
      connection.close();
    }
    this.connections.clear();
    this.ready.clear();
    if (!server) return;
    await new Promise<void>((resolve, reject) => {
      server.close((error) => {
        if (error) reject(error);
        else resolve();
      });
    });
  }

  public status(serverId: string): "ready" | "offline" {
    return this.ready.get(serverId)?.isReady ? "ready" : "offline";
  }

  public bindingForConversation(
    conversationId: string
  ): RuntimeServerBinding | undefined {
    return [...this.bindings.values()].find(
      (binding) => binding.conversationId === conversationId
    );
  }

  public bindingForServer(
    serverId: string
  ): RuntimeServerBinding | undefined {
    return this.bindings.get(serverId);
  }

  public async sendToMinecraft(
    binding: RuntimeServerBinding,
    senderId: string,
    senderName: string,
    text: string
  ): Promise<AckPayload> {
    const connection = this.ready.get(binding.serverId);
    if (!connection?.isReady) {
      throw new GatewayUnavailableError("Minecraft server is not connected");
    }
    return connection.sendChat(senderId, senderName, text);
  }

  public markReady(
    connection: BridgeConnection,
    binding: RuntimeServerBinding
  ): void {
    const previous = this.ready.get(binding.serverId);
    if (previous && previous !== connection) {
      previous.close();
    }
    this.ready.set(binding.serverId, connection);
  }

  public disconnected(connection: BridgeConnection): void {
    this.connections.delete(connection);
    if (
      connection.binding &&
      this.ready.get(connection.binding.serverId) === connection
    ) {
      this.ready.delete(connection.binding.serverId);
      this.logger.info(
        { serverId: connection.binding.serverId },
        "ServerLink server disconnected"
      );
    }
  }

  public claim(serverId: string, messageId: string, expiresAt: number): boolean {
    const now = Math.floor(Date.now() / 1000);
    for (const [key, expiry] of this.replay) {
      if (expiry < now) this.replay.delete(key);
    }
    const key = `${serverId}\u0000${messageId}`;
    if (this.replay.has(key)) return false;
    if (this.replay.size >= 4096) {
      this.replay.delete(this.replay.keys().next().value as string);
    }
    this.replay.set(key, expiresAt);
    return true;
  }

  public release(serverId: string, messageId: string): void {
    this.replay.delete(`${serverId}\u0000${messageId}`);
  }

  public async deliverToQq(
    binding: RuntimeServerBinding,
    envelope: Envelope
  ): Promise<void> {
    const payload = envelope.payload;
    if (
      !exactFields(payload, ["playerUuid", "playerName", "text"]) ||
      typeof payload.playerUuid !== "string" ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/iu.test(
        payload.playerUuid
      )
    ) {
      throw new ProtocolError("invalid Minecraft chat payload");
    }
    const playerName = sanitizeText(
      payload.playerName,
      "playerName",
      64,
      256
    );
    const text = sanitizeText(
      payload.text,
      "text",
      this.config.maxCodePoints,
      this.config.maxTextBytes
    );
    await this.messages.send({
      conversationId: binding.conversationId,
      scope: "group",
      content: formatMessage(
        binding.minecraftToQqFormat,
        playerName,
        text
      ),
      delivery: {
        type: "active",
        idempotencyKey: `serverlink:${envelope.messageId}`
      }
    });
  }

  public async receiveV1(frame: Buffer): Promise<Buffer | undefined> {
    const ack = await this.statsReceiver.receive(
      frame,
      (serverId) => this.bindings.get(serverId)?.secret
    );
    return ack
      ? frameV1Ack(ack, this.config.maxFrameBytes)
      : undefined;
  }

  public getStats(
    serverId: string
  ): Promise<StoredServerStats | undefined> {
    return this.statsReceiver.get(serverId);
  }

  private accept(socket: TLSSocket): void {
    if (this.connections.size >= this.config.maxConnections) {
      socket.destroy();
      return;
    }
    const connection = new BridgeConnection(
      socket,
      this,
      this.config,
      this.logger.child({ component: "serverlink-connection" })
    );
    this.connections.add(connection);
    connection.start();
  }
}

export class BridgeConnection {
  public binding: RuntimeServerBinding | undefined;
  private buffer = Buffer.alloc(0);
  private processing = Promise.resolve();
  private queuedFrames = 0;
  private closed = false;
  private ready = false;
  private protocolVersion: 1 | 2 | undefined;
  private readonly pendingAcks = new Map<string, PendingAck>();

  public constructor(
    private readonly socket: TLSSocket,
    private readonly gateway: ServerLinkGateway,
    private readonly config: ServerLinkPluginConfig,
    private readonly logger: Logger
  ) {}

  public get isReady(): boolean {
    return this.ready && !this.closed;
  }

  public start(): void {
    this.socket.setTimeout(this.config.idleTimeoutSeconds * 1000);
    this.socket.on("timeout", () => this.close());
    this.socket.on("data", (chunk: Buffer) => this.receive(chunk));
    this.socket.once("close", () => this.onClosed());
    this.socket.once("error", (error) => {
      this.logger.warn(
        { error: safeErrorName(error) },
        "ServerLink connection closed after socket error"
      );
    });
  }

  public close(): void {
    if (this.closed) return;
    this.closed = true;
    this.socket.destroy();
    this.onClosed();
  }

  public async sendChat(
    senderId: string,
    senderName: string,
    text: string
  ): Promise<AckPayload> {
    const binding = this.binding;
    if (!binding || !this.isReady) {
      throw new GatewayUnavailableError("Minecraft server is not connected");
    }
    if (this.pendingAcks.size >= this.config.maxQueuedFrames) {
      throw new GatewayUnavailableError("outbound queue is full");
    }
    const envelope = createEnvelope(
      "chat.qq_to_minecraft",
      binding.serverId,
      {
        groupId: binding.groupId,
        senderId,
        senderName,
        text
      },
      binding.secret
    );
    const ack = new Promise<AckPayload>((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pendingAcks.delete(envelope.messageId);
        reject(new GatewayUnavailableError("Minecraft ACK timed out"));
      }, this.config.ackTimeoutSeconds * 1000);
      this.pendingAcks.set(envelope.messageId, { resolve, reject, timer });
    });
    try {
      this.write(envelope);
    } catch (error) {
      const pending = this.pendingAcks.get(envelope.messageId);
      if (pending) {
        clearTimeout(pending.timer);
        this.pendingAcks.delete(envelope.messageId);
        pending.reject(
          error instanceof Error ? error : new Error("socket write failed")
        );
      }
    }
    return ack;
  }

  private receive(chunk: Buffer): void {
    if (this.closed) return;
    this.buffer = Buffer.concat([this.buffer, chunk]);
    while (this.buffer.byteLength >= 4) {
      const length = this.buffer.readUInt32BE(0);
      if (length > this.config.maxFrameBytes) {
        this.close();
        return;
      }
      if (this.buffer.byteLength < length + 4) break;
      const frame = this.buffer.subarray(4, length + 4);
      this.buffer = this.buffer.subarray(length + 4);
      if (this.queuedFrames >= this.config.maxQueuedFrames) {
        this.close();
        return;
      }
      this.queuedFrames += 1;
      this.processing = this.processing
        .then(() => this.handleFrame(frame))
        .catch((error: unknown) => {
          this.logger.warn(
            { error: safeErrorName(error) },
            "ServerLink protocol frame rejected"
          );
          this.close();
        })
        .finally(() => {
          this.queuedFrames -= 1;
        });
    }
  }

  private async handleFrame(frame: Buffer): Promise<void> {
    if (this.protocolVersion === undefined) {
      let version: unknown;
      try {
        const preview = JSON.parse(
          new TextDecoder("utf-8", { fatal: true }).decode(frame)
        ) as unknown;
        version =
          typeof preview === "object" && preview !== null
            ? Reflect.get(preview, "protocolVersion")
            : undefined;
      } catch {
        throw new ProtocolError("unable to identify protocol version");
      }
      if (version === 1) {
        this.protocolVersion = 1;
        const response = await this.gateway.receiveV1(frame);
        if (response) this.socket.end(response);
        else this.close();
        return;
      }
      if (version !== 2) {
        throw new ProtocolError("unsupported protocol version");
      }
      this.protocolVersion = 2;
    } else if (this.protocolVersion === 1) {
      throw new ProtocolError("v1 connection accepts exactly one request");
    }
    const envelope = parseEnvelope(frame);
    const binding = this.gateway.bindingForServer(envelope.serverId);
    if (!binding || !verifyEnvelope(envelope, binding.secret)) {
      throw new ProtocolError("server authentication failed");
    }
    const now = Math.floor(Date.now() / 1000);
    if (envelope.timestamp > now + 30) {
      this.writeAck(binding, envelope.messageId, "rejected", "future_timestamp");
      return;
    }
    if (envelope.expiresAt < now) {
      this.writeAck(binding, envelope.messageId, "expired", "expired");
      return;
    }

    if (!this.ready) {
      if (envelope.type !== "session.hello") {
        throw new ProtocolError("session.hello required");
      }
      if (Object.keys(envelope.payload).length !== 0) {
        throw new ProtocolError("session.hello payload must be empty");
      }
      this.binding = binding;
      this.ready = true;
      this.gateway.markReady(this, binding);
      this.write(createEnvelope("session.ready", binding.serverId, {}, binding.secret));
      this.logger.info(
        { serverId: binding.serverId },
        "ServerLink server authenticated"
      );
      return;
    }
    if (this.binding?.serverId !== binding.serverId) {
      throw new ProtocolError("serverId changed during session");
    }

    switch (envelope.type) {
      case "ping":
        if (Object.keys(envelope.payload).length !== 0) {
          throw new ProtocolError("ping payload must be empty");
        }
        this.write(createEnvelope("pong", binding.serverId, {}, binding.secret));
        return;
      case "pong":
        if (Object.keys(envelope.payload).length !== 0) {
          throw new ProtocolError("pong payload must be empty");
        }
        return;
      case "error":
        return;
      case "ack": {
        const ack = parseAck(envelope.payload);
        const pending = this.pendingAcks.get(ack.messageId);
        if (pending) {
          clearTimeout(pending.timer);
          this.pendingAcks.delete(ack.messageId);
          pending.resolve(ack);
        }
        return;
      }
      case "chat.minecraft_to_qq":
        await this.handleMinecraftChat(binding, envelope);
        return;
      default:
        this.writeAck(
          binding,
          envelope.messageId,
          "rejected",
          "direction_not_allowed"
        );
    }
  }

  private async handleMinecraftChat(
    binding: RuntimeServerBinding,
    envelope: Envelope
  ): Promise<void> {
    if (!this.gateway.claim(binding.serverId, envelope.messageId, envelope.expiresAt)) {
      this.writeAck(binding, envelope.messageId, "duplicate", "duplicate");
      return;
    }
    try {
      await this.gateway.deliverToQq(binding, envelope);
      this.writeAck(binding, envelope.messageId, "accepted", "");
    } catch (error) {
      const protocolFailure = error instanceof ProtocolError ||
        (error instanceof Error &&
          /^(playerName|text) /u.test(error.message));
      const retryableFlag =
        typeof error === "object" &&
        error !== null
          ? Reflect.get(error, "retryable")
          : undefined;
      const status: AckStatus =
        protocolFailure || retryableFlag === false
          ? "rejected"
          : "server_error";
      const reason = protocolFailure
        ? "invalid_payload"
        : retryableFlag === false
          ? "qq_delivery_rejected"
          : "qq_delivery_failed";
      if (status === "server_error") {
        this.gateway.release(binding.serverId, envelope.messageId);
      }
      this.writeAck(binding, envelope.messageId, status, reason);
    }
  }

  private writeAck(
    binding: RuntimeServerBinding,
    messageId: string,
    status: AckStatus,
    reasonCode: string
  ): void {
    this.write(
      createEnvelope(
        "ack",
        binding.serverId,
        { messageId, status, reasonCode },
        binding.secret
      )
    );
  }

  private write(envelope: Envelope): void {
    if (this.closed || this.socket.destroyed) {
      throw new GatewayUnavailableError("connection is closed");
    }
    this.socket.write(frameEnvelope(envelope, this.config.maxFrameBytes));
  }

  private onClosed(): void {
    if (!this.closed) this.closed = true;
    this.ready = false;
    for (const pending of this.pendingAcks.values()) {
      clearTimeout(pending.timer);
      pending.reject(
        new GatewayUnavailableError("Minecraft connection was closed")
      );
    }
    this.pendingAcks.clear();
    this.gateway.disconnected(this);
  }
}
