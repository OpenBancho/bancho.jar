package com.osuserverlist.bjar.packets.client;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.packets.BanchoPacketReader;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPacket;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine.ClientPackets;
import com.osuserverlist.bjar.packets.BanchoPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchAllPlayersLoadedPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchCompletePacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchPlayerFailedPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchPlayerSkippedPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchScoreUpdatePacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchSkipPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchStartClientPacket;

/** Multiplayer gameplay start, loading, intro skip, live score relay, fail, and completion handlers. */
public class MatchGameplayPackets {

    private static final Logger logger = LoggerFactory.getLogger(MatchGameplayPackets.class);

    @ClientPacket(ClientPackets.MATCH_START)
    public boolean matchStart(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} tried to start a match but is not in a match", player);
            return true;
        }
        if (match.getHostId() != player.getId()) {
            logger.warn("Player {} tried to start a match but is not the host", player);
            return true;
        }

        for (MatchSlot slot : match.getSlots()) {
            slot.setSkipped(false);
            slot.setLoaded(false);
            slot.setFinished(false);
            if (slot.getPlayerId() == 0 || slot.getStatus() == SlotStatus.NO_MAP_LOADED.value) continue;
            slot.setStatus(SlotStatus.PLAYING.byteValue);
        }

        match.setInProgress(true);
        match.getPlayers().forEach(p -> p.sendPacket(new MatchStartClientPacket(match)));
        match.enqueUpdate();
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_LOAD_COMPLETE)
    public boolean matchLoadComplete(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} sent MATCH_LOAD_COMPLETE but is not in a match", player);
            return false;
        }
        MatchSlot slot = match.getSlot(player);
        if (slot == null) {
            logger.warn("Player {} sent MATCH_LOAD_COMPLETE but is not in a match slot", player);
            return false;
        }

        slot.setLoaded(true);
        boolean isLoaded = match.isLoaded();

        if (match.getLoadTimeoutTask() == null) {
            match.setLoadTimeoutTask(
                    App.server.executor.schedule(() -> {
                        sendMatchAllPlayersLoadedPacket(match);
                        match.setLoadTimeoutTask(null);
                    }, 30, TimeUnit.SECONDS));
        }

        if (isLoaded) {
            if (match.getLoadTimeoutTask() != null) {
                match.getLoadTimeoutTask().cancel(false);
                match.setLoadTimeoutTask(null);
            }
            sendMatchAllPlayersLoadedPacket(match);
        }
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_SKIP_REQUEST)
    public boolean matchSkipRequest(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} sent MATCH_SKIP_REQUEST but is not in a match", player);
            return false;
        }
        MatchSlot slot = match.getSlot(player);
        if (slot == null) {
            logger.warn("Player {} sent MATCH_SKIP_REQUEST but is not in a match slot", player);
            return false;
        }
        if (slot.isSkipped()) return true;

        slot.setSkipped(true);
        int slotIndex = match.getSlotIndex(player);
        match.sendPacket(new MatchPlayerSkippedPacket(slotIndex));

        boolean everyoneSkipped = true;
        for (MatchSlot s : match.getSlots()) {
            if (s.getStatus() == SlotStatus.PLAYING.byteValue && !s.isSkipped()) {
                everyoneSkipped = false;
                break;
            }
        }
        if (everyoneSkipped) {
            match.sendPacket(new MatchSkipPacket());
        }
        return true;
    }

    public void sendMatchAllPlayersLoadedPacket(Match match) {
        match.getPlayers().forEach(p -> {
            MatchSlot slot = match.getSlot(p);
            if (slot.getStatus() != SlotStatus.NO_MAP_LOADED.byteValue) {
                p.sendPacket(new MatchAllPlayersLoadedPacket());
            }
        });
    }

    @ClientPacket(ClientPackets.MATCH_SCORE_UPDATE)
    public boolean matchScoreUpdate(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} sent MATCH_SCORE_UPDATE but is not in a match", player);
            return false;
        }
        Integer slot = match.getSlotIndex(player);
        if (slot == null) {
            logger.warn("Player {} has no slot in match {}", player, match.getMatchId());
            return false;
        }

        byte[] playData = reader.getCurrentPacketBody().clone();
        playData[4] = (byte) slot.intValue();
        match.sendPacket(new MatchScoreUpdatePacket(playData));
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_FAILED)
    public boolean matchFailed(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} sent MATCH_FAILED but is not in a match", player);
            return false;
        }
        Integer slotIndex = match.getSlotIndex(player);
        if (slotIndex == null) {
            logger.warn("Player {} sent MATCH_FAILED but is not in a match slot", player);
            return false;
        }

        match.sendPacket(new MatchPlayerFailedPacket(slotIndex));
        return true;
    }

    @ClientPacket(ClientPackets.MATCH_COMPLETE)
    public boolean matchComplete(BanchoPacket packet, BanchoPacketReader reader, Player player) throws IOException {
        Match match = player.getMatch();
        if (match == null) {
            logger.warn("Player {} sent MATCH_COMPLETE but is not in a match", player);
            return true;
        }
        MatchSlot slot = match.getSlot(player);
        slot.setFinished(true);

        boolean allFinished = true;
        for (MatchSlot s : match.getSlots()) {
            if (s.getStatus() == SlotStatus.PLAYING.byteValue && !s.isFinished()) {
                allFinished = false;
                break;
            }
        }
        if (allFinished) {
            match.getPlayers().forEach(p -> {
                p.sendPacket(new MatchCompletePacket());
                match.getSlot(p).setStatus(SlotStatus.NOT_READY.byteValue);
            });
            match.setInProgress(false);
            match.enqueUpdate();
        }
        return true;
    }
}
