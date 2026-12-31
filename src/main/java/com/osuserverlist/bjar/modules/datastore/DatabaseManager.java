package com.osuserverlist.bjar.modules.datastore;

import static com.osuserverlist.shared.database.DatabaseChanges.addColumn;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.shared.database.DatabaseChanges;
import com.osuserverlist.shared.database.DatabaseChanges.Change;
import com.osuserverlist.bjar.models.ConfigModels.DatabaseConfiguration;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import io.ebean.Database;
import lombok.Data;

public class DatabaseManager {

    private static final Logger logger = LoggerFactory.getLogger(DatabaseManager.class);

    private HikariDataSource dataSource;
    private Database database;

    public void connect(Consumer<DatabaseCredentials> consumer) {

        DatabaseCredentials credentials = new DatabaseCredentials();
        consumer.accept(credentials);

        DatabaseConfiguration config = DatabaseConfiguration.load();

        HikariConfig hikari = new HikariConfig();
        config.apply(hikari);

        hikari.setJdbcUrl(
                "jdbc:mysql://" +
                credentials.getHost() +
                ":" +
                credentials.getPort() +
                "/" +
                credentials.getDatabase() +
                "?serverTimezone=" +
                credentials.getServerTimezone() +
                "&allowPublicKeyRetrieval=true"
        );

        hikari.setUsername(credentials.getUser());
        hikari.setPassword(credentials.getPassword());

        dataSource = new HikariDataSource(hikari);

        database = Database.builder().name("default").dataSource(dataSource).build();

        try {
            DatabaseChanges.run(dataSource, "bancho", CHANGES);
        } catch (SQLException e) {
            throw new IllegalStateException("The database could not be brought up to date", e);
        }
    }

