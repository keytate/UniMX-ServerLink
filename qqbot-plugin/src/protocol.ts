import {
  createHmac,
  randomUUID,
  timingSafeEqual
} from "node:crypto";

export const PROTOCOL_VERSION = 2;

export const MESSAGE_TYPES = [
  "session.hello",
  "session.ready",
  "ping",
  "pong",
  "chat.qq_to_minecraft",
  "chat.minecraft_to_qq",
  "ack",
  "error"
] as const;

export type MessageType = (typeof MESSAGE_TYPES)[number];

export const ACK_STATUSES = [
  "accepted",
  "duplicate",
  "expired",
  "rejected",
  "busy",
  "server_error"
] as const;

export type AckStatus = (typeof ACK_STATUSES)[number];

export interface Envelope {
  protocolVersion: 2;
  messageId: string;
  type: MessageType;
  serverId: string;
  timestamp: number;
  expiresAt: number;
  payload: Record<string, unknown>;
  signature: string;
}

export interface AckPayload {
  messageId: string;
  status: AckStatus;
  reasonCode: string;
}

const ENVELOPE_FIELDS = new Set([
  "protocolVersion",
  "messageId",
  "type",
  "serverId",
  "timestamp",
  "expiresAt",
  "payload",
  "signature"
]);
const UUID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/iu;
const BASE64 = /^(?:[A-Za-z0-9+/]{4}){10}[A-Za-z0-9+/]{3}=$/u;

