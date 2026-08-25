import type {
  PlayerStatName,
  StoredPlayer,
  StoredServerStats
} from "./stats-receiver.js";

const LEADERBOARD_SIZE = 5;
const MAX_DISPLAY_NAME_CODE_POINTS = 16;
const RANK_ICONS = ["🥇", "🥈", "🥉", "④", "⑤"] as const;

interface LeaderboardDefinition {
  field: PlayerStatName;
  label: string;
  format: (value: string) => string;
}

function decimalUnit(value: string, divisor: bigint, suffix: string): string {
  const raw = BigInt(value);
  const whole = raw / divisor;
  const decimal = (raw % divisor) * 10n / divisor;
  return `${String(whole)}.${String(decimal)}${suffix}`;
}

function formatInteger(value: string): string {
  return BigInt(value).toLocaleString("en-US");
}

function displayName(name: string): string {
  const codePoints = [...name];
  if (codePoints.length <= MAX_DISPLAY_NAME_CODE_POINTS) return name;
  return `${codePoints.slice(0, MAX_DISPLAY_NAME_CODE_POINTS - 1).join("")}…`;
}

function formatChinaTime(timestamp: number): string {
  const parts = new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23"
  }).formatToParts(new Date(timestamp * 1000));
  const part = (type: Intl.DateTimeFormatPartTypes) =>
    parts.find((candidate) => candidate.type === type)?.value ?? "";
  return `${part("year")}-${part("month")}-${part("day")} ${part("hour")}:${part("minute")}`;
}

const LEADERBOARDS: readonly LeaderboardDefinition[] = [
  {
    field: "playTimeTicks",
    label: "⏱ 游玩时长",
    format: (value) => decimalUnit(value, 72_000n, "h")
  },
  {
    field: "deaths",
    label: "💀 阵亡次数",
    format: formatInteger
  },
  {
    field: "mobKills",
    label: "⚔ 生物猎手",
    format: formatInteger
  },
  {
    field: "playerKills",
    label: "🗡 玩家击杀",
    format: formatInteger
  },
  {
    field: "blocksMined",
    label: "⛏ 挖掘达人",
    format: formatInteger
  },
  {
    field: "blockItemUses",
    label: "🧱 方块使用",
    format: formatInteger
  },
  {
    field: "distanceCentimeters",
    label: "🧭 探索距离",
    format: (value) => decimalUnit(value, 100_000n, "km")
  }
];

function comparePlayersBy(
  field: PlayerStatName,
  left: StoredPlayer,
  right: StoredPlayer
): number {
  const leftValue = BigInt(left.stats[field]);
  const rightValue = BigInt(right.stats[field]);
  if (leftValue !== rightValue) return leftValue > rightValue ? -1 : 1;

  const leftName = left.name.toLocaleLowerCase("en-US");
  const rightName = right.name.toLocaleLowerCase("en-US");
  if (leftName < rightName) return -1;
  if (leftName > rightName) return 1;
  if (left.name < right.name) return -1;
  if (left.name > right.name) return 1;
  return left.uuid.localeCompare(right.uuid);
}

function formatLeaderboard(
  players: readonly StoredPlayer[],
  definition: LeaderboardDefinition
): string {
  const ranking = [...players]
    .sort((left, right) => comparePlayersBy(definition.field, left, right))
    .slice(0, LEADERBOARD_SIZE)
    .map(
      (player, index) =>
        `${RANK_ICONS[index]} ${displayName(player.name)} · ${definition.format(
          player.stats[definition.field]
        )}`
    );
  return [definition.label, ...ranking].join("\n");
}

export function formatPlayerStats(player: StoredPlayer): string {
  return [
    `${player.name} 的服务器统计`,
    `游玩时间：${decimalUnit(player.stats.playTimeTicks, 72_000n, " 小时")}`,
    `死亡：${player.stats.deaths}`,
    `生物击杀：${player.stats.mobKills}`,
    `玩家击杀：${player.stats.playerKills}`,
    `挖掘方块：${player.stats.blocksMined}`,
    `方块物品使用：${player.stats.blockItemUses}`,
    `移动距离：${decimalUnit(
      player.stats.distanceCentimeters,
      100_000n,
      " km"
    )}`,
    `数据时间：${new Date(player.updatedAt * 1000).toISOString()}`
  ].join("\n");
}

export function formatServerStats(stats: StoredServerStats): string {
  const online = stats.latestOnlineUuids
    .map((uuid) => stats.players[uuid]?.name)
    .filter((name): name is string => name !== undefined);
  const shown = online.slice(0, 8).map(displayName);
  const extra = online.length - shown.length;
  const players = Object.values(stats.players);
  const summary = [
    `🏆 ${stats.serverId} 服务器排行榜`,
    `👥 在线 ${online.length} 人｜📚 收录 ${players.length} 人`,
    `🕒 更新：${formatChinaTime(stats.latestSnapshotTimestamp)}`,
    ...(online.length > 0
      ? [`🎮 在线：${shown.join("、")}${extra > 0 ? ` 等 ${online.length} 人` : ""}`]
      : [])
  ].join("\n");

  if (players.length === 0) return `${summary}\n\n暂无玩家排行数据。`;

  return [
    summary,
    ...LEADERBOARDS.map((definition) =>
      formatLeaderboard(players, definition)
    )
  ].join("\n\n");
}
