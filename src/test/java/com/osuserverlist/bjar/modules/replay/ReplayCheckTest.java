package com.osuserverlist.bjar.modules.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.LZMAOutputStream;

import com.osuserverlist.bjar.modules.render.OsrReplay;
import com.osuserverlist.bjar.modules.render.OsuMap;

class ReplayCheckTest {

    private static OsuMap map(int mode, double cs, double od, String... objects) {
        return OsuMap.parse(("osu file format v14\n[General]\nMode: " + mode + "\n[Difficulty]\nCircleSize:" + cs + "\nOverallDifficulty:" + od
                + "\nSliderMultiplier:1\nSliderTickRate:1\n[TimingPoints]\n0,500,4,2,0,60,1,0\n[HitObjects]\n" + String.join("\n", objects))
                .getBytes(StandardCharsets.UTF_8));
    }

    /** @param frames time, x and keys of each one */
    private static OsrReplay replay(double[]... frames) {
        StringBuilder text = new StringBuilder("0|256|-500|0,");
        double before = 0;
        for (double[] frame : frames) {
            text.append((int) (frame[0] - before)).append('|').append(frame[1]).append("|300|").append((int) frame[2]).append(',');
            before = frame[0];
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (LZMAOutputStream packed = new LZMAOutputStream(out, new LZMA2Options(), -1)) {
                packed.write(text.toString().getBytes(StandardCharsets.UTF_8));
            }
            return OsrReplay.parseStored(out.toByteArray(), 0);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static Counts run(int mode, int mods, boolean lazer, OsuMap map, OsrReplay replay, Counts claimed) {
        assertNull(ReplayCheck.problem(mode, mods, map));
        return ReplayCheck.run(mode, mods, lazer, map, replay, claimed).found();
    }

    @Test
    void taikoWantsTheRightColourInTime() {
        // red, blue, red, blue; the third a little late, the last with the wrong colour
        OsuMap map = map(1, 5, 5, "256,192,1000,1,0", "256,192,1500,1,2", "256,192,2000,1,0", "256,192,2500,1,8");
        OsrReplay replay = replay(new double[] { 1000, 320, 1 }, new double[] { 1040, 320, 0 }, new double[] { 1510, 320, 8 }, new double[] { 1550, 320, 0 },
                new double[] { 2050, 320, 4 }, new double[] { 2090, 320, 0 }, new double[] { 2500, 320, 1 }, new double[] { 2550, 320, 0 });
        Counts claimed = new Counts(2, 1, 0, 0, 0, 1);
        assertEquals(claimed, run(1, 0, false, map, replay, claimed));
    }

    @Test
    void theSecondHandOfABigNoteIsNoPressOfItsOwn() {
        OsuMap map = map(1, 5, 5, "256,192,1000,1,4", "256,192,1100,1,0");
        OsrReplay replay = replay(new double[] { 1000, 320, 1 }, new double[] { 1012, 320, 5 }, new double[] { 1050, 320, 0 }, new double[] { 1100, 320, 1 });
        Counts claimed = new Counts(2, 0, 0, 0, 0, 0);
        assertEquals(claimed, run(1, 0, false, map, replay, claimed));
    }

    @Test
    void shortSlidersBecomeNotesInTaiko() {
        // Half a beat there and half a beat back: a note at each end. From two beats on it is a drum roll.
        assertEquals(List.of(1000.0, 1250.0, 1500.0), TaikoPlay.notes(map(0, 5, 5, "100,100,1000,2,0,L|150:100,2,50")).stream().map(TaikoPlay.Note::time).toList());
        assertEquals(0, TaikoPlay.notes(map(0, 5, 5, "100,100,1000,2,0,L|200:100,2,100")).size());
    }

    @Test
    void aReplayBesideTheMusicIsMovedIntoPlace() {
        String[] notes = new String[20];
        double[][] frames = new double[40][];
        for (int i = 0; i < 20; i++) {
            notes[i] = "256,192," + (1000 + 300 * i) + ",1,0";
            frames[2 * i] = new double[] { 1030 + 300 * i, 320, 1 };
            frames[2 * i + 1] = new double[] { 1080 + 300 * i, 320, 0 };
        }
        Counts claimed = new Counts(20, 0, 0, 0, 0, 0);
        ReplayCheck.Outcome outcome = ReplayCheck.run(1, 0, false, map(1, 5, 8, notes), replay(frames), claimed);
        assertEquals(claimed, outcome.found());
        assertTrue(outcome.shift() < 0 && outcome.shift() >= -30, "moved by " + outcome.shift());
        assertEquals(0, outcome.deviation(), 0.001);
    }

    @Test
    void theCatcherHasToBeThere() {
        OsuMap map = map(2, 5, 5, "100,192,1000,1,0", "300,192,2000,1,0", "500,192,2100,1,0");
        OsrReplay replay = replay(new double[] { 900, 100, 0 }, new double[] { 1000, 130, 0 }, new double[] { 2000, 310, 0 }, new double[] { 2300, 310, 0 });
        Counts claimed = new Counts(2, 0, 0, 0, 0, 1);
        assertEquals(claimed, run(2, 0, false, map, replay, claimed));
    }

    @Test
    void slidersFallAsFruitDropsAndDroplets() {
        List<CatchPlay.Falling> objects = CatchPlay.objects(map(2, 5, 5, "100,100,1000,2,0,L|300:100,1,200"), false);
        assertEquals(2, objects.stream().filter(object -> object.kind() == CatchPlay.Kind.FRUIT).count());
        assertEquals(1, objects.stream().filter(object -> object.kind() == CatchPlay.Kind.DROP).count());
        // 500 ms and 464 ms, each cut in halves until a piece is at most 100 ms long
        assertEquals(14, objects.stream().filter(object -> object.kind() == CatchPlay.Kind.DROPLET).count());
        assertTrue(objects.stream().filter(object -> object.kind() == CatchPlay.Kind.DROPLET).allMatch(object -> Math.abs(object.x() - 100 - (object.time() - 1000) / 5) <= 21));
    }

    @Test
    void theRandomNumbersAreThoseOfTheGame() {
        // Worked out by hand from the first step of the generator.
        LegacyRandom random = new LegacyRandom(0);
        assertEquals((273326509 ^ (273326509 >>> 19)) * 4.656612873077393E-10, random.nextDouble(), 1e-12);
    }

    @Test
    void maniaKnowsColumnsAndLongNotes() {
        // 4 keys: a note in the first column, a long one in the last
        OsuMap map = map(3, 4, 8, "64,192,1000,1,0", "448,192,1000,128,0,2000:0:0:0:0:");
        OsrReplay replay = replay(new double[] { 1000, 1 + 8, 0 }, new double[] { 1050, 8, 0 }, new double[] { 2010, 0, 0 });
        assertEquals(new Counts(0, 0, 0, 2, 0, 0), run(3, 0, false, map, replay, new Counts(0, 0, 0, 2, 0, 0)));
        assertEquals(new Counts(0, 0, 0, 3, 0, 0), run(3, 0, true, map, replay, new Counts(0, 0, 0, 3, 0, 0)));

        // Let go in the middle and never pressed again.
        OsrReplay dropped = replay(new double[] { 1000, 1 + 8, 0 }, new double[] { 1050, 8, 0 }, new double[] { 1500, 0, 0 });
        assertEquals(new Counts(0, 0, 0, 1, 0, 1), run(3, 0, false, map, dropped, new Counts(0, 0, 0, 1, 0, 1)));
        // An empty replay with a perfect score is what staff look for.
        assertEquals(2, run(3, 0, false, map, replay(new double[] { 0, 0, 0 }, new double[] { 3000, 0, 0 }), new Counts(0, 0, 0, 2, 0, 0)).miss());
    }

    @Test
    void someThingsCannotBeChecked() {
        assertNotNull(ReplayCheck.problem(0, 0, map(0, 5, 5)));
        assertNotNull(ReplayCheck.problem(3, 0, map(0, 5, 5)));
        assertNotNull(ReplayCheck.problem(1, 128, map(1, 5, 5)));
        assertNotNull(ReplayCheck.problem(1, 0, map(3, 5, 5)));
    }

    @Test
    void accuracyIsThatOfStable() {
        assertEquals(75, new Counts(1, 1, 0, 0, 0, 0).accuracy(1), 0.001);
        assertEquals(50, new Counts(1, 0, 0, 0, 1, 0).accuracy(2), 0.001);
        assertEquals(100, new Counts(1, 0, 0, 1, 0, 0).accuracy(3), 0.001);
    }
}
