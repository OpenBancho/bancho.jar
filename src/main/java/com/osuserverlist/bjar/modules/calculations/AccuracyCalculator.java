package com.osuserverlist.bjar.modules.calculations;

import com.osuserverlist.bjar.models.essentials.Score;

public class AccuracyCalculator {
    public static double calculateAccuracy(Score s) {
        int baseMode = Math.floorMod(s.getMode(), 4);
        int n300 = s.getN300();
        int n100 = s.getN100();
        int n50 = s.getN50();
        int ngeki = s.getNgeki();
        int nkatu = s.getNkatu();
        int nMiss = s.getNmiss();

        return switch (baseMode) {
            case 1 -> {
                // taiko
                int total = n300 + n100 + nMiss;
                yield total == 0 ? 0.0 : (n300 + 0.5 * n100) / total;
            }
            case 2 -> {
                // catch
                int total = n300 + n100 + n50 + nkatu + nMiss;
                yield total == 0 ? 0.0 : (double) (n300 + n100 + n50) / total;
            }
            case 3 -> {
                // mania
                int total = n300 + ngeki + nkatu + n100 + n50 + nMiss;
                yield total == 0 ? 0.0
                        : (300.0 * (n300 + ngeki) + 200.0 * nkatu + 100.0 * n100 + 50.0 * n50)
                                / (300.0 * total);
            }
            default -> {
                // osu!standard
                int total = n300 + n100 + n50 + nMiss;
                yield total == 0 ? 0.0
                        : (300.0 * n300 + 100.0 * n100 + 50.0 * n50) / (300.0 * total);
            }
        };
    }
}
