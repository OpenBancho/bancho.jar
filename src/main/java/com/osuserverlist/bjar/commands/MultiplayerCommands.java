package com.osuserverlist.bjar.commands;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.models.osu.match.MatchSpecialMode;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.main.Commands.BanchoCommand;
import com.osuserverlist.bjar.modules.main.Commands.BanchoCommandHandler;
import com.osuserverlist.bjar.modules.main.Commands.CommandCategory;
import com.osuserverlist.bjar.modules.main.Commands.Session;
import com.osuserverlist.bjar.packets.client.MatchLobbyPackets;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchAbortPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchChangePasswordPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchStartClientPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchTransferHostPacket;
import com.osuserverlist.bjar.packets.server.UtilServerPackets.GetAttentionPacket;

@BanchoCommand(
        name = "!mp",
        category = CommandCategory.GENERAL,
        description = "Multiplayer commands.",
        isHidden = true
)
public class MultiplayerCommands extends BanchoCommandHandler {

    public record MultiplayerCommandInfo(String name, String description, Privileges requiredPrivileges) {}

    private record MultiplayerCommandEntry(String name, Method method, String description,
                                            Privileges requiredPrivileges, boolean hostOrRef) {}

    private static final Map<String, MultiplayerCommandEntry> COMMANDS = Arrays
            .stream(MultiplayerCommands.class.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(MultiplayerCommand.class))
            .collect(Collectors.toMap(
                    method -> method.getAnnotation(MultiplayerCommand.class).name().toLowerCase(),
                    method -> {
                        MultiplayerCommand annotation = method.getAnnotation(MultiplayerCommand.class);
                        return new MultiplayerCommandEntry(annotation.name(), method, annotation.description(),
                                annotation.requiredPrivileges(), annotation.hostOrRef());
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

        Match match = sender.getMatch();
        if (match == null) {
            session.sendAnswer("You are not in a match.");
            return;
        }

        MultiplayerCommandEntry commandEntry = COMMANDS.get(args[0].toLowerCase());
        if (commandEntry == null) {
            session.sendAnswer("Unknown command: !mp " + args[0]);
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
                || match.getReferees().contains(sender)
                || Privileges.hasAny(sender.getServerPrivileges(),
                        Privileges.MODERATOR, Privileges.ADMINISTRATOR, Privileges.DEVELOPER);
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

        if (args.length == 0) {
            doStartMatch(match);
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
            if (!match.isInProgress()) {
                doStartMatch(match);
                session.sendAnswer("Match started!");
            }
        }, seconds, TimeUnit.SECONDS);
        match.setStartTimerTask(future);
    }

    private void doStartMatch(Match match) {
        synchronized (match) {
            for (MatchSlot slot : match.getSlots()) {
                slot.setSkipped(false);
                slot.setLoaded(false);
                slot.setFinished(false);
                if (slot.getPlayerId() == 0 || slot.getStatus() == SlotStatus.NO_MAP_LOADED.value) {
                    continue;
                }
                slot.setStatus(SlotStatus.PLAYING.byteValue);
            }
            match.setInProgress(true);
            match.getPlayers().forEach(p -> p.sendPacket(new MatchStartClientPacket(match)));
            match.enqueUpdate();
        }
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
                    slot.setLoaded(false);
                    slot.setSkipped(false);
                    slot.setFinished(false);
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
        int mode = beatmap.getMode() != null ? beatmap.getMode() : match.getMode();
        if (args.length >= 2) {
            try {
                int parsedMode = Integer.parseInt(args[1]);
                if (parsedMode >= 0 && parsedMode <= 3) {
                    mode = parsedMode;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        synchronized (match) {
            match.setBeatmapId(beatmap.getId().intValue());
            match.setBeatmapChecksum(beatmap.getMd5());
            match.setBeatmapName(beatmap.getArtist() + " - " + beatmap.getTitle() + " [" + beatmap.getVersion() + "]");
            match.setMode(mode);
            for (MatchSlot slot : match.getSlots()) {
                if (slot.getStatus() == SlotStatus.READY.byteValue) {
                    slot.setStatus(SlotStatus.NOT_READY.byteValue);
                }
            }
            match.enqueUpdate();
        }
        session.sendAnswer("Changed beatmap to " + beatmap.toEmbed());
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
        session.server.matchManager.leaveMatch(match, target);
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
    }
}
