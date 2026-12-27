package com.osuserverlist.bjar.handlers.api.admin;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.clan.ClanService;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiRequestBody;
import io.javalin.openapi.OpenApiResponse;

/** POST /api/v1/admin/clans: renames, hands over or disbands a clan. Written to the staff history of its owner. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/clans")
@WebEngine.HttpMethod("POST")
public final class ClansActionHandler implements Handler {

    private static final int MAX_REASON_LENGTH = 512;

    @Override
    @OpenApi(
        summary = "Edit, hand over or disband a clan",
        description = "update changes the given fields of name, tag and description; transfer makes the member user_id the owner; disband deletes the clan and lets its members go. A reason is required. Requires the moderation scope and the MODERATOR privilege.",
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
                content = { @OpenApiContent(from = ApiDto.AdminClanRequest.class) }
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
                description = "Missing or invalid field"
            ),
            @OpenApiResponse(
                status = "401",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "Missing, expired or revoked access token"
            ),
            @OpenApiResponse(
                status = "403",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the required scope, or the account lacks the required privilege"
            ),
            @OpenApiResponse(
                status = "404",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "No such clan"
            )
        },
        path = "/api/v1/admin/clans",
        methods = HttpMethod.POST
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireModeration(ctx, session)) {
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        String reason = ApiAuth.stringField(body, "reason");
        if (reason == null || reason.length() > MAX_REASON_LENGTH) {
            ApiAuth.badRequest(ctx, "A reason of 1-" + MAX_REASON_LENGTH + " characters is required.");
            return;
        }

        String action = ApiAuth.stringField(body, "action");

        try {
            int clanId = ClanService.idField(body, "clan_id");

            switch (action == null ? "" : action) {
                case "update" -> AdminActions.updateClan(session.getUserId(), clanId,
                        ClanService.Changes.of(body), reason.trim());
                case "transfer" -> AdminActions.transferClan(session.getUserId(), clanId,
                        ClanService.idField(body, "user_id"), reason.trim());
                case "disband" -> AdminActions.disbandClan(session.getUserId(), clanId, reason.trim());
                default -> throw new ClanService.Refusal(400, "An action is required: update, transfer or disband.");
            }

            ctx.json(ApiAuth.success());
        } catch (ClanService.Refusal refusal) {
            ctx.status(refusal.status).json(ApiPagination.error(refusal.getMessage()));
        }
    }
}
