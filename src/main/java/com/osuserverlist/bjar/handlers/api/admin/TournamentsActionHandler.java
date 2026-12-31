package com.osuserverlist.bjar.handlers.api.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.PoolRepository;
import com.osuserverlist.bjar.repos.TournamentRepository;
import com.osuserverlist.bjar.repos.TournamentRepository.Duel;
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

/** POST /api/v1/admin/tournaments: everything that changes a tournament; the {@code action} field says what. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/tournaments")
@WebEngine.HttpMethod("POST")
public final class TournamentsActionHandler implements Handler {

    private static final Logger logger = LoggerFactory.getLogger(TournamentsActionHandler.class);

    @Override
    @OpenApi(
        summary = "Run a tournament",
        description = "create, update, open, hide, delete, add_team (team, players), remove_team (team_id), draw, undraw, schedule (match_id, starts_at) or result (match_id, score1, score2). Requires the admin scope and the TOURNEY_MANAGER, ADMINISTRATOR or DEVELOPER privilege.",
        tags = { "Administration" },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.SuccessResponse.class) },
                description = "Done"
            )
        },
        path = "/api/v1/admin/tournaments",
        methods = HttpMethod.POST
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken session = PoolsHandler.manager(ctx);
        JsonNode body = session == null ? null : ApiAuth.body(ctx);
        if (body == null) {
            return;
        }
        String action = body.path("action").asText();
        Map<String, Object> answer = ApiAuth.success();
        try {
            if (action.equals("create")) {
                Form form = new Form(body);
                answer.put("id", TournamentRepository.create(session.getUserId(), form.name, form.description, form.mode, form.teamSize, form.bestOf, form.pool));
            } else {
                Tournament tournament = TournamentRepository.find(body.path("id").asInt());
                if (tournament == null) {
                    ApiAuth.notFound(ctx, "This tournament does not exist any more.");
                    return;
                }
                change(action, tournament, body);
            }
        } catch (IllegalArgumentException refused) {
            ApiAuth.badRequest(ctx, refused.getMessage());
            return;
        }
        logger.info("<{}> changed the tournaments: {} <{}>", session.getUserId(), action, body.path("id").asText(body.path("name").asText()));
        ctx.json(answer);
    }

    private static void require(boolean good, String otherwise) {
        if (!good) {
            throw new IllegalArgumentException(otherwise);
        }
    }

    /** What describes a tournament, checked. */
    private static final class Form {
        final String name;
        final String description;
        final int mode;
        final int teamSize;
        final int bestOf;
        final int pool;

        Form(JsonNode body) {
            name = body.path("name").asText().strip();
            description = body.path("description").asText().strip();
            mode = body.path("mode").asInt();
            teamSize = body.path("team_size").asInt(1);
            bestOf = body.path("best_of").asInt(7);
            pool = body.path("pool_id").asInt();
            require(name.length() >= 2 && name.length() <= 80 && name.chars().noneMatch(Character::isISOControl), "The name of a tournament has 2 to 80 characters.");
            require(description.length() <= 2000, "The description may be at most 2000 characters long.");
            require(mode >= 0 && mode <= 3, "There is no such game mode.");
            require(teamSize >= 1 && teamSize <= TournamentRepository.MOST_PLAYERS, "A team has 1 to " + TournamentRepository.MOST_PLAYERS + " players.");
            require(bestOf >= 1 && bestOf <= 99 && bestOf % 2 == 1, "Best of is an odd number, like 7.");
            require(pool == 0 || PoolRepository.find(pool) != null, "This map pool does not exist.");
        }
    }

    private static void change(String action, Tournament tournament, JsonNode body) {
        String finished = "The bracket is drawn already, so the teams stay as they are.";
        switch (action) {
            case "update" -> {
                Form form = new Form(body);
                require(tournament.open() || form.teamSize == tournament.teamSize(), finished);
                TournamentRepository.update(tournament.id(), form.name, form.description, form.mode, form.teamSize, form.bestOf, form.pool);
            }
            case "open", "hide" -> {
                require(tournament.open(), finished);
                TournamentRepository.setState(tournament.id(), action.equals("open") ? State.SIGNUP : State.DRAFT);
            }
            case "delete" -> TournamentRepository.delete(tournament.id());
            case "add_team" -> {
                require(tournament.open(), finished);
                addTeam(tournament, body);
            }
            case "remove_team" -> {
                require(tournament.open(), finished);
                require(TournamentRepository.removeTeam(tournament.id(), body.path("team_id").asInt()), "This team is not there any more.");
            }
            case "draw" -> {
                require(tournament.open(), finished);
                String problem = TournamentRepository.draw(tournament);
                require(problem == null, problem);
            }
            case "undraw" -> TournamentRepository.undraw(tournament.id());
            case "result", "schedule" -> {
                Duel duel = TournamentRepository.duel(body.path("match_id").asInt());
                require(duel != null && duel.tournamentId() == tournament.id(), "This match is not part of the tournament.");
                if (action.equals("schedule")) {
                    TournamentRepository.schedule(duel.id(), Math.max(0, body.path("starts_at").asLong()));
                    return;
                }
                // Without points the result is taken back.
                int one = body.path("score1").asInt();
                int two = body.path("score2").asInt();
                String problem = TournamentRepository.result(duel, one, two, one + two > 0, body.path("played_id").asInt());
                require(problem == null, problem);
            }
            default -> throw new IllegalArgumentException("Unknown action.");
        }
    }

    private static void addTeam(Tournament tournament, JsonNode body) {
        List<Team> teams = TournamentRepository.teams(tournament.id());
        require(teams.size() < TournamentRepository.MOST_TEAMS, "This tournament is full.");
        List<Integer> players = new ArrayList<>();
        String first = null;
        for (String name : body.path("players").asText().split(",")) {
            if (name.isBlank()) {
                continue;
            }
            UserEntity player = UserRepository.findByName(name.strip());
            require(player != null, "There is no player called " + name.strip() + ".");
            require(!players.contains(player.getId()) && teams.stream().noneMatch(team -> team.has(player.getId())), player.getName() + " is in a team already.");
            players.add(player.getId());
            first = first == null ? player.getName() : first;
        }
        require(!players.isEmpty() && players.size() <= TournamentRepository.MOST_PLAYERS && (tournament.teamSize() > 1 || players.size() == 1),
                tournament.teamSize() == 1 ? "Everybody plays alone here: enter one player." : "A team has 1 to " + TournamentRepository.MOST_PLAYERS + " players.");
        String name = body.path("team").asText().strip();
        name = name.isEmpty() || tournament.teamSize() == 1 ? first : name;
        require(name.length() <= 40, "The name of a team has at most 40 characters.");
        TournamentRepository.addTeam(tournament.id(), name, players);
    }
}
