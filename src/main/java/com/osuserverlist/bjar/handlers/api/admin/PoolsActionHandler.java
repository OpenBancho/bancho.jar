package com.osuserverlist.bjar.handlers.api.admin;

import java.util.Map;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.multiplayer.Pick;
import com.osuserverlist.bjar.repos.PoolRepository;
import com.osuserverlist.bjar.repos.PoolRepository.Pool;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiRequestBody;
import io.javalin.openapi.OpenApiResponse;

/** POST /api/v1/admin/pools: everything that changes a map pool; the {@code action} field says what. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/pools")
@WebEngine.HttpMethod("POST")
public final class PoolsActionHandler implements Handler {

    private static final Logger logger = LoggerFactory.getLogger(PoolsActionHandler.class);

    @Override
    @OpenApi(
        summary = "Change a map pool",
        description = "The action is create, update, release, hide, delete, add or remove. Requires the admin scope and the TOURNEY_MANAGER, "
                + "ADMINISTRATOR or DEVELOPER privilege.",
        tags = { "Administration" },
        headers = {
            @OpenApiParam(
                name = "Authorization",
                description = "Bearer access token. May be omitted when the bjar_access cookie is sent."
            )
        },
        requestBody =
            @OpenApiRequestBody(
                required = true,
                content = { @OpenApiContent(from = ApiDto.PoolActionRequest.class) }
            ),
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.SuccessResponse.class) },
                description = "Done"
            ),
            @OpenApiResponse(
                status = "400",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "Missing or invalid field"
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
            ),
            @OpenApiResponse(
                status = "404",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "No such pool"
            )
        },
        path = "/api/v1/admin/pools",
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
        if (action.equals("create")) {
            String name = body.path("name").asText().strip();
            String problem = problem(body, name, 0);
            if (problem != null) {
                ApiAuth.badRequest(ctx, problem);
                return;
            }
            answer.put("id", PoolRepository.create(session.getUserId(), name, body.path("description").asText().strip()));
        } else {
            Pool pool = PoolRepository.find(body.path("id").asInt());
            if (pool == null) {
                ApiAuth.notFound(ctx, "This pool does not exist any more.");
                return;
            }
            String problem = change(action, pool, body);
            if (problem != null) {
                ApiAuth.badRequest(ctx, problem);
                return;
            }
        }
        logger.info("<{}> changed the map pools: {} <{}>", session.getUserId(), action, body.path("id").asText(body.path("name").asText()));
        ctx.json(answer);
    }

    private static String problem(JsonNode body, String name, int exceptId) {
        String problem = PoolRepository.nameProblem(name, exceptId);
        return problem != null ? problem : body.path("description").asText().strip().length() > PoolRepository.LONGEST_DESCRIPTION
                ? "The description may be at most " + PoolRepository.LONGEST_DESCRIPTION + " characters long." : null;
    }

    /** @return what is wrong, or null when it is done */
    private static String change(String action, Pool pool, JsonNode body) {
        switch (action) {
            case "update" -> {
                String name = body.path("name").asText().strip();
                String problem = problem(body, name, pool.id());
                if (problem == null) {
                    PoolRepository.update(pool.id(), name, body.path("description").asText().strip());
                }
                return problem;
            }
            case "release", "hide" -> PoolRepository.release(pool.id(), action.equals("release"));
            case "delete" -> PoolRepository.delete(pool.id());
            case "add" -> {
                return add(pool, body);
            }
            case "remove" -> {
                Pick pick = Pick.parse(body.path("pick").asText());
                return pick != null && PoolRepository.remove(pool.id(), pick) ? null : "This beatmap is not in the pool any more.";
            }
            default -> {
                return "Unknown action.";
            }
        }
        return null;
    }

    private static String add(Pool pool, JsonNode body) {
        Pick pick = Pick.parse(body.path("pick").asText());
        if (pick == null) {
            return "A pick is written like NM1, HD2, HDDT1, FM1 or TB1.";
        }
        int mapId = body.path("map_id").asInt();
        BeatmapEntity beatmap = mapId <= 0 ? null : App.server.osuAPIHandler.getBeatmapById(mapId);
        return beatmap == null ? "This beatmap was not found." : PoolRepository.add(pool.id(), pick, mapId);
    }
}
