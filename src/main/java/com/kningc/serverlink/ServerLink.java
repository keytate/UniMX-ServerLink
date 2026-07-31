package com.kningc.serverlink;

import com.kningc.serverlink.config.ServerLinkConfig;
import com.kningc.serverlink.chat.ChatService;
import com.kningc.serverlink.chat.QqMessageCommand;
import com.kningc.serverlink.config.ConfigValidator;
import com.kningc.serverlink.config.RuntimeConfig;
import com.kningc.serverlink.connection.ConnectionManager;
import com.kningc.serverlink.stats.OnlinePlayerSnapshotFactory;
import com.kningc.serverlink.stats.StatsScheduler;
import com.kningc.serverlink.stats.StatsSender;
import com.mojang.logging.LogUtils;
import java.time.Clock;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

@Mod(ServerLink.MOD_ID)
public final class ServerLink {
    public static final String MOD_ID = "unimx_serverlink";
    public static final Logger LOGGER = LogUtils.getLogger();
    private volatile RuntimeConfig runtimeConfig;
    private volatile ChatService chatService;
    private ConnectionManager connectionManager;
    private StatsSender statsSender;
    private StatsScheduler statsScheduler;

    public ServerLink(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, ServerLinkConfig.SPEC);
        NeoForge.EVENT_BUS.addListener(this::registerCommands);
        NeoForge.EVENT_BUS.addListener(this::serverStarted);
        NeoForge.EVENT_BUS.addListener(this::serverTick);
        NeoForge.EVENT_BUS.addListener(this::serverStopping);
        LOGGER.info("unimx ServerLink loaded; integrations will start after server configuration validation");
    }

    private void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(QqMessageCommand.create(
            "qqmsg",
            this::requiredPermissionLevel,
            () -> chatService
        ));
    }

    private int requiredPermissionLevel() {
        RuntimeConfig config = runtimeConfig;
        return config == null ? 4 : config.qqChat().requiredPermissionLevel();
    }

    private synchronized void serverStarted(ServerStartedEvent event) {
        try {
            runtimeConfig = ConfigValidator.load();
        } catch (IllegalStateException exception) {
            LOGGER.error("unimx ServerLink integrations are disabled: {}", exception.getMessage());
            return;
        }
        RuntimeConfig config = runtimeConfig;
        if (config.features().qqChat()) {
            chatService = new ChatService(
                config.qqChat(),
                event.getServer()::execute,
                text -> event.getServer().getPlayerList()
                    .broadcastSystemMessage(Component.literal(text), false),
                Clock.systemUTC()
            );
            connectionManager = new ConnectionManager(config, chatService);
            chatService.attach(connectionManager);
            connectionManager.start();
        }
        if (config.features().stats()) {
            statsSender = new StatsSender(config.gateway());
            statsSender.start();
            statsScheduler = new StatsScheduler(
                config.statsInterval(),
                new OnlinePlayerSnapshotFactory(config.serverId()),
                statsSender
            );
        }
        if (config.features().playerEvents() || config.features().deathEvents()
            || config.features().advancements() || config.features().serverLifecycle()
            || config.features().telemetry()) {
            LOGGER.warn("Optional event/telemetry feature flags are reserved for protocol extensions and are not active");
        }
        LOGGER.info("unimx ServerLink started (stats={}, qqChat={})",
            config.features().stats(), config.features().qqChat());
    }

    private void serverTick(ServerTickEvent.Post event) {
        StatsScheduler scheduler = statsScheduler;
        if (scheduler != null) {
            scheduler.tick(event.getServer());
        }
    }

    private synchronized void serverStopping(ServerStoppingEvent event) {
        chatService = null;
        statsScheduler = null;
        if (connectionManager != null) {
            connectionManager.close();
            connectionManager = null;
        }
        if (statsSender != null) {
            statsSender.close();
            statsSender = null;
        }
        runtimeConfig = null;
        LOGGER.info("unimx ServerLink stopped");
    }
}
