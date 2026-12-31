package com.osuserverlist.bjar.handlers.web;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.http.HttpStatus;

/** The game and links from osu! point to pages on the osu. subdomain. Here they are on the website, some under another name. */
@Host("osu.")
@Path({ "/", "/home", "/home/changelog", "/home/news", "/community/forums", "/u/{id}", "/users/{id}", "/users/{id}/{mode}", "/b/{id}",
        "/beatmaps/{id}", "/s/{id}", "/beatmapsets", "/beatmapsets/{id}", "/scores/{id}", "/scores/{mode}/{id}",
        "/rankings/{mode}/{type}", "/multiplayer/rooms", "/wiki/<page>", "/p/{page}" })
@HttpMethod("GET")
public final class WebsiteRedirectHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) {
        ctx.redirect("https://" + App.server.enviromentConfig.getDomain() + page(ctx.path()), HttpStatus.FOUND);
    }

    /** Where the website has what osu! has at this address. */
    static String page(String path) {
        String[] parts = path.split("/");
        String id = parts.length > 2 ? parts[2] : "";
        return switch (parts.length > 1 ? parts[1] : "") {
            case "u", "users" -> "/u/" + id;
            case "b", "beatmaps" -> "/b/" + id;
            case "s" -> "/s/" + id;
            case "beatmapsets" -> id.isEmpty() ? "/beatmaps" : "/beatmapsets/" + id;
            case "scores" -> "/scores/" + parts[parts.length - 1];
            case "rankings" -> "/leaderboard";
            case "multiplayer" -> "/matches";
            case "wiki" -> path;
            case "home" -> id.equals("changelog") || id.equals("news") ? "/" + id : "/";
            default -> "/";
        };
    }
}
