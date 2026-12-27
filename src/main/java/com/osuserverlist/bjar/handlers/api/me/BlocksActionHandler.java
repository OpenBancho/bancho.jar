package com.osuserverlist.bjar.handlers.api.me;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiVisibility;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.RelationshipRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * POST /api/v1/me/blocks — block or unblock another player.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/me/blocks")
@WebEngine.HttpMethod("POST")
public final class BlocksActionHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireProfile(ctx, token)) {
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

        String action = ApiAuth.stringField(body, "action");
        if (action == null) {
            ApiAuth.badRequest(ctx, "An action is required: block or unblock.");
            return;
        }

        if (targetId == token.getUserId()) {
            ApiAuth.badRequest(ctx, "You cannot block yourself.");
            return;
        }

        UserEntity user = UserRepository.findById(token.getUserId());
        if (user == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        UserEntity target = UserRepository.findById(targetId);
        if (target == null || !ApiVisibility.isPublic(target)) {
            ApiAuth.notFound(ctx, "Player not found.");
            return;
        }

        Player liveUser = App.server != null ? App.server.playerManager.getById(user.getId()) : null;

        switch (action) {
            case "block" -> {
                // Remove friend rows in both directions first (same-direction row shares the PK).
                RelationshipRepository.removeFriend(user, target);
                RelationshipRepository.removeFriend(target, user);
                if (!RelationshipRepository.isBlocked(user, target)) {
                    RelationshipRepository.addBlock(user, target);
                }
                if (liveUser != null) {
                    liveUser.getFriends().remove(targetId);
                    liveUser.getBlocks().add(targetId);
                }
                Player liveTarget = App.server != null ? App.server.playerManager.getById(targetId) : null;
                if (liveTarget != null) {
                    liveTarget.getFriends().remove(user.getId());
                }
                Map<String, Object> response = ApiAuth.success();
                response.put("blocked", true);
                ctx.json(response);
            }
            case "unblock" -> {
                RelationshipRepository.removeBlock(user, target);
                if (liveUser != null) {
                    liveUser.getBlocks().remove(targetId);
                }
                Map<String, Object> response = ApiAuth.success();
                response.put("blocked", false);
                ctx.json(response);
            }
            default -> ApiAuth.badRequest(ctx, "Unknown action: " + action + ".");
        }
    }
}
