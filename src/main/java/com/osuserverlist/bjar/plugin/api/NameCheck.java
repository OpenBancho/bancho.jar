package com.osuserverlist.bjar.plugin.api;

/** Decides whether a player may take a name. If it throws, the name is fine. */
@FunctionalInterface
public interface NameCheck {

    /** @return null when the name is fine, otherwise the reason, which the player reads */
    String refusal(String name);
}
