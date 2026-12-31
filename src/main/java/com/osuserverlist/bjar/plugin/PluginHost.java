package com.osuserverlist.bjar.plugin;

import com.osuserverlist.shared.plugin.PluginFolder;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.pf4j.JarPluginManager;
import org.pf4j.PluginState;
import org.pf4j.PluginWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.shared.plugin.PluginFolder.Status;
import com.osuserverlist.bjar.plugin.api.AddressCheck;
import com.osuserverlist.bjar.plugin.api.BanchoCaller;
import com.osuserverlist.bjar.plugin.api.BanchoCommand;
import com.osuserverlist.bjar.plugin.api.BanchoContext;
import com.osuserverlist.bjar.plugin.api.BanchoExtension;
import com.osuserverlist.bjar.plugin.api.BanchoPlayer;
import com.osuserverlist.bjar.plugin.api.BanchoPluginRegistry;
import com.osuserverlist.bjar.plugin.api.ClientFlagCheck;
import com.osuserverlist.bjar.plugin.api.LoginAttempt;
import com.osuserverlist.bjar.plugin.api.LoginCheck;
import com.osuserverlist.bjar.plugin.api.LoginEvent;
import com.osuserverlist.bjar.plugin.api.NameCheck;
import com.osuserverlist.bjar.plugin.api.ScoreCheck;
import com.osuserverlist.bjar.plugin.api.ScoreEvent;
import com.osuserverlist.bjar.plugin.api.ScoreSubmission;
import com.osuserverlist.bjar.plugin.api.StableClient;

import io.javalin.http.Handler;

/**
 * Starts the bancho.jar parts of the installed plugins and passes the server's events to them.
 *
 * <p>Nothing a plugin does may stop the server: a jar that cannot start is logged and skipped, and an exception from a
 * listener stays here.</p>
 */
public final class PluginHost {

    private static final Logger logger = LoggerFactory.getLogger("Plugins");

    public record Route(String method, String path, Handler handler) {
    }

    public record Command(String name, String description, int anyPrivilege, BanchoCommand command) {
    }

    private record Job(String name, Duration every, Runnable task) {
    }

    private record StaffAction(String name, int anyPrivilege, BooleanSupplier available) {
    }

    /** Everything registered so far. One of these is filled per plugin and merged only when the plugin started. */
    private static final class Contributions {
        final List<Route> routes = new ArrayList<>();
        final List<Command> commands = new ArrayList<>();
        final List<Job> jobs = new ArrayList<>();
        final List<LoginCheck> loginChecks = new ArrayList<>();
        final List<ScoreCheck> scoreChecks = new ArrayList<>();
        final List<AddressCheck> addressChecks = new ArrayList<>();
        final List<NameCheck> nameChecks = new ArrayList<>();
        final List<Consumer<LoginEvent>> login = new ArrayList<>();
        final List<Consumer<ScoreEvent>> score = new ArrayList<>();
        final List<ClientFlagCheck> clientFlags = new ArrayList<>();
        final List<StaffAction> staffActions = new ArrayList<>();
        final List<BiFunction<Integer, String, String>> unrestrictNotices = new ArrayList<>();

        void addAll(Contributions other) {
            routes.addAll(other.routes);
            commands.addAll(other.commands);
            jobs.addAll(other.jobs);
            loginChecks.addAll(other.loginChecks);
            scoreChecks.addAll(other.scoreChecks);
            addressChecks.addAll(other.addressChecks);
            nameChecks.addAll(other.nameChecks);
            login.addAll(other.login);
            score.addAll(other.score);
            clientFlags.addAll(other.clientFlags);
            staffActions.addAll(other.staffActions);
            unrestrictNotices.addAll(other.unrestrictNotices);
        }
    }

    // Filled by start(), before the server accepts connections, and only read afterwards.
    private final Contributions all = new Contributions();
    private final List<BanchoExtension> running = new ArrayList<>();
    private JarPluginManager manager;

    /** @param services internal objects plugins may ask for, by their class */
    public void start(Path folder, UnaryOperator<String> env, Map<Class<?>, Object> services) {
        Map<String, Status> status = new LinkedHashMap<>();

        try {
            Files.createDirectories(folder);
            manager = PluginFolder.manager(folder, PluginFolder.readState(folder));
            manager.loadPlugins();
            manager.startPlugins();
        } catch (IOException | RuntimeException e) {
            logger.error("The plugins in <{}> could not be loaded", folder.toAbsolutePath(), e);
        }

        if (manager != null) {
            for (PluginWrapper plugin : manager.getPlugins()) {
                status.put(plugin.getPluginId(),
                        new Status(plugin.getDescriptor().getVersion(), startPlugin(plugin, folder, env, services)));
            }
        }

        PluginFolder.writeStatus(folder, "bancho", status);
        logger.info("Plugins: {}", status.isEmpty() ? "none installed" : status);
    }

