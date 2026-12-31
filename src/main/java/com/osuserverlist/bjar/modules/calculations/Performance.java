package com.osuserverlist.bjar.modules.calculations;

import com.osuserverlist.shared.pp.PpSystem;
import com.osuserverlist.shared.pp.PpPlay;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.models.essentials.Score;
import com.osuserverlist.bjar.modules.osu.OsuFileParser;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Calculates pp with the system that is active on this server. {@link PpSettings} keeps which one that is. */
public class Performance {

    private static final Logger logger = LoggerFactory.getLogger(Performance.class);

    private volatile PpSystem system;
    private volatile WebServicePerformanceCalculator webService;

    /**
     * Takes the value of {@code PP_CALCULATOR}: {@code ROSU_PP} (always the newest rosu-pp), {@code OSU_NATIVE}, {@code ROSU_PP_2025},
     * {@code OPPAI_NG} or {@code WEB_SERVICE@host:port}. Without one it is the default system.
     */
    public void loadCalculatorFromString(String provider) {
        String[] parts = provider == null ? new String[] { "" } : provider.strip().split("@", 2);
        if (parts[0].isBlank()) {
            system = PpSystem.DEFAULT;
            return;
        }
        for (PpSystem candidate : PpSystem.values()) {
            if (!candidate.envName.equalsIgnoreCase(parts[0].strip())) {
                continue;
            }
            if (candidate == PpSystem.WEB_SERVICE) {
                if (parts.length < 2 || parts[1].isBlank()) {
                    throw new IllegalArgumentException("WEB_SERVICE needs an address, e.g. WEB_SERVICE@localhost:8080");
                }
                webService = new WebServicePerformanceCalculator(parts[1].strip());
            }
            system = candidate;
            return;
        }
        throw new IllegalArgumentException("Unknown performance calculator provider: " + provider);
    }

    public PpSystem system() {
        return system;
    }

    void use(PpSystem next) {
        system = next;
    }

    /** Whether the system can be chosen. A web service needs its address in .env. */
    public boolean offers(PpSystem candidate) {
        return candidate == PpSystem.WEB_SERVICE ? webService != null : candidate.available();
    }

    /**
     * Performance points for a play, or zero when there is no beatmap file or the play cannot be calculated.
     */
    public double calculate(Score score, byte[] mapData) {
        try {
            return calculateOrFail(score, mapData);
        } catch (Exception e) {
            logger.warn("The pp of a play in mode <{}> with mods <{}> could not be calculated", score.getMode(), score.getMods(), e);
            return 0.0;
        }
    }

    /** Like {@link #calculate}, for a caller that would rather keep the old pp than store a zero. */
    public double calculateOrFail(Score score, byte[] mapData) throws Exception {
        PpSystem active = system;
        if (active == null) {
            throw new IllegalStateException("Performance calculator has not been loaded");
        }
        if (mapData == null || mapData.length == 0) {
            return 0.0;
        }
        // Like in lazer.jar, plays in osu!(lazer) do not go to the web service. It would not know what their mods are set to.
        if (active == PpSystem.WEB_SERVICE && score.getLazerScore() <= 0) {
            return webService.calculate(score, mapData);
        }
        return active.calculate(play(score), mapData);
    }

    /** What a play without misses would give. */
    public double calculate(int mode, int mods, double accuracy, byte[] mapData) {
        if (system == PpSystem.WEB_SERVICE) {
            Score score = new Score();
            score.setMode(mode);
            score.setMods(mods);
            score.setAccuracy(accuracy);
            OsuFileParser.ParsedBeatmap beatmap = OsuFileParser.parse(mapData);
            score.setMax_combo(beatmap.getMaxCombo());
            score.setN300(beatmap.getObjectCount());
            return webService.calculate(score, mapData);
        }
        try {
            return system.calculate(PpPlay.withAccuracy(vanilla(mode), mods, accuracy), mapData);
        } catch (Exception e) {
            logger.warn("The pp for an accuracy of <{}> could not be calculated", accuracy, e);
            return 0.0;
        }
    }

    static PpPlay play(Score score) {
        boolean lazer = score.getLazerScore() > 0;
        // The database rounds the accuracy. For osu!(stable) it follows from the hits, for osu!(lazer) also from slider ends.
        double accuracy = lazer ? score.getAccuracy() : AccuracyCalculator.calculateAccuracy(score);
        return new PpPlay(vanilla(score.getMode()), score.getMods(), lazer ? PpPlay.parseMods(score.getLazerMods()) : null, lazer,
                accuracy, score.getMax_combo(), score.getN300(), score.getN100(), score.getN50(), score.getNmiss(),
                score.getNgeki(), score.getNkatu(), lazer ? 0 : score.getScore());
    }

    /** Relax and Autopilot have numbers of their own, 4 to 6 and 8. */
    private static int vanilla(int mode) {
        return Math.floorMod(mode, 4);
    }

    public String getCalculatorClassName() {
        return system == null ? null : system.label();
    }

    public static interface IPerformanceCalculator {
        public double calculate(Score score, byte[] mapData);
    }

    public class WebServicePerformanceCalculator implements IPerformanceCalculator {

        // Shared, reused across calls — OkHttpClient is expensive to create per request
        private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build();

        private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
        private static final MediaType OSU_FILE = MediaType.parse("application/octet-stream");

        private final String endpoint;

        public WebServicePerformanceCalculator(String address) {
            // Allow either "host:port" (defaults to http) or a full scheme.
            String base = address.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")
                    ? address
                    : "http://" + address;

            // Strip any trailing slash, then append the calculation route.
            if (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            this.endpoint = base + "/calculate";
        }

        @Override
        public double calculate(Score s, byte[] mapData) {
            JSONObject scorePayload = new JSONObject()
                    .put("mode", s.getMode())
                    .put("mods", s.getMods())
                    .put("accuracy", s.getAccuracy())
                    .put("countMiss", s.getNmiss())
                    .put("maxCombo", s.getMax_combo())
                    .put("count300", s.getN300())
                    .put("count100", s.getN100())
                    .put("count50", s.getN50())
                    .put("countGeki", s.getNgeki())
                    .put("countKatu", s.getNkatu());

            RequestBody body = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("score", null,
                            RequestBody.create(scorePayload.toString(), JSON))
                    .addFormDataPart("beatmap", "map.osu",
                            RequestBody.create(mapData, OSU_FILE))
                    .build();

            Request request = new Request.Builder()
                    .url(endpoint)
                    .post(body)
                    .build();

            try (Response response = CLIENT.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    throw new RuntimeException(
                            "PP service returned HTTP " + response.code() + " from " + endpoint);
                }

                String responseBody = response.body() != null ? response.body().string() : "";
                if (responseBody.isBlank()) {
                    throw new RuntimeException("PP service returned an empty response from " + endpoint);
                }

                JSONObject json = new JSONObject(responseBody);
                if (!json.has("pp")) {
                    throw new RuntimeException("PP service response missing 'pp' field: " + responseBody);
                }
                return json.getDouble("pp");

            } catch (IOException e) {
                throw new RuntimeException("Failed to reach PP service at " + endpoint, e);
            }
        }
    }
}
