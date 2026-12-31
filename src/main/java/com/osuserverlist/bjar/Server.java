package com.osuserverlist.bjar;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.models.ConfigModels.ServerConfiguration;
import com.osuserverlist.bjar.models.engine.ProductionLevel;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.account.MailSettings;
import com.osuserverlist.bjar.modules.admin.ScoreRemovals;
import com.osuserverlist.bjar.modules.admin.ServerSettings;
import com.osuserverlist.bjar.modules.calculations.Performance;
import com.osuserverlist.bjar.modules.calculations.PpSettings;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;
import com.osuserverlist.bjar.modules.chat.ChatLog;
import com.osuserverlist.bjar.modules.irc.IrcGateway;
import com.osuserverlist.bjar.modules.irc.IrcPlayer;
import com.osuserverlist.bjar.modules.irc.IrcServer;
import com.osuserverlist.bjar.modules.main.Application.BuildInfo;
import com.osuserverlist.bjar.modules.main.BackgroundExecutor;
import com.osuserverlist.bjar.modules.main.Commands;
import com.osuserverlist.bjar.modules.main.GeoLocation;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.BanchoWebLogger;
import com.osuserverlist.bjar.modules.osu.ClientVersions;
import com.osuserverlist.bjar.modules.osu.OsuAPIHandler;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPacketRegistry;
import com.osuserverlist.bjar.modules.packets.ServerPacketEngine;
import com.osuserverlist.bjar.packets.server.UtilServerPackets.RestartPacket;
import com.osuserverlist.bjar.plugin.PluginHost;
import com.osuserverlist.bjar.server.AchievementManager;
import com.osuserverlist.bjar.server.ChannelManager;
import com.osuserverlist.bjar.server.MatchManager;
import com.osuserverlist.bjar.server.LazerPlayers;
import com.osuserverlist.bjar.server.PlayerManager;
import com.osuserverlist.bjar.server.scheduler.BotPresenceTask;
import com.osuserverlist.bjar.server.scheduler.PlayerCleanupTask;
import com.osuserverlist.bjar.server.scheduler.MapsetRefreshTask;
import com.osuserverlist.bjar.server.scheduler.RankSnapshotTask;
import com.osuserverlist.bjar.server.scheduler.SendChannelInfoTask;

import io.javalin.openapi.plugin.OpenApiPlugin;
import io.javalin.openapi.plugin.swagger.SwaggerPlugin;
import io.javalin.Javalin;
import lombok.Data;

public class Server {
    private static final Logger logger = LoggerFactory.getLogger(Server.class);

    public Player botPlayer;
    public IrcServer ircServer;
    public OsuAPIHandler osuAPIHandler;
    /** Replaced as a whole when somebody saves in the staff panel. */
    public volatile ServerConfiguration config = ServerConfiguration.load();
    public PlayerManager playerManager = new PlayerManager();
    public LazerPlayers lazerPlayers = new LazerPlayers(playerManager);
    public ChannelManager channelManager = new ChannelManager();
    public MatchManager matchManager = new MatchManager();
    public AchievementManager achievementManager = new AchievementManager();
    public ScheduledExecutorService executor = new BackgroundExecutor(6, "background");
    /** Asks osu! about one map after the other for a minute at a time, which would hold up everything else. */
    private final ScheduledExecutorService mapRefresher = new BackgroundExecutor(1, "map-refresh");
    public Performance performance = new Performance();
    public ServerConfig enviromentConfig = new ServerConfig();
    public PluginHost plugins = new PluginHost();

    protected Javalin app;

