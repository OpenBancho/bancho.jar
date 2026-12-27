package com.osuserverlist.bjar.handlers.api.me;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.util.RateLimiter;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.repos.MapRequestRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * POST /api/v1/me/request_rank — submit a beatmap rank request from the website.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/me/request_rank")
@WebEngine.HttpMethod("POST")
public final class RequestRankHandler implements Handler {

    private static final RateLimiter RATE_LIMIT = new RateLimiter(3, 60 * 60_000L);

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireProfile(ctx, token)) {
            return;
        }

        String rateKey = "rank_req:" + token.getUserId();
        if (RATE_LIMIT.isBlocked(rateKey)) {
            ctx.status(429).json(ApiPagination.error("Rate limit reached. You can request up to 3 maps per hour."));
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        int mapId = ApiAuth.intField(body, "map_id");
        if (mapId == Integer.MIN_VALUE || mapId <= 0) {
            ApiAuth.badRequest(ctx, "A valid numeric map_id is required.");
            return;
        }

        BeatmapEntity beatmap = BeatmapRepository.findById(mapId);
        if (beatmap == null && App.server != null && App.server.osuAPIHandler != null) {
            beatmap = App.server.osuAPIHandler.getBeatmapById(mapId);
        }
        if (beatmap == null) {
            ApiAuth.notFound(ctx, "Beatmap not found.");
            return;
        }

        int status = beatmap.getStatus() == null ? 0 : beatmap.getStatus();
        if (status == 1 || status == 2 || status == 4) {
            ApiAuth.badRequest(ctx, "This beatmap is already ranked, approved, or loved.");
            return;
        }

        if (MapRequestRepository.hasActiveRequest(mapId)) {
            ApiAuth.badRequest(ctx, "This beatmap already has an active rank request.");
            return;
        }

        RATE_LIMIT.record(rateKey);
        MapRequestRepository.create(mapId, token.getUserId());
        ctx.json(ApiAuth.success());
    }
}
