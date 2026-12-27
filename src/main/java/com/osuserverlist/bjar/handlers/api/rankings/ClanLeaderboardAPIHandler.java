package com.osuserverlist.bjar.handlers.api.rankings;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jetbrains.annotations.NotNull;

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

/** The ranking of the clans, which is also the list of all clans: those without plays are at its end. */
@Host({"api.", "server", ""})
@Path("/api/v1/get_clan_leaderboard")
@WebEngine.HttpMethod("GET")
public final class ClanLeaderboardAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Clan leaderboard",
        description = "Clans by the sum of their members. With a search text each row keeps its rank in the whole ranking.",
        tags = { "Clans" },
        queryParams = {
            @OpenApiParam(name = "mode", type = Integer.class, description = "Game mode (default 0)."),
            @OpenApiParam(name = "sort", type = String.class, description = "'pp' (default), 'score', 'plays' or 'members'."),
            @OpenApiParam(name = "q", type = String.class, description = "Only clans with this text in their name or tag."),
            @OpenApiParam(name = "offset", type = Integer.class, description = "Zero-based offset into the result set (default 0)."),
            @OpenApiParam(name = "limit", type = Integer.class, description = "Maximum results to return, 1-100 (default 50).")
        },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.PaginatedClanLeaderboard.class) },
                description = "Paginated clans"
            )
        },
        path = "/api/v1/get_clan_leaderboard",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        int offset = ApiPagination.offset(ctx);
        int limit = ApiPagination.limit(ctx);
        String search = Objects.requireNonNullElse(ctx.queryParam("q"), "").trim();

        List<Map<String, Object>> results = ClanRepository.ranking(
                ApiPagination.intParam(ctx, "mode", 0), ctx.queryParam("sort"), search, offset, limit);

        ctx.json(ApiPagination.envelope(offset, limit, ClanRepository.count(search), results));
    }
}
