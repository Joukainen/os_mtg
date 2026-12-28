package org.osswe.mtg.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * One step of what a spell or ability does.
 *
 * <p>A step is written {@code <operation>:<amount>:<filter>}, and the steps of one effect have {@code &} between them.
 * Example: Swords to Plowshares {@code spell:exile_controller_gains_power::creature}, Dark Ritual
 * {@code spell:add_mana:BBB:}, Simulacrum {@code spell:gain_life:damaged:&damage:damaged:creature you_control}. A card with
 * several {@code spell:} keys says "choose one".
 *
 * <p>The amount is explained in {@link Amounts}. The filter of the first step that has one, as in {@link Targets}, is the
 * target. A count in front asks for several targets: {@code 2*} exactly two, {@code X*} X of them and {@code +*} one or more.
 * Instead of a filter, a step can name what it is about: {@code @target}, {@code @chosen} for what an earlier step chose,
 * {@code @this}, {@code @enchanted}, {@code @event} for what caused a trigger, {@code @all <filter>} for everything that
 * matches, {@code @target <filter>} for the targets that match, {@code @this_card} for the source after it has gone to the
 * graveyard, and the players {@code @you}, {@code @opponent}, {@code @each}, {@code @active} and {@code @controller}, the
 * controller of the target. An empty filter means the source for an effect on a permanent, and otherwise the controller.
 *
 * <p>A condition in brackets comes first in a step: {@code [yes]} or {@code [no]} for the latest answer, or a condition
 * as in {@link Amounts#holds}.
 */
record SpellAbility(Operation operation, String amount, String targetFilter, String condition) {
    static final String PREFIX = "spell:";

    enum Operation { DAMAGE, DESTROY, COUNTER, RETURN_TO_HAND, DRAW, GAIN_LIFE, LOSE_LIFE, ADD_MANA, EXILE_CONTROLLER_GAINS_POWER,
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
        REGENERATE, FORBID_REGENERATION, TAP, UNTAP, TAP_OR_UNTAP, PREVENT_ALL_COMBAT_DAMAGE, DISCARD_AT_RANDOM, MILL, EXILE_GRAVEYARD,
        /** Puts the card on the battlefield under the controller's control. With the amount {@code chosen}, later steps can be about it. */
        PUT_ONTO_BATTLEFIELD,
        /** Counters a target that is a spell, and destroys one that is a permanent. */
        COUNTER_OR_DESTROY,
        DESTROY_AND_GAIN_MANA_VALUE, BURY_CONTROLLER_GAINS_MANA_VALUE,
        SACRIFICE, EXILE, DISCARD, DISCARD_HAND, PUT_ON_TOP, SHUFFLE,
        /** The amount is a count and a kind, such as {@code 1 +1/+1}. */
        ADD_COUNTERS, REMOVE_COUNTERS,
        /** The amount names a card in {@code tokens.json}, with a count in front if there are several. */
        CREATE_TOKEN,
        /** Prevents all combat damage the creature would deal this turn. */
        PREVENT_COMBAT_DAMAGE_BY,
        /** The amount is a number of damage to prevent, or {@code all}; the filter is who gets the shield. */
        PREVENT_DAMAGE,
        /** The next damage from the chosen source is prevented. The amount is the result, as in {@code Scheduled.Shield}. */
        SHIELD_FROM_CHOSEN,
        /** All damage from sources that match the amount is prevented this turn. */
        PREVENT_DAMAGE_FROM,
        /** An effect that lasts longer than the turn. The amount is {@code <duration> <change>}. */
        LASTING,
        /** The amount is a duration for {@code Scheduled.ControlEffect}. */
        GAIN_CONTROL,
        /** Controller of the target gains control of nothing; the opponent gets control of it. */
        GIVE_CONTROL,
        /** The amount is a moment, and the filter a whole step with {@code +++} instead of {@code &} between several. */
        LATER,
        EXILE_IF_DIES, POISON, REMOVE_FROM_COMBAT, EMPTY_MANA_POOL, REVEAL_HAND, GAME_IS_A_DRAW, LOSE_GAME, WHEEL_HAND,
        /** Remembers a number under the name in the filter, for later steps. */
        REMEMBER,
        /** Does nothing. It is only there to have a target that later steps are about. */
        TARGET,
        /** Notes something for the rest of the turn; the amount is the key of a {@code Scheduled.Fact}. */
        FACT,
        REVEAL,
        /** Damage to the target, and as much life for the controller, but no more than the target had. */
        DRAIN,
        /** Flips a coin; heads is yes. */
        FLIP_COIN,
        /** A rule that only one card has; the amount is its name in {@link UniqueEffects}. */
        UNIQUE,
        /** The amount is {@code <event> <who>}, and the filter whole steps as for {@code LATER}, for when it happens this turn. */
        WATCH,
        /** Starts again with the first step. */
        AGAIN,

        /** The steps from here on ask a player for something. */
        MAY, PAY,
        /** Shows cards to the controller: {@code hand}, or a number of cards from the top of the library, of the target player. */
        LOOK, CHOOSE, CHOOSE_HAND, CHOOSE_GRAVEYARD, CHOOSE_LIBRARY, CHOOSE_TOP, CHOOSE_OPTION,
        /** Some of the cards that were chosen or listed before, and all of them in an order. */
        CHOOSE_AMONG, ORDER,
        /** A number from zero to the amount, remembered as {@code number}. Words after the amount say what is counted. */
        CHOOSE_NUMBER,
        /** The name of any card, remembered as {@code option}, its place in {@code CardPool.names}. */
        CHOOSE_NAME,
        /** New targets for the spell that was just copied; none to keep them. */
        NEW_TARGETS,
        CHOOSE_SOURCE,

        /** Resolved by {@link PausedEffects}, because players make choices. */
        BALANCE, RECALL, FLIP_ORB }

    SpellAbility(Operation operation, String amount, String targetFilter) { this(operation, amount, targetFilter, ""); }

    /** The steps of an instant or sorcery with only one effect. */
    static Optional<SpellAbility> of(Set<String> abilities) {
        List<String> keys = keys(abilities);
        return keys.size() != 1 ? Optional.empty() : Optional.of(target(steps(keys.getFirst().substring(PREFIX.length()))));
    }

    /** The line with a bullet that describes one of the effects of a "choose one" spell. The keys are in the order of their numbers. */
    static String text(String oracleText, String key, Set<String> abilities) {
        List<String> bullets = oracleText.lines().filter(line -> line.startsWith("•")).map(line -> line.substring(1).trim()).toList();
        int index = keys(abilities).indexOf(key);
        return index < bullets.size() ? bullets.get(index) : null;
    }

    /** What the player can choose between when casting the card; usually only one. */
    static List<String> keys(Set<String> abilities) {
        return abilities.stream().filter(key -> key.startsWith(PREFIX)).sorted().toList();
    }

    /** Reads one step, with nothing after it. */
    static SpellAbility parse(String text) {
        List<SpellAbility> steps = steps(text);
        if (steps.size() != 1) throw new IllegalStateException("Expected one step: " + text);
        return steps.getFirst();
    }

    static List<SpellAbility> steps(String text) {
        List<SpellAbility> steps = new ArrayList<>();
        for (String step : text.split("&")) {
            String condition = "";
            if (step.startsWith("[")) {
                condition = step.substring(1, step.indexOf(']'));
                step = step.substring(step.indexOf(']') + 1);
            }
            String[] parts = step.split(":", 3);
            if (parts.length != 3) throw new IllegalStateException("Malformed ability: " + text);
            Operation operation = Operation.valueOf(parts[0].toUpperCase(Locale.ROOT));
            // "later" contains a whole step, and gained abilities can contain colons.
            if (operation != Operation.LATER && operation != Operation.WATCH && operation != Operation.REMEMBER && parts[2].contains(":")) {
                int last = step.lastIndexOf(':');
                parts = new String[] {parts[0], step.substring(parts[0].length() + 1, last), step.substring(last + 1)};
            }
            steps.add(new SpellAbility(operation, parts[1], parts[2], condition));
        }
        return List.copyOf(steps);
    }

    /** The step that has the target, or the first one if nothing is targeted. */
    static SpellAbility target(List<SpellAbility> steps) {
        return steps.stream().filter(SpellAbility::targeted).findFirst().orElse(steps.getFirst());
    }

    /** Instead of a filter: the permanent that the source of the ability is attached to. */
    static final String ENCHANTED = "@enchanted";
    private static final Set<Operation> WITHOUT_TARGET = Set.of(Operation.UNTIL_END_OF_TURN_ALL, Operation.DESTROY_ALL,
            Operation.BURY_ALL, Operation.TAP_ALL, Operation.UNTAP_ALL, Operation.DAMAGE_ALL, Operation.DAMAGE_ALL_AND_PLAYERS,
            Operation.LATER, Operation.WATCH, Operation.AGAIN, Operation.REMEMBER, Operation.LOOK, Operation.CHOOSE_AMONG, Operation.ORDER,
            Operation.CHOOSE_NUMBER, Operation.CHOOSE_NAME, Operation.NEW_TARGETS, Operation.CHOOSE_OPTION, Operation.CHOOSE, Operation.CHOOSE_HAND, Operation.CHOOSE_GRAVEYARD,
            Operation.CHOOSE_LIBRARY, Operation.CHOOSE_TOP, Operation.CHOOSE_SOURCE);

    boolean targeted() { return !targetFilter.isEmpty() && !targetFilter.startsWith("@") && !WITHOUT_TARGET.contains(operation); }

    /** Whether everything that matches the filter is affected, without a target. */
    boolean affectsAll() { return WITHOUT_TARGET.contains(operation) || targetFilter.startsWith("@all "); }

    /** The filter without the number of targets in front, or without {@code @all}. */
    String filter() {
        if (targetFilter.startsWith("@all ")) return targetFilter.substring(5);
        return targetFilter.substring(targetFilter.indexOf('*') + 1);
    }

    /** How many targets: a number, {@code X}, {@code +}, or {@code 0-3} for up to three. */
    String targetCount() { return targetFilter.contains("*") ? targetFilter.substring(0, targetFilter.indexOf('*')) : "1"; }

    /** Whether there can be fewer targets than the highest number. */
    boolean upTo() { return targetCount().startsWith("0-"); }

    /** The highest number of targets that a count such as {@code 0-3} allows; 1 for a single target. */
    int most() { return upTo() ? Integer.parseInt(targetCount().substring(2)) : 1; }

    boolean interactive() { return operation.compareTo(Operation.MAY) >= 0 && operation.compareTo(Operation.CHOOSE_SOURCE) <= 0; }

    boolean dividesDamage() { return operation == Operation.DIVIDED_DAMAGE; }

    /** Whether the step is resolved by {@link PausedEffects}. */
    boolean special() {
        return Set.of(Operation.BALANCE, Operation.RECALL, Operation.FLIP_ORB, Operation.SEARCH_LIBRARY).contains(operation);
    }

    static List<String> words(String filter) { return Arrays.asList(filter.split(" ")); }
}
