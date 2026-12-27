package com.osuserverlist.bjar.handlers.api.tournaments;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.api.ApiMappers;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.repos.PoolRepository;
import com.osuserverlist.bjar.repos.PoolRepository.Entry;
import com.osuserverlist.bjar.repos.PoolRepository.Pool;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/tournaments/pool: one map pool with its beatmaps. */
@Host({"api.", "server", ""})
@Path("/api/v1/tournaments/pool")
@WebEngine.HttpMethod("GET")
public final class PoolAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "One map pool",
        description = "A map pool with its beatmaps, in the order they are listed. A pool that is not released is only shown to tournament managers.",
        tags = { "Tournaments" },
        queryParams = { @OpenApiParam(name = "id", type = Integer.class, required = true, description = "Id of the pool.") },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.PoolResponse.class) },
                description = "The pool"
            ),
            @OpenApiResponse(
                status = "404",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "No such pool, or it is still secret"
            )
        },
        path = "/api/v1/tournaments/pool",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        Pool pool = PoolRepository.find(ApiPagination.intParam(ctx, "id", 0));
        if (pool == null || !pool.released() && !manager(ctx)) {
            ctx.status(404).json(ApiPagination.error("Pool not found."));
            return;
        }

        List<Map<String, Object>> maps = new ArrayList<>();
        for (Entry entry : PoolRepository.maps(pool.id())) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("pick", entry.pick().toString());
            map.put("group", entry.pick().group());
            map.put("mods", entry.pick().mods());
            map.put("freemod", entry.pick().freemod());
            map.put("map_id", entry.mapId());
            map.put("beatmap", ApiMappers.beatmap(BeatmapRepository.findById(entry.mapId())));
            maps.add(map);
        }
        Map<String, Object> answer = PoolsAPIHandler.summary(pool);
        answer.put("maps", maps);

        Map<String, Object> body = ApiAuth.success();
        body.put("pool", answer);
        ctx.json(body);
    }

    private static boolean manager(Context ctx) {
        OAuthToken session = ApiAuth.optional(ctx);
        return session != null && PoolRepository.mayManage(session.getPrivileges());
    }
}
