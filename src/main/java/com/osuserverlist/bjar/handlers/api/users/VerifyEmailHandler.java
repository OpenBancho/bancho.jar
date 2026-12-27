package com.osuserverlist.bjar.handlers.api.users;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.modules.account.EmailVerification;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/** POST /api/v1/users/verify-email: spends the link of a verification mail. The token is the credential. */
@Host({"api.", "server", ""})
@Path("/api/v1/users/verify-email")
@WebEngine.HttpMethod("POST")
public final class VerifyEmailHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }
        String token = ApiAuth.stringField(body, "token");
        if (token == null || !EmailVerification.confirm(token)) {
            ApiAuth.badRequest(ctx, "This link is no longer valid. Log in on the website to get a new one.");
            return;
        }
        ctx.json(ApiAuth.success());
    }
}
