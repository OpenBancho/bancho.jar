package com.osuserverlist.bjar.modules.replay;

import java.util.List;
import java.util.function.DoubleFunction;

import com.osuserverlist.bjar.modules.render.OsrReplay;
import com.osuserverlist.bjar.modules.render.OsuMap;

/**
 * Plays a replay of taiko, catch or mania against its map and counts what it would have reached. Staff compare that with the score:
 * a few judgements differ in honest plays too, because this follows the rules of the game and is not the game.
 */
public final class ReplayCheck {

    private static final int EASY = 2, HARD_ROCK = 16, DOUBLE_TIME = 64, RELAX = 128, HALF_TIME = 256, NIGHTCORE = 512, AUTOPLAY = 2048,
            AUTOPILOT = 8192, RANDOM = 1 << 21, SCORE_V2 = 1 << 29, MIRROR = 1 << 30;
    /** How far a replay may be from the music, in milliseconds. Players set this in the game, and the replay does not say it. */
    private static final int MOST_SHIFT = 40;

    /**
     * @param found     the judgements that came out
     * @param shift     by how many milliseconds the replay had to be moved to fit best
     * @param error     how early (below 0) or late the presses were on average, or null for catch
     * @param deviation the unstable rate, or null for catch
     */
    public record Outcome(Counts found, int shift, Double error, Double deviation) {
    }

    private ReplayCheck() {
    }

    /** @return why this play cannot be checked, or null */
    public static String problem(int mode, int mods, OsuMap map) {
        if (mode < 1 || mode > 3) {
            return "Only taiko, catch and mania can be checked.";
        }
        if ((mods & (RELAX | AUTOPILOT | AUTOPLAY)) != 0) {
            return "Plays with Relax cannot be checked.";
        }
        if (mode == 3 && map.mode != 3) {
            return "Mania plays of converted maps cannot be checked.";
        }
        if (mode == 3 && (mods & (RANDOM | SCORE_V2)) != 0) {
            return "Mania plays with Random or ScoreV2 cannot be checked.";
        }
        return map.mode != 0 && map.mode != mode ? "The map belongs to another mode." : null;
    }

    /** @param lazer whether jarsu made the replay, which counts long notes of mania twice */
    public static Outcome run(int mode, int mods, boolean lazer, OsuMap map, OsrReplay replay, Counts claimed) {
        double scale = (mods & HARD_ROCK) != 0 ? 1.4 : (mods & EASY) != 0 ? 0.5 : 1;
        double od = Math.min(10, map.od * scale);
        double rate = (mods & (DOUBLE_TIME | NIGHTCORE)) != 0 ? 1.5 : (mods & HALF_TIME) != 0 ? 0.75 : 1;

        DoubleFunction<Play> judge = switch (mode) {
            case 1 -> {
                List<TaikoPlay.Note> notes = TaikoPlay.notes(map);
                yield shift -> TaikoPlay.judge(notes, od, replay, shift);
            }
            case 2 -> {
                List<CatchPlay.Falling> objects = CatchPlay.objects(map, (mods & HARD_ROCK) != 0);
                // Hard Rock makes the circles smaller by less than the rest.
                double cs = Math.min(10, map.cs * ((mods & HARD_ROCK) != 0 ? 1.3 : scale));
                yield shift -> CatchPlay.judge(objects, cs, replay, shift);
            }
            default -> {
                double windows = rate * ((mods & HARD_ROCK) != 0 ? 1 / 1.4 : (mods & EASY) != 0 ? 1.4 : 1);
                yield shift -> ManiaPlay.judge(map, replay, map.od, windows, (mods & MIRROR) != 0, lazer, shift);
            }
        };

        Play best = judge.apply(0);
        int shift = 0;
        for (int size = 5; size <= MOST_SHIFT; size += 5) {
            for (int tried : new int[] { size, -size }) {
                Play play = judge.apply(tried);
                if (play.counts().distance(claimed) < best.counts().distance(claimed)) {
                    best = play;
                    shift = tried;
                }
            }
        }
        if (best.errors.isEmpty()) {
            return new Outcome(best.counts(), shift, null, null);
        }
        double average = best.errors.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double spread = Math.sqrt(best.errors.stream().mapToDouble(off -> (off - average) * (off - average)).average().orElse(0));
        return new Outcome(best.counts(), shift, average / rate, spread * 10 / rate);
    }
}
