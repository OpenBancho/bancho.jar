package com.osuserverlist.bjar.plugin.api;

/**
 * A score was submitted and stored.
 *
 * @param mode 0 to 3 for the normal modes, 4 to 6 with relax, 8 with autopilot
 * @param mods the mod bits of the stable client
 */
public record ScoreEvent(BanchoPlayer player, long scoreId, String beatmapMd5, int mode, int mods, float pp, boolean passed) {
}
