package com.osuserverlist.bjar.modules.main;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.osu.OsuMapDownloader;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;
import com.osuserverlist.bjar.plugin.OnlinePlayer;
import com.osuserverlist.bjar.plugin.PluginHost;

import io.github.classgraph.ClassGraph;
import lombok.AllArgsConstructor;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.server.LazerPlayer;

public class Commands {
    private static Logger logger = LoggerFactory.getLogger(BanchoCommandHandler.class);
    private static final Pattern LAZER_NP = Pattern.compile("^\u0001ACTION is [a-z ]+ \\[https?://[^ /]+/b/(\\d{1,10}) ");
    private static Map<String, CommandInfo> commandMap = new HashMap<>();

    @Retention(RetentionPolicy.RUNTIME)
    @Target({ ElementType.TYPE, ElementType.METHOD })
    public static @interface BanchoCommand {
        String name();
        CommandCategory category();
        boolean isHidden() default false;
        String description() default "";
        Privileges requiredPrivileges() default Privileges.UNRESTRICTED;
    }

    @AllArgsConstructor
    public static class Session {
        public Server server;
        private Set<Player> recievers;
        private String target;
        private Player sender;

        /** Whoever was written to, when that is a bot. */
        private Player bot() {
            Player asked = target.startsWith("#") ? null : server.playerManager.getByUsername(target);
            return asked != null && asked.isBot() ? asked : server.botPlayer;
        }

        public void sendAnswer(String message) {
            if (sender instanceof LazerPlayer && !target.startsWith("#")) {
                sendAnswerAsDm(sender, message);
                return;
            }
            for (Player player : recievers) {
                player.sendPacket(new SendMessagePacket(bot().getUsername(), message, target,
                        bot().getId()));
            }
            CrossServerBridge.publishChatMessage(target, bot().getId(), bot().getUsername(), message);
        }

        /**
         * Sends a message as a private message from BanchoBot to a single player,
         * regardless of the channel the command was invoked in.
         */
        public void sendAnswerAsDm(Player recipient, String message) {
            recipient.sendPacket(new SendMessagePacket(bot().getUsername(), message,
                    bot().getUsername(), bot().getId()));
        }
    }

    public static class BanchoCommandHandler {
        protected static Logger logger = LoggerFactory.getLogger(BanchoCommandHandler.class);

        public void handle(Player sender, Session session, String[] args) { }
    }

    public static void processCommand(Player sender, String commandLine, String target, Set<Player> recievers) {
        if (!(commandLine.startsWith("!") || commandLine.startsWith("/"))) {
            return;
        }

        String[] command = commandLine.split(" ");
        String commandName = command[0].toLowerCase();

        Server server = App.server;
        CommandInfo commandInfo = Commands.getCommand(commandName);
        Session session = new Session(server, recievers, target, sender);

        if (commandInfo == null) {
            session.sendAnswer("Unknown command: " + commandName + " use !help for a list of commands");
            return;
        }

        if (!Privileges.hasMask(sender.getServerPrivileges(), commandInfo.requiredPrivileges)) {
            session.sendAnswer("You don't have permission to use this command.");
            return;
        }

        if (sender instanceof LazerPlayer && commandInfo.name.equals("!mp")) {
            session.sendAnswer("Rooms of osu!(stable) cannot be managed from osu!(lazer). Use the room settings in the game.");
            return;
        }

        String[] args = new String[command.length - 1];
        System.arraycopy(command, 1, args, 0, args.length);

        commandInfo.handler.handle(sender, session, args);
    }

    public static void processNp(Player sender, String message) {
        // osu!(lazer) links the difficulty alone.
        Matcher single = LAZER_NP.matcher(message);
        if (single.find()) {
            long beatmapId = Long.parseLong(single.group(1));
            BeatmapEntity beatmap = BeatmapRepository.findById(beatmapId);
            sender.setLastNpBeatmapId(beatmapId);
            sender.setLastNpBeatmapSetId(beatmap == null ? 0 : beatmap.getSetId());
            return;
        }

        Pattern pattern = Pattern.compile("beatmapsets/(\\d+)#/(\\d+)");
        Matcher matcher = pattern.matcher(message);

        if (matcher.find()) {
            String beatmapId = matcher.group(2);
            String beatmapSetId = matcher.group(1);
            sender.setLastNpBeatmapId(Long.parseLong(beatmapId));
            sender.setLastNpBeatmapSetId(Long.parseLong(beatmapSetId));
        }
    }

