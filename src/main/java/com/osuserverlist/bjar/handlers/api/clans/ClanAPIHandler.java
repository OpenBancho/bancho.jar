package com.osuserverlist.bjar.handlers.api.clans;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.ClanRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** One clan with its totals and members in a mode. */
@Host({"api.", "server", ""})
@Path("/api/v1/get_clan")
@WebEngine.HttpMethod("GET")
public final class ClanAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Clan details",
        description = "A clan, its totals in a mode and its members: owner, officers, members, each group by pp.",
        tags = { "Clans" },
        queryParams = {
            @OpenApiParam(name = "id", type = Integer.class, required = true, description = "Clan id."),
            @OpenApiParam(name = "mode", type = Integer.class, description = "Game mode (default 0).")
        },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.ClanResponse.class) },
                description = "The clan"
            ),
            @OpenApiResponse(
                status = "404",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "No such clan"
            )
        },
        path = "/api/v1/get_clan",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        int id = ApiPagination.intParam(ctx, "id", 0);
        int mode = ApiPagination.intParam(ctx, "mode", 0);

        Map<String, Object> clan = ClanRepository.clan(id);
        Map<String, Object> stats = clan == null ? null : ClanRepository.stats(id, mode);
        if (stats == null) {
            ApiAuth.notFound(ctx, "There is no such clan.");
            return;
        }

        Map<String, Object> body = ApiAuth.success();
        body.put("clan", clan);
        body.put("stats", stats);
        body.put("members", ClanRepository.members(id, mode));
        ctx.json(body);
    }
}
