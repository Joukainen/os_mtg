package org.osswe.mtg.draft;

import org.osswe.mtg.draft.DraftTable.Match;
import org.osswe.mtg.draft.DraftTable.Score;
import org.osswe.mtg.draft.DraftTable.Standing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Who stands before whom when the matches are counted. After the points come the shares of the match points that the opponents won, of the game
 * points that the player won, and of the game points that the opponents won. The order is that of the Magic Tournament Rules, 3.1, and the numbers
 * are counted as in their Appendix C: https://blogs.magicjudges.org/rules/mtr3-1/ and https://blogs.magicjudges.org/rules/mtr-appendix-c/
 *
 * <p>The rules do not say what happens when all of this is the same, or what the opponents of a player without any have won. Here the players
 * then share the place, and the share is the lowest one.
 */
public final class Tiebreakers {
    static final int WIN = 3, DRAW = 1;
    /** No share counts as less, so that a weak opponent does not cost too much. */
    static final double LOWEST = 0.33;
    private static final Comparator<Standing> BEST_FIRST = Comparator.comparingInt(Standing::points).thenComparingDouble(Standing::opponentsMatches)
            .thenComparingDouble(Standing::games).thenComparingDouble(Standing::opponentsGames).reversed();

    /** What one player has won so far. A round without an opponent is a win here, but is no opponent. */
    private record Record(int wins, int draws, int losses, int gamePoints, int games, List<String> opponents) {
        int points() { return wins * WIN + draws * DRAW; }
        double matchShare() { return share(points(), wins + draws + losses); }
        double gameShare() { return share(gamePoints, games); }
    }

    private Tiebreakers() {}

    /** @param matches those that are over */
    public static List<Standing> standings(List<String> players, List<Match> matches) {
        Map<String, Record> records = new HashMap<>();
        players.forEach(player -> records.put(player, record(player, matches.stream().filter(match -> match.has(player)).toList())));
        List<Standing> all = new ArrayList<>();
        for (String player : players) {
            Record own = records.get(player);
            List<Record> opponents = own.opponents().stream().map(records::get).toList();
            all.add(new Standing(0, player, own.points(), own.wins(), own.draws(), own.losses(),
                    rounded(opponents.stream().mapToDouble(Record::matchShare).average().orElse(LOWEST)), rounded(own.gameShare()),
                    rounded(opponents.stream().mapToDouble(Record::gameShare).average().orElse(LOWEST))));
        }
        all.sort(BEST_FIRST.thenComparing(Standing::player, String.CASE_INSENSITIVE_ORDER));
        return all.stream().map(one -> new Standing(1 + (int) all.stream().filter(other -> BEST_FIRST.compare(other, one) < 0).count(), one.player(), one.points(),
                one.wins(), one.draws(), one.losses(), one.opponentsMatches(), one.games(), one.opponentsGames())).toList();
    }

    private static Record record(String player, List<Match> matches) {
        int wins = 0, draws = 0, gamePoints = 0, games = 0;
        List<String> opponents = new ArrayList<>();
        for (Match match : matches) {
            if (match.winner() == null) draws++; else if (match.winner().equals(player)) wins++;
            Score score = match.score();
            gamePoints += (player.equals(match.one()) ? score.one() : score.two()) * WIN + score.drawn() * DRAW;
            games += score.one() + score.two() + score.drawn();
            if (match.two() != null) opponents.add(match.opponentOf(player));
        }
        return new Record(wins, draws, matches.size() - wins - draws, gamePoints, games, opponents);
    }

    private static double share(int points, int played) { return played == 0 ? LOWEST : Math.max(LOWEST, points / (double) (WIN * played)); }

    /** The order in which numbers were added must not decide anything. */
    private static double rounded(double share) { return Math.round(share * 1e6) / 1e6; }
}
