package com.osuserverlist.bjar.server;

import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.Channel;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.ModeStats;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.account.ClientExclusivity;
import com.osuserverlist.bjar.modules.account.RegistrationService;
import com.osuserverlist.bjar.modules.irc.IrcPlayer;
import com.osuserverlist.bjar.modules.spectate.WebSpectate;
import com.osuserverlist.bjar.packets.client.SpectatePackets;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelRevokedPacket;
import com.osuserverlist.bjar.packets.server.LoginServerPackets.SilenceInfoPacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserQuitPacket;
import com.osuserverlist.bjar.repos.UserRepository;

public class PlayerManager {
    private final Map<String, Player> onlineSessions = new ConcurrentHashMap<>();
    private final Map<String, Player> apiIdentMap = new ConcurrentHashMap<>();
    private final Set<Player> onlinePlayers = ConcurrentHashMap.newKeySet();

    public void add(Player player) {
        onlineSessions.put(player.getOsuToken(), player);
        // The game itself comes before the tournament clients of the same account.
        apiIdentMap.merge(identKey(player.getApiIdent()), player,
                (old, added) -> added.isTourneyClient() && !old.isTourneyClient() ? old : added);
        onlinePlayers.add(player);

        if (tracksExclusivity(player)) {
            ClientExclusivity.markBanchoOnline(player.getId());
            WebSpectate.onLogin(player);
        }
    }

    /** The game sends the name the way it was typed at the login, so capitals and spaces must not matter. */
    private static String identKey(String apiIdent) {
        return RegistrationService.safeNameOf(apiIdent);
    }

    /** Bots, tournament clients and IRC connections do not count as the account being in the game client. */
    private static boolean tracksExclusivity(Player player) {
        return !player.isBot() && !player.isTourneyClient() && !(player instanceof IrcPlayer);
    }

    public Player get(String osuToken) {
        return onlineSessions.get(osuToken);
    }

    /**
     * The player behind a request of the game to /web. It counts as a sign of life: a game whose connection for messages got stuck
     * still asks for leaderboards and sends scores, and would be refused once PlayerCleanupTask had taken it for gone.
     */
    public Player getByApiIdent(String apiIdent) {
        Player player = apiIdentMap.get(identKey(apiIdent));
        if (player != null) {
            player.setLastPing(System.currentTimeMillis());
        }
        return player;
    }

    public Player getByFilter(Predicate<Player> filter) {
        return onlineSessions.values().stream().filter(filter).findFirst().orElse(null);
    }

    public Player getById(int id) {
        return mainSession(p -> p.getId() == id);
    }

    public Player getByUsername(String username) {
        String safeName = RegistrationService.safeNameOf(username);
        return mainSession(p -> RegistrationService.safeNameOf(p.getUsername()).equals(safeName));
    }

    /** The game before the tournament clients of the same account. */
    private Player mainSession(Predicate<Player> filter) {
        return onlineSessions.values().stream().filter(filter)
                .min(Comparator.comparing(Player::isTourneyClient)).orElse(null);
    }

    public Collection<Player> getAllSessions() {
        return onlineSessions.values();
    }

    public void disconnect(Player player) {
        if (player instanceof IrcPlayer ircPlayer) {
            ircPlayer.getClient().detachAndClose("Disconnected by server");
        }

        Server server = App.server;
        for (Channel channel : server.channelManager.getAll()) {
            if (channel.getPlayers().contains(player)) {
                server.channelManager.leaveChannel(channel.getName(), player);
            }
        }

        Match match = player.getMatch();
        if(match != null) {
            server.matchManager.leaveMatch(match, player);
        }

        // Clean up spectator links so disconnected players never leak in host.spectators.
        SpectatePackets.leaveHost(player);
        if (!player.getSpectators().isEmpty()) {
            String ownSpecChannel = "#spec_" + player.getId();
            for (Player spectator : player.getSpectators()) {
                spectator.setSpectating(null);
                spectator.sendPacket(new ChannelRevokedPacket("#spectator"));
                server.channelManager.forceLeaveChannel(ownSpecChannel, spectator);
            }
            player.getSpectators().clear();
            server.channelManager.removeChannel(ownSpecChannel);
        }

        // Tournament clients referee matches without occupying a slot; make sure
        // they're removed from every match's referee set on disconnect.
        for (Match m : server.matchManager.getAll()) {
            m.getReferees().remove(player);
        }

        onlineSessions.remove(player.getOsuToken());
        server.matchManager.disposeAbandoned();
        if(!onlineSessions.containsValue(player)) {
            onlinePlayers.remove(player);
        }

        // Tournament clients share one api ident across several sessions, so another one takes it over.
        String ident = identKey(player.getApiIdent());
        if (apiIdentMap.remove(ident, player)) {
            Player next = mainSession(p -> identKey(p.getApiIdent()).equals(ident));
            if (next != null) {
                apiIdentMap.putIfAbsent(ident, next);
            }
        }

        // Announce the quit only when the account has no remaining sessions.
        boolean stillOnline = onlineSessions.values().stream()
                .anyMatch(p -> p.getId() == player.getId());

        if (tracksExclusivity(player)) {
            boolean gameClientLeft = onlineSessions.values().stream()
                    .noneMatch(p -> p.getId() == player.getId() && tracksExclusivity(p));

            if (gameClientLeft) {
                ClientExclusivity.markBanchoOffline(player.getId());
                SharedActivity.forget(player.getId());
            }
        }

        if (!stillOnline) {
            WebSpectate.onDisconnect(player);

            for (Player p : onlineSessions.values()) {
                p.sendPacket(new UserQuitPacket(player.getId()));
            }
        }
    }

    public int getOnlineCount() {
        return onlineSessions.size();
    }

    public void addPriv(Player player, Privileges priv) {
        player.setServerPrivileges(player.getServerPrivileges() | priv.getValue());
        disconnect(player);
    }

    public void removePriv(Player player, Privileges priv) {
        player.setServerPrivileges(player.getServerPrivileges() & ~priv.getValue());
        disconnect(player);
    }

    public void restrict(Player player) {
        player.setServerPrivileges(player.getServerPrivileges() & ~Privileges.UNRESTRICTED.getValue());
        disconnect(player);
    }

    public void unrestrict(Player player) {
        player.setServerPrivileges(player.getServerPrivileges() | Privileges.UNRESTRICTED.getValue());
        disconnect(player);
    }

    public void silence(Player player, int silenceEnd) {
        int silenceSecondsRemaining = (int) (silenceEnd - (System.currentTimeMillis() / 1000L));
        player.setSilenceEnd(silenceEnd);
        player.sendPacket(new SilenceInfoPacket(silenceSecondsRemaining));
    }

    public void unsilence(Player player) {
        player.setSilenceEnd(0);
        player.sendPacket(new SilenceInfoPacket(0));
    }

    public Player getBotPlayer(int id) {
        UserEntity entity = UserRepository.findById(id);

        if (entity == null) {
            return null;
        }

        Player botPlayer = new Player(id, true, UUID.randomUUID().toString());
        botPlayer.setUsername(entity.getName());
        botPlayer.setCountry((short) 245); // satellite provider
        botPlayer.setEntity(entity);

        for (int i = 0; i <= 8; i++) {
            ModeStats modeStats = new ModeStats();
            botPlayer.getModeStats()[i] = modeStats;
        }

        return botPlayer;
    }
}
