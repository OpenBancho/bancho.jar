package com.osuserverlist.bjar.plugin.api;

import java.util.List;

/**
 * A score as the stable client sent it, before it is stored.
 *
 * @param fields        the decrypted score: map hash, player, checksum, 300s, 100s, 50s, gekis, katus, misses, score, combo,
 *                      full combo, grade, mods, passed, mode, time, client version
 * @param clientVersion the version the client names next to the score, for example {@code 20250718}
 * @param clientHash    {@link StableClient#hash()} once more
 * @param uniqueIds     the uninstall and the disk number in plain text, separated by {@code |}
 * @param storyboardMd5 empty when the map has none
 * @param beatmapMd5    the hash of the map file when the score was sent
 */
public record ScoreSubmission(int userId, String name, List<String> fields, String clientVersion, String clientHash, String uniqueIds,
        String storyboardMd5, String beatmapMd5) {
}
