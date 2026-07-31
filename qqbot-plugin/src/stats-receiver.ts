import {
  createHmac,
  timingSafeEqual
} from "node:crypto";
import type {
  KeyValueStore,
  Logger
} from "@qq-bot/plugin-sdk";
import type { ServerLinkPluginConfig } from "./config.js";
import { ProtocolError } from "./protocol.js";

const UUID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/iu;
const SHA256_BASE64 = /^(?:[A-Za-z0-9+/]{4}){10}[A-Za-z0-9+/]{3}=$/u;
const NON_NEGATIVE_LONG = /^(?:0|[1-9]\d{0,18})$/u;
const LONG_MAX = 9_223_372_036_854_775_807n;
const STAT_FIELDS = [
  "playTimeTicks",
  "deaths",
  "mobKills",
  "playerKills",
  "blocksMined",
  "blockItemUses",
  "distanceCentimeters"
] as const;

export type PlayerStatName = (typeof STAT_FIELDS)[number];
export type StoredPlayerStats = Record<PlayerStatName, string>;

export interface V1PlayerSnapshot {
  uuid: string;
  name: string;
  stats: StoredPlayerStats;
}

export interface V1Snapshot {
  serverId: string;
  snapshotId: string;
  timestamp: number;
  nonce: string;
  players: V1PlayerSnapshot[];
  signature: string;
}

export type V1AckStatus =
  | "accepted"
  | "duplicate"
  | "stale"
  | "unauthorized"
  | "invalid_payload"
  | "server_error";

export interface V1Ack {
  protocolVersion: 1;
  type: "ack";
  snapshotId: string;
  status: V1AckStatus;
  message: string;
}

export interface StoredPlayer {
  uuid: string;
  name: string;
  stats: StoredPlayerStats;
  updatedAt: number;
}

interface ReplayEntry {
  value: string;
  expiresAt: number;
}

export interface StoredServerStats {
  schemaVersion: 1;
  serverId: string;
  latestSnapshotId: string;
  latestSnapshotTimestamp: number;
  latestOnlineUuids: string[];
  players: Record<string, StoredPlayer>;
  snapshotReplay: ReplayEntry[];
  nonceReplay: ReplayEntry[];
}

interface ParsedV1Snapshot {
  snapshot: V1Snapshot;
  signingInput: Buffer;
}

