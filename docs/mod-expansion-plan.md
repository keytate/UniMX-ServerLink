# Minecraft 信息推送模组扩展计划（审阅稿）

状态：`Implementation baseline complete (Phase 0–4; external Gateway/Bot acceptance pending)`
目标版本：NeoForge 1.21.1
当前模组名称：`unimx ServerLink`
当前模组 ID：`unimx_serverlink`

## 1. 目标

把现有排行榜同步 Bridge 扩展成服务端信息集成模组，同时保持各功能彼此隔离：

- 每 120 秒推送当前在线玩家的统计快照。
- Minecraft 玩家通过 `/qqmsg <内容>` 向已绑定的 QQ 群发送消息。
- QQ Bot 插件通过 Gateway 向 Minecraft 推送 `/mcmsg` 产生的群消息。
- 后续可按配置增加玩家事件和服务器健康数据。
- Minecraft 客户端保持零安装、零修改。

QQ 平台登录、群消息监听、群权限以及 QQ 消息发送均不属于 Mod；
它们由现有 QQ Bot 项目的插件负责。Mod 只与受信任的 Gateway 通信。

## 2. 明确不做

- 不支持从 QQ、Gateway 或任何远端来源执行 Minecraft 命令。
- 不设计 `execute_command`、`console`、`rcon` 等协议消息。
- 不转发普通游戏聊天；只有玩家主动执行 `/qqmsg` 才发送。
- 不接入 QQ SDK，不在 Mod 内保存 QQ Token、Cookie 或登录状态。
- 不读取离线玩家统计；Receiver 保留玩家最后一次在线时上传的数据。
- 不上传玩家 IP、登录令牌、聊天签名或原始 NBT。

即使将来需要远程管理，也必须另立方案和协议版本，不复用聊天
`text` 字段。本计划的消息分发器对未知类型一律拒绝。

## 3. 推荐架构

```text
QQ 群
  ↕
现有 QQ Bot + 新插件
  ↕ 本地/内网插件接口
Integration Gateway
  ↕ TLS 持久 TCP（长度前缀 JSON）
Minecraft Integration Bridge
  ├── chat
  ├── stats
  ├── events（后续）
  └── telemetry（后续）
```

Bridge 主动连接 Gateway，Minecraft 服务器无需开放新的入站端口。

Gateway 是 Receiver 的扩展形态，可以与现有统计 Receiver 同进程，也可独立
部署。无论部署方式如何，QQ Bot 插件和 Mod 之间不应直接共享平台凭据。

## 4. 连接与协议演进

### 4.1 连接模型

实时聊天不能继续依赖每 120 秒一次的短连接。新增一个持久 TLS/TCP 会话：

- TLS 1.3 优先，最低 TLS 1.2。
- 正常证书链及主机名/IP SAN 验证，加现有 SPKI SHA-256 固定。
- Bridge 只发起出站连接。
- 30 秒发送一次应用层 `ping`，Gateway 返回 `pong`。
- 90 秒未收到任何有效帧则认为连接失效。
- 重连采用带随机抖动的指数退避，例如 1、2、5、10、30、60 秒。
- 仍使用四字节大端长度加 UTF-8 JSON，并执行严格帧大小限制。

统计同步分两步迁移：

1. 首版聊天上线时保留现有 v1 统计短连接，降低一次改动的范围。
2. 持久连接稳定后，把统计消息迁移到同一连接的独立逻辑通道。

### 4.2 v2 通用消息信封

```json
{
  "protocolVersion": 2,
  "messageId": "UUID",
  "type": "chat.qq_to_minecraft",
  "serverId": "atm10-main",
  "timestamp": 1785391200,
  "expiresAt": 1785391260,
  "payload": {},
  "signature": "base64 HMAC-SHA256"
}
```

要求：

