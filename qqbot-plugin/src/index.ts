import {
  definePlugin,
  PLUGIN_API_VERSION
} from "@qq-bot/plugin-sdk";
import {
  parseConfig,
  sanitizeText,
  type ServerLinkPluginConfig
} from "./config.js";
import {
  GatewayUnavailableError,
  ServerLinkGateway
} from "./gateway.js";
import {
  formatPlayerStats,
  formatServerStats
} from "./stats-format.js";

export {
  canonicalJson,
  createEnvelope,
  frameEnvelope,
  parseAck,
  parseEnvelope,
  ProtocolError,
  signEnvelope,
  signingBytes,
  verifyEnvelope
} from "./protocol.js";
export {
  formatMessage,
  parseConfig,
  sanitizeText
} from "./config.js";
export {
  BridgeConnection,
  GatewayUnavailableError,
  ServerLinkGateway
} from "./gateway.js";
export {
  frameV1Ack,
  parseV1Snapshot,
  StatsReceiver,
  verifyV1Snapshot
} from "./stats-receiver.js";

export function createServerLinkPlugin() {
  return definePlugin({
    name: "unimx-serverlink",
    version: "0.2.1",
    apiVersion: PLUGIN_API_VERSION,
    description: "连接 unimx ServerLink 模组与 QQ 群聊",
    help: {
      title: "Minecraft 群聊互通",
      description: "通过 /mcmsg 在 QQ 群与 Minecraft 服务器之间发送消息",
      order: 30
    },
    configuration: {
      parse: parseConfig
    },
    setup(context) {
      const config = context.config as unknown as ServerLinkPluginConfig;
      const gateway = new ServerLinkGateway(
        config,
        context.messages,
        context.store,
        context.logger
      );

      context.events.on("bot.ready", () => gateway.start());
      context.events.on("bot.stopping", () => gateway.stop());

      context.commands.register({
        name: "mcmsg",
        aliases: ["服内消息"],
        description: "向当前群绑定的 Minecraft 服务器发送消息",
        usage: "<内容>",
        examples: [
          { args: "大家好", description: "把“大家好”发送到服务器" }
        ],
        cooldownMs: 3_000,
        async execute(command) {
          if (command.message.scope !== "group") {
            await command.reply("该命令只能在已绑定的 QQ 群中使用。");
            return;
          }
          const binding = gateway.bindingForConversation(
            command.message.conversationId
          );
          if (!binding) {
            await command.reply("当前 QQ 群没有绑定 Minecraft 服务器。");
            return;
          }
          let text: string;
          let senderName: string;
          try {
            text = sanitizeText(
              command.rawArgs.trim(),
              "消息",
              config.maxCodePoints,
              config.maxTextBytes
            );
            senderName = sanitizeText(
              command.message.author.name ?? command.message.author.id,
              "昵称",
              64,
              256
            );
          } catch (error) {
            await command.reply(
              error instanceof Error ? error.message : "消息格式无效。"
            );
            return;
          }
          try {
            const ack = await gateway.sendToMinecraft(
              binding,
              command.message.author.id,
              senderName,
              text
            );
            if (ack.status === "accepted" || ack.status === "duplicate") {
              await command.reply("消息已发送到 Minecraft 服务器。");
            } else if (ack.status === "busy") {
              await command.reply("服务器消息队列正忙，请稍后再试。");
            } else {
              await command.reply(
                `服务器拒绝了这条消息（${ack.reasonCode || ack.status}）。`
              );
            }
          } catch (error) {
            const unavailable = error instanceof GatewayUnavailableError;
            context.logger.warn(
              {
                serverId: binding.serverId,
                error: error instanceof Error ? error.name : "UnknownError"
              },
              "QQ to Minecraft delivery failed"
            );
            await command.reply(
              unavailable
                ? "Minecraft 服务器当前未连接，请稍后再试。"
                : "消息发送失败，请稍后再试。"
            );
          }
        }
      });

      context.commands.register({
        name: "mcbridge",
        description: "查看当前群绑定的 Minecraft 互通连接状态",
        async execute(command) {
          if (command.message.scope !== "group") {
            await command.reply("该命令只能在 QQ 群中使用。");
            return;
          }
          const binding = gateway.bindingForConversation(
            command.message.conversationId
          );
          if (!binding) {
            await command.reply("当前 QQ 群没有绑定 Minecraft 服务器。");
            return;
          }
          const ready = gateway.status(binding.serverId) === "ready";
          await command.reply(
            `${binding.serverId}：${ready ? "🟢 已连接" : "🔴 未连接"}`
          );
        }
      });

      context.commands.register({
        name: "mcstats",
        aliases: ["服内统计"],
        description: "查看当前群绑定服务器的统计排行榜或玩家统计",
        usage: "[玩家名或 UUID]",
        examples: [
          { description: "查看服务器各项统计前 5 名" },
          { args: "Steve", description: "查看 Steve 的统计" }
        ],
        async execute(command) {
          if (command.message.scope !== "group") {
            await command.reply("该命令只能在 QQ 群中使用。");
            return;
          }
          const binding = gateway.bindingForConversation(
            command.message.conversationId
          );
          if (!binding) {
            await command.reply("当前 QQ 群没有绑定 Minecraft 服务器。");
            return;
          }
          const stats = await gateway.getStats(binding.serverId);
          if (!stats) {
            await command.reply("尚未收到该服务器的统计快照。");
            return;
          }
          const query = command.rawArgs.trim().toLocaleLowerCase("en-US");
          if (!query) {
            await command.reply(formatServerStats(stats));
            return;
          }
          const player = Object.values(stats.players)
            .filter(
              (candidate) =>
                candidate.uuid.toLocaleLowerCase("en-US") === query ||
                candidate.name.toLocaleLowerCase("en-US") === query
            )
            .sort((left, right) => right.updatedAt - left.updatedAt)[0];
          await command.reply(
            player
              ? formatPlayerStats(player)
              : `没有找到玩家“${command.rawArgs.trim()}”的统计记录。`
          );
        }
      });

      context.navigation.register({
        items: [
          {
            id: "mcmsg",
            label: "发送服内消息",
            command: "mcmsg",
            args: "大家好",
            description: "向绑定的 Minecraft 服务器发送消息",
            featured: true,
            scopes: ["group"],
            surfaces: ["message", "panel"]
          },
          {
            id: "mcbridge",
            label: "互通状态",
            command: "mcbridge",
            description: "查看服务器连接状态",
            scopes: ["group"],
            surfaces: ["message", "panel"]
          },
          {
            id: "mcstats",
            label: "服务器统计",
            command: "mcstats",
            description: "查看服务器排行榜或玩家统计",
            scopes: ["group"],
            surfaces: ["message", "panel"]
          }
        ]
      });

      return () => gateway.stop();
    }
  });
}

export default createServerLinkPlugin();
