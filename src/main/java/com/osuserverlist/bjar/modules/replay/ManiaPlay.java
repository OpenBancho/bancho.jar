package com.osuserverlist.bjar.modules.replay;

import java.util.ArrayList;
import java.util.List;

import com.osuserverlist.bjar.modules.render.OsrReplay;
import com.osuserverlist.bjar.modules.render.OsuMap;

/** Mania: each column has its key, and long notes also want to be let go in time. */
final class ManiaPlay {

    /** The times for 320, 300, 200, 100, 50 and an early miss. */
    private record Windows(double[] times) {
        static Windows stable(double od, double scale) {
            return new Windows(new double[] { Math.floor(16 * scale), Math.floor((64 - 3 * od) * scale), Math.floor((97 - 3 * od) * scale),
                    Math.floor((127 - 3 * od) * scale), Math.floor((151 - 3 * od) * scale), Math.floor((188 - 3 * od) * scale) });
        }

        static Windows lazer(double od, double scale) {
            Windows windows = stable(od, scale);
            windows.times[0] = Math.floor((od <= 5 ? 22.4 - 0.6 * od : 24.9 - 1.1 * od) * scale);
            return windows;
        }

        double miss() {
            return times[5];
        }

        double last() {
            return times[4];
        }

        /** 0 for 320 up to 4 for 50, and 5 for a miss. */
        int judge(double off) {
            int level = 0;
            while (level < 5 && Math.abs(off) > times[level]) {
                level++;
            }
            return level;
        }
    }

    private ManiaPlay() {
    }

    static Play judge(OsuMap map, OsrReplay replay, double od, double scale, boolean mirror, boolean lazer, double shift) {
        int keys = (int) Math.round(map.cs);
        Windows windows = lazer ? Windows.lazer(od, scale) : Windows.stable(od, scale);
        List<List<OsuMap.Obj>> columns = new ArrayList<>();
        List<List<Play.Press>> presses = new ArrayList<>();
        for (int i = 0; i < keys; i++) {
            columns.add(new ArrayList<>());
            presses.add(new ArrayList<>());
        }
        for (OsuMap.Obj object : map.objects) {
            int column = Math.clamp((int) Math.floor(object.x * keys / 512), 0, keys - 1);
            columns.get(mirror ? keys - 1 - column : column).add(object);
        }
        for (Play.Press press : Play.presses(replay, frame -> (int) frame.x())) {
            if (press.key() < keys) {
                presses.get(press.key()).add(new Play.Press(press.time() + shift, press.key(), press.down()));
            }
        }
        Play play = new Play();
        for (int i = 0; i < keys; i++) {
            column(columns.get(i), presses.get(i), windows, lazer, play);
        }
        return play;
    }

    private static void column(List<OsuMap.Obj> notes, List<Play.Press> presses, Windows windows, boolean lazer, Play play) {
        int at = 0;
        for (OsuMap.Obj note : notes) {
            boolean hold = note.type == OsuMap.HOLD;
            // Presses that are too early for this note belong to nothing.
            while (at < presses.size() && (!presses.get(at).down() || presses.get(at).time() < note.time - windows.miss())) {
                at++;
            }
            boolean pressed = at < presses.size() && presses.get(at).time() <= note.time + windows.last();
            double head = pressed ? presses.get(at++).time() - note.time : Double.NaN;
            int level = pressed ? windows.judge(head) : 5;
            if (pressed && level < 5) {
                play.errors.add(head);
            }
            if (!hold) {
                count(play, level);
                continue;
            }
            // From here to the end of the long note: when the key was let go, and whether it was down when it counted.
            boolean down = pressed;
            boolean broken = level == 5;
            double released = Double.NaN;
            while (at < presses.size()) {
                Play.Press press = presses.get(at);
                if (press.down() ? press.time() > note.endTime : press.time() > note.endTime + windows.last()) {
                    break;
                }
                at++;
                if (press.down()) {
                    down = true;
                } else if (down) {
                    down = false;
                    if (press.time() >= note.endTime - windows.last()) {
                        released = press.time() - note.endTime;
                        break;
                    }
                    broken = true;
                }
            }
            boolean held = down || !Double.isNaN(released);
            double tail = Double.isNaN(released) ? windows.last() : released;
            if (lazer) {
                count(play, level);
                count(play, !held || down ? 5 : broken ? Math.max(4, windows.judge(tail / 1.5)) : windows.judge(tail / 1.5));
            } else {
                count(play, !held ? 5 : broken ? 4 : together(windows, Math.abs(head), Math.abs(tail)));
            }
        }
    }

    /** Stable looks at both ends of a long note at once. */
    private static int together(Windows windows, double head, double tail) {
        double[] lenience = { 1.2, 1.1, 1, 1 };
        for (int level = 0; level < 4; level++) {
            double window = windows.times[level] * lenience[level];
            if (head <= window && head + tail <= window * 2) {
                return level;
            }
        }
        return 4;
    }

    private static void count(Play play, int level) {
        switch (level) {
            case 0 -> play.geki++;
            case 1 -> play.n300++;
            case 2 -> play.katu++;
            case 3 -> play.n100++;
            case 4 -> play.n50++;
            default -> play.miss++;
        }
    }
}
