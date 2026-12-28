package org.osswe.mtg.engine;

import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An activated ability that uses the stack, or one that makes mana but needs a choice.
 *
 * <p>Ability key: {@code activated:<cost>:<condition>:<steps>}. The cost has one or more parts with {@code _} between
 * them: mana, which is a number or symbols such as {@code {1}{W}} or {@code {X}}, {@code tap}, {@code sacrifice} and
 * {@code life} with an amount of life to pay. Parts with something in parentheses need a choice of the player, unless there
 * is only one way to pay: {@code sac(<filter>)}, {@code exile(<filter>)}, {@code discard(<filter>)} and {@code grave(<filter>)}
 * for exiling a card from your graveyard, all with a count and {@code *} in front if it is not one. {@code discard(random)},
 * {@code discard(self)}, {@code exile(self)} and {@code remove(<number> <kind of counter>)} need none. The steps are as in {@link SpellAbility}.
 * {@code tap(<filter>)} taps other permanents. {@code graves(<filter>)} exiles a card from any graveyard that has at least two such cards, and
 * {@code same(<filter>)} another one from the graveyard of the card that was chosen before it. {@code hostcost} is the mana cost of what an Aura is on.
 * {@code hand(<filter>)}, for exiling a card from your hand, is for the costs of spells; see {@link Casting}. {@code return(<filter>)} returns permanents
 * to the hand, and {@code return(self)} the source. {@code mill(<number>)} puts cards from the top of the library into the graveyard, and
 * {@code put(<kind of counter>)} puts a counter on the source.
 *
 * <p>Conditions have {@code ,} between them, and are explained in {@link #unmet}. Examples: Strip Mine
 * {@code activated:tap_sacrifice::destroy::land}, Atog {@code activated:sac(artifact)::until_end_of_turn:+2/+2:}.
 *
 * <p>{@code cycling:<cost>} is an ability that only works in the hand: pay the cost and discard the card to draw a card (CR 702.29).
 * {@code landcycling:<cost>:<filter>} searches for such a card instead. An ability with the condition {@code in_graveyard} only works in the graveyard.
 */
record ActivatedAbility(String key, ManaCost manaCost, String mana, boolean tap, boolean sacrifice, int life, List<Choice> choices,
                        String counters, boolean exileSelf, boolean discardSelf, boolean discardRandom, boolean returnSelf, int mill, String gained, String condition, List<SpellAbility> steps) {
    private static final String PREFIX = "activated:", CYCLING = "cycling:", LANDCYCLING = "landcycling:", IN_GRAVEYARD = "in_graveyard", HOST_COST = "hostcost";
    private static final Pattern PART = Pattern.compile("(\\d+|(?:\\{[0-9WUBRGCX]+})+|hostcost|tap|sacrifice|life\\d+|(sac|exile|discard|grave|graves|same|hand|remove|tap|return|mill|put)\\(([^)]*)\\))(_|$)");
    private static final Map<String, ActivatedAbility> PARSED = new ConcurrentHashMap<>();

    /** A part of the cost for which the player chooses cards. {@code how} is {@code sac}, {@code exile}, {@code discard}, {@code tap}, {@code grave}, {@code graves}, {@code same}, {@code return} or {@code hand}. A negative count is any number. */
    record Choice(String how, int count, String filter) {}

    static boolean isKey(String key) { return key.startsWith(PREFIX); }

    /** The abilities of a permanent, always in the same order. */
    static List<ActivatedAbility> all(Set<String> abilities) {
        return abilities.stream().filter(ActivatedAbility::isKey).sorted().map(ActivatedAbility::parse).filter(ability -> !ability.has(IN_GRAVEYARD)).toList();
    }

    /** What a card can do while it is in its owner's graveyard. */
    static List<ActivatedAbility> inGraveyard(Set<String> abilities) {
        return abilities.stream().filter(ActivatedAbility::isKey).sorted().map(ActivatedAbility::parse).filter(ability -> ability.has(IN_GRAVEYARD)).toList();
    }

    /** What a card can do while it is in its owner's hand. */
    static List<ActivatedAbility> inHand(Set<String> abilities) {
        return abilities.stream().filter(key -> key.startsWith(CYCLING) || key.startsWith(LANDCYCLING)).sorted().map(key -> {
            if (key.startsWith(CYCLING)) return parse(PREFIX + key.substring(CYCLING.length()) + "_discard(self)::draw:1:");
            String[] parts = key.substring(LANDCYCLING.length()).split(":", 2);
            return parse(PREFIX + parts[0] + "_discard(self)::choose_library:0-1:" + parts[1] + "&reveal::@chosen&return_to_hand::@chosen&shuffle::");
        }).toList();
    }

    static ActivatedAbility parse(String key) { return PARSED.computeIfAbsent(key, ActivatedAbility::read); }

    private static ActivatedAbility read(String key) {
        String[] parts = key.substring(PREFIX.length()).split(":", 3);
        if (parts.length != 3) throw new IllegalStateException("Malformed activated ability key: " + key);
        String mana = "", counters = null, gained = null;
        boolean tap = false, sacrifice = false, exileSelf = false, discardSelf = false, discardRandom = false, returnSelf = false;
        int life = 0, mill = 0, end = 0;
        List<Choice> choices = new ArrayList<>();
        Matcher cost = PART.matcher(parts[0]);
        while (cost.find() && cost.start() == end) {
            end = cost.end();
            String part = cost.group(1), argument = cost.group(3);
            if (part.matches("\\d+")) mana = "{" + part + "}";
            else if (part.startsWith("{")) mana = part;
            else if (part.equals(HOST_COST)) continue;
            else if (part.equals("tap")) tap = true;
            else if (part.equals("sacrifice")) sacrifice = true;
            else if (part.startsWith("life")) life = Integer.parseInt(part.substring(4));
            else if (cost.group(2).equals("remove")) counters = argument;
            else if (part.equals("exile(self)")) exileSelf = true;
            else if (part.equals("discard(self)")) discardSelf = true;
            else if (part.equals("return(self)")) returnSelf = true;
            else if (cost.group(2).equals("mill")) mill = Integer.parseInt(argument);
            else if (cost.group(2).equals("put")) gained = argument;
            else if (part.equals("discard(random)")) discardRandom = true;
            else {
                int star = argument.indexOf('*');
                choices.add(new Choice(cost.group(2), star < 0 ? 1 : argument.startsWith("any*") ? -1 : Integer.parseInt(argument.substring(0, star)), argument.substring(star + 1)));
            }
        }
        if (end != parts[0].length() || end == 0) throw new IllegalStateException("Malformed cost: " + key);
        return new ActivatedAbility(key, ManaCost.parse(mana), mana, tap, sacrifice, life, List.copyOf(choices), counters, exileSelf, discardSelf, discardRandom, returnSelf, mill, gained,
                parts[1], SpellAbility.steps(parts[2]));
    }

    /** The step that has the target. */
    SpellAbility effect() { return SpellAbility.target(steps); }

    /** An ability that only makes mana does not use the stack (CR 605.1a). */
    boolean makesMana() {
        return steps.stream().anyMatch(step -> step.operation() == SpellAbility.Operation.ADD_MANA) && steps.stream().noneMatch(SpellAbility::targeted);
    }

    /** Whether the permanent becomes a creature for a while, like Mishra's Factory. */
    boolean makesCreature() { return steps.stream().anyMatch(step -> step.operation() == SpellAbility.Operation.BECOME_CREATURE); }

    /** Whether the cost is the mana cost of the permanent that the source is attached to (Merseine). */
    boolean costsLikeHost() { return key.startsWith(PREFIX + HOST_COST); }

    boolean has(String word) { return Arrays.asList(condition.split(",")).contains(word); }

    /** Whether a permanent decides X, so that the player does not choose it. */
    boolean fixedX() { return has("x_is_pins"); }

    boolean anyPlayer() { return has("any_player"); }

    boolean onlyOpponents() { return has("opponents_only"); }

    /** Why the ability cannot be used right now, or null if its conditions are met. */
    String unmetCondition(GameState state, DerivedGameState derived, PlayerId actor, CardInstance permanent) {
        for (String one : condition.split(",")) {
            String unmet = switch (one) {
                case "", IN_GRAVEYARD, "any_player", "opponents_only", "host_controller_only", "x_is_pins", "x_not_zero" -> null;
                case "owner_only" -> permanent.ownerId().equals(actor) ? null : "Only its owner may activate this ability";
                case "once", "twice" -> used(state, permanent) < (one.equals("once") ? 1 : 2) ? null
                        : "This ability cannot be activated again this turn";
                case "since_your_turn" -> state.presentSinceControllersTurnBegan(permanent) ? null
                        : "You must have controlled this permanent since your turn began";
                default -> {
                    if (one.matches("[a-z_]+")) yield unmet(one, state, actor);
                    StackObject object = StackObject.ability(StackObjectKind.ACTIVATED_ABILITY, actor, permanent, key, List.of());
                    yield Amounts.holds(one, state, derived, object, null, actor) ? null : "This ability cannot be activated now";
                }
            };
            if (unmet != null) return unmet;
        }
        return null;
    }

    int used(GameState state, CardInstance permanent) {
        return (int) state.scheduled().facts("activated " + key).stream().filter(fact -> permanent.matches(fact.card())).count();
    }

    /** Conditions about the time, for abilities and for spells with {@code cast_only=<condition>}. Null if it is met. */
    static String unmet(String condition, GameState state, PlayerId actor) {
        boolean yourTurn = state.activePlayerId().equals(actor);
        GameStep step = state.step();
        boolean main = step == GameStep.PRECOMBAT_MAIN || step == GameStep.POSTCOMBAT_MAIN;
        boolean met = switch (condition) {
            case "seven_cards_in_hand" -> state.players().get(actor).hand().size() == 7;
            case "threshold" -> state.players().get(actor).graveyard().size() >= 7;
            case "your_turn" -> yourTurn;
            case "your_upkeep" -> yourTurn && step == GameStep.UPKEEP;
            case "opponents_upkeep" -> !yourTurn && step == GameStep.UPKEEP;
            case "upkeep" -> step == GameStep.UPKEEP;
            case "sorcery" -> yourTurn && main && state.stack().isEmpty();
            case "combat" -> step.ordinal() >= GameStep.BEGIN_COMBAT.ordinal() && step.ordinal() <= GameStep.END_COMBAT.ordinal();
            case "end_of_combat" -> step == GameStep.END_COMBAT;
            case "attackers_declared" -> step == GameStep.DECLARE_ATTACKERS;
            case "blockers_declared" -> step == GameStep.DECLARE_BLOCKERS;
            case "before_blockers" -> step.ordinal() < GameStep.DECLARE_BLOCKERS.ordinal();
            case "combat_before_blockers" -> step == GameStep.BEGIN_COMBAT || step == GameStep.DECLARE_ATTACKERS;
            case "before_combat_damage" -> step.ordinal() < GameStep.COMBAT_DAMAGE.ordinal();
            case "after_combat" -> step.ordinal() > GameStep.END_COMBAT.ordinal();
            case "opponents_turn_before_attack" -> !yourTurn && step.ordinal() < GameStep.DECLARE_ATTACKERS.ordinal();
            case "opponents_turn_after_upkeep" -> !yourTurn && step.ordinal() > GameStep.UPKEEP.ordinal();
            default -> throw new IllegalStateException("Unknown condition: " + condition);
        };
        return met ? null : "This can only be used " + switch (condition) {
            case "seven_cards_in_hand" -> "with exactly seven cards in hand";
            case "threshold" -> "with seven or more cards in your graveyard";
            case "sorcery" -> "in your main phase while the stack is empty";
            default -> "at this time: " + condition.replace('_', ' ');
        };
    }

    /** The line of the card's rules text that describes this ability, for showing it to a player. */
    String text(String oracleText, Set<String> abilities) {
        if (discardSelf) return oracleText.lines().filter(line -> line.matches("[A-Z][a-z]*cycling .*|Cycling .*") && (line.startsWith("Cycling ") == steps.getFirst().operation().equals(SpellAbility.Operation.DRAW))).findFirst().map(line -> line.replaceAll(" \\(.*\\)$", "")).orElse(null);
        // "Threshold" and the like are only names for the sentence after them.
        List<String> lines = oracleText.lines().map(line -> line.replaceFirst("^[A-Z][a-z]+ — ", "")).filter(line -> line.startsWith(mana) && line.contains(": ")
                && line.substring(0, line.indexOf(": ")).contains("{T}") == tap && line.contains("Add ") == makesMana()).toList();
        if (lines.isEmpty()) return null;
        // Abilities with the same mana cost are written in the same order as their keys.
        List<ActivatedAbility> alike = all(abilities).stream()
                .filter(other -> other.mana.equals(mana) && other.tap == tap && other.makesMana() == makesMana()).toList();
        int index = Math.max(0, alike.indexOf(this));
        // The words of the key tell more than the order, if one line has more of them than every other.
        List<String> words = Pattern.compile("[a-z]{3,}|[+-]\\d+/[+-]\\d+").matcher(key.substring(PREFIX.length())).results()
                .map(java.util.regex.MatchResult::group).filter(word -> !List.of("until", "end", "turn").contains(word)).distinct().toList();
        java.util.function.ToLongFunction<String> shared = one -> words.stream().filter(word -> one.toLowerCase(java.util.Locale.ROOT).contains(word)).count();
        long most = lines.stream().mapToLong(shared).max().orElse(0);
        List<String> best = lines.stream().filter(one -> shared.applyAsLong(one) == most).toList();
        String line = best.size() == 1 ? best.getFirst() : lines.get(Math.min(index, lines.size() - 1));
        List<String> bullets = oracleText.lines().filter(one -> one.startsWith("•")).toList();
        return line.contains("Choose one") && index < bullets.size() ? line.substring(0, line.indexOf(": ") + 2) + bullets.get(index).substring(1).trim() : line;
    }
}
