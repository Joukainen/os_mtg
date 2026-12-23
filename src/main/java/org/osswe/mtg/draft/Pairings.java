package org.osswe.mtg.draft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides who plays whom in the next round: nobody plays the same player twice if that can be avoided, and then the players
 * should have as equal points as possible. With an odd number, one of those with the fewest points has no opponent, but
 * only once. When nothing else decides, the players sit across the table from each other.
 */
final class Pairings {
    /** @param two null if this player has no opponent and wins the round */
    record Pair(String one, String two) {}

    private static final int NEVER = 1_000_000;

    private Pairings() {}

    /**
     * @param players in the order of the table
     * @param met     who each player has played before. A player who has been without an opponent has met {@code null}
     */
    static List<Pair> next(List<String> players, Map<String, Integer> points, Map<String, ? extends Set<String>> met) {
        List<String> left = new ArrayList<>(players);
        if (left.size() % 2 == 1) left.add(null);
        // With 8 players there are 105 ways, so all of them can be tried.
        return best(left, points, met).pairs();
    }

    private record Round(int cost, List<Pair> pairs) {}

    private static Round best(List<String> left, Map<String, Integer> points, Map<String, ? extends Set<String>> met) {
        if (left.isEmpty()) return new Round(0, List.of());
        String one = left.getFirst();
        int half = left.size() / 2;
        Round best = null;
        for (int step = 0; step < left.size() - 1; step++) {
            String two = left.get(1 + (half - 1 + step) % (left.size() - 1));
            List<String> others = new ArrayList<>(left.subList(1, left.size()));
            others.remove(two);
            Round rest = best(others, points, met);
            int cost = rest.cost() + cost(one, two, points, met);
            if (best != null && cost >= best.cost()) continue;
            List<Pair> pairs = new ArrayList<>(List.of(new Pair(one, two)));
            pairs.addAll(rest.pairs());
            best = new Round(cost, pairs);
        }
        return best;
    }

    /** @param one never null, since the missing player is last */
    private static int cost(String one, String two, Map<String, Integer> points, Map<String, ? extends Set<String>> met) {
        int difference = points.get(one) - (two == null ? 0 : points.get(two));
        return difference * difference + (met.get(one).contains(two) ? NEVER : 0);
    }
}
