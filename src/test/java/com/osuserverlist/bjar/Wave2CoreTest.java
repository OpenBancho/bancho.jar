package com.osuserverlist.bjar;

import com.osuserverlist.bjar.handlers.api.me.AppealHandler;
import com.osuserverlist.bjar.handlers.api.me.IrcTokenHandler;
import com.osuserverlist.bjar.modules.account.BackupCodeService;
import com.osuserverlist.bjar.modules.account.SmtpMailer;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Wave2CoreTest {

    @Test
    void backupCodeServiceGeneratesNormalizesAndHashesCodes() {
        List<String> codes = BackupCodeService.generateRawCodes();
        assertEquals(BackupCodeService.CODE_COUNT, codes.size());
        assertEquals(codes.size(), new HashSet<>(codes).size());
        for (String code : codes) {
            assertEquals(BackupCodeService.CODE_LENGTH, code.length());
        }

        assertEquals("ABCD2345", BackupCodeService.normalize(" abcd-2345 "));
        String h1 = BackupCodeService.hash("abcd-2345");
        String h2 = BackupCodeService.hash("ABCD2345");
        assertEquals(64, h1.length());
        assertEquals(h1, h2);
        assertNotEquals(h1, BackupCodeService.hash("ABCD2346"));
    }

    @Test
    void smtpMailerDisablesWhenHostBlankAndSanitizesHeaders() {
        String prev = System.getProperty("SMTP_HOST");
        try {
            System.setProperty("SMTP_HOST", "");
            assertFalse(SmtpMailer.isConfigured());
            assertEquals(SmtpMailer.Result.UNAVAILABLE, SmtpMailer.send("a@b.com", "Test", "Body"));
        } finally {
            if (prev == null) {
                System.clearProperty("SMTP_HOST");
            } else {
                System.setProperty("SMTP_HOST", prev);
            }
        }

        assertEquals("Hello World Bcc: evil@x.com",
                SmtpMailer.sanitizeHeader("Hello\r\nWorld\nBcc: evil@x.com\r"));
        assertEquals("", SmtpMailer.sanitizeHeader(null));
    }

    @Test
    void appealHandlerValidatesReasonLength() {
        assertNull(AppealHandler.validateReason(null));
        assertNull(AppealHandler.validateReason(""));
        assertNull(AppealHandler.validateReason("short reason"));
        assertEquals("a".repeat(20), AppealHandler.validateReason("  " + "a".repeat(20) + "  "));
        assertEquals("b".repeat(2000), AppealHandler.validateReason("b".repeat(2000)));
        assertNull(AppealHandler.validateReason("b".repeat(2001)));
    }

    @Test
    void ircTokenHandlerHashesAndMatchesConstantTime() {
        String t1 = IrcTokenHandler.generateToken();
        String t2 = IrcTokenHandler.generateToken();
        assertNotNull(t1);
        assertTrue(t1.length() >= 40);
        assertNotEquals(t1, t2);

        String hash = IrcTokenHandler.hashToken(t1);
        assertEquals(64, hash.length());
        assertTrue(IrcTokenHandler.matchesToken(t1, hash));
        assertTrue(IrcTokenHandler.matchesToken(t1, hash.toUpperCase()));
        assertFalse(IrcTokenHandler.matchesToken(t2, hash));
        assertFalse(IrcTokenHandler.matchesToken("", hash));
        assertFalse(IrcTokenHandler.matchesToken(t1, null));
    }
}
