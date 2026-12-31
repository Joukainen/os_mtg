package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.card.ManaCost;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Picks for an empty seat, and for a player who has no time left. It also completes a deck that was not finished in time. It looks for
 * {@linkplain Cube#STRONG strong cards}, creatures and spells that are cheap for their size, and keeps to the two colors it has the most of.
 * How much each of this counts is a choice for this server.
 */
final class DraftRobot {
    /** How many of the drafted cards it puts in a deck. The rest of the 40 are basic lands. */
    private static final int DRAFTED = 23;
    private static final List<String> COLORS = List.of("W", "U", "B", "R", "G");
    private static final double POWER = 6, STRONG = 2.5;

    /** What a robot goes by: the size and price of a card, the {@link DraftPlan} as well, or what {@linkplain Strengths robots have won Grids with}. */
    enum Style {
        PLAIN, PLAN, LEARNED;

        static Style of(boolean planned) { return planned ? PLAN : PLAIN; }
    }

    /** Strong cards that only help against some decks, or that need a plan the robots do not have. */
    private static final Set<String> SPECIAL = Set.of("Blue Elemental Blast", "Candelabra of Tawnos", "Channel", "Circle of Protection: Red", "City in a Bottle",
            "Dark Ritual", "Fastbond", "Golgothian Sylex", "Red Elemental Blast", "Stasis", "Time Vault", "Tormod's Crypt", "Transmute Artifact", "Winter Orb");
    private static final Pattern STOPS_A_CREATURE = Pattern.compile("(Destroy|Exile) target (non\\w+(, non\\w+)* )?(creature|permanent)|deals (\\d+|X) damage to (any target|target creature)|control of target creature|(Destroy|destroy) all creatures"),
            DRAWS = Pattern.compile("(D|d)raws? (a|two|three|X|seven) cards?");
    /** With room for fewer lands than this, a deck without basic lands is not finished. */
    private static final int FEWEST_LANDS = 14;
    /** How many sources a color gets before the lands are divided by the symbols, so that a card of a third color can be cast too. */
    private static final int LEAST_SOURCES = 3;
    /** How many lands without color a deck can have. */
    private static final int COLORLESS_LANDS = 2;

    private DraftRobot() {}

    /** It only knows what a player in the same seat knows. The same pack and picks always give the same answer. */
    static CardDefinition choose(List<CardDefinition> pack, List<CardDefinition> picks) { return choose(pack, picks, false); }

    /** @param planned whether it follows the {@link DraftPlan} */
    static CardDefinition choose(List<CardDefinition> pack, List<CardDefinition> picks, boolean planned) { return choose(pack, picks, Style.of(planned)); }

    private static CardDefinition choose(List<CardDefinition> pack, List<CardDefinition> picks, Style style) {
        Set<String> own = twoColors(picks, style);
        return pack.stream().max(Comparator.<CardDefinition>comparingDouble(card -> worth(card, own, picks, style)).thenComparing(CardDefinition::name)).orElseThrow();
    }

    /** How much of what the opponent then can take counts, when a robot chooses first. */
    private static final double DENIED = .5;

    /**
     * Chooses a row or a column of open cards. Everything is open, so it can also see what the opponent wants.
     *
     * @param lines     the cards in each of them; empty if there is nothing left
     * @param opponents what the opponent has, if the opponent takes one of the other lines afterwards; otherwise null
     */
    static int chooseLine(List<List<CardDefinition>> lines, List<CardDefinition> picks, List<CardDefinition> opponents) { return chooseLine(lines, picks, opponents, Style.PLAIN); }

    static int chooseLine(List<List<CardDefinition>> lines, List<CardDefinition> picks, List<CardDefinition> opponents, Style style) {
        int best = -1;
        double most = 0;
        for (int line = 0; line < lines.size(); line++) {
            List<CardDefinition> cards = lines.get(line);
            if (cards.isEmpty()) continue;
            double worth = together(cards, picks, style);
            if (opponents != null) worth -= DENIED * lines.stream().filter(other -> other != cards)
                    .mapToDouble(other -> together(other.stream().filter(card -> !cards.contains(card)).toList(), opponents, style == Style.PLAN ? Style.PLAIN : style)).max().orElse(0);
            if (best >= 0 && worth <= most) continue;
            best = line;
            most = worth;
        }
        return best;
    }

    /** A card that nobody would play does no harm. */
    private static double together(List<CardDefinition> cards, List<CardDefinition> picks, Style style) {
        Set<String> own = twoColors(picks, style);
        return cards.stream().mapToDouble(card -> Math.max(0, worth(card, own, picks, style))).sum();
    }

    private static double worth(CardDefinition card, Set<String> own, List<CardDefinition> picks, Style style) {
        return worth(card, own, picks.size(), style) + (style == Style.PLAN ? DraftPlan.extra(card, picks.stream().filter(mine -> own.containsAll(mine.colors())).toList(), picks.size()) : 0);
    }

    /** The two colors with the best cards, and not with the most, when it knows what the cards are worth. */
    private static Set<String> twoColors(List<CardDefinition> cards, Style style) {
        if (style != Style.LEARNED) return twoColors(cards);
        Map<String, Double> colors = new HashMap<>();
        for (CardDefinition card : cards) for (String color : card.colors()) colors.merge(color, Math.max(0, worth(card, Set.of(), 0, style)) / card.colors().size(), Double::sum);
        return best(colors);
    }

    /** The two colors that make the best deck of these cards. */
    private static Set<String> bestPair(List<CardDefinition> cards, Style style) {
        Set<String> best = Set.of();
        double most = Double.NEGATIVE_INFINITY;
        for (String one : COLORS) for (String two : COLORS.subList(COLORS.indexOf(one) + 1, COLORS.size())) {
            Set<String> pair = Set.of(one, two);
            double worth = cards.stream().filter(card -> !card.isLand() && pair.containsAll(card.colors())).map(card -> worth(card, pair, 0, style))
                    .sorted(Comparator.reverseOrder()).limit(DRAFTED).mapToDouble(Double::doubleValue).sum();
            if (worth <= most) continue;
            best = pair;
            most = worth;
        }
        return best;
    }

    private static <N extends Comparable<? super N>> Set<String> best(Map<String, N> colors) {
        return colors.entrySet().stream().sorted(Map.Entry.<String, N>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(2).map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    private static Set<String> twoColors(List<CardDefinition> cards) {
        Map<String, Integer> colors = new HashMap<>();
        for (CardDefinition card : cards) for (String color : card.colors()) colors.merge(color, 1, Integer::sum);
        return best(colors);
    }

    /**
     * Fills up a deck that is too small: first with drafted cards in the colors it has, and then with the basic lands they need.
     *
     * @param deck what the player has chosen, by name; it can be empty
     */
    static Map<String, Integer> complete(CardCatalog catalog, List<CardDefinition> drafted, Map<String, Integer> deck) { return complete(catalog, drafted, deck, Style.PLAIN); }

    /**
     * Finishes the deck of a player whose time ran out. If they had not come to the lands yet, and had more cards than there is room for, the best of the
     * cards they wanted are kept.
     */
    static Map<String, Integer> finish(CardCatalog catalog, List<CardDefinition> drafted, Map<String, Integer> deck) {
        List<CardDefinition> wanted = deck.entrySet().stream().flatMap(card -> Collections.nCopies(card.getValue(), catalog.find(card.getKey()).orElseThrow()).stream()).toList();
        long lands = wanted.stream().filter(CardDefinition::isLand).count();
        if (wanted.stream().anyMatch(Cube::isBasicLand) || lands + Math.max(0, Deck.LIMITED_MINIMUM_SIZE - wanted.size()) >= FEWEST_LANDS) return complete(catalog, drafted, deck);
        Map<String, Integer> best = new HashMap<>(complete(catalog, wanted, Map.of()));
        best.keySet().removeAll(Cube.BASIC_LANDS);
        return complete(catalog, drafted, best);
    }

    static Map<String, Integer> complete(CardCatalog catalog, List<CardDefinition> drafted, Map<String, Integer> deck, Style style) {
        List<CardDefinition> cards = new ArrayList<>(), left = new ArrayList<>(drafted);
        Map<String, Integer> full = new HashMap<>(deck);
        deck.forEach((name, copies) -> {
            for (int i = 0; i < copies; i++) cards.add(catalog.find(name).orElseThrow());
        });
        cards.forEach(left::remove);
        List<CardDefinition> chosen = new ArrayList<>(cards.stream().filter(card -> !Cube.isBasicLand(card)).toList());
        Set<String> own = chosen.isEmpty() && style == Style.LEARNED ? bestPair(drafted, style) : twoColors(chosen.isEmpty() ? drafted : chosen);
        List<CardDefinition> nonbasic = left.stream().filter(card -> card.isLand() && isGoodLand(card, own))
                .sorted(Comparator.comparing((CardDefinition land) -> -colorsOf(land).size()).thenComparing(CardDefinition::name)).toList();
        left.removeIf(card -> card.isLand() || !own.containsAll(card.colors()));
        left.sort(Comparator.<CardDefinition>comparingDouble(card -> worth(card, own, 0, style)).reversed().thenComparing(CardDefinition::name));
        while (!left.isEmpty()) {
            // Two artifacts that are cheap mana stand for one land.
            if (chosen.size() >= DRAFTED + chosen.stream().filter(DraftRobot::isCheapMana).count() / 2 || cards.size() >= Deck.LIMITED_MINIMUM_SIZE) break;
            // The plan is about the whole deck, so what is already in it changes what the next card is worth.
            CardDefinition card = style != Style.PLAN ? left.getFirst()
                    : left.stream().max(Comparator.comparingDouble(next -> worth(next, own, 0, style) + DraftPlan.extra(next, chosen, DRAFTED))).orElseThrow();
            left.remove(card);
            chosen.add(card);
            cards.add(card);
            full.merge(card.name(), 1, Integer::sum);
        }
        if (cards.size() >= Deck.LIMITED_MINIMUM_SIZE) return full;
        Map<String, Integer> symbols = new HashMap<>();
        for (CardDefinition card : chosen) COLORS.forEach(color -> symbols.merge(color, symbols(card.manaCost(), color), Integer::sum));
        List<String> needed = COLORS.stream().filter(color -> symbols.getOrDefault(color, 0) > 0).toList();
        if (needed.isEmpty()) needed = List.of("R");
        // Each land goes to the color that has the fewest for its symbols.
        Map<String, Integer> given = new HashMap<>(), basic = new HashMap<>();
        int colorless = 0;
        for (CardDefinition land : nonbasic) {
            if (cards.size() >= Deck.LIMITED_MINIMUM_SIZE || colorsOf(land).isEmpty() && ++colorless > COLORLESS_LANDS) continue;
            cards.add(land);
            full.merge(land.name(), 1, Integer::sum);
            colorsOf(land).forEach(color -> given.merge(color, 1, Integer::sum));
        }
        for (int lands = Deck.LIMITED_MINIMUM_SIZE - cards.size(); lands > 0; lands--) {
            String next = needed.stream().min(Comparator.comparingDouble(color -> {
                int sources = given.getOrDefault(color, 0);
                return sources < LEAST_SOURCES ? sources - LEAST_SOURCES : (sources + .5) / Math.max(1, symbols.getOrDefault(color, 0));
            })).orElseThrow();
            given.merge(next, 1, Integer::sum);
            basic.merge(next, 1, Integer::sum);
        }
        basic.forEach((color, copies) -> full.merge(Cube.BASIC_LANDS.get(COLORS.indexOf(color)), copies, Integer::sum));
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

    private static double worth(CardDefinition card, Set<String> own, int picked, Style style) {
        int cost = card.manaCost().manaValue();
        double worth = card.typeLine().contains("Creature") ? creature(card) - cost * .6
                : card.isLand() ? .5 : 1 + (STOPS_A_CREATURE.matcher(card.oracleText()).find() ? 1.7 : 0) + (DRAWS.matcher(card.oracleText()).find() ? 1 : 0) - Math.abs(cost - 2) * .2;
        boolean power = Cube.POWER.contains(card.name());
        if (!power && isStrong(card) && (!card.isLand() || isGoodLand(card, own))) worth += STRONG;
        if (style == Style.LEARNED && !card.isLand()) worth = Strengths.worth(card, worth);
        // Robots win little with the power cards themselves, but the person across the table would do more with them.
        if (power) worth += POWER;
        // The first picks can be of any color. Later, a card of another color is worth less and less.
        if (own.size() == 2 && !own.containsAll(card.colors())) worth -= Math.min(picked, 20) * .25;
        return worth;
    }

    /** Power, and the strong cards that help every deck. */
    static boolean isStrong(CardDefinition card) { return Cube.POWER.contains(card.name()) || Cube.STRONG.contains(card.name()) && !SPECIAL.contains(card.name()); }

    /** Whether the robots do not know how to play it. */
    static boolean isSpecial(CardDefinition card) { return SPECIAL.contains(card.name()); }

    /** Most games are won by creatures that attack. */
    private static double creature(CardDefinition card) {
        return 1.2 + number(card.power()) * .7 + number(card.toughness()) * .4 + (card.oracleText().contains("Flying") ? .5 : 0) - (number(card.power()) == 0 ? 1 : 0);
    }

    /** Whether it is better than a basic land: it makes both colors, or it can do something more. */
    private static boolean isGoodLand(CardDefinition land, Set<String> own) {
        List<String> colors = colorsOf(land);
        if (!Cube.STRONG.contains(land.name()) || !land.oracleText().contains("Add ") && colors.isEmpty() || land.oracleText().contains("Spend this mana only")) return false;
        return colors.size() == 2 ? own.containsAll(colors) : colors.isEmpty() || colors.stream().anyMatch(own::contains);
    }

    private static List<String> colorsOf(CardDefinition land) {
        return COLORS.stream().filter(color -> land.typeLine().contains(Cube.BASIC_LANDS.get(COLORS.indexOf(color)))
                || land.oracleText().contains("{" + color + "}") || land.oracleText().contains("any color")).toList();
    }

    private static boolean isCheapMana(CardDefinition card) {
        return card.typeLine().contains("Artifact") && card.manaCost().manaValue() <= 1 && card.oracleText().contains("{T}") && card.oracleText().contains("Add ");
    }

    /** A power such as {@code *} counts as nothing. */
    static int number(String value) { return value != null && value.matches("\\d+") ? Integer.parseInt(value) : 0; }
}
