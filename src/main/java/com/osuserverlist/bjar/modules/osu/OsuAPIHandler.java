package com.osuserverlist.bjar.modules.osu;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.database.MapsetEntity;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.repos.MapsetRepository;

import me.skiincraft.api.ousu.OusuAPI;
import me.skiincraft.api.ousu.entity.beatmap.Beatmap;
import me.skiincraft.api.ousu.entity.beatmap.BeatmapSet;
import me.skiincraft.api.ousu.exceptions.BeatmapException;

public class OsuAPIHandler {

    private static final Logger logger = LoggerFactory.getLogger(OsuAPIHandler.class);

    private static final Map<Long, Object> MAPSET_LOCKS = new ConcurrentHashMap<>();

    private final OusuAPI osuAPI;

    public OsuAPIHandler(String apiKey) {
        if (apiKey == null || apiKey.isBlank() || apiKey.equalsIgnoreCase("changeme")) {
            logger.warn("OSU_API_KEY is missing or placeholder; osu! API v1 lookups are disabled (cached/BSS maps still work)");
            this.osuAPI = null;
            return;
        }

        OusuAPI initialized = null;
        try {
            initialized = new OusuAPI(apiKey);
        } catch (RuntimeException e) {
            logger.error("Invalid OSU_API_KEY ({}); osu! API v1 lookups are disabled", e.getMessage());
        }
        this.osuAPI = initialized;
    }

    public BeatmapEntity getBeatmapById(long beatmapId) {
        BeatmapEntity cached = BeatmapRepository.findById(beatmapId);
        if (cached != null) {
            return cached;
        }

        if (osuAPI == null) {
            return null;
        }

        try {
            Beatmap beatmap = osuAPI.getBeatmap(beatmapId).get();
            scheduleMapsetCaching(beatmap.getBeatmapSetId());
            return BeatmapEntity.fromBeatmap(beatmap);
        } catch (BeatmapException e) {
            return null;
        }
    }

    public Beatmap getRawBeatmapById(long beatmapId) {
        if (osuAPI == null) {
            return null;
        }

        try {
            return osuAPI.getBeatmap(beatmapId).get();
        } catch (BeatmapException e) {
            return null;
        }
    }

    public BeatmapEntity getBeatmapBySetId(long setId) {
        BeatmapEntity cached = BeatmapRepository.findFirstBySetId(setId);
        if (cached != null) {
            return cached;
        }

        if (osuAPI == null) {
            return null;
        }

        try {
            BeatmapSet set = osuAPI.getBeatmapSet(setId).get();
            var list = set.getAsList();
            if (list.isEmpty()) {
                return null;
            }
            scheduleMapsetCaching(setId);
            return BeatmapEntity.fromBeatmap(list.getFirst());
        } catch (BeatmapException e) {
            return null;
        }
    }

    public BeatmapEntity getBeatmapByHash(String md5) {
        BeatmapEntity cached = BeatmapRepository.findByMd5(md5);
        if (cached != null) {
            return cached;
        }

        if (osuAPI == null) {
            return null;
        }

        try {
            Beatmap beatmap = osuAPI.getBeatmapByChecksum(md5).get();
            long setId = beatmap.getBeatmapSetId();

            // The set is stored but this version of the map is not: it was updated on osu!.
            if (isMapsetCached(setId)) {
                App.server.executor.submit(() -> refreshQuietly(setId));
            } else {
                scheduleMapsetCaching(setId);
            }

            return BeatmapEntity.fromBeatmap(beatmap);
        } catch (BeatmapException e) {
            return null;
        }
    }

    /** Whether there is a key to ask osu! with. */
    public boolean isAvailable() {
        return osuAPI != null;
    }

    /**
     * Brings a stored set up to date with osu!.
     *
     * @throws RuntimeException when osu! cannot be reached
     */
    public void refreshMapset(long setId) {
        Object lock = MAPSET_LOCKS.computeIfAbsent(setId, k -> new Object());

        synchronized (lock) {
            try {
                List<BeatmapEntity> fresh;
                try {
                    fresh = osuAPI.getBeatmapSet(setId).get().getAsList().stream().map(BeatmapEntity::fromBeatmap).toList();
                } catch (BeatmapException e) {
                    fresh = List.of(); // no longer on osu!
                }
                MapsetRefresher.apply(setId, fresh);
            } finally {
                MAPSET_LOCKS.remove(setId, lock);
            }
        }
    }

    private void refreshQuietly(long setId) {
        try {
            refreshMapset(setId);
        } catch (Exception e) {
            logger.warn("Failed to refresh beatmap set {}: {}", setId, e.getMessage());
        }
    }

    private void scheduleMapsetCaching(long setId) {
        if (osuAPI == null || isMapsetCached(setId) || MAPSET_LOCKS.containsKey(setId)) {
            return;
        }

        App.server.executor.submit(() -> cacheMapset(setId));
    }

    private boolean isMapsetCached(long setId) {
        return MapsetRepository.findById((int) setId) != null;
    }

    private void cacheMapset(long setId) {
        Object lock = MAPSET_LOCKS.computeIfAbsent(setId, k -> new Object());

        synchronized (lock) {
            try {
                if (isMapsetCached(setId)) {
                    return;
                }

                long start = System.currentTimeMillis();

                BeatmapSet set = osuAPI.getBeatmapSet(setId).get();

                int count = 0;

                for (Beatmap beatmap : set.getAsList()) {
                    BeatmapRepository.save(BeatmapEntity.fromBeatmap(beatmap));
                    count++;
                }

                MapsetEntity mapset = new MapsetEntity();
                mapset.setId((int) setId);
                mapset.setLastOsuApiCheck(LocalDateTime.now());
                MapsetRepository.save(mapset);

                logger.debug(
                    "Cached beatmap set {} ({} beatmaps) in {} ms",
                    setId,
                    count,
                    System.currentTimeMillis() - start
                );

            } catch (Exception e) {
                logger.warn("Failed to cache beatmap set {}: {}", setId, e.getMessage());
            } finally {
                MAPSET_LOCKS.remove(setId, lock);
            }
        }
    }
}
