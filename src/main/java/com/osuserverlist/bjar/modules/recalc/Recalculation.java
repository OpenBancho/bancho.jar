package com.osuserverlist.bjar.modules.recalc;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.LongAdder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.Score;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.admin.ScoreRemovals;
import com.osuserverlist.bjar.modules.calculations.LazerMods;
import com.osuserverlist.bjar.modules.calculations.PpSettings;
import com.osuserverlist.bjar.modules.calculations.PpSystem;
import com.osuserverlist.bjar.modules.osu.OsuMapDownloader;
import com.osuserverlist.bjar.repos.UserRepository;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.ebean.SqlUpdate;
import io.ebean.Transaction;

/**
 * Calculates the pp of every score again, and then the totals and ranks of every player. It covers osu!(stable) and osu!(lazer), whose
 * scores are in the same table, and the scores staff removed, because those can come back.
 *
 * <p>Players can go on playing meanwhile. There is one run at a time.</p>
 */
public final class Recalculation {

    private static final Logger logger = LoggerFactory.getLogger(Recalculation.class);

    private static final int BATCH = 500;
    /** Leaves at least half of the processor to the game. */
    private static final int THREADS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4);
    /** Between two downloads of beatmaps this server does not have yet. */
    private static final long DOWNLOAD_PAUSE_MS = 200;

    /** A score that did not finish has pp only if it already had some. */
    private static final String COUNTED = " s.`status` >= 0 AND (s.`status` > 0 OR s.`pp` > 0) ";
    private static final List<String> TABLES = List.of("scores", "removed_scores");

    public enum Phase { SCORES, PLAYERS, DONE, STOPPED, FAILED }

    private static volatile Recalculation current;

    public final boolean withScores;
    public final PpSystem system;
    public final int actorId;
    public final long startedAt = System.currentTimeMillis();

    private volatile long finishedAt;
    private volatile Phase phase;
    private volatile long scores;
    private volatile long players;
    private volatile boolean stop;

    private final LongAdder scoresDone = new LongAdder();
    private final LongAdder scoresChanged = new LongAdder();
    private final LongAdder scoresLeft = new LongAdder();
    private final LongAdder playersDone = new LongAdder();

    private Recalculation(boolean withScores, int actorId) {
        this.withScores = withScores;
        this.actorId = actorId;
        this.system = App.server.performance.system();
        this.phase = withScores ? Phase.SCORES : Phase.PLAYERS;
    }

    /** @return the run in progress or the last one since the server started, or null */
    public static Recalculation current() {
        return current;
    }

    public static boolean isRunning() {
        Recalculation run = current;
        return run != null && run.finishedAt == 0;
    }

    /**
     * Starts in the background.
     *
     * @return false when one is running already
     */
    public static synchronized boolean start(boolean withScores, int actorId) {
        if (isRunning()) {
            return false;
        }
        Recalculation run = new Recalculation(withScores, actorId);
        current = run;
        AdminActions.logSettings(actorId, withScores
                ? "Started to calculate every score and player again with " + run.system.label()
                : "Started to calculate the totals of every player again");
        Thread.ofPlatform().name("recalculation").daemon().start(run::run);
        return true;
    }

    /** For {@code --recalc} on the command line: comes back when it is done. */
    public static void runHere() {
        current = new Recalculation(true, 0);
        current.run();
    }

    /** What is done so far stays. */
    public static void stop() {
        Recalculation run = current;
        if (run != null) {
            run.stop = true;
        }
    }

    public Phase phase() {
        return phase;
    }

    public long finishedAt() {
        return finishedAt;
    }

    public long scores() {
        return scores;
    }

    public long scoresDone() {
        return scoresDone.sum();
    }

    public long scoresChanged() {
        return scoresChanged.sum();
    }

    /** Scores that kept their pp because the beatmap is gone or cannot be calculated. */
    public long scoresLeft() {
        return scoresLeft.sum();
    }

    public long players() {
        return players;
    }

    public long playersDone() {
        return playersDone.sum();
    }

    /** How many scores there are to calculate. */
    public static long countScores() {
        long count = 0;
        for (String table : TABLES) {
            count += DB.sqlQuery("SELECT COUNT(*) AS n FROM `" + table + "` s WHERE" + COUNTED).findOne().getLong("n");
        }
        return count;
    }

    private void run() {
        logger.info("Recalculation started: scores <{}>, system <{}>, threads <{}>", withScores, system.label(), THREADS);
        try {
            players = DB.sqlQuery("SELECT COUNT(DISTINCT `id`) AS n FROM `stats`").findOne().getLong("n");
            if (withScores) {
                scores = countScores();
                try (ExecutorService workers = Executors.newFixedThreadPool(THREADS,
                        Thread.ofPlatform().name("recalculation-", 0).daemon().priority(Thread.MIN_PRIORITY).factory())) {
                    for (String table : TABLES) {
                        calculate(table, workers);
                    }
                }
                chooseBestAgain();
                if (!stop) {
                    PpSettings.scoresAreOf(system);
                }
            }
            // Also after a stop: the scores that did change must count.
            phase = Phase.PLAYERS;
            calculatePlayers();
            finish(stop ? Phase.STOPPED : Phase.DONE);
        } catch (Exception e) {
            logger.error("The recalculation failed", e);
            finish(Phase.FAILED);
        }
    }

    private void finish(Phase last) {
        phase = last;
        finishedAt = System.currentTimeMillis();
        logger.info("Recalculation {}: {} of {} scores, {} changed, {} left as they were, {} players", last, scoresDone(), scores,
                scoresChanged(), scoresLeft(), playersDone());
    }

    // ------------------------------------------------------------------
    // scores
    // ------------------------------------------------------------------

    private void calculate(String table, ExecutorService workers) throws Exception {
        String md5 = "";
        long id = 0;

        while (!stop) {
            // By beatmap, so that the scores on one need its file only once.
            List<SqlRow> rows = DB.sqlQuery("SELECT s.`id`, s.`map_md5`, s.`mode`, s.`mods`, s.`lazer_score`, s.`lazer_mods`, s.`score`,"
                    + " s.`pp`, s.`acc`, s.`max_combo`, s.`n300`, s.`n100`, s.`n50`, s.`nmiss`, s.`ngeki`, s.`nkatu`, s.`status`,"
                    + " m.`id` AS map_id, m.`status` AS map_status"
                    + " FROM `" + table + "` s LEFT JOIN `maps` m ON m.`md5` = s.`map_md5`"
                    + " WHERE (s.`map_md5` > :md5 OR s.`map_md5` = :md5 AND s.`id` > :id) AND" + COUNTED
                    + "ORDER BY s.`map_md5`, s.`id` LIMIT " + BATCH)
                    .setParameter("md5", md5).setParameter("id", id).findList();
            if (rows.isEmpty()) {
                return;
            }
            SqlRow last = rows.getLast();
            md5 = last.getString("map_md5");
            id = last.getLong("id");

            List<Callable<List<Change>>> jobs = new ArrayList<>();
            for (int from = 0, to; from < rows.size(); from = to) {
                String map = rows.get(from).getString("map_md5");
                for (to = from + 1; to < rows.size() && rows.get(to).getString("map_md5").equals(map); to++) {
                }
                List<SqlRow> ofOneMap = rows.subList(from, to);
                jobs.add(() -> calculate(ofOneMap));
            }
            List<Change> changes = new ArrayList<>();
            for (var job : workers.invokeAll(jobs)) {
                changes.addAll(job.get());
            }
            save(table, changes);
        }
    }

    private record Change(long scoreId, double pp) {
    }

    private List<Change> calculate(List<SqlRow> rows) {
        List<Change> changes = new ArrayList<>();
        byte[] map = null;
        boolean loaded = false;

        for (SqlRow row : rows) {
            if (stop) {
                break;
            }
            try {
                double pp = 0;
                if (gives(row)) {
                    if (!loaded) {
                        map = map(row.getLong("map_id"));
                        loaded = true;
                    }
                    if (map == null || map.length == 0) {
                        scoresLeft.increment();
                        scoresDone.increment();
                        continue;
                    }
                    pp = App.server.performance.calculateOrFail(score(row), map);
                }
                if (Math.abs(pp - row.getDouble("pp")) >= 0.001) {
                    changes.add(new Change(row.getLong("id"), pp));
                }
            } catch (Exception e) {
                scoresLeft.increment();
                logger.warn("The pp of score <{}> stays as it is: {}", row.getLong("id"), e.toString());
            }
            scoresDone.increment();
        }
        return changes;
    }

    /** The rules of both servers for whether a play gives pp at all. */
    static boolean gives(SqlRow row) {
        int mods = row.getInteger("mods");
        if (row.getLong("lazer_score") <= 0) {
            return !Mods.unranked(mods);
        }
        Integer mapStatus = row.getInteger("map_status");
        return row.getInteger("status") > 0 && mapStatus != null && (mapStatus == 1 || mapStatus == 2)
                && LazerMods.givePp(mods, row.getString("lazer_mods"), row.getInteger("mode"));
    }

    private static synchronized byte[] mapFromInternet(long id) throws InterruptedException {
        byte[] map = OsuMapDownloader.downloadMap(id);
        Thread.sleep(DOWNLOAD_PAUSE_MS);
        return map;
    }

    private static byte[] map(Long id) throws InterruptedException {
        if (id == null) {
            return null;
        }
        return OsuMapDownloader.isStored(id) ? OsuMapDownloader.downloadMap(id) : mapFromInternet(id);
    }

    private static Score score(SqlRow row) {
        Score score = new Score();
        score.setId(row.getLong("id"));
        score.setMode(row.getInteger("mode"));
        score.setMods(row.getInteger("mods"));
        score.setLazerScore(row.getLong("lazer_score"));
        score.setLazerMods(row.getString("lazer_mods"));
        score.setScore(row.getLong("score"));
        score.setAccuracy(row.getDouble("acc"));
        score.setMax_combo(row.getInteger("max_combo"));
        score.setN300(row.getInteger("n300"));
        score.setN100(row.getInteger("n100"));
        score.setN50(row.getInteger("n50"));
        score.setNmiss(row.getInteger("nmiss"));
        score.setNgeki(row.getInteger("ngeki"));
        score.setNkatu(row.getInteger("nkatu"));
        return score;
    }

    private void save(String table, List<Change> changes) {
        if (changes.isEmpty()) {
            return;
        }
        try (Transaction transaction = DB.beginTransaction()) {
            SqlUpdate update = DB.sqlUpdate("UPDATE `" + table + "` SET `pp` = :pp WHERE `id` = :id");
            for (Change change : changes) {
                update.setParameter("pp", change.pp()).setParameter("id", change.scoreId()).addBatch();
            }
            update.executeBatch();
            transaction.commit();
        }
        scoresChanged.add(changes.size());
    }

    /** Where pp decides which play on a beatmap counts, another one may be the best now. */
    private static void chooseBestAgain() {
        for (SqlRow row : DB.sqlQuery("""
                SELECT b.`id` AS old_best, b.`userid`, b.`mode`,
                       (SELECT c.`id` FROM `scores` c
                        WHERE c.`map_md5` = b.`map_md5` AND c.`status` = 1 AND c.`mode` = b.`mode` AND c.`userid` = b.`userid`
                          AND c.`pp` > b.`pp` AND (b.`mode` >= 4 OR c.`lazer_score` > 0)
                        ORDER BY c.`pp` DESC, c.`score` DESC LIMIT 1) AS new_best
                FROM `scores` b
                WHERE b.`status` = 2 AND (b.`mode` >= 4 OR b.`lazer_score` > 0)
                HAVING new_best IS NOT NULL
                """).findList()) {
            ScoreRemovals.replaceBest(row.getInteger("userid"), row.getInteger("mode"), row.getLong("old_best"), row.getLong("new_best"));
        }
    }

    // ------------------------------------------------------------------
    // players
    // ------------------------------------------------------------------

    private void calculatePlayers() {
        for (int id : DB.sqlQuery("SELECT DISTINCT `id` FROM `stats` ORDER BY `id`").mapToScalar(Integer.class).findList()) {
            // A stop only shortens the scores. Without this step the totals would not fit them.
            UserEntity user = UserRepository.findById(id);
            if (user != null) {
                for (int mode = 0; mode < AdminActions.MODE_COUNT; mode++) {
                    AdminActions.recalculate(user, mode);
                }
            }
            playersDone.increment();
        }
    }
}
