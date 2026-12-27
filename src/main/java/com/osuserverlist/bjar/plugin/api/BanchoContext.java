package com.osuserverlist.bjar.plugin.api;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Properties;

import org.slf4j.Logger;

import io.javalin.http.Context;

/** What the server lends to a plugin. */
public interface BanchoContext {

    /** The id from {@code Plugin-Id} in the jar manifest. */
    String pluginId();

    Logger logger();

    /** Whether another plugin is installed and switched on, so two that do the same can keep out of each other's way. */
    boolean running(String pluginId);

    /** A value of the server's environment or {@code .env} file. */
    String env(String key, String fallback);

    /** {@code <plugins>/data/<id>}, created on demand and shared with the plugin's parts on the other servers. */
    Path dataDir();

    /** {@code settings.properties} from {@link #dataDir()}, read again on every call; empty when there is no such file. */
    Properties settings();

    /**
     * An internal object of the server, such as {@code com.osuserverlist.bjar.Server}. Internals are not part of the plugin
     * API and can change with any release.
     *
     * @throws IllegalArgumentException when the server does not offer that type
     */
    <T> T service(Class<T> type);

    /**
     * Who is behind the request of a route, or null without a valid login of an unrestricted, verified account. Writes no
     * answer; refusing is up to the route.
     */
    BanchoCaller caller(Context request);

    /**
     * Gives an account supporter time: added to what is left when it is a supporter already, from now on otherwise. The
     * staff log shows it as an action of the server.
     *
     * @param days at least 1
     * @param reason shown in the staff log, for example a payment id
     * @return the new end
     * @throws IllegalArgumentException when there is no such account or {@code days} is below 1
     */
    Instant grantSupporter(int userId, int days, String reason);

    /**
     * Restricts an account until staff lift it, whether the player is online or not. The staff log shows it as an action of
     * the server.
     *
     * @param reason shown to the player and in the staff log
     * @return false when there is no such account
     */
    boolean restrict(int userId, String reason);

    /**
     * Writes a note about an account into the staff log. The player does not see it.
     *
     * @return false when there is no such account
     */
    boolean note(int userId, String text);
}
