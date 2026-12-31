package com.osuserverlist.bjar.modules.replay;

import java.util.ArrayList;
import java.util.List;

import com.osuserverlist.bjar.modules.render.OsrReplay;
import com.osuserverlist.bjar.modules.render.OsuMap;

/** Taiko: every note needs a press of its colour. Drum rolls and spinners only give points, so they are left out. */
final class TaikoPlay {

    private static final int WHISTLE = 2, FINISH = 4, CLAP = 8;
    private static final double SECOND_HAND = 30;

    record Note(double time, boolean rim, boolean big) {
        static Note of(double time, int sound) {
            return new Note(time, (sound & (WHISTLE | CLAP)) != 0, (sound & FINISH) != 0);
        }
    }

    private TaikoPlay() {
    }

    static List<Note> notes(OsuMap map) {
        List<Note> notes = new ArrayList<>();
        for (OsuMap.Obj object : map.objects) {
            if (object.type == OsuMap.CIRCLE) {
                notes.add(Note.of(object.time, object.hitSound));
            } else if (object.type == OsuMap.SLIDER && map.mode == 0) {
                convert(map, object, notes);
            }
        }
        notes.sort((a, b) -> Double.compare(a.time, b.time));
        return notes;
    }

    /** Short sliders of an osu! map become notes, long ones a drum roll. */
    private static void convert(OsuMap map, OsuMap.Obj slider, List<Note> notes) {
        double distance = slider.pixelLength * 1.4f * slider.slides;
        double velocity = 100 * (map.sliderMultiplier * 1.4f);
        double beat = slider.beatLength / slider.velocity;
        int duration = (int) (distance / velocity * beat);
        double osuVelocity = velocity * (1000 / beat);
        if (map.format >= 8) {
            beat = slider.beatLength;
        }
        double spacing = Math.min(beat / map.sliderTickRate, (double) duration / slider.slides);
        if (spacing <= 0 || distance / osuVelocity * 1000 >= 2 * beat) {
            return;
        }
        int edge = 0;
        for (double time = slider.time; time <= slider.time + duration + spacing / 8; time += spacing) {
            notes.add(Note.of(time, slider.edgeSounds[edge]));
            edge = (edge + 1) % slider.edgeSounds.length;
        }
    }

    static Play judge(List<Note> notes, double od, OsrReplay replay, double shift) {
        double great = Math.floor(50 - 3 * od) - 0.5;
        double good = Math.floor(od <= 5 ? 120 - 8 * od : 110 - 6 * od) - 0.5;
        double early = Math.floor(135 - 8 * od) - 0.5;
        Play play = new Play();
        int next = 0;
        Note last = null;
        double lastHit = 0;
        double handled = Double.NaN;

        List<Play.Press> presses = Play.presses(replay, OsrReplay.Frame::raw);
        for (int i = 0; i < presses.size(); i++) {
            Play.Press press = presses.get(i);
            double time = press.time() + shift;
            if (!press.down() || press.time() == handled) {
                continue;
            }
            while (next < notes.size() && time > notes.get(next).time + good) {
                play.miss++;
                next++;
            }
            if (next == notes.size()) {
                break;
            }
            Note note = notes.get(next);
            boolean rim = (press.key() & 1) == 1;
            // The other hand of a big note.
            if (last != null && last.big && last.rim == rim && time - lastHit <= SECOND_HAND) {
                last = null;
                continue;
            }
            double off = time - note.time;
            if (off < -early) {
                continue;
            }
            // Of several keys in one moment only one counts.
            handled = press.time();
            next++;
            last = null;
            if (rim != note.rim || Math.abs(off) > good) {
                play.miss++;
                continue;
            }
            play.errors.add(off);
            last = note;
            lastHit = time;
            if (Math.abs(off) <= great) {
                play.n300++;
            } else {
                play.n100++;
            }
        }
        play.miss += notes.size() - next;
        return play;
    }
}
