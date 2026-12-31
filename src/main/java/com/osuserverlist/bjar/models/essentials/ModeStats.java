package com.osuserverlist.bjar.models.essentials;

import com.osuserverlist.bjar.models.database.StatsEntity;
import com.osuserverlist.bjar.modules.datastore.Redis;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ModeStats {
    private int mode = 0;
    private long rankedScore = 0;
    private float accuracy = 0;
    private int playCount = 0;
    private long totalScore = 0;
    private int maxCombo = 0;
    private long globalRank = 0;
    private int pp = 0;
    private int totalHits = 0;
    private int playtime = 0;

    private int xhCount = 0;
    private int xCount = 0;
    private int shCount = 0;
    private int sCount = 0;
    private int aCount = 0;

    public ModeStats(ModeStats stats) {
        this.mode = stats.mode;
        this.rankedScore = stats.rankedScore;
        this.accuracy = stats.accuracy;
        this.playCount = stats.playCount;
        this.totalScore = stats.totalScore;
        this.maxCombo = stats.maxCombo;
        this.globalRank = stats.globalRank;
        this.pp = stats.pp;
        this.totalHits = stats.totalHits;
        this.playtime = stats.playtime;
        this.xhCount = stats.xhCount;
        this.xCount = stats.xCount;
        this.shCount = stats.shCount;
        this.sCount = stats.sCount;
        this.aCount = stats.aCount;
    }

    public static ModeStats fromEntity(StatsEntity statsEntity, int mode, Player player) {
        ModeStats stats = new ModeStats();
        stats.setMode(mode);
        stats.setPlayCount(statsEntity.getPlays());
        stats.setTotalScore(statsEntity.getTotalScore());
        stats.setRankedScore(statsEntity.getRankedScore());
        stats.setAccuracy(statsEntity.getAccuracy());
        stats.setMaxCombo(statsEntity.getMaxCombo());
        stats.setPp(statsEntity.getPp());
        stats.setTotalHits(statsEntity.getTotalHits());
        stats.setPlaytime(statsEntity.getPlaytime());

        stats.setXhCount(statsEntity.getXhCount());
        stats.setXCount(statsEntity.getXCount());
        stats.setShCount(statsEntity.getShCount());
        stats.setSCount(statsEntity.getSCount());
        stats.setACount(statsEntity.getACount());

        Long rank = Redis.getClient().zrevrank(
                "bjar:leaderboard:" + mode,
                String.valueOf(player.getId()));

        stats.setGlobalRank(rank != null ? Math.toIntExact(rank) + 1 : 0);
        return stats;
    }

    /** Everything but the rank, which is kept in Redis. */
    public void writeTo(StatsEntity statsEntity) {
        statsEntity.setPlays(playCount);
        statsEntity.setTotalScore(totalScore);
        statsEntity.setRankedScore(rankedScore);
        statsEntity.setAccuracy(accuracy);
        statsEntity.setMaxCombo(maxCombo);
        statsEntity.setPp(pp);
        statsEntity.setTotalHits(totalHits);
        statsEntity.setPlaytime(playtime);

        statsEntity.setXhCount(xhCount);
        statsEntity.setXCount(xCount);
        statsEntity.setShCount(shCount);
        statsEntity.setSCount(sCount);
        statsEntity.setACount(aCount);
    }

    /** Upper bound for a single play, used to drop nonsense durations. */
    private static final int MAX_PLAY_SECONDS = 6 * 60 * 60;

    public void addScore(Score s) {
        totalScore += s.getScore();
        playCount++;
        // Playtime is the length of the play, not the moment it happened:
        // getPlaytime() is a timestamp, so dividing it used to add roughly
        // two hundred days of playtime per submitted score. A single play
        // never runs for hours, so anything above that is ignored.
        playtime += Math.max(0, Math.min(MAX_PLAY_SECONDS, s.getTimeElapsed() / 1000));
        int baseMode = Math.floorMod(s.getMode(), 4);
        totalHits += s.getN300()
                + s.getN100()
                + s.getN50()
                + (baseMode == 3 ? s.getNgeki() + s.getNkatu() : 0);

        if (s.isPassed()) {
            maxCombo = Math.max(maxCombo, s.getMax_combo());
        }
    }

    /**
     * Adds the ranked part of a score. The score itself is already counted
     * by {@link #addScore(Score)}, which every submission goes through.
     */
    public void addRankedScore(Score s, double pp) {
        applyPersonalBest(s, 0L, null, pp, this.accuracy);
    }

    /**
     * Updates ranked score, weighted PP, weighted accuracy, and grade counts
     * when a new ranked/approved personal best replaces an optional previous PB.
     */
    public void applyPersonalBest(Score newScore, long prevBestScore, String prevBestGrade,
            double weightedPp, double weightedAccuracy) {
        // Less than before is possible: the best play is the one with the most pp.
        rankedScore += newScore.getScore() - prevBestScore;
        this.pp = (int) Math.round(weightedPp);
        this.accuracy = (float) weightedAccuracy;

        if (prevBestGrade != null && !prevBestGrade.isEmpty()) {
            adjustGradeCount(prevBestGrade, -1);
        }
        if (newScore.getGrade() != null && !newScore.getGrade().isEmpty()) {
            adjustGradeCount(newScore.getGrade(), 1);
        }
    }

    private void adjustGradeCount(String grade, int delta) {
        switch (grade) {
            case "XH" -> xhCount = Math.max(0, xhCount + delta);
            case "X" -> xCount = Math.max(0, xCount + delta);
            case "SH" -> shCount = Math.max(0, shCount + delta);
            case "S" -> sCount = Math.max(0, sCount + delta);
            case "A" -> aCount = Math.max(0, aCount + delta);
            default -> {
            }
        }
    }

    public enum Grade {
        XH, X, SH, S, A, B, C, D;

        public static Grade fromString(String gradeStr) {
            switch (gradeStr) {
                case "XH":
                    return XH;
                case "X":
                    return X;
                case "SH":
                    return SH;
                case "S":
                    return S;
                case "A":
                    return A;
                case "B":
                    return B;
                case "C":
                    return C;
                case "D":
                    return D;
                default:
                    throw new IllegalArgumentException("Unknown grade: " + gradeStr);
            }
        }
    }
}
