package com.osuserverlist.bjar.handlers.api.oauth;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.api.TokenStore;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;

/**
 * Bearer token authentication and request parsing for the v1 API.
 *
 * <p>The access token is taken from the {@code Authorization: Bearer} header, falling back to
 * the {@code bjar_access} cookie for browser clients that would rather not keep the token in
 * JavaScript. Either way the token is opaque: the identity and privileges behind it are read
 * from Redis and re-checked against the database on every request, so revoking someone's
 * rights takes effect immediately instead of when their token happens to expire.</p>
 */
public final class ApiAuth {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Told to every caller whose account has not logged into the game yet. */
    public static final String UNVERIFIED_MSG = "This account is not verified yet. "
            + "Log into the game once with it to finish signing up.";

    /** Read the caller's own identity. Granted to every token by default. */
    public static final String SCOPE_IDENTIFY = "identify";

    /** Acting on players: restricts, unrestricts, broadcasts, profile corrections. */
    public static final String SCOPE_MODERATION = "moderation";

    /** Acting on beatmaps: ranking, loving, disqualifying. */
    public static final String SCOPE_BEATMAPS = "beatmaps";

    /** Managing your own account: profile edits, email, password, deletion. */
    public static final String SCOPE_PROFILE = "profile";

    /** Acting on the server itself: handing out rights, wiping data, renaming accounts. */
    public static final String SCOPE_ADMIN = "admin";

    /** Extracts the access token from the Authorization header, or the access cookie. */
    public static String bearer(Context ctx) {
        String header = ctx.header("Authorization");

        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = header.substring(7).trim();

            if (!token.isEmpty()) {
                return token;
            }
        }

