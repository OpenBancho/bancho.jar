package com.osuserverlist.bjar.plugin.api;

/** A player has logged in with the stable client. */
public record LoginEvent(BanchoPlayer player, StableClient client) {
}
