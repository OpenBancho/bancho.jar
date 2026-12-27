package com.osuserverlist.bjar.modules.admin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.database.StatsEntity;
import com.osuserverlist.bjar.models.database.StatsId;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.ModeStats;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.repos.ScoreRepository;
import com.osuserverlist.bjar.repos.StatsRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.ebean.Transaction;

/**
 * Takes scores away from a player and gives them back.
 *
 * <p>A removed score moves from {@code scores} to {@code removed_scores}, a table no leaderboard and no profile reads.
 * {@code score_removals} holds one row for each wipe or deletion, until it is undone or too old. A score keeps its number the whole
 * time, so links, pins and its replay fit again afterwards.</p>
 */
public final class ScoreRemovals {

    /** What kind of removal it was, as {@code score_removals} stores it. */
    public static final String WIPE = "wipe";
    public static final String DELETE = "delete";

    /** @param promotedId the score that is now the best one of the player on that beatmap, or null */
    public record Deleted(int userId, int mode, String mapMd5, Long promotedId) {
    }

    public record Restored(int userId, int mode, String kind, int scores) {
    }

    private static final Logger logger = LoggerFactory.getLogger("AdminActions");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long DAY = 24 * 60 * 60;

    private ScoreRemovals() {
    }

    // ------------------------------------------------------------------
    // taking away
    // ------------------------------------------------------------------

    /** Takes every score of one mode and sets its statistics to zero. @return the number of scores */
    static int wipe(int actorId, int userId, int mode, String reason) {
        List<String> columns = columns();
        List<Long> scores = List.of();

        try (Transaction transaction = DB.beginTransaction()) {
            StatsEntity stats = lockStats(userId, mode);
            int removal = open(actorId, userId, mode, WIPE, null, reason, snapshot(stats));

            scores = takeAway(columns, removal, "`userid` = :user AND `mode` = :mode", Map.of("user", userId, "mode", mode));
            if (scores.isEmpty() && stats.getPlays() == 0) {
                // There was nothing, so there is nothing to bring back.
                close(removal);
            }

            clear(stats);
            DB.update(stats);
            transaction.commit();
        }

        moveReplays(scores, App.replaysDir(), removedReplays());
        return scores.size();
    }

    /** Takes one score; the next best one of the player takes its place. @return null when there is no such score */
    public static Deleted delete(int actorId, long scoreId, String reason) {
        List<String> columns = columns();
        Deleted deleted;

        try (Transaction transaction = DB.beginTransaction()) {
            SqlRow owner = DB.sqlQuery("SELECT `userid`, `mode` FROM `scores` WHERE `id` = :id").setParameter("id", scoreId).findOne();
            if (owner == null) {
                return null;
            }
            int userId = owner.getInteger("userid");
            int mode = owner.getInteger("mode");
            StatsEntity stats = lockStats(userId, mode);

            // Read again now that nobody else changes the scores of this player.
            SqlRow score = scoreRow(scoreId);
            if (score == null) {
                return null;
            }
            String md5 = score.getString("map_md5");

            int removal = open(actorId, userId, mode, DELETE, scoreId, reason, null);
            takeAway(columns, removal, "`id` = :id", Map.of("id", scoreId));

            Long promoted = null;
            if (score.getInteger("status") == 2) {
                count(stats, score, -1);
                promoted = promoteBest(stats, userId, mode, md5);
            }
            DB.update(stats);
            transaction.commit();
            deleted = new Deleted(userId, mode, md5, promoted);
        }

        moveReplays(List.of(scoreId), App.replaysDir(), removedReplays());
        refresh(deleted.userId(), deleted.mode());
        return deleted;
    }

    // ------------------------------------------------------------------
    // giving back
    // ------------------------------------------------------------------

