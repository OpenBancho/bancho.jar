package com.osuserverlist.bjar.modules.tournament;

import java.util.ArrayList;
import java.util.List;

/** Who meets whom in a tournament where one lost match is the end. */
public final class Bracket {

    private Bracket() {
    }

    /** How many rounds it takes until one is left. */
    public static int rounds(int teams) {
        return teams < 2 ? 0 : 32 - Integer.numberOfLeadingZeros(teams - 1);
    }

    /**
     * The first round, by seed from 1 on. The best two can only meet in the final, and when there are not enough teams the best
     * ones have no opponent, which is a 0.
     */
    public static List<int[]> firstRound(int teams) {
        List<Integer> order = List.of(1);
        for (int size = 2; size <= 1 << rounds(teams); size *= 2) {
            List<Integer> next = new ArrayList<>();
            for (int seed : order) {
                next.add(seed);
                next.add(size + 1 - seed);
            }
            order = next;
        }
        List<int[]> pairs = new ArrayList<>();
        for (int i = 0; i + 1 < order.size(); i += 2) {
            pairs.add(new int[] { order.get(i), order.get(i + 1) > teams ? 0 : order.get(i + 1) });
        }
        return pairs;
    }

    /** What a round is called, counted from 1. */
    public static String name(int round, int rounds) {
        return switch (rounds - round) {
            case 0 -> "Final";
            case 1 -> "Semifinals";
            case 2 -> "Quarterfinals";
            default -> "Round of " + (1 << (rounds - round + 1));
        };
    }
}
