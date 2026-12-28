package com.osuserverlist.bjar.handlers.api.me;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.clan.ClanFlags;
import com.osuserverlist.bjar.modules.clan.ClanService;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/** The picture of a clan, which osu!(lazer) shows beside the name of every member. Only the owner may change it. */
@Host({"api.", "server", ""})
@Path("/api/v1/me/clan/flag")
@WebEngine.HttpMethod("POST")
public final class ClanFlagHandler implements Handler {

    private static final int MAX_FILE_BYTES = 2 * 1024 * 1024;

    /** The shape the game draws it in. */
    private static final int ASPECT_WIDTH = 2;
    private static final int ASPECT_HEIGHT = 1;
    private static final int MIN_WIDTH = 60;
    private static final int MIN_HEIGHT = 30;
    private static final int MAX_OUTPUT_WIDTH = 480;

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken token = ApiAuth.require(ctx);
        if (token == null || !ApiAuth.requireProfile(ctx, token)) {
            return;
        }

        String contentType = ctx.contentType();
        if (contentType == null || !contentType.equalsIgnoreCase("image/png")) {
            ctx.status(415).json(ApiPagination.error("Only a PNG picture is accepted."));
            return;
        }

        if (ctx.contentLength() <= 0 || ctx.contentLength() > MAX_FILE_BYTES || ctx.bodyAsBytes().length > MAX_FILE_BYTES) {
            ctx.status(413).json(ApiPagination.error("The picture is too large (2 MB maximum)."));
            return;
        }

        try {
            int clanId = ClanService.ownedBy(token.getUserId());
            BufferedImage picture = PngPicture.read(ctx.bodyAsBytes(), MIN_WIDTH, MIN_HEIGHT, ASPECT_WIDTH, ASPECT_HEIGHT, MAX_OUTPUT_WIDTH);
            if (picture == null) {
                ctx.status(400).json(ApiPagination.error("The file is not a safe, valid PNG image."));
                return;
            }

            String filename = clanId + "-" + System.currentTimeMillis() + ".png";
            PngPicture.store(picture, ClanFlags.FOLDER, filename);
            String path = ClanFlags.PUBLIC_PREFIX + filename;
            ClanService.setFlag(token.getUserId(), path);

            Map<String, Object> response = ApiAuth.success();
            response.put("flag", path);
            ctx.header("Cache-Control", "no-store");
            ctx.json(response);
            MeSupport.logger.info("User <{}> changed the picture of clan <{}>", token.getUserId(), clanId);
        } catch (ClanService.Refusal refusal) {
            ctx.status(refusal.status).json(ApiPagination.error(refusal.getMessage()));
        } catch (IOException e) {
            MeSupport.logger.error("Could not store the picture of the clan of user <{}>", token.getUserId(), e);
            ctx.status(500).json(ApiPagination.error("Could not store the picture."));
        }
    }
}
