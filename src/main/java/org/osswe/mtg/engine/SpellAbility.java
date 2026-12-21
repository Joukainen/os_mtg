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
        UNTIL_END_OF_TURN, UNTIL_END_OF_TURN_ALL }

    static Optional<SpellAbility> of(Set<String> abilities) {
        List<String> keys = abilities.stream().filter(key -> key.startsWith(PREFIX)).toList();
        if (keys.size() != 1) return Optional.empty();
        String[] parts = keys.getFirst().substring(PREFIX.length()).split(":", -1);
        if (parts.length != 3) throw new IllegalStateException("Malformed spell ability key: " + keys.getFirst());
        return Optional.of(new SpellAbility(Operation.valueOf(parts[0].toUpperCase(Locale.ROOT)), parts[1], parts[2]));
    }

    boolean targeted() { return !targetFilter.isEmpty() && operation != Operation.UNTIL_END_OF_TURN_ALL; }

    int amount(int chosenX) { return amount.equals("X") ? chosenX : Integer.parseInt(amount); }
}
