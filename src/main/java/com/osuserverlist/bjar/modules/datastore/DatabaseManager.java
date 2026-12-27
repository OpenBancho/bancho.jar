package com.osuserverlist.bjar.modules.datastore;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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

        ensureClanSchema();
        ensureSettingsSchema();
    }

    /** Adds what databases made before the clan pages lack. Fresh ones have it from sql/base.sql. */
    private void ensureClanSchema() {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            addColumn(connection, statement, "clans", "description",
                    "varchar(512) CHARACTER SET utf8mb4 NOT NULL DEFAULT ''");
            addColumn(connection, statement, "clans", "open", "tinyint(1) NOT NULL DEFAULT '1'");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS `clan_requests` (`clan_id` int NOT NULL,"
                    + " `user_id` int NOT NULL, `created_at` int NOT NULL, PRIMARY KEY (`clan_id`, `user_id`),"
                    + " KEY `clan_requests_user_id_index` (`user_id`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
        } catch (SQLException e) {
            logger.error("The clan tables could not be brought up to date, clans will not work", e);
        }
    }

    /** Where the staff panel keeps what it changes. lazer.jar reads it too. */
    private void ensureSettingsSchema() {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS `server_settings` (`name` varchar(32) NOT NULL,"
                    + " `value` mediumtext NOT NULL, PRIMARY KEY (`name`)) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4");
        } catch (SQLException e) {
            logger.error("The table for the server settings could not be created, they cannot be saved", e);
        }
    }

    private static void addColumn(Connection connection, Statement statement, String table, String column,
            String definition) throws SQLException {
        try (ResultSet found = connection.getMetaData().getColumns(connection.getCatalog(), null, table, column)) {
            if (found.next()) {
                return;
            }
        }
        statement.executeUpdate("ALTER TABLE `" + table + "` ADD COLUMN `" + column + "` " + definition);
        logger.info("Added the column <{}> to <{}>", column, table);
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
