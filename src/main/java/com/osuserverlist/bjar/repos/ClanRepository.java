package com.osuserverlist.bjar.repos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.ebean.DB;
import io.ebean.SqlRow;

/**
 * What the API shows of clans. Changes are in {@code ClanService}.
 *
 * <p>Restricted members are neither listed nor counted, and a clan of which nobody else is left does not exist here.</p>
 */
public final class ClanRepository {

    /**
     * Every clan with its place in the ranking. The totals are not stored anywhere, so each call adds up the stats of
     * every member of every clan in one mode.
     */
    private static final String RANKING = """
            WITH totals AS (
                SELECT c.`id`, c.`name`, c.`tag`,
                       COUNT(*) AS members,
                       COALESCE(SUM(s.`pp`), 0) AS pp,
                       COALESCE(SUM(s.`plays`), 0) AS plays,
                       COALESCE(SUM(s.`rscore`), 0) AS rscore,
                       COALESCE(ROUND(AVG(CASE WHEN s.`plays` > 0 THEN s.`acc` END), 3), 0) AS acc
                FROM `clans` c
                JOIN `users` u ON u.`clan_id` = c.`id` AND u.`priv` & 3 = 3
                LEFT JOIN `stats` s ON s.`id` = u.`id` AND s.`mode` = :mode
                GROUP BY c.`id`, c.`name`, c.`tag`
            ), ranking AS (
                SELECT t.*, ROW_NUMBER() OVER (ORDER BY t.`%s` DESC, t.`pp` DESC, t.`id`) AS position FROM totals t
            )
            SELECT * FROM ranking
            """;

    /** Converted, because MySQL refuses to compare the utf8mb3 columns with an emoji. */
    private static final String MATCHES = "(:q = '' OR LOCATE(:q, CONVERT(`name` USING utf8mb4)) > 0"
            + " OR LOCATE(:q, CONVERT(`tag` USING utf8mb4)) > 0)";

    private static final String CREATED_AT = "TIMESTAMPDIFF(SECOND, '1970-01-01', c.`created_at`)";

    private ClanRepository() {
    }

    /** The column behind a sort parameter. Only these four ever reach the statement. */
    public static String sortColumn(String sort) {
        return switch (sort == null ? "" : sort.toLowerCase()) {
            case "score" -> "rscore";
            case "plays" -> "plays";
            case "members" -> "members";
            default -> "pp";
        };
    }

    /** One page of the ranking. The rank is always the one in the whole ranking, also with a search text. */
    public static List<Map<String, Object>> ranking(int mode, String sort, String search, int offset, int limit) {
        List<Map<String, Object>> rows = new ArrayList<>();

        for (SqlRow row : DB.sqlQuery(RANKING.formatted(sortColumn(sort))
                + " WHERE " + MATCHES + " ORDER BY position LIMIT :limit OFFSET :offset")
                .setParameter("mode", mode)
                .setParameter("q", search)
                .setParameter("limit", limit)
                .setParameter("offset", offset)
                .findList()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("rank", row.getInteger("position"));
            map.put("id", row.getInteger("id"));
            map.put("name", row.getString("name"));
            map.put("tag", row.getString("tag"));
            map.putAll(totals(row));
            rows.add(map);
        }

        return rows;
    }

    public static long count(String search) {
        return DB.sqlQuery("SELECT COUNT(*) AS total FROM `clans` c WHERE " + MATCHES
                + " AND EXISTS (SELECT 1 FROM `users` u WHERE u.`clan_id` = c.`id` AND u.`priv` & 3 = 3)")
                .setParameter("q", search)
                .findOne()
                .getLong("total");
    }

    /** The totals of one clan in a mode, or {@code null} for an unknown clan. */
    public static Map<String, Object> stats(int clanId, int mode) {
        SqlRow row = DB.sqlQuery(RANKING.formatted(sortColumn(null)) + " WHERE `id` = :clan")
                .setParameter("mode", mode)
                .setParameter("clan", clanId)
                .findOne();
        if (row == null) {
            return null;
        }

        Map<String, Object> map = new LinkedHashMap<>();
        // Without pp a clan is unranked, like a player.
        map.put("rank", row.getLong("pp") > 0 ? row.getInteger("position") : null);
        map.putAll(totals(row));
        return map;
    }

    private static Map<String, Object> totals(SqlRow row) {
        int members = row.getInteger("members");
        long pp = row.getLong("pp");

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("members", members);
        map.put("pp", pp);
        map.put("avg_pp", Math.round((double) pp / members));
        map.put("plays", row.getLong("plays"));
        map.put("rscore", row.getLong("rscore"));
        map.put("acc", row.getDouble("acc"));
        return map;
    }

