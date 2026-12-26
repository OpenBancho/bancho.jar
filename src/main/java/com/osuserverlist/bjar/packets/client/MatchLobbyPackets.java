package com.osuserverlist.bjar.packets.client;

import java.io.IOException;
import java.util.Arrays;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.essentials.Channel;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.match.MatchTeams;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.packets.BanchoPacketReader;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPacket;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPackets;
import com.osuserverlist.bjar.packets.BanchoPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelInfoPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelJoinSuccessPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelRevokedPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchInvitePacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchJoinFailPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchJoinSuccessPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.NewMatchPacket;

/** Multiplayer lobby, room lifecycle, settings, password, and invite packet handlers. */
public class MatchLobbyPackets {

    private static final Logger logger = LoggerFactory.getLogger(MatchLobbyPackets.class);

    @ClientPacket(ClientPackets.JOIN_LOBBY)
    public boolean joinLobby(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        player.setInLobby(true);
        for (Match match : App.server.matchManager.getAll()) {
            player.sendPacket(new NewMatchPacket(match));
        }
        return true;
    }

    @ClientPacket(ClientPackets.PART_LOBBY)
    public boolean leaveLobby(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        player.setInLobby(false);
        player.sendPacket(new ChannelRevokedPacket("#lobby"));
        return true;
    }

    @ClientPacket(ClientPackets.CREATE_MATCH)
    public boolean createMatch(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = reader.readMatch();
        if (!player.canChat()) {
            logger.debug("Player {} attempted to create a match but is restricted or silenced", player.getUsername());
            player.sendPacket(new MatchJoinFailPacket());
            return true;
        }

        App.server.matchManager.add(match);

        String channelName = "#multi_" + match.getMatchId();
        Channel matchChannel = Channel.builder()
                .id(channelName)
                .name(channelName)
                .alias("#multiplayer")
                .description("Multiplayer lobby for match " + match.getMatchId() + ".")
                .autoJoin(false)
                .readPriv(0)
                .writePriv(0)
                .visible(false)
                .build();

        App.server.channelManager.add(matchChannel);
        App.server.channelManager.forceJoinChannel(channelName, player);
        player.setMatch(match);

        int freeSlot = match.getFreeSlot();
        match.getSlots()[freeSlot].setPlayerId(player.getId());
        match.getSlots()[freeSlot].setStatus(SlotStatus.NOT_READY.byteValue);
        match.getPlayers().add(player);

        logger.info("Player {} created a match {}", player, match);
        player.sendPacket(new MatchJoinSuccessPacket(match));
        player.sendPacket(new ChannelJoinSuccessPacket(matchChannel.getAlias()));
        player.sendPacket(new ChannelInfoPacket(matchChannel.getAlias(), matchChannel.getDescription(),
                matchChannel.getPlayerCount()));
        return true;
    }

    @ClientPacket(ClientPackets.JOIN_MATCH)
    public boolean joinMatch(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        int matchId = reader.readInt();
        String password = "";

        Server server = App.server;
        Match match = server.matchManager.getById((short) matchId);
        if (match == null) {
            logger.warn("Player {} attempted to join non-existent match {}", player.getUsername(), matchId);
            return true;
        }
        if (match.getRoomPassword().length() > 0) {
            password = reader.readString();
        }
        if (!player.canChat()) {
            logger.debug("Player {} attempted to join match {} but is restricted or silenced", player.getUsername(), matchId);
            player.sendPacket(new MatchJoinFailPacket());
            return true;
        }
        if (match.getRoomPassword().length() > 0 && !match.getRoomPassword().equals(password)) {
            logger.debug("Player {} attempted to join match {} with incorrect password", player.getUsername(), matchId);
            player.sendPacket(new MatchJoinFailPacket());
            return true;
        }

        server.matchManager.joinMatch(match, player);
        return true;
    }

