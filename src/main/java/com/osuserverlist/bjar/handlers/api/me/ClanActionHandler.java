package com.osuserverlist.bjar.handlers.api.me;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.api.ApiPagination;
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

import static com.osuserverlist.bjar.handlers.api.me.MeSupport.logger;

/** POST /api/v1/me/clan: everything a player can do with clans, chosen by the action field. */
@Host({"api.", "server", ""})
@Path("/api/v1/me/clan")
@WebEngine.HttpMethod("POST")
public final class ClanActionHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Make, join or run a clan",
        description = "create (name, tag, description), update (name, tag, description, open, flag: null to remove the picture), request and cancel (clan_id), accept, decline, kick, promote, demote and transfer (user_id), leave, disband. Requires the profile scope and an unrestricted account.",
        tags = { "Me" },
        headers = {
            @OpenApiParam(
                name = "Authorization",
                description = "Bearer access token. May be omitted when the bjar_access cookie is sent."
            )
        },
        requestBody =
            @OpenApiRequestBody(
                required = true,
                content = { @OpenApiContent(from = ApiDto.ClanActionRequest.class) }
            ),
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.ClanActionResponse.class) },
                description = "Done; clan_id is the clan it was about"
            ),
            @OpenApiResponse(
                status = "400",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "Missing or invalid field, or a state the action does not apply to"
            ),
            @OpenApiResponse(
                status = "401",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "Missing, expired or revoked access token"
            ),
            @OpenApiResponse(
                status = "403",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "The token lacks the profile scope, the account is restricted, or the role in the clan does not allow it"
            ),
            @OpenApiResponse(
                status = "404",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "No such clan, member or request"
            )
        },
        path = "/api/v1/me/clan",
        methods = HttpMethod.POST
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireProfile(ctx, token)) {
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        String action = ApiAuth.stringField(body, "action");
        if (action == null) {
            ApiAuth.badRequest(ctx, "An action is required, for example create, request or leave.");
            return;
        }

        try {
            int clanId = run(action, token.getUserId(), body);
            logger.info("User <{}> did <{}> on clan <{}>", token.getUserId(), action, clanId);

            Map<String, Object> answer = ApiAuth.success();
            answer.put("clan_id", clanId);
            ctx.json(answer);
        } catch (ClanService.Refusal refusal) {
            ctx.status(refusal.status).json(ApiPagination.error(refusal.getMessage()));
        }
    }

    private static int run(String action, int userId, JsonNode body) {
        return switch (action) {
            case "create" -> ClanService.create(userId, body.path("name").asText(), body.path("tag").asText(),
                    body.path("description").asText());
            case "update" -> ClanService.update(userId, ClanService.Changes.of(body));
            case "request" -> ClanService.request(userId, ClanService.idField(body, "clan_id"));
            case "cancel" -> ClanService.cancel(userId, ClanService.idField(body, "clan_id"));
            case "accept" -> ClanService.accept(userId, ClanService.idField(body, "user_id"));
            case "decline" -> ClanService.decline(userId, ClanService.idField(body, "user_id"));
            case "kick" -> ClanService.kick(userId, ClanService.idField(body, "user_id"));
            case "promote" -> ClanService.promote(userId, ClanService.idField(body, "user_id"));
            case "demote" -> ClanService.demote(userId, ClanService.idField(body, "user_id"));
            case "transfer" -> ClanService.transfer(userId, ClanService.idField(body, "user_id"));
            case "leave" -> ClanService.leave(userId);
            case "disband" -> ClanService.disband(userId);
            default -> throw new ClanService.Refusal(400, "Unknown action: " + action + ".");
        };
    }
}