    /**
     * What databases made earlier lack. Fresh ones have most of it from sql/base.sql. Add new ones at the end and leave the
     * old ones alone: each runs once.
     */
    private static final List<Change> CHANGES = List.of(
            new Change(1, "Everything up to the end of 2026", (connection, statement) -> {
                clanSchema(connection, statement);
                settingsSchema(statement);
                scoresSchema(connection, statement);
                accountSchema(connection, statement);
                matchSchema(statement);
                tournamentSchema(connection, statement);
            }),
            new Change(2, "Indexes for the pages and leaderboards", DatabaseManager::indexes),
            new Change(3, "Public chat, former names and lazer's matches", (connection, statement) -> {
                addColumn(connection, statement, "mp_matches", "lazer", "tinyint(1) NOT NULL DEFAULT '0'");
                addColumn(connection, statement, "mp_scores", "lazer_mods", "varchar(100) DEFAULT NULL");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS `chat_log` (`id` bigint NOT NULL AUTO_INCREMENT,"
                        + " `channel` varchar(64) NOT NULL, `user_id` int NOT NULL, `message` varchar(2100) NOT NULL,"
                        + " `sent_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (`id`),"
                        + " KEY `chat_log_channel` (`channel`, `id`), KEY `chat_log_user` (`user_id`), KEY `chat_log_sent` (`sent_at`)"
                        + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS `username_history` (`id` int NOT NULL AUTO_INCREMENT,"
                        + " `user_id` int NOT NULL, `name` varchar(32) NOT NULL, `changed_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                        + " PRIMARY KEY (`id`), KEY `username_history_user` (`user_id`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
                // Players who renamed themselves left the old name in the log of the staff.
                statement.executeUpdate("INSERT INTO `username_history` (`user_id`, `name`, `changed_at`)"
                        + " SELECT `to_id`, SUBSTRING_INDEX(SUBSTRING(`msg`, 19), ' to ', 1), `time` FROM `staff_logs`"
                        + " WHERE `action` = 'name_change' AND `msg` LIKE 'Changed name from % to %'"
                        + " AND NOT EXISTS (SELECT 1 FROM `username_history` h) ORDER BY `time`");
            }),
            new Change(4, "Tournaments with a bracket", (connection, statement) -> {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS `tournaments` ("
                        + "`id` int NOT NULL AUTO_INCREMENT, `name` varchar(80) NOT NULL, "
                        + "`description` varchar(2000) NOT NULL DEFAULT '', `mode` tinyint NOT NULL DEFAULT '0', "
                        + "`team_size` tinyint NOT NULL DEFAULT '1', `best_of` tinyint NOT NULL DEFAULT '7', "
                        + "`pool_id` int DEFAULT NULL, `state` varchar(10) NOT NULL DEFAULT 'DRAFT', `created_at` bigint NOT NULL, "
                        + "`created_by` int NOT NULL, PRIMARY KEY (`id`)"
                        + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS `tournament_teams` ("
                        + "`id` int NOT NULL AUTO_INCREMENT, `tournament_id` int NOT NULL, `name` varchar(40) NOT NULL, "
                        + "`seed` smallint NOT NULL DEFAULT '0', PRIMARY KEY (`id`), "
                        + "KEY `tournament_teams_tournament` (`tournament_id`)"
                        + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS `tournament_players` ("
                        + "`team_id` int NOT NULL, `user_id` int NOT NULL, `place` tinyint NOT NULL DEFAULT '0', "
                        + "PRIMARY KEY (`team_id`, `user_id`), KEY `tournament_players_user` (`user_id`)"
                        + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS `tournament_matches` ("
                        + "`id` int NOT NULL AUTO_INCREMENT, `tournament_id` int NOT NULL, `round` tinyint NOT NULL, "
                        + "`position` smallint NOT NULL, `team1` int DEFAULT NULL, `team2` int DEFAULT NULL, "
                        + "`score1` tinyint NOT NULL DEFAULT '0', `score2` tinyint NOT NULL DEFAULT '0', `winner` int DEFAULT NULL, "
                        + "`starts_at` bigint DEFAULT NULL, `mp_match_id` int DEFAULT NULL, PRIMARY KEY (`id`), "
                        + "UNIQUE KEY `tournament_matches_place` (`tournament_id`, `round`, `position`)"
                        + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
            }));

    /** The indexes the pages and leaderboards need. The old ones were never the best choice, but every score had to be added to them. */
    private static void indexes(Connection connection, Statement statement) throws SQLException {
        Set<String> scores = indexes(connection, "scores");
        if (!scores.contains("scores_player_index")) {
            statement.executeUpdate("ALTER TABLE `scores` ADD KEY `scores_player_index` (`userid`, `mode`, `status`, `pp`)");
            logger.info("Added the index for the scores of a player");
        }
        for (String old : List.of("scores_status_index", "scores_mode_index", "scores_mods_index", "scores_score_index",
                "scores_map_md5_index", "scores_userid_index")) {
            if (scores.contains(old)) {
                statement.executeUpdate("ALTER TABLE `scores` DROP KEY `" + old + "`");
                logger.info("Dropped the index <{}>, which nothing uses", old);
            }
        }
        Set<String> stats = indexes(connection, "stats");
        if (!stats.contains("stats_ranking_index")) {
            statement.executeUpdate("ALTER TABLE `stats` ADD KEY `stats_ranking_index` (`mode`, `pp`)");
        }
        if (stats.contains("stats_mode_index")) {
            statement.executeUpdate("ALTER TABLE `stats` DROP KEY `stats_mode_index`");
        }
    }

    private static Set<String> indexes(Connection connection, String table) throws SQLException {
        Set<String> names = new HashSet<>();
        try (ResultSet found = connection.getMetaData().getIndexInfo(connection.getCatalog(), null, table, false, true)) {
            while (found.next()) {
                names.add(found.getString("INDEX_NAME"));
            }
        }
        return names;
    }

    /** Adds what databases made before the clan pages lack. */
    private static void clanSchema(Connection connection, Statement statement) throws SQLException {
        addColumn(connection, statement, "clans", "description",
                "varchar(512) CHARACTER SET utf8mb4 NOT NULL DEFAULT ''");
        addColumn(connection, statement, "clans", "open", "tinyint(1) NOT NULL DEFAULT '1'");
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `clan_requests` (`clan_id` int NOT NULL,"
                + " `user_id` int NOT NULL, `created_at` int NOT NULL, PRIMARY KEY (`clan_id`, `user_id`),"
                + " KEY `clan_requests_user_id_index` (`user_id`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
    }

    /** Where the staff panel keeps what it changes. lazer.jar reads it too. */
    private static void settingsSchema(Statement statement) throws SQLException {
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `server_settings` (`name` varchar(32) NOT NULL,"
                + " `value` mediumtext NOT NULL, PRIMARY KEY (`name`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
    }

    /** Adds lazer mod storage on existing databases. */
    private static void scoresSchema(Connection connection, Statement statement) throws SQLException {
        addColumn(connection, statement, "scores", "lazer_mods", "text DEFAULT NULL");
        // What lazer knows about a play and the columns have no room for.
        addColumn(connection, statement, "scores", "lazer_data", "text DEFAULT NULL");
        storeFullAccuracy(connection, statement);
        // Scores that staff took away. The number of a removal is missing in the copy, so it is added after it.
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `removed_scores` LIKE `scores`");
        if (cutsAccuracy(connection, "removed_scores")) {
            statement.executeUpdate("ALTER TABLE `removed_scores` MODIFY COLUMN `acc` double NOT NULL");
        }
        addColumn(connection, statement, "removed_scores", "removal_id", "int NOT NULL, ADD KEY `removed_scores_removal` (`removal_id`)");
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `score_removals` ("
                + "`id` int NOT NULL AUTO_INCREMENT, `userid` int NOT NULL, `actor_id` int NOT NULL,"
                + " `kind` varchar(16) NOT NULL, `mode` tinyint NOT NULL, `score_id` bigint unsigned DEFAULT NULL,"
                + " `scores` int NOT NULL DEFAULT '0', `reason` varchar(512) NOT NULL DEFAULT '', `stats` text DEFAULT NULL,"
                + " `created_at` bigint NOT NULL, PRIMARY KEY (`id`), KEY `score_removals_userid` (`userid`)"
                + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
    }

    private static boolean cutsAccuracy(Connection connection, String table) throws SQLException {
        try (ResultSet found = connection.getMetaData().getColumns(connection.getCatalog(), null, table, "acc")) {
            return found.next() && "FLOAT".equalsIgnoreCase(found.getString("TYPE_NAME")) && found.getInt("DECIMAL_DIGITS") == 3;
        }
    }

    /**
     * The accuracy was cut to three digits (99.72 % became 99.7 %). For the plays of stable the hits tell the rest.
     * lazer.jar does the same, whichever starts first.
     */
    private static void storeFullAccuracy(Connection connection, Statement statement) throws SQLException {
        if (!cutsAccuracy(connection, "scores")) {
            return;
        }
        statement.executeUpdate("ALTER TABLE `scores` MODIFY COLUMN `acc` double NOT NULL");
        statement.executeUpdate("ALTER TABLE `stats` MODIFY COLUMN `acc` double NOT NULL DEFAULT '0'");
        statement.executeUpdate("UPDATE `scores` SET `acc` = CASE `mode` % 4 "
                + "WHEN 1 THEN (n300 + 0.5 * n100) / (n300 + n100 + nmiss) "
                + "WHEN 2 THEN (n300 + n100 + n50) / (n300 + n100 + n50 + nkatu + nmiss) "
                + "WHEN 3 THEN (300 * (n300 + ngeki) + 200 * nkatu + 100 * n100 + 50 * n50) / (300 * (n300 + ngeki + nkatu + n100 + n50 + nmiss)) "
                + "ELSE (300 * n300 + 100 * n100 + 50 * n50) / (300 * (n300 + n100 + n50 + nmiss)) END "
                + "WHERE `lazer_score` = 0 AND n300 + n100 + nmiss > 0");
        logger.info("The accuracy of scores is now stored in full");
    }

    /** Accounts, appeals and the graph of watched replays. */
    private static void accountSchema(Connection connection, Statement statement) throws SQLException {
        addColumn(connection, statement, "user_achievements", "achieved_at",
                "timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP");
        addColumn(connection, statement, "users", "irc_token", "varchar(128) DEFAULT NULL");
        addColumn(connection, statement, "users", "email_verified", "tinyint(1) NOT NULL DEFAULT '1'");
        addColumn(connection, statement, "users", "pm_friends_only", "tinyint(1) NOT NULL DEFAULT '0'");
        for (String column : new String[] {"location", "interests", "occupation", "twitter", "discord", "website"}) {
            addColumn(connection, statement, "users", column, "varchar(100) NOT NULL DEFAULT ''");
        }
        addColumn(connection, statement, "clans", "flag", "varchar(64) DEFAULT NULL");
        // By month, for the graph in osu!(lazer).
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `replay_views` (`user_id` int NOT NULL, `month` date NOT NULL,"
                + " `count` int NOT NULL DEFAULT '0', PRIMARY KEY (`user_id`, `month`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `user_2fa_backup_codes` ("
                + "`id` int NOT NULL AUTO_INCREMENT, `user_id` int NOT NULL, `code_hash` varchar(64) NOT NULL,"
                + " `used_at` int NOT NULL DEFAULT '0', PRIMARY KEY (`id`),"
                + " KEY `idx_2fa_backup_user` (`user_id`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `appeals` ("
                + "`id` int NOT NULL AUTO_INCREMENT, `user_id` int NOT NULL, `reason` text NOT NULL,"
                + " `status` varchar(16) NOT NULL DEFAULT 'open', `staff_id` int NOT NULL DEFAULT '0',"
                + " `staff_note` varchar(512) NOT NULL DEFAULT '', `created_at` int NOT NULL,"
                + " `updated_at` int NOT NULL, PRIMARY KEY (`id`), KEY `idx_appeals_user` (`user_id`),"
                + " KEY `idx_appeals_status` (`status`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
    }

    /** Finished games of stable multiplayer. */
    private static void matchSchema(Statement statement) throws SQLException {
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `mp_matches` ("
                + "`id` int NOT NULL AUTO_INCREMENT, `name` varchar(100) NOT NULL, `created_at` int NOT NULL, "
                + "`ended_at` int DEFAULT NULL, PRIMARY KEY (`id`)"
                + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `mp_games` ("
                + "`id` int NOT NULL AUTO_INCREMENT, `match_id` int NOT NULL, `map_id` int NOT NULL, "
                + "`map_md5` varchar(32) NOT NULL, `map_name` varchar(255) NOT NULL, `mode` tinyint NOT NULL, "
                + "`mods` int NOT NULL, `scoring_type` tinyint NOT NULL, `team_type` tinyint NOT NULL, "
                + "`started_at` int NOT NULL, `ended_at` int NOT NULL, PRIMARY KEY (`id`), "
                + "KEY `idx_mp_games_match` (`match_id`)"
                + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `mp_scores` ("
                + "`game_id` int NOT NULL, `user_id` int NOT NULL, `slot` tinyint NOT NULL, "
                + "`team` tinyint NOT NULL, `mods` int NOT NULL, `score` bigint NOT NULL, "
                + "`max_combo` int NOT NULL, `n300` int NOT NULL, `n100` int NOT NULL, `n50` int NOT NULL, "
                + "`ngeki` int NOT NULL, `nkatu` int NOT NULL, `nmiss` int NOT NULL, "
                + "`passed` tinyint(1) NOT NULL, PRIMARY KEY (`game_id`, `user_id`), "
                + "KEY `idx_mp_scores_user` (`user_id`)"
                + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
    }

    /** The map pools. The two tables are as old as the database, but were not used before. */
    private static void tournamentSchema(Connection connection, Statement statement) throws SQLException {
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `tourney_pools` ("
                + "`id` int NOT NULL AUTO_INCREMENT, `name` varchar(50) NOT NULL, `created_at` datetime NOT NULL,"
                + " `created_by` int NOT NULL, PRIMARY KEY (`id`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
        statement.executeUpdate("CREATE TABLE IF NOT EXISTS `tourney_pool_maps` ("
                + "`map_id` int NOT NULL, `pool_id` int NOT NULL, `mods` int NOT NULL, `slot` tinyint NOT NULL,"
                + " PRIMARY KEY (`map_id`, `pool_id`), KEY `tourney_pool_maps_tourney_pools_id_fk` (`pool_id`)"
                + ") ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
        widen(connection, statement, "tourney_pools", "name", 50, "varchar(50) NOT NULL");
        addColumn(connection, statement, "tourney_pools", "description", "varchar(500) NOT NULL DEFAULT ''");
        addColumn(connection, statement, "tourney_pools", "released", "tinyint(1) NOT NULL DEFAULT '0'");
        addColumn(connection, statement, "tourney_pool_maps", "pick", "varchar(10) NOT NULL DEFAULT ''");
        addColumn(connection, statement, "mp_matches", "best_of", "tinyint DEFAULT NULL");
        addColumn(connection, statement, "mp_matches", "points", "varchar(255) NOT NULL DEFAULT ''");
    }

    private static void widen(Connection connection, Statement statement, String table, String column, int size,
            String definition) throws SQLException {
        try (ResultSet found = connection.getMetaData().getColumns(connection.getCatalog(), null, table, column)) {
            if (!found.next() || found.getInt("COLUMN_SIZE") >= size) {
                return;
            }
        }
        statement.executeUpdate("ALTER TABLE `" + table + "` MODIFY COLUMN `" + column + "` " + definition);
    }

    public Database database() {
        return database;
    }

    public void shutdown() {

        if (dataSource != null) {
            dataSource.close();
        }

        logger.info("Database shut down.");
    }

    @Data
    public static class DatabaseCredentials {
        private String host;
        private int port = 3306;
        private String user;
        private String password;
        private String database;
        private ServerTimezone serverTimezone;
    }

    public enum ServerTimezone {
        UTC,
        GMT
    }
}
