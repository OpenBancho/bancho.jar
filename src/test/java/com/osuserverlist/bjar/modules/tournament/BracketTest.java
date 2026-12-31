package com.osuserverlist.bjar.modules.tournament;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class BracketTest {

    private static String pairs(int teams) {
        return Bracket.firstRound(teams).stream().map(pair -> pair[0] + "-" + pair[1]).collect(Collectors.joining(" "));
    }

    @Test
    void theBestMeetTheWeakestFirst() {
        assertEquals("1-2", pairs(2));
        assertEquals("1-8 4-5 2-7 3-6", pairs(8));
    }

    @Test
    void theBestGoOnWithoutAnOpponentWhenTeamsAreMissing() {
        assertEquals("1-0 4-5 2-0 3-0", pairs(5));
        assertEquals("", pairs(1));
    }

    @Test
    void everybodyPlaysOnceAndNobodyWaitsForNobody() {
        for (int teams = 2; teams <= 130; teams++) {
            Set<Integer> seen = new HashSet<>();
            List<int[]> round = Bracket.firstRound(teams);
            assertEquals(1 << (Bracket.rounds(teams) - 1), round.size());
            for (int[] pair : round) {
                assertTrue(pair[0] > 0 && pair[0] <= teams && seen.add(pair[0]));
                assertTrue(pair[1] == 0 || seen.add(pair[1]));
            }
            assertEquals(teams, seen.size());
        }
    }

    @Test
    void roundsHaveNames() {
        assertEquals("Final", Bracket.name(4, 4));
        assertEquals("Quarterfinals", Bracket.name(2, 4));
        assertEquals("Round of 16", Bracket.name(1, 4));
    }
}
