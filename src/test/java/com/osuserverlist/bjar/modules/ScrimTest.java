package com.osuserverlist.bjar.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.match.MatchScoringType;
import com.osuserverlist.bjar.models.osu.match.MatchTeamType;
import com.osuserverlist.bjar.models.osu.match.MatchTeams;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.multiplayer.MatchHistory.Result;
import com.osuserverlist.bjar.modules.multiplayer.Pick;
import com.osuserverlist.bjar.modules.multiplayer.Scrim;
import com.osuserverlist.bjar.modules.multiplayer.Scrim.Outcome;

class ScrimTest {

    private final Match match = Match.empty("Finals");
    private int seats;

    private MatchSlot play(int userId, MatchTeams team, int score, int combo, int n300, int misses) {
        MatchSlot slot = match.getSlots()[seats++];
        slot.setPlayerId(userId);
        slot.setTeam(team.byteValue);
        slot.setStatus(SlotStatus.PLAYING.byteValue);
        slot.setLastFrame(ByteBuffer.allocate(29).order(ByteOrder.LITTLE_ENDIAN).position(5).putShort((short) n300).putShort((short) 0).putShort((short) 0)
                .putShort((short) 0).putShort((short) 0).putShort((short) misses).putInt(score).putShort((short) combo).array());
        return slot;
    }

    @Test
    void theHigherScoreWins() {
        play(7, MatchTeams.NEUTRAL, 900, 10, 10, 0);
        play(8, MatchTeams.NEUTRAL, 1000, 5, 10, 5);
        assertEquals(8, Scrim.judge(match).winner());
        assertEquals(List.of(8, 7), List.copyOf(Scrim.judge(match).values().keySet()));

        match.setScoringType(MatchScoringType.COMBO);
        assertEquals(7, Scrim.judge(match).winner());
        match.setScoringType(MatchScoringType.ACCURACY);
        assertEquals(7, Scrim.judge(match).winner());
    }

    @Test
    void whoFailedOrLeftCountsNothing() {
        play(7, MatchTeams.NEUTRAL, 900, 10, 10, 0).setFailed(true);
        play(8, MatchTeams.NEUTRAL, 100, 5, 10, 5);
        assertEquals(8, Scrim.judge(match).winner());

        match.getSlots()[1].setFailed(true);
        assertEquals(0, Scrim.judge(match).winner(), "everybody failed");

        match.getSlots()[0].setFailed(false);
        match.getSlots()[1].reset();
        assertEquals(7, Scrim.judge(match).winner());
    }

    @Test
    void aDrawGivesNoPoint() {
        play(7, MatchTeams.NEUTRAL, 900, 10, 10, 0);
        play(8, MatchTeams.NEUTRAL, 900, 5, 10, 5);
        Scrim scrim = new Scrim(3, false);
        scrim.add(Scrim.judge(match));
        assertTrue(scrim.points().isEmpty());
        assertEquals(0, Scrim.judge(Match.empty("nobody")).winner());
    }

    @Test
    void teamsAddUp() {
        match.setTeamType(MatchTeamType.TEAM_VS);
        play(7, MatchTeams.RED, 600, 10, 10, 0);
        play(8, MatchTeams.RED, 500, 10, 10, 10);
        play(9, MatchTeams.BLUE, 1000, 10, 10, 2);
        assertEquals(Scrim.RED, Scrim.judge(match).winner());

        match.setScoringType(MatchScoringType.ACCURACY);
        assertEquals(Scrim.BLUE, Scrim.judge(match).winner(), "a bigger team is not better by itself");

        match.setScoringType(MatchScoringType.SCORE);
        match.setTeamType(MatchTeamType.TAG_TEAM_VS);
        assertEquals(Scrim.BLUE, Scrim.judge(match).winner(), "a tag team shares one score");
    }

    @Test
    void theFirstToEnoughPointsWins() {
        Scrim scrim = new Scrim(5, true);
        assertEquals(3, scrim.needed());
        assertEquals(Map.of(Scrim.RED, 0, Scrim.BLUE, 0), scrim.points());
        for (int side : new int[] { Scrim.RED, Scrim.BLUE, Scrim.BLUE }) {
            scrim.add(new Outcome(side, Map.of()));
        }
        assertEquals(List.of(Scrim.BLUE, Scrim.RED), List.copyOf(scrim.points().keySet()));
        assertEquals(0, scrim.champion());
        assertEquals(Scrim.BLUE, scrim.undo());
        scrim.add(new Outcome(Scrim.BLUE, Map.of()));
        scrim.add(new Outcome(Scrim.BLUE, Map.of()));
        assertEquals(Scrim.BLUE, scrim.champion());
        scrim.add(new Outcome(Scrim.RED, Map.of()));
        assertEquals(1, scrim.points().get(Scrim.RED), "the match is over");
        assertEquals(0, new Scrim(1, false).undo());
        assertThrows(IllegalArgumentException.class, () -> new Scrim(4, true));
    }

    @Test
    void accuracyByMode() {
        Result result = new Result(80, 20, 0, 100, 10, 0, 0, 0);
        assertEquals(86.67, result.accuracy(0), 0.01);
        assertEquals(90, result.accuracy(1), 0.01);
        assertEquals(90.91, result.accuracy(2), 0.01);
        assertEquals(92.06, result.accuracy(3), 0.01);
        assertEquals(0, new Result(0, 0, 0, 0, 0, 0, 0, 0).accuracy(0));
    }

    @Test
    void picksSayTheirMods() {
        assertEquals(Mods.Hidden.getValue(), Pick.parse(" hd2 ").mods());
        assertEquals("HD2", Pick.parse(" hd2 ").toString());
        assertEquals(Mods.Hidden.getValue() | Mods.DoubleTime.getValue(), Pick.parse("HDDT1").mods());
        assertEquals(0, Pick.parse("NM1").mods());
        assertTrue(Pick.parse("FM1").freemod() && Pick.parse("TB1").freemod() && !Pick.parse("NM1").freemod());
        for (String wrong : new String[] { null, "", "HD", "2", "HD0", "XX1", "HDD1", "HD 2", "HD123" }) {
            assertNull(Pick.parse(wrong), wrong);
        }
        assertEquals("NM3", Pick.of(0, 3).toString());
        assertEquals("HD1", Pick.of(Mods.Hidden.getValue(), 1).toString());
    }

    @Test
    void poolsAreListedAsTheyArePlayed() {
        assertEquals("NM1 NM2 NM10 HD1 DT1 HDHR1 TB1", String.join(" ", Stream.of("TB1", "DT1", "NM10", "HDHR1", "NM2", "HD1", "NM1")
                .map(Pick::parse).sorted(Pick.SORTING).map(Pick::toString).toList()));
    }
}
