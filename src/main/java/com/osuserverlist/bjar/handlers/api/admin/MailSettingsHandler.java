package com.osuserverlist.bjar.handlers.api.admin;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.account.MailSettings;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/admin/mail: the mail server. Whoever can change it can read every password link, so only developers may. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/mail")
@WebEngine.HttpMethod("GET")
public final class MailSettingsHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Read the mail server",
        description = "The password is never sent, only whether there is one. Requires the admin scope and the DEVELOPER privilege.",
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
                content = { @OpenApiContent(from = ApiDto.AdminMailResponse.class) },
                description = "Done"
            ),
            @OpenApiResponse(
                status = "403",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the required scope, or the account lacks the required privilege"
            )
        },
        path = "/api/v1/admin/mail",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireDeveloper(ctx, session)) {
            return;
        }

        MailSettings settings = MailSettings.current();
        UserEntity staff = UserRepository.findById(session.getUserId());
        Map<String, Object> response = ApiAuth.success();
        response.put("enabled", settings.enabled());
        response.put("host", settings.host());
        response.put("port", settings.port());
        response.put("user", settings.user());
        response.put("has_password", !settings.password().isEmpty());
        response.put("from", settings.from());
        response.put("security", settings.security());
        response.put("test_address", staff == null ? "" : staff.getEmail());
        ctx.json(response);
    }
}
