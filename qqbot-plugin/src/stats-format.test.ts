import { describe, expect, it } from "vitest";
import {
  formatServerStats
} from "./stats-format.js";
import type {
  StoredPlayer,
  StoredPlayerStats,
  StoredServerStats
} from "./stats-receiver.js";

const FIELDS = [
  "playTimeTicks",
  "deaths",
  "mobKills",
  "playerKills",
  "blocksMined",
  "blockItemUses",
  "distanceCentimeters"
] as const;

function player(
  name: string,
  value: bigint,
  uuid: string
): StoredPlayer {
  const stats = {} as StoredPlayerStats;
  for (const field of FIELDS) stats[field] = String(value);
  return {
    uuid,
    name,
    stats,
    updatedAt: 1_785_391_200
  };
}

function server(players: StoredPlayer[]): StoredServerStats {
  return {
    schemaVersion: 1,
    serverId: "atm10-main",
    latestSnapshotId: "018f0000-0000-7000-8000-000000000001",
    latestSnapshotTimestamp: 1_785_391_200,
    latestOnlineUuids: players.slice(0, 2).map((entry) => entry.uuid),
    players: Object.fromEntries(players.map((entry) => [entry.uuid, entry])),
    snapshotReplay: [],
    nonceReplay: []
  };
}

describe("server statistics formatting", () => {
  it("shows the top five players for every statistic", () => {
    const players = [
      player("Sixth", 1n, "00000000-0000-0000-0000-000000000006"),
      player("Fourth", 3n, "00000000-0000-0000-0000-000000000004"),
      player("Second", 5n, "00000000-0000-0000-0000-000000000002"),
      player("Fifth", 2n, "00000000-0000-0000-0000-000000000005"),
      player("First", 6n, "00000000-0000-0000-0000-000000000001"),
      player("Third", 4n, "00000000-0000-0000-0000-000000000003")
    ];

    const output = formatServerStats(server(players));

    for (const label of [
      "⏱ 游玩时长",
      "💀 阵亡次数",
      "⚔ 生物猎手",
      "🗡 玩家击杀",
      "⛏ 挖掘达人",
      "🧱 方块使用",
      "🧭 探索距离"
    ]) {
      const section = output.split(label)[1]!.split("\n\n")[0]!;
      expect(section).toContain("🥇 First");
      expect(section).toContain("⑤ Fifth");
      expect(section).not.toContain("Sixth");
    }
    expect(output).toContain("🏆 atm10-main 服务器排行榜");
    expect(output).toContain("👥 在线 2 人｜📚 收录 6 人");
    expect(output).toContain("🎮 在线：Sixth、Fourth");
  });

  it("sorts signed-long values without losing precision and stabilizes ties", () => {
    const players = [
      player(
        "Zed",
        9_007_199_254_740_993n,
        "00000000-0000-0000-0000-000000000002"
      ),
      player(
        "alex",
        9_007_199_254_740_994n,
        "00000000-0000-0000-0000-000000000003"
      ),
      player(
        "Alex",
        9_007_199_254_740_994n,
        "00000000-0000-0000-0000-000000000001"
      )
    ];

    const output = formatServerStats(server(players));
    const deaths = output.split("💀 阵亡次数")[1]!.split("\n\n")[0]!;

    expect(deaths).toMatch(
      /^\n🥇 Alex · 9,007,199,254,740,994\n🥈 alex · 9,007,199,254,740,994\n🥉 Zed · 9,007,199,254,740,993$/u
    );
  });

  it("truncates long player names without splitting Unicode code points", () => {
    const output = formatServerStats(server([
      player(
        "VeryLongPlayerName👍End",
        1n,
        "00000000-0000-0000-0000-000000000001"
      )
    ]));

    expect(output).toContain("🥇 VeryLongPlayerN… · 1");
    expect(output).not.toContain("VeryLongPlayerName");
  });
});
