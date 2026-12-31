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
import com.osuserverlist.bjar.repos.TournamentRepository;
import com.osuserverlist.bjar.repos.TournamentRepository.State;
import com.osuserverlist.bjar.repos.TournamentRepository.Tournament;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/tournaments/tournament: one tournament with its teams and its bracket. */
@Host({"api.", "server", ""})
@Path("/api/v1/tournaments/tournament")
@WebEngine.HttpMethod("GET")
public final class TournamentAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "One tournament",
        description = "A tournament with its teams and the matches of its bracket, round by round. The scores change while a match is played.",
        tags = { "Tournaments" },
        queryParams = { @OpenApiParam(name = "id", type = Integer.class, required = true, description = "Id of the tournament.") },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.TournamentResponse.class) },
                description = "The answer"
            )
        },
        path = "/api/v1/tournaments/tournament",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        Tournament tournament = TournamentRepository.find(ApiPagination.intParam(ctx, "id", 0));
        if (tournament == null || tournament.state() == State.DRAFT && !TournamentsAPIHandler.manager(ctx)) {
            ApiAuth.notFound(ctx, "This tournament does not exist.");
            return;
        }
        Map<String, Object> body = ApiAuth.success();
        body.put("tournament", Tournaments.details(tournament));
        ctx.json(body);
    }
}
