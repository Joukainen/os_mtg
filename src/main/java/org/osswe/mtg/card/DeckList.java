package org.osswe.mtg.card;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What a player brings to a match: the main deck and the sideboard, as the number of copies by card name. */
public record DeckList(Map<String, Integer> main, Map<String, Integer> sideboard) {
    public DeckList {
        main = java.util.Collections.unmodifiableMap(new TreeMap<>(main));
        sideboard = java.util.Collections.unmodifiableMap(new TreeMap<>(sideboard));
    }

    /**
     * Refuses a list that breaks a rule. All problems are reported at once.
     *
     * @param sideboard null if there is none
     */
    public static DeckList of(CardCatalog catalog, Map<String, Integer> main, Map<String, Integer> sideboard) {
        List<String> problems = new ArrayList<>();
        Map<String, Integer> side = sideboard == null ? Map.of() : sideboard;
        try {
            Deck.of(catalog, main);
        } catch (IllegalArgumentException invalid) {
            problems.add(invalid.getMessage());
        }
        new TreeMap<>(side).forEach((name, count) -> {
            if (count < 1 || count > 1000) problems.add("Invalid number of " + name + ": " + count);
            else if (catalog.find(name).isEmpty()) problems.add("Unknown card: " + name);
        });
        problems.addAll(Deck.sideboardProblems(catalog, main, side));
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join(". ", problems));
        return new DeckList(main, side);
    }

    public Deck deck(CardCatalog catalog) { return Deck.of(catalog, main); }

    /** Whether the other list is made of the same cards, divided in any way between the deck and the sideboard. */
    public boolean hasSameCardsAs(DeckList other) { return all().equals(other.all()); }

    private Map<String, Integer> all() {
        Map<String, Integer> all = new TreeMap<>(main);
        sideboard.forEach((name, count) -> all.merge(name, count, Integer::sum));
        return all;
    }
}
