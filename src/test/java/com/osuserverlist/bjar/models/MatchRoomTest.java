package com.osuserverlist.bjar.models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.match.MatchSpecialMode;
import com.osuserverlist.bjar.models.osu.match.MatchTeamType;
import com.osuserverlist.bjar.models.osu.match.MatchTeams;
import com.osuserverlist.bjar.models.osu.match.MatchType;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.packets.BanchoPacketWriter;

class MatchRoomTest {

    private static final int DT = Mods.DoubleTime.getValue();
    private static final int HD = Mods.Hidden.getValue();

    private final Match match = Match.empty("Room");
    private final Player host = new Player(5, false, "a");
    private final Player guest = new Player(6, false, "b");

    @Test
    void newRoomKeepsOnlyTheLockedSeats() {
        match.getSlots()[0].setPlayerId(99);
        match.getSlots()[0].setStatus(SlotStatus.READY.byteValue);
        match.getSlots()[3].setStatus(SlotStatus.LOCKED.byteValue);
        match.setInProgress(true);
        match.prepareNew(5);
        assertEquals(5, match.getHostId());
        assertFalse(match.isInProgress());
        assertEquals(0, match.getSlots()[0].getPlayerId());
        assertEquals(SlotStatus.OPEN.byteValue, match.getSlots()[0].getStatus());
        assertEquals(SlotStatus.LOCKED.byteValue, match.getSlots()[3].getStatus());
    }

    @Test
    void roomWithoutAnOpenSeatStillHasOneForItsHost() {
        for (var slot : match.getSlots()) slot.setStatus(SlotStatus.LOCKED.byteValue);
        match.prepareNew(5);
        assertTrue(match.seat(host));
        assertFalse(match.seat(guest));
    }

    @Test
    void playersOfATeamRoomGetATeam() {
        match.setTeamType(MatchTeamType.TEAM_VS);
        match.prepareNew(5);
        match.seat(host);
        assertEquals(MatchTeams.RED.byteValue, match.getSlots()[0].getTeam());
    }

    @Test
    void freeModMovesTheModsAndBack() {
        match.prepareNew(5);
        match.seat(host);
        match.seat(guest);
        match.setMods(DT | HD);

        match.changeSpecialMode(MatchSpecialMode.FREE_MOD);
        assertEquals(DT, match.getMods());
        assertEquals(HD, match.getSlots()[0].getMods());
        assertEquals(HD, match.getSlots()[1].getMods());

        match.getSlots()[1].setMods(0);
        match.changeSpecialMode(MatchSpecialMode.NONE);
        assertEquals(DT | HD, match.getMods());
        assertEquals(0, match.getSlots()[0].getMods());
    }

    @Test
    void onlyThePeopleInTheRoomGetThePassword() {
        match.setRoomPassword("geheim");
        match.prepareNew(5);
        match.seat(host);
        assertTrue(written(host).contains("geheim"));
        assertFalse(written(guest).contains("geheim"));
    }

    @Test
    void brokenValuesOfAClientFallBack() {
        assertEquals(MatchType.STANDARD, MatchType.byByte((byte) 77));
        assertEquals(MatchTeamType.HEAT_TO_HEAD, MatchTeamType.byByte((byte) 77));
    }

    private String written(Player reader) {
        BanchoPacketWriter writer = new BanchoPacketWriter();
        writer.startPacket(com.osuserverlist.bjar.modules.packets.ServerPacketEngine.ServerPackets.UPDATE_MATCH);
        writer.writeMatch(match, reader);
        writer.endPacket();
        return new String(writer.getPackets(), StandardCharsets.ISO_8859_1);
    }
}
