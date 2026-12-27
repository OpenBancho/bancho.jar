package com.osuserverlist.bjar.modules.calculations;

import java.util.Map;

import io.github.nanamochi.osu_native.wrapper.attributes.difficulty.DifficultyAttributes;
import io.github.nanamochi.osu_native.wrapper.attributes.difficulty.OsuDifficultyAttributes;
import io.github.nanamochi.osu_native.wrapper.factories.DifficultyCalculatorFactory;
import io.github.nanamochi.osu_native.wrapper.factories.PerformanceCalculatorFactory;
import io.github.nanamochi.osu_native.wrapper.objects.Beatmap;
import io.github.nanamochi.osu_native.wrapper.objects.Mod;
import io.github.nanamochi.osu_native.wrapper.objects.ModsCollection;
import io.github.nanamochi.osu_native.wrapper.objects.Ruleset;
import io.github.nanamochi.osu_native.wrapper.objects.ScoreInfo;

/** osu-native: the code of osu! itself. */
public final class NativePp {

    private NativePp() {
    }

    static double calculate(PpPlay play, byte[] map) throws Exception {
        try (Beatmap beatmap = Beatmap.fromBytes(map);
             Ruleset ruleset = Ruleset.fromId(play.mode());
             var performance = PerformanceCalculatorFactory.create(ruleset);
             var difficulty = DifficultyCalculatorFactory.create(ruleset, beatmap);
             ModsCollection mods = mods(play)) {
            DifficultyAttributes attributes = difficulty.calculate(mods);

            ScoreInfo score = new ScoreInfo();
            score.setAccuracy(play.accuracy());
            score.setMaxCombo(play.maxCombo() >= 0 ? play.maxCombo() : attributes.getMaxCombo());
            score.setCountMiss(play.nmiss());
            score.setCountMeh(play.n50());
            score.setCountOk(play.n100());
            score.setCountGood(play.nkatu());
            score.setCountPerfect(play.ngeki());
            score.setCountGreat(play.hasCounts() ? play.n300() : objects(map));
            if (!play.lazer() && play.totalScore() > 0) {
                score.setLegacyTotalScore(play.totalScore());
            }
            if (play.lazer() && play.mod("CL") == null && attributes instanceof OsuDifficultyAttributes osu) {
                int objects = osu.getHitCircleCount() + osu.getSliderCount() + osu.getSpinnerCount();
                int ticks = Math.max(0, osu.getMaxCombo() - objects - osu.getSliderCount());
                score.setCountSliderTailHit(play.sliderEnds(objects, osu.getSliderCount(), ticks));
                score.setCountLargeTickHit(ticks);
            }
            return performance.calculate(ruleset, beatmap, mods, score, attributes).getTotal();
        }
    }

    /** The mods of a play for osu-native, with their settings. The caller closes the collection. */
    public static ModsCollection mods(PpPlay play) {
        ModsCollection mods = ModsCollection.create();
        for (PpPlay.PpMod wanted : play.modList()) {
            add(mods, wanted);
        }
        // Without it osu!(stable) plays would be calculated by the rules of osu!(lazer).
        if (!play.lazer()) {
            add(mods, new PpPlay.PpMod("CL", Map.of()));
        }
        return mods;
    }

    private static void add(ModsCollection mods, PpPlay.PpMod wanted) {
        try {
            Mod mod = Mod.create(wanted.acronym());
            for (var setting : wanted.settings().entrySet()) {
                switch (setting.getValue()) {
                    case Boolean value -> mod.setSettingBoolean(setting.getKey(), value);
                    case Integer value -> mod.setSettingsInteger(setting.getKey(), value);
                    case Number value -> mod.setSettingsFloat(setting.getKey(), value.floatValue());
                    case null, default -> { }
                }
            }
            mods.add(mod);
        } catch (Exception e) {
            // A mod or a setting osu! does not know changes nothing.
        }
    }

    private static int objects(byte[] map) {
        String text = new String(map, java.nio.charset.StandardCharsets.UTF_8);
        int start = text.indexOf("[HitObjects]");
        return start < 0 ? 0 : (int) text.substring(start + 12).lines().filter(line -> !line.isBlank()).count();
    }
}
