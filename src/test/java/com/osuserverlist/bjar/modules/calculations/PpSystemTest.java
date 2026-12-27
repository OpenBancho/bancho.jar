package com.osuserverlist.bjar.modules.calculations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 300 objects, 50 of them sliders. The beatmap is made up. */
class PpSystemTest {

    private static final List<PpSystem> SYSTEMS = List.of(PpSystem.ROSU_2026, PpSystem.OSU_NATIVE, PpSystem.ROSU_2025, PpSystem.OPPAI);

    private static byte[] map() throws Exception {
        try (var file = PpSystemTest.class.getResourceAsStream("/pp-test.osu")) {
            return file.readAllBytes();
        }
    }

    private static PpPlay stable(int mode, int mods, int combo, int n100, int nmiss) {
        int n300 = 300 - n100 - nmiss;
        return new PpPlay(mode, mods, null, false, (n300 + n100 / 3.0) / 300, combo, n300, n100, 0, nmiss, 0, 0, 0);
    }

    private static PpPlay lazer(double accuracy, Object... mods) {
        return new PpPlay(0, 0, PpPlay.mods(List.of(mods)), true, accuracy, 350, 300, 0, 0, 0, 0, 0, 0);
    }

    private static Map<String, Object> mod(String acronym, String setting, Object value) {
        return Map.of("acronym", acronym, "settings", Map.of(setting, value));
    }

    @Test
    void theSystemsRunHereAndAgreeRoughly() throws Exception {
        for (PpSystem system : SYSTEMS) {
            assertTrue(system.available(), system.label());
            double pp = system.calculate(stable(0, 0, 350, 0, 0), map());
            System.out.printf("%-16s SS %.3f, HDDT %.3f, 1 miss %.3f, 10x100 %.3f%n", system.label(), pp,
                    system.calculate(stable(0, 72, 350, 0, 0), map()), system.calculate(stable(0, 0, 200, 0, 1), map()),
                    system.calculate(stable(0, 0, 350, 10, 0), map()));
            assertTrue(pp > 20 && pp < 400, system.label() + " " + pp);
            assertTrue(system.calculate(stable(0, 72, 350, 0, 0), map()) > pp * 1.5, system.label());
            assertTrue(system.calculate(stable(0, 0, 200, 0, 1), map()) < pp, system.label());
            assertTrue(system.calculate(stable(0, 0, 350, 10, 0), map()) < pp, system.label());
        }
    }

    @Test
    void theNewestComesFirst() {
        assertEquals(List.of(PpSystem.ROSU_2026, PpSystem.OSU_NATIVE, PpSystem.ROSU_2025, PpSystem.OPPAI, PpSystem.WEB_SERVICE),
                PpSystem.newestFirst());
        assertEquals("", PpSystem.DEFAULT.matchesUntil);
        assertEquals(PpSystem.values().length, java.util.Arrays.stream(PpSystem.values()).map(PpSystem::label).distinct().count());
    }

    @Test
    void relaxCountsLikeThePlayWithoutItInStable() throws Exception {
        for (PpSystem system : SYSTEMS) {
            assertEquals(system.calculate(stable(0, 0, 350, 0, 0), map()), system.calculate(stable(0, 128, 350, 0, 0), map()), system.label());
        }
    }

    @Test
    void aBadPlayIsCalculatedToo() throws Exception {
        for (PpSystem system : SYSTEMS) {
            // Fewer 300s than sliders.
            double bad = system.calculate(stable(0, 0, 60, 240, 30), map());
            assertTrue(bad > 0 && bad < system.calculate(stable(0, 0, 200, 60, 10), map()), system.label() + " " + bad);
            // Not a single 300, and nothing hit at all.
            assertTrue(system.calculate(stable(0, 0, 60, 270, 30), map()) <= bad, system.label());
            assertTrue(system.calculate(stable(0, 0, 0, 0, 300), map()) < 1, system.label());
        }
    }

