package com.osuserverlist.bjar.modules.multiplayer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;

import io.ebean.DB;
import io.ebean.Transaction;

/** Keeps the finished games of multiplayer matches. A match nobody finished a game in leaves nothing behind. */
public final class MatchHistory {

    private static final Logger logger = LoggerFactory.getLogger("MatchHistory");

    private MatchHistory() {
    }

    public record Result(int n300, int n100, int n50, int ngeki, int nkatu, int nmiss, int score, int maxCombo) {

        /** In percent, as the game shows it. */
        public double accuracy(int mode) {
            double reached;
            double possible;
            switch (mode) {
                case 1 -> {
                    reached = n300 + n100 / 2.0;
                    possible = n300 + n100 + nmiss;
                }
                case 2 -> {
                    reached = n300 + n100 + n50;
                    possible = reached + nkatu + nmiss;
                }
                case 3 -> {
                    reached = ngeki + n300 + nkatu * 2 / 3.0 + n100 / 3.0 + n50 / 6.0;
                    possible = ngeki + n300 + nkatu + n100 + n50 + nmiss;
                }
                default -> {
                    reached = n300 + n100 / 3.0 + n50 / 6.0;
                    possible = n300 + n100 + n50 + nmiss;
                }
            }
            return possible == 0 ? 0 : 100 * reached / possible;
        }
    }

    /** What a player ended with, from the last score frame their client sent; null when there is none. */
    public static Result result(byte[] frame) {
        if (frame == null || frame.length < 23) {
            return null;
        }
        ByteBuffer in = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).position(5);
        return new Result(count(in), count(in), count(in), count(in), count(in), count(in), in.getInt(), count(in));
    }

    private static int count(ByteBuffer in) {
        return Short.toUnsignedInt(in.getShort());
    }

    /** Called when a game is over, while the slots still say who played. A failure must not stop the match. */
    public static void saveGame(Match match) {
        int now = (int) (System.currentTimeMillis() / 1000);

        try (Transaction transaction = DB.beginTransaction()) {
            Integer matchId = match.getHistoryId();
            if (matchId == null) {
                matchId = ((Number) DB.sqlUpdate("INSERT INTO `mp_matches` (`name`, `created_at`) VALUES (:name, :time)")
                        .setGetGeneratedKeys(true)
                        .setParameter("name", cut(match.getRoomName(), 100))
                        .setParameter("time", match.getCreatedAt())
                        .executeGetKey()).intValue();
            }
            int gameId = ((Number) DB.sqlUpdate("INSERT INTO `mp_games` (`match_id`, `map_id`, `map_md5`, `map_name`, `mode`, `mods`,"
                    + " `scoring_type`, `team_type`, `started_at`, `ended_at`)"
                    + " VALUES (:match, :map, :md5, :mapName, :mode, :mods, :scoring, :teams, :started, :ended)")
                    .setGetGeneratedKeys(true)
                    .setParameter("match", matchId)
                    .setParameter("map", match.getBeatmapId())
                    .setParameter("md5", cut(match.getBeatmapChecksum(), 32))
                    .setParameter("mapName", cut(match.getBeatmapName(), 255))
                    .setParameter("mode", match.getMode())
                    .setParameter("mods", match.getMods())
                    .setParameter("scoring", (int) match.getScoringType().value)
                    .setParameter("teams", (int) match.getTeamType().value)
                    .setParameter("started", match.getGameStartedAt())
                    .setParameter("ended", now)
                    .executeGetKey()).intValue();

            MatchSlot[] slots = match.getSlots();
            for (int i = 0; i < slots.length; i++) {
                Result result = result(slots[i].getLastFrame());
                if (slots[i].getStatus() != SlotStatus.PLAYING.byteValue || result == null) {
                    continue;
                }
                DB.sqlUpdate("INSERT INTO `mp_scores` (`game_id`, `user_id`, `slot`, `team`, `mods`, `score`, `max_combo`,"
                        + " `n300`, `n100`, `n50`, `ngeki`, `nkatu`, `nmiss`, `passed`) VALUES (:game, :user, :slot, :team, :mods, :score,"
                        + " :combo, :n300, :n100, :n50, :ngeki, :nkatu, :nmiss, :passed)")
                        .setParameter("game", gameId)
                        .setParameter("user", slots[i].getPlayerId())
                        .setParameter("slot", i)
                        .setParameter("team", (int) slots[i].getTeam())
                        .setParameter("mods", match.getMods() | slots[i].getMods())
                        .setParameter("score", result.score())
                        .setParameter("combo", result.maxCombo())
                        .setParameter("n300", result.n300())
                        .setParameter("n100", result.n100())
                        .setParameter("n50", result.n50())
                        .setParameter("ngeki", result.ngeki())
                        .setParameter("nkatu", result.nkatu())
                        .setParameter("nmiss", result.nmiss())
                        .setParameter("passed", !slots[i].isFailed())
                        .execute();
            }
            transaction.commit();
            match.setHistoryId(matchId);
        } catch (Exception e) {
            logger.error("A game of match {} could not be saved", match, e);
        }
    }

    /** Keeps the points of a best-of match next to its games. */
    public static void saveScrim(Match match, Scrim scrim) {
        if (match.getHistoryId() == null) {
            return;
        }
        StringBuilder points = new StringBuilder();
        scrim.points().forEach((side, count) -> points.append(points.isEmpty() ? "" : ",").append(side).append(':').append(count));
        try {
            DB.sqlUpdate("UPDATE `mp_matches` SET `best_of` = :bestOf, `points` = :points WHERE `id` = :id")
                    .setParameter("bestOf", scrim.bestOf()).setParameter("points", cut(points.toString(), 255))
                    .setParameter("id", match.getHistoryId()).execute();
        } catch (Exception e) {
            logger.error("The points of match {} could not be saved", match, e);
        }
    }

    public static void close(Match match) {
        if (match.getHistoryId() == null) {
            return;
        }
        try {
            DB.sqlUpdate("UPDATE `mp_matches` SET `ended_at` = :time WHERE `id` = :id")
                    .setParameter("time", (int) (System.currentTimeMillis() / 1000))
                    .setParameter("id", match.getHistoryId())
                    .execute();
        } catch (Exception e) {
            logger.error("The end of match {} could not be saved", match, e);
        }
    }

    private static String cut(String text, int length) {
        if (text == null) {
            return "";
        }
        return text.length() > length ? text.substring(0, length) : text;
    }
}
