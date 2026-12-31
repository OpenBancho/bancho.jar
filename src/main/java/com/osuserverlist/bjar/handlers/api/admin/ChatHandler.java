package com.osuserverlist.bjar.handlers.api.admin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.chat.ChatLog;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.ebean.SqlRow;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** GET /api/v1/admin/chat - what was written in the public channels in the last days, newest first. */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/chat")
@HttpMethod("GET")
public final class ChatHandler implements Handler {

    @Override
    @OpenApi(
        summary = "List public chat messages",
        description = "The messages of the public channels, newest first. They are deleted after CHAT_LOG_DAYS days. "
                + "Requires the moderation scope and the MODERATOR privilege.",
        tags = { "Administration" },
        queryParams = {
            @OpenApiParam(name = "channel", type = String.class, description = "Only this channel, for example #osu."),
            @OpenApiParam(name = "name", type = String.class, description = "Part of the name of the writer."),
            @OpenApiParam(name = "q", type = String.class, description = "Part of the message."),
            @OpenApiParam(name = "offset", type = Integer.class, description = "Zero-based offset (default 0)."),
            @OpenApiParam(name = "limit", type = Integer.class, description = "Maximum rows, 1-100 (default 50).")
        },
        responses = {
            @OpenApiResponse(status = "200", description = "Paginated messages"),
            @OpenApiResponse(status = "401", description = "Missing, expired or revoked access token"),
            @OpenApiResponse(status = "403", description = "The account lacks the required privilege")
        },
        path = "/api/v1/admin/chat"
    )
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireModeration(ctx, session)) {
            return;
        }

        int offset = ApiPagination.offset(ctx);
        int limit = ApiPagination.limit(ctx);
        List<SqlRow> rows = ChatLog.find(filter(ctx, "channel"), filter(ctx, "name"), filter(ctx, "q"), offset, limit);

        List<Map<String, Object>> results = new ArrayList<>();
        for (SqlRow row : rows) {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("id", row.getLong("id"));
            message.put("channel", row.getString("channel"));
            message.put("user_id", row.getInteger("user_id"));
            message.put("name", row.getString("name"));
            message.put("message", row.getString("message"));
            message.put("time", row.getTimestamp("sent_at").toLocalDateTime().toString());
            results.add(message);
        }

        Map<String, Object> answer = new LinkedHashMap<>(
                ApiPagination.envelope(offset, limit, rows.isEmpty() ? offset : rows.getFirst().getInteger("total"), results));
        answer.put("channels", ChatLog.channels());
        answer.put("days", ChatLog.days());
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(answer);
    }

    private static String filter(Context ctx, String name) {
        String value = ctx.queryParam(name);
        return value == null || value.isBlank() ? null : value.trim();
    }
}
