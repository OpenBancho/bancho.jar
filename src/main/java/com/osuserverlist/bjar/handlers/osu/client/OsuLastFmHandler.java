package com.osuserverlist.bjar.handlers.osu.client;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.plugin.OnlinePlayer;

import io.javalin.http.Context;
import io.javalin.http.Handler;

@Host("osu.")
@Path("/web/lastfm.php")
@HttpMethod("GET")
public class OsuLastFmHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) throws Exception {
        String username = ctx.queryParam("us");
        String passwordHash = ctx.queryParam("ha");
        String flag = ctx.queryParam("b");

        Server server = App.server;

        Player player = server.playerManager.getByApiIdent(username + "|" + passwordHash);

        if (player == null) {
            ctx.status(401).result("Invalid credentials.");
            return;
        }

        if (flag == null || flag.isEmpty()) {
            ctx.result("");
            return;
        }

        // Normal beatmap ID, tell client to stop sending.
        if (flag.charAt(0) != 'a') {
            ctx.result("-3");
            return;
        }

        int flags = Integer.parseInt(flag.substring(1));

        // What the flags mean is decided by plugins; "-3" tells the client to stop sending them.
        ctx.result(server.plugins.clientFlags(new OnlinePlayer(player), flags) ? "-3" : "");
    }
}
