package com.osuserverlist.bjar.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.Channel;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.multiplayer.MatchHistory;
import com.osuserverlist.bjar.modules.multiplayer.Scrim;
import com.osuserverlist.bjar.modules.packets.ServerPacketEngine.ServerPacket;
import com.osuserverlist.bjar.modules.tournament.Tournaments;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelInfoPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelJoinSuccessPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelRevokedPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.DisposeMatchPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchCompletePacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchJoinFailPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchJoinSuccessPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchStartClientPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchTransferHostPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchUpdatePacket;
import com.osuserverlist.bjar.repos.UserRepository;

public class MatchManager {
    private static final Logger logger = LoggerFactory.getLogger(MatchManager.class);
    private AtomicInteger matchIdCounter = new AtomicInteger(1);

    private final Map<Short, Match> matchIdMap = new ConcurrentHashMap<>();
    private final Map<Integer, Match> matchHostMap = new ConcurrentHashMap<>();

    public void add(Match match) {
        match.setMatchId((short) matchIdCounter.getAndIncrement());

        matchIdMap.put(match.getMatchId(), match);
        matchHostMap.put(Integer.valueOf(match.getHostId()), match);
    }

    /** Opens a room together with its chat channel. */
    public Channel open(Match match) {
        add(match);

        String channelName = "#multi_" + match.getMatchId();
        Channel channel = Channel.builder()
                .id(channelName)
                .name(channelName)
                .alias("#multiplayer")
                .description("Multiplayer lobby for match " + match.getMatchId() + ".")
                .autoJoin(false)
                .readPriv(0)
                .writePriv(0)
                .visible(false)
                .build();
        App.server.channelManager.add(channel);
        return channel;
    }

    /** The match a player is in, or whose chat they are in without playing, as a referee is. */
    public Match matchOf(Player player) {
        if (player.getMatch() != null) {
            return player.getMatch();
        }
        return getByFilter(match -> {
            Channel channel = App.server.channelManager.get("#multi_" + match.getMatchId());
            return channel != null && channel.getPlayers().contains(player);
        });
    }

    public Match getById(short matchId) {
        return matchIdMap.get(matchId);
    }

    public Match getByHostId(int hostId) {
        return matchHostMap.get(Integer.valueOf(hostId));
    }

    public Match getByFilter(Predicate<Match> filter) {
        return matchIdMap.values().stream().filter(filter).findFirst().orElse(null);
    }

    public Collection<Match> getAll() {
        return matchIdMap.values();
    }

    public void remove(Match match) {
        matchIdMap.remove(match.getMatchId());
        matchHostMap.remove(Integer.valueOf(match.getHostId()), match);
    }

    public void updateHost(Match match, int newHostId) {
        matchHostMap.remove(Integer.valueOf(match.getHostId()), match);
        match.setHostId(newHostId);
        matchHostMap.put(Integer.valueOf(newHostId), match);
    }

    public void joinMatch(Match match, Player player) {
        Server server = App.server;

        if (match.getBannedIds().contains(player.getId())) {
            player.sendPacket(new MatchJoinFailPacket());
            return;
        }

        if (player.getMatch() == match) {
            // Asked twice. There is only one seat for everybody.
            player.sendPacket(new MatchJoinSuccessPacket(match));
            return;
        }
        leaveCurrent(player);

        synchronized (match) {
            if (getById(match.getMatchId()) != match) {
                player.sendPacket(new MatchJoinFailPacket());
                return;
            }

            if (match.getFreeSlot() == null) {
                logger.warn("Player {} attempted to join full match {}", player.getUsername(), match.toString());
                player.sendPacket(new MatchJoinFailPacket());
                return;
            }

            Channel matchChannel = server.channelManager.get("#multi_" + match.getMatchId());
            if (matchChannel == null) {
                logger.warn("Player {} attempted to join match {} with no associated channel", player.getUsername(), match.toString());
                player.sendPacket(new MatchJoinFailPacket());
                return;
            }

            match.seat(player);
            server.channelManager.joinChannel(matchChannel.getName(), player);

            player.setMatch(match);

            logger.info("Player {} joined match {}", player.toString(), match.toString());

            player.sendPacket(new ChannelJoinSuccessPacket(matchChannel.getAlias()));
            player.sendPacket(new ChannelInfoPacket(matchChannel.getAlias(), matchChannel.getDescription(),
                    matchChannel.getPlayerCount()));
            player.sendPacket(new MatchJoinSuccessPacket(match));
            match.enqueUpdate();
        }
    }

