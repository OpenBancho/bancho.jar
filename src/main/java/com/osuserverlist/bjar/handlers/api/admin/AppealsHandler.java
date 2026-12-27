package com.osuserverlist.bjar.handlers.api.admin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.me.AppealHandler;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * GET /api/v1/admin/appeals — paginated restriction appeal queue for moderators+.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/appeals")
@WebEngine.HttpMethod("GET")
public final class AppealsHandler implements Handler {

    private static final Set<String> VALID_STATUSES = Set.of("open", "approved", "rejected", "all");

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireModeration(ctx, session)) {
            return;
        }

        String status = ctx.queryParam("status");
        status = (status == null || status.isBlank()) ? "open" : status.trim().toLowerCase(Locale.ROOT);
        if (!VALID_STATUSES.contains(status)) {
            status = "open";
        }

        int offset = ApiPagination.offset(ctx);
        int limit = ApiPagination.limit(ctx);

        boolean filterStatus = !"all".equals(status);
        String countSql = filterStatus
                ? "SELECT COUNT(*) AS total FROM `appeals` WHERE `status` = :status"
                : "SELECT COUNT(*) AS total FROM `appeals`";
        var countQuery = DB.sqlQuery(countSql);
        if (filterStatus) {
            countQuery.setParameter("status", status);
        }
        SqlRow countRow = countQuery.findOne();
        long total = countRow == null || countRow.getLong("total") == null ? 0L : countRow.getLong("total");

        String listSql = (filterStatus
                ? "SELECT `id`, `user_id`, `reason`, `status`, `staff_id`, `staff_note`, `created_at`, `updated_at` "
                        + "FROM `appeals` WHERE `status` = :status ORDER BY `created_at` ASC, `id` ASC LIMIT :limit OFFSET :offset"
                : "SELECT `id`, `user_id`, `reason`, `status`, `staff_id`, `staff_note`, `created_at`, `updated_at` "
                        + "FROM `appeals` ORDER BY `created_at` DESC, `id` DESC LIMIT :limit OFFSET :offset");
        var listQuery = DB.sqlQuery(listSql)
                .setParameter("limit", limit)
                .setParameter("offset", offset);
        if (filterStatus) {
            listQuery.setParameter("status", status);
        }
        List<SqlRow> rows = listQuery.findList();

        Set<Integer> userIds = new HashSet<>();
        for (SqlRow row : rows) {
            userIds.add(row.getInteger("user_id"));
            int staffId = row.getInteger("staff_id");
            if (staffId > 0) {
                userIds.add(staffId);
            }
        }
        Map<Integer, String> names = AdminPresenter.names(userIds);

        List<Map<String, Object>> results = new ArrayList<>(rows.size());
        for (SqlRow row : rows) {
            Map<String, Object> item = AppealHandler.toMap(row);
            int uid = row.getInteger("user_id");
            int sid = row.getInteger("staff_id");
            item.put("username", names.getOrDefault(uid, "?"));
            item.put("staff_name", sid > 0 ? names.getOrDefault(sid, "?") : null);
            results.add(item);
        }

        ctx.json(ApiPagination.envelope(offset, limit, total, results));
    }
}
