package com.osuserverlist.bjar.modules.replay;

/** The judgements of a play, named like the columns of a score. What they stand for depends on the mode. */
public record Counts(int n300, int n100, int n50, int geki, int katu, int miss) {

    /** How many judgements are different. */
    public int distance(Counts other) {
        return Math.abs(n300 - other.n300) + Math.abs(n100 - other.n100) + Math.abs(n50 - other.n50)
                + Math.abs(geki - other.geki) + Math.abs(katu - other.katu) + Math.abs(miss - other.miss);
    }

    /** From 0 to 100, as stable counts it. */
    public double accuracy(int mode) {
        double reached;
        double total;
        switch (mode) {
            case 1 -> {
                reached = n300 + n100 * 0.5;
                total = n300 + n100 + miss;
            }
            case 2 -> {
                reached = n300 + n100 + n50;
                total = n300 + n100 + n50 + katu + miss;
            }
            case 3 -> {
                reached = n300 + geki + katu * 2 / 3.0 + n100 / 3.0 + n50 / 6.0;
                total = n300 + geki + katu + n100 + n50 + miss;
            }
            default -> {
                reached = n300 + n100 / 3.0 + n50 / 6.0;
                total = n300 + n100 + n50 + miss;
            }
        }
        return total == 0 ? 0 : reached * 100 / total;
    }
}
