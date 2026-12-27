package com.osuserverlist.bjar.handlers.api.me;

import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.clan.ClanService;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.ClanRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/me/clan: the caller's clan, and who wants to join it or which clans the caller wants to join. */
@Host({"api.", "server", ""})
@Path("/api/v1/me/clan")
@WebEngine.HttpMethod("GET")
public final class ClanHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Own clan",
        description = "The clan and role of the account behind the access token. Owner and officers also get the open requests of players who want to join. Requires the profile scope and an unrestricted account.",
        tags = { "Me" },
        headers = {
            @OpenApiParam(
                name = "Authorization",
                description = "Bearer access token. May be omitted when the bjar_access cookie is sent."
            )
        },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.SelfClanResponse.class) },
                description = "The clan, or null"
            ),
            @OpenApiResponse(
                status = "401",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "Missing, expired or revoked access token"
            ),
            @OpenApiResponse(
                status = "403",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the profile scope, or the account is restricted"
            )
        },
        path = "/api/v1/me/clan",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireProfile(ctx, token)) {
            return;
        }

        UserEntity user = UserRepository.findById(token.getUserId());
        if (user == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        Map<String, Object> clan = ClanRepository.clan(user.getClanId());

        Map<String, Object> body = ApiAuth.success();
        body.put("clan", clan);
        body.put("role", clan == null ? null : ClanRepository.roleName(user.getClanPriv()));
        body.put("requests", clan != null && user.getClanPriv() >= ClanService.OFFICER
                ? ClanRepository.requests(user.getClanId())
                : List.of());
        body.put("pending", ClanRepository.pending(user.getId()));
        ctx.json(body);
    }
}
