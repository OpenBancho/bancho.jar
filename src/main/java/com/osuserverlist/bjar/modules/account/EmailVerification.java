package com.osuserverlist.bjar.modules.account;

import java.security.SecureRandom;
import java.util.Base64;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.datastore.Redis;
import com.osuserverlist.bjar.modules.util.RateLimiter;
import com.osuserverlist.bjar.repos.UserRepository;

import io.ebean.DB;
import redis.clients.jedis.params.SetParams;

/**
 * New accounts confirm their address before the game lets them in. Only where a mail server is set up ({@link MailSettings}) and works;
 * otherwise the first login in the game verifies an account by itself. Accounts from before keep working.
 */
public final class EmailVerification {

    private static final Logger logger = LoggerFactory.getLogger("EmailVerification");
    private static final String PREFIX = "bjar:verify-email:";
    private static final long TTL_SECONDS = 24L * 3600L;
    private static final RateLimiter MAILS = new RateLimiter(1, 10 * 60_000L);
    private static final SecureRandom RANDOM = new SecureRandom();

    private EmailVerification() {
    }

    /** Called once for a new account. */
    public static void start(UserEntity user) {
        if (!SmtpMailer.isConfigured() || Privileges.has(user.getPrivileges(), Privileges.VERIFIED)) {
            return;
        }
        user.setEmailVerified(false);
        UserRepository.save(user);
        sendLink(user);
    }

    /** Whether this account may not play yet. Staff can let it in by giving it the verified privilege. */
    public static boolean blocks(UserEntity user) {
        return !user.getEmailVerified() && !Privileges.has(user.getPrivileges(), Privileges.VERIFIED);
    }

    /** What a blocked player reads. */
    public static String message(UserEntity user) {
        return "Confirm your email address first. The link is in the mail to " + masked(user.getEmail()) + ".";
    }

    static String masked(String email) {
        return email.charAt(0) + "***" + email.substring(email.lastIndexOf('@'));
    }

    /** Sends a link, at most every ten minutes. Every login of a blocked account asks for one, so a lost mail is no dead end. */
    public static void sendLink(UserEntity user) {
        String key = "user:" + user.getId();
        if (MAILS.isBlocked(key)) {
            return;
        }
        MAILS.record(key);
        // A mail server can take seconds to answer.
        Thread.startVirtualThread(() -> {
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            try {
                Redis.getClient().set(PREFIX + token, String.valueOf(user.getId()), SetParams.setParams().ex(TTL_SECONDS));
            } catch (Exception e) {
                logger.error("No verification link for user <{}>", user.getId(), e);
                return;
            }
            String text = "Hello " + user.getName() + ",\n\n"
                    + "Open this link within 24 hours to confirm your email address:\n"
                    + "https://" + App.server.enviromentConfig.getDomain() + "/verify-email?token=" + token + "\n\n"
                    + "After that you can log in to the game.\n"
                    + "If you did not create an account, you can ignore this email.";
            if (SmtpMailer.send(user.getEmail(), "Confirm your email address", text) == SmtpMailer.Result.UNAVAILABLE) {
                // A broken mail server must not keep new players out.
                DB.sqlUpdate("UPDATE `users` SET `email_verified` = 1 WHERE `id` = :id").setParameter("id", user.getId()).execute();
                logger.warn("User <{}> may play without a confirmed address, because no mail could be sent", user.getId());
            }
        });
    }

    /** Spends a link. @return false when it is unknown, used or too old */
    public static boolean confirm(String token) {
        String id = Redis.getClient().getDel(PREFIX + token);
        UserEntity user = id == null ? null : UserRepository.findById(Integer.parseInt(id));
        if (user == null) {
            return false;
        }
        user.setEmailVerified(true);
        UserRepository.save(user);
        logger.info("User <{}> confirmed their email address", user.getId());
        return true;
    }
}
