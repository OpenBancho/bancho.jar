package com.osuserverlist.bjar.handlers.api.me;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.RelationshipRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * GET /api/v1/me/blocks — players blocked by the account behind the token.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/me/blocks")
@WebEngine.HttpMethod("GET")
public final class BlocksHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireScope(ctx, token, ApiAuth.SCOPE_IDENTIFY)) {
            return;
        }

        UserEntity user = UserRepository.findById(token.getUserId());
        if (user == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        List<Map<String, Object>> blocks = new ArrayList<>();
        for (UserEntity target : RelationshipRepository.getBlockedUsers(user)) {
            if (target == null) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", target.getId());
            row.put("name", target.getName());
            row.put("country", target.getCountry());
            blocks.add(row);
        }

        blocks.sort(Comparator.comparing(row -> String.valueOf(row.get("name")).toLowerCase()));

        Map<String, Object> body = ApiAuth.success();
        body.put("blocks", blocks);
        ctx.json(body);
    }
}
