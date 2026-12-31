package com.osuserverlist.bjar.repos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.osuserverlist.bjar.modules.tournament.Bracket;

import io.ebean.DB;
import io.ebean.SqlRow;
import io.ebean.Transaction;

/** Tournaments: who takes part and how the bracket stands. Map pools are in {@link PoolRepository}. */
public final class TournamentRepository {

    public static final int MOST_TEAMS = 128;
    public static final int MOST_PLAYERS = 8;

    /** Only managers see a draft. Players sign up during SIGNUP, and the teams stay as they are from RUNNING on. */
    public enum State { DRAFT, SIGNUP, RUNNING, FINISHED }

    /** @param teamSize with 1, players can sign up themselves  @param poolId the map pool, or 0 */
    public record Tournament(int id, String name, String description, int mode, int teamSize, int bestOf, int poolId, State state, long createdAt, int teams) {
        /** Whether teams can still come and go. */
        public boolean open() {
            return state == State.DRAFT || state == State.SIGNUP;
        }
    }

    public record Member(int id, String name, String country) {
    }

    /** @param seed the place in the draw, or 0 before it */
    public record Team(int id, String name, int seed, List<Member> players) {
        public boolean has(int userId) {
            return players.stream().anyMatch(player -> player.id == userId);
        }
    }

    /** A match of the bracket. Teams are 0 until they are known. @param historyId the played match, or 0 */
    public record Duel(int id, int tournamentId, int round, int position, int team1, int team2, int score1, int score2, int winner, long startsAt, int historyId) {
    }

    private static final String SELECT = "SELECT t.*, (SELECT COUNT(*) FROM tournament_teams e WHERE e.tournament_id = t.id) AS teams FROM tournaments t";

    private TournamentRepository() {
    }

    private static int number(SqlRow row, String column) {
        Integer value = row.getInteger(column);
        return value == null ? 0 : value;
    }

    private static Tournament tournament(SqlRow row) {
        return row == null ? null : new Tournament(row.getInteger("id"), row.getString("name"), row.getString("description"), row.getInteger("mode"),
                row.getInteger("team_size"), row.getInteger("best_of"), number(row, "pool_id"), State.valueOf(row.getString("state")),
                row.getLong("created_at"), row.getInteger("teams"));
    }

    public static List<Tournament> all(boolean drafts) {
        return DB.sqlQuery(SELECT + (drafts ? "" : " WHERE t.state <> 'DRAFT'") + " ORDER BY t.id DESC LIMIT 200").findList().stream()
                .map(TournamentRepository::tournament).toList();
    }

    public static Tournament find(int id) {
        return tournament(DB.sqlQuery(SELECT + " WHERE t.id = :id").setParameter("id", id).findOne());
    }

    public static int create(int userId, String name, String description, int mode, int teamSize, int bestOf, int poolId) {
        return ((Number) DB.sqlUpdate("INSERT INTO tournaments (name, description, mode, team_size, best_of, pool_id, state, created_at, created_by)"
                + " VALUES (:name, :description, :mode, :size, :best, :pool, 'DRAFT', UNIX_TIMESTAMP(), :user)").setGetGeneratedKeys(true)
                .setParameter("name", name).setParameter("description", description).setParameter("mode", mode).setParameter("size", teamSize)
                .setParameter("best", bestOf).setParameter("pool", poolId == 0 ? null : poolId).setParameter("user", userId).executeGetKey()).intValue();
    }

    public static void update(int id, String name, String description, int mode, int teamSize, int bestOf, int poolId) {
        DB.sqlUpdate("UPDATE tournaments SET name = :name, description = :description, mode = :mode, team_size = :size, best_of = :best, pool_id = :pool WHERE id = :id")
                .setParameter("name", name).setParameter("description", description).setParameter("mode", mode).setParameter("size", teamSize)
                .setParameter("best", bestOf).setParameter("pool", poolId == 0 ? null : poolId).setParameter("id", id).execute();
    }

    public static void setState(int id, State state) {
        DB.sqlUpdate("UPDATE tournaments SET state = :state WHERE id = :id").setParameter("state", state.name()).setParameter("id", id).execute();
    }

    public static void delete(int id) {
        try (Transaction transaction = DB.beginTransaction()) {
            DB.sqlUpdate("DELETE p FROM tournament_players p JOIN tournament_teams t ON t.id = p.team_id WHERE t.tournament_id = :id").setParameter("id", id).execute();
            for (String table : List.of("tournament_teams WHERE tournament_id", "tournament_matches WHERE tournament_id", "tournaments WHERE id")) {
                DB.sqlUpdate("DELETE FROM " + table + " = :id").setParameter("id", id).execute();
            }
            transaction.commit();
        }
    }

