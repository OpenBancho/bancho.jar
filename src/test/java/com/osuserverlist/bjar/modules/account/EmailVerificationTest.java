package com.osuserverlist.bjar.modules.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.osu.Privileges;

class EmailVerificationTest {

    @Test
    void onlyANewAccountWithoutAConfirmedAddressHasToWait() {
        UserEntity user = new UserEntity();
        assertFalse(EmailVerification.blocks(user), "accounts from before are not asked");
        user.setEmailVerified(false);
        assertTrue(EmailVerification.blocks(user));
        user.setPrivileges(Privileges.UNRESTRICTED.getValue() | Privileges.VERIFIED.getValue());
        assertFalse(EmailVerification.blocks(user), "staff can let somebody in without the mail");
    }

    @Test
    void theAnswerDoesNotShowTheWholeAddress() {
        assertEquals("p***@example.com", EmailVerification.masked("peppy@example.com"));
    }
}
