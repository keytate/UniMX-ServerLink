package com.kningc.serverlink.chat;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public final class QqMessageCommand {
    private QqMessageCommand() {
    }

    public static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> create(
        String commandName,
        IntSupplier permissionLevel,
        Supplier<ChatService> chatService
    ) {
        return literal(commandName)
            .then(argument("message", StringArgumentType.greedyString())
                .executes(context -> execute(
                    context.getSource(),
                    StringArgumentType.getString(context, "message"),
                    permissionLevel.getAsInt(),
                    chatService
                )));
    }

    private static int execute(
        CommandSourceStack source,
        String message,
        int permissionLevel,
        Supplier<ChatService> chatService
    ) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("该命令只能由游戏内玩家执行"));
            return 0;
        }
        if (!source.hasPermission(permissionLevel)) {
            source.sendFailure(Component.literal("你没有使用该命令的权限"));
            return 0;
        }
        ChatService service = chatService.get();
        if (service == null) {
            source.sendFailure(Component.literal("QQ 消息功能未启用"));
            return 0;
        }
        ChatService.SendResult result = service.sendFromMinecraft(
            player.getUUID(), player.getGameProfile().getName(), message);
        switch (result) {
            case SENT -> source.sendSuccess(() -> Component.literal("消息已进入发送队列"), false);
            case CONNECTION_UNAVAILABLE -> source.sendFailure(Component.literal("Gateway 连接不可用"));
            case RATE_LIMITED -> source.sendFailure(Component.literal("发送过于频繁，请稍后再试"));
            case INVALID_MESSAGE -> source.sendFailure(Component.literal("消息为空、过长或包含非法字符"));
            case QUEUE_FULL -> source.sendFailure(Component.literal("发送队列已满，请稍后再试"));
        }
        return result == ChatService.SendResult.SENT ? 1 : 0;
    }
}
