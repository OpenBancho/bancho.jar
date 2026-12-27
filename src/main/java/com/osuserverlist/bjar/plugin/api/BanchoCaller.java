package com.osuserverlist.bjar.plugin.api;

/** The player who sent a web request. {@code privileges} are the privilege bits of the account, fresh from the database. */
public record BanchoCaller(int id, String name, int privileges) {
}