    private String startPlugin(PluginWrapper plugin, Path folder, UnaryOperator<String> env, Map<Class<?>, Object> services) {
        String id = plugin.getPluginId();

        if (plugin.getPluginState() == PluginState.DISABLED) {
            return "disabled";
        }
        if (plugin.getPluginState() != PluginState.STARTED) {
            return "failed";
        }
        if (!PluginFolder.supported(plugin)) {
            logger.warn("<{}> needs a newer bancho.jar and was not started", id);
            return "failed";
        }

        Contributions own = new Contributions();
        List<BanchoExtension> extensions;

        try {
            extensions = PluginFolder.extensions(manager, id, BanchoExtension.class);
            Registry registry = new Registry(new Context(id, manager, folder.resolve("data").resolve(id), env, services), own);
            for (BanchoExtension extension : extensions) {
                extension.register(registry);
            }
        } catch (Exception | LinkageError e) {
            logger.error("<{}> failed to start and is not used", id, e);
            return "failed";
        }

        all.addAll(own);
        running.addAll(extensions);
        return extensions.isEmpty() ? "other-server" : "started";
    }

    public void stop() {
        for (BanchoExtension extension : running) {
            safely("onStop", extension::onStop);
        }
        running.clear();

        if (manager != null) {
            // Unloading also closes the jars, which Windows keeps locked otherwise.
            safely("stop", manager::unloadPlugins);
        }
    }

    public void scheduleJobs(ScheduledExecutorService executor) {
        for (Job job : all.jobs) {
            long millis = job.every().toMillis();
            executor.scheduleAtFixedRate(() -> safely("job " + job.name(), job.task()), millis, millis, TimeUnit.MILLISECONDS);
        }
    }

    public List<Route> routes() {
        return all.routes;
    }

    public List<Command> commands() {
        return all.commands;
    }

    /** Why a plugin does not let this player in, or null. */
    public String loginRefusal(LoginAttempt attempt) {
        return firstRefusal("loginCheck", all.loginChecks, check -> check.refusal(attempt));
    }

    /** Why a plugin does not want this score, or null. */
    public String scoreRefusal(ScoreSubmission score) {
        return firstRefusal("scoreCheck", all.scoreChecks, check -> check.refusal(score));
    }

    /** Why a plugin does not accept this address, or null. */
    public String addressRefusal(String ip) {
        return ip == null ? null : firstRefusal("addressCheck", all.addressChecks, check -> check.refusal(ip));
    }

    /** Why a plugin does not accept this name, or null. */
    public String nameRefusal(String name) {
        return firstRefusal("nameCheck", all.nameChecks, check -> check.refusal(name));
    }

    private static <T> String firstRefusal(String what, List<T> checks, Function<T, String> ask) {
        for (T check : checks) {
            try {
                String refusal = ask.apply(check);
                if (refusal != null) {
                    return refusal;
                }
            } catch (RuntimeException | LinkageError e) {
                logger.error("A plugin failed in {}", what, e);
            }
        }
        return null;
    }

    public void loggedIn(BanchoPlayer player, StableClient client) {
        LoginEvent event = new LoginEvent(player, client);
        all.login.forEach(listener -> safely("onLogin", () -> listener.accept(event)));
    }

    public void scoreStored(ScoreEvent event) {
        all.score.forEach(listener -> safely("onScore", () -> listener.accept(event)));
    }

    /** Whether a plugin dealt with the flags. */
    public boolean clientFlags(BanchoPlayer player, int flags) {
        for (ClientFlagCheck check : all.clientFlags) {
            try {
                if (check.handled(player, flags)) {
                    return true;
                }
            } catch (RuntimeException | LinkageError e) {
                logger.error("A plugin failed in clientFlags", e);
            }
        }
        return false;
    }

    /** The plugin actions a staff member with these privileges may use right now. */
    public List<String> staffActions(int privileges) {
        List<String> names = new ArrayList<>();
        for (StaffAction action : all.staffActions) {
            safely("staffAction " + action.name(), () -> {
                if ((privileges & action.anyPrivilege()) != 0 && action.available().getAsBoolean()) {
                    names.add(action.name());
                }
            });
        }
        return names;
    }

    /** What plugins have to say about a lifted restriction, or null. */
    public String unrestrictNotice(int userId, String playerName) {
        List<String> sentences = new ArrayList<>();
        for (BiFunction<Integer, String, String> notice : all.unrestrictNotices) {
            safely("unrestrictNotice", () -> {
                String sentence = notice.apply(userId, playerName);
                if (sentence != null) {
                    sentences.add(sentence);
                }
            });
        }
        return sentences.isEmpty() ? null : String.join(" ", sentences);
    }

