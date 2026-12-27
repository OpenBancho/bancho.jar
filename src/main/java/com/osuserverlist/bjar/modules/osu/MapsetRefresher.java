package com.osuserverlist.bjar.modules.osu;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;
import com.osuserverlist.bjar.modules.recalc.BeatmapRecalculator;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.repos.MapsetRepository;

import io.ebean.DB;
import io.ebean.SqlRow;

/**
 * Keeps the sets from osu! up to date: a map that gets ranked, loved or changed there after it was first
 * played here has to change here as well. Sets players submitted to this server are left alone, and so is
 * the status of a map staff decided on ({@code frozen}).
 */
public final class MapsetRefresher {

    private static final Logger logger = LoggerFactory.getLogger(MapsetRefresher.class);

    /** Pending, WIP and qualified sets are the ones about to change. */
    static final int HOURS_UNSETTLED = 2;
    static final int HOURS_SETTLED = 24;

    private MapsetRefresher() {
    }

    /** The sets from osu! whose last check is too long ago, the oldest check first. */
    public static List<Long> dueSets(LocalDateTime now, int limit) {
        return DB.sqlQuery("""
                SELECT m.set_id AS set_id, MAX(ms.last_osuapi_check) AS checked
                FROM maps m
                LEFT JOIN mapsets ms ON ms.id = m.set_id
                WHERE m.server = 'osu!' AND (ms.server IS NULL OR ms.server = 'osu!')
                GROUP BY m.set_id
                HAVING checked IS NULL
                    OR checked < :settled
                    OR (checked < :unsettled AND SUM(m.status IN (-1, 0, 3)) > 0)
                ORDER BY checked
                LIMIT :max
                """)
                .setParameter("settled", now.minusHours(HOURS_SETTLED))
                .setParameter("unsettled", now.minusHours(HOURS_UNSETTLED))
                .setParameter("max", limit)
                .findList().stream().map((SqlRow row) -> row.getLong("set_id")).toList();
    }

    /** Takes over what osu! says about a set now. An empty list (gone from osu!) changes nothing: the scores here stay valid. */
    static void apply(long setId, List<BeatmapEntity> fresh) {
        boolean changed = false;
        for (BeatmapEntity now : fresh) {
            BeatmapEntity stored = BeatmapRepository.findById(now.getId());
            if (stored == null) {
                BeatmapRepository.save(now);
                changed = true;
                continue;
            }
            if (!"osu!".equals(stored.getServer())) {
                continue;
            }
            String oldMd5 = stored.getMd5();
            int oldStatus = stored.getStatus();
            if (!merge(stored, now)) {
                continue;
            }
            BeatmapRepository.update(stored);
            changed = true;
            if (!oldMd5.equals(stored.getMd5())) {
                forgetFile(stored.getId());
            }
            logger.info("Map <{}> of set <{}> changed on osu!: status {} -> {}{}", stored.getId(), setId, oldStatus,
                    stored.getStatus(), oldMd5.equals(stored.getMd5()) ? "" : ", new version");
        }
        MapsetRepository.markChecked((int) setId);
        if (changed) {
            BeatmapRecalculator.recalcForSet(setId);
            CrossServerBridge.publishBeatmapStatus("", setId);
        }
    }

    /** @return whether anything that matters is different. Play counts and a status set by staff stay. */
    static boolean merge(BeatmapEntity stored, BeatmapEntity now) {
        int status = Boolean.TRUE.equals(stored.getFrozen()) ? stored.getStatus() : now.getStatus();
        if (stored.getMd5().equals(now.getMd5()) && stored.getStatus() == status) {
            return false;
        }
        stored.setStatus(status);
        stored.setSetId(now.getSetId());
        stored.setMd5(now.getMd5());
        stored.setArtist(now.getArtist());
        stored.setTitle(now.getTitle());
        stored.setVersion(now.getVersion());
        stored.setCreator(now.getCreator());
        stored.setFilename(now.getFilename());
        stored.setLastUpdate(now.getLastUpdate());
        stored.setTotalLength(now.getTotalLength());
        stored.setMaxCombo(now.getMaxCombo());
        stored.setMode(now.getMode());
        stored.setBpm(now.getBpm());
        stored.setCs(now.getCs());
        stored.setAr(now.getAr());
        stored.setOd(now.getOd());
        stored.setHp(now.getHp());
        stored.setDiff(now.getDiff());
        return true;
    }

    /** The PP of the new version must not be calculated from the old file. It is downloaded again when needed. */
    private static void forgetFile(long mapId) {
        try {
            OsuMapDownloader.forget(mapId);
        } catch (IOException e) {
            logger.warn("Could not drop the old file of map <{}>: {}", mapId, e.getMessage());
        }
    }
}
