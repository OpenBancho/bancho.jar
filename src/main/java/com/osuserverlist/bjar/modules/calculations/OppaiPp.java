package com.osuserverlist.bjar.modules.calculations;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import com.github.francesco149.koohii.Koohii;

/** oppai-ng: the pp of osu! before the changes of July 2021. This is the Java edition by the same author, Francesco149. */
final class OppaiPp {

    private static final int CHANGES_THE_MAP = Koohii.MODS_HR | Koohii.MODS_EZ | Koohii.MODS_DT | Koohii.MODS_NC | Koohii.MODS_HT;

    private OppaiPp() {
    }

    static double calculate(PpPlay play, byte[] map) throws Exception {
        Koohii.Map beatmap;
        try (var reader = new BufferedReader(new InputStreamReader(new ByteArrayInputStream(map), StandardCharsets.UTF_8))) {
            beatmap = new Koohii.Parser().map(reader);
        } catch (UnsupportedOperationException e) {
            // A beatmap of another mode, which nobody can play in osu!.
            return 0;
        }
        if (beatmap.mode != Koohii.MODE_STD || beatmap.objects.isEmpty() || beatmap.tpoints.isEmpty()) {
            return 0;
        }

        if (play.hasCounts() && play.n300() + play.n100() + play.n50() == 0) {
            return 0;
        }

        int bits = play.bits();
        if (play.lazerMods() != null) {
            bits = Koohii.mods_from_str(String.join("", play.lazerMods().stream().map(PpPlay.PpMod::acronym).toList()));
            bits = adjust(play, beatmap, bits);
        }

        var stars = new Koohii.DiffCalc().calc(beatmap, bits);

        var parameters = new Koohii.PPv2Parameters();
        parameters.beatmap = beatmap;
        parameters.aim_stars = stars.aim;
        parameters.speed_stars = stars.speed;
        parameters.mods = bits;
        parameters.combo = play.maxCombo();
        if (play.hasCounts()) {
            parameters.n300 = play.n300();
            parameters.n100 = play.n100();
            parameters.n50 = play.n50();
            parameters.nmiss = play.nmiss();
            leaveOneForCircles(parameters, beatmap);
        } else {
            var hits = new Koohii.Accuracy(play.accuracy() * 100, beatmap.objects.size(), play.nmiss());
            parameters.n300 = hits.n300;
            parameters.n100 = hits.n100;
            parameters.n50 = hits.n50;
        }
        return new Koohii.PPv2(parameters).total;
    }

    /**
     * oppai-ng takes sliders and spinners for 300s and looks at the accuracy of the rest. When no 300 is left for the rest, that accuracy
     * is next to nothing, but this edition then refuses to calculate or even takes it for 100 %. So there is always one left here.
     */
    private static void leaveOneForCircles(Koohii.PPv2Parameters parameters, Koohii.Map map) {
        if (parameters.n300 == 0) {
            parameters.n300 = 1;
            parameters.n100 = Math.max(0, parameters.n100 - 1);
        }
        if (parameters.n300 > map.nsliders + map.nspinners) {
            return;
        }
        parameters.beatmap = null;
        parameters.mode = map.mode;
        parameters.base_ar = map.ar;
        parameters.base_od = map.od;
        parameters.max_combo = map.max_combo();
        parameters.nobjects = map.objects.size();
        parameters.nsliders = parameters.n300 - 1;
        parameters.ncircles = parameters.nobjects - parameters.nsliders;
    }

    /**
     * osu!(lazer) lets players change the speed and the difficulty of a beatmap. oppai only knows the usual mods, so the beatmap gets
     * the other values before it is calculated.
     *
     * @return the mods that are left to apply
     */
    private static int adjust(PpPlay play, Koohii.Map beatmap, int bits) {
        PpPlay.PpMod difficulty = play.mod("DA");
        PpPlay.PpMod faster = play.mod("DT", "NC");
        PpPlay.PpMod slower = play.mod("HT", "DC");
        double usual = faster != null ? 1.5 : slower != null ? 0.75 : 1;
        PpPlay.PpMod speedMod = faster != null ? faster : slower;
        Double speed = speedMod == null ? null : speedMod.number("speed_change");

        if (difficulty == null && (speed == null || Math.abs(speed - usual) < 0.0001) && play.mod("DC") == null) {
            return bits;
        }

        double factor = (bits & Koohii.MODS_HR) != 0 ? 1.4 : (bits & Koohii.MODS_EZ) != 0 ? 0.5 : 1;
        double size = (bits & Koohii.MODS_HR) != 0 ? 1.3 : (bits & Koohii.MODS_EZ) != 0 ? 0.5 : 1;
        double ar = Math.min(10, beatmap.ar * factor);
        double od = Math.min(10, beatmap.od * factor);
        double cs = Math.min(10, beatmap.cs * size);
        if (difficulty != null) {
            ar = orElse(difficulty.number("approach_rate"), ar);
            od = orElse(difficulty.number("overall_difficulty"), od);
            cs = orElse(difficulty.number("circle_size"), cs);
        }

        double rate = orElse(speed, usual);
        if (rate > 0 && rate != 1) {
            beatmap.objects.forEach(object -> object.time /= rate);
            for (Koohii.Timing point : beatmap.tpoints) {
                point.time /= rate;
                // Below zero it is the speed of sliders, not the length of a beat.
                if (point.ms_per_beat > 0) {
                    point.ms_per_beat /= rate;
                }
            }
            double preempt = (ar <= 5 ? 1800 - 120 * ar : 1200 - 150 * (ar - 5)) / rate;
            ar = preempt > 1200 ? (1800 - preempt) / 120 : 5 + (1200 - preempt) / 150;
            od = (80 - (80 - 6 * od) / rate) / 6;
        }
        beatmap.ar = (float) ar;
        beatmap.od = (float) od;
        beatmap.cs = (float) cs;
        return bits & ~CHANGES_THE_MAP;
    }

    private static double orElse(Double value, double other) {
        return value == null ? other : value;
    }
}
