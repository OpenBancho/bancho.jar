package com.osuserverlist.bjar.handlers.api.me;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.account.DonorService;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * The cover picture at the top of a profile, uploaded rather than linked.
 *
 * <p>Same reasoning as the badge picture: a link would leave the banner at the
 * mercy of whatever host it points at, and would let one account decide what
 * every visitor of its profile fetches. The upload is decoded, bounded and
 * written out again as a fresh PNG, so nothing of the original file (name,
 * metadata, appended bytes, extra frames) survives.</p>
 *
 * <p>A banner is a supporter perk, so the same donor check as the badge guards
 * it, and the stored path is written straight onto the account.</p>
 */
@Host({"api.", "server", ""})
@Path("/api/v1/me/banner")
@WebEngine.HttpMethod("POST")
public final class BannerHandler implements Handler {

    /** A cover is a large picture, so it gets more room than a badge does. */
    private static final int MAX_FILE_BYTES = 4 * 1024 * 1024;

    /** Wider than the profile card ever gets, so it still looks sharp on 2x screens. */
    private static final int MAX_OUTPUT_WIDTH = 1600;

    /** Covers are wide strips: every picture is stored four times as wide as it is tall. */
    private static final int ASPECT_WIDTH = 4;

    private static final int ASPECT_HEIGHT = 1;

    private static final int MIN_WIDTH = 200;

    private static final int MIN_HEIGHT = 50;

    static final java.nio.file.Path BANNER_DIR =
            java.nio.file.Path.of("data", "assets", "banners").toAbsolutePath().normalize();

    /** Where the browser reads it back from; short enough for the 64 char column. */
    static final String PUBLIC_PREFIX = "/api/v1/banner/";

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireProfile(ctx, token)) {
            return;
        }

        UserEntity user = UserRepository.findById(token.getUserId());
        if (user == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        if (!DonorService.isDonor(user)) {
            ctx.status(403).json(ApiPagination.error("A profile banner is a supporter perk."));
            return;
        }

        String contentType = ctx.contentType();
        if (contentType == null || !contentType.equalsIgnoreCase("image/png")) {
            ctx.status(415).json(Map.of("status", "Only a PNG banner is accepted."));
            return;
        }

        long declared = ctx.contentLength();
        if (declared <= 0 || declared > MAX_FILE_BYTES) {
            tooLarge(ctx);
            return;
        }

        byte[] bytes = ctx.bodyAsBytes();
        if (bytes.length == 0 || bytes.length > MAX_FILE_BYTES) {
            tooLarge(ctx);
            return;
        }

        BufferedImage banner = PngPicture.read(bytes, MIN_WIDTH, MIN_HEIGHT, ASPECT_WIDTH, ASPECT_HEIGHT, MAX_OUTPUT_WIDTH);
        if (banner == null) {
            invalid(ctx);
            return;
        }

        String filename = user.getId() + ".png";

        try {
            PngPicture.store(banner, BANNER_DIR, filename);

            String path = PUBLIC_PREFIX + filename;

            user.setCustomBanner(path);
            UserRepository.save(user);

            ctx.header("Cache-Control", "no-store");

            Map<String, Object> response = ApiAuth.success();
            response.put("custom_banner", path);

            ctx.json(response);

            MeSupport.logger.info("User <{}> updated their profile banner from <{}>",
                    user.getId(), com.osuserverlist.bjar.modules.util.ClientIp.of(ctx));
        } catch (IOException e) {
            MeSupport.logger.error("Could not store the banner of user <{}>", user.getId(), e);
            ctx.status(500).json(Map.of("status", "Could not store the banner."));
        }
    }

    private static void tooLarge(Context ctx) {
        ctx.status(413).json(Map.of("status", "The banner is too large (4 MB maximum)."));
    }

    private static void invalid(Context ctx) {
        ctx.status(400).json(Map.of("status", "The file is not a safe, valid PNG image."));
    }
}
