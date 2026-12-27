package com.osuserverlist.bjar.server;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.models.database.StatsEntity;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.ModeStats;
import com.osuserverlist.bjar.modules.account.ClientExclusivity;
import com.osuserverlist.bjar.modules.account.RegistrationService;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;
import com.osuserverlist.bjar.modules.main.GeoLocation.Country;
import com.osuserverlist.bjar.modules.packets.ServerPacketEngine.ServerPacket;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserPresencePacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserQuitPacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserStatsPacket;
import com.osuserverlist.bjar.repos.MailRepository;
import com.osuserverlist.bjar.repos.RelationshipRepository;
import com.osuserverlist.bjar.repos.StatsRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.ebean.DB;

/**
 * The players who are online in lazer, for the player list of the stable client. Lazer keeps them in Redis, and this follows it
 * every few seconds. They have no session here, so they are kept apart from those of the {@link PlayerManager}.
 */
public final class LazerPlayers implements Runnable {

    private static final Logger logger = LoggerFactory.getLogger(LazerPlayers.class);

    public static final int INTERVAL_SECONDS = 3;
    /** Their scores change in lazer, so their numbers are read again once a minute. */
    private static final long REFRESH_MS = 60_000L;

    private final PlayerManager sessions;
    private final Map<Integer, LazerPlayer> players = new ConcurrentHashMap<>();
    private final Map<Integer, Long> loaded = new HashMap<>();

    public LazerPlayers(PlayerManager sessions) {
        this.sessions = sessions;
    }

    public Collection<LazerPlayer> getAll() {
        return players.values();
    }

    public LazerPlayer getById(int id) {
        return players.get(id);
    }

    public LazerPlayer getByUsername(String username) {
        String safeName = RegistrationService.safeNameOf(username);
        return players.values().stream()
                .filter(p -> RegistrationService.safeNameOf(p.getUsername()).equals(safeName)).findFirst().orElse(null);
    }

    @Override
    public synchronized void run() {
        try {
            sync(ClientExclusivity.getLazerOnlineIds());
        } catch (RuntimeException e) {
            logger.warn("Could not update the players of lazer: {}", e.getMessage());
        }
    }

    private void sync(Set<Integer> online) {
        Set<Integer> here = new HashSet<>();
        for (int id : online) {
            // Tournament clients and IRC may be open next to lazer. Those already show the player as online.
            if (sessions.getById(id) == null) {
                here.add(id);
            }
        }

        for (int id : List.copyOf(players.keySet())) {
            if (!here.contains(id)) {
                players.remove(id);
                loaded.remove(id);
                if (sessions.getById(id) == null) {
                    tellEverybody(new UserQuitPacket(id));
                }
            }
        }

        long now = System.currentTimeMillis();
        for (int id : here) {
            Long last = loaded.get(id);
            if (last != null && now - last < REFRESH_MS) {
                continue;
            }
            loaded.put(id, now);

            LazerPlayer player = load(id);
            if (player == null) {
                continue;
            }
            boolean isNew = players.put(id, player) == null;
            if (isNew) {
                tellEverybody(new UserPresencePacket(player));
                deliverMail(player);
            }
            tellEverybody(new UserStatsPacket(player));
        }
    }

    private void tellEverybody(ServerPacket packet) {
        sessions.getAllSessions().forEach(p -> p.sendPacket(packet));
    }

    /** @return null for somebody nobody may see */
    private static LazerPlayer load(int id) {
        UserEntity user = UserRepository.findById(id);
        if (user == null || !Privileges.hasAny(user.getPrivileges(), Privileges.UNRESTRICTED)) {
            return null;
        }

        LazerPlayer player = new LazerPlayer(id);
        player.setEntity(user);
        player.setUsername(user.getName());
        player.setServerPrivileges(user.getPrivileges());
        player.setClientPrivileges(Privileges.toClientPrivileges(
                Privileges.addPrivilege(user.getPrivileges(), Privileges.SUPPORTER)));
        player.setSilenceEnd(user.getSilenceEnd());
        player.setCountry((short) Math.max(0, Country.getIndexByCode(user.getCountry())));

        for (StatsEntity stats : StatsRepository.findAllByUser(id)) {
            int mode = stats.getId().getMode();
            if (mode >= 0 && mode < player.getModeStats().length) {
                player.getModeStats()[mode] = ModeStats.fromEntity(stats, mode, player);
            }
        }

        RelationshipRepository.getFriendUsers(user).forEach(friend -> player.getFriends().add(friend.getId()));
        RelationshipRepository.getBlockedUsers(user).forEach(blocked -> player.getBlocks().add(blocked.getId()));
        player.setFriendOnlyDms(DB.sqlQuery("SELECT `pm_friends_only` FROM `users` WHERE `id` = :id")
                .setParameter("id", id).findOne().getBoolean("pm_friends_only"));
        return player;
    }

    /** What others wrote while the player was away. */
    private static void deliverMail(LazerPlayer player) {
        List<MailRepository.UnreadMail> unread = MailRepository.findUnreadFor(player.getId());
        if (unread.isEmpty()) {
            return;
        }
        unread.forEach(mail -> CrossServerBridge.publishPrivateMessage(mail.fromId(), mail.senderName(), player.getId(),
                mail.message(), true));
        MailRepository.markAllAsRead(player.getId());
    }
}
