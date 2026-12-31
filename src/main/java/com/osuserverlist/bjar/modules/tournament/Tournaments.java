package com.osuserverlist.bjar.modules.tournament;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.modules.multiplayer.Scrim;
import com.osuserverlist.bjar.repos.TournamentRepository;
import com.osuserverlist.bjar.repos.TournamentRepository.Duel;
import com.osuserverlist.bjar.repos.TournamentRepository.Team;
import com.osuserverlist.bjar.repos.TournamentRepository.Tournament;

/** Connects the rooms of the game with the bracket, and puts both together for the website, the API and streams. */
public final class Tournaments {

    private static final Logger logger = LoggerFactory.getLogger(Tournaments.class);

    private Tournaments() {
    }

    /** Which points belong to which team: red is the first one, and without teams everybody plays for their own. */
    private static int[] split(Map<Integer, ? extends Number> sides, Team one, Team two) {
        double[] points = new double[2];
        sides.forEach((side, value) -> {
            if (side == Scrim.RED || one != null && one.has(side)) {
                points[0] += value.doubleValue();
            } else if (side == Scrim.BLUE || two != null && two.has(side)) {
                points[1] += value.doubleValue();
            }
        });
        return new int[] { (int) Math.round(points[0]), (int) Math.round(points[1]) };
    }

    private static Team team(List<Team> teams, int id) {
        return teams.stream().filter(team -> team.id() == id).findFirst().orElse(null);
    }

    /** Writes the points of a room into the bracket it plays for. */
    public static void report(Match match) {
        Scrim scrim = match.getScrim();
        if (match.getDuelId() == 0 || scrim == null) {
            return;
        }
        try {
            Duel duel = TournamentRepository.duel(match.getDuelId());
            if (duel == null) {
                return;
            }
            List<Team> teams = TournamentRepository.teams(duel.tournamentId());
            int[] points = split(scrim.points(), team(teams, duel.team1()), team(teams, duel.team2()));
            String problem = TournamentRepository.result(duel, points[0], points[1], scrim.champion() != 0,
                    match.getHistoryId() == null ? 0 : match.getHistoryId());
            if (problem != null) {
                logger.warn("The points of {} do not fit into the bracket: {}", match, problem);
            }
        } catch (RuntimeException e) {
            // The room goes on without it, and staff can enter the result.
            logger.error("The points of {} could not be written into the bracket", match, e);
        }
    }

    /** The room that plays this match of a bracket now, or null. */
    private static Match room(int duelId) {
        return App.server.matchManager.getAll().stream().filter(match -> match.getDuelId() == duelId).findFirst().orElse(null);
    }

    public static Map<String, Object> summary(Tournament tournament) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", tournament.id());
        map.put("name", tournament.name());
        map.put("description", tournament.description());
        map.put("mode", tournament.mode());
        map.put("team_size", tournament.teamSize());
        map.put("best_of", tournament.bestOf());
        map.put("pool_id", tournament.poolId() == 0 ? null : tournament.poolId());
        map.put("state", tournament.state().name().toLowerCase(java.util.Locale.ROOT));
        map.put("created_at", tournament.createdAt());
        map.put("teams", tournament.teams());
        return map;
    }

    private static Map<String, Object> team(Team team) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", team.id());
        map.put("name", team.name());
        map.put("seed", team.seed() == 0 ? null : team.seed());
        map.put("players", team.players());
        return map;
    }

    private static Map<String, Object> duel(Duel duel, int rounds) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", duel.id());
        map.put("round", duel.round());
        map.put("round_name", Bracket.name(duel.round(), rounds));
        map.put("position", duel.position());
        map.put("team1", duel.team1() == 0 ? null : duel.team1());
        map.put("team2", duel.team2() == 0 ? null : duel.team2());
        map.put("score1", duel.score1());
        map.put("score2", duel.score2());
        map.put("winner", duel.winner() == 0 ? null : duel.winner());
        map.put("starts_at", duel.startsAt() == 0 ? null : duel.startsAt());
        map.put("match_id", duel.historyId() == 0 ? null : duel.historyId());
        map.put("live", room(duel.id()) != null);
        return map;
    }

    /** A tournament with its teams and its bracket. */
    public static Map<String, Object> details(Tournament tournament) {
        List<Duel> duels = TournamentRepository.duels(tournament.id());
        int rounds = duels.isEmpty() ? 0 : duels.getLast().round();
        List<Object> matches = new ArrayList<>();
        duels.forEach(duel -> matches.add(duel(duel, rounds)));
        Map<String, Object> map = summary(tournament);
        map.put("teams", TournamentRepository.teams(tournament.id()).stream().map(Tournaments::team).toList());
        map.put("matches", matches);
        return map;
    }

    /** What a stream shows of one match, or null when there is none. */
    public static Map<String, Object> live(int duelId) {
        Duel duel = TournamentRepository.duel(duelId);
        Tournament tournament = duel == null ? null : TournamentRepository.find(duel.tournamentId());
        if (tournament == null || tournament.state() == TournamentRepository.State.DRAFT) {
            return null;
        }
        List<Team> teams = TournamentRepository.teams(tournament.id());
        Team one = team(teams, duel.team1());
        Team two = team(teams, duel.team2());
        Map<String, Object> map = duel(duel, Bracket.rounds(tournament.teams()));
        map.put("tournament", summary(tournament));
        map.put("team1", one == null ? null : team(one));
        map.put("team2", two == null ? null : team(two));
        Match room = room(duelId);
        if (room != null) {
            Map<String, Object> play = new LinkedHashMap<>();
            play.put("playing", room.isInProgress());
            play.put("map_id", room.getBeatmapId());
            play.put("map_name", room.getBeatmapName());
            play.put("mods", room.getMods());
            int[] reached = room.isInProgress() ? split(Scrim.judge(room).values(), one, two) : new int[2];
            play.put("value1", reached[0]);
            play.put("value2", reached[1]);
            map.put("room", play);
        }
        return map;
    }
}