    /** Newest first. @param userId everything taken from this player, or 0 for the wipes of all players */
    public static List<Map<String, Object>> list(int userId, int offset, int limit) {
        List<Map<String, Object>> removals = new ArrayList<>();
        long kept = App.server.config.getScoreRestoreDays() * DAY;

        for (SqlRow row : DB.sqlQuery("SELECT r.`id`, r.`userid`, r.`kind`, r.`mode`, r.`scores`, r.`score_id`, r.`reason`, r.`created_at`,"
                + " r.`actor_id`, u.`name` AS user_name, a.`name` AS actor_name, s.`pp`, s.`acc`, s.`grade`, m.`artist`, m.`title`, m.`version`"
                + " FROM `score_removals` r"
                + " LEFT JOIN `users` u ON u.`id` = r.`userid`"
                + " LEFT JOIN `users` a ON a.`id` = r.`actor_id`"
                + " LEFT JOIN `removed_scores` s ON s.`id` = r.`score_id` AND s.`removal_id` = r.`id`"
                + " LEFT JOIN `maps` m ON m.`md5` = s.`map_md5`"
                + " WHERE " + whose(userId) + " ORDER BY r.`id` DESC LIMIT :limit OFFSET :offset")
                .setParameter("user", userId).setParameter("limit", limit).setParameter("offset", offset).findList()) {
            Map<String, Object> removal = new LinkedHashMap<>();

            removal.put("id", row.getInteger("id"));
            removal.put("user_id", row.getInteger("userid"));
            removal.put("user_name", row.getString("user_name"));
            removal.put("kind", row.getString("kind"));
            removal.put("mode", row.getInteger("mode"));
            removal.put("scores", row.getInteger("scores"));
            removal.put("reason", row.getString("reason"));
            removal.put("time", row.getLong("created_at"));
            removal.put("expires_at", row.getLong("created_at") + kept);
            removal.put("actor_id", row.getInteger("actor_id"));
            removal.put("actor_name", row.getString("actor_name"));
            if (row.getLong("score_id") != null) {
                removal.put("score_id", row.getLong("score_id"));
                removal.put("pp", row.getDouble("pp"));
                removal.put("accuracy", row.getDouble("acc"));
                removal.put("grade", row.getString("grade"));
                removal.put("beatmap", row.getString("title") == null ? null
                        : row.getString("artist") + " - " + row.getString("title") + " [" + row.getString("version") + "]");
            }
            removals.add(removal);
        }

        return removals;
    }

    public static int count(int userId) {
        return DB.sqlQuery("SELECT COUNT(*) AS n FROM `score_removals` r WHERE " + whose(userId)).setParameter("user", userId)
                .findOne().getInteger("n");
    }

    /** The second part is always true and keeps the parameter in use. */
    private static String whose(int userId) {
        return userId > 0 ? "r.`userid` = :user" : "r.`kind` = '" + WIPE + "' AND :user = 0";
    }

    /** @return {@link #WIPE} or {@link #DELETE}, or null when there is no such removal any more */
    public static String kind(int removalId) {
        SqlRow row = DB.sqlQuery("SELECT `kind` FROM `score_removals` WHERE `id` = :id").setParameter("id", removalId).findOne();
        return row == null ? null : row.getString("kind");
    }

    /**
     * Undoes one removal. What the player reached since then stays: the statistics add up, and on every beatmap the better
     * score counts.
     *
     * @return null when there is no such removal, for example because it was undone already
     */
    public static Restored restore(int actorId, int removalId) {
        List<String> columns = columns();
        List<Long> scores;
        Restored restored;

        try (Transaction transaction = DB.beginTransaction()) {
            SqlRow row = DB.sqlQuery("SELECT `userid`, `mode`, `kind`, `stats` FROM `score_removals` WHERE `id` = :id")
                    .setParameter("id", removalId).findOne();
            if (row == null) {
                return null;
            }
            int userId = row.getInteger("userid");
            int mode = row.getInteger("mode");
            String kind = row.getString("kind");
            StatsEntity stats = lockStats(userId, mode);

            // Whoever deletes this row restores it. A second click waits here, and then finds nothing.
            if (close(removalId) == 0) {
                return null;
            }

            scores = idsOf(removalId);
            String names = names(columns);
            DB.sqlUpdate("INSERT INTO `scores` (" + names + ") SELECT " + names + " FROM `removed_scores` WHERE `removal_id` = :removal")
                    .setParameter("removal", removalId).execute();

            if (kind.equals(WIPE)) {
                add(stats, parse(row.getString("stats")));
            } else {
                for (long id : scores) {
                    SqlRow score = scoreRow(id);
                    if (score.getInteger("status") == 2) {
                        count(stats, score, 1);
                    }
                }
            }
            keepBetterOnes(stats, userId, mode, removalId);

            if (kind.equals(DELETE)) {
                for (long id : scores) {
                    promoteBest(stats, userId, mode, scoreRow(id).getString("map_md5"));
                }
            }

            DB.sqlUpdate("DELETE FROM `removed_scores` WHERE `removal_id` = :removal").setParameter("removal", removalId).execute();
            DB.update(stats);
            transaction.commit();
            restored = new Restored(userId, mode, kind, scores.size());
        }

        moveReplays(scores, removedReplays(), App.replaysDir());
        refresh(restored.userId(), restored.mode());
        logger.info("Admin <{}> restored {} score(s) of user <{}> in mode <{}>", actorId, scores.size(), restored.userId(), restored.mode());
        return restored;
    }

