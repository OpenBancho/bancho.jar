package com.osuserverlist.bjar.plugin.api;

import java.time.Duration;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import io.javalin.http.Handler;

/** Everything a plugin can add to bancho.jar. Every method returns the registry, so calls can be chained. */
public interface BanchoPluginRegistry {

    BanchoContext context();

    /**
     * Adds an HTTP endpoint on the API host. An endpoint bancho.jar already has always wins. The plugin checks the
     * caller itself.
     *
     * @param method GET, POST, PUT, PATCH or DELETE
     * @param path   for example {@code /api/v1/my-plugin/list}
     */
    BanchoPluginRegistry route(String method, String path, Handler handler);

    /**
     * Adds a chat command. A command bancho.jar already has always wins.
     *
     * @param name         with its exclamation mark, for example {@code !hello}
     * @param description  shown by {@code !help}
     * @param anyPrivilege privilege bits of which the player needs one; 0 lets everybody use it
     */
    BanchoPluginRegistry command(String name, String description, int anyPrivilege, BanchoCommand command);

    /** Runs a task again and again while the server is up, first after one interval. */
    BanchoPluginRegistry job(String name, Duration every, Runnable task);

    /** Can refuse a login. When several plugins check, the first refusal counts; a check that throws refuses nothing. */
    BanchoPluginRegistry loginCheck(LoginCheck check);

    /** Can refuse a score. When several plugins check, the first refusal counts; a check that throws refuses nothing. */
    BanchoPluginRegistry scoreCheck(ScoreCheck check);

    /**
     * Can refuse an IP address: for a login of osu!(stable) or the website, and for a new account wherever it is made.
     * lazer.jar has the same for its own logins. When several plugins check, the first refusal counts.
     */
    BanchoPluginRegistry addressCheck(AddressCheck check);

    /** Can refuse the name of a new account, or the new name of a player who changes it. Staff may give any name. */
    BanchoPluginRegistry nameCheck(NameCheck check);

    /** Called in the background after a player has logged in. */
    BanchoPluginRegistry onLogin(Consumer<LoginEvent> listener);

    /** Called in the background after a score has been stored. */
    BanchoPluginRegistry onScore(Consumer<ScoreEvent> listener);

    /** Decides what happens when the game client reports suspicious flags. */
    BanchoPluginRegistry clientFlags(ClientFlagCheck check);

    /**
     * Offers an action to staff members in the panel.
     *
     * @param anyPrivilege privilege bits of which the staff member needs one
     * @param available    asked every time, so an action can disappear while it is not configured
     */
    BanchoPluginRegistry staffAction(String action, int anyPrivilege, BooleanSupplier available);

    /**
     * Adds a sentence to the answer a staff member gets after lifting a restriction.
     *
     * @param notice gets the user id and the player's name; returns null when there is nothing to say
     */
    BanchoPluginRegistry unrestrictNotice(BiFunction<Integer, String, String> notice);
}
