package com.osuserverlist.bjar.modules.chat;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.util.RateLimiter;

/** Silences players who flood the chat, whether from the game or over IRC. */
public final class ChatSpam {

    private static final RateLimiter MESSAGES = new RateLimiter(10, 5_000L);
    private static final int SILENCE_SECONDS = 300;

    private ChatSpam() {
    }

    /** Counts a message. @return true when it must not be sent; its writer is silenced by then */
    public static boolean stops(Player player) {
        if (!isSpam(player.getId(), player.getServerPrivileges())) {
            return false;
        }
        AdminActions.silence(App.server.botPlayer.getId(), player.getId(), SILENCE_SECONDS, "Too many messages at once.");
        MESSAGES.reset("user:" + player.getId());
        return true;
    }

    static boolean isSpam(int userId, int privileges) {
        if (Privileges.hasAny(privileges, Privileges.MODERATOR, Privileges.ADMINISTRATOR, Privileges.DEVELOPER)) {
            return false;
        }
        String key = "user:" + userId;
        if (MESSAGES.isBlocked(key)) {
            return true;
        }
        MESSAGES.record(key);
        return false;
    }
}
