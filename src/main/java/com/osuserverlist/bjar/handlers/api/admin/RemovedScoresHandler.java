package com.osuserverlist.bjar.handlers.api.admin;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.admin.ScoreRemovals;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * GET /api/v1/admin/removed-scores: what can still be undone. With a user_id the wipes and deleted scores of that player, for
 * moderators; without one the wipes of all players, for administrators.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/removed-scores")
@WebEngine.HttpMethod("GET")
public final class RemovedScoresHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null) {
            return;
        }

        int userId = Math.max(0, ApiPagination.intParam(ctx, "user_id", 0));
        if (!(userId > 0 ? ApiAuth.requireModeration(ctx, session) : ApiAuth.requireAdmin(ctx, session))) {
            return;
        }

        int offset = ApiPagination.offset(ctx);
        int limit = ApiPagination.limit(ctx);
        Map<String, Object> response = ApiAuth.success();
        response.put("removals", ScoreRemovals.list(userId, offset, limit));
        response.put("count", ScoreRemovals.count(userId));
        response.put("restore_days", App.server.config.getScoreRestoreDays());
        ctx.json(response);
    }
}