    private static void safely(String what, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | LinkageError e) {
            logger.error("A plugin failed in {}", what, e);
        }
    }

    private record Context(String pluginId, JarPluginManager manager, Path folder, UnaryOperator<String> environment, Map<Class<?>, Object> services)
            implements BanchoContext {

        @Override
        public Logger logger() {
            return LoggerFactory.getLogger("Plugin/" + pluginId);
        }

        @Override
        public boolean running(String other) {
            PluginWrapper plugin = manager.getPlugin(other);
            return plugin != null && plugin.getPluginState() == PluginState.STARTED;
        }

        @Override
        public String env(String key, String fallback) {
            String value = environment.apply(key);
            return value == null || value.isBlank() ? fallback : value;
        }

        @Override
        public Path dataDir() {
            try {
                return Files.createDirectories(folder);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public Properties settings() {
            Properties properties = new Properties();
            Path file = folder.resolve("settings.properties");
            if (Files.exists(file)) {
                try (Reader reader = Files.newBufferedReader(file)) {
                    properties.load(reader);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return properties;
        }

        @Override
        public <T> T service(Class<T> type) {
            Object service = services.get(type);
            if (service == null) {
                throw new IllegalArgumentException("bancho.jar does not offer <" + type.getName() + ">");
            }
            return type.cast(service);
        }

        @Override
        public BanchoCaller caller(io.javalin.http.Context request) {
            OAuthToken token = ApiAuth.optional(request);
            if (token == null || !Privileges.hasAll(token.getPrivileges(), Privileges.UNRESTRICTED, Privileges.VERIFIED)) {
                return null;
            }
            return new BanchoCaller(token.getUserId(), token.getUsername(), token.getPrivileges());
        }

        @Override
        public Instant grantSupporter(int userId, int days, String reason) {
            if (days < 1) {
                throw new IllegalArgumentException("Supporter needs at least one day, not <" + days + ">");
            }
            long end = AdminActions.giveDonator(0, userId, Duration.ofDays(days).toSeconds(), reason);
            if (end < 0) {
                throw new IllegalArgumentException("There is no account <" + userId + ">");
            }
            return Instant.ofEpochSecond(end);
        }

        @Override
        public boolean restrict(int userId, String reason) {
            return AdminActions.restrict(0, userId, reason);
        }

        @Override
        public boolean note(int userId, String text) {
            return AdminActions.note(0, userId, text);
        }
    }

    private record Registry(BanchoContext context, Contributions own) implements BanchoPluginRegistry {

        @Override
        public BanchoPluginRegistry route(String method, String path, Handler handler) {
            own.routes.add(new Route(method, path, handler));
            return this;
        }

        @Override
        public BanchoPluginRegistry command(String name, String description, int anyPrivilege, BanchoCommand command) {
            own.commands.add(new Command(name, description, anyPrivilege, command));
            return this;
        }

        @Override
        public BanchoPluginRegistry job(String name, Duration every, Runnable task) {
            if (every.toMillis() < 1) {
                throw new IllegalArgumentException("The job <" + name + "> needs an interval");
            }
            own.jobs.add(new Job(name, every, task));
            return this;
        }

        @Override
        public BanchoPluginRegistry loginCheck(LoginCheck check) {
            own.loginChecks.add(check);
            return this;
        }

        @Override
        public BanchoPluginRegistry scoreCheck(ScoreCheck check) {
            own.scoreChecks.add(check);
            return this;
        }

        @Override
        public BanchoPluginRegistry addressCheck(AddressCheck check) {
            own.addressChecks.add(check);
            return this;
        }

        @Override
        public BanchoPluginRegistry nameCheck(NameCheck check) {
            own.nameChecks.add(check);
            return this;
        }

        @Override
        public BanchoPluginRegistry onLogin(Consumer<LoginEvent> listener) {
            own.login.add(listener);
            return this;
        }

        @Override
        public BanchoPluginRegistry onScore(Consumer<ScoreEvent> listener) {
            own.score.add(listener);
            return this;
        }

        @Override
        public BanchoPluginRegistry clientFlags(ClientFlagCheck check) {
            own.clientFlags.add(check);
            return this;
        }

        @Override
        public BanchoPluginRegistry staffAction(String action, int anyPrivilege, BooleanSupplier available) {
            own.staffActions.add(new StaffAction(action, anyPrivilege, available));
            return this;
        }

        @Override
        public BanchoPluginRegistry unrestrictNotice(BiFunction<Integer, String, String> notice) {
            own.unrestrictNotices.add(notice);
            return this;
        }
    }
}
