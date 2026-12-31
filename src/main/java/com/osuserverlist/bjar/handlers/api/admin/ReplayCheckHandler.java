package com.osuserverlist.bjar.handlers.api.admin;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.database.ScoreEntity;
import com.osuserverlist.bjar.modules.api.OAuthToken;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.render.BestReplayService;
import com.osuserverlist.bjar.modules.render.OsrReplay;
import com.osuserverlist.bjar.modules.render.OsuMap;
import com.osuserverlist.bjar.modules.replay.Counts;
import com.osuserverlist.bjar.modules.replay.ReplayCheck;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.repos.ScoreRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * GET /api/v1/admin/replay-check?id=: plays the replay of a taiko, catch or mania score against its map and shows what came out next to
 * what the game sent. For moderators; nothing follows from it by itself.
 */
@Host({"api.", "server", ""})
@Path("/api/v1/admin/replay-check")
@WebEngine.HttpMethod("GET")
public final class ReplayCheckHandler implements Handler {

    private static final Logger logger = LoggerFactory.getLogger(ReplayCheckHandler.class);

    @Override
    public void handle(@NotNull Context ctx) throws Exception {
        OAuthToken session = ApiAuth.require(ctx);
        if (session == null || !ApiAuth.requireModeration(ctx, session)) {
            return;
        }
        ScoreEntity score = ScoreRepository.findById(ApiPagination.intParam(ctx, "id", 0));
        java.nio.file.Path file = score == null ? null : Paths.get("data", "replays", score.getId() + ".osr");
        if (file == null || !Files.isRegularFile(file)) {
            ApiAuth.notFound(ctx, "This score has no replay.");
            return;
        }
        BeatmapEntity beatmap = BeatmapRepository.findByMd5(score.getMapMd5());
        byte[] osu = beatmap == null ? null : BestReplayService.findOsu(beatmap, null);
        if (osu == null) {
            ApiAuth.badRequest(ctx, "The server does not have this version of the map.");
            return;
        }
        OsuMap map = OsuMap.parse(osu);
        String problem = ReplayCheck.problem(score.getMode(), score.getMods(), map);
        if (problem != null) {
            ApiAuth.badRequest(ctx, problem);
            return;
        }
        Counts claimed = new Counts(score.getN300(), score.getN100(), score.getN50(), score.getNgeki(), score.getNkatu(), score.getNmiss());
        ReplayCheck.Outcome outcome;
        try {
            OsrReplay replay = OsrReplay.parseStored(Files.readAllBytes(file), score.getMods());
            if (replay.frames.isEmpty()) {
                ApiAuth.badRequest(ctx, "The replay is empty.");
                return;
            }
            outcome = ReplayCheck.run(score.getMode(), score.getMods(), score.getLazerScore() > 0, map, replay, claimed);
        } catch (java.io.IOException | RuntimeException e) {
            logger.warn("The replay of score {} cannot be read", score.getId(), e);
            ApiAuth.badRequest(ctx, "The replay cannot be read.");
            return;
        }
        Map<String, Object> body = ApiAuth.success();
        body.put("claimed", counts(claimed, score.getMode()));
        body.put("found", counts(outcome.found(), score.getMode()));
        body.put("shift", outcome.shift());
        body.put("error", outcome.error());
        body.put("unstable_rate", outcome.deviation());
        ctx.json(body);
    }

    /** With the names that fit the mode. Browsers would sort numbers like 300 and 50 anew. */
    private static Map<String, Object> counts(Counts counts, int mode) {
        Map<String, Object> map = new LinkedHashMap<>();
        switch (mode) {
            case 1 -> {
                map.put("Great", counts.n300());
                map.put("Good", counts.n100());
            }
            case 2 -> {
                map.put("Fruits", counts.n300());
                map.put("Drops", counts.n100());
                map.put("Droplets", counts.n50());
                map.put("Droplets missed", counts.katu());
            }
            default -> {
                map.put("Perfect", counts.geki());
                map.put("Great", counts.n300());
                map.put("Good", counts.katu());
                map.put("Ok", counts.n100());
                map.put("Meh", counts.n50());
            }
        }
        map.put("Misses", counts.miss());
        map.put("Accuracy", Math.round(counts.accuracy(mode) * 100) / 100.0);
        return map;
    }
}
