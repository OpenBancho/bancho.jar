package com.osuserverlist.bjar.modules.calculations;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.rosu.RosuBeatmap;
import com.osuserverlist.rosu.RosuException;
import com.osuserverlist.rosu.RosuPlay;
import com.osuserverlist.rosu.RosuResult;

/** The newest rosu-pp: the calculation of osu! written again in Rust, by MaxOhn. It comes from OpenBancho/rosu-pp-java. */
final class RosuPp {

    private static final ObjectMapper JSON = new ObjectMapper();

    private RosuPp() {
    }

    static boolean available() {
        return RosuBeatmap.isAvailable();
    }

    static double calculate(PpPlay play, byte[] file) throws Exception {
        try (RosuBeatmap map = RosuBeatmap.parse(file)) {
            RosuPlay wanted = RosuPlay.perfect(play.mode(), play.lazer(), mods(play)).withMisses(play.nmiss());
            if (play.maxCombo() >= 0) {
                wanted = wanted.withCombo(play.maxCombo());
            }
            if (!play.hasCounts()) {
                return map.calculate(wanted.withAccuracy(play.accuracy() * 100)).pp();
            }

            wanted = wanted.withHits(play.n300(), play.n100(), play.n50());
            if (play.mode() >= 2) {
                wanted = wanted.withGekiAndKatu(play.ngeki(), play.nkatu());
            }
            if (!play.lazer() && play.totalScore() > 0) {
                wanted = wanted.withLegacyTotalScore(play.totalScore());
            }
            RosuResult result = map.calculate(wanted);
            // Without the Classic mod slider ends count. Nobody said how many there were, so far all of them are hit.
            if (play.mode() == 0 && play.lazer() && play.mod("CL") == null) {
                int ends = play.sliderEnds(result.circles() + result.sliders() + result.spinners(), result.sliders(), result.largeTicks());
                if (ends < result.sliders()) {
                    result = map.calculate(wanted.withSliders(ends, result.largeTicks()));
                }
            }
            return result.pp();
        } catch (RosuException e) {
            // A play that cannot exist, like osu! on a beatmap of taiko, or a beatmap made to keep a calculator busy for hours.
            return 0;
        }
    }

    private static String mods(PpPlay play) throws Exception {
        if (play.lazerMods() == null) {
            return RosuPlay.bits(play.bits());
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (PpPlay.PpMod mod : play.lazerMods()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("acronym", mod.acronym());
            if (!mod.settings().isEmpty()) {
                entry.put("settings", mod.settings());
            }
            list.add(entry);
        }
        return JSON.writeValueAsString(list);
    }
}
