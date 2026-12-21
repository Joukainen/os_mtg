package org.osswe.mtg.card;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A constructed main deck that follows the general deck rules (CR 100.2a).
 *
 * <p>Banned and restricted lists are not checked here; they need a source approved by the project owner.
 */
public record Deck(List<CardDefinition> cards) {
    public static final int MINIMUM_SIZE = 60;
    public static final int MAXIMUM_COPIES = 4;
    /** Ability key of a card that says "Remove this card from your deck before playing if you're not playing for ante." */
    public static final String ONLY_FOR_ANTE = "only_for_ante";

    public Deck {
        cards = List.copyOf(cards);
        List<String> problems = new ArrayList<>();
        if (cards.size() < MINIMUM_SIZE) {
            problems.add("The deck has " + cards.size() + " cards; at least " + MINIMUM_SIZE + " are needed");
        }
        // No game is played for ante.
        cards.stream().filter(card -> card.abilities().contains(ONLY_FOR_ANTE)).map(CardDefinition::name).distinct().sorted()
                .forEach(name -> problems.add(name + " can only be played for ante"));
        Map<String, Integer> copies = new TreeMap<>();
        for (CardDefinition card : cards) {
            if (!isBasicLand(card)) copies.merge(card.name(), 1, Integer::sum);
        }
        copies.forEach((name, count) -> {
            if (count > MAXIMUM_COPIES) problems.add(count + " copies of " + name + "; at most " + MAXIMUM_COPIES + " are allowed");
        });
        reject(problems);
    }

    /** Builds a deck from card names and counts. All unknown cards are reported at once. */
    public static Deck of(CardCatalog catalog, Map<String, Integer> counts) {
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
        return new Deck(cards);
    }

    private static boolean isBasicLand(CardDefinition card) { return card.typeLine().startsWith("Basic Land"); }

    private static void reject(List<String> problems) {
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join(". ", problems));
    }
}
