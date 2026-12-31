package com.osuserverlist.bjar.modules.replay;

import java.util.ArrayList;
import java.util.List;

import com.osuserverlist.bjar.modules.render.OsrReplay;

/** What a mode makes of a replay: the judgements, and how far the presses were from their notes in milliseconds. */
final class Play {

    int n300, n100, n50, geki, katu, miss;
    final List<Double> errors = new ArrayList<>();

    Counts counts() {
        return new Counts(n300, n100, n50, geki, katu, miss);
    }

    /** A key that went down or up. @param key the bit of the key, counted from 0 */
    record Press(double time, int key, boolean down) {
    }

    /** Every change of the keys. {@code held} says which bits are down in a frame. */
    static List<Press> presses(OsrReplay replay, java.util.function.ToIntFunction<OsrReplay.Frame> held) {
        List<Press> presses = new ArrayList<>();
        int before = 0;
        for (OsrReplay.Frame frame : replay.frames) {
            int now = held.applyAsInt(frame);
            for (int changed = now ^ before; changed != 0; changed &= changed - 1) {
                int key = Integer.numberOfTrailingZeros(changed);
                presses.add(new Press(frame.time(), key, (now >> key & 1) == 1));
            }
            before = now;
        }
        return presses;
    }
}