    private static final Map<String, Mods> NP_MODS = Map.ofEntries(Map.entry("NoFail", Mods.NoFail), Map.entry("Easy", Mods.Easy),
            Map.entry("Hidden", Mods.Hidden), Map.entry("HardRock", Mods.HardRock), Map.entry("DoubleTime", Mods.DoubleTime),
            Map.entry("Nightcore", Mods.Nightcore), Map.entry("HalfTime", Mods.HalfTime), Map.entry("Flashlight", Mods.Flashlight),
            Map.entry("SpunOut", Mods.SpunOut), Map.entry("Relax", Mods.Relax), Map.entry("Autopilot", Mods.Relax2),
            Map.entry("SuddenDeath", Mods.SuddenDeath), Map.entry("Perfect", Mods.Perfect), Map.entry("FadeIn", Mods.FadeIn),
            Map.entry("Mirror", Mods.Mirror));

    /** The mods and the mode that the game writes behind the map: {@code ...] <osu!mania> +DoubleTime |7K|}. */
    static int[] npMode(String message, int mode) {
        String end = message.substring(message.lastIndexOf(']') + 1);
        int mods = 0;
        for (Map.Entry<String, Mods> mod : NP_MODS.entrySet()) {
            if (Pattern.compile("[+\\-~]" + mod.getKey() + "\\b").matcher(end).find()) {
                mods |= mod.getValue().getValue();
            }
        }
        if ((mods & Mods.Nightcore.getValue()) != 0) {
            mods |= Mods.DoubleTime.getValue();
        }
        if (end.contains("<Taiko>")) {
            mode = 1;
        } else if (end.contains("<CatchTheBeat>")) {
            mode = 2;
        } else if (end.contains("<osu!mania>")) {
            mode = 3;
        }
        return new int[] {mode, mods};
    }

    /** Whoever sends the bot a map with /np gets to know what it is worth. */
    public static void answerNp(Player sender, String message, String bot) {
        if (!message.startsWith("\u0001ACTION is ") || sender.getLastNpBeatmapId() == 0) {
            return;
        }
        long mapId = sender.getLastNpBeatmapId();
        int[] played = npMode(message, sender.getGameMode() % 4);
        Session session = new Session(App.server, Set.of(sender), bot, sender);
        // The file of the map may have to be fetched first.
        App.server.executor.submit(() -> {
            byte[] file = OsuMapDownloader.downloadMap(mapId);
            if (file == null || file.length == 0) {
                session.sendAnswerAsDm(sender, "The pp of this map cannot be worked out, its file is not available.");
                return;
            }
            BeatmapEntity map = BeatmapRepository.findById(mapId);
            StringBuilder answer = new StringBuilder();
            if (map != null) {
                answer.append(map.getArtist()).append(" - ").append(map.getTitle()).append(" [").append(map.getVersion()).append("]");
            }
            if (played[1] != 0) {
                answer.append(" +").append(String.join("", Mods.convertMods(played[1])));
            }
            for (double accuracy : new double[] {0.95, 0.98, 0.99, 1}) {
                double pp = App.server.performance.calculate(played[0], played[1], accuracy, file);
                answer.append(answer.isEmpty() ? "" : " | ").append(Math.round(accuracy * 100)).append("%: ").append(Math.round(pp)).append("pp");
            }
            if (map != null && map.getTotalLength() != null && map.getDiff() != null) {
                answer.append(String.format(java.util.Locale.ROOT, " | %d:%02d \u2605 %.2f", map.getTotalLength() / 60, map.getTotalLength() % 60, map.getDiff()));
            }
            session.sendAnswerAsDm(sender, answer.toString());
        });
    }

