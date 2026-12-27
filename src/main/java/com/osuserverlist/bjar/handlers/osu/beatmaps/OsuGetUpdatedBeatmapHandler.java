package com.osuserverlist.bjar.handlers.osu.beatmaps;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.osu.BssStorage;
import com.osuserverlist.bjar.repos.BeatmapRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * Serves the newest .osu file for a single difficulty.
 *
 * <p>Serves local copies (e.g. BSS or cached difficulties) from {@code data/maps}
 * when available, otherwise redirects to osu! itself.</p>
 */
@Host("osu.")
@Path("/web/maps/{filename}")
@HttpMethod("GET")
public class OsuGetUpdatedBeatmapHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) throws Exception {
        String host = ctx.header("Host");

        if (host != null && host.equalsIgnoreCase("osu.ppy.sh")) {
            ctx.status(200).result("This server only supports the -devserver connection method.");
            return;
        }

        String filename = ctx.pathParam("filename");

        if (filename.isBlank()) {
            ctx.status(404).result("");
            return;
        }

        BeatmapEntity beatmap = BeatmapRepository.findByFilename(filename);
        if (beatmap != null && beatmap.getId() != null) {
            java.nio.file.Path local = BssStorage.beatmapPath(beatmap.getId());
            if (Files.exists(local)) {
                ctx.contentType("application/octet-stream");
                ctx.result(Files.readAllBytes(local));
                return;
            }
        }

        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");

        ctx.status(301)
                .header("Location", "https://osu.ppy.sh/web/maps/" + encoded)
                .result("");
    }
}
