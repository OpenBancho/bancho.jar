package com.osuserverlist.bjar.handlers.api.matches;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.api.ApiVisibility;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.multiplayer.Scrim;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/get_matches: played multiplayer matches of both games, newest first, of everybody or of one player. */
@Host({"api.", "server", ""})
@Path("/api/v1/get_matches")
@HttpMethod("GET")
public class MatchesAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Multiplayer matches",
        description = "Played multiplayer matches of both games, newest first.",
        tags = { "Matches" },
        queryParams = {
            @OpenApiParam(name = "id", type = Integer.class, description = "Only matches of the player with this id."),
            @OpenApiParam(name = "name", type = String.class, description = "Only matches of the player with this name."),
            @OpenApiParam(name = "offset", type = Integer.class, description = "Zero-based offset into the result set (default 0)."),
            @OpenApiParam(name = "limit", type = Integer.class, description = "Maximum results to return, 1-100 (default 50).")
        },
        responses = {
            @OpenApiResponse(status = "200", description = "Paginated list of matches"),
            @OpenApiResponse(status = "404", description = "Player not found")
        },
        path = "/api/v1/get_matches"
    )
    public void handle(@NotNull Context ctx) {
        int offset = ApiPagination.offset(ctx);
        int limit = ApiPagination.limit(ctx);

        String where = "";
        if (ctx.queryParam("id") != null || ctx.queryParam("name") != null) {
            UserEntity user = ApiVisibility.resolveVisibleUser(ctx);
            if (user == null) {
                ctx.status(404).json(ApiPagination.error("Player not found."));
                return;
            }
            where = " WHERE m.id IN (SELECT g.match_id FROM mp_games g INNER JOIN mp_scores s ON s.game_id = g.id WHERE s.user_id = "
                    + user.getId() + ")";
        }

        long count = DB.sqlQuery("SELECT COUNT(*) AS c FROM mp_matches m" + where).findOne().getLong("c");
        // Everything in the query is a number that was parsed before.
        List<SqlRow> rows = DB.sqlQuery("SELECT m.*, (SELECT COUNT(*) FROM mp_games g WHERE g.match_id = m.id) AS games"
                + " FROM mp_matches m" + where + " ORDER BY m.id DESC LIMIT " + limit + " OFFSET " + offset).findList();

        List<Map<String, Object>> results = new ArrayList<>();
        for (SqlRow row : rows) {
            Map<String, Object> match = summary(row);
            match.put("games", row.getInteger("games"));
            results.add(match);
        }
        ctx.json(ApiPagination.envelope(offset, limit, count, results));
    }

    static Map<String, Object> summary(SqlRow row) {
        Map<String, Object> match = new LinkedHashMap<>();
        match.put("id", row.getInteger("id"));
        match.put("name", row.getString("name"));
        match.put("created_at", row.getInteger("created_at"));
        match.put("ended_at", row.getInteger("ended_at"));
        match.put("lazer", row.getBoolean("lazer"));
        if (row.getInteger("best_of") != null) {
            match.put("best_of", row.getInteger("best_of"));
            match.put("points", points(row.getString("points")));
        }
        return match;
    }

    /** The points of a best-of match; a side is red, blue or the id of a player. */
    private static List<Map<String, Object>> points(String saved) {
        List<Map<String, Object>> points = new ArrayList<>();
        for (String entry : saved.split(",")) {
            String[] parts = entry.split(":");
            if (parts.length == 2) {
                int side = Integer.parseInt(parts[0]);
                Object name = side == Scrim.RED ? "red" : side == Scrim.BLUE ? "blue" : (Object) side;
                points.add(Map.of("side", name, "points", Integer.parseInt(parts[1])));
            }
        }
        return points;
    }
}