    public void start(Consumer<ServerConfig> configurer) {
        configurer.accept(enviromentConfig);
        ServerSettings.start(this);
        MailSettings.start();

        ClientPacketRegistry.registerDefaultHandlers();
        ServerPacketEngine.registerHandlers();

        osuAPIHandler = new OsuAPIHandler(enviromentConfig.getOsuApiKey());

        executor.scheduleAtFixedRate(new PlayerCleanupTask(), 0, 60, TimeUnit.SECONDS);
        executor.scheduleAtFixedRate(new SendChannelInfoTask(), 0, 8, TimeUnit.SECONDS);

        // One row per player and day feeds the rank graph on a profile. Six
        // hours apart is often enough that a restart cannot lose a whole day,
        // and a repeat within the same day just overwrites its own row.
        executor.scheduleAtFixedRate(new RankSnapshotTask(), 30, 6 * 60 * 60, TimeUnit.SECONDS);

        executor.scheduleWithFixedDelay(ClientVersions::refresh, 1, 1, TimeUnit.HOURS);
        executor.scheduleWithFixedDelay(ScoreRemovals::deleteExpired, 1, 60, TimeUnit.MINUTES);
        executor.scheduleWithFixedDelay(ChatLog::deleteExpired, 2, 60, TimeUnit.MINUTES);
        mapRefresher.scheduleWithFixedDelay(new MapsetRefreshTask(), 60, 5 * 60, TimeUnit.SECONDS);

        Player botPlayer = playerManager.getBotPlayer(1);

        playerManager.add(botPlayer);
        this.botPlayer = botPlayer;
        for (int id : enviromentConfig.getBotIds()) {
            Player another = id == 1 ? null : playerManager.getBotPlayer(id);
            if (another != null) {
                playerManager.add(another);
            }
        }

        executor.scheduleAtFixedRate(new BotPresenceTask(), 0, 60, TimeUnit.SECONDS);

        channelManager.populate();
        achievementManager.populate();

        Commands.registerAnnotatedHandlers("com.osuserverlist.bjar.commands");

        plugins.commands().forEach(Commands::registerPluginCommand);

        Commands.finalizeCommandRegistration();

        PpSettings.start(performance, enviromentConfig.getPerformanceCalculator());
        GeoLocation.loadProviderFromString(enviromentConfig.getGeoProvider());

        app = configureJavalin();

        app.start(enviromentConfig.getPort());
        plugins.scheduleJobs(executor);

        updateIrc();
        CrossServerBridge.start(this);
        executor.scheduleWithFixedDelay(lazerPlayers, 1, LazerPlayers.INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /** Starts or stops the IRC gateway when that is not what it is doing already. */
    public synchronized void updateIrc() {
        if (enviromentConfig.isIrcEnabled() == (ircServer != null)) {
            return;
        }
        CrossServerBridge.stop();

        if (ircServer != null) {
            IrcGateway.setServer(null);
            ircServer.stop();
            ircServer = null;
            return;
        }

        IrcServer next = new IrcServer();
        try {
            next.start(enviromentConfig.getIrcPort());
            ircServer = next;
            IrcGateway.setServer(next);
        } catch (Exception e) {
            logger.error("Failed to start IRC gateway on port <{}>", enviromentConfig.getIrcPort(), e);
        }
    }

    public void stop() {
        Long startTime = System.currentTimeMillis();
        playerManager.getAllSessions().forEach(player -> {
            player.sendPacket(new RestartPacket(10000));
        });
        waitForPlayers();

        CrossServerBridge.stop();

        if (ircServer != null) {
            ircServer.stop(); // Disconnect IRC clients and close the listener
        }

        if (app != null) {
            app.stop(); // Gracefully stop the Javalin server
        }
        mapRefresher.shutdownNow();
        executor.shutdown(); // Gracefully shutdown the executor service
        try {
            // Statistics and replays of the last scores are still being written, and the database is closed after this.
            executor.awaitTermination(4, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        plugins.stop();

        logger.info("Server stopped in <{} ms>", System.currentTimeMillis() - startTime);

    }

    /** The games fetch their messages themselves, so the last one needs a moment to arrive. Who misses it is told after the restart. */
    private void waitForPlayers() {
        long end = System.currentTimeMillis() + 2000;
        try {
            while (System.currentTimeMillis() < end && playerManager.getAllSessions().stream()
                    .anyMatch(player -> !(player instanceof IrcPlayer) && !player.getPacketStack().isEmpty())) {
                Thread.sleep(50);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Javalin configureJavalin() {
        return Javalin.create(config -> {
            config.routes.exception(Exception.class, (e, ctx) -> {
                logger.error("Unhandled exception while processing {} {}",
                        ctx.method(), ctx.path(), e);

                ctx.status(500).result("Internal Server Error");
            });

            // Javalin refuses a body over 1 MB by default, which is less than a
            // cropped banner or a decent avatar weighs, and answers 413 before any
            // handler runs. The uploads have their own, tighter checks, so this
            // only has to be above the largest of them.
            config.http.maxRequestSize = Math.max(8L, enviromentConfig.getBssMaxUploadSizeMb()) * 1024L * 1024L;

            config.concurrency.useVirtualThreads = true;
            config.requestLogger.http(new BanchoWebLogger());

            config.registerPlugin(new OpenApiPlugin(pluginConfig -> {
                pluginConfig.withDefinitionConfiguration((version, definition) -> {
                    definition.info(info -> info
                            .title("bancho.jar API")
                            .version(BuildInfo.VERSION)
                            .description("The web api for bancho.jar, an open-source osu! server implementation."));

                    final String finalApiUrl = "https://api." +  enviromentConfig.getDomain();
                    definition.server(server -> server.url(finalApiUrl).description("API Server"));
                });
            }));

            config.registerPlugin(new SwaggerPlugin(cfg -> {
                cfg.uiPath = "/api/docs";
            }));

            // Register annotated handlers for the web server
            WebEngine.registerDefaultHandlers(config, plugins.routes());

            // Live spectating from the website: server-sent events, one connection per viewer (see WebSpectate)
            config.routes.sse("/api/v1/spectate/stream", com.osuserverlist.bjar.modules.spectate.WebSpectate::stream);

            if (enviromentConfig.getLevel() == ProductionLevel.DEVELOPMENT) {
                config.bundledPlugins.enableRouteOverview("/routes");
                config.bundledPlugins.enableDevLogging();
            }
        });
    }

    @Data
    public class ServerConfig {
        private String domain;
        private int port;
        private ProductionLevel level;

        private String osuApiKey;

        private String performanceCalculator;
        private String geoProvider;

        private String searchEndpoint;
        private String dlEndpoint;
        private boolean ingameRegistrationEnabled;

        private String captchaProvider;
        private String captchaSecretKey;

        private int chatLogDays;
        /** Accounts that are always online and answer commands, besides the first one. */
        private int[] botIds = {};
        private boolean ircEnabled;
        private int ircPort;

        private boolean onlySendHelpDm;

        /** Beatmap Submission System. */
        private boolean bssEnabled;
        private int bssIdOffset;
        private int bssMaxPendingSets;
        private int bssMaxUploadSizeMb;

        /** When true, osu!direct (search and downloads) is a supporter perk. */
        private boolean donorOnlyDirect;
    }
}
