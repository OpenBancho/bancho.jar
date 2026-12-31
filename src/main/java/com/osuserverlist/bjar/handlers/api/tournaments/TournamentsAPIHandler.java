package com.osuserverlist.bjar.handlers.api.tournaments;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.tournament.Tournaments;
import com.osuserverlist.bjar.repos.PoolRepository;
import com.osuserverlist.bjar.repos.TournamentRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/tournaments: every tournament, the newest first. */
@Host({"api.", "server", ""})
@Path("/api/v1/tournaments")
@WebEngine.HttpMethod("GET")
public final class TournamentsAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "List tournaments",
        description = "Every tournament, the newest first. Drafts are only shown to tournament managers.",
        tags = { "Tournaments" },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.TournamentsResponse.class) },
                description = "The answer"
            )
        },
        path = "/api/v1/tournaments",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        Map<String, Object> body = ApiAuth.success();
        body.put("tournaments", TournamentRepository.all(manager(ctx)).stream().map(Tournaments::summary).toList());
        ctx.json(body);
    }

    static boolean manager(Context ctx) {
        OAuthToken session = ApiAuth.optional(ctx);
        return session != null && PoolRepository.mayManage(session.getPrivileges());
    }
}
