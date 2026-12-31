package com.osuserverlist.bjar.repos;

import java.util.List;

import io.ebean.DB;

/** The names a player had before. lazer.jar reads the table too. */
public final class UsernameHistory {

    private UsernameHistory() {
    }

    /** Call it when a name changes. Only another way to write the same name is not worth remembering. */
    public static void add(int userId, String previous, String now) {
        if (previous != null && !previous.equalsIgnoreCase(now)) {
            DB.sqlUpdate("INSERT INTO `username_history` (`user_id`, `name`) VALUES (?, ?)").setParameters(userId, previous).execute();
        }
    }

    /** Newest first, without the one they have now. */
    public static List<String> of(int userId, String now) {
        return DB.sqlQuery("SELECT `name` FROM `username_history` WHERE `user_id` = ? AND `name` <> ? GROUP BY `name` ORDER BY MAX(`id`) DESC LIMIT 20")
                .setParameters(userId, now).findList().stream().map(row -> row.getString("name")).toList();
    }
}
