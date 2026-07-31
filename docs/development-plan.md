# Protocol v1 implementation record

Status: implemented as the isolated `protocol.v1` and `stats` modules. This
document retains the original decisions and acceptance criteria for the
short-lived statistics channel; current bidirectional architecture is covered
by `mod-expansion-plan.md`.

## Scope locked for v1

- Dedicated-server-only NeoForge 1.21.1 mod.
- No code dependency on, modification of, or repackaging of Leaderboards.
- Snapshot of all currently online players every 120 seconds.
- The Receiver retains the last accepted values for offline players; a player
  missing from a snapshot is not deleted or reset.
- Main server thread creates immutable Java records.
- One bounded background executor serializes and performs network I/O.
- At most one in-flight send and one replaceable latest snapshot.
- One TLS/TCP connection per attempt.
- HMAC secret is read from an environment variable, not committed to a TOML
  file. The value is base64 and decodes to at least 32 random bytes.

## Statistics mapping spike (must precede production code)

Vanilla statistics are not all equivalent:

| Output | Candidate Minecraft source | Validation needed |
| --- | --- | --- |
| `playTimeTicks` | custom `PLAY_TIME` | confirm meaning across restarts |
| `deaths` | custom `DEATHS` | fixture test |
| `mobKills` | custom `MOB_KILLS` | confirm aggregate agrees with per-entity stats |
| `playerKills` | custom `PLAYER_KILLS` | fixture test |
| `blocksMined` | sum all `BLOCK_MINED` values | avoid integer overflow |
| `blockItemUses` | sum `ITEM_USED` for block items | block-item uses, not guaranteed successful placements |
| `distanceCentimeters` | sum agreed custom movement stats | lock included categories |

The product decision is fixed: collect currently online players only and use
`blockItemUses`. Offline leaderboard rows remain the Receiver's responsibility.
Never access live `ServerPlayer`, level, or registry objects from the network
executor.

## Implementation slices

1. Protocol core: DTO validation, deterministic signing bytes, framing, ACK
   validation, and test vectors.
2. TLS transport: default PKIX + hostname/IP verification + SPKI pin, deadlines,
   clean shutdown, and integration tests with a local TLS fixture.
3. Snapshot adapter: verified Minecraft 1.21.1 mappings and online-player
   collection on the server thread.
4. Coordinator: tick-based main-thread capture, replace-latest mailbox, retry
   state machine, lifecycle shutdown.
5. Receiver contract test: send the checked-in golden frame to a real Receiver,
   test duplicate/stale/replay/oversize/timeout cases.
6. ATM10 staging: install only on a staging server, compare Bridge values with
   `/stats`/Leaderboards, simulate Receiver downtime, then canary production.

## Definition of done

- `./gradlew clean test build` passes on JDK 21.
- Dedicated server starts without any client classes or client mod requirement.
- A two-minute tick never blocks on DNS, TLS, JSON, or socket I/O.
- Network failure retains no unbounded queue or thread.
- TLS chain, hostname/IP SAN, and configured SPKI pin are all verified.
- Logs never contain the HMAC secret, full signed payload, IP addresses, or
  authentication material.
- Receiver interop tests cover every ACK status and replay guard.
- A snapshot larger than 2 MiB is rejected before allocation/send, with an
  operator-visible metric or log.
- Server shutdown cancels retries and closes the executor within a bounded time.
