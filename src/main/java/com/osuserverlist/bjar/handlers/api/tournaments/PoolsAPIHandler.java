package com.osuserverlist.bjar.handlers.api.tournaments;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.PoolRepository;
import com.osuserverlist.bjar.repos.PoolRepository.Pool;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/tournaments/pools: the map pools everybody may see. */
@Host({"api.", "server", ""})
@Path("/api/v1/tournaments/pools")
@WebEngine.HttpMethod("GET")
public final class PoolsAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "List map pools",
        description = "The released map pools of tournaments, the newest first.",
        tags = { "Tournaments" },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.PoolsResponse.class) },
                description = "The pools"
            )
        },
        path = "/api/v1/tournaments/pools",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        Map<String, Object> body = ApiAuth.success();
        body.put("pools", PoolRepository.all(false).stream().map(PoolsAPIHandler::summary).toList());
        ctx.json(body);
    }

    public static Map<String, Object> summary(Pool pool) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", pool.id());
        map.put("name", pool.name());
        map.put("description", pool.description());
        map.put("released", pool.released());
        map.put("created_at", pool.createdAt());
        map.put("creator", pool.creator() == null ? null : Map.of("id", pool.createdBy(), "name", pool.creator()));
        map.put("maps", pool.maps());
        return map;
    }
}
