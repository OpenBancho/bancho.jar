package com.osuserverlist.bjar.modules.calculations;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.nanamochi.rosu_pp_jar.Beatmap;
import io.github.nanamochi.rosu_pp_jar.GameMode;
import io.github.nanamochi.rosu_pp_jar.Mods;
import io.github.nanamochi.rosu_pp_jar.OsuDifficultyAttributes;
import io.github.nanamochi.rosu_pp_jar.Performance;
import io.github.nanamochi.rosu_pp_jar.PerformanceAttributes;
import io.github.nanamochi.rosu_pp_jar.SpecificDifficultyAttributes;

/** rosu-pp 3.1.0, with the pp osu! had in most of 2025. {@link RosuPp} is the newest one. */
final class Rosu2025Pp {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameMode[] MODES = { GameMode.OSU, GameMode.TAIKO, GameMode.CATCH, GameMode.MANIA };

    private static final class Library {
        static final boolean LOADED = load();

        private static boolean load() {
            try {
                Mods.fromBits(0).close();
                return true;
            } catch (Throwable e) {
                // There is no build for this computer.
                return false;
            }
        }
    }

    private Rosu2025Pp() {
    }

    static boolean available() {
        return Library.LOADED;
    }

    static double calculate(PpPlay play, byte[] map) throws Exception {
        try (Beatmap file = Beatmap.fromBytes(map); Mods mods = mods(play)) {
            GameMode mode = MODES[play.mode()];
            if (file.isSuspicious() || file.getMode() != mode && file.getMode() != GameMode.OSU) {
                return 0;
            }
            if (file.getMode() == mode) {
                return calculate(play, file, mods);
            }
            try (Beatmap converted = file.convert(mode, mods)) {
                return calculate(play, converted, mods);
            }
        }
    }

    private static double calculate(PpPlay play, Beatmap map, Mods mods) {
        try (Performance performance = Performance.create(map)) {
            performance.setMods(mods);
            performance.setLazer(play.lazer());
            if (play.maxCombo() >= 0) {
                performance.setCombo(play.maxCombo());
            }
            performance.setMisses(play.nmiss());
            if (!play.hasCounts()) {
                performance.setAccuracy(play.accuracy() * 100);
                return performance.calculate().pp();
            }

            performance.setN300(play.n300());
            performance.setN100(play.n100());
            performance.setN50(play.n50());
            if (play.mode() >= 2) {
                performance.setNGeki(play.ngeki());
                performance.setNKatu(play.nkatu());
            }

            PerformanceAttributes result = performance.calculate();
            // Without the Classic mod slider ends count. Nobody said how many there were, so far all of them are hit.
            if (play.lazer() && play.mod("CL") == null && result.difficultyAttributes()
                    .getSpecificDifficultyAttributes() instanceof SpecificDifficultyAttributes.Osu(OsuDifficultyAttributes osu)) {
                int objects = osu.nCircles() + osu.nSliders() + osu.nSpinners();
                int ends = play.sliderEnds(objects, osu.nSliders(), osu.nLargeTicks());
                if (ends < osu.nSliders()) {
                    performance.setSliderEndHits(ends);
                    result = performance.calculate();
                }
            }
            return result.pp();
        }
    }

    private static Mods mods(PpPlay play) throws Exception {
        if (play.lazerMods() == null) {
            return Mods.fromBits(play.bits());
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
        return Mods.fromJson(JSON.writeValueAsString(list));
    }
}