- `messageId` 用于 ACK 和幂等去重。
- `timestamp`、`expiresAt` 使用 Unix 秒。
- 聊天消息默认 60 秒过期，过期消息不得补发。
- Gateway 和 Bridge 都要保存一个有界的近期 `messageId` 去重缓存。
- 未知 `protocolVersion` 或 `type` 返回错误并丢弃。
- HMAC 的规范化方案在编码前写入独立的 v2 协议文档和跨语言测试向量。

### 4.3 首期允许的消息类型

```text
session.hello
session.ready
ping
pong
chat.qq_to_minecraft
chat.minecraft_to_qq
ack
error
```

允许类型使用代码白名单注册，不使用反射或任意类名反序列化。首期不出现任何
远程命令类型。

### 4.4 ACK

```json
{
  "protocolVersion": 2,
  "type": "ack",
  "messageId": "原消息 UUID",
  "status": "accepted",
  "reasonCode": ""
}
```

建议状态：

| 状态 | 含义 | 是否重试 |
| --- | --- | --- |
| `accepted` | 已接收并进入目标线程/发送队列 | 否 |
| `duplicate` | 已处理过 | 否 |
| `expired` | 已过期 | 否 |
| `rejected` | 内容、权限或路由不允许 | 否 |
| `busy` | 有界队列暂时已满 | 仅未过期时 |
| `server_error` | 短暂内部错误 | 仅未过期时 |

ACK 表示接收方已承担后续处理责任，不必表示 QQ 平台或 Minecraft 客户端已经
展示。若未来需要端到端送达状态，应新增状态事件，不能改变 ACK 原义。

## 5. 聊天功能

### 5.1 QQ → Minecraft

Gateway 发送：

```json
{
  "groupId": "绑定群的稳定标识",
  "senderId": "QQ 用户稳定标识",
  "senderName": "QQ 昵称",
  "text": "你好"
}
```

Bridge 处理顺序：

1. 网络线程完成帧、协议版本、签名、时间和去重检查。
2. 检查 `groupId` 是否匹配该服务器配置的绑定群。
3. 执行文本长度、控制字符、换行和格式代码过滤。
4. 把不可变 DTO 提交到 Minecraft 主线程。
5. 主线程广播配置模板，例如 `群消息 - QQ昵称：你好`。
6. 成功提交主线程任务后返回 `accepted`。

QQ 昵称仅作展示。权限和审计一律使用稳定的 `senderId`，但默认游戏内展示
不暴露 QQ 号。

### 5.2 Minecraft → QQ

新增服务端命令：

```text
/qqmsg <message>
```

处理顺序：

1. 只允许玩家实体执行；控制台默认拒绝。
2. 按 NeoForge/Minecraft 权限等级检查。
3. 检查玩家冷却、全局限流、长度和文本规则。
4. 主线程复制 `playerUuid`、`playerName` 和文本到不可变 DTO。
5. 后台连接管理器发送 `chat.minecraft_to_qq`。
6. 游戏内反馈“已发送”“连接不可用”或“发送过于频繁”。

发送给 Gateway 的 payload：

```json
{
  "playerUuid": "玩家 UUID",
  "playerName": "MC ID",
  "text": "你好"
}
```

由 QQ Bot 插件负责生成最终显示文本，例如 `服务器消息 - MCid：你好`。

### 5.3 文本约束

首期建议默认值：

- UTF-8 文本最多 200 个 Unicode code point，同时限制编码后字节数。
- 禁止 CR、LF、NUL 和其他控制字符。
- 移除或转义 Minecraft 格式控制符，绝不把文本解析为组件 JSON。
- QQ → MC 禁止形成可点击命令或 `run_command` 事件。
- 每位 Minecraft 玩家 10 秒最多一条。
- Minecraft → QQ 全服每分钟最多 30 条。
- QQ → Minecraft 每群每分钟最多 30 条。
- 超限行为只记结构化审计，不回显原始密钥或完整协议帧。

是否过滤 URL、`@全体成员` 或敏感词由 QQ Bot 插件负责；Bridge 仍执行基础
安全过滤，不能完全信任 Gateway 输入。

## 6. 统计和其他信息模块

