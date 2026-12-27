package com.osuserverlist.bjar.models.essentials;

import com.osuserverlist.bjar.models.osu.match.SlotStatus;

import lombok.Data;

@Data
public class MatchSlot {
    byte status;
    byte team;
    int playerId;
    int mods;
    boolean loaded = false;
    boolean finished = false;
    boolean skipped = false;
    boolean failed = false;
    /** The newest score frame of the running game, which at its end is the result. */
    byte[] lastFrame;

    public void reset() {
        status = SlotStatus.OPEN.byteValue;
        team = 0;
        playerId = 0;
        mods = 0;
        loaded = false;
        skipped = false;
        finished = false;
        failed = false;
        lastFrame = null;
    }

    /** Clears what the last game left behind. */
    public void prepareGame() {
        loaded = false;
        skipped = false;
        finished = false;
        failed = false;
        lastFrame = null;
    }
}
