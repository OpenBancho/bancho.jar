package com.osuserverlist.bjar.modules.account;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.admin.ProfileContent;
import com.osuserverlist.bjar.modules.admin.ScoreRemovals;
import com.osuserverlist.bjar.modules.clan.ClanService;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;
import com.osuserverlist.bjar.modules.datastore.Redis;
import com.osuserverlist.bjar.packets.server.UtilServerPackets.NotificationPacket;

import io.ebean.DB;
import io.ebean.Transaction;

/**
 * Deletes an account with everything the servers keep about it: the tables of bancho.jar and lazer.jar, the uploaded
 * pictures and the replays. What stays are the entries of the staff log, submitted beatmaps, and tables of plugins.
 */
public final class AccountDeletion {

    private static final Logger logger = LoggerFactory.getLogger("AccountDeletion");

    /** Table and the column with the player. Those of lazer.jar only exist where it has run. */
    private static final List<String[]> TABLES = List.of(
            new String[] { "scores", "userid" },
            new String[] { "removed_scores", "userid" },
            new String[] { "score_removals", "userid" },
            new String[] { "stats", "id" },
            new String[] { "relationships", "user1" },
            // Also the rows where somebody else befriended or blocked this account.
            new String[] { "relationships", "user2" },
            new String[] { "user_achievements", "userid" },
            new String[] { "ingame_logins", "userid" },
            new String[] { "client_hashes", "userid" },
            new String[] { "mail", "from_id" },
            new String[] { "mail", "to_id" },
            new String[] { "comments", "userid" },
            new String[] { "favourites", "userid" },
            new String[] { "ratings", "userid" },
            new String[] { "rank_history", "userid" },
            new String[] { "map_requests", "player_id" },
            new String[] { "player_group_members", "userid" },
            new String[] { "user_2fa_backup_codes", "user_id" },
            new String[] { "appeals", "user_id" },
            new String[] { "mp_scores", "user_id" },
            new String[] { "chat_log", "user_id" },
            new String[] { "username_history", "user_id" },
            new String[] { "tournament_players", "user_id" },
            new String[] { "score_pins", "user_id" },
            new String[] { "beatmapset_ratings", "user_id" },
            new String[] { "beatmap_tag_votes", "user_id" },
            new String[] { "lazer_comment_votes", "user_id" },
            new String[] { "daily_challenge_scores", "user_id" },
            new String[] { "lazer_room_scores", "user_id" },
            new String[] { "ranked_play_ratings", "user_id" },
            new String[] { "lazer_rooms", "host_id" },
            new String[] { "discord_links", "user_id" });

    private AccountDeletion() {
    }

    /** @return how many scores went with it */
    public static int run(UserEntity user) {
        int userId = user.getId();

        for (Player player : App.server.playerManager.getAllSessions()) {
            if (player.getId() == userId && !player.isBot()) {
                player.sendPacket(new NotificationPacket("Your account has been deleted."));
                App.server.playerManager.disconnect(player);
            }
        }

        List<Long> scores = scoresIn("scores", userId);
        List<Long> removed = scoresIn("removed_scores", userId);
        Set<String> present = new HashSet<>(DB.sqlQuery("SELECT LOWER(`TABLE_NAME`) FROM `information_schema`.`TABLES`"
                + " WHERE `TABLE_SCHEMA` = DATABASE()").mapToScalar(String.class).findList());

        try (Transaction transaction = DB.beginTransaction()) {
            if (present.contains("performance_reports")) {
                execute("DELETE FROM `performance_reports` WHERE `scoreid` IN (SELECT `id` FROM `scores` WHERE `userid` = :user"
                        + " UNION SELECT `id` FROM `removed_scores` WHERE `userid` = :user)", userId);
            }
            if (present.contains("lazer_comments")) {
                // The row stays without its text, so the answers of others keep their place.
                execute("UPDATE `lazer_comments` SET `message` = '', `deleted_at` = COALESCE(`deleted_at`, NOW()) WHERE `user_id` = :user", userId);
            }
            if (present.contains("beatmap_discussions")) {
                execute("UPDATE `beatmap_discussions` SET `message` = '', `deleted_at` = COALESCE(`deleted_at`, NOW()) WHERE `user_id` = :user", userId);
            }
            for (String[] table : TABLES) {
                if (present.contains(table[0])) {
                    execute("DELETE FROM `" + table[0] + "` WHERE `" + table[1] + "` = :user", userId);
                }
            }
            transaction.commit();
        }

        for (int mode = 0; mode < AdminActions.MODE_COUNT; mode++) {
            Redis.getClient().zrem("bjar:leaderboard:" + mode, String.valueOf(userId));
        }
        CrossServerBridge.publishUserRestrict(userId);

        try {
            ProfileContent.deleteFiles(userId, Path.of("data", "assets"));
            Path replaysDir = App.replaysDir();
            for (long score : scores) {
                Files.deleteIfExists(replaysDir.resolve(score + ".osr"));
            }
            for (long score : removed) {
                Files.deleteIfExists(ScoreRemovals.removedReplays().resolve(score + ".osr"));
            }
        } catch (IOException e) {
            logger.error("Not every file of the deleted account <{}> could be removed", userId, e);
        }

        ClanService.deleteAccount(user);
        return scores.size();
    }

    private static List<Long> scoresIn(String table, int userId) {
        return DB.sqlQuery("SELECT `id` FROM `" + table + "` WHERE `userid` = :user").setParameter("user", userId)
                .mapToScalar(Long.class).findList();
    }

    private static void execute(String sql, int userId) {
        DB.sqlUpdate(sql).setParameter("user", userId).execute();
    }
}
