package com.osuserverlist.bjar.handlers.api.server;

import java.util.LinkedHashMap;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.modules.datastore.Redis;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.ebean.DB;
import io.javalin.http.Context;
import io.javalin.http.Handler;

/** GET /health: 200 when the server can work, 503 when the database or Redis does not answer. */
@Host({"api.", "server", ""})
@Path("/health")
@HttpMethod("GET")
public class HealthHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("database", works(() -> DB.sqlQuery("SELECT 1 AS one").findOne()));
        answer.put("redis", works(() -> Redis.getClient().ping()));
        ctx.header("Cache-Control", "no-store");
        ctx.status(answer.containsValue(false) ? 503 : 200).json(answer);
    }

    private static boolean works(Runnable question) {
        try {
            question.run();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
