package com.osuserverlist.bjar.packets.client;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.match.MatchSpecialMode;
import com.osuserverlist.bjar.models.osu.match.MatchTeams;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.packets.BanchoPacketReader;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPacket;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPackets;
import com.osuserverlist.bjar.packets.BanchoPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchTransferHostPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchUpdatePacket;

/** Multiplayer slot, readiness, team, host, lock, beatmap status, and mod packet handlers. */
public class MatchSlotPackets {

    private static final Logger logger = LoggerFactory.getLogger(MatchSlotPackets.class);

    @ClientPacket(ClientPackets.MATCH_READY)
    public boolean matchReady(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match playerMatch = player.getMatch();
        if (playerMatch == null) return true;
        MatchSlot slot = playerMatch.getSlot(player);
        if (slot == null) return true;

        slot.setStatus((byte) SlotStatus.READY.value);
        playerMatch.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_NOT_READY)
    public boolean matchNotReady(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match playerMatch = player.getMatch();
        if (playerMatch == null) return true;
        MatchSlot slot = playerMatch.getSlot(player);
        if (slot == null) return true;

        slot.setStatus((byte) SlotStatus.NOT_READY.value);
        playerMatch.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_CHANGE_SLOT)
    public boolean matchChangeSlot(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) return true;

        int slotId = reader.readInt();
        if (slotId < 0 || slotId >= Match.MAX_SLOTS) return true;

        MatchSlot targetSlot = match.getSlots()[slotId];
        if (targetSlot.getStatus() != (byte) SlotStatus.OPEN.value) return true;

        MatchSlot currentSlot = null;
        for (MatchSlot slot : match.getSlots()) {
            if (slot.getPlayerId() == player.getId()) {
                currentSlot = slot;
                break;
            }
        }
        if (currentSlot == null) return true;

        targetSlot.setPlayerId(currentSlot.getPlayerId());
        targetSlot.setStatus(currentSlot.getStatus());
        targetSlot.setTeam(currentSlot.getTeam());
        targetSlot.setMods(currentSlot.getMods());
        targetSlot.setLoaded(currentSlot.isLoaded());
        targetSlot.setSkipped(currentSlot.isSkipped());

        currentSlot.setPlayerId(0);
        currentSlot.setStatus((byte) SlotStatus.OPEN.value);
        currentSlot.setTeam((byte) 0);
        currentSlot.setMods(0);
        currentSlot.setLoaded(false);
        currentSlot.setSkipped(false);

        match.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_CHANGE_TEAM)
    public boolean matchChangeTeam(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} tried to change team but is not in a match", player.getUsername());
            return true;
        }
        MatchSlot slot = match.getSlot(player);
        if (slot == null) {
            logger.warn("Player {} tried to change team but is not in a valid slot", player.getUsername());
            return true;
        }

        MatchTeams curTeam = MatchTeams.values()[slot.getTeam()];
        MatchTeams newTeam;
        if (curTeam == MatchTeams.BLUE) {
            newTeam = MatchTeams.RED;
        } else if (curTeam == MatchTeams.RED) {
            newTeam = MatchTeams.BLUE;
        } else {
            return true;
        }

        slot.setTeam(newTeam.byteValue);
        match.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_NO_BEATMAP)
    public boolean matchNoBeatmap(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} sent MATCH_NO_BEATMAP but is not in a match", player);
            return true;
        }
        MatchSlot slot = match.getSlot(player);
        if (slot == null) {
            logger.warn("Player {} sent MATCH_NO_BEATMAP but is not in a match slot", player);
            return true;
        }

        slot.setStatus(SlotStatus.NO_MAP_LOADED.byteValue);
        match.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_HAS_BEATMAP)
    public boolean matchHasBeatmap(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) return true;
        MatchSlot slot = match.getSlot(player);
        if (slot == null) return true;

        slot.setStatus(SlotStatus.NOT_READY.byteValue);
        match.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_TRANSFER_HOST)
    public boolean matchTransferHost(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        int slotId = reader.readInt();
        Server server = App.server;
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} sent MATCH_TRANSFER_HOST but is not in a match", player);
            return false;
        }
        if (match.getHostId() != player.getId()) {
            logger.warn("Player {} sent MATCH_TRANSFER_HOST but is not the host of match {}", player, match.getMatchId());
            return true;
        }
        if (slotId < 0 || slotId >= Match.MAX_SLOTS) {
            logger.warn("Player {} sent MATCH_TRANSFER_HOST with an out of range slot {}", player, slotId);
            return true;
        }

        MatchSlot slot = match.getSlots()[slotId];
        if (slot == null || slot.getPlayerId() == 0) {
            logger.warn("Player {} sent MATCH_TRANSFER_HOST but slot {} is empty", player, slotId);
            return false;
        }

        Player newHost = server.playerManager.getById(slot.getPlayerId());
        if (newHost == null) {
            logger.warn("Player {} sent MATCH_TRANSFER_HOST but slot {} has no player", player, slotId);
            return false;
        }

        server.matchManager.updateHost(match, newHost.getId());
        newHost.sendPacket(new MatchTransferHostPacket());
        logger.info("Player {} transferred host to player {} in match {}", player, newHost, match);
        match.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_LOCK)
    public boolean matchLock(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null || match.getHostId() != player.getId()) return true;

        int slotId = reader.readInt();
        if (slotId < 0 || slotId >= Match.MAX_SLOTS) return true;

        MatchSlot slot = match.getSlots()[slotId];
        Server server = App.server;

        if (slot.getStatus() == (byte) SlotStatus.LOCKED.value) {
            slot.setStatus((byte) SlotStatus.OPEN.value);
            match.enqueUpdate();
            return true;
        }
        if (slot.getPlayerId() == player.getId()) return true;

        if (slot.getPlayerId() != 0) {
            Player p = server.playerManager.getById(slot.getPlayerId());
            if (p != null) {
                server.matchManager.leaveMatch(match, p);
                p.sendPacket(new MatchUpdatePacket(match));
            } else {
                slot.reset();
            }
        }

        slot.setStatus((byte) SlotStatus.LOCKED.value);
        match.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_CHANGE_MODS)
    public boolean matchChangeMods(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) return true;

        int mods = reader.readInt();
        if (match.getSpecialMode() == MatchSpecialMode.FREE_MOD) {
            if (match.getHostId() == player.getId()) {
                match.setMods(mods & Mods.SPEED_CHANGING_MODS);
            }
            MatchSlot slot = match.getSlot(player);
            if (slot != null) {
                slot.setMods(mods & ~Mods.SPEED_CHANGING_MODS);
            }
        } else {
            if (match.getHostId() != player.getId()) return true;
            match.setMods(mods);
        }

        match.enqueUpdate();
        return true;
    }
}
