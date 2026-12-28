package com.osuserverlist.bjar.handlers.osu.scores;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.database.AchievementEntity;
import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.database.ScoreEntity;
import com.osuserverlist.bjar.models.database.StatsEntity;
import com.osuserverlist.bjar.models.database.StatsId;
import com.osuserverlist.bjar.models.essentials.ModeStats;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.essentials.Score;
import com.osuserverlist.bjar.models.osu.GameMode;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.models.osu.SubmitResponse;
import com.osuserverlist.bjar.modules.datastore.Redis;
import com.osuserverlist.bjar.modules.main.Cryptography;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.HttpMethod;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.modules.osu.OsuMapDownloader;
import com.osuserverlist.bjar.modules.util.MevlParser;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserStatsPacket;
import com.osuserverlist.bjar.repos.AchievementRepository;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.repos.ScoreRepository;
import com.osuserverlist.bjar.repos.StatsRepository;
import com.osuserverlist.bjar.plugin.OnlinePlayer;
import com.osuserverlist.bjar.plugin.api.ScoreEvent;
import com.osuserverlist.bjar.plugin.api.ScoreSubmission;

import io.ebean.DB;
import io.ebean.Transaction;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.http.UploadedFile;

@Host("osu.")
@Path("/web/osu-submit-modular-selector.php")
@HttpMethod("POST")
public class OsuSubmitModularHandler implements Handler {

    private final static Logger logger = LoggerFactory.getLogger(OsuSubmitModularHandler.class);

    /** The scores of a player are stored one after the other, or the same one sent twice at once would count twice. */
    private static final Map<Integer, Object> LOCKS = new ConcurrentHashMap<>();