    /** By seed, or in the order they came. */
    public static List<Team> teams(int id) {
        Map<Integer, Team> teams = new LinkedHashMap<>();
        for (SqlRow row : DB.sqlQuery("SELECT t.id, t.name, t.seed, u.id AS user_id, u.name AS user_name, u.country FROM tournament_teams t"
                + " LEFT JOIN tournament_players p ON p.team_id = t.id LEFT JOIN users u ON u.id = p.user_id"
                + " WHERE t.tournament_id = :id ORDER BY t.seed = 0, t.seed, t.id, p.place").setParameter("id", id).findList()) {
            Team team = teams.computeIfAbsent(row.getInteger("id"), key -> new Team(key, row.getString("name"), number(row, "seed"), new ArrayList<>()));
            if (row.getInteger("user_id") != null) {
                team.players.add(new Member(row.getInteger("user_id"), row.getString("user_name"), row.getString("country")));
            }
        }
        return List.copyOf(teams.values());
    }

    public static void addTeam(int tournamentId, String name, List<Integer> players) {
        try (Transaction transaction = DB.beginTransaction()) {
            int team = ((Number) DB.sqlUpdate("INSERT INTO tournament_teams (tournament_id, name) VALUES (:id, :name)").setGetGeneratedKeys(true)
                    .setParameter("id", tournamentId).setParameter("name", name).executeGetKey()).intValue();
            for (int place = 0; place < players.size(); place++) {
                DB.sqlUpdate("INSERT INTO tournament_players (team_id, user_id, place) VALUES (:team, :user, :place)")
                        .setParameter("team", team).setParameter("user", players.get(place)).setParameter("place", place).execute();
            }
            transaction.commit();
        }
    }

    public static boolean removeTeam(int tournamentId, int teamId) {
        try (Transaction transaction = DB.beginTransaction()) {
            int removed = DB.sqlUpdate("DELETE FROM tournament_teams WHERE id = :team AND tournament_id = :id")
                    .setParameter("team", teamId).setParameter("id", tournamentId).execute();
            if (removed > 0) {
                DB.sqlUpdate("DELETE FROM tournament_players WHERE team_id = :team").setParameter("team", teamId).execute();
            }
            transaction.commit();
            return removed > 0;
        }
    }

    private static Duel duel(SqlRow row) {
        return row == null ? null : new Duel(row.getInteger("id"), row.getInteger("tournament_id"), row.getInteger("round"), row.getInteger("position"),
                number(row, "team1"), number(row, "team2"), row.getInteger("score1"), row.getInteger("score2"), number(row, "winner"),
                row.getLong("starts_at") == null ? 0 : row.getLong("starts_at"), number(row, "mp_match_id"));
    }

    public static List<Duel> duels(int id) {
        return DB.sqlQuery("SELECT * FROM tournament_matches WHERE tournament_id = :id ORDER BY round, position").setParameter("id", id).findList().stream()
                .map(TournamentRepository::duel).toList();
    }

    public static Duel duel(int id) {
        return duel(DB.sqlQuery("SELECT * FROM tournament_matches WHERE id = :id").setParameter("id", id).findOne());
    }