    /** Where the replays of removed scores are. The game can ask for any file directly inside the replay folder. */
    public static Path removedReplays() {
        return App.replaysDir().resolve("removed");
    }

    // ------------------------------------------------------------------
    // deleting for good
    // ------------------------------------------------------------------

    /** Runs every hour. */
    public static void deleteExpired() {
        try {
            deleteOlderThan(System.currentTimeMillis() / 1000L - savedDays() * DAY);
        } catch (Exception e) {
            logger.error("The removed scores that are too old could not be deleted, trying again later", e);
        }
    }

    /**
     * Read from the database and not from the running settings: those fall back to the default when the saved ones cannot be
     * read, and then scores would be deleted too early.
     */
    private static int savedDays() throws JsonProcessingException {
        int days = App.server.config.getScoreRestoreDays();
        SqlRow row = DB.sqlQuery("SELECT `value` FROM `server_settings` WHERE `name` = 'game'").findOne();
        return row == null ? days : MAPPER.readTree(row.getString("value")).path("scoreRestoreDays").asInt(days);
    }

    private static void deleteOlderThan(long time) {
        for (int removal : DB.sqlQuery("SELECT `id` FROM `score_removals` WHERE `created_at` < :time").setParameter("time", time)
                .mapToScalar(Integer.class).findList()) {
            List<Long> scores;

            try (Transaction transaction = DB.beginTransaction()) {
                if (close(removal) == 0) {
                    // Somebody restored it in this moment.
                    continue;
                }
                scores = idsOf(removal);
                DB.sqlUpdate("DELETE FROM `removed_scores` WHERE `removal_id` = :removal").setParameter("removal", removal).execute();
                transaction.commit();
            }

            for (long score : scores) {
                try {
                    Files.deleteIfExists(removedReplays().resolve(score + ".osr"));
                } catch (IOException e) {
                    logger.warn("The replay of the removed score <{}> could not be deleted", score, e);
                }
            }
            logger.info("Deleted {} score(s) for good, nobody restored them in time", scores.size());
        }
    }

    // ------------------------------------------------------------------
    // rows
    // ------------------------------------------------------------------

    /**
     * The columns both tables have. What {@code scores} got since the last removal is added first, so nothing gets lost.
     * Has to run before the transaction, because changing a table ends one.
     */
    private static List<String> columns() {
        Set<String> present = new HashSet<>(DB.sqlQuery("SELECT `COLUMN_NAME` FROM `information_schema`.`COLUMNS`"
                + " WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'removed_scores'").mapToScalar(String.class).findList());
        List<String> columns = new ArrayList<>();

        for (SqlRow column : DB.sqlQuery("SELECT `COLUMN_NAME` AS name, `COLUMN_TYPE` AS type FROM `information_schema`.`COLUMNS`"
                + " WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'scores' ORDER BY `ORDINAL_POSITION`").findList()) {
            String name = column.getString("name");
            if (!present.contains(name)) {
                DB.sqlUpdate("ALTER TABLE `removed_scores` ADD COLUMN `" + name + "` " + column.getString("type") + " NULL").execute();
                logger.info("Added the column <{}> to <removed_scores>", name);
            }
            columns.add(name);
        }

        return columns;
    }

    private static String names(List<String> columns) {
        return columns.stream().map(name -> "`" + name + "`").collect(Collectors.joining(", "));
    }

    /** Moves the scores that match, and notes in the removal how many there were. */
    private static List<Long> takeAway(List<String> columns, int removal, String condition, Map<String, Object> values) {
        String names = names(columns);
        var insert = DB.sqlUpdate("INSERT INTO `removed_scores` (" + names + ", `removal_id`) SELECT " + names + ", :removal FROM `scores` WHERE "
                + condition).setParameter("removal", removal);
        values.forEach(insert::setParameter);
        insert.execute();

        // Only what was copied is deleted, whatever arrived in between.
        DB.sqlUpdate("DELETE s FROM `scores` s JOIN `removed_scores` r ON r.`id` = s.`id` WHERE r.`removal_id` = :removal")
                .setParameter("removal", removal).execute();

        List<Long> scores = idsOf(removal);
        DB.sqlUpdate("UPDATE `score_removals` SET `scores` = :scores WHERE `id` = :removal")
                .setParameter("scores", scores.size()).setParameter("removal", removal).execute();
        return scores;
    }

    private static List<Long> idsOf(int removal) {
        return DB.sqlQuery("SELECT `id` FROM `removed_scores` WHERE `removal_id` = :removal").setParameter("removal", removal)
                .mapToScalar(Long.class).findList();
    }

