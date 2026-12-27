package com.osuserverlist.bjar.repos;

import java.util.List;
import java.util.Locale;

import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.multiplayer.Pick;

import io.ebean.DB;
import io.ebean.DuplicateKeyException;
import io.ebean.SqlRow;

/** The map pools of tournaments. A pool is secret until it is released, so nobody can practise it too early. */
public final class PoolRepository {

    public static final int LONGEST_NAME = 50;
    public static final int LONGEST_DESCRIPTION = 500;

    private static final String SELECT = "SELECT p.*, u.name AS creator, (SELECT COUNT(*) FROM tourney_pool_maps m WHERE m.pool_id = p.id) AS maps"
            + " FROM tourney_pools p LEFT JOIN users u ON u.id = p.created_by";

    /** @param released whether everybody may see it */
    public record Pool(int id, String name, String description, boolean released, int createdBy, String creator, long createdAt, int maps) {
    }

    /** A beatmap of a pool. */
    public record Entry(Pick pick, int mapId) {
    }

    private PoolRepository() {
    }

    /** Whether somebody may make pools and see the secret ones. */
    public static boolean mayManage(int privileges) {
        return Privileges.hasAny(privileges, Privileges.TOURNEY_MANAGER, Privileges.ADMINISTRATOR, Privileges.DEVELOPER);
    }

    private static Pool pool(SqlRow row) {
        return row == null ? null : new Pool(row.getInteger("id"), row.getString("name"), row.getString("description"), row.getBoolean("released"),
                row.getInteger("created_by"), row.getString("creator"), row.getTimestamp("created_at").getTime() / 1000, row.getInteger("maps"));
    }

    public static List<Pool> all(boolean secretToo) {
        return DB.sqlQuery(SELECT + (secretToo ? "" : " WHERE p.released = 1") + " ORDER BY p.id DESC").findList().stream().map(PoolRepository::pool).toList();
    }

    public static Pool find(int id) {
        return pool(DB.sqlQuery(SELECT + " WHERE p.id = :id").setParameter("id", id).findOne());
    }

    public static Pool find(String name) {
        return pool(DB.sqlQuery(SELECT + " WHERE LOWER(p.name) = :name ORDER BY p.id LIMIT 1")
                .setParameter("name", name.strip().toLowerCase(Locale.ROOT)).findOne());
    }

    /** In the order they are played. */
    public static List<Entry> maps(int poolId) {
        return DB.sqlQuery("SELECT map_id, mods, slot, pick FROM tourney_pool_maps WHERE pool_id = :pool").setParameter("pool", poolId).findList().stream()
                .map(row -> {
                    Pick pick = Pick.parse(row.getString("pick"));
                    return new Entry(pick != null ? pick : Pick.of(row.getInteger("mods"), row.getInteger("slot")), row.getInteger("map_id"));
                })
                .sorted((a, b) -> Pick.SORTING.compare(a.pick, b.pick)).toList();
    }

    public static Entry map(int poolId, Pick pick) {
        return maps(poolId).stream().filter(entry -> entry.pick.toString().equals(pick.toString())).findFirst().orElse(null);
    }

    /** @return why a name cannot be used, or null */
    public static String nameProblem(String name, int exceptId) {
        if (name.length() < 2 || name.length() > LONGEST_NAME || name.chars().anyMatch(Character::isISOControl)) {
            return "The name of a pool has 2 to " + LONGEST_NAME + " characters.";
        }
        Pool same = find(name);
        return same != null && same.id != exceptId ? "There is already a pool with this name." : null;
    }

    public static int create(int userId, String name, String description) {
        return ((Number) DB.sqlUpdate("INSERT INTO tourney_pools (name, description, released, created_at, created_by) VALUES (:name, :description, 0, NOW(), :user)")
                .setGetGeneratedKeys(true).setParameter("name", name).setParameter("description", description).setParameter("user", userId)
                .executeGetKey()).intValue();
    }

    public static void update(int id, String name, String description) {
        DB.sqlUpdate("UPDATE tourney_pools SET name = :name, description = :description WHERE id = :id")
                .setParameter("name", name).setParameter("description", description).setParameter("id", id).execute();
    }

    public static void release(int id, boolean released) {
        DB.sqlUpdate("UPDATE tourney_pools SET released = :released WHERE id = :id").setParameter("released", released).setParameter("id", id).execute();
    }

    public static void delete(int id) {
        DB.sqlUpdate("DELETE FROM tourney_pool_maps WHERE pool_id = :id").setParameter("id", id).execute();
        DB.sqlUpdate("DELETE FROM tourney_pools WHERE id = :id").setParameter("id", id).execute();
    }

    /** @return why it was not added, or null */
    public static String add(int poolId, Pick pick, int mapId) {
        for (Entry entry : maps(poolId)) {
            if (entry.pick.toString().equals(pick.toString())) {
                return pick + " is taken already. Remove it first.";
            }
            if (entry.mapId == mapId) {
                return "This beatmap is in the pool already, as " + entry.pick + ".";
            }
        }
        try {
            DB.sqlUpdate("INSERT INTO tourney_pool_maps (map_id, pool_id, mods, slot, pick) VALUES (:map, :pool, :mods, :slot, :pick)")
                    .setParameter("map", mapId).setParameter("pool", poolId).setParameter("mods", pick.mods()).setParameter("slot", pick.number())
                    .setParameter("pick", pick.toString()).execute();
            return null;
        } catch (DuplicateKeyException e) {
            return "Somebody else has just added this beatmap.";
        }
    }

    public static boolean remove(int poolId, Pick pick) {
        Entry entry = map(poolId, pick);
        return entry != null && DB.sqlUpdate("DELETE FROM tourney_pool_maps WHERE pool_id = :pool AND map_id = :map")
                .setParameter("pool", poolId).setParameter("map", entry.mapId).execute() > 0;
    }
}
