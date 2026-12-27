package com.osuserverlist.bjar.handlers.api.server;

import java.util.HashSet;
import java.util.Set;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.api.ApiDto.StatsResponse;
import com.osuserverlist.bjar.models.api.ApiVisibility;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.account.ClientExclusivity;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.repos.ScoreRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.ebean.DB;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiResponse;

@Host({"api.", "server", ""})
@Path("/api/v1/get_server_stats")
@HttpMethod("GET")
public class StatsAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Get server statistics",
        description = "Retrieves the current statistics for a specified server.",
        tags = { "Server" },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = StatsResponse.class) },
                description = "Successful response with server statistics"
            ),
            @OpenApiResponse(status = "500", description = "Internal Server Error")
        },
        path = "/api/v1/get_server_stats"
    )
    public void handle(@NotNull Context ctx) throws Exception {

        StatsResponse response = new StatsResponse();
        // Counted the way the online list is built rather than from the raw session
        // count, so a restricted player does not show up as a number nobody can find.
        Set<Integer> listed = new HashSet<>();
        App.server.playerManager.getAllSessions().stream()
                .filter(ApiVisibility::isPublic)
                .forEach(player -> listed.add(player.getId()));

        Set<Integer> lazerOnly = new HashSet<>(ClientExclusivity.getLazerOnlineIds());
        lazerOnly.removeAll(listed);
        if (!lazerOnly.isEmpty()) {
            DB.find(UserEntity.class).where().idIn(lazerOnly).findList().stream()
                    .filter(ApiVisibility::isPublic)
                    .forEach(user -> listed.add(user.getId()));
        }

        response.setOnlinePlayers(listed.size());
        response.setTotalPlayers(UserRepository.countPublic());
        response.setMaps(BeatmapRepository.count());
        response.setScores(ScoreRepository.count());

        ctx.json(response);
    }

}