首期保留现有统计口径：

- 只读取生成快照时在线的玩家。
- `blockItemUses` 为所有方块物品 `ITEM_USED` 之和。
- 缺席玩家不代表删除或清零。
- Minecraft 对象只在主线程读取。

聊天稳定后可逐项增加以下只读事件，每项均有独立配置开关：

| 模块 | 建议数据 | 默认 |
| --- | --- | --- |
| `playerEvents` | 上线、下线 | 关闭 |
| `deathEvents` | 玩家死亡及本地化后的安全文本 | 关闭 |
| `advancements` | 关键进度完成 | 关闭 |
| `serverLifecycle` | 启动完成、正常关闭 | 关闭 |
| `telemetry` | 在线人数、TPS/MSPT、内存摘要 | 关闭 |

暂不实现坐标、私聊、完整日志、背包、经济、玩家 NBT 或任意文件同步。

## 7. Mod 内部结构

计划新增或调整：

```text
com.kningc.serverlink
├── ServerLink
├── config
│   ├── ServerLinkConfig
│   └── ConfigValidator
├── connection
│   ├── ConnectionManager
│   ├── ConnectionState
│   ├── HeartbeatController
│   └── ReconnectPolicy
├── protocol
│   ├── v1/...
│   └── v2
│       ├── Envelope
│       ├── MessageType
│       ├── Ack
│       └── payload/...
├── security
│   ├── HmacAuthenticator
│   ├── SpkiPinningTrustManager
│   └── ReplayGuard
├── chat
│   ├── QqMessageCommand
│   ├── ChatService
│   ├── MessageSanitizer
│   └── RateLimiter
├── stats
│   ├── OnlinePlayerSnapshotFactory
│   └── StatsScheduler
└── transport
    ├── FrameReader
    ├── FrameWriter
    └── OutboundMailbox
```

`protocol.v1` 与 `protocol.v2` 分包，避免聊天扩展无意中改变现有排行榜的签名
字节或字段语义。

## 8. 线程与队列模型

```text
Minecraft 主线程
├── 命令注册和 /qqmsg 输入
├── QQ 消息最终广播
├── 玩家/世界/统计读取
└── 创建不可变 DTO

单一连接线程
├── TLS 握手
├── 帧读写
├── JSON、HMAC、ACK
├── 心跳和重连状态机
└── 不访问任何 Minecraft 对象

调度器
└── 只产生定时信号，实际统计读取切回主线程
```

队列必须有界：

- QQ → Minecraft 待主线程消息：默认最多 100 条。
- Minecraft → QQ 待发送消息：默认最多 100 条。
- 统计快照：只保留最新一个。
- 连接断开时，聊天只保留未过期消息。
- 服务器关闭时停止接收、取消重连并在有限时间内关闭线程。

## 9. 配置草案

```toml
[server]
serverId = "atm10-main"

[gateway]
host = "receiver.example.internal"
port = 9443
connectTimeoutSeconds = 5
readTimeoutSeconds = 45
heartbeatSeconds = 30
maxFrameBytes = 2097152
tlsPinnedSpkiSha256 = "sha256/CHANGE_ME"
hmacSecretEnv = "UNIMX_SERVERLINK_HMAC_SECRET"

[features]
stats = true
qqChat = true
playerEvents = false
deathEvents = false
advancements = false
serverLifecycle = false
telemetry = false

[qqChat]
groupId = "绑定群稳定标识"
qqToMinecraftFormat = "群消息 - %s：%s"
maxCodePoints = 200
messageTtlSeconds = 60
perPlayerCooldownSeconds = 10
maxMessagesPerMinute = 30
requiredPermissionLevel = 0
```

配置加载时如果启用了 `qqChat`，但证书固定、密钥环境变量或群绑定缺失，
聊天模块必须拒绝启动并输出不含秘密值的明确错误；统计模块是否继续运行由
连接是否共享决定，实施时增加相应测试。

## 10. 实施阶段与验收

