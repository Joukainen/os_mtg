package org.osswe.mtg.engine;

import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.GameState;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.game.PlayerId;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * An activated ability that uses the stack.
 *
 * <p>Ability key: {@code activated:<cost>:<condition>:<operation>:<amount>:<target filter>}. The cost has one or more
 * parts with {@code _} between them: mana, which is a number or symbols such as {@code {1}{W}}, {@code tap},
 * {@code sacrifice} and {@code life} with an amount of life to pay. The condition is empty, {@code seven_cards_in_hand},
 * {@code your_turn} or {@code your_upkeep}. The rest is as in {@link SpellAbility}. Examples: Strip Mine
 * {@code activated:tap_sacrifice::destroy::land}, Jayemdae Tome {@code activated:4_tap::draw:1:}.
 */
record ActivatedAbility(String key, ManaCost manaCost, String mana, boolean tap, boolean sacrifice, int life, String condition,
                        SpellAbility effect) {
    private static final String PREFIX = "activated:";

    static boolean isKey(String key) { return key.startsWith(PREFIX); }

    /** The abilities of a permanent, always in the same order. */
    static List<ActivatedAbility> all(Set<String> abilities) {
        return abilities.stream().filter(ActivatedAbility::isKey).sorted().map(ActivatedAbility::parse).toList();
    }

    static ActivatedAbility parse(String key) {
        String[] parts = key.substring(PREFIX.length()).split(":", 3);
        if (parts.length != 3 || !parts[0].matches("(\\d+|(\\{[0-9WUBRGC]+})+|tap|sacrifice|life\\d+)(_(tap|sacrifice|life\\d+))*")
                || !Set.of("", "seven_cards_in_hand", "your_turn", "your_upkeep").contains(parts[1])) {
            throw new IllegalStateException("Malformed activated ability key: " + key);
        }
        List<String> cost = Arrays.asList(parts[0].split("_"));
        String first = cost.getFirst(), mana = first.matches("\\d+") ? "{" + first + "}" : first.startsWith("{") ? first : "";
        int life = cost.stream().filter(part -> part.startsWith("life")).mapToInt(part -> Integer.parseInt(part.substring(4))).sum();
        return new ActivatedAbility(key, ManaCost.parse(mana), mana, cost.contains("tap"), cost.contains("sacrifice"), life,
                parts[1], SpellAbility.parse(parts[2]));
    }

    /** Why the ability cannot be used right now, or null if its condition is met. */
    String unmetCondition(GameState state, PlayerId actor) {
        boolean yourTurn = state.activePlayerId().equals(actor);
        return switch (condition) {
            case "seven_cards_in_hand" -> state.players().get(actor).hand().size() == 7 ? null
                    : "This ability can only be activated with exactly seven cards in hand";
            case "your_turn" -> yourTurn ? null : "This ability can only be activated during your turn";
            case "your_upkeep" -> yourTurn && state.step() == GameStep.UPKEEP ? null
                    : "This ability can only be activated during your upkeep";
            default -> null;
        };
    }

    /** The line of the card's rules text that describes this ability, for showing it to a player. */
    String text(String oracleText) {
        String start = mana + (!mana.isEmpty() && tap ? ", " : "") + (tap ? "{T}" : "")
                + (sacrifice ? ", Sacrifice" : life > 0 ? ", Pay" : ":");
        return oracleText.lines().filter(line -> line.startsWith(start) && !line.contains(": Add ")).findFirst().orElse(null);
    }
}
