package com.osuserverlist.bjar.handlers.api.me;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.handlers.osu.social.OsuReportHandler;
import com.osuserverlist.bjar.models.api.ApiVisibility;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.util.RateLimiter;
import com.osuserverlist.bjar.repos.LogRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * POST /api/v1/me/report — submit a player report from the web frontend.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/me/report")
@WebEngine.HttpMethod("POST")
public final class ReportHandler implements Handler {

    private static final Logger logger = LoggerFactory.getLogger(ReportHandler.class);

    public static final int MIN_REASON_LENGTH = 3;
    public static final int MAX_REASON_LENGTH = 512;

    private static final RateLimiter RATE_LIMIT = new RateLimiter(5, 15 * 60_000L);

    /** Returns the trimmed reason, or {@code null} when missing or outside [3, 512] chars. */
    public static String validateReason(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            return null;
        }
        return trimmed;
    }

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireProfile(ctx, token)) {
            return;
        }

        String rateKey = "report:" + token.getUserId();
        if (RATE_LIMIT.isBlocked(rateKey)) {
            ctx.status(429).json(com.osuserverlist.bjar.models.api.ApiPagination.error(
                    "Too many reports submitted. Please try again later."));
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        int targetId = ApiAuth.intField(body, "id");
        if (targetId == Integer.MIN_VALUE) {
            ApiAuth.badRequest(ctx, "An id is required.");
            return;
        }

        if (targetId == token.getUserId()) {
            ApiAuth.badRequest(ctx, "You cannot report yourself.");
            return;
        }

        String reason = validateReason(ApiAuth.stringField(body, "reason"));
        if (reason == null) {
            ApiAuth.badRequest(ctx, "Reason must be between 3 and 512 characters.");
            return;
        }

        UserEntity reporter = UserRepository.findById(token.getUserId());
        if (reporter == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        UserEntity target = UserRepository.findById(targetId);
        if (target == null || !ApiVisibility.isPublic(target)) {
            ApiAuth.notFound(ctx, "Player not found.");
            return;
        }

        RATE_LIMIT.record(rateKey);

        try {
            LogRepository.write(reporter.getId(), target.getId(), OsuReportHandler.LOG_ACTION, reason);
        } catch (Exception e) {
            logger.error("Failed to store web report from {} against {}",
                    reporter.getName(), target.getName(), e);
        }

        logger.info("{} reported {}: {}", reporter.getName(), target.getName(), reason);
        OsuReportHandler.notifyStaff(reporter.getName(), target.getName(), reason);

        ctx.json(ApiAuth.success());
    }
}
