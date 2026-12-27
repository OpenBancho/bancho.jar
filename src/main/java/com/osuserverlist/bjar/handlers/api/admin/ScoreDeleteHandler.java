package com.osuserverlist.bjar.handlers.api.admin;

import java.nio.file.Files;
import java.util.Map;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.database.ScoreEntity;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.LogRepository;
import com.osuserverlist.bjar.repos.ScoreRepository;

import io.ebean.DB;
import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * POST /api/v1/admin/score/delete — deletes a single score, promotes the next-best pass if it was a PB,
 * recalculates user PP/accuracy/rank, removes the replay file, and logs to staff_logs.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/score/delete")
@WebEngine.HttpMethod("POST")
public final class ScoreDeleteHandler implements Handler {

    private static final Logger logger = LoggerFactory.getLogger(ScoreDeleteHandler.class);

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

        ScoreEntity score = DB.find(ScoreEntity.class)
                .fetch("user")
                .where()
                .idEq(scoreId)
                .findOne();
        if (score == null) {
            ApiAuth.notFound(ctx, "Score not found.");
            return;
        }

        UserEntity user = score.getUser();
        int userId = user.getId();
        int mode = score.getMode();
        String md5 = score.getMapMd5();
        boolean wasPb = score.getStatus() != null && score.getStatus() == 2;

        ScoreRepository.delete(score);

        try {
            Files.deleteIfExists(App.replaysDir().resolve(scoreId + ".osr"));
        } catch (Exception e) {
            logger.warn("Could not delete replay file for score {}: {}", scoreId, e.getMessage());
        }

        Long promotedId = null;
        if (wasPb) {
            String orderBy = mode >= 4 ? "pp desc, score desc" : "score desc";
            ScoreEntity nextBest = DB.find(ScoreEntity.class)
                    .where()
                    .eq("user.id", userId)
                    .eq("mapMd5", md5)
                    .eq("mode", mode)
                    .eq("status", 1)
                    .orderBy(orderBy)
                    .setMaxRows(1)
                    .findOne();
            if (nextBest != null) {
                ScoreRepository.updateStatus(nextBest.getId(), 2);
                promotedId = nextBest.getId();
            }
        }

        PlayerRecalcHandler.recalcUserMode(user, mode);

        try {
            LogRepository.write(session.getUserId(), userId, "score_delete",
                    "Deleted score #" + scoreId + " (mode " + mode + ", map " + md5 + ")"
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
