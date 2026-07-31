# unimx ServerLink

NeoForge 1.21.1 dedicated-server integration mod. It exports online-player
statistics to a trusted Receiver and bridges explicit `/qqmsg` messages with a
QQ Bot through a persistent Gateway connection. Minecraft clients install
nothing.

- Display name: `unimx ServerLink`
- Mod ID: `unimx_serverlink`
- Java package: `com.kningc.serverlink`

The Bridge performs no inbound listening and cannot execute remote commands.
Both transports require normal TLS certificate/hostname validation, an SPKI
pin, signed length-prefixed JSON, bounded frames and bounded queues. QQ login,
group permissions and QQ delivery remain the Bot plugin's responsibility.

## Requirements

- JDK 21
- A NeoForge 1.21.1 development/server environment

```bash
./gradlew test
./gradlew build
./gradlew runServer
```

Start with the [v1 statistics protocol](docs/protocol-v1.md), the
[v2 Gateway protocol](docs/protocol-v2.md), and the
[expansion plan](docs/mod-expansion-plan.md). Snapshots contain current online
players only. The Receiver retains offline-player rows. The
`blockItemUses` counter is the sum of `ITEM_USED` for block items and is not
described as successful block placements.

The companion [`@unimx/qq-bot-plugin-serverlink`](qqbot-plugin/README.md)
package implements a unified protocol v1 statistics Receiver and protocol v2
QQ Gateway on one TLS port, including atomic snapshot storage, group bindings,
chat commands, ACK handling and replay protection.

## Server configuration

The generated server TOML contains `server`, `gateway`, `features`, `stats` and
`qqChat` sections. Replace `serverId`, Gateway host, group binding,
`tlsPinnedSpkiSha256` and `hmacSecret` before enabling an integration. QQ chat
defaults to off; statistics default to on. `hmacSecretEnv` remains available as
a safer optional override for deployments that inject secrets into the Java
process environment.

On NeoForge 21.1.240 the generated file is
`config/unimx_serverlink-server.toml` in the server instance directory.

The v1 statistics sender and v2 chat session run independently, so chat traffic
does not delay the two-minute online-player snapshot. Optional event and
telemetry flags are reserved and remain inactive.

The player command is always `/qqmsg <message>`. Its permission level remains
configurable through `qqChat.requiredPermissionLevel`.

## Secret generation

Generate 32 random bytes outside the repository and expose the base64 value to
the Minecraft server process:

```bash
openssl rand -base64 32
```

The simplest dedicated-server deployment writes the value to
`gateway.hmacSecret` in the server-only TOML. Restrict that file to the server
account and do not paste its value into issues, logs, screenshots or commits.
For environment-based deployment, leave `hmacSecret` empty and expose the value
through the variable named by `gateway.hmacSecretEnv`; the default variable
name is `UNIMX_SERVERLINK_HMAC_SECRET`.
