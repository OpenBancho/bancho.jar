package com.osuserverlist.bjar.handlers.api.admin;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.me.AvatarHandler;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** POST /api/v1/admin/settings/avatar: the picture of players who have none. A PNG, like a player's own. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/settings/avatar")
@WebEngine.HttpMethod("POST")
public final class DefaultAvatarHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Replace the default profile picture",
        description = "The body is a PNG of at most 4 MB. Requires the admin scope and the ADMINISTRATOR or DEVELOPER privilege.",
        tags = { "Administration" },
        headers = {
            @OpenApiParam(
                name = "Authorization",
                description = "Bearer access token. May be omitted when the bjar_access cookie is sent."
            )
        },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.SuccessResponse.class) },
                description = "Done"
            ),
            @OpenApiResponse(
                status = "403",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the required scope, or the account lacks the required privilege"
            )
        },
        path = "/api/v1/admin/settings/avatar",
        methods = HttpMethod.POST
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireCustomization(ctx, session)) {
            return;
        }

        AvatarHandler.store(ctx, "default", session.getUserId());
        if (ctx.statusCode() == 200) {
            AdminActions.logSettings(session.getUserId(), "Changed the default profile picture");
        }
    }
}