export class ProtocolError extends Error {
  public constructor(message: string) {
    super(message);
    this.name = "ProtocolError";
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function compareCodePoints(left: string, right: string): number {
  const a = Array.from(left, (character) => character.codePointAt(0)!);
  const b = Array.from(right, (character) => character.codePointAt(0)!);
  const length = Math.min(a.length, b.length);
  for (let index = 0; index < length; index += 1) {
    const difference = a[index]! - b[index]!;
    if (difference !== 0) return difference;
  }
  return a.length - b.length;
}

function plainNumber(value: number): string {
  if (Object.is(value, -0)) return "0";
  const source = String(value);
  if (!/[eE]/u.test(source)) return source;
  const [coefficient = "", exponentText = "0"] = source.split(/[eE]/u);
  const negative = coefficient.startsWith("-");
  const unsigned = negative ? coefficient.slice(1) : coefficient;
  const dot = unsigned.indexOf(".");
  const digits = unsigned.replace(".", "");
  const decimalIndex =
    (dot === -1 ? unsigned.length : dot) + Number(exponentText);
  let result: string;
  if (decimalIndex <= 0) {
    result = `0.${"0".repeat(-decimalIndex)}${digits}`;
  } else if (decimalIndex >= digits.length) {
    result = `${digits}${"0".repeat(decimalIndex - digits.length)}`;
  } else {
    result = `${digits.slice(0, decimalIndex)}.${digits.slice(decimalIndex)}`;
  }
  return negative ? `-${result}` : result;
}

export function canonicalJson(value: unknown): string {
  if (value === null) return "null";
  if (typeof value === "string") return JSON.stringify(value);
  if (typeof value === "boolean") return value ? "true" : "false";
  if (typeof value === "number") {
    if (!Number.isFinite(value)) {
      throw new ProtocolError("non-finite numbers are not allowed");
    }
    return plainNumber(value);
  }
  if (Array.isArray(value)) {
    return `[${value.map((item) => canonicalJson(item)).join(",")}]`;
  }
  if (isRecord(value)) {
    return `{${Object.keys(value)
      .sort(compareCodePoints)
      .map((key) => `${JSON.stringify(key)}:${canonicalJson(value[key])}`)
      .join(",")}}`;
  }
  throw new ProtocolError(`unsupported JSON value: ${typeof value}`);
}

function unsigned(envelope: Envelope): Omit<Envelope, "signature"> {
  const {
    protocolVersion,
    messageId,
    type,
    serverId,
    timestamp,
    expiresAt,
    payload
  } = envelope;
  return {
    protocolVersion,
    messageId,
    type,
    serverId,
    timestamp,
    expiresAt,
    payload
  };
}

export function signingBytes(envelope: Envelope): Buffer {
  return Buffer.from(canonicalJson(unsigned(envelope)), "utf8");
}

export function signEnvelope(
  envelope: Omit<Envelope, "signature">,
  secret: Buffer
): Envelope {
  const unsignedEnvelope = { ...envelope, signature: "" } as Envelope;
  const signature = createHmac("sha256", secret)
    .update(signingBytes(unsignedEnvelope))
    .digest("base64");
  return { ...envelope, signature };
}

export function verifyEnvelope(
  envelope: Envelope,
  secret: Buffer
): boolean {
  if (!BASE64.test(envelope.signature)) return false;
  const expected = createHmac("sha256", secret)
    .update(signingBytes(envelope))
    .digest();
  const supplied = Buffer.from(envelope.signature, "base64");
  return supplied.length === expected.length &&
    timingSafeEqual(supplied, expected);
}

export function createEnvelope(
  type: MessageType,
  serverId: string,
  payload: Record<string, unknown>,
  secret: Buffer,
  options: { now?: number; ttlSeconds?: number } = {}
): Envelope {
  const now = options.now ?? Math.floor(Date.now() / 1000);
  const ttl = options.ttlSeconds ?? 60;
  return signEnvelope(
    {
      protocolVersion: PROTOCOL_VERSION,
      messageId: randomUUID(),
      type,
      serverId,
      timestamp: now,
      expiresAt: now + ttl,
      payload
    },
    secret
  );
}

export function parseEnvelope(frame: Buffer): Envelope {
  let parsed: unknown;
  try {
    parsed = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(frame));
  } catch {
    throw new ProtocolError("frame must contain valid UTF-8 JSON");
  }
  if (!isRecord(parsed)) {
    throw new ProtocolError("envelope must be an object");
  }
  const fields = Object.keys(parsed);
  if (
    fields.length !== ENVELOPE_FIELDS.size ||
    fields.some((field) => !ENVELOPE_FIELDS.has(field))
  ) {
    throw new ProtocolError("envelope fields do not match protocol v2");
  }
  if (parsed.protocolVersion !== PROTOCOL_VERSION) {
    throw new ProtocolError("unsupported protocol version");
  }
  if (typeof parsed.messageId !== "string" || !UUID.test(parsed.messageId)) {
    throw new ProtocolError("messageId must be a UUID");
  }
  if (
    typeof parsed.type !== "string" ||
    !(MESSAGE_TYPES as readonly string[]).includes(parsed.type)
  ) {
    throw new ProtocolError("unknown message type");
  }
  if (
    typeof parsed.serverId !== "string" ||
    parsed.serverId.trim().length === 0 ||
    parsed.serverId.length > 128
  ) {
    throw new ProtocolError("invalid serverId");
  }
  if (
    !Number.isSafeInteger(parsed.timestamp) ||
    !Number.isSafeInteger(parsed.expiresAt) ||
    (parsed.timestamp as number) <= 0 ||
    (parsed.expiresAt as number) < (parsed.timestamp as number)
  ) {
    throw new ProtocolError("invalid message lifetime");
  }
  if (!isRecord(parsed.payload) || typeof parsed.signature !== "string") {
    throw new ProtocolError("invalid payload or signature");
  }
  return parsed as unknown as Envelope;
}

export function parseAck(payload: Record<string, unknown>): AckPayload {
  if (
    Object.keys(payload).length !== 3 ||
    typeof payload.messageId !== "string" ||
    !UUID.test(payload.messageId) ||
    typeof payload.status !== "string" ||
    !(ACK_STATUSES as readonly string[]).includes(payload.status) ||
    typeof payload.reasonCode !== "string" ||
    payload.reasonCode.length > 128
  ) {
    throw new ProtocolError("invalid ACK payload");
  }
  return payload as unknown as AckPayload;
}

export function frameEnvelope(envelope: Envelope, maxFrameBytes: number): Buffer {
  const body = Buffer.from(JSON.stringify(envelope), "utf8");
  if (body.byteLength > maxFrameBytes) {
    throw new ProtocolError("outbound frame exceeds configured limit");
  }
  const frame = Buffer.allocUnsafe(body.byteLength + 4);
  frame.writeUInt32BE(body.byteLength, 0);
  body.copy(frame, 4);
  return frame;
}
