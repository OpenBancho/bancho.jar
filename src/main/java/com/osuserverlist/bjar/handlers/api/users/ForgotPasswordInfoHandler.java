package com.osuserverlist.bjar.handlers.api.users;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.modules.account.SmtpMailer;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/** GET /api/v1/users/forgot-password: whether this server sends password links by email. If not, only staff can hand one out. */
@Host({"api.", "server", ""})
@Path("/api/v1/users/forgot-password")
@WebEngine.HttpMethod("GET")
public final class ForgotPasswordInfoHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        Map<String, Object> response = ApiAuth.success();
        response.put("available", SmtpMailer.isConfigured());
        ctx.json(response);
    }
}
