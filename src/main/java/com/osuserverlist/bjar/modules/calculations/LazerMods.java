package com.osuserverlist.bjar.modules.calculations;

import com.osuserverlist.shared.pp.PpPlay;
import java.util.Set;

/** Which mods of osu!(lazer) still give pp. The rule of lazer.jar ({@code UserResponseBuilder.isScoreRankedForPp}); change both. */
public final class LazerMods {

    /** Autoplay, Random, Cinema, Target Practice, Co-op and ScoreV2. */
    private static final int UNRANKED = 1 << 11 | 1 << 21 | 1 << 22 | 1 << 23 | 1 << 25 | 1 << 29;
    private static final int MIRROR = 1 << 30;

    private static final Set<String> EVERY_MODE = Set.of("NM", "NF", "EZ", "TD", "HD", "HR", "SD", "DT", "HT", "NC", "DC", "FL", "SO", "PF",
            "CL", "RX", "AP");
    private static final Set<String> MANIA = Set.of("FI", "MR", "1K", "2K", "3K", "4K", "5K", "6K", "7K", "8K", "9K");

    private LazerMods() {
    }

    public static boolean givePp(int bits, String lazerMods, int mode) {
        boolean mania = mode % 4 == 3;
        if ((bits & UNRANKED) != 0 || (bits & MIRROR) != 0 && !mania) {
            return false;
        }
        var mods = PpPlay.parseMods(lazerMods);
        return mods == null || mods.stream().allMatch(mod -> givesPp(mod, mania));
    }

    private static boolean givesPp(PpPlay.PpMod mod, boolean mania) {
        if (!EVERY_MODE.contains(mod.acronym()) && !(mania && MANIA.contains(mod.acronym()))) {
            return false;
        }
        Double speed = mod.number("speed_change");
        return speed == null || switch (mod.acronym()) {
            case "DT", "NC" -> Math.abs(speed - 1.5) <= 1e-4;
            case "HT", "DC" -> Math.abs(speed - 0.75) <= 1e-4;
            default -> true;
        };
    }
}