    public static void registerAnnotatedHandlers(String packageName) {
        try (var scan = new ClassGraph()
                .enableClassInfo()
                .enableAnnotationInfo()
                .acceptPackages(packageName)
                .scan()) {
            scan.getAllClasses().forEach(classInfo -> {
                Class<?> handlerClass = classInfo.loadClass();

                BanchoCommand classAnnotation = handlerClass.getAnnotation(BanchoCommand.class);
                boolean hasMethodCommands = false;

                for (Method method : handlerClass.getDeclaredMethods()) {
                    if (method.isAnnotationPresent(BanchoCommand.class)) {
                        hasMethodCommands = true;
                        break;
                    }
                }

                Object handlerInstance = null;

                if (classAnnotation != null || hasMethodCommands) {
                    try {
                        handlerInstance = handlerClass.getDeclaredConstructor().newInstance();
                    } catch (Exception e) {
                        logger.error("Error occurred while instantiating command handler for class: {}",
                                handlerClass.getName(), e);
                        return;
                    }
                }

                if (classAnnotation != null) {
                    registerCommand(classAnnotation, (BanchoCommandHandler) handlerInstance);
                }

                for (Method method : handlerClass.getDeclaredMethods()) {
                    BanchoCommand methodAnnotation = method.getAnnotation(BanchoCommand.class);

                    if (methodAnnotation == null) {
                        continue;
                    }

                    registerCommand(methodAnnotation, createMethodHandler(handlerInstance, method));
                }
            });
        }
    }

    /** Adds a chat command of a plugin, unless the server already has one with that name. */
    public static void registerPluginCommand(PluginHost.Command command) {
        String name = command.name().toLowerCase();
        BanchoCommandHandler handler = new BanchoCommandHandler() {
            @Override
            public void handle(Player sender, Session session, String[] args) {
                try {
                    command.command().run(new OnlinePlayer(sender), List.of(args), session::sendAnswer);
                } catch (RuntimeException | LinkageError e) {
                    logger.error("The plugin command <{}> failed", name, e);
                }
            }
        };

        if (commandMap.putIfAbsent(name, new CommandInfo(name, CommandCategory.MISC, false, command.description(),
                command.anyPrivilege(), handler)) != null) {
            logger.warn("The command <{}> already exists; the plugin's one is not used", name);
        }
    }

    private static void registerCommand(BanchoCommand commandAnnotation, BanchoCommandHandler handler) {
        String commandName = commandAnnotation.name();

        CommandInfo commandInfo = new CommandInfo(
                commandName,
                commandAnnotation.category(),
                commandAnnotation.isHidden(),
                commandAnnotation.description(),
                commandAnnotation.requiredPrivileges().getValue(),
                handler);

        commandMap.put(commandName, commandInfo);
    }

    private static BanchoCommandHandler createMethodHandler(Object handlerInstance, Method method) {
        method.setAccessible(true);

        BanchoCommandHandler handler = new BanchoCommandHandler() {
            @Override
            public void handle(
                    Player sender,
                    Session session,
                    String[] args) {
                try {
                    Object target = Modifier.isStatic(method.getModifiers()) ? null : handlerInstance;
                    method.invoke(target, sender, session, args);
                } catch (Exception e) {
                    logger.error(
                            "Error occurred while invoking command method {}#{}",
                            method.getDeclaringClass().getName(),
                            method.getName(),
                            e);
                }
            }
        };

        return handler;
    }

    public static void finalizeCommandRegistration() {
        logger.info("Loaded <{}> commands", commandMap.size());
    }

    public static Collection<CommandInfo> getAllCommands() {
        return commandMap.values();
    }

    public static CommandInfo getCommand(String name) {
        return commandMap.get(name);
    }

    @AllArgsConstructor
    public static class CommandInfo {
        public String name;
        public CommandCategory category;
        public boolean isHidden;
        public String description;
        public int requiredPrivileges;
        public BanchoCommandHandler handler;
    }

    public static enum CommandCategory {
        GENERAL,
        ADMINISTRATION,
        MODERATION,
        NOMINATION,
        FUN,
        MUSIC,
        MISC
    }

}
