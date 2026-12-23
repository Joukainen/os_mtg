package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The cards that are drafted. There is one of each, so that every card can be picked by one player only. */
public record Cube(List<CardDefinition> cards) {
    /** The nine cards that are usually called power. */
    public static final Set<String> POWER = Set.of("Black Lotus", "Mox Pearl", "Mox Sapphire", "Mox Jet", "Mox Ruby", "Mox Emerald",
            "Ancestral Recall", "Time Walk", "Timetwister");

    /** In the order of the colors: white, blue, black, red and green. */
    public static final List<String> BASIC_LANDS = List.of("Plains", "Island", "Swamp", "Mountain", "Forest");

    public Cube {
        cards = List.copyOf(cards);
        Set<String> names = new HashSet<>();
        for (CardDefinition card : cards) {
            if (!names.add(card.name())) throw new IllegalArgumentException(card.name() + " is in the cube twice");
            if (isBasicLand(card)) throw new IllegalArgumentException("Everybody gets as many " + card.name() + " as they want after the draft");
            if (card.abilities().contains(Deck.ONLY_FOR_ANTE)) throw new IllegalArgumentException(card.name() + " can only be played for ante");
        }
    }

    /** A cube of these cards, by name. */
    public static Cube of(CardCatalog catalog, Collection<String> names) {
        return new Cube(names.stream().map(name -> catalog.find(name).orElseThrow(() -> new IllegalArgumentException("Unknown card: " + name))).toList());
    }

    /** Every card that can be played, until there is a list of chosen ones. */
    public static Cube ofAll(CardCatalog catalog, boolean withPower) {
        return new Cube(catalog.all().stream().filter(card -> !isBasicLand(card) && !card.abilities().contains(Deck.ONLY_FOR_ANTE))
                .filter(card -> withPower || !POWER.contains(card.name())).toList());
    }

    static boolean isBasicLand(CardDefinition card) { return card.typeLine().startsWith("Basic Land"); }
}
