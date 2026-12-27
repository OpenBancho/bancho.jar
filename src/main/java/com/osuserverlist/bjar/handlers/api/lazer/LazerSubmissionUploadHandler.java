package com.osuserverlist.bjar.handlers.api.lazer;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.models.database.BssMapsetEntity;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.osu.BssStatusCode;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.models.osu.RankedStatus;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.osu.BeatmapSubmissionService;
import com.osuserverlist.bjar.modules.osu.BeatmapSubmissionService.BssException;
import com.osuserverlist.bjar.modules.osu.BssStorage;
import com.osuserverlist.bjar.modules.osu.LazerPackage;
import com.osuserverlist.bjar.repos.BssMapsetRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.http.UploadedFile;

/** /api/v1/lazer/beatmapsets/{id}: PUT brings the whole package, PATCH only the files that changed. */
@Host({"api.", "server", ""})
@Path("/api/v1/lazer/beatmapsets/{id}")
@HttpMethod({"PUT", "PATCH"})
public final class LazerSubmissionUploadHandler implements Handler {

    @Override
    public void handle(@NotNull Context ctx) throws Exception {
        UserEntity user = LazerSubmission.submitter(ctx);
        if (user == null) {
            return;
        }
        String id = ctx.pathParam("id");
        BssMapsetEntity mapset = id.matches("\\d{1,9}|1\\d{9}") ? BssMapsetRepository.findBySetId(Integer.parseInt(id)) : null;
        long uploaded = ctx.uploadedFiles().stream().mapToLong(UploadedFile::size).sum();
        try {
            if (mapset == null) {
                throw new BssException(BssStatusCode.ERROR);
            }
            if (!BeatmapSubmissionService.isEnabled()) {
                throw new BssException(BssStatusCode.DISABLED);
            }
            if (!Privileges.has(user.getPrivileges(), Privileges.UNRESTRICTED)) {
                throw new BssException(BssStatusCode.NO_PERMISSION);
            }
            if (!mapset.getCreatorId().equals(user.getId())) {
                throw new BssException(BssStatusCode.NOT_OWNER);
            }
            if (mapset.getStatus() >= RankedStatus.Ranked.getId()) {
                throw new BssException(BssStatusCode.ALREADY_RANKED);
            }
            if (uploaded > LazerSubmission.maxBytes()) {
                throw new BssException(BssStatusCode.INVALID_PACKAGE);
            }
            Map<String, byte[]> files = "PATCH".equals(ctx.req().getMethod()) ? patched(ctx, mapset.getSetId()) : whole(ctx);
            BeatmapSubmissionService.ingestFiles(mapset, user, files);
            ctx.status(204);
        } catch (BssException e) {
            LazerSubmission.fail(ctx, e);
        } catch (IOException e) {
            LazerSubmission.fail(ctx, 422, e.getMessage());
        }
    }

    private static Map<String, byte[]> whole(Context ctx) throws IOException {
        UploadedFile archive = ctx.uploadedFile("beatmapArchive");
        if (archive == null) {
            throw new IOException("The package is missing");
        }
        // Music and pictures hardly shrink in a zip, so twice the upload limit is plenty.
        return LazerPackage.unzip(archive.content().readAllBytes(), 2 * LazerSubmission.maxBytes());
    }

    private static Map<String, byte[]> patched(Context ctx, int setId) throws IOException {
        if (!BssStorage.hasOsz(setId, false)) {
            throw new IOException("There is no earlier upload of this set to change");
        }
        Map<String, byte[]> files = new LinkedHashMap<>(LazerPackage.unzip(BssStorage.readOsz(setId, false), Integer.MAX_VALUE));
        List<String> deleted = ctx.formParams("filesDeleted");
        for (String name : deleted) {
            files.remove(LazerPackage.nameOf(name));
        }
        for (UploadedFile file : ctx.uploadedFiles("filesChanged")) {
            files.put(LazerPackage.nameOf(file.filename()), file.content().readAllBytes());
        }
        if (files.values().stream().mapToLong(content -> content.length).sum() > 2 * LazerSubmission.maxBytes()) {
            throw new IOException("The package is too large");
        }
        return files;
    }
}
