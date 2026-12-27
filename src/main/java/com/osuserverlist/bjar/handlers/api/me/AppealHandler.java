package com.osuserverlist.bjar.handlers.api.me;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.UserRepository;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * GET/POST /api/v1/me/appeal — restriction appeals (deliberately allows restricted accounts).
 */
@Host({"api.", "server", ""})
@Path("/api/v1/me/appeal")
@WebEngine.HttpMethod({ "GET", "POST" })
public final class AppealHandler implements Handler {

    public static final int MIN_REASON_LENGTH = 20;
    public static final int MAX_REASON_LENGTH = 2000;

    /** Returns trimmed reason, or {@code null} when outside [20, 2000] chars. */
    public static String validateReason(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            return null;
        }
        return trimmed;
    }

    @Override
    public void handle(@NotNull Context ctx) {
        if ("GET".equalsIgnoreCase(ctx.method().name())) {
            list(ctx);
            return;
        }
        submit(ctx);
    }

    private void list(Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null) {
            return;
        }

        List<SqlRow> rows = DB.sqlQuery(
                "SELECT `id`, `user_id`, `reason`, `status`, `staff_id`, `staff_note`, `created_at`, `updated_at` "
                        + "FROM `appeals` WHERE `user_id` = :uid ORDER BY `id` DESC")
                .setParameter("uid", token.getUserId())
                .findList();

        List<Map<String, Object>> appeals = new ArrayList<>(rows.size());
        for (SqlRow row : rows) {
            appeals.add(toMap(row));
        }

        Map<String, Object> response = ApiAuth.success();
        response.put("appeals", appeals);
        response.put("latest", appeals.isEmpty() ? null : appeals.getFirst());
        ctx.json(response);
    }

    private void submit(Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null) {
            return;
        }

        UserEntity user = UserRepository.findById(token.getUserId());
        if (user == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        if (Privileges.has(user.getPrivileges(), Privileges.UNRESTRICTED)) {
            ApiAuth.badRequest(ctx, "Only restricted accounts can submit an appeal.");
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        String reason = validateReason(ApiAuth.stringField(body, "reason"));
        if (reason == null) {
            ApiAuth.badRequest(ctx, "Appeal reason must be between 20 and 2000 characters.");
            return;
        }

        SqlRow open = DB.sqlQuery(
                "SELECT `id` FROM `appeals` WHERE `user_id` = :uid AND `status` = 'open' LIMIT 1")
                .setParameter("uid", user.getId())
                .findOne();
        if (open != null) {
            ApiAuth.badRequest(ctx, "You already have an open appeal.");
            return;
        }

        int now = (int) (System.currentTimeMillis() / 1000L);
        DB.sqlUpdate("INSERT INTO `appeals` (`user_id`, `reason`, `status`, `staff_id`, `staff_note`, `created_at`, `updated_at`) "
                + "VALUES (:uid, :reason, 'open', 0, '', :now, :now)")
                .setParameter("uid", user.getId())
                .setParameter("reason", reason)
                .setParameter("now", now)
                .execute();

        SqlRow created = DB.sqlQuery(
                "SELECT `id`, `user_id`, `reason`, `status`, `staff_id`, `staff_note`, `created_at`, `updated_at` "
                        + "FROM `appeals` WHERE `user_id` = :uid ORDER BY `id` DESC LIMIT 1")
                .setParameter("uid", user.getId())
                .findOne();

        Map<String, Object> response = ApiAuth.success();
        response.put("appeal", created == null ? null : toMap(created));
        ctx.json(response);
    }

    public static Map<String, Object> toMap(SqlRow row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", row.getInteger("id"));
        map.put("user_id", row.getInteger("user_id"));
        map.put("reason", row.getString("reason"));
        map.put("status", row.getString("status"));
        map.put("staff_id", row.getInteger("staff_id"));
        map.put("staff_note", row.getString("staff_note"));
        map.put("created_at", row.getInteger("created_at"));
        map.put("updated_at", row.getInteger("updated_at"));
        return map;
    }
}
