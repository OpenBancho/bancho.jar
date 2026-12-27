package com.osuserverlist.bjar.modules.account;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RegistrationServiceTest {

    private static boolean accepted(String name) {
        return !RegistrationService.validate(name, "someone@example.com", "a-l0ng-password").containsKey("username");
    }

    @Test
    void aNameIsJudgedWithoutTheSpacesAroundIt() {
        assertFalse(accepted("   "));
        assertFalse(accepted(" q "));
        assertTrue(accepted(" ab "));
        assertTrue(accepted("a b"));
        assertFalse(accepted("a_b c"));
    }
}
