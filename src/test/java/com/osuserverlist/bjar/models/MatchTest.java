package com.osuserverlist.bjar.models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.osu.match.MatchTeamType;
import com.osuserverlist.bjar.models.osu.match.MatchTeams;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.multiplayer.MatchHistory;

class MatchTest {

    private static Match match(int... players) {
        Match match = Match.empty("Finals");
        for (int i = 0; i < players.length; i++) {
            match.getSlots()[i].setPlayerId(players[i]);
            match.getSlots()[i].setStatus(SlotStatus.NOT_READY.byteValue);
        }
        return match;
    }

    @Test
    void movingAPlayerFreesTheOldSlot() {
        Match match = match(7, 8);
        match.getSlots()[0].setTeam(MatchTeams.RED.byteValue);
        assertTrue(match.move(0, 5));
        assertEquals(7, match.getSlots()[5].getPlayerId());
        assertEquals(MatchTeams.RED.byteValue, match.getSlots()[5].getTeam());
        assertEquals(0, match.getSlots()[0].getPlayerId());
        assertEquals(SlotStatus.OPEN.byteValue, match.getSlots()[0].getStatus());
        assertFalse(match.move(5, 1), "somebody sits there");
    }

    @Test
    void resizingLocksWhatIsBeyondAndOpensWhatIsWithin() {
        Match match = match(7, 8, 9);
        match.resize(2);
        assertEquals(9, match.getSlots()[2].getPlayerId(), "nobody loses their seat");
        assertNull(match.getFreeSlot());
        match.resize(4);
        assertEquals(3, match.getFreeSlot());
    }

    @Test
    void teamModesPutEverybodyInATeam() {
        Match match = match(7, 8);
        match.changeTeamType(MatchTeamType.TEAM_VS);
        assertEquals(MatchTeams.RED.byteValue, match.getSlots()[1].getTeam());
        match.changeTeamType(MatchTeamType.HEAT_TO_HEAD);
        assertEquals(MatchTeams.NEUTRAL.byteValue, match.getSlots()[1].getTeam());
    }

    @Test
    void aGameIsOverOnceNobodyIsStillPlaying() {
        Match match = match(7, 8);
        for (MatchSlot slot : match.getSlots()) if (slot.getPlayerId() != 0) slot.setStatus(SlotStatus.PLAYING.byteValue);
        match.getSlots()[0].setFinished(true);
        assertFalse(match.isGameOver());
        match.getSlots()[1].reset();
        assertTrue(match.isGameOver());
    }

    @Test
    void theLastScoreFrameIsTheResult() {
        ByteBuffer frame = ByteBuffer.allocate(29).order(ByteOrder.LITTLE_ENDIAN);
        frame.putInt(90_000).put((byte) 3);
        for (int hits : new int[] { 300, 20, 5, 40, 10, 2 }) frame.putShort((short) hits);
        frame.putInt(1_234_567).putShort((short) 412).putShort((short) 3);
        MatchHistory.Result result = MatchHistory.result(frame.array());
        assertEquals(new MatchHistory.Result(300, 20, 5, 40, 10, 2, 1_234_567, 412), result);
        assertNull(MatchHistory.result(null));
        assertNull(MatchHistory.result(new byte[5]));
    }
}
