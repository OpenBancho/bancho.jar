package com.osuserverlist.bjar.handlers.api.users;

import java.util.Locale;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.account.PasswordResetService;
import com.osuserverlist.bjar.modules.account.SmtpMailer;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.util.ClientIp;
import com.osuserverlist.bjar.modules.util.RateLimiter;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * POST /api/v1/users/forgot-password — sends a 1-hour reset link via SMTP when configured.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/users/forgot-password")
@WebEngine.HttpMethod("POST")
public final class ForgotPasswordHandler implements Handler {

    private static final Logger logger = LoggerFactory.getLogger(ForgotPasswordHandler.class);

    private static final RateLimiter IP_LIMIT = new RateLimiter(5, 15 * 60_000L);
    private static final RateLimiter EMAIL_LIMIT = new RateLimiter(3, 15 * 60_000L);
    private static final long RESET_TTL_SECONDS = 3600L;

    @Override
    public void handle(@NotNull Context ctx) {
        if (!SmtpMailer.isConfigured()) {
            ctx.status(503).json(ApiPagination.error("Password reset email is not configured on this server."));
            return;
        }

        String ipKey = "ip:" + ClientIp.of(ctx);
        if (IP_LIMIT.isBlocked(ipKey)) {
            ctx.status(429).json(ApiPagination.error("Too many requests. Please try again later."));
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        String email = ApiAuth.stringField(body, "email");
        if (email == null) {
            ApiAuth.badRequest(ctx, "An email address is required.");
            return;
        }

        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        String emailKey = "email:" + normalizedEmail;
        if (EMAIL_LIMIT.isBlocked(emailKey)) {
            ctx.status(429).json(ApiPagination.error("Too many requests. Please try again later."));
            return;
        }

        IP_LIMIT.record(ipKey);
        EMAIL_LIMIT.record(emailKey);

        UserEntity user = UserRepository.findByEmail(normalizedEmail);
        if (user != null) {
            PasswordResetService.Issued issued = PasswordResetService.issue(user.getId(), 0, RESET_TTL_SECONDS);
            if (issued != null) {
                String domain = App.server != null && App.server.enviromentConfig != null
                        ? App.server.enviromentConfig.getDomain()
                        : "localhost";
                String link = "https://" + (domain == null || domain.isBlank() ? "localhost" : domain)
                        + "/reset-password?token=" + issued.getToken();
                String text = "Hello " + user.getName() + ",\n\n"
                        + "A password reset was requested for your account.\n"
                        + "Use this link within 1 hour to choose a new password:\n"
                        + link + "\n\n"
                        + "If you did not request this, you can ignore this email.";
                // A mail server can take seconds to answer. Waiting for it would also tell which addresses have an account.
                Thread.startVirtualThread(() -> {
                    if (SmtpMailer.send(user.getEmail(), "Password Reset", text) != SmtpMailer.Result.SENT) {
                        logger.warn("Could not send password reset email for user <{}>", user.getId());
                    }
                });
            }
        }

        ctx.json(ApiAuth.success());
    }
}
