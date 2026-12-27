package com.osuserverlist.bjar.plugin.api;

/** Decides whether an IP address may be used here. If it throws, the address is fine. */
@FunctionalInterface
public interface AddressCheck {

    /** @return null when the address is fine, otherwise the reason, which the player reads */
    String refusal(String ip);
}
