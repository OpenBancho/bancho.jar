package com.osuserverlist.bjar.handlers.api.me;

import java.util.List;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.TournamentRepository;
import com.osuserverlist.bjar.repos.TournamentRepository.State;
import com.osuserverlist.bjar.repos.TournamentRepository.Team;
import com.osuserverlist.bjar.repos.TournamentRepository.Tournament;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiResponse;

/** POST /api/v1/me/tournament: signs the player up for a tournament, or off. */
@Host({"api.", "server", ""})
@Path("/api/v1/me/tournament")
@WebEngine.HttpMethod("POST")
public final class TournamentHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Sign up for a tournament",
        description = "action is join or leave, id the tournament. Only while its sign-up is open, and only where everybody plays alone. Requires the profile scope and an unrestricted account.",
        tags = { "Me" },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.SuccessResponse.class) },
                description = "Done"
            )
        },
        path = "/api/v1/me/tournament",
        methods = HttpMethod.POST
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        JsonNode body = token == null || !ApiAuth.requireProfile(ctx, token) ? null : ApiAuth.body(ctx);
        if (body == null) {
            return;
        }
        Tournament tournament = TournamentRepository.find(body.path("id").asInt());
        if (tournament == null || tournament.state() == State.DRAFT) {
            ApiAuth.notFound(ctx, "This tournament does not exist.");
            return;
        }
        if (tournament.state() != State.SIGNUP) {
            ApiAuth.badRequest(ctx, "The sign-up of this tournament is over.");
            return;
        }
        Team mine = TournamentRepository.teams(tournament.id()).stream().filter(team -> team.has(token.getUserId())).findFirst().orElse(null);
        String problem = null;
        switch (body.path("action").asText()) {
            case "join" -> {
                if (tournament.teamSize() > 1) {
                    problem = "The teams of this tournament are entered by its organisers.";
                } else if (mine != null) {
                    problem = "You take part already.";
                } else if (tournament.teams() >= TournamentRepository.MOST_TEAMS) {
                    problem = "This tournament is full.";
                } else {
                    TournamentRepository.addTeam(tournament.id(), UserRepository.findById(token.getUserId()).getName(), List.of(token.getUserId()));
                }
            }
            case "leave" -> {
                if (mine == null || mine.players().size() > 1) {
                    problem = mine == null ? "You do not take part." : "Ask the organisers to change your team.";
                } else {
                    TournamentRepository.removeTeam(tournament.id(), mine.id());
                }
            }
            default -> problem = "The action is join or leave.";
        }
        if (problem != null) {
            ApiAuth.badRequest(ctx, problem);
            return;
        }
        ctx.json(ApiAuth.success());
    }
}
