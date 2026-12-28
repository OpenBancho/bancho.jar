package com.osuserverlist.bjar.handlers.api.media;

import java.nio.file.Files;
import java.nio.file.Path;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.modules.clan.ClanFlags;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/** Serves the uploaded pictures of clans, next to the banners and badges of players. */
@Host({"api.", "server", ""})
@WebEngine.Path("/api/v1/clan_flag/{file}")
@HttpMethod("GET")
public final class ClanFlagImageHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) throws Exception {
        String filename = ctx.pathParam("file");
        Path file = filename.matches(ClanFlags.FILE_NAME) ? ClanFlags.FOLDER.resolve(filename) : null;

        if (file == null || !Files.isRegularFile(file)) {
            ctx.status(404).result("No such picture.");
            return;
        }

        ctx.contentType("image/png");
        // A new picture has a new address.
        ctx.header("Cache-Control", "public, max-age=604800, immutable");
        ctx.result(Files.readAllBytes(file));
    }
}
