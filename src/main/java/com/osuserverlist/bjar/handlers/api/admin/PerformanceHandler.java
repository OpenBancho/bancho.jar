package com.osuserverlist.bjar.handlers.api.admin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.calculations.Performance;
import com.osuserverlist.bjar.modules.calculations.PpSettings;
import com.osuserverlist.bjar.modules.calculations.PpSystem;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.recalc.Recalculation;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/admin/performance: the pp systems, which one is active, and how far a recalculation is. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/performance")
@WebEngine.HttpMethod("GET")
public final class PerformanceHandler implements Handler {

    @Override
    @OpenApi(
        summary = "The pp systems of this server",
        description = "Which systems there are, which one is active, in which time osu! calculated the same, and the progress of a "
                + "recalculation. Requires the admin scope and the ADMINISTRATOR or DEVELOPER privilege.",
        tags = { "Administration" },
        responses = {
            @OpenApiResponse(status = "200", description = "The systems"),
            @OpenApiResponse(status = "403", content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the required scope, or the account lacks the required privilege")
        },
        path = "/api/v1/admin/performance"
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireCustomization(ctx, session)) {
            return;
        }

        Performance performance = App.server.performance;
        // Sorted by the time in which osu! calculated the same.
        List<Map<String, Object>> systems = new ArrayList<>();
        for (PpSystem system : PpSystem.newestFirst()) {
            // Without an address in .env there is no web service to talk about.
            if (system == PpSystem.WEB_SERVICE && !performance.offers(system)) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", system.id);
            entry.put("name", system.title);
            entry.put("version", system.version);
            entry.put("matches_from", system.matchesFrom);
            entry.put("matches_until", system.matchesUntil);
            entry.put("equal", system.equal);
            entry.put("modes", system.modes);
            entry.put("is_default", system == PpSystem.DEFAULT);
            entry.put("available", performance.offers(system));
            systems.add(entry);
        }

        Map<String, Object> body = ApiAuth.success();
        body.put("active", performance.system().id);
        // Takes over the modes the active one does not know.
        body.put("other_modes", performance.system().forMode(1).label());
        body.put("scores_of", PpSettings.scoresOf());
        body.put("scores", Recalculation.countScores());
        body.put("systems", systems);
        body.put("run", run(Recalculation.current()));
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(body);
    }

    private static Map<String, Object> run(Recalculation run) {
        if (run == null) {
            return null;
        }
        UserEntity actor = UserRepository.findById(run.actorId);
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("running", run.finishedAt() == 0);
        entry.put("phase", run.phase().name().toLowerCase(java.util.Locale.ROOT));
        entry.put("with_scores", run.withScores);
        entry.put("system", run.system.id);
        entry.put("actor", actor == null ? "" : actor.getName());
        entry.put("started_at", run.startedAt / 1000);
        entry.put("elapsed_ms", (run.finishedAt() == 0 ? System.currentTimeMillis() : run.finishedAt()) - run.startedAt);
        entry.put("scores", run.scores());
        entry.put("scores_done", run.scoresDone());
        entry.put("scores_changed", run.scoresChanged());
        entry.put("scores_left", run.scoresLeft());
        entry.put("players", run.players());
        entry.put("players_done", run.playersDone());
        return entry;
    }
}