    @ClientPacket(ClientPackets.PART_MATCH)
    public boolean partMatch(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Server server = App.server;
        Match match = server.matchManager.getAll().stream()
                .filter(m -> Arrays.stream(m.getSlots())
                        .anyMatch(slot -> slot.getPlayerId() == player.getId()))
                .findFirst()
                .orElse(null);

        if (match == null) {
            player.setMatch(null);
            return true;
        }

        server.matchManager.leaveMatch(match, player);
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_CHANGE_PASSWORD)
    public boolean matchChangePassword(BanchoPacket packet, BanchoPacketReader reader, Player player)
            throws IOException {
        Match match = reader.readMatch();
        Match playerMatch = App.server.matchManager.getByHostId(player.getId());
        if (playerMatch != null) {
            playerMatch.setRoomPassword(match.getRoomPassword());
            playerMatch.enqueUpdate();
        }
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_CHANGE_SETTINGS)
    public boolean matchChangeSettings(BanchoPacket packet, BanchoPacketReader reader, Player player)
            throws IOException {
        Server server = App.server;
        Match match = reader.readMatch();
        Match playerMatch = server.matchManager.getByHostId(player.getId());
        if (playerMatch == null) {
            return true;
        }

        if (playerMatch.getBeatmapId() != match.getBeatmapId()) {
            BeatmapEntity beatmap = match.getBeatmapId() > 0
                    ? server.osuAPIHandler.getBeatmapById(match.getBeatmapId())
                    : null;

            for (MatchSlot slot : playerMatch.getSlots()) {
                if (slot.getStatus() == SlotStatus.READY.byteValue) {
                    slot.setStatus(SlotStatus.NOT_READY.byteValue);
                }
                Player slotPlayer = server.playerManager.getById(slot.getPlayerId());
                if (slotPlayer != null && beatmap != null) {
                    slotPlayer.sendPacket(new SendMessagePacket(
                            server.botPlayer.getUsername(),
                            "Selected: " + beatmap.toEmbed(),
                            "#multiplayer",
                            server.botPlayer.getId()));
                }
            }

            playerMatch.setBeatmapId(match.getBeatmapId());
            playerMatch.setBeatmapChecksum(match.getBeatmapChecksum());
            playerMatch.setBeatmapName(match.getBeatmapName());
        }

        if (playerMatch.getTeamType() != match.getTeamType()) {
            byte defaultTeam = switch (match.getTeamType()) {
                case HEAT_TO_HEAD, TAG_COOP -> MatchTeams.NEUTRAL.byteValue;
                default -> MatchTeams.RED.byteValue;
            };
            for (MatchSlot slot : playerMatch.getSlots()) {
                if (slot.getPlayerId() != 0) {
                    slot.setTeam(defaultTeam);
                }
            }
            playerMatch.setTeamType(match.getTeamType());
        }

        playerMatch.setMode(match.getMode());
        playerMatch.setMods(match.getMods());
        playerMatch.setMatchType(match.getMatchType());
        playerMatch.setRoomPassword(match.getRoomPassword());
        playerMatch.setRoomName(match.getRoomName());
        playerMatch.setSpecialMode(match.getSpecialMode());
        playerMatch.setScoringType(match.getScoringType());
        playerMatch.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_INVITE)
    public boolean matchInvite(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        int userId = reader.readInt();
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} sent MATCH_INVITE but is not in a match", player);
            return true;
        }

        Player target = App.server.playerManager.getById(userId);
        if (target == null || target.isBot()) {
            player.sendPacket(new SendMessagePacket(
                    App.server.botPlayer.getUsername(),
                    "That player is not online right now.",
                    player.getUsername(),
                    App.server.botPlayer.getId()));
            return true;
        }

        sendInvite(player, target, match);
        return true;
    }

    /** Builds and delivers the clickable invitation line. */
    public static void sendInvite(Player sender, Player target, Match match) {
        String password = match.getRoomPassword() == null ? "" : match.getRoomPassword();
        String message = String.format("Come join my multiplayer match: [osump://%d/%s %s]",
                match.getMatchId(), password, match.getRoomName());
        target.sendPacket(new MatchInvitePacket(
                sender.getUsername(),
                message,
                target.getUsername(),
                sender.getId()));
    }
}
