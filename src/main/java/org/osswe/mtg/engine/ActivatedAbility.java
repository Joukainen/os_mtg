package org.osswe.mtg.engine;

import org.osswe.mtg.card.ManaCost;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * An activated ability that uses the stack.
 *
 * <p>Ability key: {@code activated:<cost>:<condition>:<operation>:<amount>:<target filter>}. The cost has one or more
 * parts with {@code _} between them: an amount of generic mana, {@code tap} and {@code sacrifice}. The condition is
 * empty or {@code seven_cards_in_hand}. The rest is as in {@link SpellAbility}. Examples: Strip Mine
 * {@code activated:tap_sacrifice::destroy::land}, Jayemdae Tome {@code activated:4_tap::draw:1:}.
 */
record ActivatedAbility(String key, int mana, boolean tap, boolean sacrifice, boolean needsSevenCards, SpellAbility effect) {
    private static final String PREFIX = "activated:";

    static boolean isKey(String key) { return key.startsWith(PREFIX); }

    /** The abilities of a permanent, always in the same order. */
    static List<ActivatedAbility> all(Set<String> abilities) {
        return abilities.stream().filter(ActivatedAbility::isKey).sorted().map(ActivatedAbility::parse).toList();
    }

    static ActivatedAbility parse(String key) {
        String[] parts = key.substring(PREFIX.length()).split(":", 3);
        if (parts.length != 3 || !parts[0].matches("(\\d+|tap|sacrifice)(_(tap|sacrifice))*")
                || !Set.of("", "seven_cards_in_hand").contains(parts[1])) {
            throw new IllegalStateException("Malformed activated ability key: " + key);
        }
        List<String> cost = Arrays.asList(parts[0].split("_"));
        int mana = cost.getFirst().matches("\\d+") ? Integer.parseInt(cost.getFirst()) : 0;
        return new ActivatedAbility(key, mana, cost.contains("tap"), cost.contains("sacrifice"), !parts[1].isEmpty(),
                SpellAbility.parse(parts[2]));
    }

    ManaCost manaCost() { return new ManaCost(mana, 0, 0, 0, 0, 0, 0, 0); }

    /** The line of the card's rules text that describes this ability, for showing it to a player. */
    String text(String oracleText) {
        String start = (mana > 0 ? "{" + mana + "}" : "") + (mana > 0 && tap ? ", " : "") + (tap ? "{T}" : "")
                + (sacrifice ? ", Sacrifice" : ":");
        return oracleText.lines().filter(line -> line.startsWith(start) && !line.contains(": Add ")).findFirst().orElse(null);
    }
}
