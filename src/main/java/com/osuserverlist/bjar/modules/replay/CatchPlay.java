package com.osuserverlist.bjar.modules.replay;

import java.util.ArrayList;
import java.util.List;

import com.osuserverlist.bjar.modules.render.OsrReplay;
import com.osuserverlist.bjar.modules.render.OsuMap;

/** Catch: whether the catcher stood below every object when it came down. Bananas are left out, as missing them costs nothing. */
final class CatchPlay {

    private static final double WIDTH = 512;

    enum Kind { FRUIT, DROP, DROPLET }

    record Falling(double time, double x, Kind kind) {
    }

    private CatchPlay() {
    }

    /** Where the last object was, for Hard Rock. */
    private static final class Before {
        double x = Double.NaN;
        double time;
    }

    static List<Falling> objects(OsuMap map, boolean hardRock) {
        List<Falling> all = new ArrayList<>();
        LegacyRandom random = new LegacyRandom(1337);
        Before before = new Before();
        for (OsuMap.Obj object : map.objects) {
            if (object.type == OsuMap.CIRCLE) {
                all.add(new Falling(object.time, hardRock ? hardRock(object.x, object.time, before, random) : object.x, Kind.FRUIT));
            } else if (object.type == OsuMap.SPINNER) {
                bananas(object, random);
            } else if (object.type == OsuMap.SLIDER) {
                // The game takes the last point it was drawn with, not where the slider ends.
                before.x = object.lastPointX;
                before.time = object.time;
                slider(object, random, all);
            }
        }
        all.sort((a, b) -> Double.compare(a.time, b.time));
        return all;
    }

    /** Nobody has to catch them, but each one uses up random numbers. */
    private static void bananas(OsuMap.Obj spinner, LegacyRandom random) {
        float spacing = (float) (spinner.endTime - spinner.time);
        while (spacing > 100) {
            spacing /= 2;
        }
        if (spacing <= 0) {
            return;
        }
        for (double time = (int) spinner.time; time <= (int) spinner.endTime; time += spacing) {
            for (int i = 0; i < 4; i++) {
                random.nextDouble();
            }
        }
    }

    /** @param progress how far along the path, from 0 to 1 */
    private record Event(double time, double progress, Kind kind) {
    }

    private static void slider(OsuMap.Obj slider, LegacyRandom random, List<Falling> all) {
        List<Event> events = new ArrayList<>();
        events.add(new Event(slider.time, 0, Kind.FRUIT));
        double lastSpan = slider.time + (slider.slides - 1) * slider.spanDuration;
        for (int span = 0; span < slider.slides; span++) {
            boolean back = span % 2 == 1;
            double start = slider.time + span * slider.spanDuration;
            List<Event> ticks = new ArrayList<>();
            for (double fraction : slider.tickFractions) {
                ticks.add(new Event(start + (back ? 1 - fraction : fraction) * slider.spanDuration, fraction, Kind.DROP));
            }
            events.addAll(back ? ticks.reversed() : ticks);
            if (span < slider.slides - 1) {
                events.add(new Event(start + slider.spanDuration, back ? 0 : 1, Kind.FRUIT));
            }
        }
        // The game has an invisible point shortly before the end. No fruit falls there, but the droplets are spread up to it.
        double tail = Math.max(slider.time + slider.spanDuration * slider.slides / 2, lastSpan + slider.spanDuration - 36);
        double progress = (tail - lastSpan) / slider.spanDuration;
        boolean back = slider.slides % 2 == 0;
        events.add(new Event(tail, back ? 1 - progress : progress, null));
        events.add(new Event(slider.endTime, back ? 0 : 1, Kind.FRUIT));

        Event last = null;
        for (Event event : events) {
            if (last != null) {
                double gap = (int) event.time - (int) last.time;
                if (gap > 80) {
                    double step = gap;
                    while (step > 100) {
                        step /= 2;
                    }
                    for (double time = step; time < gap; time += step) {
                        double x = slider.pointAtFraction(last.progress + time / gap * (event.progress - last.progress))[0];
                        double moved = Math.clamp(random.next(-20, 20), Math.min(-x, WIDTH - x), Math.max(-x, WIDTH - x));
                        all.add(new Falling(last.time + time, clamp(x + moved), Kind.DROPLET));
                    }
                }
            }
            last = event;
            if (event.kind != null) {
                if (event.kind == Kind.DROP) {
                    random.nextDouble();
                }
                all.add(new Falling(event.time, clamp(slider.pointAtFraction(event.progress)[0]), event.kind));
            }
        }
    }

    private static double clamp(double x) {
        return Math.clamp(x, 0, WIDTH);
    }

    private static double hardRock(double x, double time, Before before, LegacyRandom random) {
        double moved = x;
        int gap = (int) (time - before.time);
        if (!Double.isNaN(before.x) && before.x != 0 && gap <= 1000) {
            double jump = x - before.x;
            if (jump == 0) {
                boolean right = random.nextBool();
                double by = Math.min(20, random.next(0, Math.max(0, gap / 4.0)));
                // The place of the last object stays as it was here, like in the game.
                return right ? x + by <= WIDTH ? x + by : x - by : x - by >= 0 ? x - by : x + by;
            }
            if (Math.abs(jump) < gap / 3 && (jump > 0 ? x + jump < WIDTH : x + jump > 0)) {
                moved = x + jump;
            }
        }
        before.x = moved;
        before.time = time;
        return moved;
    }

    static Play judge(List<Falling> objects, double cs, OsrReplay replay, double shift) {
        double reach = 106.75 * Math.abs(1 - 0.7 * (cs - 5) / 5) * 0.8 / 2;
        List<OsrReplay.Frame> frames = replay.frames;
        Play play = new Play();
        int at = 0;
        for (Falling object : objects) {
            double time = object.time - shift;
            while (at + 1 < frames.size() && frames.get(at + 1).time() <= time) {
                at++;
            }
            boolean caught = Math.abs(place(frames, at, time) - object.x) <= reach;
            switch (object.kind) {
                case FRUIT -> {
                    if (caught) play.n300++; else play.miss++;
                }
                case DROP -> {
                    if (caught) play.n100++; else play.miss++;
                }
                case DROPLET -> {
                    if (caught) play.n50++; else play.katu++;
                }
            }
        }
        return play;
    }

    private static double place(List<OsrReplay.Frame> frames, int at, double time) {
        OsrReplay.Frame one = frames.get(at);
        if (at + 1 == frames.size() || time <= one.time()) {
            return one.x();
        }
        OsrReplay.Frame two = frames.get(at + 1);
        return one.x() + (two.x() - one.x()) * (time - one.time()) / Math.max(1, two.time() - one.time());
    }
}
