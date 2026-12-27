package com.osuserverlist.bjar.plugin.api;

/** Looks at a score of the stable client before it is stored. The player waits for the answer, so it has to be quick. */
@FunctionalInterface
public interface ScoreCheck {

    /** @return null to store the score, otherwise the reason for the server log; the score is then dropped */
    String refusal(ScoreSubmission score);
}
