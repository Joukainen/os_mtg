package org.osswe.mtg.card;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A main deck that follows the general deck rules: CR 100.2a for constructed decks, and CR 100.2b for those made of drafted cards.
 *
 * <p>The {@link Ruleset} says which cards are restricted; it does not matter for drafted cards. Restricted cards may appear once, counting the sideboard too. Ante cards are refused, since no game is played for ante.
 */
public record Deck(List<CardDefinition> cards, Kind kind, Ruleset ruleset) {
    public enum Kind { CONSTRUCTED, LIMITED }

    public static final int MINIMUM_SIZE = 60;
    /** For a deck of drafted cards. */
    public static final int LIMITED_MINIMUM_SIZE = 40;
    /** Not a rule of the game, but nobody could shuffle more, and a huge deck would slow the server down for everybody. */
    public static final int MAXIMUM_SIZE = 250;
    public static final int MAXIMUM_COPIES = 4;
    public static final int MAXIMUM_SIDEBOARD_SIZE = 15;
    /** Ability key of a card that says "Remove this card from your deck before playing if you're not playing for ante." */
    public static final String ONLY_FOR_ANTE = "only_for_ante";

    public Deck {
        cards = List.copyOf(cards);
        List<String> problems = new ArrayList<>();
        int minimum = kind == Kind.LIMITED ? LIMITED_MINIMUM_SIZE : MINIMUM_SIZE;
        if (cards.size() < minimum) {
            problems.add("The deck has " + cards.size() + " cards; at least " + minimum + " are needed");
        }
        if (cards.size() > MAXIMUM_SIZE) problems.add("The deck has " + cards.size() + " cards; at most " + MAXIMUM_SIZE + " are possible here");
        // No game is played for ante.
        cards.stream().filter(card -> card.abilities().contains(ONLY_FOR_ANTE)).map(CardDefinition::name).distinct().sorted()
                .forEach(name -> problems.add(name + " can only be played for ante"));
        cards.stream().filter(card -> !card.abilities().contains(ONLY_FOR_ANTE)).map(card -> ruleset.refusal(card.name())).filter(java.util.Objects::nonNull).distinct().sorted()
                .forEach(problems::add);
        Map<String, Integer> copies = new TreeMap<>();
        // A drafted deck may have every copy that was drafted.
        for (CardDefinition card : cards) {
            if (kind == Kind.CONSTRUCTED && !isBasicLand(card)) copies.merge(card.name(), 1, Integer::sum);
        }
        copies.forEach((name, count) -> {
            int allowed = ruleset.copiesAllowed(name);
            if (count > Math.max(allowed, MAXIMUM_COPIES)) problems.add(count + " copies of " + name + "; at most " + MAXIMUM_COPIES + " are allowed");
            else if (count > allowed) problems.add(count + " copies of " + name + "; it is restricted, so only one is allowed");
        });
        reject(problems);
    }

    public Deck(List<CardDefinition> cards) { this(cards, Kind.CONSTRUCTED, Ruleset.SWEDISH); }

    /** Builds a deck from card names and counts. All unknown cards are reported at once. */
    public static Deck of(CardCatalog catalog, Map<String, Integer> counts) { return of(catalog, Ruleset.SWEDISH, counts, Kind.CONSTRUCTED); }

    static Deck of(CardCatalog catalog, Ruleset ruleset, Map<String, Integer> counts, Kind kind) { return new Deck(cards(catalog, counts), kind, ruleset); }

    /** Builds a deck from drafted cards and any number of basic lands. The drafted cards that are left out are the sideboard. */
    public static Deck limited(CardCatalog catalog, List<CardDefinition> drafted, Map<String, Integer> counts) {
        List<CardDefinition> cards = cards(catalog, counts), left = new ArrayList<>(drafted);
        List<String> problems = cards.stream().filter(card -> !isBasicLand(card) && !left.remove(card)).map(CardDefinition::name).distinct()
                .map(name -> "You have not drafted that many " + name).toList();
        reject(problems);
        return new Deck(cards, Kind.LIMITED, Ruleset.SWEDISH);
    }

    private static List<CardDefinition> cards(CardCatalog catalog, Map<String, Integer> counts) {
        List<String> problems = new ArrayList<>();
        List<CardDefinition> cards = new ArrayList<>();
        if (counts.size() > MAXIMUM_SIZE) throw new IllegalArgumentException("There are too many different cards");
        new TreeMap<>(counts).forEach((name, count) -> {
            if (count < 1 || count > 1000) {
                problems.add("Invalid number of " + name + ": " + count);
                return;
            }
            catalog.find(name).ifPresentOrElse(card -> {
                for (int i = 0; i < count; i++) cards.add(card);
            }, () -> problems.add("Unknown card: " + name));
        });
        reject(problems);
        return cards;
    }

    /**
     * What is wrong with a deck and its sideboard; empty if they can be played by these rules.
     *
     * @param main      only cards in the catalog, with numbers that are possible
     * @param sideboard the same
     */
    public static List<String> problems(CardCatalog catalog, Ruleset ruleset, Map<String, Integer> main, Map<String, Integer> sideboard) {
        List<String> problems = new ArrayList<>();
        try {
            of(catalog, ruleset, main, Kind.CONSTRUCTED);
        } catch (IllegalArgumentException invalid) {
            problems.add(invalid.getMessage());
        }
        problems.addAll(sideboardProblems(catalog, ruleset, main, sideboard));
        int points = ruleset.pointsOf(main) + ruleset.pointsOf(sideboard);
        if (points > ruleset.maximumPoints()) problems.add("The deck and sideboard cost " + points + " points; at most " + ruleset.maximumPoints() + " are allowed");
        return problems;
    }

    /** What is wrong with a sideboard: it has at most 15 cards, and the limit of four copies counts both together (CR 100.4a). */
    static List<String> sideboardProblems(CardCatalog catalog, Ruleset ruleset, Map<String, Integer> main, Map<String, Integer> sideboard) {
        List<String> problems = new ArrayList<>();
        int size = sideboard.values().stream().mapToInt(Integer::intValue).sum();
        if (size > MAXIMUM_SIDEBOARD_SIZE) problems.add("The sideboard has " + size + " cards; at most " + MAXIMUM_SIDEBOARD_SIZE + " are allowed");
        new TreeMap<>(sideboard).forEach((name, count) -> {
            int inDeck = main.getOrDefault(name, 0), total = count + inDeck, allowed = ruleset.copiesAllowed(name);
            if (catalog.find(name).filter(card -> card.abilities().contains(ONLY_FOR_ANTE)).isPresent()) problems.add(name + " can only be played for ante");
            // What is also in the deck is reported with the deck.
            else if (inDeck == 0 && ruleset.refusal(name) != null) problems.add(ruleset.refusal(name));
            // Too many in the deck alone is reported with the deck.
            if (total > allowed && inDeck <= allowed && catalog.find(name).filter(Deck::isBasicLand).isEmpty()) {
                problems.add(total + " copies of " + name + " in the deck and sideboard together; at most " + allowed + (allowed == 1 ? " is" : " are") + " allowed");
            }
        });
        return problems;
    }

    static boolean isBasicLand(CardDefinition card) { return card.typeLine().startsWith("Basic Land"); }

    private static void reject(List<String> problems) {
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join(". ", problems));
    }
}
