package com.osuserverlist.bjar.server.scheduler;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.modules.osu.MapsetRefresher;

/** Asks osu! again about the sets that were not checked for a while, slowly enough for the limits of its API. */
public class MapsetRefreshTask implements Runnable {

    private static final Logger logger = LoggerFactory.getLogger(MapsetRefreshTask.class);

    private static final int SETS_PER_RUN = 60;
    private static final long PAUSE_MS = 1000;

    @Override
    public void run() {
        if (!App.server.osuAPIHandler.isAvailable()) {
            return;
        }
        try {
            for (long setId : MapsetRefresher.dueSets(LocalDateTime.now(), SETS_PER_RUN)) {
                App.server.osuAPIHandler.refreshMapset(setId);
                Thread.sleep(PAUSE_MS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // osu! is not reachable: the sets are still due on the next turn.
            logger.warn("Could not refresh the maps from osu!: {}", e.getMessage());
        }
    }
}
