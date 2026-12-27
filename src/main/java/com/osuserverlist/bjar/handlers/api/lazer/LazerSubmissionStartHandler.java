package com.osuserverlist.bjar.handlers.api.lazer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.osu.RankedStatus;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.osu.BeatmapSubmissionService;
import com.osuserverlist.bjar.modules.osu.BeatmapSubmissionService.BssException;
import com.osuserverlist.bjar.modules.osu.BeatmapSubmissionService.PreparedSubmission;
import com.osuserverlist.bjar.modules.osu.BssStorage;
import com.osuserverlist.bjar.modules.osu.LazerPackage;
import com.osuserverlist.bjar.repos.BssMapsetRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/** PUT /api/v1/lazer/beatmapsets: gives a set and its difficulties their ids, before the upload. */
@Host({"api.", "server", ""})
@Path("/api/v1/lazer/beatmapsets")
@HttpMethod("PUT")
public final class LazerSubmissionStartHandler implements Handler {

    private static final int MAX_DIFFICULTIES = 128;

    @Override
    public void handle(@NotNull Context ctx) throws Exception {
        UserEntity user = LazerSubmission.submitter(ctx);
        JsonNode body = user == null ? null : ApiAuth.body(ctx);
        if (body == null) {
            return;
        }
        int setId = body.path("beatmapset_id").asInt(0);
        // Every set on osu.ppy.sh has an id too, and keeps it when a player edits it.
        if (setId > 0 && !BssMapsetRepository.exists(setId)) {
            LazerSubmission.fail(ctx, 422, "This beatmap set was not submitted to this server, so it cannot be updated here.");
            return;
        }
        List<Long> ids = new ArrayList<>();
        body.path("beatmaps_to_keep").forEach(id -> ids.add(id.asLong()));
        int create = body.path("beatmaps_to_create").asInt(0);
        if (create < 0 || ids.size() + create < 1 || ids.size() + (long) create > MAX_DIFFICULTIES) {
            LazerSubmission.fail(ctx, 422, "A set has between 1 and " + MAX_DIFFICULTIES + " difficulties.");
            return;
        }
        List<Long> kept = List.copyOf(ids);
        for (int i = 0; i < create; i++) {
            ids.add(0L);
        }

        try {
            PreparedSubmission prepared = BeatmapSubmissionService.prepare(user, setId, ids);
            // The client keeps the ids it named. It would stop with an error about a difficulty that got another one.
            if (!prepared.beatmapIds().containsAll(kept)) {
                LazerSubmission.fail(ctx, 422, "A difficulty of this set belongs to another beatmap set.");
                return;
            }
            prepared.mapset().setStatus(
                    ("WIP".equals(body.path("target").asText()) ? RankedStatus.WIP : RankedStatus.Pending).getId());
            BssMapsetRepository.save(prepared.mapset());

            int id = prepared.mapset().getSetId();
            List<Map<String, String>> files = new ArrayList<>();
            if (BssStorage.hasOsz(id, false)) {
                LazerPackage.unzip(BssStorage.readOsz(id, false), Integer.MAX_VALUE).forEach((name, content) -> files.add(
                        Map.of("filename", name, "sha2_hash", LazerPackage.sha256(content))));
            }
            ctx.json(Map.of("beatmapset_id", id, "beatmap_ids", prepared.beatmapIds(), "files", files));
        } catch (BssException e) {
            LazerSubmission.fail(ctx, e);
        }
    }
}