interface RecoveredV1Authentication {
  serverId: string;
  snapshotId: string;
  signature: string;
  signingInput: Buffer;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function quoteJsonNumbers(source: string): string {
  let result = "";
  let inString = false;
  let escaped = false;
  for (let index = 0; index < source.length; index += 1) {
    const character = source[index]!;
    if (inString) {
      result += character;
      if (escaped) escaped = false;
      else if (character === "\\") escaped = true;
      else if (character === "\"") inString = false;
      continue;
    }
    if (character === "\"") {
      inString = true;
      result += character;
      continue;
    }
    if (character === "-" || /[0-9]/u.test(character)) {
      const match =
        /^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?/u.exec(
          source.slice(index)
        );
      if (!match) throw new ProtocolError("invalid JSON number");
      result += JSON.stringify(match[0]);
      index += match[0].length - 1;
      continue;
    }
    result += character;
  }
  return result;
}

function requiredString(
  value: Record<string, unknown>,
  field: string
): string {
  const result = value[field];
  if (typeof result !== "string") {
    throw new ProtocolError(`${field} must be a string`);
  }
  return result;
}

function requiredIntegerText(
  value: Record<string, unknown>,
  field: string
): string {
  const result = requiredString(value, field);
  if (!/^-?(?:0|[1-9]\d*)$/u.test(result)) {
    throw new ProtocolError(`${field} must be an integer`);
  }
  return result;
}

function parseStats(value: unknown): StoredPlayerStats {
  if (!isRecord(value)) {
    throw new ProtocolError("player stats must be an object");
  }
  const result = {} as StoredPlayerStats;
  for (const field of STAT_FIELDS) {
    const text = requiredIntegerText(value, field);
    if (!NON_NEGATIVE_LONG.test(text) || BigInt(text) > LONG_MAX) {
      throw new ProtocolError(`${field} must be a non-negative signed long`);
    }
    result[field] = text;
  }
  return result;
}

function signingJson(snapshot: V1Snapshot): string {
  const players = snapshot.players.map((player) => {
    const stats = STAT_FIELDS.map(
      (field) => `${JSON.stringify(field)}:${player.stats[field]}`
    ).join(",");
    return `{"uuid":${JSON.stringify(player.uuid)},"name":${JSON.stringify(
      player.name
    )},"stats":{${stats}}}`;
  }).join(",");
  return `{"protocolVersion":1,"type":"snapshot","serverId":${JSON.stringify(
    snapshot.serverId
  )},"snapshotId":${JSON.stringify(
    snapshot.snapshotId
  )},"timestamp":${String(snapshot.timestamp)},"nonce":${JSON.stringify(
    snapshot.nonce
  )},"players":[${players}]}`;
}

export function parseV1Snapshot(
  frame: Buffer,
  maxPlayers: number
): ParsedV1Snapshot {
  let source: string;
  let parsed: unknown;
  try {
    source = new TextDecoder("utf-8", { fatal: true }).decode(frame);
    parsed = JSON.parse(quoteJsonNumbers(source)) as unknown;
  } catch {
    throw new ProtocolError("v1 frame must contain valid UTF-8 JSON");
  }
  if (!isRecord(parsed)) {
    throw new ProtocolError("v1 snapshot must be an object");
  }
  if (
    requiredIntegerText(parsed, "protocolVersion") !== "1" ||
    requiredString(parsed, "type") !== "snapshot"
  ) {
    throw new ProtocolError("unsupported v1 message");
  }
  const serverId = requiredString(parsed, "serverId");
  const snapshotId = requiredString(parsed, "snapshotId");
  const timestampText = requiredIntegerText(parsed, "timestamp");
  const nonce = requiredString(parsed, "nonce");
  const signature = requiredString(parsed, "signature");
  if (serverId.trim().length === 0 || serverId.length > 128) {
    throw new ProtocolError("invalid serverId");
  }
  if (!UUID.test(snapshotId)) {
    throw new ProtocolError("snapshotId must be a UUID");
  }
  const timestampBigInt = BigInt(timestampText);
  if (
    timestampBigInt <= 0 ||
    timestampBigInt > BigInt(Number.MAX_SAFE_INTEGER)
  ) {
    throw new ProtocolError("invalid timestamp");
  }
  if (
    !/^(?:[A-Za-z0-9+/]{4}){5}[A-Za-z0-9+/]{2}==$/u.test(nonce) ||
    Buffer.from(nonce, "base64").byteLength !== 16
  ) {
    throw new ProtocolError("nonce must contain 128 base64-encoded bits");
  }
  if (!SHA256_BASE64.test(signature)) {
    throw new ProtocolError("invalid signature");
  }
  if (!Array.isArray(parsed.players) || parsed.players.length > maxPlayers) {
    throw new ProtocolError("invalid player list");
  }
  const seen = new Set<string>();
  const players = parsed.players.map((rawPlayer) => {
    if (!isRecord(rawPlayer)) {
      throw new ProtocolError("player must be an object");
    }
    const uuid = requiredString(rawPlayer, "uuid").toLowerCase();
    const name = requiredString(rawPlayer, "name");
    if (!UUID.test(uuid) || seen.has(uuid)) {
      throw new ProtocolError("invalid or duplicate player UUID");
    }
    if (name.trim().length === 0 || name.length > 64) {
      throw new ProtocolError("invalid player name");
    }
    seen.add(uuid);
    return { uuid, name, stats: parseStats(rawPlayer.stats) };
  });
  const snapshot: V1Snapshot = {
    serverId,
    snapshotId: snapshotId.toLowerCase(),
    timestamp: Number(timestampBigInt),
    nonce,
    players,
    signature
  };
  return {
    snapshot,
    signingInput: Buffer.from(signingJson(snapshot), "utf8")
  };
}

export function verifyV1Snapshot(
  parsed: ParsedV1Snapshot,
  secret: Buffer
): boolean {
  const expected = createHmac("sha256", secret)
    .update(parsed.signingInput)
    .digest();
  const supplied = Buffer.from(parsed.snapshot.signature, "base64");
  return supplied.byteLength === expected.byteLength &&
    timingSafeEqual(supplied, expected);
}

function recoverV1Authentication(
  frame: Buffer
): RecoveredV1Authentication | undefined {
  try {
    const source = new TextDecoder("utf-8", { fatal: true }).decode(frame);
    const parsed = JSON.parse(source) as unknown;
    if (!isRecord(parsed)) return undefined;
    const serverId = parsed.serverId;
    const snapshotId = parsed.snapshotId;
    const signature = parsed.signature;
    if (
      typeof serverId !== "string" ||
      typeof snapshotId !== "string" ||
      !UUID.test(snapshotId) ||
      typeof signature !== "string" ||
      !SHA256_BASE64.test(signature)
    ) {
      return undefined;
    }
    const suffix = `,"signature":${JSON.stringify(signature)}}`;
    if (!source.endsWith(suffix)) return undefined;
    return {
      serverId,
      snapshotId: snapshotId.toLowerCase(),
      signature,
      signingInput: Buffer.from(
        `${source.slice(0, -suffix.length)}}`,
        "utf8"
      )
    };
  } catch {
    return undefined;
  }
}

function verifyRecoveredV1(
  recovered: RecoveredV1Authentication,
  secret: Buffer
): boolean {
  const expected = createHmac("sha256", secret)
    .update(recovered.signingInput)
    .digest();
  const supplied = Buffer.from(recovered.signature, "base64");
  return supplied.byteLength === expected.byteLength &&
    timingSafeEqual(supplied, expected);
}

export function frameV1Ack(ack: V1Ack, maxFrameBytes: number): Buffer {
  const body = Buffer.from(JSON.stringify(ack), "utf8");
  if (body.byteLength > maxFrameBytes) {
    throw new ProtocolError("v1 ACK exceeds configured frame limit");
  }
  const frame = Buffer.allocUnsafe(body.byteLength + 4);
  frame.writeUInt32BE(body.byteLength, 0);
  body.copy(frame, 4);
  return frame;
}

function ack(
  snapshotId: string,
  status: V1AckStatus,
  message = ""
): V1Ack {
  return {
    protocolVersion: 1,
    type: "ack",
    snapshotId,
    status,
    message
  };
}

function pruneReplay(
  entries: ReplayEntry[],
  now: number,
  maxEntries: number
): ReplayEntry[] {
  return entries
    .filter((entry) => entry.expiresAt >= now)
    .slice(-(maxEntries - 1));
}

export class StatsReceiver {
  public constructor(
    private readonly config: ServerLinkPluginConfig,
    private readonly store: KeyValueStore,
    private readonly logger: Logger
  ) {}

