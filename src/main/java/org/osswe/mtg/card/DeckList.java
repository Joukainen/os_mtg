package org.osswe.mtg.card;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a player brings to a match: the main deck and the sideboard, as the number of copies by card name.
 *
 * <p>With drafted cards, the sideboard is everything that was drafted and is not in the deck. Basic lands are never in it,
 * since the player can use as many as they want.
 */
public record DeckList(Map<String, Integer> main, Map<String, Integer> sideboard, Deck.Kind kind, Ruleset ruleset) {
    public DeckList {
        main = java.util.Collections.unmodifiableMap(new TreeMap<>(main));
        sideboard = java.util.Collections.unmodifiableMap(new TreeMap<>(sideboard));
    }

    /**
     * Refuses a list that breaks a rule. All problems are reported at once.
     *
     * @param sideboard null if there is none
     */
    public static DeckList of(CardCatalog catalog, Ruleset ruleset, Map<String, Integer> main, Map<String, Integer> sideboard) {
        requireOpen(catalog, ruleset);
        List<String> problems = new ArrayList<>();
        Map<String, Integer> side = sideboard == null ? Map.of() : sideboard;
        new TreeMap<>(side).forEach((name, count) -> {
            if (count < 1 || count > 1000) problems.add("Invalid number of " + name + ": " + count);
            else if (catalog.find(name).isEmpty()) problems.add("Unknown card: " + name);
        });
        if (problems.isEmpty()) {
            problems.addAll(Deck.problems(catalog, ruleset, main, side));
            if (!problems.isEmpty() && ruleset != Ruleset.SWEDISH) problems.addFirst("This deck cannot be played by the " + ruleset.title() + " rules");
        }
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join(". ", problems));
        return new DeckList(main, side, Deck.Kind.CONSTRUCTED, ruleset);
    }

    /** Refuses rules that the catalog does not have the cards for. */
    public static void requireOpen(CardCatalog catalog, Ruleset ruleset) {
        if (!catalog.rulesets().contains(ruleset)) throw new IllegalArgumentException("You cannot play by the " + ruleset.title() + " rules here yet");
    }

    /** A deck of drafted cards and basic lands. */
    public static DeckList limited(CardCatalog catalog, List<CardDefinition> drafted, Map<String, Integer> main) {
        Deck.limited(catalog, drafted, main);
        Map<String, Integer> left = new TreeMap<>();
        for (CardDefinition card : drafted) left.merge(card.name(), 1, Integer::sum);
        main.forEach((name, count) -> left.computeIfPresent(name, (same, copies) -> copies > count ? copies - count : null));
        return new DeckList(main, left, Deck.Kind.LIMITED, Ruleset.SWEDISH);
    }

    /**
     * The player's next deck in the same match, checked by the same rules as this one.
     *
     * @param sideboard null if there is none. With drafted cards it is not needed, since it is what is left
     */
    public DeckList changed(CardCatalog catalog, Map<String, Integer> main, Map<String, Integer> sideboard) {
        if (kind == Deck.Kind.CONSTRUCTED) return of(catalog, ruleset, main, sideboard);
        List<CardDefinition> drafted = new ArrayList<>();
        all().forEach((name, count) -> {
            CardDefinition card = catalog.find(name).orElseThrow();
            for (int i = 0; i < count && !Deck.isBasicLand(card); i++) drafted.add(card);
        });
        return limited(catalog, drafted, main);
    }

    public Deck deck(CardCatalog catalog) { return Deck.of(catalog, ruleset, main, kind); }

    /** Every card of the sideboard, one for each copy. */
    public List<CardDefinition> sideboardCards(CardCatalog catalog) {
        List<CardDefinition> cards = new ArrayList<>();
        sideboard.forEach((name, count) -> cards.addAll(java.util.Collections.nCopies(count, catalog.find(name).orElseThrow())));
        return cards;
    }

    /** Whether the other list is made of the same cards, divided in any way between the deck and the sideboard. {@link #changed} has checked drafted cards. */
    public boolean hasSameCardsAs(DeckList other) { return kind == other.kind && (kind == Deck.Kind.LIMITED || all().equals(other.all())); }

    private Map<String, Integer> all() {
        Map<String, Integer> all = new TreeMap<>(main);
        sideboard.forEach((name, count) -> all.merge(name, count, Integer::sum));
        return all;
    }
}
