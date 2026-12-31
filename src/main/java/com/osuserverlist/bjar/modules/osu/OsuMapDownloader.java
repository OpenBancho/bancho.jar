package com.osuserverlist.bjar.modules.osu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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

    private static final Map<Long, CompletableFuture<byte[]>> IN_FLIGHT = new ConcurrentHashMap<>();

    /** Two at a time and never a long queue: somebody scrolling through their maps must not flood osu!. */
    private static final ExecutorService PREFETCH = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(20), Thread.ofPlatform().daemon().name("map-prefetch-", 0).factory(),
            new ThreadPoolExecutor.DiscardOldestPolicy());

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

            return fetchOnce(mapId, mapFile);
        } catch (IOException e) {
            logger.error("Failed to download map with ID: " + mapId, e);
            return null;
        }
    }

    /**
     * Fetches the file in the background, so that it is there when the play ends. The game asks for the leaderboard of a map
     * before every play, and the result screen used to wait for this download.
     */
    public static void prefetch(long mapId) {
        if (isStored(mapId) || IN_FLIGHT.containsKey(mapId)) {
            return;
        }
        PREFETCH.execute(() -> downloadMap(mapId));
    }

    /** Whoever comes second waits for the first instead of downloading the same file again. */
    private static byte[] fetchOnce(long mapId, Path mapFile) throws IOException {
        CompletableFuture<byte[]> mine = new CompletableFuture<>();
        CompletableFuture<byte[]> running = IN_FLIGHT.putIfAbsent(mapId, mine);
        if (running != null) {
            return running.join();
        }

        byte[] data = null;
        try {
            data = fetch(mapId);
            if (data != null) {
                store(mapFile, data, mapId);
            }
            return data;
        } finally {
            IN_FLIGHT.remove(mapId);
            mine.complete(data);
        }
    }

    private static byte[] fetch(long mapId) throws IOException {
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
            return data;
        }
    }

    /** Drops the stored copy, so that the next use downloads the current one. */
    static void forget(long mapId) throws IOException {
        Files.deleteIfExists(MAP_DIRECTORY.resolve(mapId + ".osu"));
    }

    private static void store(Path mapFile, byte[] data, long mapId) {
        try {
            // Moved into place, so that nobody reads half a file.
            Path part = Files.createTempFile(MAP_DIRECTORY, mapId + "-", ".part");
            Files.write(part, data);
            Files.move(part, mapFile, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            logger.error("Failed to cache downloaded map to disk for ID: " + mapId, e);
        }
    }
}
