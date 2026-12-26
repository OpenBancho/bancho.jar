package com.osuserverlist.bjar.plugin.api;

/** A player who is online. */
public interface BanchoPlayer {

    int id();

    String name();

    /** The privilege bits of the account. */
    int privileges();

    /** Shows a notification inside the game. */
    void notify(String message);

    /** Sends a private message from the server's bot. */
    void message(String text);

    /** Restricts the player for this session and disconnects them. The account is unrestricted again after the next login. */
    void restrict();

    void disconnect();
}