    /** The clan itself, or {@code null}. The owner is null while that account is restricted. */
    public static Map<String, Object> clan(int clanId) {
        SqlRow row = DB.sqlQuery("SELECT c.`id`, c.`name`, c.`tag`, c.`description`, c.`open`, c.`flag`, " + CREATED_AT
                + " AS created_at, u.`id` AS owner_id, u.`name` AS owner_name, u.`country` AS owner_country"
                + " FROM `clans` c LEFT JOIN `users` u ON u.`id` = c.`owner` AND u.`priv` & 3 = 3 WHERE c.`id` = :clan")
                .setParameter("clan", clanId)
                .findOne();
        if (row == null) {
            return null;
        }

        Map<String, Object> owner = null;
        if (row.getInteger("owner_id") != null) {
            owner = new LinkedHashMap<>();
            owner.put("id", row.getInteger("owner_id"));
            owner.put("name", row.getString("owner_name"));
            owner.put("country", row.getString("owner_country"));
        }

        Map<String, Object> map = publicClan(row);
        map.put("description", row.getString("description"));
        map.put("open", row.getBoolean("open"));
        map.put("flag", row.getString("flag"));
        map.put("created_at", row.getLong("created_at"));
        map.put("owner", owner);
        return map;
    }

    /** Owner, officers, members, and inside of each the strongest first. */
    public static List<Map<String, Object>> members(int clanId, int mode) {
        List<Map<String, Object>> members = new ArrayList<>();

        // + 0: the driver reads a tinyint(1) as a boolean otherwise.
        for (SqlRow row : DB.sqlQuery("SELECT u.`id`, u.`name`, u.`country`, u.`clan_priv` + 0 AS role, u.`latest_activity`,"
                + " COALESCE(s.`pp`, 0) AS pp, COALESCE(s.`plays`, 0) AS plays, CAST(COALESCE(s.`acc`, 0) AS DECIMAL(6, 3)) AS acc"
                + " FROM `users` u LEFT JOIN `stats` s ON s.`id` = u.`id` AND s.`mode` = :mode"
                + " WHERE u.`clan_id` = :clan AND u.`priv` & 3 = 3 ORDER BY role DESC, pp DESC, u.`id`")
                .setParameter("mode", mode)
                .setParameter("clan", clanId)
                .findList()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", row.getInteger("id"));
            map.put("name", row.getString("name"));
            map.put("country", row.getString("country"));
            map.put("role", roleName(row.getInteger("role")));
            map.put("pp", row.getLong("pp"));
            map.put("plays", row.getLong("plays"));
            map.put("acc", row.getDouble("acc"));
            map.put("latest_activity", row.getInteger("latest_activity"));
            members.add(map);
        }

        return members;
    }

    public static String roleName(int clanPriv) {
        return switch (clanPriv) {
            case 3 -> "owner";
            case 2 -> "officer";
            default -> "member";
        };
    }

    /** Players who want to join, oldest request first. */
    public static List<Map<String, Object>> requests(int clanId) {
        List<Map<String, Object>> requests = new ArrayList<>();

        for (SqlRow row : DB.sqlQuery("SELECT u.`id`, u.`name`, u.`country`, r.`created_at` FROM `clan_requests` r"
                + " JOIN `users` u ON u.`id` = r.`user_id` AND u.`priv` & 3 = 3"
                + " WHERE r.`clan_id` = :clan ORDER BY r.`created_at`, u.`id`")
                .setParameter("clan", clanId)
                .findList()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", row.getInteger("id"));
            map.put("name", row.getString("name"));
            map.put("country", row.getString("country"));
            map.put("created_at", row.getInteger("created_at"));
            requests.add(map);
        }

        return requests;
    }

    /** The clans a player asked to join. */
    public static List<Integer> pending(int userId) {
        return DB.sqlQuery("SELECT `clan_id` FROM `clan_requests` WHERE `user_id` = :user ORDER BY `created_at`, `clan_id`")
                .setParameter("user", userId)
                .mapToScalar(Integer.class)
                .findList();
    }

    /** The clan of each of these accounts that has one, by user id, in one query for a whole page. */
    public static Map<Integer, Map<String, Object>> clansOfUsers(Collection<Integer> userIds) {
        Map<Integer, Map<String, Object>> clans = new HashMap<>();
        if (userIds.isEmpty()) {
            return clans;
        }

        for (SqlRow row : DB.sqlQuery("SELECT u.`id` AS user_id, c.`id`, c.`name`, c.`tag` FROM `users` u"
                + " JOIN `clans` c ON c.`id` = u.`clan_id` WHERE u.`id` IN (:users)")
                .setParameter("users", userIds)
                .findList()) {
            clans.put(row.getInteger("user_id"), publicClan(row));
        }

        return clans;
    }

    private static Map<String, Object> publicClan(SqlRow row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", row.getInteger("id"));
        map.put("name", row.getString("name"));
        map.put("tag", row.getString("tag"));
        return map;
    }
}
