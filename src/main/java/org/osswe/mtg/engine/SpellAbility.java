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
 * Dark Ritual {@code spell:add_mana:BBB:}. For an ability of a permanent, an effect on a permanent without a filter
 * affects that permanent itself, and {@code @enchanted} the one it is attached to.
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
        SHUFFLE_THEN_DRAW,
        /** Each player discards their hand, then draws the amount. */
        DISCARD_THEN_DRAW,
        /** Damage divided evenly, rounded down, among any number of targets. Each target after the first costs {1} more. */
        DIVIDED_DAMAGE,
        UNTAP_AND_PREVENT_COMBAT_DAMAGE,
        /** The source becomes a creature until end of turn. The amount is as in {@link TemporaryEffects#becomeCreature}. */
        BECOME_CREATURE,
        /** Destroys the target, which cannot be regenerated. */
        BURY,
        /** Everything that matches the filter, without targeting. */
        DESTROY_ALL, BURY_ALL, TAP_ALL, UNTAP_ALL, DAMAGE_ALL,
        /** Damage to each permanent that matches the filter, and to each player. */
        DAMAGE_ALL_AND_PLAYERS,
        /** The amount has two numbers: damage to the target, and to the controller. Example: {@code 4/2}. */
        DAMAGE_AND_YOU,
        /** Damage to the opponent, and as much life for the controller. */
        DRAIN_OPPONENT,
        REGENERATE, FORBID_REGENERATION, TAP, UNTAP, PREVENT_ALL_COMBAT_DAMAGE, DISCARD_AT_RANDOM, MILL, EXILE_GRAVEYARD,
        /** Puts the target on the battlefield under the controller's control. */
        PUT_ONTO_BATTLEFIELD,
        /** Counters a target that is a spell, and destroys one that is a permanent. */
        COUNTER_OR_DESTROY,
        DESTROY_AND_GAIN_MANA_VALUE, BURY_CONTROLLER_GAINS_MANA_VALUE,
        /** Resolved by {@link PausedEffects}, because players make choices. */
        BALANCE, RECALL, FLIP_ORB }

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

    /** Instead of a filter: the permanent that the source of the ability is attached to. */
    static final String ENCHANTED = "@enchanted";
    private static final Set<Operation> WITHOUT_TARGET = Set.of(Operation.UNTIL_END_OF_TURN_ALL, Operation.DESTROY_ALL,
            Operation.BURY_ALL, Operation.TAP_ALL, Operation.UNTAP_ALL, Operation.DAMAGE_ALL, Operation.DAMAGE_ALL_AND_PLAYERS);

    boolean targeted() { return !targetFilter.isEmpty() && !targetFilter.equals(ENCHANTED) && !WITHOUT_TARGET.contains(operation); }

    boolean dividesDamage() { return operation == Operation.DIVIDED_DAMAGE; }

    int amount(int chosenX) { return amount.equals("X") ? chosenX : Integer.parseInt(amount); }
}
