package com.osuserverlist.bjar.handlers.api.admin;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.LogRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * POST /api/v1/admin/player/recalc — recalculates weighted PP, accuracy, and Redis rank across modes 0..8.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/player/recalc")
@WebEngine.HttpMethod("POST")
public final class PlayerRecalcHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireModeration(ctx, session)) {
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        int userId = ApiAuth.intField(body, "id");
        if (userId == Integer.MIN_VALUE || userId <= 0) {
            ApiAuth.badRequest(ctx, "A valid numeric id is required.");
            return;
        }

        UserEntity user = UserRepository.findById(userId);
        if (user == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        int updated = 0;
        for (int mode = 0; mode < AdminActions.MODE_COUNT; mode++) {
            if (AdminActions.recalculate(user, mode)) {
                updated++;
            }
        }

        try {
            LogRepository.write(session.getUserId(), userId, "recalc",
                    "Recalculated stats across " + updated + " mode(s).");
        } catch (Exception ignored) {
        }

        Map<String, Object> response = ApiAuth.success();
        response.put("modes_updated", updated);
        ctx.json(response);
    }
}
