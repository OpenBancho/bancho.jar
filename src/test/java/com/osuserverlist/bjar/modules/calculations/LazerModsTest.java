package com.osuserverlist.bjar.modules.calculations;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LazerModsTest {

    @Test
    void theUsualModsGivePp() {
        assertTrue(LazerMods.givePp(0, null, 0));
        assertTrue(LazerMods.givePp(64, "[{\"acronym\":\"DT\"}]", 0));
        assertTrue(LazerMods.givePp(64, "[{\"acronym\":\"DT\",\"settings\":{\"speed_change\":1.5}}]", 0));
        assertTrue(LazerMods.givePp(128, "[{\"acronym\":\"RX\"}]", 4));
    }

    @Test
    void whatMakesAPlayEasierToFarmDoesNot() {
        assertFalse(LazerMods.givePp(64, "[{\"acronym\":\"DT\",\"settings\":{\"speed_change\":1.2}}]", 0));
        assertFalse(LazerMods.givePp(0, "[{\"acronym\":\"DA\",\"settings\":{\"approach_rate\":5}}]", 0));
        assertFalse(LazerMods.givePp(1 << 11, null, 0));
    }

    @Test
    void mirrorAndKeysAreForMania() {
        assertTrue(LazerMods.givePp(1 << 30, "[{\"acronym\":\"MR\"}]", 3));
        assertFalse(LazerMods.givePp(1 << 30, "[{\"acronym\":\"MR\"}]", 0));
        assertTrue(LazerMods.givePp(0, "[{\"acronym\":\"4K\"}]", 3));
        assertFalse(LazerMods.givePp(0, "[{\"acronym\":\"4K\"}]", 1));
    }
}
