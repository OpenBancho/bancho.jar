package com.osuserverlist.bjar.handlers.api.oauth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.bjar.handlers.cho.LoginHandler;
import com.osuserverlist.bjar.modules.api.OAuthToken;

class SecondFactorTokenTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void aTokenWaitingForItsCodeIsNotUsable() {
        OAuthToken token = new OAuthToken();
        assertTrue(ApiAuth.isUsable(token));
        token.setAwaitingCode(true);
        assertFalse(ApiAuth.isUsable(token));
        assertFalse(ApiAuth.isUsable(null));
    }

    @Test
    void theMarkSurvivesBeingStored() throws Exception {
        OAuthToken token = new OAuthToken();
        token.setAwaitingCode(true);
        assertTrue(MAPPER.readValue(MAPPER.writeValueAsString(token), OAuthToken.class).isAwaitingCode());
    }

    @Test
    void sessionsFromBeforeTheUpdateStayLoggedIn() throws Exception {
        assertTrue(ApiAuth.isUsable(MAPPER.readValue("{\"userId\":7}", OAuthToken.class)));
    }

    @Test
    void aLoginWithoutAClientHashDoesNotSkipTheCode() {
        assertFalse(LoginHandler.passesTwoFactor("SECRET", null, false));
        assertFalse(LoginHandler.passesTwoFactor("SECRET", "machine", false));
        assertTrue(LoginHandler.passesTwoFactor("SECRET", "machine", true));
        assertTrue(LoginHandler.passesTwoFactor(null, null, false));
    }
}
