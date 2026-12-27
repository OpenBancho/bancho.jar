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

/**
 * POST /api/v1/admin/score/delete — takes away a single score, promotes the next-best pass if it was a PB,
 * recalculates user PP/accuracy/rank, and logs to staff_logs. {@link RemovedScoresRestoreHandler} undoes it.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/score/delete")
@WebEngine.HttpMethod("POST")
public final class ScoreDeleteHandler implements Handler {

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

        JsonNode idNode = body.get("id");
        if (idNode == null || !idNode.canConvertToLong()) {
            ApiAuth.badRequest(ctx, "A numeric score id is required.");
            return;
        }
        long scoreId = idNode.asLong();
        String reason = ApiAuth.stringField(body, "reason");
        if (reason == null) {
            reason = "";
        }

        ScoreRemovals.Deleted deleted = ScoreRemovals.delete(session.getUserId(), scoreId, reason);
        if (deleted == null) {
            ApiAuth.notFound(ctx, "Score not found.");
            return;
        }
        Long promotedId = deleted.promotedId();

        try {
            LogRepository.write(session.getUserId(), deleted.userId(), "score_delete",
                    "Deleted score #" + scoreId + " (mode " + deleted.mode() + ", map " + deleted.mapMd5() + ")"
                            + (promotedId != null ? ", promoted #" + promotedId : "")
                            + (reason.isBlank() ? "." : ": " + reason));
        } catch (Exception ignored) {
        }

        Map<String, Object> response = ApiAuth.success();
        response.put("deleted_id", scoreId);
        response.put("promoted_id", promotedId);
        ctx.json(response);
    }
}