    /** Nobody sits in two rooms. */
    public void leaveCurrent(Player player) {
        if (player.getMatch() != null) {
            leaveMatch(player.getMatch(), player);
        }
    }

    public void leaveMatch(Match match, Player player) {
        String channelName = "#multi_" + match.getMatchId();

        Server server = App.server;

        synchronized (match) {
            server.channelManager.leaveChannel(channelName, player);
            player.sendPacket(new ChannelRevokedPacket("#multiplayer"));

            server.matchManager.removePlayerFromMatch(match, player);
            match.getPlayers().remove(player);
            player.setMatch(null);

            if (match.isInProgress() && match.isGameOver()) {
                endGame(match);
            }

            if (this.isAbandoned(match)) {
                dispose(match);
                return;
            }

            server.matchManager.transferHostIfNecessary(match, player);

            match.enqueUpdate();

            logger.info("Player {} left match {}", player, match);
        }
    }

    /** Puts a player out of the room, and tells their client so. */
    public void kick(Match match, Player player) {
        leaveMatch(match, player);
        player.sendPacket(new MatchUpdatePacket(match));
    }

    /** Ends a room, whoever is still in it. */
    public void close(Match match) {
        List.copyOf(match.getPlayers()).forEach(player -> kick(match, player));
        if (getById(match.getMatchId()) != null) {
            dispose(match);
        }
    }

    /** Empty, and nobody who opened it with !mp make is around to fill it. */
    private boolean isAbandoned(Match match) {
        return isMatchEmpty(match) && (match.getOwnerId() == 0
                || match.getRefereeIds().stream().allMatch(id -> App.server.playerManager.getById(id) == null));
    }

    /** Ends the empty rooms whose last referee has left the server. */
    public void disposeAbandoned() {
        List.copyOf(matchIdMap.values()).stream().filter(this::isAbandoned).forEach(this::dispose);
    }

    private void dispose(Match match) {
        for (ScheduledFuture<?> task : new ScheduledFuture<?>[] { match.getLoadTimeoutTask(), match.getStartTimerTask() }) {
            if (task != null) {
                task.cancel(false);
            }
        }
        match.setLoadTimeoutTask(null);
        match.setStartTimerTask(null);

        Server server = App.server;
        String channelName = "#multi_" + match.getMatchId();
        Channel channel = server.channelManager.get(channelName);
        if (channel != null) {
            channel.getPlayers().forEach(p -> p.sendPacket(new ChannelRevokedPacket(channel.getAlias())));
        }

        remove(match);
        server.channelManager.removeChannel(channelName);
        MatchHistory.close(match);
        logger.info("Disposed match {}", match);

        server.playerManager.getAllSessions().stream()
                .filter(Player::isInLobby)
                .forEach(p -> p.sendPacket(new DisposeMatchPacket(match.getMatchId())));
    }

    public void startGame(Match match) {
        synchronized (match) {
            boolean somebodyPlays = Arrays.stream(match.getSlots())
                    .anyMatch(slot -> slot.getPlayerId() != 0 && slot.getStatus() != SlotStatus.NO_MAP_LOADED.byteValue);
            if (match.isInProgress() || !somebodyPlays) {
                return;
            }
            for (MatchSlot slot : match.getSlots()) {
                slot.prepareGame();
                if (slot.getPlayerId() == 0 || slot.getStatus() == SlotStatus.NO_MAP_LOADED.byteValue) {
                    continue;
                }
                slot.setStatus(SlotStatus.PLAYING.byteValue);
            }
            match.setInProgress(true);
            match.setGameStartedAt((int) (System.currentTimeMillis() / 1000));
            // Who does not have the map stays in the room.
            sendToPlaying(match, new MatchStartClientPacket(match));
            match.enqueUpdate();
        }
    }

    /** To the players of the running game, but not to those who only sit in the room. */
    public static void sendToPlaying(Match match, ServerPacket packet) {
        for (Player player : match.getPlayers()) {
            MatchSlot slot = match.getSlot(player);
            if (slot != null && slot.getStatus() == SlotStatus.PLAYING.byteValue) {
                player.sendPacket(packet);
            }
        }
    }

