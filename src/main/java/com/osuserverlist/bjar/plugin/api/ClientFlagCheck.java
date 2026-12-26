package com.osuserverlist.bjar.plugin.api;

/** Looks at the flags the stable client sends about its own environment. */
@FunctionalInterface
public interface ClientFlagCheck {

    /** @return true when the flags were dealt with; the client is then told to stop sending them */
    boolean handled(BanchoPlayer player, int flags);
}
