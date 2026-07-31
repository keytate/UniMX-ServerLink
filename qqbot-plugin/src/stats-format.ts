import type {
  PlayerStatName,
  StoredPlayer,
  StoredServerStats
} from "./stats-receiver.js";

const LEADERBOARD_SIZE = 5;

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

const LEADERBOARDS: readonly LeaderboardDefinition[] = [
  {
    field: "playTimeTicks",
    label: "游玩时间",
    format: (value) => decimalUnit(value, 72_000n, " 小时")
  },
  {
    field: "deaths",
    label: "死亡",
    format: (value) => value
  },
  {
    field: "mobKills",
    label: "生物击杀",
    format: (value) => value
  },
  {
    field: "playerKills",
    label: "玩家击杀",
    format: (value) => value
  },
  {
    field: "blocksMined",
    label: "挖掘方块",
    format: (value) => value
  },
  {
    field: "blockItemUses",
    label: "方块物品使用",
    format: (value) => value
  },
  {
    field: "distanceCentimeters",
    label: "移动距离",
    format: (value) => decimalUnit(value, 100_000n, " km")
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
        `${index + 1}. ${player.name}：${definition.format(
          player.stats[definition.field]
        )}`
    );
  return [`【${definition.label} TOP 5】`, ...ranking].join("\n");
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
  const shown = online.slice(0, 20);
  const extra = online.length - shown.length;
  const players = Object.values(stats.players);
  const summary = [
    `${stats.serverId} 统计快照`,
    `最近快照在线：${online.length}`,
    `已保留玩家：${players.length}`,
    `快照时间：${new Date(
      stats.latestSnapshotTimestamp * 1000
    ).toISOString()}`,
    online.length > 0
      ? `在线玩家：${shown.join("、")}${extra > 0 ? ` 等 ${online.length} 人` : ""}`
      : "在线玩家：无"
  ].join("\n");

  if (players.length === 0) return `${summary}\n\n暂无玩家排行数据。`;

  return [
    summary,
    ...LEADERBOARDS.map((definition) =>
      formatLeaderboard(players, definition)
    )
  ].join("\n\n");
}
