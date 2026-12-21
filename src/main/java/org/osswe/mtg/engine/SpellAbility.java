package org.osswe.mtg.engine;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The effect of an instant or sorcery with a single instruction.
 *
 * <p>Ability key: {@code spell:<operation>:<amount>:<target filter>}. The amount may be {@code X}. An empty
 * filter means the spell has no target and affects its controller. See {@link Targets} for filters.
 * Examples: Lightning Bolt {@code spell:damage:3:any}, Terror {@code spell:destroy::creature nonartifact nonblack},
 * Dark Ritual {@code spell:add_mana:BBB:}.
 *
 * <p>{@code until_end_of_turn} changes the target and {@code until_end_of_turn_all} changes everything that matches
 * the filter, without targeting. Their amount is a change as described in {@link TemporaryEffects}. Examples:
 * Giant Growth {@code spell:until_end_of_turn:+3/+3:creature}, Army of Allah
 * {@code spell:until_end_of_turn_all:+2/+0:creature attacking}.
 */
record SpellAbility(Operation operation, String amount, String targetFilter) {
    private static final String PREFIX = "spell:";

    enum Operation { DAMAGE, DESTROY, COUNTER, RETURN_TO_HAND, DRAW, GAIN_LIFE, ADD_MANA, EXILE_CONTROLLER_GAINS_POWER,
        UNTIL_END_OF_TURN, UNTIL_END_OF_TURN_ALL,
        /** Counters the spell, and adds colorless mana equal to its mana value in the next main phase. */
        COUNTER_THEN_MANA,
        EXTRA_TURN, SEARCH_LIBRARY,
        /** Each player shuffles their hand and graveyard into their library, then draws the amount. */
        SHUFFLE_THEN_DRAW }

    static Optional<SpellAbility> of(Set<String> abilities) {
        List<String> keys = abilities.stream().filter(key -> key.startsWith(PREFIX)).toList();
        if (keys.size() != 1) return Optional.empty();
        return Optional.of(parse(keys.getFirst().substring(PREFIX.length())));
    }

    /** Reads {@code <operation>:<amount>:<target filter>}. */
    static SpellAbility parse(String text) {
        String[] parts = text.split(":", -1);
        if (parts.length != 3) throw new IllegalStateException("Malformed ability: " + text);
        return new SpellAbility(Operation.valueOf(parts[0].toUpperCase(Locale.ROOT)), parts[1], parts[2]);
    }

    boolean targeted() { return !targetFilter.isEmpty() && operation != Operation.UNTIL_END_OF_TURN_ALL; }

    int amount(int chosenX) { return amount.equals("X") ? chosenX : Integer.parseInt(amount); }
}
