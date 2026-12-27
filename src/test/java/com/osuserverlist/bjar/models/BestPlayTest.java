package com.osuserverlist.bjar.models;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.essentials.Score;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;

class BestPlayTest {

    private static Score play(double pp, long score) {
        Score s = new Score();
        s.setPp(pp);
        s.setScore(score);
        return s;
    }

    @Test
    void morePpWinsAndOnlyThenTheScore() {
        assertTrue(play(300, 1_000).beats(play(200, 9_000)));
        assertFalse(play(200, 9_000).beats(play(300, 1_000)));
        assertTrue(play(0, 9_000).beats(play(0, 1_000)));
        assertFalse(play(300, 1_000).beats(play(300, 1_000)));
    }

    @Test
    void roomsStayOnTheirOwnServer() {
        assertTrue(CrossServerBridge.isShared("#osu"));
        assertTrue(CrossServerBridge.isShared("#staff"));
        assertFalse(CrossServerBridge.isShared("#multiplayer"));
        assertFalse(CrossServerBridge.isShared("#multi_4"));
        assertFalse(CrossServerBridge.isShared("#spectator"));
        assertFalse(CrossServerBridge.isShared("BanchoBot"));
    }
}
