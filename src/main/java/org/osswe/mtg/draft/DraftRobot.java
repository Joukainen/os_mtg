package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.card.ManaCost;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Picks for an empty seat, and for a player who has no time left. It also completes a deck that was not finished in time. It does not know which cards are good. It looks for
 * creatures and spells that are cheap for their size, and keeps to the two colors it has the most of.
 */
final class DraftRobot {
    /** How many of the drafted cards it puts in a deck. The rest of the 40 are basic lands. */
    private static final int DRAFTED = 23;
    private static final List<String> COLORS = List.of("W", "U", "B", "R", "G");

    private DraftRobot() {}

    /** It only knows what a player in the same seat knows. The same pack and picks always give the same answer. */
    static CardDefinition choose(List<CardDefinition> pack, List<CardDefinition> picks) {
        Set<String> own = twoColors(picks);
        return pack.stream().max(Comparator.<CardDefinition>comparingDouble(card -> worth(card, own, picks.size())).thenComparing(CardDefinition::name)).orElseThrow();
    }

    private static Set<String> twoColors(List<CardDefinition> cards) {
        Map<String, Integer> colors = new HashMap<>();
        for (CardDefinition card : cards) for (String color : card.colors()) colors.merge(color, 1, Integer::sum);
        return colors.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(2).map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    /**
     * Fills up a deck that is too small: first with drafted cards in the colors it has, and then with the basic lands they need.
     *
     * @param deck what the player has chosen, by name; it can be empty
     */
    static Map<String, Integer> complete(CardCatalog catalog, List<CardDefinition> drafted, Map<String, Integer> deck) {
        List<CardDefinition> cards = new ArrayList<>(), left = new ArrayList<>(drafted);
        Map<String, Integer> full = new HashMap<>(deck);
        deck.forEach((name, copies) -> {
            for (int i = 0; i < copies; i++) cards.add(catalog.find(name).orElseThrow());
        });
        cards.forEach(left::remove);
        List<CardDefinition> chosen = new ArrayList<>(cards.stream().filter(card -> !Cube.isBasicLand(card)).toList());
        Set<String> own = twoColors(chosen.isEmpty() ? drafted : chosen);
        left.removeIf(card -> card.isLand() || !own.containsAll(card.colors()));
        left.sort(Comparator.<CardDefinition>comparingDouble(card -> worth(card, own, 0)).reversed().thenComparing(CardDefinition::name));
        for (CardDefinition card : left) {
            if (chosen.size() >= DRAFTED || cards.size() >= Deck.LIMITED_MINIMUM_SIZE) break;
            chosen.add(card);
            cards.add(card);
            full.merge(card.name(), 1, Integer::sum);
        }
        int lands = Deck.LIMITED_MINIMUM_SIZE - cards.size();
        if (lands <= 0) return full;
        Map<String, Integer> symbols = new HashMap<>();
        for (CardDefinition card : chosen) COLORS.forEach(color -> symbols.merge(color, symbols(card.manaCost(), color), Integer::sum));
        List<String> needed = COLORS.stream().filter(color -> symbols.getOrDefault(color, 0) > 0).toList();
        if (needed.isEmpty()) needed = List.of("R");
        // Each land goes to the color that has the fewest for its symbols.
        Map<String, Integer> given = new HashMap<>();
        for (int i = 0; i < lands; i++) {
            String next = needed.stream().min(Comparator.comparingDouble(color -> (given.getOrDefault(color, 0) + .5) / Math.max(1, symbols.getOrDefault(color, 0)))).orElseThrow();
            given.merge(next, 1, Integer::sum);
        }
        given.forEach((color, copies) -> full.merge(Cube.BASIC_LANDS.get(COLORS.indexOf(color)), copies, Integer::sum));
        return full;
    }

    private static int symbols(ManaCost cost, String color) {
        return switch (color) {
            case "W" -> cost.white();
            case "U" -> cost.blue();
            case "B" -> cost.black();
            case "R" -> cost.red();
            default -> cost.green();
        };
    }

    private static double worth(CardDefinition card, Set<String> own, int picked) {
        int cost = card.manaCost().manaValue();
        double worth = card.typeLine().contains("Creature") ? 2 + (number(card.power()) + number(card.toughness())) / 2.0 - cost * .7
                : card.isLand() ? .5 : 2.5 - Math.abs(cost - 2) * .3;
        // The first picks can be of any color. Later, a card of another color is worth less and less.
        if (own.size() == 2 && !own.containsAll(card.colors())) worth -= Math.min(picked, 20) * .25;
        return worth;
    }

    /** A power such as {@code *} counts as nothing. */
    private static int number(String value) { return value != null && value.matches("\\d+") ? Integer.parseInt(value) : 0; }
}
