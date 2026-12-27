package com.osuserverlist.bjar.handlers.api.rankings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** The countries ranked by what their players have done together. */
@Host({"api.", "server", ""})
@Path("/api/v1/get_country_leaderboard")
@WebEngine.HttpMethod("GET")
public final class CountryLeaderboardAPIHandler implements Handler {

    private static final String QUERY = """
            SELECT u.`country` AS country, COUNT(*) AS players,
                   SUM(s.`pp`) AS pp, SUM(s.`plays`) AS plays, SUM(s.`rscore`) AS rscore
            FROM `stats` s
            JOIN `users` u ON u.`id` = s.`id`
            WHERE s.`mode` = :mode
              AND s.`plays` > 0
              AND u.`priv` & 3 = 3
              AND u.`country` NOT IN ('', 'xx')
            GROUP BY u.`country`
            ORDER BY %s DESC, pp DESC, country
            """;

    @Override
    @OpenApi(
        summary = "Country leaderboard",
        description = "Countries by the sum of their players. Only players with at least one play in the mode count.",
        tags = { "Server" },
        queryParams = {
            @OpenApiParam(name = "mode", type = Integer.class, description = "Game mode (default 0)."),
            @OpenApiParam(name = "sort", type = String.class, description = "'pp' (default), 'score', 'plays' or 'players'."),
            @OpenApiParam(name = "offset", type = Integer.class, description = "Zero-based offset into the result set (default 0)."),
            @OpenApiParam(name = "limit", type = Integer.class, description = "Maximum results to return, 1-100 (default 50).")
        },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.PaginatedCountryLeaderboard.class) },
                description = "Paginated countries"
            )
        },
        path = "/api/v1/get_country_leaderboard",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        int offset = ApiPagination.offset(ctx);
        int limit = ApiPagination.limit(ctx);

        // There are at most some 250 countries, so the page is cut here and the total comes for free.
        List<SqlRow> rows = DB.sqlQuery(QUERY.formatted(sortColumn(ctx.queryParam("sort"))))
                .setParameter("mode", ApiPagination.intParam(ctx, "mode", 0))
                .findList();

        List<Map<String, Object>> results = new ArrayList<>();

        for (int i = offset; i < Math.min(rows.size(), (long) offset + limit); i++) {
            SqlRow row = rows.get(i);
            int players = row.getInteger("players");
            long pp = row.getLong("pp");

            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("rank", i + 1);
            entry.put("country", row.getString("country"));
            entry.put("players", players);
            entry.put("pp", pp);
            entry.put("avg_pp", Math.round((double) pp / players));
            entry.put("plays", row.getLong("plays"));
            entry.put("rscore", row.getLong("rscore"));
            results.add(entry);
        }

        ctx.json(ApiPagination.envelope(offset, limit, rows.size(), results));
    }

    /** The column behind a sort parameter. Only these four ever reach the statement. */
    public static String sortColumn(String sort) {
        return switch (sort == null ? "" : sort.toLowerCase()) {
            case "score" -> "rscore";
            case "plays" -> "plays";
            case "players" -> "players";
            default -> "pp";
        };
    }
}
