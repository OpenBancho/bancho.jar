package com.osuserverlist.bjar.modules.multiplayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.MatchSlot;
import com.osuserverlist.bjar.models.osu.match.MatchScoringType;
import com.osuserverlist.bjar.models.osu.match.MatchTeamType;
import com.osuserverlist.bjar.models.osu.match.MatchTeams;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.multiplayer.MatchHistory.Result;

/** Counts the points of a best-of match by itself. A side is a team, or in head to head a player. */
public final class Scrim {

    /** The sides of a team match; every other side is the id of a player. */
    public static final int RED = -1;
    public static final int BLUE = -2;
    private static final int NOBODY = 0;

    /**
     * How one game ended.
     *
     * @param winner {@link #RED}, {@link #BLUE}, the id of a player, or 0 for a draw
     * @param values what the sides reached, the best first
     */
    public record Outcome(int winner, Map<Integer, Double> values) {
    }

    private final int bestOf;
    private final boolean teams;
    /** The winner of every game that gave a point. */
    private final List<Integer> winners = new ArrayList<>();

    public Scrim(int bestOf, boolean teams) {
        if (bestOf < 1 || bestOf % 2 == 0) {
            throw new IllegalArgumentException("best of " + bestOf);
        }
        this.bestOf = bestOf;
        this.teams = teams;
    }

    public int bestOf() {
        return bestOf;
    }

    public boolean teams() {
        return teams;
    }

    /** How many points win. */
    public int needed() {
        return bestOf / 2 + 1;
    }

    /** The points of every side that has one, the most first; both teams are always in it. */
    public synchronized Map<Integer, Integer> points() {
        Map<Integer, Integer> points = new LinkedHashMap<>();
        if (teams) {
            points.put(RED, 0);
            points.put(BLUE, 0);
        }
        winners.forEach(side -> points.merge(side, 1, Integer::sum));
        Map<Integer, Integer> sorted = new LinkedHashMap<>();
        points.entrySet().stream().sorted(Map.Entry.<Integer, Integer>comparingByValue().reversed()).forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
        return sorted;
    }

    /** @return the side that has won the whole match, or 0 */
    public synchronized int champion() {
        return points().entrySet().stream().filter(entry -> entry.getValue() >= needed()).map(Map.Entry::getKey).findFirst().orElse(NOBODY);
    }

    /** Gives the winner a point. Nothing happens after a draw, or once somebody has won the match. */
    public synchronized void add(Outcome outcome) {
        if (outcome.winner != NOBODY && champion() == NOBODY) {
            winners.add(outcome.winner);
        }
    }

    /** Takes the last point back. @return whose it was, or 0 without any */
    public synchronized int undo() {
        return winners.isEmpty() ? NOBODY : winners.removeLast();
    }

    /** Works out who won the game that has just ended, while the slots still say who played. Whoever failed counts nothing. */
    public static Outcome judge(Match match) {
        boolean teams = match.hasTeams();
        Map<Integer, Double> values = new LinkedHashMap<>();
        Map<Integer, Integer> members = new LinkedHashMap<>();
        for (MatchSlot slot : match.getSlots()) {
            Result result = MatchHistory.result(slot.getLastFrame());
            if (slot.getStatus() != SlotStatus.PLAYING.byteValue || slot.getPlayerId() == 0 || result == null) {
                continue;
            }
            int side = !teams ? slot.getPlayerId() : slot.getTeam() == MatchTeams.RED.byteValue ? RED : BLUE;
            double value = slot.isFailed() ? 0 : value(match, result);
            values.merge(side, value, match.getTeamType() == MatchTeamType.TAG_TEAM_VS ? Math::max : Double::sum);
            members.merge(side, 1, Integer::sum);
        }
        if (teams && match.getScoringType() == MatchScoringType.ACCURACY) {
            // The sum would favour the bigger team.
            values.replaceAll((side, sum) -> match.getTeamType() == MatchTeamType.TAG_TEAM_VS ? sum : sum / members.get(side));
        }

        Map<Integer, Double> sorted = new LinkedHashMap<>();
        values.entrySet().stream().sorted(Map.Entry.<Integer, Double>comparingByValue().reversed()).forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
        List<Map.Entry<Integer, Double>> ranking = List.copyOf(sorted.entrySet());
        boolean won = !ranking.isEmpty() && ranking.getFirst().getValue() > 0
                && (ranking.size() == 1 || ranking.get(0).getValue() > ranking.get(1).getValue());
        return new Outcome(won ? ranking.getFirst().getKey() : NOBODY, sorted);
    }

    private static double value(Match match, Result result) {
        return switch (match.getScoringType()) {
            case ACCURACY -> result.accuracy(match.getMode());
            case COMBO -> result.maxCombo();
            default -> result.score();
        };
    }
}
