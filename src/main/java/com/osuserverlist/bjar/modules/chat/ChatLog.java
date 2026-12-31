package com.osuserverlist.bjar.modules.chat;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;

import io.ebean.DB;
import io.ebean.SqlQuery;
import io.ebean.SqlRow;

/** Keeps what was written in the public channels of both games for a few days, so that staff can look into a report. */
public final class ChatLog {

    private static final Logger logger = LoggerFactory.getLogger(ChatLog.class);

    private ChatLog() {
    }

    /** Zero keeps nothing. */
    public static int days() {
        return App.server.enviromentConfig.getChatLogDays();
    }

    /** Private messages, matches and spectators are not kept. */
    public static void add(String channel, int userId, String message) {
        if (days() <= 0 || !CrossServerBridge.isShared(channel)) {
            return;
        }
        // The chat does not wait for the database.
        App.server.executor.execute(() -> DB.sqlUpdate("INSERT INTO `chat_log` (`channel`, `user_id`, `message`) VALUES (?, ?, ?)")
                .setParameters(channel, userId, message).execute());
    }

    public static void deleteExpired() {
        int gone = DB.sqlUpdate("DELETE FROM `chat_log` WHERE `sent_at` < NOW() - INTERVAL ? DAY").setParameter(1, days()).execute();
        if (gone > 0) {
            logger.info("Deleted {} chat messages older than {} days", gone, days());
        }
    }

    /** Newest first. Every filter may be null. */
    public static List<SqlRow> find(String channel, String name, String text, int offset, int limit) {
        return matching("SELECT c.`id`, c.`channel`, c.`user_id`, u.`name`, c.`message`, c.`sent_at`, COUNT(*) OVER () AS total",
                channel, name, text, " ORDER BY c.`id` DESC LIMIT " + limit + " OFFSET " + offset).findList();
    }

    public static List<String> channels() {
        return DB.sqlQuery("SELECT DISTINCT `channel` FROM `chat_log` ORDER BY `channel`").findList().stream()
                .map(row -> row.getString("channel")).toList();
    }

    private static SqlQuery matching(String select, String channel, String name, String text, String end) {
        SqlQuery query = DB.sqlQuery(select + " FROM `chat_log` c LEFT JOIN `users` u ON u.`id` = c.`user_id` WHERE 1 = 1"
                + (channel == null ? "" : " AND c.`channel` = :channel")
                + (name == null ? "" : " AND u.`name` LIKE :name")
                + (text == null ? "" : " AND c.`message` LIKE :text") + end);
        if (channel != null) {
            query.setParameter("channel", channel);
        }
        if (name != null) {
            query.setParameter("name", "%" + name + "%");
        }
        if (text != null) {
            query.setParameter("text", "%" + text + "%");
        }
        return query;
    }
}
