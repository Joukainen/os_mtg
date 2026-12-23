package org.osswe.mtg.draft;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.draft.Pairings.Pair;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class PairingsTest {
    private final Map<String, Integer> points = new HashMap<>();
    private final Map<String, Set<String>> met = new HashMap<>();

    private List<String> players(int count) {
        List<String> players = IntStream.range(0, count).mapToObj(i -> "p" + i).toList();
        for (String player : players) {
            points.put(player, 0);
            met.put(player, new HashSet<>());
        }
        return players;
    }

    /** The first of each pair wins. */
    private List<Pair> play(List<String> players) {
        List<Pair> pairs = Pairings.next(players, points, met);
        for (Pair pair : pairs) {
            points.merge(pair.one(), 3, Integer::sum);
            met.get(pair.one()).add(pair.two());
            if (pair.two() != null) met.get(pair.two()).add(pair.one());
        }
        return pairs;
    }

    @Test
    void theFirstRoundIsAcrossTheTable() {
        assertEquals(List.of(new Pair("p0", "p4"), new Pair("p1", "p5"), new Pair("p2", "p6"), new Pair("p3", "p7")), play(players(8)));
    }

    @Test
    void eightPlayersHaveOneWinnerAfterThreeRounds() {
        List<String> players = players(8);
        for (int round = 0; round < 3; round++) {
            for (Pair pair : Pairings.next(players, points, met)) assertEquals(points.get(pair.one()), points.get(pair.two()));
            play(players);
        }
        assertEquals(1, points.values().stream().filter(won -> won == 9).count());
    }

    @Test
    void nobodyMeetsTheSamePlayerOrHasNoOpponentTwice() {
        for (int count = 3; count <= 8; count++) {
            points.clear();
            met.clear();
            List<String> players = players(count);
            Set<Set<String>> pairs = new HashSet<>();
            for (int round = 0; round < 3; round++) {
                List<Pair> next = play(players);
                assertEquals((count + 1) / 2, next.size());
                for (Pair pair : next) assertTrue(pairs.add(new HashSet<>(Arrays.asList(pair.one(), pair.two()))), count + " players: " + pair);
            }
        }
    }

    @Test
    void whoeverHasNoOpponentHasFewPoints() {
        List<String> players = players(5);
        points.putAll(Map.of("p0", 3, "p1", 3, "p2", 3));
        met.get("p3").add(null);
        Pair without = Pairings.next(players, points, met).stream().filter(pair -> pair.two() == null).findFirst().orElseThrow();
        assertEquals("p4", without.one());
    }
}