    @Test
    void anAccuracyIsEnough() throws Exception {
        for (PpSystem system : SYSTEMS) {
            double full = system.calculate(stable(0, 0, -1, 0, 0), map());
            assertEquals(full, system.calculate(PpPlay.withAccuracy(0, 0, 1), map()), 0.5, system.label());
            assertTrue(system.calculate(PpPlay.withAccuracy(0, 0, 0.95), map()) < full, system.label());
        }
    }

    @Test
    void settingsOfLazerModsCount() throws Exception {
        for (PpSystem system : SYSTEMS) {
            double usual = system.calculate(lazer(1, "DT"), map());
            assertEquals(usual, system.calculate(lazer(1, mod("DT", "speed_change", 1.5)), map()), 0.01, system.label());
            assertTrue(system.calculate(lazer(1, mod("DT", "speed_change", 1.2)), map()) < usual, system.label());
            assertTrue(system.calculate(lazer(1, mod("DT", "speed_change", 1.2)), map()) > system.calculate(lazer(1), map()), system.label());
        }
    }

    @Test
    void droppedSliderEndsCostPp() throws Exception {
        // 50 sliders with 150 each: 20 of them dropped.
        double possible = 300 * 300 + 50 * 150;
        PpPlay dropped = lazer((possible - 20 * 150) / possible);
        assertEquals(30, dropped.sliderEnds(300, 50, 0));
        assertEquals(50, lazer(1).sliderEnds(300, 50, 0));
        for (PpSystem system : List.of(PpSystem.ROSU_2026, PpSystem.OSU_NATIVE, PpSystem.ROSU_2025)) {
            assertTrue(system.calculate(dropped, map()) < system.calculate(lazer(1), map()), system.label());
        }
    }

    @Test
    void modesASystemDoesNotKnowGoToTheDefault() throws Exception {
        assertEquals(PpSystem.OPPAI, PpSystem.OPPAI.forMode(0));
        for (int mode = 1; mode < 4; mode++) {
            assertEquals(PpSystem.ROSU_2026, PpSystem.OPPAI.forMode(mode));
            assertEquals(PpSystem.OSU_NATIVE, PpSystem.OSU_NATIVE.forMode(mode));
            PpPlay play = new PpPlay(mode, 0, null, false, 1, 300, mode == 3 ? 0 : 300, 0, 0, 0, mode == 3 ? 300 : 0, 0, 0);
            assertTrue(PpSystem.OPPAI.calculate(play, map()) > 0, "mode " + mode);
            assertEquals(PpSystem.ROSU_2026.calculate(play, map()), PpSystem.OPPAI.calculate(play, map()), "mode " + mode);
            assertTrue(PpSystem.OSU_NATIVE.calculate(play, map()) > 0, "mode " + mode);
        }
    }

    @Test
    void aPlayThatCannotExistGivesNothing() throws Exception {
        byte[] taiko = new String(map(), java.nio.charset.StandardCharsets.UTF_8).replaceFirst("Mode: ?0", "Mode: 1")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (PpSystem system : List.of(PpSystem.ROSU_2026, PpSystem.ROSU_2025, PpSystem.OPPAI)) {
            assertEquals(0, system.calculate(stable(0, 0, 350, 0, 0), taiko), system.label());
            assertTrue(system.calculate(stable(1, 0, 300, 0, 0), taiko) > 0, system.label());
        }
    }

    @Test
    void stableModsBecomeTheirNames() {
        assertEquals(List.of("HD", "NC", "PF"), stable(0, 8 | 64 | 512 | 32 | 16384, 0, 0, 0).modList().stream()
                .map(PpPlay.PpMod::acronym).toList());
        assertNull(PpPlay.parseMods(null));
        assertNull(PpPlay.parseMods("not json"));
        assertEquals("DT", PpPlay.parseMods("[{\"acronym\":\"dt\"}]").getFirst().acronym());
        assertNotNull(PpSystem.byId("oppai"));
        assertNull(PpSystem.byId("ROSU_PP"));
    }
}
