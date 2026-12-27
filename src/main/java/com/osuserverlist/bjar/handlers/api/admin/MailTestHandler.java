package com.osuserverlist.bjar.handlers.api.admin;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.account.MailSettings;
import com.osuserverlist.bjar.modules.account.SmtpMailer;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.util.RateLimiter;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiRequestBody;
import io.javalin.openapi.OpenApiResponse;

/** POST /api/v1/admin/mail/test: sends a mail with the settings in the body, saved or not. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/mail/test")
@WebEngine.HttpMethod("POST")
public final class MailTestHandler implements Handler {

    private static final RateLimiter LIMIT = new RateLimiter(20, 10 * 60_000L);

    @Override
    @OpenApi(
        summary = "Send a test email",
        description = "Nothing is saved. Fields that are missing are taken from the saved settings. Requires the admin scope and the DEVELOPER privilege.",
        tags = { "Administration" },
        headers = {
            @OpenApiParam(
                name = "Authorization",
                description = "Bearer access token. May be omitted when the bjar_access cookie is sent."
            )
        },
        requestBody =
            @OpenApiRequestBody(
                required = true,
                content = { @OpenApiContent(from = ApiDto.AdminMailRequest.class) }
            ),
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.SuccessResponse.class) },
                description = "Done"
            ),
            @OpenApiResponse(
                status = "400",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The email could not be sent; the message says why"
            ),
            @OpenApiResponse(
                status = "403",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the required scope, or the account lacks the required privilege"
            )
        },
        path = "/api/v1/admin/mail/test",
        methods = HttpMethod.POST
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireDeveloper(ctx, session)) {
            return;
        }

        String key = "user:" + session.getUserId();
        if (LIMIT.isBlocked(key)) {
            ctx.status(429).json(ApiPagination.error("Too many test emails. Please try again later."));
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }
        String to = body.path("to").asText("").strip();
        if (to.isEmpty()) {
            ApiAuth.badRequest(ctx, "Enter the address that gets the test email.");
            return;
        }

        try {
            MailSettings settings = MailSettings.current().with(body);
            if (settings.host().isEmpty()) {
                ApiAuth.badRequest(ctx, "Enter the mail server.");
                return;
            }
            LIMIT.record(key);
            String problem = SmtpMailer.test(settings, to);
            if (problem == null) {
                ctx.json(ApiAuth.success());
            } else {
                ApiAuth.badRequest(ctx, problem);
            }
        } catch (MailSettings.Invalid e) {
            ApiAuth.badRequest(ctx, e.getMessage());
        }
    }
}