        return ctx.cookie(TokenStore.ACCESS_COOKIE);
    }

    /**
     * Resolves the caller's access token and refreshes its privileges from the database.
     *
     * <p>Writes {@code 401} and returns {@code null} when the request is not authenticated,
     * so handlers can simply {@code return} on a null result.</p>
     */
    public static OAuthToken require(Context ctx) {
        OAuthToken token = requireAllowUnverified(ctx);

        if (token == null) {
            return null;
        }

        // An account registered on the website is not a usable account yet. It is handed a
        // token pair right away so the browser has a session to sit in, but that token opens
        // nothing until the player has logged into the game once with it, which is the only
        // proof this side ever gets that the account belongs to whoever made it. The game
        // login sets VERIFIED, so this gate lifts itself the moment they connect.
        if (!isVerified(token.getPrivileges())) {
            unauthorized(ctx, "account_unverified", UNVERIFIED_MSG);
            return null;
        }

        return token;
    }

    /**
     * The same resolution as {@link #require(Context)} without the verification gate.
     *
     * <p>Reserved for the few endpoints an unverified account still has to be able to call:
     * asking who it is, and being told it is not verified yet. Everything else goes through
     * {@code require}.</p>
     */
    public static OAuthToken requireAllowUnverified(Context ctx) {
        OAuthToken token = identify(ctx);

        if (token == null) {
            return null;
        }

        if (!isUsable(token)) {
            unauthorized(ctx, "two_factor_required", "Send the code from your authenticator to "
                    + "/api/v1/me/2fa with the action 'verify' first.");
            return null;
        }

        return token;
    }

    /** Whether a token opens anything: one that still waits for an authenticator code does not. */
    static boolean isUsable(OAuthToken token) {
        return token != null && !token.isAwaitingCode();
    }

    /**
     * Whose token this is, even while it waits for an authenticator code.
     *
     * <p>Only for saying who is logging in and for checking the code itself. Everything else
     * goes through {@link #require(Context)}.
     */
    public static OAuthToken identify(Context ctx) {
        OAuthToken token = TokenStore.resolveAccess(bearer(ctx));

        if (token == null) {
            unauthorized(ctx, "invalid_token", "The access token is missing, expired or invalid.");
            return null;
        }

        UserEntity user = UserRepository.findById(token.getUserId());

        if (user == null) {
            TokenStore.revokeAccess(token.getToken());
            unauthorized(ctx, "invalid_token", "The access token is missing, expired or invalid.");
            return null;
        }

        // The stored copy is only a cache; the database is the source of truth.
        token.setPrivileges(user.getPrivileges());
        token.setUsername(user.getName());

        return token;
    }

    /**
     * Resolves the caller's token when the request carries one, and stays quiet when it does
     * not.
     *
     * <p>For public endpoints that answer staff differently: nobody is turned away, so a
     * visitor without a token simply gets the public answer, while a staff token also opens
     * what players are not shown. Unlike {@link #require(Context)} this writes no status,
     * because on those endpoints a missing token is not an error.
     */
    public static OAuthToken optional(Context ctx) {
        String bearer = bearer(ctx);

        if (bearer == null || bearer.isBlank()) {
            return null;
        }

        OAuthToken token = TokenStore.resolveAccess(bearer);

        if (!isUsable(token)) {
            return null;
        }

        UserEntity user = UserRepository.findById(token.getUserId());

        if (user == null) {
            return null;
        }

        // The same refresh require() does: the privileges come from the database rather than
        // from the copy cached when the token was handed out.
        token.setPrivileges(user.getPrivileges());
        token.setUsername(user.getName());

        return token;
    }

    /** Whether these privileges carry any of the four staff bits. */
    public static boolean isStaff(int privileges) {
        return Privileges.hasAny(privileges, Privileges.NOMINATOR, Privileges.MODERATOR,
                Privileges.ADMINISTRATOR, Privileges.DEVELOPER);
    }

    /** Whether an account has completed the in-game login that verifies it. */
    public static boolean isVerified(int privileges) {
        return Privileges.has(privileges, Privileges.VERIFIED);
    }

    /** Checks that the token was granted a scope. Writes {@code 403} when it was not. */
    public static boolean requireScope(Context ctx, OAuthToken token, String scope) {
        String granted = token.getScope();

        if (granted != null) {
            for (String entry : granted.split("\\s+")) {
                if (entry.equalsIgnoreCase(scope)) {
                    return true;
                }
            }
        }

        ctx.status(403).header("WWW-Authenticate",
                "Bearer error=\"insufficient_scope\", scope=\"" + scope + "\"");
        ctx.json(ApiPagination.error("The token is missing the '" + scope + "' scope."));

        return false;
    }

    /** Ensures the caller holds at least one of the given privileges. */
    public static boolean requireAny(Context ctx, OAuthToken token, Privileges... privileges) {
        if (Privileges.hasAny(token.getPrivileges(), privileges)) {
            return true;
        }

        ctx.status(403).json(ApiPagination.error("Insufficient privileges."));

        return false;
    }

    /** Ensures the caller holds one specific privilege. Writes {@code 403} when they do not. */
    public static boolean requirePrivilege(Context ctx, OAuthToken token, Privileges privilege) {
        if (Privileges.has(token.getPrivileges(), privilege)) {
            return true;
        }

        ctx.status(403).json(ApiPagination.error("This action requires the "
                + privilege.name().toLowerCase(Locale.ROOT) + " privilege."));

        return false;
    }

    /**
     * Checks one capability: the token must carry {@code scope} and the account behind it must
     * hold {@code privilege}.
     *
     * <p>Capabilities are not a ladder. Moderating players says nothing about beatmaps, and
     * being an administrator does not quietly include either of them. Someone who needs two
     * capabilities is given two privileges, which is exactly how the in-game side already
     * works: the privilege field is a bitmask, not a rank.</p>
     */
    public static boolean requirePermission(Context ctx, OAuthToken token, String scope,
            Privileges privilege) {
        return requireScope(ctx, token, scope) && requirePrivilege(ctx, token, privilege);
    }

    /**
     * Changing your own account.
     *
     * <p>The privilege checked here is {@code UNRESTRICTED}, which every ordinary account
     * holds and a restricted one does not. Restricted players can still read their own data
     * and delete nothing but their session; they cannot quietly rewrite their profile.</p>
     */
    public static boolean requireProfile(Context ctx, OAuthToken token) {
        return requirePermission(ctx, token, SCOPE_PROFILE, Privileges.UNRESTRICTED);
    }

    /** Acting on players: restrict, unrestrict, alert, profile corrections. */
    public static boolean requireModeration(Context ctx, OAuthToken token) {
        return requirePermission(ctx, token, SCOPE_MODERATION, Privileges.MODERATOR);
    }

    /** Acting on beatmaps: this is the nominators' job, not the moderators'. */
    public static boolean requireNominator(Context ctx, OAuthToken token) {
        return requirePermission(ctx, token, SCOPE_BEATMAPS, Privileges.NOMINATOR);
    }

    /** Acting on the server: handing out rights, wiping data, renaming accounts. */
    public static boolean requireAdmin(Context ctx, OAuthToken token) {
        return requirePermission(ctx, token, SCOPE_ADMIN, Privileges.ADMINISTRATOR);
    }

    /**
     * Looking at the machine: memory, threads, load.
     *
     * <p>Deliberately its own capability rather than a corner of the administrator one. Knowing
     * how hot the box is running is not the same job as deciding who is allowed to play on it,
     * and the person who needs the graphs is usually not the person handing out bans.</p>
     */
    public static boolean requireDeveloper(Context ctx, OAuthToken token) {
        return requirePermission(ctx, token, SCOPE_ADMIN, Privileges.DEVELOPER);
    }

    /** How the server looks: its name, pictures and messages. Either of the two groups that run it may decide that. */
    public static boolean requireCustomization(Context ctx, OAuthToken token) {
        return requireScope(ctx, token, SCOPE_ADMIN)
                && requireAny(ctx, token, Privileges.ADMINISTRATOR, Privileges.DEVELOPER);
    }

    /**
     * Opening the panel at all.
     *
     * <p>Any single staff capability is enough to get through the door; which rooms are then
     * lit up is decided per section. This exists so that the sidebar can be built for the
     * caller instead of the caller guessing which links will 403.</p>
     */
    public static boolean requireStaff(Context ctx, OAuthToken token) {
        return requireAny(ctx, token, Privileges.TOURNEY_MANAGER, Privileges.NOMINATOR, Privileges.MODERATOR,
                Privileges.ADMINISTRATOR, Privileges.DEVELOPER);
    }

    /** Writes an OAuth2 style {@code 401}. */
    public static void unauthorized(Context ctx, String error, String description) {
        ctx.status(401).header("WWW-Authenticate",
                "Bearer error=\"" + error + "\", error_description=\"" + description + "\"");
        ctx.json(ApiPagination.error(description));
    }

    /**
     * Parses the JSON request body.
     *
     * <p>Writes {@code 400} and returns {@code null} when the body is missing or malformed.</p>
     */
    public static JsonNode body(Context ctx) {
        String raw = ctx.body();

        if (raw == null || raw.isBlank()) {
            ctx.status(400).json(ApiPagination.error("A JSON body is required."));
            return null;
        }

        try {
            JsonNode node = MAPPER.readTree(raw);

            if (node == null || !node.isObject()) {
                ctx.status(400).json(ApiPagination.error("The request body must be a JSON object."));
                return null;
            }

            return node;
        } catch (Exception e) {
            ctx.status(400).json(ApiPagination.error("The request body is not valid JSON."));
            return null;
        }
    }

    /** Reads a required integer field, or {@code Integer.MIN_VALUE} when absent. */
    public static int intField(JsonNode body, String name) {
        JsonNode node = body.get(name);

        if (node == null || !node.canConvertToInt()) {
            return Integer.MIN_VALUE;
        }

        return node.asInt();
    }

    /** Reads a string field, or {@code null} when absent or empty. */
    public static String stringField(JsonNode body, String name) {
        JsonNode node = body.get(name);

        if (node == null || !node.isTextual()) {
            return null;
        }

        String value = node.asText();

        return value.isBlank() ? null : value;
    }

    /** Reads a boolean field, falling back when absent. */
    public static boolean booleanField(JsonNode body, String name, boolean fallback) {
        JsonNode node = body.get(name);

        if (node == null || !node.isBoolean()) {
            return fallback;
        }

        return node.asBoolean();
    }

    /** Standard success body: {@code { "status": "success", ... }}. */
    public static Map<String, Object> success() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "success");
        return body;
    }

    /** Writes {@code 400} with a message and returns {@code false}, for use in guards. */
    public static boolean badRequest(Context ctx, String message) {
        ctx.status(400).json(ApiPagination.error(message));
        return false;
    }

    /** Writes {@code 404} with a message. */
    public static void notFound(Context ctx, String message) {
        ctx.status(404).json(ApiPagination.error(message));
    }
}
