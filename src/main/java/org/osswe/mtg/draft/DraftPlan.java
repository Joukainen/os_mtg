package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardDefinition;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Joukainen's advice for drafting, for the robot of its owner. It comes on top of what every {@link DraftRobot} looks for: cards that make mana,
 * control of the board, a way to cheat something large into play, at least two cards that can win the game alone, and cards that
 * make each other better.
 * How much each of them counts is a choice for this server. The advice also says to stop at four cards that cost four or more. That is left out: robots
 * that did so won 45 % of 1279 games against robots that did not.
 */
final class DraftPlan {
    private static final int FINISHERS = 2;
    private static final int EXPENSIVE = 4, HUGE = 6;
    private static final double MANA = 1, CONTROL = .7, CHEATS = 1.5, WINS_ALONE = 1.5, PAIR = .4, MOST_FOR_PAIRS = 2;
    /** From here on, a deck without enough finishers needs one as much as it can. */
    private static final int LATE = 20;
    private static final Pattern MAKES_MANA = Pattern.compile("\\{T\\}[^.\\n:]*: Add "),
            CONTROLS = Pattern.compile("(Destroy|Exile|destroy) (target|all) (non\\w+(, non\\w+)* )?(creature|permanent)s?|deals (\\d+|X) damage to (any target|target creature|each creature)|control of target creature"),
            LARGE_DAMAGE = Pattern.compile("deals X damage (to any target|divided evenly)");
    /** What puts a creature on the table without paying for it. */
    private static final Set<String> SHORTCUTS = Set.of("All Hallow's Eve", "Animate Dead", "Eureka", "Resurrection");

    /** How much stronger each card is with another, from 1 to 3, both ways. */
    private static final Map<String, Map<String, Integer>> PAIRS = pairs();

    private record Pair(String one, String other, int strength) {}

    private record Pairs(String about, List<Pair> pairs) {}

    private DraftPlan() {}

    private static Map<String, Map<String, Integer>> pairs() {
        try (InputStream file = DraftPlan.class.getResourceAsStream("/cards/card-pairs.json")) {
            if (file == null) throw new IllegalStateException("card-pairs.json is missing");
            Map<String, Map<String, Integer>> pairs = new HashMap<>();
            for (Pair pair : JsonMapper.builder().build().readValue(file, Pairs.class).pairs()) {
                pairs.computeIfAbsent(pair.one(), card -> new HashMap<>()).put(pair.other(), pair.strength());
                pairs.computeIfAbsent(pair.other(), card -> new HashMap<>()).put(pair.one(), pair.strength());
            }
            return pairs;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** How much better a card is with what is already chosen. A pair with a card that robots do not know how to play counts for nothing. */
    static double together(CardDefinition card, List<CardDefinition> mine) {
        Map<String, Integer> others = PAIRS.getOrDefault(card.name(), Map.of());
        if (others.isEmpty() || DraftRobot.isSpecial(card)) return 0;
        return Math.min(MOST_FOR_PAIRS, PAIR * mine.stream().filter(other -> !DraftRobot.isSpecial(other)).mapToInt(other -> others.getOrDefault(other.name(), 0)).sum());
    }

    /**
     * How much more or less a card is worth than its own strength.
     *
     * @param mine   the cards that the deck is built around so far
     * @param picked how many cards have been chosen
     */
    static double extra(CardDefinition card, List<CardDefinition> mine, int picked) {
        if (card.isLand()) return together(card, mine);
        double extra = together(card, mine);
        if (card.manaCost().manaValue() < EXPENSIVE && MAKES_MANA.matcher(card.oracleText()).find()) extra += MANA;
        if (CONTROLS.matcher(card.oracleText()).find()) extra += CONTROL;
        if (SHORTCUTS.contains(card.name()) && mine.stream().anyMatch(DraftPlan::isHuge) || isHuge(card) && mine.stream().anyMatch(other -> SHORTCUTS.contains(other.name()))) extra += CHEATS;
        if (isFinisher(card) && mine.stream().filter(DraftPlan::isFinisher).count() < FINISHERS) extra += WINS_ALONE * Math.min(picked, LATE) / LATE;
        return extra;
    }

    private static boolean isHuge(CardDefinition card) { return card.typeLine().contains("Creature") && card.manaCost().manaValue() >= HUGE && DraftRobot.number(card.power()) >= EXPENSIVE; }

    /** A creature that ends the game in a few attacks, or damage that grows with the mana. */
    static boolean isFinisher(CardDefinition card) {
        if (!card.typeLine().contains("Creature")) return LARGE_DAMAGE.matcher(card.oracleText()).find();
        int power = DraftRobot.number(card.power());
        return !card.oracleText().contains("Defender") && (power >= 4 || power >= 3 && card.oracleText().contains("Flying"));
    }
}
