package org.osswe.mtg.card;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A main deck that follows the general deck rules: CR 100.2a for constructed decks, and CR 100.2b for those made of drafted cards.
 *
 * <p>Restricted cards may appear once, counting the sideboard too. Ante cards are refused, since no game is played for ante.
 */
public record Deck(List<CardDefinition> cards, Kind kind) {
    public enum Kind { CONSTRUCTED, LIMITED }

    public static final int MINIMUM_SIZE = 60;
    /** For a deck of drafted cards. */
    public static final int LIMITED_MINIMUM_SIZE = 40;
    public static final int MAXIMUM_COPIES = 4;
    public static final int MAXIMUM_SIDEBOARD_SIZE = 15;
    /** Ability key of a card that says "Remove this card from your deck before playing if you're not playing for ante." */
    public static final String ONLY_FOR_ANTE = "only_for_ante";
    /**
     * The Swedish Old School restricted list, as given on the format's rules page,
     * http://oldschool-mtg.blogspot.com/p/banrestriction.html (read 2026-12-21; the page has no date of its own and says
     * the list is reviewed after each World Championship). The page also lists the ante cards Contract from Below,
     * Darkpact and Tempest Efreet as restricted; they are refused anyway, as {@link #ONLY_FOR_ANTE}.
     */
    public static final Set<String> RESTRICTED = Set.of("Ancestral Recall", "Balance", "Black Lotus", "Braingeyser", "Channel",
            "Chaos Orb", "Demonic Tutor", "Library of Alexandria", "Mana Drain", "Mind Twist", "Mishra's Workshop", "Mox Emerald",
            "Mox Jet", "Mox Pearl", "Mox Ruby", "Mox Sapphire", "Regrowth", "Sol Ring", "Strip Mine", "Time Walk", "Timetwister",
            "Wheel of Fortune");

    public Deck {
        cards = List.copyOf(cards);
        List<String> problems = new ArrayList<>();
        int minimum = kind == Kind.LIMITED ? LIMITED_MINIMUM_SIZE : MINIMUM_SIZE;
        if (cards.size() < minimum) {
            problems.add("The deck has " + cards.size() + " cards; at least " + minimum + " are needed");
        }
        // No game is played for ante.
        cards.stream().filter(card -> card.abilities().contains(ONLY_FOR_ANTE)).map(CardDefinition::name).distinct().sorted()
                .forEach(name -> problems.add(name + " can only be played for ante"));
        Map<String, Integer> copies = new TreeMap<>();
        // A drafted deck may have every copy that was drafted.
        for (CardDefinition card : cards) {
            if (kind == Kind.CONSTRUCTED && !isBasicLand(card)) copies.merge(card.name(), 1, Integer::sum);
        }
        copies.forEach((name, count) -> {
            if (count > MAXIMUM_COPIES) problems.add(count + " copies of " + name + "; at most " + MAXIMUM_COPIES + " are allowed");
            else if (count > 1 && RESTRICTED.contains(name)) problems.add(count + " copies of " + name + "; it is restricted, so only one is allowed");
        });
        reject(problems);
    }

    public Deck(List<CardDefinition> cards) { this(cards, Kind.CONSTRUCTED); }

    /** Builds a deck from card names and counts. All unknown cards are reported at once. */
    public static Deck of(CardCatalog catalog, Map<String, Integer> counts) { return of(catalog, counts, Kind.CONSTRUCTED); }

    static Deck of(CardCatalog catalog, Map<String, Integer> counts, Kind kind) { return new Deck(cards(catalog, counts), kind); }

    /** Builds a deck from drafted cards and any number of basic lands. The drafted cards that are left out are the sideboard. */
    public static Deck limited(CardCatalog catalog, List<CardDefinition> drafted, Map<String, Integer> counts) {
        List<CardDefinition> cards = cards(catalog, counts), left = new ArrayList<>(drafted);
        List<String> problems = cards.stream().filter(card -> !isBasicLand(card) && !left.remove(card)).map(CardDefinition::name).distinct()
                .map(name -> "You have not drafted that many " + name).toList();
        reject(problems);
        return new Deck(cards, Kind.LIMITED);
    }

    private static List<CardDefinition> cards(CardCatalog catalog, Map<String, Integer> counts) {
        List<String> problems = new ArrayList<>();
        List<CardDefinition> cards = new ArrayList<>();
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

    /** What is wrong with a sideboard: it has at most 15 cards, and the limit of four copies counts both together (CR 100.4a). */
    public static List<String> sideboardProblems(CardCatalog catalog, Map<String, Integer> main, Map<String, Integer> sideboard) {
        List<String> problems = new ArrayList<>();
        int size = sideboard.values().stream().mapToInt(Integer::intValue).sum();
        if (size > MAXIMUM_SIDEBOARD_SIZE) problems.add("The sideboard has " + size + " cards; at most " + MAXIMUM_SIDEBOARD_SIZE + " are allowed");
        new TreeMap<>(sideboard).forEach((name, count) -> {
            int inDeck = main.getOrDefault(name, 0), total = count + inDeck, allowed = RESTRICTED.contains(name) ? 1 : MAXIMUM_COPIES;
            if (catalog.find(name).filter(card -> card.abilities().contains(ONLY_FOR_ANTE)).isPresent()) problems.add(name + " can only be played for ante");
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
