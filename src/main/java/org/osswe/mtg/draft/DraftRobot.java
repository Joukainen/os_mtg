package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardDefinition;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Picks for an empty seat, and for a player who has no time left. It does not know which cards are good. It looks for
 * creatures and spells that are cheap for their size, and keeps to the two colors it has the most of.
 */
final class DraftRobot {
    private DraftRobot() {}

    /** It only knows what a player in the same seat knows. The same pack and picks always give the same answer. */
    static CardDefinition choose(List<CardDefinition> pack, List<CardDefinition> picks) {
        Map<String, Integer> colors = new HashMap<>();
        for (CardDefinition pick : picks) for (String color : pick.colors()) colors.merge(color, 1, Integer::sum);
        Set<String> own = colors.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(2).map(Map.Entry::getKey).collect(Collectors.toSet());
        return pack.stream().max(Comparator.<CardDefinition>comparingDouble(card -> worth(card, own, picks.size())).thenComparing(CardDefinition::name)).orElseThrow();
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
