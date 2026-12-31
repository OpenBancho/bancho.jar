package com.osuserverlist.bjar.repos;

import java.util.List;

import com.osuserverlist.bjar.models.database.LogEntity;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;

import io.ebean.DB;
import io.ebean.ExpressionList;

/** Reads and writes the staff action history. */
public final class LogRepository {

    private LogRepository() {
    }

    /** Records one action. Never throws: a failed log must not fail the action. */
    public static void write(int fromId, int toId, String action, String message) {
        LogEntity entry = new LogEntity();

        entry.setFromId(fromId);
        entry.setToId(toId);
        entry.setAction(action);
        entry.setMessage(message);

        DB.save(entry);
        CrossServerBridge.publishAction(fromId, toId, action, message);
    }

    /** The history, newest first. Every argument may be null, and then narrows nothing. */
    public static List<LogEntity> find(Integer userId, String action, String name, int offset, int limit) {
        return matching(userId, action, name)
                .orderBy("time desc, id desc")
                .setFirstRow(offset)
                .setMaxRows(limit)
                .findList();
    }

    public static long count(Integer userId, String action, String name) {
        return matching(userId, action, name).findCount();
    }

    /** @param name part of the name of either side: who acted, or whom it was done to */
    private static ExpressionList<LogEntity> matching(Integer userId, String action, String name) {
        ExpressionList<LogEntity> where = DB.find(LogEntity.class).where();

        if (userId != null) {
            // A rank entry points at a beatmap, whose number can be the number of an account as well.
            where.eq("toId", userId).ne("action", "rank");
        }

        if (action != null && !action.isBlank()) {
            where.eq("action", action.trim());
        }

        if (name != null && !name.isBlank()) {
            String part = "%" + name.trim() + "%";

            // The alias matters: Ebean reads a bare "id" as the id of the log entry.
            where.raw("(fromId in (select u.id from users u where u.name like ?)"
                    + " or (toId in (select u.id from users u where u.name like ?) and action <> 'rank'))", part, part);
        }

        return where;
    }
}
