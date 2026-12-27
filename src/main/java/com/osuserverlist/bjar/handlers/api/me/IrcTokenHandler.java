package com.osuserverlist.bjar.handlers.api.me;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

import static com.osuserverlist.bjar.handlers.api.me.MeSupport.confirmPassword;
import static com.osuserverlist.bjar.handlers.api.me.MeSupport.requireSecondFactor;

/**
 * GET/POST /api/v1/me/irc_token — manages the IRC token used by 2FA-enabled accounts.
 * Stored as a SHA-256 hex hash in {@code users.irc_token}.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/me/irc_token")
@WebEngine.HttpMethod({ "GET", "POST" })
public final class IrcTokenHandler implements Handler {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    public static String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    public static String hashToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.trim().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static boolean matchesToken(String raw, String storedHash) {
        if (raw == null || raw.isBlank() || storedHash == null || storedHash.isBlank()) {
            return false;
        }
        byte[] a = hashToken(raw).getBytes(StandardCharsets.UTF_8);
        byte[] b = storedHash.trim().toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    @Override
    public void handle(@NotNull Context ctx) {
        if ("GET".equalsIgnoreCase(ctx.method().name())) {
            status(ctx);
            return;
        }
        change(ctx);
    }

    private void status(Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireScope(ctx, token, ApiAuth.SCOPE_IDENTIFY)) {
            return;
        }

        UserEntity user = UserRepository.findById(token.getUserId());
        if (user == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        Map<String, Object> response = ApiAuth.success();
        response.put("has_token", user.getIrcToken() != null && !user.getIrcToken().isBlank());
        ctx.json(response);
    }

    private void change(Context ctx) {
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
            ApiAuth.badRequest(ctx, "An action is required: generate or revoke.");
            return;
        }

        UserEntity user = confirmPassword(ctx, token, body);
        if (user == null || !requireSecondFactor(ctx, user, body)) {
            return;
        }

        switch (action) {
            case "generate" -> {
                String raw = generateToken();
                user.setIrcToken(hashToken(raw));
                UserRepository.save(user);
                Map<String, Object> response = ApiAuth.success();
                response.put("token", raw);
                ctx.json(response);
            }
            case "revoke" -> {
                user.setIrcToken(null);
                UserRepository.save(user);
                Map<String, Object> response = ApiAuth.success();
                response.put("has_token", false);
                ctx.json(response);
            }
            default -> ApiAuth.badRequest(ctx, "Unknown action: " + action + ".");
        }
    }
}
