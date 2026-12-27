package com.osuserverlist.bjar.handlers.api.admin;

import java.util.Locale;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.LogRepository;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * POST /api/v1/admin/appeals/resolve — approve or reject an open appeal.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/appeals/resolve")
@WebEngine.HttpMethod("POST")
public final class AppealsResolveHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireModeration(ctx, session)) {
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        int appealId = ApiAuth.intField(body, "id");
        if (appealId == Integer.MIN_VALUE) {
            ApiAuth.badRequest(ctx, "A numeric id is required.");
            return;
        }

        String decision = ApiAuth.stringField(body, "decision");
        if (decision == null) {
            ApiAuth.badRequest(ctx, "A decision of approve or reject is required.");
            return;
        }
        decision = decision.trim().toLowerCase(Locale.ROOT);
        boolean approve = "approve".equals(decision);
        if (!approve && !"reject".equals(decision)) {
            ApiAuth.badRequest(ctx, "Decision must be approve or reject.");
            return;
        }

        String note = ApiAuth.stringField(body, "note");
        if (note == null) {
            note = "";
        } else if (note.length() > 512) {
            note = note.substring(0, 512);
        }

        SqlRow appeal = DB.sqlQuery("SELECT `id`, `user_id`, `status` FROM `appeals` WHERE `id` = :id")
                .setParameter("id", appealId)
                .findOne();
        if (appeal == null) {
            ApiAuth.notFound(ctx, "Appeal not found.");
            return;
        }
        if (!"open".equals(appeal.getString("status"))) {
            ApiAuth.badRequest(ctx, "This appeal has already been resolved.");
            return;
        }

        int userId = appeal.getInteger("user_id");
        int now = (int) (System.currentTimeMillis() / 1000L);
        String newStatus = approve ? "approved" : "rejected";

        int updated = DB.sqlUpdate(
                "UPDATE `appeals` SET `status` = :status, `staff_id` = :staffId, `staff_note` = :note, `updated_at` = :now "
                        + "WHERE `id` = :id AND `status` = 'open'")
                .setParameter("status", newStatus)
                .setParameter("staffId", session.getUserId())
                .setParameter("note", note)
                .setParameter("now", now)
                .setParameter("id", appealId)
                .execute();
        if (updated == 0) {
            ApiAuth.badRequest(ctx, "This appeal has already been resolved.");
            return;
        }

        if (approve) {
            String unrestrictReason = note.isBlank()
                    ? "Appeal #" + appealId + " approved."
                    : "Appeal #" + appealId + " approved: " + note;
            AdminActions.unrestrict(session.getUserId(), userId, unrestrictReason);
        }

        try {
            LogRepository.write(session.getUserId(), userId, "appeal",
                    (approve ? "Approved" : "Rejected") + " appeal #" + appealId
                            + (note.isBlank() ? "." : ": " + note));
        } catch (Exception ignored) {
        }

        Map<String, Object> response = ApiAuth.success();
        response.put("status_value", newStatus);
        ctx.json(response);
    }
}
