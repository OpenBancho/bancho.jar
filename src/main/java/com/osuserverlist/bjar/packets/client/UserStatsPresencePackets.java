package com.osuserverlist.bjar.packets.client;

import java.io.IOException;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.modules.spectate.WebSpectate;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.GameMode;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.OsuClientModels.PresenceFilter;
import com.osuserverlist.bjar.modules.packets.BanchoPacketReader;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPacket;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPackets;
import com.osuserverlist.bjar.packets.BanchoPacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserPresencePacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserStatsPacket;
import com.osuserverlist.bjar.server.LazerPlayer;
import com.osuserverlist.bjar.server.SharedActivity;

public class UserStatsPresencePackets {

    private final static Logger logger = LoggerFactory.getLogger(UserStatsPresencePackets.class);

    /** In this client or in lazer. */
    private static Player online(int id) {
        Player here = App.server.playerManager.getById(id);
        if (here != null) {
            return here;
        }
        LazerPlayer inLazer = App.server.lazerPlayers.getById(id);
        return inLazer == null || inLazer.isHidden() ? null : inLazer;
    }

    @ClientPacket(ClientPackets.USER_PRESENCE_REQUEST)
    public boolean userPresenceRequest(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        List<Integer> userIds = reader.readIntList();

        logger.debug("Player {} requested presence info for user IDs {}", player, userIds);

        for (Integer userId : userIds) {

            Player requestedPlayer = online(userId);

            if (requestedPlayer != null && !requestedPlayer.isRestricted()) {
                player.sendPacket(new UserPresencePacket(requestedPlayer));
            } else {
                logger.warn("Requested player not found for {}", player.toString());
            }

        }

        return true;
    }

    @ClientPacket(ClientPackets.USER_PRESENCE_REQUEST_ALL)
    public boolean userPresenceRequestAll(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        try {
            reader.readInt(); // client's ingame time (unused)
        } catch (Exception ignored) {
        }

        for (Player online : App.server.playerManager.getAllSessions()) {
            if (online.getId() != player.getId() && !online.isRestricted()) {
                player.sendPacket(new UserPresencePacket(online));
            }
        }
        App.server.lazerPlayers.getAll().forEach(online -> player.sendPacket(new UserPresencePacket(online)));
        return true;
    }

    @ClientPacket(ClientPackets.RECEIVE_UPDATES)
    public boolean receiveUpdates(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        int presenceFilter = reader.readInt();

        if (presenceFilter < 0 || presenceFilter >= PresenceFilter.values().length) {
            logger.warn("Player {} send invalid presence filter value {}", player, presenceFilter);
            return true;
        }

        player.setPresenceFilter(PresenceFilter.values()[presenceFilter].id);
        return true;
    }

    @ClientPacket(ClientPackets.USER_STATS_REQUEST)
    public boolean userStatsRequest(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        List<Integer> userIds = reader.readIntList();

        userIds.forEach(id -> {
            if(player.getId() == id) return;

            Player requestedPlayer = online(id);

            if (requestedPlayer != null && !requestedPlayer.isRestricted()) {
                player.sendPacket(new UserStatsPacket(requestedPlayer));
            }
        });

        return true;
    }

    @ClientPacket(ClientPackets.REQUEST_STATUS_UPDATE)
    public boolean requestStatusUpdate(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        player.sendPacket(new UserStatsPacket(player));
        return true;
    }

    @ClientPacket(ClientPackets.CHANGE_ACTION)
    public boolean changeAction(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        byte status = reader.readByte();
        String statusText = reader.readString();
        String beatmapMd5 = reader.readString();
        int mods = reader.readInt();
        byte gameMode = reader.readByte();
        int beatmapId = reader.readInt();

        GameMode realGameMode = GameMode.fromValue(gameMode, mods);
        boolean newRelax =
            (mods & Mods.Relax.getValue()) != 0 ||
            (mods & Mods.Relax2.getValue()) != 0;

        player.setRelaxEnabled(newRelax);
        player.setRealGameMode(realGameMode.getValue());

        player.setAction(status);
        player.setActionText(statusText);
        player.setBeatmapMd5(beatmapMd5);
        player.setMods(mods);
        player.setGameMode(gameMode);
        player.setBeatmapId(beatmapId);

        if (player.isRestricted()) {
            // Nobody else sees a restricted player.
            player.sendPacket(new UserStatsPacket(player));
        } else {
            for (Player onlinePlayer : App.server.playerManager.getAllSessions()) {
                onlinePlayer.sendPacket(new UserStatsPacket(player));
            }
            SharedActivity.publish(player);
        }

        WebSpectate.onAction(player);

        return true;
    }
}
