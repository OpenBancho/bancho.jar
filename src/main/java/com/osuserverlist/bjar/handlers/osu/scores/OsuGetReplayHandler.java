package com.osuserverlist.bjar.handlers.osu.scores;

import java.io.File;
import java.nio.file.Files;

import org.jetbrains.annotations.NotNull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.ebean.DB;
import io.javalin.http.Context;
import io.javalin.http.Handler;

@Host("osu.")
@Path("/web/osu-getreplay.php")
@HttpMethod("GET")
public class OsuGetReplayHandler implements Handler {

    private static final Logger logger = LoggerFactory.getLogger(OsuGetReplayHandler.class);

    @Override
    public void handle(@NotNull Context ctx) throws Exception {
        Integer replayId = ctx.queryParamAsClass("c", Integer.class).required().get();
        String username = ctx.queryParam("u");
        String passwordHash = ctx.queryParam("h");
        String apiIdent = String.format("%s|%s", username, passwordHash);

        Player player = App.server.playerManager.getByApiIdent(apiIdent);

        if (player == null) {
            ctx.status(401).result("Invalid credentials.");
            return;
        }

        File replayFile = App.replaysDir().resolve(replayId + ".osr").toFile();
        if (Files.exists(replayFile.toPath())) {
            try {
                DB.sqlUpdate("UPDATE stats s JOIN scores sc ON sc.userid = s.id AND sc.mode = s.mode "
                        + "SET s.replay_views = s.replay_views + 1 WHERE sc.id = :id AND sc.userid <> :viewer")
                        .setParameter("id", replayId)
                        .setParameter("viewer", player.getId())
                        .execute();
                DB.sqlUpdate("INSERT INTO replay_views (user_id, month, count) SELECT sc.userid, DATE_FORMAT(UTC_DATE(), '%Y-%m-01'), 1 "
                        + "FROM scores sc WHERE sc.id = :id AND sc.userid <> :viewer ON DUPLICATE KEY UPDATE count = replay_views.count + 1")
                        .setParameter("id", replayId)
                        .setParameter("viewer", player.getId())
                        .execute();
            } catch (Exception e) {
                logger.debug("Could not increment replay_views for score {}: {}", replayId, e.getMessage());
            }
            ctx.contentType("application/octet-stream");
            ctx.result(Files.readAllBytes(replayFile.toPath()));
        } else {
            ctx.status(404).result("File not found.");
        }
    }

}
