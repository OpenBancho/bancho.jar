package com.osuserverlist.bjar.handlers.api.lazer;

import java.util.Map;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.datastore.Redis;
import com.osuserverlist.bjar.modules.osu.BeatmapSubmissionService.BssException;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;

/** What both requests of a submission from the lazer editor need. lazer.jar checks the player and passes the request on. */
final class LazerSubmission {

    private LazerSubmission() {
    }

    /**
     * lazer.jar puts a ticket into the Redis both servers share and sends it along, so no other key between them is needed. It works
     * once. @return who submits, or null after an answer was sent
     */
    static UserEntity submitter(Context ctx) {
        String ticket = ctx.header("X-Lazer-Ticket");
        String userId = ticket == null || ticket.isBlank() ? null : Redis.getClient().getDel("bjar:lazer-submission:" + ticket);
        UserEntity user = userId == null ? null : UserRepository.findById(Integer.parseInt(userId));
        if (user == null) {
            fail(ctx, 403, "This request did not come from lazer.jar.");
        }
        return user;
    }

    static long maxBytes() {
        return Math.max(1L, App.server.enviromentConfig.getBssMaxUploadSizeMb()) * 1024L * 1024L;
    }

    static void fail(Context ctx, BssException e) {
        switch (e.getCode()) {
            case ERROR -> fail(ctx, 500, e.getMessage());
            case NOT_OWNER, NO_PERMISSION, DISABLED -> fail(ctx, 403, e.getMessage());
            default -> fail(ctx, 422, e.getMessage());
        }
    }

    static void fail(Context ctx, int status, String message) {
        ctx.status(status).json(Map.of("error", message));
    }
}