    /** Everybody is done: keeps the result and brings the players back to the room. */
    public void endGame(Match match) {
        synchronized (match) {
            if (!match.isInProgress()) {
                return;
            }
            match.setInProgress(false);
            MatchHistory.saveGame(match);
            List<String> news = countPoint(match);
            sendToPlaying(match, new MatchCompletePacket());
            for (MatchSlot slot : match.getSlots()) {
                if (slot.getStatus() == SlotStatus.PLAYING.byteValue) {
                    slot.setStatus(SlotStatus.NOT_READY.byteValue);
                }
            }
            match.enqueUpdate();
            news.forEach(line -> announce(match, line));
        }
    }

    /** Gives the winner of the game a point when the match is a best-of. @return what the room has to read */
    private static List<String> countPoint(Match match) {
        Scrim scrim = match.getScrim();
        if (scrim == null || scrim.champion() != 0) {
            return List.of();
        }
        if (scrim.teams() != match.hasTeams()) {
            return List.of("The team mode is not the one the match started with, so this game gives no point.");
        }
        Scrim.Outcome outcome = Scrim.judge(match);
        scrim.add(outcome);
        MatchHistory.saveScrim(match, scrim);
        Tournaments.report(match);

        List<String> news = new ArrayList<>();
        news.add(outcome.winner() == 0 ? "Nobody wins this game, so there is no point."
                : sideName(outcome.winner()) + " wins this game" + values(match, outcome) + ".");
        int champion = scrim.champion();
        news.add(champion != 0 ? sideName(champion) + " wins the match! Final score: " + standings(scrim) + ". For another one, use !mp rematch."
                : "Score: " + standings(scrim) + " (first to " + scrim.needed() + ")");
        return news;
    }

    private static String values(Match match, Scrim.Outcome outcome) {
        if (outcome.values().size() < 2) {
            return "";
        }
        String unit = switch (match.getScoringType()) {
            case ACCURACY -> "%.2f%%";
            case COMBO -> "%,.0fx";
            default -> "%,.0f";
        };
        return outcome.values().values().stream().limit(2).map(value -> String.format(Locale.ENGLISH, unit, value))
                .collect(Collectors.joining(" to ", " with ", ""));
    }

    /** Like "Team Red 3 - 1 Team Blue", or with more sides "a 2, b 1". */
    public static String standings(Scrim scrim) {
        List<Map.Entry<Integer, Integer>> points = List.copyOf(scrim.points().entrySet());
        if (points.isEmpty()) {
            return "nobody has a point yet";
        }
        if (points.size() == 2) {
            return sideName(points.get(0).getKey()) + " " + points.get(0).getValue() + " - " + points.get(1).getValue() + " " + sideName(points.get(1).getKey());
        }
        return points.stream().map(side -> sideName(side.getKey()) + " " + side.getValue()).collect(Collectors.joining(", "));
    }

    public static String sideName(int side) {
        if (side == Scrim.RED || side == Scrim.BLUE) {
            return side == Scrim.RED ? "Team Red" : "Team Blue";
        }
        UserEntity user = UserRepository.findById(side);
        return user == null ? "Player " + side : user.getName();
    }

    /** The bot says something in the chat of the room, where referees read it too. */
    public void announce(Match match, String text) {
        Channel channel = App.server.channelManager.get("#multi_" + match.getMatchId());
        if (channel != null) {
            Player bot = App.server.botPlayer;
            channel.getPlayers().forEach(player -> player.sendPacket(new SendMessagePacket(bot.getUsername(), text, channel.getAlias(), bot.getId())));
        }
    }

    public void removePlayerFromMatch(Match match, Player player) {
       MatchSlot slot = match.getSlot(player);
        if (slot != null) {
            slot.reset();
        }else {
            logger.warn("Player {} was not found in match {} slots", player, match);
        }
    }

    public void transferHostIfNecessary(Match match, Player leavingPlayer) {
        if (match.getHostId() != leavingPlayer.getId()) {
            return;
        }

        int newHostId = Arrays.stream(match.getSlots())
                .mapToInt(MatchSlot::getPlayerId)
                .filter(id -> id != 0)
                .findFirst()
                .orElse(0);

        if (newHostId == 0) {
            return;
        }

        this.updateHost(match, newHostId);

        Player newHost = App.server.playerManager.getById(newHostId);
        if (newHost != null) {
            newHost.sendPacket(new MatchTransferHostPacket());
        }
    }

    public boolean isMatchEmpty(Match match) {
        return Arrays.stream(match.getSlots())
                .noneMatch(slot -> slot.getPlayerId() != 0);
    }
}