    /** Puts the teams into a new bracket, the best by their pp first. @return what is in the way, or null */
    public static String draw(Tournament tournament) {
        List<Integer> teams = DB.sqlQuery("SELECT t.id FROM tournament_teams t LEFT JOIN tournament_players p ON p.team_id = t.id"
                + " LEFT JOIN stats s ON s.id = p.user_id AND s.mode = :mode WHERE t.tournament_id = :id GROUP BY t.id ORDER BY SUM(s.pp) DESC, t.id")
                .setParameter("mode", tournament.mode).setParameter("id", tournament.id).findList().stream().map(row -> row.getInteger("id")).toList();
        if (teams.size() < 2) {
            return "A bracket needs at least two teams.";
        }
        int rounds = Bracket.rounds(teams.size());
        try (Transaction transaction = DB.beginTransaction()) {
            DB.sqlUpdate("DELETE FROM tournament_matches WHERE tournament_id = :id").setParameter("id", tournament.id).execute();
            for (int seed = 1; seed <= teams.size(); seed++) {
                DB.sqlUpdate("UPDATE tournament_teams SET seed = :seed WHERE id = :team").setParameter("seed", seed).setParameter("team", teams.get(seed - 1)).execute();
            }
            for (int round = 1; round <= rounds; round++) {
                for (int position = 0; position < 1 << (rounds - round); position++) {
                    DB.sqlUpdate("INSERT INTO tournament_matches (tournament_id, round, position) VALUES (:id, :round, :position)")
                            .setParameter("id", tournament.id).setParameter("round", round).setParameter("position", position).execute();
                }
            }
            List<int[]> first = Bracket.firstRound(teams.size());
            for (int position = 0; position < first.size(); position++) {
                int one = teams.get(first.get(position)[0] - 1);
                int two = first.get(position)[1] == 0 ? 0 : teams.get(first.get(position)[1] - 1);
                DB.sqlUpdate("UPDATE tournament_matches SET team1 = :one, team2 = :two, winner = :winner WHERE tournament_id = :id AND round = 1 AND position = :position")
                        .setParameter("one", one).setParameter("two", two == 0 ? null : two).setParameter("winner", two == 0 ? one : null)
                        .setParameter("id", tournament.id).setParameter("position", position).execute();
                if (two == 0) {
                    advance(tournament.id, 1, position, one);
                }
            }
            setState(tournament.id, State.RUNNING);
            transaction.commit();
        }
        return null;
    }

    /** Takes the bracket away again, so teams can change. */
    public static void undraw(int id) {
        try (Transaction transaction = DB.beginTransaction()) {
            DB.sqlUpdate("DELETE FROM tournament_matches WHERE tournament_id = :id").setParameter("id", id).execute();
            DB.sqlUpdate("UPDATE tournament_teams SET seed = 0 WHERE tournament_id = :id").setParameter("id", id).execute();
            setState(id, State.SIGNUP);
            transaction.commit();
        }
    }

    private static void advance(int id, int round, int position, int team) {
        DB.sqlUpdate("UPDATE tournament_matches SET " + (position % 2 == 0 ? "team1" : "team2") + " = :team"
                + " WHERE tournament_id = :id AND round = :round AND position = :position")
                .setParameter("team", team == 0 ? null : team).setParameter("id", id).setParameter("round", round + 1).setParameter("position", position / 2).execute();
    }

    public static void schedule(int duelId, long startsAt) {
        DB.sqlUpdate("UPDATE tournament_matches SET starts_at = :at WHERE id = :id").setParameter("at", startsAt == 0 ? null : startsAt).setParameter("id", duelId).execute();
    }

    /**
     * Writes how a match stands. Whoever has won goes on to the next round, and takes the tournament with the last one.
     *
     * @param finished  whether the match is over
     * @param historyId the played match, or 0 to leave it
     * @return what is in the way, or null
     */
    public static String result(Duel duel, int score1, int score2, boolean finished, int historyId) {
        if (duel.team1 == 0 || duel.team2 == 0) {
            return "The teams of this match are not known yet.";
        }
        if (score1 < 0 || score2 < 0 || score1 > 99 || score2 > 99 || finished && score1 == score2) {
            return "Somebody has to win, with 0 to 99 points on each side.";
        }
        int winner = !finished ? 0 : score1 > score2 ? duel.team1 : duel.team2;
        try (Transaction transaction = DB.beginTransaction()) {
            Duel next = duel(DB.sqlQuery("SELECT * FROM tournament_matches WHERE tournament_id = :id AND round = :round AND position = :position FOR UPDATE")
                    .setParameter("id", duel.tournamentId).setParameter("round", duel.round + 1).setParameter("position", duel.position / 2).findOne());
            if (next != null && winner != duel.winner && (next.winner != 0 || next.score1 + next.score2 > 0)) {
                return "The next match has been played already. Clear its result first.";
            }
            DB.sqlUpdate("UPDATE tournament_matches SET score1 = :one, score2 = :two, winner = :winner, mp_match_id = COALESCE(:history, mp_match_id) WHERE id = :id")
                    .setParameter("one", score1).setParameter("two", score2).setParameter("winner", winner == 0 ? null : winner)
                    .setParameter("history", historyId == 0 ? null : historyId).setParameter("id", duel.id).execute();
            if (next != null) {
                advance(duel.tournamentId, duel.round, duel.position, winner);
            } else {
                setState(duel.tournamentId, winner == 0 ? State.RUNNING : State.FINISHED);
            }
            transaction.commit();
        }
        return null;
    }
}