  public async receive(
    frame: Buffer,
    resolveSecret: (serverId: string) => Buffer | undefined
  ): Promise<V1Ack | undefined> {
    let parsed: ParsedV1Snapshot;
    try {
      parsed = parseV1Snapshot(frame, this.config.maxPlayersPerSnapshot);
    } catch (error) {
      this.logger.warn(
        { error: error instanceof Error ? error.name : "UnknownError" },
        "invalid v1 statistics snapshot"
      );
      const recovered = recoverV1Authentication(frame);
      if (!recovered) return undefined;
      const secret = resolveSecret(recovered.serverId);
      return secret && verifyRecoveredV1(recovered, secret)
        ? ack(recovered.snapshotId, "invalid_payload")
        : ack(recovered.snapshotId, "unauthorized");
    }
    const { snapshot } = parsed;
    const secret = resolveSecret(snapshot.serverId);
    if (!secret || !verifyV1Snapshot(parsed, secret)) {
      return ack(snapshot.snapshotId, "unauthorized");
    }
    const now = Math.floor(Date.now() / 1000);
    if (Math.abs(snapshot.timestamp - now) > 300) {
      return ack(snapshot.snapshotId, "stale");
    }

    let status: V1AckStatus = "server_error";
    try {
      await this.store.update<StoredServerStats>(
        `stats:${snapshot.serverId}`,
        (current) => {
          const snapshotReplay = pruneReplay(
            current?.snapshotReplay ?? [],
            now,
            this.config.maxReplayEntries
          );
          const nonceReplay = pruneReplay(
            current?.nonceReplay ?? [],
            now,
            this.config.maxReplayEntries
          );
          if (
            snapshotReplay.some(
              (entry) => entry.value === snapshot.snapshotId
            ) ||
            nonceReplay.some((entry) => entry.value === snapshot.nonce)
          ) {
            status = "duplicate";
            return current;
          }
          const expiresAt = now + this.config.statsReplayRetentionSeconds;
          snapshotReplay.push({ value: snapshot.snapshotId, expiresAt });
          nonceReplay.push({ value: snapshot.nonce, expiresAt });
          if (
            current &&
            snapshot.timestamp <= current.latestSnapshotTimestamp
          ) {
            status = "stale";
            return {
              ...current,
              snapshotReplay,
              nonceReplay
            };
          }
          const players = { ...(current?.players ?? {}) };
          for (const player of snapshot.players) {
            const stored = players[player.uuid];
            if (!stored || snapshot.timestamp > stored.updatedAt) {
              players[player.uuid] = {
                ...player,
                updatedAt: snapshot.timestamp
              };
            }
          }
          status = "accepted";
          return {
            schemaVersion: 1,
            serverId: snapshot.serverId,
            latestSnapshotId: snapshot.snapshotId,
            latestSnapshotTimestamp: snapshot.timestamp,
            latestOnlineUuids: snapshot.players.map((player) => player.uuid),
            players,
            snapshotReplay,
            nonceReplay
          };
        }
      );
      return ack(snapshot.snapshotId, status);
    } catch (error) {
      this.logger.error(
        {
          serverId: snapshot.serverId,
          error: error instanceof Error ? error.name : "UnknownError"
        },
        "v1 statistics snapshot persistence failed"
      );
      return ack(snapshot.snapshotId, "server_error");
    }
  }

  public get(serverId: string): Promise<StoredServerStats | undefined> {
    return this.store.get<StoredServerStats>(`stats:${serverId}`);
  }
}
