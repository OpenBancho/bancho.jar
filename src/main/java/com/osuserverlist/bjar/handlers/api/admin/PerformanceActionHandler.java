package com.osuserverlist.bjar.handlers.api.admin;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.calculations.PpSettings;
import com.osuserverlist.bjar.modules.calculations.PpSystem;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.recalc.Recalculation;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiResponse;

/**
 * POST /api/v1/admin/performance with one action: {@code {"action": "use", "system": "osu_native"}} changes the pp system of both servers,
 * {@code recalculate} starts with every score, {@code recalculate-players} only adds up the totals, {@code stop} ends a run.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/performance")
@WebEngine.HttpMethod("POST")
public final class PerformanceActionHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Change the pp system or calculate everything again",
        description = "The body has an action: use (with system: the id of one that GET names), recalculate, "
                + "recalculate-players or stop. New plays use the new system at once. Requires the admin scope and the ADMINISTRATOR "
                + "or DEVELOPER privilege.",
        tags = { "Administration" },
        responses = {
            @OpenApiResponse(status = "200", content = { @OpenApiContent(from = ApiDto.SuccessResponse.class) }, description = "Done"),
            @OpenApiResponse(status = "400", content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "There is no such action or system, or a recalculation is running"),
            @OpenApiResponse(status = "403", content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the required scope, or the account lacks the required privilege")
        },
        path = "/api/v1/admin/performance",
        methods = HttpMethod.POST
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireCustomization(ctx, session)) {
            return;
        }
        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        String problem = switch (body.path("action").asText("")) {
            case "use" -> use(session.getUserId(), PpSystem.byId(body.path("system").asText("")));
            case "recalculate" -> recalculate(true, session.getUserId());
            case "recalculate-players" -> recalculate(false, session.getUserId());
            case "stop" -> {
                Recalculation.stop();
                yield null;
            }
            default -> "There is no such action.";
        };
        if (problem != null) {
            ApiAuth.badRequest(ctx, problem);
            return;
        }
        ctx.json(ApiAuth.success());
    }

    private static String use(int actorId, PpSystem system) {
        if (system == null) {
            return "There is no such pp system.";
        }
        if (!App.server.performance.offers(system)) {
            return system == PpSystem.WEB_SERVICE ? "The web service needs its address in the .env of bancho.jar."
                    : system.label() + " has no build for this computer.";
        }
        // Otherwise half of the scores would be from one system and half from the other.
        if (Recalculation.isRunning()) {
            return "Wait until the recalculation is done, or stop it.";
        }
        PpSettings.choose(actorId, system);
        return null;
    }

    private static String recalculate(boolean withScores, int actorId) {
        return Recalculation.start(withScores, actorId) ? null : "A recalculation is running already.";
    }
}
