package com.osuserverlist.bjar.modules.osu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public final class OsuMapDownloader {

    private static final Path MAP_DIRECTORY = Path.of("data", "maps");
    private static final Logger logger = LoggerFactory.getLogger(OsuMapDownloader.class);

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(Duration.ofSeconds(10))
            .readTimeout(Duration.ofSeconds(30))
            .build();

    /** Whether {@link #downloadMap} finds the file without asking another server. */
    public static boolean isStored(long mapId) {
        return BeatmapSubmissionService.isLocalId(mapId) || isUsable(MAP_DIRECTORY.resolve(mapId + ".osu"));
    }

    /** An empty file is what is left of a failed download. It would give every play on the map 0pp for good. */
    private static boolean isUsable(Path mapFile) {
        try {
            return Files.size(mapFile) > 0;
        } catch (IOException e) {
            return false;
        }
    }

    public static byte[] downloadMap(long mapId) {
        Path mapFile = MAP_DIRECTORY.resolve(mapId + ".osu");

        try {
            if (isUsable(mapFile)) {
                return Files.readAllBytes(mapFile);
            }

            // Beatmaps submitted through the BSS only exist on this server.
            // Asking osu.ppy.sh for them would always 404, so the stored package
            // is the only place left to look.
            if (BeatmapSubmissionService.isLocalId(mapId)) {
                byte[] recovered = BeatmapSubmissionService.restoreBeatmapFile(mapId);

                if (recovered != null) {
                    logger.info("Restored locally submitted map <{}> from its package", mapId);
                    return recovered;
                }

                logger.warn("Locally submitted map <{}> is missing from disk and from its package",
                        mapId);
                return null;
            }

            Request request = new Request.Builder()
                    .url("https://osu.ppy.sh/osu/" + mapId)
                    .build();

            try (Response response = CLIENT.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    return null;
                }

                byte[] data = response.body().bytes();
                if (data.length == 0) {
                    logger.warn("osu! has no file for map <{}>", mapId);
                    return null;
                }

                scheduleDiskCache(mapFile, data, mapId);

                return data;
            }
        } catch (IOException e) {
            logger.error("Failed to download map with ID: " + mapId, e);
            return null;
        }
    }

    /** Drops the stored copy, so that the next use downloads the current one. */
    static void forget(long mapId) throws IOException {
        Files.deleteIfExists(MAP_DIRECTORY.resolve(mapId + ".osu"));
    }

    private static void scheduleDiskCache(Path mapFile, byte[] data, long mapId) {
        App.server.executor.submit(() -> {
            try {
                // Moved into place, so that nobody reads half a file.
                Path part = Files.createTempFile(MAP_DIRECTORY, mapId + "-", ".part");
                Files.write(part, data);
                Files.move(part, mapFile, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                logger.error("Failed to cache downloaded map to disk for ID: " + mapId, e);
            }
        });
    }
}