    /** Empty when it cannot be read: judging that is up to the plugins, a score alone does not need it. */
    private static String clientHash(SubmitResponse submitResponse, byte[] aesKey) {
        try {
            return new String(Cryptography.withoutPadding(Cryptography.decryptRijndaelCBC(submitResponse.getClientHash(), aesKey,
                    submitResponse.getIv())), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public void handle(@NotNull Context ctx) throws Exception {
        SubmitResponse submitResponse = SubmitResponse.fromContext(ctx);

        String keyStr = ("osu!-scoreburgr---------" + submitResponse.getOsuVersion());
        keyStr = String.format("%-32s", keyStr).substring(0, 32);
        byte[] aesKey = keyStr.getBytes(StandardCharsets.UTF_8);

        byte[] decryptedBytes = Cryptography.decryptRijndaelCBC(submitResponse.getScoreEncrypted(), aesKey,
                submitResponse.getIv());
        String decrypted = new String(Cryptography.withoutPadding(decryptedBytes), StandardCharsets.UTF_8);
        String[] data = decrypted.split(":");

        if (data.length < 16) {
            ctx.status(400).result("Malformed decrypted score data.");
            return;
        }

        Server server = App.server;
        String playerIdent = String.format("%s|%s", data[1].stripTrailing(), ctx.formParam("pass"));

        Player p = server.playerManager.getByApiIdent(playerIdent);
        if (p == null) {
            ctx.status(401).result("Invalid credentials.");
            return;
        }

        Score s = Score.fromSubmission(data, p);

        if (!isPlausible(s)) {
            logger.warn("Rejected an impossible score from player {}: {}", p, decrypted);
            ctx.status(400).result("Malformed score data.");
            return;
        }

        if (hasIncompatibleMods(s.getMods())) {
            logger.warn("Rejected incompatible mods {} from player {}", s.getMods(), p);
            ctx.status(400).result("Invalid mod combination.");
            return;
        }

        UploadedFile fileUpload = ctx.uploadedFile("score");
        if (fileUpload == null && s.isPassed()) {
            ctx.status(400).result("No replay file uploaded.");
            return;
        }
        // Read on the request thread before ctx returns; Jetty closes temp multipart streams afterwards.
        byte[] replayBytes = fileUpload != null ? fileUpload.content().readAllBytes() : null;

        BeatmapEntity beatmap = server.osuAPIHandler.getBeatmapByHash(submitResponse.getUpdatedBeatmapHash());
        if (beatmap == null) {
            ctx.status(400).result("Beatmap not found.");
            return;
        }

        String impossible = impossible(s, beatmap);
        if (impossible != null) {
            logger.warn("Rejected an impossible score from player {} on map <{}>: {}", p, beatmap.getId(), impossible);
            // The client does not send it again after this answer.
            ctx.result("error: no");
            return;
        }

        s.setBeatmapId(beatmap.getId());

        double pp = 0.0;
        if (!Mods.unranked(s.getMods())) {
            byte[] mapData = OsuMapDownloader.downloadMap(s.getBeatmapId());
            pp = server.performance.calculate(s, mapData);
        }
        s.setPp(pp);
        // Keep the checksum the client computed for this play. It covers the
        // score itself, which makes it a reliable marker of a replayed
        // submission. Fall back to a server-side value if it is malformed,
        // since the column is limited to 32 characters.
        String clientChecksum = data[2] == null ? "" : data[2].trim();

        if (clientChecksum.length() != 32) {
            clientChecksum = Cryptography.generateChecksum(s.toString());
        }

        s.setChecksum(clientChecksum);

        synchronized (LOCKS.computeIfAbsent(p.getId(), id -> new Object())) {
            store(ctx, server, p, s, beatmap, submitResponse, data, clientHash(submitResponse, aesKey), replayBytes);
        }
    }

    private void store(Context ctx, Server server, Player p, Score s, BeatmapEntity beatmap, SubmitResponse submitResponse,
            String[] data, String clientHash, byte[] replayBytes) {
        GameMode realGameMode = GameMode.fromValue(s.getMode(), s.getMods());
        boolean unrankedMods = Mods.unranked(s.getMods());

        if (ScoreRepository.existsByChecksum(p.getId(), s.getChecksum())) {

            logger.warn("Ignored a duplicate submission from player {} (checksum {})", p, s.getChecksum());

            // The original submission already produced a response; answering
            // with an empty body keeps the client quiet instead of showing an
            // error for what is usually a network retry.
            ctx.result("");
            return;
        }

        String refusal = server.plugins.scoreRefusal(new ScoreSubmission(p.getId(), p.getUsername(), List.of(data),
                submitResponse.getOsuVersion(), clientHash, Objects.requireNonNullElse(submitResponse.getUniqueIds(), ""),
                Objects.requireNonNullElse(submitResponse.getStoryboardMd5(), ""), submitResponse.getUpdatedBeatmapHash()));
        if (refusal != null) {
            logger.warn("A plugin refused a score of player {}: {}", p, refusal);
            // The client does not send it again after this answer.
            ctx.result("error: no");
            return;
        }

        ScoreEntity bestScoreEntity = ScoreRepository.getBestScore(s.getPlayerId(), beatmap.getMd5(),
                realGameMode.getValue());

        Score bestScore = (bestScoreEntity != null) ? Score.fromEntity(bestScoreEntity, beatmap) : null;

        boolean hasPreviousBest = bestScore != null;
        boolean isPersonalBest = s.isPassed() && !unrankedMods && (!hasPreviousBest || s.beats(bestScore));

        int prevMapRank = 0;
        if (hasPreviousBest) {
            prevMapRank = ScoreRepository.getPreviousRank(beatmap.getMd5(), realGameMode.getValue(), p.getEntity(),
                    bestScore.getScore(), bestScore.getPp());
        }

        // 0 = failed, 1 = passed non-PB, 2 = current overall PB.
        int scoreStatus = !s.isPassed() ? 0 : (isPersonalBest ? 2 : 1);

        ScoreEntity scoreEntity = new ScoreEntity();
        scoreEntity.setUser(p.getEntity());
        scoreEntity.setMapMd5(beatmap.getMd5());
        scoreEntity.setMode(realGameMode.getValue());
        scoreEntity.setScore(s.getScore());
        scoreEntity.setMaxCombo(s.getMax_combo());
        scoreEntity.setAcc((float) s.getAccuracy());
        scoreEntity.setPp((float) s.getPp());
        scoreEntity.setStatus(scoreStatus);
        scoreEntity.setOnlineChecksum(s.getChecksum());
        scoreEntity.setMods(s.getMods());
        // The client reports the finish time for a pass and the fail time
        // for a fail, both in milliseconds. This is what the playtime of
        // the player is built from. Older versions leave the finish time out,
        // so a pass counts as the length of the map there.
        int finishTime = submitResponse.getScoreTime();
        if (finishTime <= 0 && beatmap.getTotalLength() != null) {
            finishTime = beatmap.getTotalLength() * 1000;
        }
        s.setTimeElapsed(s.isPassed() ? finishTime : submitResponse.getFailTime());

        scoreEntity.setTimeElapsed(s.getTimeElapsed());
        scoreEntity.setPlayTime(LocalDateTime.now());
        scoreEntity.setN300(s.getN300());
        scoreEntity.setN100(s.getN100());
        scoreEntity.setN50(s.getN50());
        scoreEntity.setNmiss(s.getNmiss());
        scoreEntity.setNgeki(s.getNgeki());
        scoreEntity.setNkatu(s.getNkatu());
        scoreEntity.setClientFlags(s.getFlags());
        scoreEntity.setGrade(s.getGrade());
        scoreEntity.setPerfect(s.isPerfect());

        try (Transaction transaction = DB.beginTransaction()) {
            ScoreRepository.save(scoreEntity);
            // Demote the old personal best to passed non-PB so mod leaderboards still see it.
            if (isPersonalBest && bestScoreEntity != null) {
                bestScoreEntity.setStatus(1);
                ScoreRepository.save(bestScoreEntity);
            }
            transaction.commit();
        }

        Long newScoreId = scoreEntity.getId();
        if (newScoreId == null) {
            ctx.status(500).result("Failed to retrieve score ID.");
            return;
        }

        s.setId(newScoreId);

        // The counters of the map itself. Every submission is a play, only
        // a finished one is a pass. Nothing ever called these, so every map
        // stayed at zero plays no matter how much it was played.
        if (s.isPassed()) {
            BeatmapRepository.incrementPlayAndPass(beatmap.getId());
            beatmap.setPasses((beatmap.getPasses() == null ? 0 : beatmap.getPasses()) + 1);
        } else {
            BeatmapRepository.incrementPlays(beatmap.getId());
        }

        // Kept in sync in memory as well, because the response below hands
        // the play and pass count back to the client.
        beatmap.setPlays((beatmap.getPlays() == null ? 0 : beatmap.getPlays()) + 1);

        int rank = ScoreRepository.getRank(beatmap.getMd5(), realGameMode.getValue(), s.getScore(), s.getPp());
        boolean isLeaderboardMap = beatmap.getStatus() == 1 || beatmap.getStatus() == 2 || beatmap.getStatus() == 4;

        if (isPersonalBest && isLeaderboardMap && rank == 1
                && Privileges.fromInt(p.getServerPrivileges()).contains(Privileges.UNRESTRICTED)) {
            String ann = String.format(
                    "\u0001ACTION achieved #1 on %s with %.2f%% for %.2fpp",
                    beatmap.toEmbed(),
                    s.getAccuracy() * 100.0,
                    s.getPp());

            var announceChannel = server.channelManager.get("#announce");
            if (announceChannel != null) {
                announceChannel.getPlayers().forEach(pl -> {
                    pl.sendPacket(new SendMessagePacket(p.getUsername(), ann, "#announce", p.getId()));
                });
                CrossServerBridge.publishChatMessage("#announce", p.getId(), p.getUsername(), ann);
            }
        }

        int modeValue = realGameMode.getValue();
        ModeStats playerStats = p.getModeStats()[modeValue];
        if (playerStats == null) {
            playerStats = new ModeStats();
            playerStats.setMode(modeValue);
            p.getModeStats()[modeValue] = playerStats;
        }
        ModeStats oldStats = new ModeStats(playerStats); // deep-copy before mutation

        playerStats.addScore(s);
        if (isPersonalBest && (beatmap.getStatus() == 1 || beatmap.getStatus() == 2)) {
            double totalPp = ScoreRepository.calculateWeightedPp(p.getId(), modeValue);
            double weightedAcc = ScoreRepository.calculateWeightedAccuracy(p.getId(), modeValue);
            playerStats.applyPersonalBest(
                    s,
                    hasPreviousBest ? bestScore.getScore() : 0L,
                    hasPreviousBest ? bestScore.getGrade() : null,
                    totalPp,
                    weightedAcc);
            if (Privileges.has(p.getServerPrivileges(), Privileges.UNRESTRICTED)) {
                Redis.getClient().zadd("bjar:leaderboard:" + modeValue, totalPp, String.valueOf(p.getId()));
                Long redisRank = Redis.getClient().zrevrank("bjar:leaderboard:" + modeValue,
                        String.valueOf(p.getId()));
                playerStats.setGlobalRank((redisRank != null ? Math.toIntExact(redisRank) : -1) + 1);
            }
        }

        p.sendPacket(new UserStatsPacket(p));

        // ---- Build response ----
        String domain = server.enviromentConfig.getDomain();
        String baseWebUrl = (domain == null || domain.isBlank()) ? "https://osu.ppy.sh" : "https://osu." + domain;

        List<String> chart1 = new ArrayList<>();
        chart1.add("chartId:beatmap");
        chart1.add("chartUrl:" + baseWebUrl + "/b/" + beatmap.getId());
        chart1.add("chartName:Beatmap Ranking");
        chart1.add(addChart("rank", hasPreviousBest ? prevMapRank : null, rank));
        chart1.add(addChart("score", hasPreviousBest ? bestScore.getScore() : null, s.getScore()));
        chart1.add(addChart("maxCombo", hasPreviousBest ? bestScore.getMax_combo() : null, s.getMax_combo()));
        chart1.add(addChart("accuracy", hasPreviousBest ? bestScore.getAccuracy() * 100 : null, s.getAccuracy() * 100));
        chart1.add(
                addChart("pp", hasPreviousBest ? (int) Math.ceil(bestScore.getPp()) : null, (int) Math.ceil(s.getPp())));
        chart1.add("onlineScoreId:" + s.getId());

        List<String> chart2 = new ArrayList<>();
        chart2.add("chartId:overall");
        chart2.add("chartUrl:" + baseWebUrl + "/u/" + s.getPlayerId());
        chart2.add("chartName:User Ranking");

        if (isPersonalBest) {
            chart2.add(addChart("rank", oldStats.getGlobalRank(), playerStats.getGlobalRank()));
            chart2.add(addChart("accuracy", percent(oldStats.getAccuracy()), percent(playerStats.getAccuracy())));
            chart2.add(addChart("maxCombo", oldStats.getMaxCombo(), playerStats.getMaxCombo()));
            chart2.add(addChart("rankedScore", oldStats.getRankedScore(), playerStats.getRankedScore()));
            chart2.add(addChart("totalScore", oldStats.getTotalScore(), playerStats.getTotalScore()));
            chart2.add(addChart("pp", (int) Math.ceil(oldStats.getPp()), (int) Math.ceil(playerStats.getPp())));
        } else {
            long curRank = playerStats.getGlobalRank();
            chart2.add(addChart("rank", curRank, curRank));
            chart2.add(addChart("accuracy", percent(playerStats.getAccuracy()), percent(playerStats.getAccuracy())));
            chart2.add(addChart("maxCombo", playerStats.getMaxCombo(), playerStats.getMaxCombo()));
            chart2.add(addChart("rankedScore", playerStats.getRankedScore(), playerStats.getRankedScore()));
            chart2.add(addChart("totalScore", playerStats.getTotalScore(), playerStats.getTotalScore()));
            chart2.add(addChart("pp", (int) Math.ceil(playerStats.getPp()), (int) Math.ceil(playerStats.getPp())));
        }

        List<AchievementEntity> newlyUnlocked = new ArrayList<>();
        List<String> achievementStr = new ArrayList<>();

        for (AchievementEntity achievement : server.achievementManager.getAll()) {
            if (!s.isPassed())
                break;
            if (p.getUnlockedAchievements().contains(achievement.getId()))
                continue;

            if (MevlParser.evaluate(achievement.getConditionCompiled(), s, beatmap)) {
                p.getUnlockedAchievements().add(achievement.getId());
                newlyUnlocked.add(achievement);

                achievementStr.add(
                        achievement.getFile()
                                + "+"
                                + achievement.getName()
                                + "+"
                                + achievement.getDescription());
            }
        }

        chart2.add("achievements-new:" + String.join("/", achievementStr));

        logger.info(
                "Player {} submitted a score on {} ({}pp, PB={})",
                p,
                beatmap.getArtist() + " - " + beatmap.getTitle(),
                (int) Math.ceil(s.getPp()),
                isPersonalBest);

        List<String> responseLines = new ArrayList<>();

        responseLines.add(String.join("|",
                "beatmapId:" + beatmap.getId(),
                "beatmapSetId:" + beatmap.getSetId(),
                "beatmapPlaycount:" + beatmap.getPlays(),
                "beatmapPasscount:" + beatmap.getPasses(),
                "approvedDate:" + beatmap.getLastUpdate()));

        responseLines.add(String.join("|", chart1));
        responseLines.add(String.join("|", chart2));

        ctx.result(String.join("\n", responseLines));

        scheduleBackgroundSubmitTasks(server, p, s, realGameMode, playerStats, replayBytes, newlyUnlocked,
                beatmap.getMd5());

    }

    /**
     * Save replay file, update player stats, and persist any newly unlocked
     * achievements in the background.
     * This is done asynchronously to avoid blocking the main request thread.
     */
    private void scheduleBackgroundSubmitTasks(Server server, Player p, Score s, GameMode realGameMode,
            ModeStats playerStats, byte[] replayBytes, List<AchievementEntity> newlyUnlocked,
            String beatmapMd5) {
        server.executor.submit(() -> {
            try {
                if (replayBytes != null && replayBytes.length > 0) {
                    java.nio.file.Path replayPath = App.replaysDir().resolve(s.getId() + ".osr");
                    Files.createDirectories(replayPath.getParent());
                    Files.write(replayPath, replayBytes);
                }
            } catch (Exception e) {
                logger.error("Error saving replay file for score {}: {}", s.getId(), e.getMessage());
            }

            StatsEntity statsEntity = StatsRepository.find(p.getId(), realGameMode.getValue());
            boolean firstOfMode = statsEntity == null;
            if (firstOfMode) {
                statsEntity = new StatsEntity();
                statsEntity.setId(new StatsId(p.getId(), realGameMode.getValue()));
            }
            statsEntity.setPlays(playerStats.getPlayCount());
            statsEntity.setTotalScore(playerStats.getTotalScore());
            statsEntity.setRankedScore(playerStats.getRankedScore());
            statsEntity.setAccuracy(playerStats.getAccuracy());
            statsEntity.setMaxCombo(playerStats.getMaxCombo());
            statsEntity.setPp(playerStats.getPp());
            statsEntity.setTotalHits(playerStats.getTotalHits());
            statsEntity.setPlaytime(playerStats.getPlaytime());
            statsEntity.setXhCount(playerStats.getXhCount());
            statsEntity.setXCount(playerStats.getXCount());
            statsEntity.setShCount(playerStats.getShCount());
            statsEntity.setSCount(playerStats.getSCount());
            statsEntity.setACount(playerStats.getACount());
            if (firstOfMode) {
                StatsRepository.save(statsEntity);
            } else {
                StatsRepository.update(statsEntity);
            }

            if (!newlyUnlocked.isEmpty()) {
                for (AchievementEntity achievement : newlyUnlocked) {
                    AchievementRepository.unlock(p.getEntity(), achievement);
                }
            }

            server.plugins.scoreStored(new ScoreEvent(new OnlinePlayer(p), s.getId(), beatmapMd5, realGameMode.getValue(),
                    s.getMods(), (float) s.getPp(), s.isPassed()));

        });
    }

    /**
     * Rejects values no client can legitimately produce.
     *
     * <p>This deliberately only covers what is impossible rather than what is
     * merely unlikely: negative counters, a negative total, and an unknown
     * play mode. Anything requiring knowledge of the beatmap is left to the
     * recalculation pipeline, where a mistake cannot cost a player a score.</p>
     */
    private static boolean isPlausible(Score s) {
        if (s.getMode() < 0 || s.getMode() > 3) {
            return false;
        }

        if (s.getScore() < 0 || s.getMax_combo() < 0) {
            return false;
        }

        return s.getN300() >= 0
                && s.getN100() >= 0
                && s.getN50() >= 0
                && s.getNgeki() >= 0
                && s.getNkatu() >= 0
                && s.getNmiss() >= 0;
    }

    /**
     * Whether the play cannot have happened on this map, whatever the player did. There is room for the small differences between
     * servers in the combo of a map, and a lot of it where the objects are not those of the map (converts, mania, Target Practice).
     *
     * @return what is wrong, or null
     */
    static String impossible(Score s, BeatmapEntity beatmap) {
        if (beatmap.getMaxCombo() == null || beatmap.getMaxCombo() <= 0) {
            return null;
        }
        int mode = s.getMode();
        boolean sameObjects = beatmap.getMode() != null && beatmap.getMode() == mode && mode != 3 && !Mods.hasMod(s.getMods(), Mods.Target);
        long limit = sameObjects ? beatmap.getMaxCombo() + beatmap.getMaxCombo() / 50 + 5 : beatmap.getMaxCombo() * 10L + 50;
        // Small droplets (n50 and katu in catch) are no part of the combo, and geki and katu are only hits of their own in mania.
        long hits = (long) s.getN300() + s.getN100() + s.getNmiss() + (mode == 2 ? 0 : s.getN50()) + (mode == 3 ? s.getNgeki() + s.getNkatu() : 0);
        if (s.getMax_combo() > limit) {
            return "the combo is higher than the map allows";
        }
        return hits > limit ? "there are more hits than the map has" : null;
    }

    private static boolean hasIncompatibleMods(int mods) {
        return (Mods.hasMod(mods, Mods.HardRock) && Mods.hasMod(mods, Mods.Easy))
                || (Mods.hasMod(mods, Mods.DoubleTime) && Mods.hasMod(mods, Mods.HalfTime))
                || (Mods.hasMod(mods, Mods.Relax) && Mods.hasMod(mods, Mods.Relax2))
                || (Mods.hasMod(mods, Mods.SuddenDeath) && Mods.hasMod(mods, Mods.NoFail))
                || (Mods.hasMod(mods, Mods.Perfect) && Mods.hasMod(mods, Mods.NoFail));
    }

    private static String percent(double accuracy) {
        return String.format(Locale.ROOT, "%.2f", accuracy * 100);
    }

    private String addChart(String name, Object prev, Object after) {
        String before = (prev != null) ? prev.toString() : "";
        String afterStr = (after != null) ? after.toString() : "";
        return name + "Before:" + before + "|" + name + "After:" + afterStr;
    }
}