    private static int open(int actorId, int userId, int mode, String kind, Long scoreId, String reason, String stats) {
        DB.sqlUpdate("INSERT INTO `score_removals` (`userid`, `actor_id`, `kind`, `mode`, `score_id`, `reason`, `stats`, `created_at`)"
                + " VALUES (:user, :actor, :kind, :mode, :score, :reason, :stats, :now)")
                .setParameter("user", userId).setParameter("actor", actorId).setParameter("kind", kind).setParameter("mode", mode)
                .setParameter("score", scoreId).setParameter("reason", shorten(reason)).setParameter("stats", stats)
                .setParameter("now", System.currentTimeMillis() / 1000L).execute();
        return DB.sqlQuery("SELECT LAST_INSERT_ID() AS id").findOne().getInteger("id");
    }

    private static int close(int removal) {
        return DB.sqlUpdate("DELETE FROM `score_removals` WHERE `id` = :id").setParameter("id", removal).execute();
    }

    private static String shorten(String reason) {
        String text = reason == null ? "" : reason.trim();
        return text.length() > 512 ? text.substring(0, 512) : text;
    }

    // ------------------------------------------------------------------
    // which score counts
    // ------------------------------------------------------------------

    private static final String SCORE = "SELECT s.`id`, s.`map_md5`, s.`score`, s.`grade`, s.`mods`, s.`status`, m.`status` AS map_status"
            + " FROM `scores` s LEFT JOIN `maps` m ON m.`md5` = s.`map_md5` WHERE ";

    private static SqlRow scoreRow(long scoreId) {
        return DB.sqlQuery(SCORE + "s.`id` = :id").setParameter("id", scoreId).findOne();
    }

    private static List<SqlRow> scoresOn(int userId, int mode, String md5, int status) {
        return DB.sqlQuery(SCORE + "s.`userid` = :user AND s.`mode` = :mode AND s.`map_md5` = :md5 AND s.`status` = :status ORDER BY "
                + (mode >= 4 ? "s.`pp` DESC, s.`score` DESC" : "s.`score` DESC") + ", s.`id`")
                .setParameter("user", userId).setParameter("mode", mode).setParameter("md5", md5).setParameter("status", status).findList();
    }

    /** Makes the best other pass the one that counts, if none does. */
    private static Long promoteBest(StatsEntity stats, int userId, int mode, String md5) {
        if (!scoresOn(userId, mode, md5, 2).isEmpty()) {
            return null;
        }
        for (SqlRow score : scoresOn(userId, mode, md5, 1)) {
            if (!Mods.unranked(score.getInteger("mods"))) {
                ScoreRepository.updateStatus(score.getLong("id"), 2);
                count(stats, score, 1);
                return score.getLong("id");
            }
        }
        return null;
    }

    /** Another play of the player on the same beatmap is the one that counts now. */
    public static void replaceBest(int userId, int mode, long oldBest, long newBest) {
        try (Transaction transaction = DB.beginTransaction()) {
            StatsEntity stats = lockStats(userId, mode);
            count(stats, scoreRow(oldBest), -1);
            count(stats, scoreRow(newBest), 1);
            ScoreRepository.updateStatus(oldBest, 1);
            ScoreRepository.updateStatus(newBest, 2);
            DB.update(stats);
            transaction.commit();
        }
    }

    /** After a removal came back there can be two best scores on a beatmap: the restored one and one set since. */
    private static void keepBetterOnes(StatsEntity stats, int userId, int mode, int removal) {
        List<String> maps = DB.sqlQuery("SELECT `map_md5` FROM `scores` WHERE `userid` = :user AND `mode` = :mode AND `status` = 2"
                + " AND `map_md5` IN (SELECT `map_md5` FROM `removed_scores` WHERE `removal_id` = :removal)"
                + " GROUP BY `map_md5` HAVING COUNT(*) > 1")
                .setParameter("user", userId).setParameter("mode", mode).setParameter("removal", removal)
                .mapToScalar(String.class).findList();

        for (String md5 : maps) {
            List<SqlRow> best = scoresOn(userId, mode, md5, 2);
            for (SqlRow score : best.subList(1, best.size())) {
                ScoreRepository.updateStatus(score.getLong("id"), 1);
                count(stats, score, -1);
            }
        }
    }

    // ------------------------------------------------------------------
    // statistics
    // ------------------------------------------------------------------

    private static StatsEntity lockStats(int userId, int mode) {
        StatsId id = new StatsId(userId, mode);
        StatsEntity stats = DB.find(StatsEntity.class).setId(id).forUpdate().findOne();
        if (stats == null) {
            stats = new StatsEntity();
            stats.setId(id);
            DB.insert(stats);
        }
        return stats;
    }

