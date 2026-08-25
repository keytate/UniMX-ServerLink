# unimx ServerLink QQ Bot 插件

这是 `unimx ServerLink` 服务端模组的统一 Receiver/Gateway 插件。它直接在
QQ Bot 进程中通过同一个 TLS 端口接收 v1 统计短连接和 v2 QQ 聊天长连接，
不需要 Minecraft 客户端安装模组，也不会开放远程命令、RCON 或控制台能力。

支持：

- `/mcmsg <内容>`：从已绑定 QQ 群向 Minecraft 发送消息。
- Minecraft `/qqmsg <内容>`：通过机器人主动发送到已绑定 QQ 群。
- QQ 群聊指令面板：注册“发送服内消息”“互通状态”和“服务器统计”快捷入口。
- `/mcbridge`：查看当前群对应服务器的连接状态。
- `/mcstats [玩家名或 UUID]`：不带参数时查询服务器摘要及各项统计前 5 名，
  带参数时查询持久化玩家统计。
- v1 快照 HMAC、时间窗、snapshotId/nonce 重放保护和 SQLite 原子提交。
- 快照未出现的离线玩家会保留，只有更新的时间戳才能覆盖玩家记录。
- v2 长连接握手、HMAC-SHA256、长度前缀帧、心跳、ACK、过期检查、重放保护、
  有界帧和连接数限制。
- 多服务器，每个 `serverId` 使用独立群绑定和独立密钥。

## 构建

要求 Node.js 22+ 和 pnpm 10.15.1：

```bash
cd /Users/kningc/Documents/MC-stat/qqbot-plugin
corepack pnpm@10.15.1 install
corepack pnpm@10.15.1 build
corepack pnpm@10.15.1 test
```

插件是标准 ESM 包。可以发布/安装
`@unimx/qq-bot-plugin-serverlink`，也可以让 QQ Bot 清单直接加载本目录的
`dist/index.js`。

## Bot 配置

复制 `manifest.example.json` 为 QQ Bot 使用的 `plugins.json`，按部署位置调整
插件路径、证书路径和群标识，然后设置：

```bash
BOT_PLUGIN_MANIFEST=/absolute/path/to/plugins.json
UNIMX_SERVERLINK_HMAC_SECRET=<至少 32 个随机字节的 base64>
```

生成共享密钥：

```bash
openssl rand -base64 32
```

清单中的 `servers` 是以模组 `server.serverId` 为键的对象：

| 配置 | 含义 |
| --- | --- |
| `groupId` | 写入 v2 payload、供模组校验的稳定群标识 |
| `conversationId` | QQ Official Adapter 发送消息使用的群 `group_openid`；省略时等于 `groupId` |
| `hmacSecret` | base64 密钥；必须用清单 `secrets` 从环境变量注入 |
| `minecraftToQqFormat` | Minecraft → QQ 模板，必须恰好包含两个 `%s` |

常用可选项及默认值：

| 配置 | 默认值 |
| --- | ---: |
| `listenHost` | `127.0.0.1` |
| `listenPort` | `9443` |
| `maxFrameBytes` | `2097152` |
| `maxConnections` | `32` |
| `maxQueuedFrames` | `100` |
| `maxPlayersPerSnapshot` | `1000` |
| `maxReplayEntries` | `4096` |
| `statsReplayRetentionSeconds` | `3600` |
| `idleTimeoutSeconds` | `95` |
| `ackTimeoutSeconds` | `10` |
| `maxCodePoints` | `200` |
| `maxTextBytes` | `800` |

如果 QQ 开放平台只把 `@机器人` 的群消息投递给 Bot，使用
`@机器人 /mcmsg 内容`；只有在机器人具备接收全部群消息权限并设置
`QQ_RECEIVE_ALL_GROUP_MESSAGES=true` 后，才可直接发送 `/mcmsg 内容`。

## TLS 与模组配置

模组会同时执行系统 PKIX/主机名校验和 SPKI 固定。因此证书必须：

1. 由 Minecraft 所用 JRE 信任的 CA 签发，或把内部 CA 正确安装进该 JRE
   truststore；
2. SAN 包含模组配置的 `gateway.host`；
3. 私钥只允许 Bot 进程读取。

计算证书 SPKI pin：

```bash
openssl x509 -in fullchain.pem -pubkey -noout \
  | openssl pkey -pubin -outform DER \
  | openssl dgst -sha256 -binary \
  | openssl base64
```

将输出前加 `sha256/`，写入模组服务端配置：

```toml
[server]
serverId = "atm10-main"

[gateway]
host = "gateway.example.internal"
port = 9443
tlsPinnedSpkiSha256 = "sha256/BASE64_SPKI_DIGEST"
hmacSecret = "BASE64_SHARED_SECRET"
hmacSecretEnv = "UNIMX_SERVERLINK_HMAC_SECRET"

[features]
qqChat = true
stats = true

[qqChat]
groupId = "QQ_GROUP_STABLE_ID"
```

Minecraft 模组的 `gateway.hmacSecret` 和 Bot 进程的
`UNIMX_SERVERLINK_HMAC_SECRET` 必须是同一个值。如果 Minecraft 服务器也设置了
`hmacSecretEnv` 指定的环境变量，则环境变量优先于 TOML。

插件根据每条 TLS 连接的首帧自动分流协议：v1 每个连接只接收一个统计快照，
成功写入 Bot 的插件存储后返回 ACK 并关闭；v2 完成握手后保持长连接。QQ Bot
默认使用 SQLiteStore，因此统计、玩家离线保留记录及重放窗口都会写入现有
`BOT_DATABASE_PATH` 数据库。部署时应把该数据库纳入备份。

## 安全说明

- 不要把密钥、私钥或带签名的完整帧提交到仓库或写入日志。
- 建议保持 `listenHost=127.0.0.1`；跨主机部署时通过防火墙只允许 Minecraft
  服务器地址访问。
- 插件只接受协议白名单中的消息；任何方向都不能执行 Minecraft 命令。
- `accepted` ACK 表示目标端已承担投递责任，不表示玩家或群成员已阅读。
