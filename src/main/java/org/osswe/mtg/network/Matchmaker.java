package org.osswe.mtg.network;

import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Players who want to play anybody. It finds somebody about as good for them, and after a while anybody at all. */
final class Matchmaker {
    /** So far apart can two ratings be before anybody has waited. */
    static final int NEAR = 200;
    static final Duration PATIENCE = Duration.ofSeconds(30);

    /** @param rating in this kind of match, when the search began */
    record Search(String player, DeckList deck, Rating.Kind kind, Terms terms, int rating, Instant since) {}

    record Pair(Search one, Search two) {}

    private final InstantSource time;
    /** By player, the one who has waited longest first. */
    private final Map<String, Search> searches = new LinkedHashMap<>();

    Matchmaker(InstantSource time) { this.time = time; }

    /** Replaces the earlier search of the player. */
    void look(String player, DeckList deck, Rating.Kind kind, Terms terms, int rating) {
        searches.remove(player);
        searches.put(player, new Search(player, deck, kind, terms, rating, time.instant()));
    }

    void stop(String player) { searches.remove(player); }

    Optional<Search> of(String player) { return Optional.ofNullable(searches.get(player)); }

    /** How many others are looking for this kind of match, by rules that the player can play by. */
    int others(String player, Rating.Kind kind, List<Ruleset> rulesets) {
        return (int) searches.values().stream().filter(search -> search.kind() == kind && !search.player().equals(player) && rulesets.contains(search.terms().ruleset())).count();
    }

    /** The pairs that can start to play now. They are no longer looking. */
    List<Pair> pairs() {
        List<Pair> pairs = new ArrayList<>();
        for (Search one : List.copyOf(searches.values())) {
            if (!searches.containsKey(one.player())) continue;
            Search nearest = null;
            for (Search two : searches.values()) {
                if (two == one || two.kind() != one.kind() || !two.terms().equals(one.terms())) continue;
                if (apart(one, two) > NEAR && !isPatient(one) && !isPatient(two)) continue;
                if (nearest == null || apart(one, two) < apart(one, nearest)) nearest = two;
            }
            if (nearest == null) continue;
            pairs.add(new Pair(one, nearest));
            stop(one.player());
            stop(nearest.player());
        }
        return pairs;
    }

    private static int apart(Search one, Search two) { return Math.abs(one.rating() - two.rating()); }

    private boolean isPatient(Search search) { return Duration.between(search.since(), time.instant()).compareTo(PATIENCE) >= 0; }
}
