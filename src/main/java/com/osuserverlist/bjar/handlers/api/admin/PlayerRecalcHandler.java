package com.osuserverlist.bjar.handlers.api.admin;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.database.StatsEntity;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.ModeStats;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.datastore.Redis;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserStatsPacket;
import com.osuserverlist.bjar.repos.LogRepository;
import com.osuserverlist.bjar.repos.ScoreRepository;
import com.osuserverlist.bjar.repos.StatsRepository;
import com.osuserverlist.bjar.repos.UserRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * POST /api/v1/admin/player/recalc — recalculates weighted PP, accuracy, and Redis rank across modes 0..8.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/player/recalc")
@WebEngine.HttpMethod("POST")
public final class PlayerRecalcHandler implements Handler {

    private static final String LEADERBOARD_KEY = "bjar:leaderboard:";

    /** Shared helper for recalculating one user/mode pair (also used by {@link ScoreDeleteHandler}). */
    static boolean recalcUserMode(UserEntity user, int mode) {
        StatsEntity stats = StatsRepository.find(user.getId(), mode);
        if (stats == null) {
            return false;
        }

        double weightedPp = ScoreRepository.calculateWeightedPp(user.getId(), mode);
        double weightedAcc = ScoreRepository.calculateWeightedAccuracy(user.getId(), mode);
        int newPp = (int) Math.round(weightedPp);

        stats.setPp(newPp);
        stats.setAccuracy((float) weightedAcc);
        StatsRepository.update(stats);

        boolean unrestricted = Privileges.has(user.getPrivileges(), Privileges.UNRESTRICTED);
        try {
            if (unrestricted) {
                Redis.getClient().zadd(LEADERBOARD_KEY + mode, weightedPp, String.valueOf(user.getId()));
            } else {
                Redis.getClient().zrem(LEADERBOARD_KEY + mode, String.valueOf(user.getId()));
            }
        } catch (Exception ignored) {
        }

        Player live = App.server != null ? App.server.playerManager.getById(user.getId()) : null;
        if (live != null && mode >= 0 && mode < live.getModeStats().length && live.getModeStats()[mode] != null) {
            ModeStats ms = live.getModeStats()[mode];
            ms.setPp(newPp);
            ms.setAccuracy((float) weightedAcc);
            try {
                Long rank = Redis.getClient().zrevrank(LEADERBOARD_KEY + mode, String.valueOf(user.getId()));
                ms.setGlobalRank(rank != null ? Math.toIntExact(rank) + 1 : 0);
            } catch (Exception ignored) {
            }
            live.sendPacket(new UserStatsPacket(live));
        }

        return true;
    }

    @Override
    public void handle(@NotNull Context ctx) {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireModeration(ctx, session)) {
            return;
        }

        JsonNode body = ApiAuth.body(ctx);
        if (body == null) {
            return;
        }

        int userId = ApiAuth.intField(body, "id");
        if (userId == Integer.MIN_VALUE || userId <= 0) {
            ApiAuth.badRequest(ctx, "A valid numeric id is required.");
            return;
        }

        UserEntity user = UserRepository.findById(userId);
        if (user == null) {
            ApiAuth.notFound(ctx, "No such user.");
            return;
        }

        int updated = 0;
        for (int mode = 0; mode < AdminActions.MODE_COUNT; mode++) {
            if (recalcUserMode(user, mode)) {
                updated++;
            }
        }

        try {
            LogRepository.write(session.getUserId(), userId, "recalc",
                    "Recalculated stats across " + updated + " mode(s).");
        } catch (Exception ignored) {
        }

        Map<String, Object> response = ApiAuth.success();
        response.put("modes_updated", updated);
        ctx.json(response);
    }
}
