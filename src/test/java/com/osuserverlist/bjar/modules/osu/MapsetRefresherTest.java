package com.osuserverlist.bjar.modules.osu;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.database.BeatmapEntity;

class MapsetRefresherTest {

    private static BeatmapEntity map(int status, String md5, boolean frozen) {
        BeatmapEntity map = new BeatmapEntity();
        map.setId(1L);
        map.setSetId(2L);
        map.setStatus(status);
        map.setMd5(md5);
        map.setFrozen(frozen);
        map.setPlays(7);
        map.setTitle("title of " + md5);
        map.setLastUpdate(LocalDateTime.of(2026, 1, 1, 0, 0));
        return map;
    }

    @Test
    void takesOverANewStatusAndKeepsThePlays() {
        BeatmapEntity stored = map(3, "a", false);
        assertTrue(MapsetRefresher.merge(stored, map(1, "a", false)));
        assertEquals(1, stored.getStatus());
        assertEquals(7, stored.getPlays());
    }

    @Test
    void nothingToDoForTheSameMap() {
        assertFalse(MapsetRefresher.merge(map(1, "a", false), map(1, "a", false)));
    }

    @Test
    void aStatusSetByStaffStaysEvenWithANewVersion() {
        BeatmapEntity stored = map(1, "a", true);
        assertFalse(MapsetRefresher.merge(stored, map(0, "a", false)));
        assertTrue(MapsetRefresher.merge(stored, map(0, "b", false)));
        assertEquals(1, stored.getStatus());
        assertEquals("b", stored.getMd5());
        assertEquals("title of b", stored.getTitle());
        assertTrue(stored.getFrozen());
    }
}
