package com.osuserverlist.bjar.plugin.api;

/** Somebody gave the right password for this account in the stable client. */
public record LoginAttempt(int userId, String name, int privileges, StableClient client) {
}
