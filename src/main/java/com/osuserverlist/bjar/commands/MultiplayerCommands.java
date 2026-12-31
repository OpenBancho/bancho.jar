package com.osuserverlist.bjar.commands;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.essentials.Channel;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.models.osu.match.MatchScoringType;
import com.osuserverlist.bjar.models.osu.match.MatchSpecialMode;
import com.osuserverlist.bjar.models.osu.match.MatchTeamType;
import com.osuserverlist.bjar.models.osu.match.MatchTeams;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.irc.IrcPlayer;
import com.osuserverlist.bjar.modules.main.Commands.BanchoCommand;
import com.osuserverlist.bjar.modules.main.Commands.BanchoCommandHandler;
import com.osuserverlist.bjar.modules.main.Commands.CommandCategory;
import com.osuserverlist.bjar.modules.main.Commands.Session;
import com.osuserverlist.bjar.modules.multiplayer.MatchHistory;
import com.osuserverlist.bjar.modules.multiplayer.Pick;
import com.osuserverlist.bjar.modules.multiplayer.Scrim;
import com.osuserverlist.bjar.modules.tournament.Tournaments;
import com.osuserverlist.bjar.repos.TournamentRepository;
import com.osuserverlist.bjar.packets.client.MatchLobbyPackets;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelInfoPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelJoinSuccessPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchAbortPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchChangePasswordPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchTransferHostPacket;
import com.osuserverlist.bjar.packets.server.UtilServerPackets.GetAttentionPacket;
import com.osuserverlist.bjar.repos.PoolRepository;
import com.osuserverlist.bjar.repos.PoolRepository.Pool;
import com.osuserverlist.bjar.server.MatchManager;

@BanchoCommand(
        name = "!mp",
        category = CommandCategory.GENERAL,
        description = "Multiplayer commands.",
        isHidden = true
)
public class MultiplayerCommands extends BanchoCommandHandler {

    private static final int MAX_NAME_LENGTH = 50;

    public record MultiplayerCommandInfo(String name, String description, Privileges requiredPrivileges) {}

    private record MultiplayerCommandEntry(String name, Method method, String description,
                                            Privileges requiredPrivileges, boolean hostOrRef, boolean outsideMatch) {}

    private static final Map<String, MultiplayerCommandEntry> COMMANDS = Arrays
            .stream(MultiplayerCommands.class.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(MultiplayerCommand.class))
            .collect(Collectors.toMap(
                    method -> method.getAnnotation(MultiplayerCommand.class).name().toLowerCase(),
                    method -> {
                        MultiplayerCommand annotation = method.getAnnotation(MultiplayerCommand.class);
                        return new MultiplayerCommandEntry(annotation.name(), method, annotation.description(),
                                annotation.requiredPrivileges(), annotation.hostOrRef(), annotation.outsideMatch());
                    }));

    /** Returns every registered !mp sub-command, sorted alphabetically by name. */
    public static List<MultiplayerCommandInfo> getCommands() {
        return COMMANDS.values().stream()
                .map(entry -> new MultiplayerCommandInfo(entry.name(), entry.description(), entry.requiredPrivileges()))
                .sorted(Comparator.comparing(MultiplayerCommandInfo::name))
                .toList();
    }

    @Override
    public void handle(Player sender, Session session, String[] args) {
        if (args.length == 0) {
            session.sendAnswer("No command specified.");
            return;
        }

        MultiplayerCommandEntry commandEntry = COMMANDS.get(args[0].toLowerCase());
        if (commandEntry == null) {
            session.sendAnswer("Unknown command: !mp " + args[0]);
            return;
        }

        Match match = session.server.matchManager.matchOf(sender);
        if (match == null && !commandEntry.outsideMatch()) {
            session.sendAnswer("You are not in a match.");
            return;
        }

        Privileges req = commandEntry.requiredPrivileges();
        if (req != Privileges.NONE && !Privileges.has(sender.getServerPrivileges(), req)) {
            session.sendAnswer("You do not have permission to use this command.");
            return;
        }

        if (commandEntry.hostOrRef() && !isHostOrRefereeOrStaff(sender, match)) {
            session.sendAnswer("Only the host, a referee, or staff can use this command.");
            return;
        }

        String[] remainingArgs = Arrays.copyOfRange(args, 1, args.length);
        try {
            commandEntry.method().invoke(this, sender, session, remainingArgs, match);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Failed to execute multiplayer command: " + args[0], e);
        }
    }

    private boolean isHostOrRefereeOrStaff(Player sender, Match match) {
        return match.getHostId() == sender.getId()
                || match.getRefereeIds().contains(sender.getId())
                || Privileges.hasAny(sender.getServerPrivileges(),
                        Privileges.TOURNEY_MANAGER, Privileges.MODERATOR, Privileges.ADMINISTRATOR, Privileges.DEVELOPER);
    }

