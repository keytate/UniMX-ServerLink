export interface ServerBinding {
  serverId: string;
  groupId: string;
  conversationId: string;
  hmacSecret: string;
  minecraftToQqFormat: string;
}

export interface ServerLinkPluginConfig {
  listenHost: string;
  listenPort: number;
  tlsCertPath: string;
  tlsKeyPath: string;
  maxFrameBytes: number;
  maxConnections: number;
  maxQueuedFrames: number;
  maxPlayersPerSnapshot: number;
  maxReplayEntries: number;
  statsReplayRetentionSeconds: number;
  idleTimeoutSeconds: number;
  ackTimeoutSeconds: number;
  maxCodePoints: number;
  maxTextBytes: number;
  servers: Readonly<Record<string, ServerBinding>>;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function integer(
  value: unknown,
  fallback: number,
  name: string,
  minimum: number,
  maximum: number
): number {
  const result = value ?? fallback;
  if (
    typeof result !== "number" ||
    !Number.isSafeInteger(result) ||
    result < minimum ||
    result > maximum
  ) {
    throw new Error(`${name} must be an integer from ${minimum} to ${maximum}`);
  }
  return result;
}

function requiredText(value: unknown, name: string): string {
  if (typeof value !== "string" || value.trim().length === 0) {
    throw new Error(`${name} must be a non-empty string`);
  }
  return value.trim();
}

function parseSecret(value: unknown, name: string): string {
  const encoded = requiredText(value, name);
  if (!/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/u.test(encoded)) {
    throw new Error(`${name} must be valid base64`);
  }
  const secret = Buffer.from(encoded, "base64");
  if (secret.byteLength < 32) {
    throw new Error(`${name} must decode to at least 32 bytes`);
  }
  return encoded;
}

export function parseConfig(value: unknown): ServerLinkPluginConfig {
  if (!isRecord(value)) {
    throw new Error("serverlink config must be an object");
  }
  if (!isRecord(value.servers) || Object.keys(value.servers).length === 0) {
    throw new Error("serverlink config.servers must contain at least one server");
  }

  const servers: Record<string, ServerBinding> = {};
  const conversations = new Set<string>();
  for (const [serverId, rawBinding] of Object.entries(value.servers)) {
    if (
      serverId.length === 0 ||
      serverId.length > 128 ||
      !isRecord(rawBinding)
    ) {
      throw new Error(`invalid server binding "${serverId}"`);
    }
    const groupId = requiredText(
      rawBinding.groupId,
      `servers.${serverId}.groupId`
    );
    const conversationId =
      typeof rawBinding.conversationId === "string" &&
      rawBinding.conversationId.trim().length > 0
        ? rawBinding.conversationId.trim()
        : groupId;
    if (conversations.has(conversationId)) {
      throw new Error(
        `conversation "${conversationId}" is bound to more than one server`
      );
    }
    conversations.add(conversationId);
    const format =
      rawBinding.minecraftToQqFormat ?? "服务器消息 - %s：%s";
    if (
      typeof format !== "string" ||
      format.split("%s").length !== 3 ||
      format.length > 1024
    ) {
      throw new Error(
        `servers.${serverId}.minecraftToQqFormat must contain exactly two %s placeholders`
      );
    }
    servers[serverId] = {
      serverId,
      groupId,
      conversationId,
      hmacSecret: parseSecret(
        rawBinding.hmacSecret,
        `servers.${serverId}.hmacSecret`
      ),
      minecraftToQqFormat: format
    };
  }

  return {
    listenHost:
      typeof value.listenHost === "string" && value.listenHost.trim()
        ? value.listenHost.trim()
        : "127.0.0.1",
    listenPort: integer(value.listenPort, 9443, "listenPort", 1, 65_535),
    tlsCertPath: requiredText(value.tlsCertPath, "tlsCertPath"),
    tlsKeyPath: requiredText(value.tlsKeyPath, "tlsKeyPath"),
    maxFrameBytes: integer(
      value.maxFrameBytes,
      2_097_152,
      "maxFrameBytes",
      1024,
      16_777_216
    ),
    maxConnections: integer(
      value.maxConnections,
      32,
      "maxConnections",
      1,
      1024
    ),
    maxQueuedFrames: integer(
      value.maxQueuedFrames,
      100,
      "maxQueuedFrames",
      1,
      1000
    ),
    maxPlayersPerSnapshot: integer(
      value.maxPlayersPerSnapshot,
      1000,
      "maxPlayersPerSnapshot",
      1,
      10_000
    ),
    maxReplayEntries: integer(
      value.maxReplayEntries,
      4096,
      "maxReplayEntries",
      128,
      65_536
    ),
    statsReplayRetentionSeconds: integer(
      value.statsReplayRetentionSeconds,
      3600,
      "statsReplayRetentionSeconds",
      601,
      604_800
    ),
    idleTimeoutSeconds: integer(
      value.idleTimeoutSeconds,
      95,
      "idleTimeoutSeconds",
      30,
      3600
    ),
    ackTimeoutSeconds: integer(
      value.ackTimeoutSeconds,
      10,
      "ackTimeoutSeconds",
      1,
      60
    ),
    maxCodePoints: integer(
      value.maxCodePoints,
      200,
      "maxCodePoints",
      1,
      2000
    ),
    maxTextBytes: integer(
      value.maxTextBytes,
      800,
      "maxTextBytes",
      4,
      8000
    ),
    servers
  };
}

export function formatMessage(
  format: string,
  sender: string,
  text: string
): string {
  return format.replace("%s", sender).replace("%s", text);
}

export function sanitizeText(
  value: unknown,
  name: string,
  maxCodePoints: number,
  maxTextBytes: number
): string {
  if (typeof value !== "string" || value.length === 0) {
    throw new Error(`${name} must be a non-empty string`);
  }
  const text = value.replace(/\u00a7./gu, "");
  if (/[\u0000-\u001f\u007f-\u009f]/u.test(text)) {
    throw new Error(`${name} contains control characters`);
  }
  if (
    Array.from(text).length > maxCodePoints ||
    Buffer.byteLength(text, "utf8") > maxTextBytes
  ) {
    throw new Error(`${name} exceeds the configured length limit`);
  }
  return text;
}
