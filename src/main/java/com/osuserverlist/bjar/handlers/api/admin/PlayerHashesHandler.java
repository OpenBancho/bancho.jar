package com.osuserverlist.bjar.handlers.api.admin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jetbrains.annotations.NotNull;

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
 * GET /api/v1/admin/player/hashes?id=<userId> — client hardware hashes and linked accounts.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/player/hashes")
@WebEngine.HttpMethod("GET")
public final class PlayerHashesHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireModeration(ctx, session)) {
            return;
        }

        int userId = ApiPagination.intParam(ctx, "id", 0);
        if (userId <= 0) {
            ApiAuth.badRequest(ctx, "A valid numeric id query parameter is required.");
            return;
        }

        List<SqlRow> rows = DB.sqlQuery(
                "SELECT `osupath`, `adapters`, `uninstall_id`, `disk_serial`, `latest_time`, `occurrences` "
                        + "FROM `client_hashes` WHERE `userid` = :uid ORDER BY `latest_time` DESC")
                .setParameter("uid", userId)
                .findList();

        List<Map<String, Object>> hashes = new ArrayList<>(rows.size());
        Set<String> uninstallIds = new HashSet<>();
        Set<String> diskSerials = new HashSet<>();
        Set<String> adapters = new HashSet<>();

        for (SqlRow row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            String osupath = row.getString("osupath");
            String adapter = row.getString("adapters");
            String uninstall = row.getString("uninstall_id");
            String disk = row.getString("disk_serial");

            item.put("osupath", osupath);
            item.put("adapters", adapter);
            item.put("uninstall_id", uninstall);
            item.put("disk_serial", disk);
            item.put("latest_time", row.getString("latest_time"));
            item.put("occurrences", row.getInteger("occurrences"));
            hashes.add(item);

            addIfUseful(uninstallIds, uninstall);
            addIfUseful(diskSerials, disk);
            addIfUseful(adapters, adapter);
        }

        Map<Integer, Set<String>> matchedReasons = new LinkedHashMap<>();
        matchField(matchedReasons, userId, "uninstall_id", uninstallIds);
        matchField(matchedReasons, userId, "disk_serial", diskSerials);
        matchField(matchedReasons, userId, "adapters", adapters);

        Map<Integer, String> names = AdminPresenter.names(matchedReasons.keySet());
        List<Map<String, Object>> linked = new ArrayList<>(matchedReasons.size());
        for (Map.Entry<Integer, Set<String>> entry : matchedReasons.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", entry.getKey());
            item.put("name", names.getOrDefault(entry.getKey(), "?"));
            item.put("matched", new ArrayList<>(entry.getValue()));
            linked.add(item);
        }

        Map<String, Object> response = ApiAuth.success();
        response.put("hashes", hashes);
        response.put("linked_accounts", linked);
        ctx.json(response);
    }

    private static void addIfUseful(Set<String> set, String value) {
        if (value != null && !value.isBlank()) {
            set.add(value);
        }
    }

    private static void matchField(Map<Integer, Set<String>> matched, int userId, String column, Set<String> values) {
        if (values.isEmpty()) {
            return;
        }
        List<SqlRow> matches = DB.sqlQuery(
                "SELECT DISTINCT `userid` FROM `client_hashes` WHERE `userid` <> :uid AND `" + column + "` IN (:vals)")
                .setParameter("uid", userId)
                .setParameter("vals", values)
                .findList();
        for (SqlRow row : matches) {
            Integer otherId = row.getInteger("userid");
            if (otherId != null) {
                matched.computeIfAbsent(otherId, k -> new HashSet<>()).add(column);
            }
        }
    }
}
