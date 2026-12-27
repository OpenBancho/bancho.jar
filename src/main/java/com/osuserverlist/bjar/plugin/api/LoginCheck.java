package com.osuserverlist.bjar.plugin.api;

/** Looks at a login before it happens. The player waits for the answer, so it has to be quick. */
@FunctionalInterface
public interface LoginCheck {

    /** @return null to let the player in, otherwise the sentence the player reads instead */
    String refusal(LoginAttempt attempt);
}