    @MultiplayerCommand(
            name = "make",
            description = "Opens a room without playing in it, and makes you its referee.",
            outsideMatch = true
    )
    public void make(Player sender, Session session, String[] args, Match match) {
        String name = String.join(" ", args).trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            session.sendAnswer("Usage: !mp make <name of up to " + MAX_NAME_LENGTH + " characters>");
            return;
        }
        // shortcut: one room each, more needs a way to say in which chat a command was typed
        Match own = session.server.matchManager.getByFilter(m -> m.getOwnerId() == sender.getId());
        if (match != null || own != null) {
            session.sendAnswer("You are already in a match or run one (#mp_" + (match != null ? match : own).getMatchId() + ").");
            return;
        }

        Match room = Match.empty(name);
        room.setOwnerId(sender.getId());
        room.getRefereeIds().add(sender.getId());
        session.server.matchManager.open(room);
        room.enqueUpdate();
        joinChat(sender, room);
        session.sendAnswer("Created the room " + name + ". Its chat is #mp_" + room.getMatchId()
                + (sender instanceof IrcPlayer ? ", join it to give commands." : "."));
    }

    /** Lets somebody into the chat of a match without a seat. IRC clients join it by themselves. */
    public static void joinChat(Player player, Match match) {
        if (player instanceof IrcPlayer) {
            return;
        }
        Channel channel = App.server.channelManager.get("#multi_" + match.getMatchId());
        App.server.channelManager.forceJoinChannel(channel.getName(), player);
        player.sendPacket(new ChannelJoinSuccessPacket(channel.getAlias()));
        player.sendPacket(new ChannelInfoPacket(channel.getAlias(), channel.getDescription(), channel.getPlayerCount()));
    }

    @MultiplayerCommand(
            name = "close",
            description = "Closes the room and puts everybody out.",
            hostOrRef = true
    )
    public void close(Player sender, Session session, String[] args, Match match) {
        session.sendAnswer("Closed the room.");
        session.server.matchManager.close(match);
    }

    @MultiplayerCommand(
            name = "name",
            description = "Renames the room.",
            hostOrRef = true
    )
    public void name(Player sender, Session session, String[] args, Match match) {
        String name = String.join(" ", args).trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            session.sendAnswer("Usage: !mp name <name of up to " + MAX_NAME_LENGTH + " characters>");
            return;
        }
        match.setRoomName(name);
        match.enqueUpdate();
        session.sendAnswer("Renamed the room to " + name + ".");
    }

    @MultiplayerCommand(
            name = "password",
            description = "Sets the password of the room, or removes it.",
            hostOrRef = true
    )
    public void password(Player sender, Session session, String[] args, Match match) {
        String password = String.join(" ", args).trim();
        if (password.length() > MAX_NAME_LENGTH) {
            session.sendAnswer("The password can have up to " + MAX_NAME_LENGTH + " characters.");
            return;
        }
        match.setRoomPassword(password);
        match.sendPacket(new MatchChangePasswordPacket(password));
        match.enqueUpdate();
        session.sendAnswer(password.isEmpty() ? "Removed the password." : "Changed the password.");
    }

    @MultiplayerCommand(
            name = "size",
            description = "Sets how many slots are open.",
            hostOrRef = true
    )
    public void size(Player sender, Session session, String[] args, Match match) {
        Integer size = number(args, 0, 1, Match.MAX_SLOTS);
        if (size == null) {
            session.sendAnswer("Usage: !mp size <1-" + Match.MAX_SLOTS + ">");
            return;
        }
        synchronized (match) {
            match.resize(size);
            match.enqueUpdate();
        }
        session.sendAnswer("Changed the size to " + size + ".");
    }

    @MultiplayerCommand(
            name = "move",
            description = "Moves a player to another slot.",
            hostOrRef = true
    )
    public void move(Player sender, Session session, String[] args, Match match) {
        Integer slot = number(args, args.length - 1, 1, Match.MAX_SLOTS);
        if (args.length < 2 || slot == null) {
            session.sendAnswer("Usage: !mp move <player> <1-" + Match.MAX_SLOTS + ">");
            return;
        }
        Player target = findPlayerInMatch(match, allButLast(args));
        if (target == null) {
            session.sendAnswer("Player not found in the match.");
            return;
        }
        synchronized (match) {
            Integer from = match.getSlotIndex(target);
            if (from == null || !match.move(from, slot - 1)) {
                session.sendAnswer("Slot " + slot + " is taken or locked.");
                return;
            }
            match.enqueUpdate();
        }
        session.sendAnswer("Moved " + target.getUsername() + " to slot " + slot + ".");
    }

    @MultiplayerCommand(
            name = "team",
            description = "Puts a player in a team.",
            hostOrRef = true
    )
    public void team(Player sender, Session session, String[] args, Match match) {
        String color = args.length < 2 ? "" : args[args.length - 1].toLowerCase();
        if (!color.equals("red") && !color.equals("blue")) {
            session.sendAnswer("Usage: !mp team <player> <red|blue>");
            return;
        }
        if (!match.hasTeams()) {
            session.sendAnswer("This match has no teams. Turn them on with !mp set 2.");
            return;
        }
        Player target = findPlayerInMatch(match, allButLast(args));
        MatchSlot slot = target == null ? null : match.getSlot(target);
        if (slot == null) {
            session.sendAnswer("Player not found in the match.");
            return;
        }
        slot.setTeam(color.equals("red") ? MatchTeams.RED.byteValue : MatchTeams.BLUE.byteValue);
        match.enqueUpdate();
        session.sendAnswer("Moved " + target.getUsername() + " to team " + color + ".");
    }

    @MultiplayerCommand(
            name = "set",
            description = "Sets the team mode, and if given how is scored and the size.",
            hostOrRef = true
    )
    public void set(Player sender, Session session, String[] args, Match match) {
        Integer teams = number(args, 0, 0, 3);
        Integer scoring = args.length < 2 ? Integer.valueOf(match.getScoringType().value) : number(args, 1, 0, 3);
        Integer size = args.length < 3 ? Integer.valueOf(0) : number(args, 2, 1, Match.MAX_SLOTS);
        if (teams == null || scoring == null || size == null) {
            session.sendAnswer("Usage: !mp set <teams: 0 head to head, 1 tag co-op, 2 team vs, 3 tag team vs>"
                    + " [scoring: 0 score, 1 accuracy, 2 combo, 3 score v2] [size]");
            return;
        }
        synchronized (match) {
            match.changeTeamType(MatchTeamType.byByte(teams.byteValue()));
            match.setScoringType(MatchScoringType.byByte(scoring.byteValue()));
            if (size > 0) {
                match.resize(size);
            }
            match.enqueUpdate();
        }
        session.sendAnswer("Changed the settings to " + match.getTeamType() + ", " + match.getScoringType() + ".");
    }

    @MultiplayerCommand(
            name = "addref",
            description = "Lets a player referee the match.",
            hostOrRef = true
    )
    public void addref(Player sender, Session session, String[] args, Match match) {
        Player target = session.server.playerManager.getByUsername(String.join(" ", args).trim());
        if (target == null || target.isBot()) {
            session.sendAnswer("Player not found. Usage: !mp addref <player>");
            return;
        }
        match.getRefereeIds().add(target.getId());
        if (session.server.matchManager.matchOf(target) == null) {
            joinChat(target, match);
        }
        session.sendAnswer(target.getUsername() + " is now a referee of #mp_" + match.getMatchId() + ".");
    }

    @MultiplayerCommand(
            name = "removeref",
            description = "Takes the referee role away from a player.",
            hostOrRef = true
    )
    public void removeref(Player sender, Session session, String[] args, Match match) {
        Player target = session.server.playerManager.getByUsername(String.join(" ", args).trim());
        if (target == null || target.getId() == match.getOwnerId() || !match.getRefereeIds().remove(target.getId())) {
            session.sendAnswer("No such referee, or they opened the room. Usage: !mp removeref <player>");
            return;
        }
        session.sendAnswer(target.getUsername() + " is no longer a referee.");
    }

    @MultiplayerCommand(
            name = "listrefs",
            description = "Lists the referees of the match."
    )
    public void listrefs(Player sender, Session session, String[] args, Match match) {
        String names = match.getRefereeIds().stream().map(session.server.playerManager::getById)
                .filter(Objects::nonNull).map(Player::getUsername).collect(Collectors.joining(", "));
        session.sendAnswer(names.isEmpty() ? "No referee is online." : "Referees: " + names);
    }

    @MultiplayerCommand(
            name = "ban",
            description = "Kicks a player and keeps them from coming back.",
            hostOrRef = true
    )
    public void ban(Player sender, Session session, String[] args, Match match) {
        Player target = session.server.playerManager.getByUsername(String.join(" ", args).trim());
        if (target == null || target.isBot() || target.getId() == sender.getId()
                || isHostOrRefereeOrStaff(target, match)) {
            session.sendAnswer("Player not found, or not one you can ban. Usage: !mp ban <player>");
            return;
        }
        match.getBannedIds().add(target.getId());
        if (target.getMatch() == match) {
            session.server.matchManager.kick(match, target);
        }
        session.sendAnswer("Banned " + target.getUsername() + " from the match.");
    }

    private static String allButLast(String[] args) {
        return String.join(" ", Arrays.copyOf(args, args.length - 1)).trim();
    }

    /** The argument as a number within the bounds, or null. */
    private static Integer number(String[] args, int index, int min, int max) {
        try {
            int number = Integer.parseInt(args[index]);
            return number < min || number > max ? null : number;
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    @MultiplayerCommand(
            name = "start",
            description = "Starts the match immediately or after a countdown.",
            hostOrRef = true
    )
    public void start(Player sender, Session session, String[] args, Match match) {
        if (match.isInProgress()) {
            session.sendAnswer("The match is already in progress.");
            return;
        }
        if (match.getPlayers().isEmpty() || match.getBeatmapId() <= 0) {
            session.sendAnswer("The match needs players and a beatmap first.");
            return;
        }

        if (args.length == 0) {
            session.server.matchManager.startGame(match);
            session.sendAnswer("Match started.");
            return;
        }

        int seconds;
        try {
            seconds = Integer.parseInt(args[0]);
        } catch (NumberFormatException e) {
            session.sendAnswer("Usage: !mp start [seconds]");
            return;
        }
        if (seconds <= 0 || seconds > 300) {
            session.sendAnswer("Countdown must be between 1 and 300 seconds.");
            return;
        }

        cancelTimer(match);
        session.sendAnswer("Match starts in " + seconds + " seconds.");
        ScheduledFuture<?> future = session.server.executor.schedule(() -> {
            match.setStartTimerTask(null);
            if (!match.isInProgress() && !match.getPlayers().isEmpty()) {
                session.server.matchManager.startGame(match);
                session.sendAnswer("Match started!");
            }
        }, seconds, TimeUnit.SECONDS);
        match.setStartTimerTask(future);
    }

    @MultiplayerCommand(
            name = "abort",
            description = "Aborts the current match in progress.",
            hostOrRef = true
    )
    public void abort(Player sender, Session session, String[] args, Match match) {
        cancelTimer(match);
        if (!match.isInProgress()) {
            session.sendAnswer("No match is currently in progress.");
            return;
        }
        synchronized (match) {
            match.setInProgress(false);
            for (MatchSlot slot : match.getSlots()) {
                if (slot.getStatus() == SlotStatus.PLAYING.byteValue) {
                    slot.setStatus(SlotStatus.NOT_READY.byteValue);
                    slot.prepareGame();
                }
            }
            match.sendPacket(new MatchAbortPacket());
            match.enqueUpdate();
        }
        session.sendAnswer("Match aborted.");
    }

    @MultiplayerCommand(
            name = "map",
            description = "Changes the match beatmap.",
            hostOrRef = true
    )
    public void map(Player sender, Session session, String[] args, Match match) {
        if (args.length == 0) {
            session.sendAnswer("Usage: !mp map <beatmapId> [mode]");
            return;
        }
        long beatmapId;
        try {
            beatmapId = Long.parseLong(args[0]);
        } catch (NumberFormatException e) {
            session.sendAnswer("Invalid beatmap id.");
            return;
        }
        BeatmapEntity beatmap = session.server.osuAPIHandler.getBeatmapById(beatmapId);
        if (beatmap == null) {
            session.sendAnswer("Beatmap not found: " + beatmapId);
            return;
        }
        Integer mode = null;
        if (args.length >= 2) {
            try {
                int parsedMode = Integer.parseInt(args[1]);
                if (parsedMode >= 0 && parsedMode <= 3) {
                    mode = parsedMode;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        choose(match, beatmap, mode);
        match.enqueUpdate();
        session.sendAnswer("Changed beatmap to " + beatmap.toEmbed());
    }

    /** @param mode null for the one the beatmap is made for */
    private static void choose(Match match, BeatmapEntity beatmap, Integer mode) {
        synchronized (match) {
            match.setBeatmapId(beatmap.getId().intValue());
            match.setBeatmapChecksum(beatmap.getMd5());
            match.setBeatmapName(beatmap.getArtist() + " - " + beatmap.getTitle() + " [" + beatmap.getVersion() + "]");
            match.setMode(mode != null ? mode : beatmap.getMode() != null ? beatmap.getMode() : match.getMode());
            for (MatchSlot slot : match.getSlots()) {
                if (slot.getStatus() == SlotStatus.READY.byteValue) {
                    slot.setStatus(SlotStatus.NOT_READY.byteValue);
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // map pools
    // ------------------------------------------------------------------

    @MultiplayerCommand(
            name = "loadpool",
            description = "Plays the match with a map pool.",
            hostOrRef = true
    )
    public void loadpool(Player sender, Session session, String[] args, Match match) {
        String name = String.join(" ", args).trim();
        Pool pool = name.isEmpty() ? null : PoolRepository.find(name);
        // A secret pool is not even confirmed to exist.
        if (pool == null || !pool.released() && !PoolRepository.mayManage(sender.getServerPrivileges())) {
            session.sendAnswer("Pool not found. Usage: !mp loadpool <name>");
            return;
        }
        match.setPool(pool);
        match.getBannedPicks().clear();
        session.sendAnswer("Loaded the pool " + pool.name() + " with " + pool.maps() + " beatmaps. Choose one with !mp pick <like NM1>.");
    }

    @MultiplayerCommand(
            name = "unloadpool",
            description = "Plays on without the map pool.",
            hostOrRef = true
    )
    public void unloadpool(Player sender, Session session, String[] args, Match match) {
        if (match.getPool() == null) {
            session.sendAnswer("No pool is loaded.");
            return;
        }
        match.setPool(null);
        match.getBannedPicks().clear();
        session.sendAnswer("Removed the pool.");
    }

    @MultiplayerCommand(
            name = "pool",
            description = "Lists the picks of the loaded map pool."
    )
    public void pool(Player sender, Session session, String[] args, Match match) {
        if (match.getPool() == null) {
            session.sendAnswer("No pool is loaded. Load one with !mp loadpool <name>");
            return;
        }
        List<String> open = new ArrayList<>();
        List<String> banned = new ArrayList<>();
        for (PoolRepository.Entry entry : PoolRepository.maps(match.getPool().id())) {
            (match.getBannedPicks().contains(entry.pick().toString()) ? banned : open).add(entry.pick().toString());
        }
        session.sendAnswer(match.getPool().name() + ": " + (open.isEmpty() ? "nothing left to pick" : String.join(" ", open))
                + (banned.isEmpty() ? "" : " | Banned: " + String.join(" ", banned)));
    }

    @MultiplayerCommand(
            name = "pick",
            description = "Chooses a beatmap of the pool and sets its mods.",
            hostOrRef = true
    )
    public void pick(Player sender, Session session, String[] args, Match match) {
        PoolRepository.Entry entry = entry(session, args, match, "pick");
        if (entry == null) {
            return;
        }
        if (match.isInProgress()) {
            session.sendAnswer("Wait until this game is over.");
            return;
        }
        if (match.getBannedPicks().contains(entry.pick().toString())) {
            session.sendAnswer(entry.pick() + " is banned.");
            return;
        }
        BeatmapEntity beatmap = session.server.osuAPIHandler.getBeatmapById(entry.mapId());
        if (beatmap == null) {
            session.sendAnswer("The beatmap of " + entry.pick() + " was not found: " + entry.mapId());
            return;
        }
        synchronized (match) {
            choose(match, beatmap, null);
            match.setSpecialMode(entry.pick().freemod() ? MatchSpecialMode.FREE_MOD : MatchSpecialMode.NONE);
            match.setMods(entry.pick().mods());
            // What players had chosen for the last beatmap does not count for this one.
            for (MatchSlot slot : match.getSlots()) {
                slot.setMods(0);
            }
            match.enqueUpdate();
        }
        session.sendAnswer("Picked " + entry.pick() + ": " + beatmap.toEmbed());
    }

    @MultiplayerCommand(
            name = "banpick",
            description = "Takes a beatmap of the pool out of this match.",
            hostOrRef = true
    )
    public void banpick(Player sender, Session session, String[] args, Match match) {
        PoolRepository.Entry entry = entry(session, args, match, "banpick");
        if (entry != null) {
            session.sendAnswer(match.getBannedPicks().add(entry.pick().toString()) ? "Banned " + entry.pick() + "." : entry.pick() + " is banned already.");
        }
    }

    @MultiplayerCommand(
            name = "unbanpick",
            description = "Lets a banned beatmap of the pool be picked again.",
            hostOrRef = true
    )
    public void unbanpick(Player sender, Session session, String[] args, Match match) {
        PoolRepository.Entry entry = entry(session, args, match, "unbanpick");
        if (entry != null) {
            session.sendAnswer(match.getBannedPicks().remove(entry.pick().toString()) ? entry.pick() + " can be picked again." : entry.pick() + " is not banned.");
        }
    }

    /** The beatmap a command names; answers itself when there is none. */
    private static PoolRepository.Entry entry(Session session, String[] args, Match match, String command) {
        if (match.getPool() == null) {
            session.sendAnswer("No pool is loaded. Load one with !mp loadpool <name>");
            return null;
        }
        Pick pick = args.length == 1 ? Pick.parse(args[0]) : null;
        if (pick == null) {
            session.sendAnswer("Usage: !mp " + command + " <like NM1, HD2 or TB1>");
            return null;
        }
        PoolRepository.Entry entry = PoolRepository.map(match.getPool().id(), pick);
        if (entry == null) {
            session.sendAnswer("The pool has no " + pick + ".");
        }
        return entry;
    }

    // ------------------------------------------------------------------
    // matches that count their points
    // ------------------------------------------------------------------

    @MultiplayerCommand(
            name = "scrim",
            description = "Starts a best-of match that counts its points by itself.",
            hostOrRef = true
    )
    public void scrim(Player sender, Session session, String[] args, Match match) {
        Integer bestOf = args.length == 1 ? number(new String[] { args[0].toLowerCase().replaceFirst("^bo", "") }, 0, 1, 99) : null;
        if (bestOf == null || bestOf % 2 == 0) {
            session.sendAnswer("Usage: !mp scrim <best of, an odd number like 7>");
            return;
        }
        if (match.getScrim() != null && match.getScrim().champion() == 0) {
            session.sendAnswer("A match is running already. End it with !mp endscrim first.");
            return;
        }
        begin(session, match, bestOf);
    }

    @MultiplayerCommand(
            name = "rematch",
            description = "Starts the best-of match again from zero.",
            hostOrRef = true
    )
    public void rematch(Player sender, Session session, String[] args, Match match) {
        if (match.getScrim() == null) {
            session.sendAnswer("There was no match yet. Start one with !mp scrim <best of>");
            return;
        }
        begin(session, match, match.getScrim().bestOf());
    }

    private static void begin(Session session, Match match, int bestOf) {
        if (match.isInProgress()) {
            session.sendAnswer("Wait until this game is over.");
            return;
        }
        if (match.getTeamType() == MatchTeamType.TAG_COOP) {
            session.sendAnswer("In tag co-op everybody plays together, so nobody can win. Change that with !mp set 0 or !mp set 2.");
            return;
        }
        match.setScrim(new Scrim(bestOf, match.hasTeams()));
        session.sendAnswer("Best of " + bestOf + (match.hasTeams() ? " between Team Red and Team Blue" : "") + ": the first to "
                + match.getScrim().needed() + (match.getScrim().needed() == 1 ? " point" : " points") + " wins. Good luck!");
    }

    @MultiplayerCommand(
            name = "bracket",
            description = "Plays a match of a tournament bracket: its points go there by themselves.",
            hostOrRef = true
    )
    public void bracket(Player sender, Session session, String[] args, Match match) {
        Integer id = number(args, 0, 1, Integer.MAX_VALUE);
        if (!PoolRepository.mayManage(sender.getServerPrivileges())) {
            session.sendAnswer("Only tournament managers can do this.");
            return;
        }
        TournamentRepository.Duel duel = id == null ? null : TournamentRepository.duel(id);
        if (duel == null) {
            session.sendAnswer("Usage: !mp bracket <number of the match, from the page of the tournament>");
            return;
        }
        TournamentRepository.Tournament tournament = TournamentRepository.find(duel.tournamentId());
        if (duel.team1() == 0 || duel.team2() == 0 || duel.winner() != 0) {
            session.sendAnswer("This match is over already, or its teams are not known yet.");
            return;
        }
        if (match.isInProgress()) {
            session.sendAnswer("Wait until this game is over.");
            return;
        }
        if (tournament.teamSize() > 1 && !match.hasTeams()) {
            session.sendAnswer("This tournament is played in teams. Change the room with !mp set 2.");
            return;
        }
        match.setDuelId(duel.id());
        if (tournament.poolId() != 0) {
            match.setPool(PoolRepository.find(tournament.poolId()));
            match.getBannedPicks().clear();
        }
        String[] names = TournamentRepository.teams(tournament.id()).stream().filter(team -> team.id() == duel.team1() || team.id() == duel.team2())
                .sorted(java.util.Comparator.comparing(team -> team.id() == duel.team2())).map(TournamentRepository.Team::name).toArray(String[]::new);
        session.sendAnswer(tournament.name() + ": " + names[0] + (match.hasTeams() ? " (red)" : "") + " against " + names[1] + (match.hasTeams() ? " (blue)" : "") + ".");
        begin(session, match, tournament.bestOf());
    }

    @MultiplayerCommand(
            name = "endscrim",
            description = "Ends the best-of match.",
            hostOrRef = true
    )
    public void endscrim(Player sender, Session session, String[] args, Match match) {
        if (match.getScrim() == null) {
            session.sendAnswer("No match is running.");
            return;
        }
        String standings = MatchManager.standings(match.getScrim());
        match.setScrim(null);
        match.setDuelId(0);
        session.sendAnswer("Ended the match: " + standings + ".");
    }

    @MultiplayerCommand(
            name = "points",
            description = "Shows the score of the best-of match."
    )
    public void points(Player sender, Session session, String[] args, Match match) {
        session.sendAnswer(match.getScrim() == null ? "No match is running."
                : "Best of " + match.getScrim().bestOf() + ": " + MatchManager.standings(match.getScrim()));
    }

    @MultiplayerCommand(
            name = "undo",
            description = "Takes back the last point.",
            hostOrRef = true
    )
    public void undo(Player sender, Session session, String[] args, Match match) {
        int side = match.getScrim() == null ? 0 : match.getScrim().undo();
        if (side == 0) {
            session.sendAnswer("There is no point to take back.");
            return;
        }
        MatchHistory.saveScrim(match, match.getScrim());
        Tournaments.report(match);
        session.sendAnswer("Took a point from " + MatchManager.sideName(side) + ". Score: " + MatchManager.standings(match.getScrim()));
    }

    @MultiplayerCommand(
            name = "mods",
            description = "Sets the match mods (e.g. HD DT, freemod, none).",
            hostOrRef = true
    )
    public void mods(Player sender, Session session, String[] args, Match match) {
        if (args.length == 0) {
            session.sendAnswer("Usage: !mp mods <mod1 mod2 ...|freemod|none>");
            return;
        }
        int bitmask = 0;
        boolean freemod = false;
        for (String arg : args) {
            String token = arg.trim().toUpperCase();
            if (token.isEmpty() || token.equals("NONE") || token.equals("0")) {
                continue;
            }
            if (token.equals("FREEMOD")) {
                freemod = true;
                continue;
            }
            try {
                bitmask |= Mods.fromAbbreviation(token).getValue();
            } catch (IllegalArgumentException e) {
                session.sendAnswer("Unknown mod: " + arg);
                return;
            }
        }
        synchronized (match) {
            match.setSpecialMode(freemod ? MatchSpecialMode.FREE_MOD : MatchSpecialMode.NONE);
            match.setMods(freemod ? (bitmask & Mods.SPEED_CHANGING_MODS) : bitmask);
            match.enqueUpdate();
        }
        session.sendAnswer("Updated match mods.");
    }

    @MultiplayerCommand(
            name = "kick",
            description = "Kicks a player from the match.",
            hostOrRef = true
    )
    public void kick(Player sender, Session session, String[] args, Match match) {
        if (args.length == 0) {
            session.sendAnswer("Usage: !mp kick <player>");
            return;
        }
        String targetName = String.join(" ", args).trim();
        Player target = findPlayerInMatch(match, targetName);
        if (target == null) {
            session.sendAnswer("Player not found in the match.");
            return;
        }
        session.server.matchManager.kick(match, target);
        session.sendAnswer("Kicked " + target.getUsername() + " from the match.");
    }

    @MultiplayerCommand(
            name = "lock",
            description = "Locks all empty open slots in the match.",
            hostOrRef = true
    )
    public void lock(Player sender, Session session, String[] args, Match match) {
        synchronized (match) {
            for (MatchSlot slot : match.getSlots()) {
                if (slot.getPlayerId() == 0 && slot.getStatus() == SlotStatus.OPEN.byteValue) {
                    slot.setStatus(SlotStatus.LOCKED.byteValue);
                }
            }
            match.enqueUpdate();
        }
        session.sendAnswer("Locked all empty slots.");
    }

    @MultiplayerCommand(
            name = "unlock",
            description = "Unlocks all locked slots in the match.",
            hostOrRef = true
    )
    public void unlock(Player sender, Session session, String[] args, Match match) {
        synchronized (match) {
            for (MatchSlot slot : match.getSlots()) {
                if (slot.getStatus() == SlotStatus.LOCKED.byteValue) {
                    slot.setStatus(SlotStatus.OPEN.byteValue);
                }
            }
            match.enqueUpdate();
        }
        session.sendAnswer("Unlocked all locked slots.");
    }

    @MultiplayerCommand(
            name = "randpw",
            description = "Changes the match password.",
            hostOrRef = true
    )
    public void randpw(Player sender, Session session, String[] args, Match match) {
        String randomPassword = UUID.randomUUID().toString();
        match.setRoomPassword(randomPassword);
        match.sendPacket(new MatchChangePasswordPacket(randomPassword));
        match.enqueUpdate();
        session.sendAnswer("Match password changed to: " + randomPassword);
    }

    @MultiplayerCommand(
            name = "host",
            description = "Transfers host to another player.",
            hostOrRef = true
    )
    public void host(Player sender, Session session, String[] args, Match match) {
        if (args.length == 0) {
            session.sendAnswer("Usage: !mp host <player>");
            return;
        }

        String targetPlayerName = String.join(" ", args).trim();
        Player targetPlayer = findPlayerInMatch(match, targetPlayerName);
        if (targetPlayer == null) {
            session.sendAnswer("Player not found in the match.");
            return;
        }

        session.server.matchManager.updateHost(match, targetPlayer.getId());
        targetPlayer.sendPacket(new MatchTransferHostPacket());
        match.enqueUpdate();
        session.sendAnswer("Host transferred to: " + targetPlayer.getUsername());
    }

    @MultiplayerCommand(
            name = "clearhost",
            description = "Removes the current match host.",
            hostOrRef = true
    )
    public void clearhost(Player sender, Session session, String[] args, Match match) {
        session.server.matchManager.updateHost(match, 0);
        match.enqueUpdate();
        session.sendAnswer("Match host cleared.");
    }

    @MultiplayerCommand(
            name = "settings",
            description = "Displays the current match settings."
    )
    public void settings(Player sender, Session session, String[] args, Match match) {
        String[] activeMods = Mods.convertMods(match.getMods());
        String modText = activeMods.length == 0 ? "None" : String.join(" ", activeMods);
        if (match.getSpecialMode() == MatchSpecialMode.FREE_MOD) {
            modText = modText + " (FreeMod)";
        }
        session.sendAnswer(String.format("Room: %s (#%d) | Map: %s | Mods: %s | Scoring: %s | Team: %s | Players: %d",
                match.getRoomName(),
                match.getMatchId(),
                match.getBeatmapName(),
                modText,
                match.getScoringType(),
                match.getTeamType(),
                match.getPlayers().size()));
    }

    @MultiplayerCommand(
            name = "timer",
            description = "Starts a countdown timer in the match chat.",
            hostOrRef = true
    )
    public void timer(Player sender, Session session, String[] args, Match match) {
        if (args.length == 0) {
            session.sendAnswer("Usage: !mp timer <seconds>");
            return;
        }
        int seconds;
        try {
            seconds = Integer.parseInt(args[0]);
        } catch (NumberFormatException e) {
            session.sendAnswer("Invalid duration.");
            return;
        }
        if (seconds <= 0 || seconds > 3600) {
            session.sendAnswer("Timer must be between 1 and 3600 seconds.");
            return;
        }
        cancelTimer(match);
        session.sendAnswer("Countdown ends in " + seconds + " seconds.");
        ScheduledFuture<?> future = session.server.executor.schedule(() -> {
            match.setStartTimerTask(null);
            session.sendAnswer("Countdown finished.");
        }, seconds, TimeUnit.SECONDS);
        match.setStartTimerTask(future);
    }

    @MultiplayerCommand(
            name = "aborttimer",
            description = "Aborts any running match timer.",
            hostOrRef = true
    )
    public void aborttimer(Player sender, Session session, String[] args, Match match) {
        if (cancelTimer(match)) {
            session.sendAnswer("Countdown aborted.");
        } else {
            session.sendAnswer("No timer is running.");
        }
    }

    private boolean cancelTimer(Match match) {
        ScheduledFuture<?> task = match.getStartTimerTask();
        if (task != null) {
            task.cancel(false);
            match.setStartTimerTask(null);
            return true;
        }
        return false;
    }

    @MultiplayerCommand(
            name = "forcejoin",
            description = "Forces a player to join the match.",
            requiredPrivileges = Privileges.ADMINISTRATOR
    )
    public void forcejoin(Player sender, Session session, String[] args, Match match) {
        if (args.length == 0) {
            session.sendAnswer("Usage: !mp forcejoin <player>");
            return;
        }

        String targetPlayerName = args[0];
        Player targetPlayer = session.server.playerManager.getByFilter(p -> p.getUsername().equalsIgnoreCase(targetPlayerName));

        if (targetPlayer == null) {
            session.sendAnswer("Player not found.");
            return;
        }

        session.server.matchManager.joinMatch(match, targetPlayer);
        targetPlayer.sendPacket(new GetAttentionPacket());
        session.sendAnswer("Player " + targetPlayerName + " has been forced to join the match.");
    }

    @MultiplayerCommand(
            name = "invite",
            description = "Invites a player to the match."
    )
    public void invite(Player sender, Session session, String[] args, Match match) {
        if (args.length == 0) {
            session.sendAnswer("Usage: !mp invite <player>");
            return;
        }

        String targetPlayerName = String.join(" ", args).trim();
        Player targetPlayer = session.server.playerManager
                .getByFilter(p -> p.getUsername().equalsIgnoreCase(targetPlayerName));

        if (targetPlayer == null || targetPlayer.isBot()) {
            session.sendAnswer("Player not found.");
            return;
        }

        if (targetPlayer.getId() == sender.getId()) {
            session.sendAnswer("You are already in this match.");
            return;
        }

        if (findPlayerInMatch(match, targetPlayer.getUsername()) != null) {
            session.sendAnswer(targetPlayer.getUsername() + " is already in this match.");
            return;
        }

        MatchLobbyPackets.sendInvite(sender, targetPlayer, match);
        session.sendAnswer("Invited " + targetPlayer.getUsername() + " to the match.");
    }

    private Player findPlayerInMatch(Match match, String username) {
        return match.getPlayers().stream()
                .filter(p -> p.getUsername().equalsIgnoreCase(username))
                .findFirst()
                .orElse(null);
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    private @interface MultiplayerCommand {
        String name();
        String description();
        Privileges requiredPrivileges() default Privileges.NONE;
        boolean hostOrRef() default false;
        /** Whether it also works for somebody who is in no match. */
        boolean outsideMatch() default false;
    }
}