### Phase 0：协议冻结

- 编写 v2 规范、JSON Schema 和跨语言黄金测试向量。
- 与 QQ Bot 插件确认信封、ACK、过期与错误码。
- 确认 Gateway 是扩展现有 Receiver 还是独立进程。

验收：Java 和 Bot 所用语言对同一黄金消息生成完全相同的 HMAC。

### Phase 1：持久安全连接

- TLS/SPKI 验证、会话认证、心跳、读写超时、重连。
- 帧解码状态机、最大帧、未知类型拒绝。
- 有界入站/出站队列和优雅关闭。

验收：模拟断网、半开连接、错误证书、错误 HMAC、截断帧和超大帧，不阻塞
Minecraft 主线程且不产生无限线程/内存增长。

### Phase 2：Minecraft → QQ

- 注册 `/qqmsg`。
- 权限、限流、清洗、DTO、ACK 和游戏内反馈。
- Gateway 测试替身记录消息，不要求真实 QQ 环境。

验收：普通玩家可按规则发送；控制台、超长、过频和非法文本被拒绝；服务端
tick 不执行网络 I/O。

### Phase 3：QQ → Minecraft

- 接收群消息、群绑定检查、过期和去重。
- 提交主线程广播。
- 格式模板与安全文本组件。

验收：重复消息只显示一次；过期消息不显示；重连不会刷出旧聊天；伪造群 ID
和未知消息类型被拒绝。

### Phase 4：统计整合

- 完成在线玩家统计采集。
- 保留 v1 短连接，先完成并行运行。
- 稳定后评估将统计迁移到 v2 持久连接。

验收：聊天高峰不延误两分钟统计；大统计帧不会阻塞心跳；离线玩家记录不被
Receiver 清除。

### Phase 5：可选事件模块

- 每次只启用一个事件类型。
- 为每种事件定义 payload、隐私字段和限流。
- 经测试服观察后逐项开启。

## 11. 测试矩阵

至少覆盖：

- 协议序列化、HMAC、帧边界、ACK 和未知类型。
- TLS 正常链、错误 SAN、错误 SPKI、过期证书。
- 重放、重复、过期、未来时间戳和乱序 ACK。
- Gateway 启动晚于 Mod、运行中重启、长时间断网。
- 消息队列满、统计帧接近上限、服务器关闭期间重连。
- 200 code point 与多字节 UTF-8 边界、emoji、控制字符、格式注入。
- 玩家改名后仍以 UUID 审计。
- QQ 昵称重复、超长或包含 Minecraft 格式字符。
- 专用服务器加载；客户端未安装模组仍可连接。
- `/qqmsg` 的权限、冷却及控制台行为。

测试分层：

1. 纯 JVM 单元测试。
2. 本地 TLS Gateway 集成测试。
3. NeoForge GameTest/专用服务器测试。
4. ATM10 测试服与 QQ Bot 插件联调。

## 12. 可观测性

日志和指标建议：

- 当前连接状态和最近一次状态变化原因。
- 重连次数、心跳延迟。
- 各方向 accepted/rejected/expired/duplicate 数量。
- 队列深度和丢弃数量。
- 最近一次统计成功时间。

日志只记录截断后的 `messageId`、类型、方向和结果。默认不记录完整聊天内容，
绝不记录 HMAC 密钥、签名、证书私钥或完整认证帧。

## 13. 审阅时需要确认

1. 模组名称已确定为 `unimx ServerLink`，模组 ID 为 `unimx_serverlink`，
   Java 根包为 `com.kningc.serverlink`。
2. Gateway 是扩展当前 Stats Receiver，还是部署为独立服务。
3. `/qqmsg` 是否允许所有玩家，默认方案是权限等级 0 加限流。
4. 游戏内与 QQ 群内的最终显示格式。
5. 是否接受首版“v1 统计短连接 + v2 聊天持久连接”并行，稳定后再合并。
6. 首期除聊天和统计外是否开启任何事件；建议全部保持关闭。
