package com.osuserverlist.bjar.modules.chat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.osu.Privileges;

class ChatSpamTest {

    @Test
    void theEleventhMessageInARowIsSpam() {
        for (int i = 0; i < 10; i++) assertFalse(ChatSpam.isSpam(501, 1));
        assertTrue(ChatSpam.isSpam(501, 1));
        assertFalse(ChatSpam.isSpam(502, 1), "others keep talking");
    }

    @Test
    void staffIsNotLimited() {
        for (int i = 0; i < 50; i++) assertFalse(ChatSpam.isSpam(503, Privileges.MODERATOR.getValue()));
    }
}
