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
 */
record SpellAbility(Operation operation, String amount, String targetFilter) {
    private static final String PREFIX = "spell:";

    enum Operation { DAMAGE, DESTROY, COUNTER, RETURN_TO_HAND, DRAW, GAIN_LIFE, ADD_MANA, EXILE_CONTROLLER_GAINS_POWER }

    static Optional<SpellAbility> of(Set<String> abilities) {
        List<String> keys = abilities.stream().filter(key -> key.startsWith(PREFIX)).toList();
        if (keys.size() != 1) return Optional.empty();
        String[] parts = keys.getFirst().substring(PREFIX.length()).split(":", -1);
        if (parts.length != 3) throw new IllegalStateException("Malformed spell ability key: " + keys.getFirst());
        return Optional.of(new SpellAbility(Operation.valueOf(parts[0].toUpperCase(Locale.ROOT)), parts[1], parts[2]));
    }

    boolean targeted() { return !targetFilter.isEmpty(); }

    int amount(int chosenX) { return amount.equals("X") ? chosenX : Integer.parseInt(amount); }
}
