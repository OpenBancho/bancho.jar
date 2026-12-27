package com.osuserverlist.bjar.handlers.api.admin;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.modules.admin.ScoreRemovals;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.LogRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/** POST /api/v1/admin/removed-scores/restore: undoes a wipe or the deletion of a score. Takes the right that doing it took. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/removed-scores/restore")
@WebEngine.HttpMethod("POST")
public final class RemovedScoresRestoreHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireStaff(ctx, session)) {
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        int id = ApiAuth.intField(body, "id");
        String kind = id > 0 ? ScoreRemovals.kind(id) : null;
        if (kind == null) {
            ApiAuth.notFound(ctx, "This was restored already, or it is too old.");
            return;
        }

        if (!(kind.equals(ScoreRemovals.WIPE) ? ApiAuth.requireAdmin(ctx, session) : ApiAuth.requireModeration(ctx, session))) {
            return;
        }

        ScoreRemovals.Restored restored = ScoreRemovals.restore(session.getUserId(), id);
        if (restored == null) {
            ApiAuth.notFound(ctx, "This was restored already, or it is too old.");
            return;
        }

        LogRepository.write(session.getUserId(), restored.userId(), "score_restore",
                (kind.equals(ScoreRemovals.WIPE) ? "Undid a wipe: " : "Undid a deletion: ") + restored.scores()
                        + " score(s) in mode " + restored.mode() + ".");

        Map<String, Object> response = ApiAuth.success();
        response.put("scores", restored.scores());
        ctx.json(response);
    }
}
