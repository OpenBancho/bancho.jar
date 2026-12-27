package com.osuserverlist.bjar.handlers.api.admin;

import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.handlers.api.tournaments.PoolsAPIHandler;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.PoolRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/admin/pools: every map pool, the secret ones included. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/pools")
@WebEngine.HttpMethod("GET")
public final class PoolsHandler implements Handler {

    @Override
    @OpenApi(
        summary = "List all map pools",
        description = "Also the ones that are not released. Requires the admin scope and the TOURNEY_MANAGER, ADMINISTRATOR or DEVELOPER privilege.",
        tags = { "Administration" },
        headers = {
            @OpenApiParam(
                name = "Authorization",
                description = "Bearer access token. May be omitted when the bjar_access cookie is sent."
            )
        },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.PoolsResponse.class) },
                description = "The pools"
            ),
            @OpenApiResponse(
                status = "401",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "Missing, expired or revoked access token"
            ),
            @OpenApiResponse(
                status = "403",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the required scope, or the account lacks the required privilege"
            )
        },
        path = "/api/v1/admin/pools",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        if (manager(ctx) == null) {
            return;
        }
        Map<String, Object> body = ApiAuth.success();
        body.put("pools", PoolRepository.all(true).stream().map(PoolsAPIHandler::summary).toList());
        ctx.json(body);
    }

    /** @return null when the caller may not manage pools; the answer is written then */
    static OAuthToken manager(Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        return session != null && ApiAuth.requireScope(ctx, session, ApiAuth.SCOPE_ADMIN)
                && ApiAuth.requireAny(ctx, session, Privileges.TOURNEY_MANAGER, Privileges.ADMINISTRATOR, Privileges.DEVELOPER) ? session : null;
    }
}
