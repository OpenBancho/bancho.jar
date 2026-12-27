package com.osuserverlist.bjar.repos;

import java.util.ArrayList;
import java.util.List;

import io.ebean.DB;
import io.ebean.SqlRow;

/**
 * Offline messages.
 *
 * <p>This one repository speaks raw SQL on purpose. The `read` column is a
 * reserved word in MySQL, and Ebean does not quote identifiers by default, so an
 * entity mapped onto it would produce statements the server rejects. Backticked
 * SQL sidesteps that without touching the schema or the global Ebean config.</p>
 */
public final class MailRepository {

    public record UnreadMail(int id, int fromId, String senderName, String message) {
    }

    public static void create(int fromId, int toId, String message) {
        DB.sqlUpdate(
                "INSERT INTO `mail` (`from_id`, `to_id`, `msg`, `time`, `read`) VALUES (:fromId, :toId, :msg, :time, 0)")
                .setParameter("fromId", fromId)
                .setParameter("toId", toId)
                .setParameter("msg", message)
                .setParameter("time", (int) (System.currentTimeMillis() / 1000L))
                .execute();
    }

    public static List<UnreadMail> findUnreadFor(int recipientId) {
        List<SqlRow> rows = DB.sqlQuery(
                "SELECT m.`id`, m.`from_id`, COALESCE(u.`name`, 'Unknown') AS sender_name, m.`msg` "
                        + "FROM `mail` m LEFT JOIN `users` u ON u.`id` = m.`from_id` "
                        + "WHERE m.`to_id` = :recipient AND m.`read` = 0 ORDER BY m.`id` ASC")
                .setParameter("recipient", recipientId)
                .findList();

        List<UnreadMail> result = new ArrayList<>(rows.size());
        for (SqlRow row : rows) {
            result.add(new UnreadMail(
                    row.getInteger("id"),
                    row.getInteger("from_id"),
                    row.getString("sender_name"),
                    row.getString("msg")));
        }
        return result;
    }

    /**
     * Marks the conversation with one sender as read.
     *
     * @return how many messages were actually flipped, which is zero when the
     *         client is re-sending a request it already made.
     */
    public static int markConversationAsRead(int readerId, int senderId) {
        return DB.sqlUpdate(
                "UPDATE `mail` SET `read` = 1 WHERE `to_id` = :reader AND `from_id` = :sender AND `read` = 0")
                .setParameter("reader", readerId)
                .setParameter("sender", senderId)
                .execute();
    }

    public static int markAllAsRead(int readerId) {
        return DB.sqlUpdate("UPDATE `mail` SET `read` = 1 WHERE `to_id` = :reader AND `read` = 0")
                .setParameter("reader", readerId)
                .execute();
    }

    public static int countUnread(int readerId) {
        Integer count = DB.sqlQuery("SELECT COUNT(*) AS total FROM `mail` WHERE `to_id` = :reader AND `read` = 0")
                .setParameter("reader", readerId)
                .findOne()
                .getInteger("total");

        return count == null ? 0 : count;
    }

    /** Used when an account is deleted, in both directions. */
    public static int deleteForUser(int userId) {
        return DB.sqlUpdate("DELETE FROM `mail` WHERE `to_id` = :user OR `from_id` = :user")
                .setParameter("user", userId)
                .execute();
    }
}