    /** Ranked score and grades count the best score on every ranked beatmap. */
    private static void count(StatsEntity stats, SqlRow score, int times) {
        Integer map = score.getInteger("map_status");
        if (map == null || map != 1 && map != 2) {
            return;
        }
        stats.setRankedScore(Math.max(0L, stats.getRankedScore() + times * score.getLong("score")));
        switch (score.getString("grade")) {
            case "XH" -> stats.setXhCount(Math.max(0, stats.getXhCount() + times));
            case "X" -> stats.setXCount(Math.max(0, stats.getXCount() + times));
            case "SH" -> stats.setShCount(Math.max(0, stats.getShCount() + times));
            case "S" -> stats.setSCount(Math.max(0, stats.getSCount() + times));
            case "A" -> stats.setACount(Math.max(0, stats.getACount() + times));
            default -> {
            }
        }
    }

    /** What a wipe takes besides the scores. pp and accuracy are missing, they are worked out from the scores. */
    static String snapshot(StatsEntity stats) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("tscore", stats.getTotalScore());
        values.put("rscore", stats.getRankedScore());
        values.put("plays", stats.getPlays());
        values.put("playtime", stats.getPlaytime());
        values.put("max_combo", stats.getMaxCombo());
        values.put("total_hits", stats.getTotalHits());
        values.put("replay_views", stats.getReplayViews());
        values.put("xh", stats.getXhCount());
        values.put("x", stats.getXCount());
        values.put("sh", stats.getShCount());
        values.put("s", stats.getSCount());
        values.put("a", stats.getACount());
        return MAPPER.valueToTree(values).toString();
    }

    static void add(StatsEntity stats, JsonNode old) {
        stats.setTotalScore(stats.getTotalScore() + old.path("tscore").asLong());
        stats.setRankedScore(stats.getRankedScore() + old.path("rscore").asLong());
        stats.setPlays(stats.getPlays() + old.path("plays").asInt());
        stats.setPlaytime(stats.getPlaytime() + old.path("playtime").asInt());
        stats.setMaxCombo(Math.max(stats.getMaxCombo(), old.path("max_combo").asInt()));
        stats.setTotalHits(stats.getTotalHits() + old.path("total_hits").asInt());
        stats.setReplayViews(stats.getReplayViews() + old.path("replay_views").asInt());
        stats.setXhCount(stats.getXhCount() + old.path("xh").asInt());
        stats.setXCount(stats.getXCount() + old.path("x").asInt());
        stats.setShCount(stats.getShCount() + old.path("sh").asInt());
        stats.setSCount(stats.getSCount() + old.path("s").asInt());
        stats.setACount(stats.getACount() + old.path("a").asInt());
    }

    static void clear(StatsEntity stats) {
        stats.setTotalScore(0L);
        stats.setRankedScore(0L);
        stats.setPp(0);
        stats.setPlays(0);
        stats.setPlaytime(0);
        stats.setAccuracy(0f);
        stats.setMaxCombo(0);
        stats.setTotalHits(0);
        stats.setReplayViews(0);
        stats.setXhCount(0);
        stats.setXCount(0);
        stats.setShCount(0);
        stats.setSCount(0);
        stats.setACount(0);
    }

    private static JsonNode parse(String json) {
        try {
            return MAPPER.readTree(json == null ? "{}" : json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The saved statistics are damaged", e);
        }
    }

    /** pp, accuracy and rank, and what the game of an online player shows. */
    private static void refresh(int userId, int mode) {
        UserEntity user = UserRepository.findById(userId);
        if (user == null) {
            return;
        }
        StatsEntity stats = StatsRepository.find(userId, mode);
        for (Player player : AdminActions.sessionsOf(userId)) {
            // The session writes its own numbers back with the next score, so it needs the new ones.
            if (mode < player.getModeStats().length) {
                player.getModeStats()[mode] = ModeStats.fromEntity(stats, mode, player);
            }
        }
        AdminActions.recalculate(user, mode);
    }

    // ------------------------------------------------------------------
    // replays
    // ------------------------------------------------------------------

    private static void moveReplays(List<Long> scores, Path from, Path to) {
        try {
            Files.createDirectories(to);
        } catch (IOException e) {
            logger.warn("The folder <{}> could not be created, the replays stay where they are", to, e);
            return;
        }
        for (long score : scores) {
            Path replay = from.resolve(score + ".osr");
            try {
                if (Files.exists(replay)) {
                    Files.move(replay, to.resolve(score + ".osr"));
                }
            } catch (IOException e) {
                logger.warn("The replay of score <{}> could not be moved", score, e);
            }
        }
    }
}
