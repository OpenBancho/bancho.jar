package com.osuserverlist.bjar.handlers.api.matches;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/get_match: one multiplayer match with its games and their scores. Restricted players are left out. */
@Host({"api.", "server", ""})
@Path("/api/v1/get_match")
@HttpMethod("GET")
public class MatchAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Multiplayer match",
        description = "A multiplayer match of either game with its games and their scores.",
        tags = { "Matches" },
        queryParams = { @OpenApiParam(name = "id", type = Integer.class, description = "Match id, from get_matches.") },
        responses = {
            @OpenApiResponse(status = "200", description = "The match"),
            @OpenApiResponse(status = "404", description = "Match not found")
        },
        path = "/api/v1/get_match"
    )
    public void handle(@NotNull Context ctx) {
        int id = ApiPagination.intParam(ctx, "id", 0);
        SqlRow row = DB.sqlQuery("SELECT * FROM mp_matches WHERE id = :id").setParameter("id", id).findOne();
        if (row == null) {
            ctx.status(404).json(ApiPagination.error("Match not found."));
            return;
        }

        Map<Integer, List<Map<String, Object>>> scores = new LinkedHashMap<>();
        for (SqlRow score : DB.sqlQuery("SELECT s.*, u.name, u.country FROM mp_scores s INNER JOIN mp_games g ON g.id = s.game_id"
                + " INNER JOIN users u ON u.id = s.user_id AND (u.priv & 1) = 1 WHERE g.match_id = :id ORDER BY s.score DESC")
                .setParameter("id", id).findList()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("player", Map.of("id", score.getInteger("user_id"), "name", score.getString("name"),
                    "country", score.getString("country")));
            for (String column : List.of("slot", "team", "mods", "max_combo", "n300", "n100", "n50", "ngeki", "nkatu", "nmiss")) {
                entry.put(column, score.getInteger(column));
            }
            entry.put("score", score.getLong("score"));
            entry.put("passed", score.getBoolean("passed"));
            // Set in lazer, where many mods have no bit in the number above.
            String lazerMods = score.getString("lazer_mods");
            entry.put("lazer_mods", lazerMods == null ? null : lazerMods.isEmpty() ? List.of() : List.of(lazerMods.split(",")));
            scores.computeIfAbsent(score.getInteger("game_id"), key -> new ArrayList<>()).add(entry);
        }

        List<Map<String, Object>> games = new ArrayList<>();
        for (SqlRow game : DB.sqlQuery("SELECT * FROM mp_games WHERE match_id = :id ORDER BY id").setParameter("id", id).findList()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", game.getInteger("id"));
            entry.put("map_id", game.getInteger("map_id"));
            entry.put("map_md5", game.getString("map_md5"));
            entry.put("map_name", game.getString("map_name"));
            for (String column : List.of("mode", "mods", "scoring_type", "team_type", "started_at", "ended_at")) {
                entry.put(column, game.getInteger(column));
            }
            entry.put("scores", scores.getOrDefault(game.getInteger("id"), List.of()));
            games.add(entry);
        }

        Map<String, Object> match = MatchesAPIHandler.summary(row);
        match.put("games", games);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "success");
        body.put("match", match);
        ctx.json(body);
    }
}
