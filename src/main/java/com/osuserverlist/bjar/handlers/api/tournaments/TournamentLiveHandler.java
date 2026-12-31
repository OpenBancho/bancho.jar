package com.osuserverlist.bjar.handlers.api.tournaments;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.tournament.Tournaments;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/tournaments/live: one match of a bracket as a stream shows it. */
@Host({"api.", "server", ""})
@Path("/api/v1/tournaments/live")
@WebEngine.HttpMethod("GET")
public final class TournamentLiveHandler implements Handler {

    @Override
    @OpenApi(
        summary = "A match, live",
        description = "A match of a bracket with both teams and, while a room plays it, the beatmap and what the sides have reached so far. Made to be asked every second or two.",
        tags = { "Tournaments" },
        queryParams = { @OpenApiParam(name = "match", type = Integer.class, required = true, description = "Id of the match in the bracket.") },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.TournamentResponse.class) },
                description = "The answer"
            )
        },
        path = "/api/v1/tournaments/live",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        Map<String, Object> match = Tournaments.live(ApiPagination.intParam(ctx, "match", 0));
        if (match == null) {
            ApiAuth.notFound(ctx, "This match does not exist.");
            return;
        }
        Map<String, Object> body = ApiAuth.success();
        body.put("match", match);
        ctx.json(body);
    }
}
