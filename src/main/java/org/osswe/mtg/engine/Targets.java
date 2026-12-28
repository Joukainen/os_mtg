package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Finds and rechecks targets.
 *
 * <p>Filters: {@code any} (creature or player), {@code player}, {@code spell}, {@code card_in_your_graveyard}, or a
 * description of a permanent. A description lists words that must all match, with {@code |} between alternatives. A word is
 * a card type, a color, a subtype or {@code permanent}, and {@code non} in front of a type or color negates it.
 * The words {@code attacking}, {@code blocking}, {@code tapped}, {@code untapped}, {@code enchanted}, {@code token},
 * {@code nontoken}, {@code you_control}, {@code opponent_controls} and {@code you_own} describe the current situation.
 * {@code attacked_this_turn}, {@code blocked_this_turn}, {@code damaged_this_turn} and {@code damaged_by_this} ask what has
 * happened, {@code unblocked}, {@code blocked_by_this}, {@code blocking_this} and {@code fighting_this} about combat now, {@code fought_this} about this turn, and
 * {@code enchanted_by_this} and {@code attached_to=<type>} about Auras. {@code chosen_color} is what the source remembers. {@code this} and
 * {@code another} compare with the source. {@code power<=2} and {@code power>=3} limit the power, and {@code toughness} and {@code mv} are used
 * in the same way, also with {@code this_power} instead of the number. {@code mv=2} asks for a mana value, {@code name=Plague_Rats}
 * asks for a name, and the name of a keyword, such as {@code flying}, for that ability.
 *
 * <p>{@code defending} is a permanent of the player who is attacked, {@code could_attack}, {@code spared}, {@code left_pile},
 * {@code left_attacker} and {@code drawn_this_turn} ask for a fact about it, {@code created_by_this} and {@code mired_by_this}
 * about what the source has done, and {@code greatest=<type>} is one with the greatest mana value among those of its controller.
 * {@code controller_has=<word>} asks what its controller controls, {@code banded_with_this} who attacks in the same band, and
 * {@code animated} is an Aura on the creature it has put onto the battlefield, {@code tapped_for_this} what was tapped this turn to pay for abilities of the source.
 * {@code enchantable_by=<id>} is what an Aura could be attached to, {@code enchantable_by_this} the same for the source, and
 * {@code other_host=<id>} another permanent of the same type as the one the Aura is on.
 *
 * <p>Words with the id of an object or player are filled in while an ability resolves: {@code controlled_by=}, {@code owned_by=},
 * {@code blocking=} and {@code blocked_this_turn_by=}. {@code attached_to_yours=<type>} is about Auras on a permanent you control.
 *
 * <p>{@code spell}, {@code card_in_your_graveyard}, {@code card_in_graveyard} and {@code ability} can have words after them that
 * describe the card. {@code aimed_at_your_land} is a spell or ability of an opponent that has a land you control as a target. An {@code ability} is an activated one on the stack. {@code opponent} is a player.
 */
final class Targets {
    private static final Map<String, String> COLORS = Map.of("white", "W", "blue", "U", "black", "B", "red", "R", "green", "G");

    private static final String SPELL = "spell";
    private static final String IN_GRAVEYARD = "card_in_your_graveyard";
    private static final String ANY_GRAVEYARD = "card_in_graveyard ";
    private static final String ABILITY = "ability ";
    private static final String AT_YOUR_LAND = "aimed_at_your_land";

    private Targets() {}

    /** @param source the spell or permanent that has the target; its colors matter for protection */
    static Optional<TargetReference> find(String filter, PlayerId controller, UUID source, GameState state, DerivedGameState derived, UUID id) {
        if (filter.contains("|") && Arrays.stream(filter.split("\\|")).anyMatch(Targets::isNotForPermanents)) {
            return Arrays.stream(filter.split("\\|")).map(option -> find(option, controller, source, state, derived, id))
                    .flatMap(Optional::stream).findFirst();
        }
        // Teferi's Response: a spell or ability of an opponent, with a land of the player as a target.
        if (filter.equals(AT_YOUR_LAND)) {
            return state.stack().stream().filter(o -> o.objectId().equals(id) && !o.controllerId().equals(controller) && o.targets().stream().anyMatch(target -> {
                CardInstance land = state.cardInstances().get(target.targetId());
                return land != null && land.zone() == Zone.BATTLEFIELD && derived.characteristics(land.instanceId()).isLand() && derived.characteristics(land.instanceId()).controllerId().equals(controller);
            })).findFirst().map(o -> new TargetReference("spell", id));
        }
        if (filter.startsWith(SPELL)) {
            return state.stack().stream().filter(o -> o.objectId().equals(id) && isSpell(o))
                    .filter(o -> filter.equals(SPELL) || Amounts.source(o) != null && isSuch(o, filter.substring(SPELL.length() + 1), controller, source, state, derived))
                    .findFirst().map(o -> new TargetReference("spell", id));
        }
        if (filter.startsWith(IN_GRAVEYARD)) {
            return state.players().get(controller).graveyard().contains(id) && (filter.equals(IN_GRAVEYARD)
                    || matches(filter.substring(IN_GRAVEYARD.length() + 1), controller, source, state, id, derived.characteristics(id)))
                    ? Optional.of(TargetReference.card("card", state.cardInstances().get(id))) : Optional.empty();
        }
        if (filter.startsWith(ABILITY)) {
            return state.stack().stream().filter(o -> o.objectId().equals(id) && o.kind() == StackObjectKind.ACTIVATED_ABILITY)
                    .filter(o -> matches(filter.substring(ABILITY.length()), controller, source, state, o.sourceCardInstanceId(),
                            Amounts.characteristics(state, derived, o.sourceCardInstanceId())))
                    .findFirst().map(o -> new TargetReference("spell", id));
        }
        if (filter.startsWith(ANY_GRAVEYARD)) {
            return state.cardInstances().containsKey(id) && state.cardInstances().get(id).zone() == Zone.GRAVEYARD
                    && matches(filter.substring(ANY_GRAVEYARD.length()), controller, source, state, id, derived.characteristics(id))
                    ? Optional.of(TargetReference.card("card", state.cardInstances().get(id))) : Optional.empty();
        }
        if (state.players().containsKey(new PlayerId(id))) {
            PlayerId player = new PlayerId(id);
            if (!switch (filter) {
                case "any", "player" -> true;
                case "opponent" -> !player.equals(controller);
                case "player_who_attacked" -> state.scheduled().facts("attacked").stream().anyMatch(fact -> fact.player().equals(player));
                default -> false;
            }) return Optional.empty();
            return Optional.of(new TargetReference("player", id));
        }
        return permanent(state, derived, id, c -> matches(filter, controller, source, state, id, c)
                && Protection.canBeTargeted(state, c, id, source, Amounts.characteristics(state, derived, source)));
    }

    /** The mana value of a spell includes the chosen X (CR 202.3e). */
    private static boolean isSuch(StackObject spell, String filter, PlayerId controller, UUID source, GameState state, DerivedGameState derived) {
        UUID card = Amounts.source(spell);
        DerivedCharacteristics c = derived.characteristics(card);
        return Arrays.stream(filter.split(" ")).allMatch(word -> word.matches("half_mv=\\d+") ? compare(2 * c.manaCost().manaValueOnStack(spell.chosenX()), word.substring(7))
                : word.equals("targets_only_you") ? spell.targets().size() == 1 && spell.targets().getFirst().targetId().equals(controller.value())
                // Goblin Artisans
                : word.equals("not_targeted_by_namesakes") ? state.stack().stream().noneMatch(other -> other.kind() != StackObjectKind.SPELL && Amounts.source(other) != null
                        && !source.equals(Amounts.source(other)) && other.targets().stream().anyMatch(target -> target.targetId().equals(spell.objectId()))
                        && Amounts.characteristics(state, derived, Amounts.source(other)).name().equals(Amounts.characteristics(state, derived, source).name()))
                : word.matches("mv[<>]?=\\d+") ? compare(c.manaCost().manaValueOnStack(spell.chosenX()), word.substring(2))
                : matches(word, controller, source, state, card, c));
    }

    private static boolean isNotForPermanents(String option) { return option.startsWith(SPELL) || option.startsWith(IN_GRAVEYARD) || option.startsWith(ANY_GRAVEYARD) || option.startsWith(ABILITY); }

    /** All permanents that match a filter right now, without targeting them. */
    static Set<CardObjectReference> all(String filter, PlayerId controller, UUID source, GameState state, DerivedGameState derived) {
        return state.cardInstances().values().stream()
                .filter(card -> card.zone() == Zone.BATTLEFIELD
                        && matches(filter, controller, source, state, card.instanceId(), derived.characteristics(card.instanceId())))
                .map(CardInstance::objectReference).collect(Collectors.toSet());
    }

    /** The target of an Aura spell is defined by its enchant ability (CR 303.4a). */
    static Optional<TargetReference> findEnchantable(String auraText, PlayerId auraController, UUID aura, GameState state,
                                                     DerivedGameState derived, UUID id) {
        if (auraText.startsWith("Enchant creature card in a graveyard")) return find(ANY_GRAVEYARD + "creature", auraController, aura, state, derived, id);
        return permanent(state, derived, id, c -> StateBasedActionEngine.enchantAllows(auraText, auraController, c)
                && Protection.canBeTargeted(state, c, id, aura, derived.characteristics(aura)) && !c.abilities().contains("no_other_auras")
                && !c.abilities().contains("cannot_be_enchanted"));
    }

    /** CR 608.2b: the same object must still be there and still fit the description. */
    static boolean unchanged(TargetReference original, Optional<TargetReference> current) {
        return current.filter(original::equals).isPresent();
    }

    private static Optional<TargetReference> permanent(GameState state, DerivedGameState derived, UUID id,
                                                       Predicate<DerivedCharacteristics> legal) {
        CardInstance card = state.cardInstances().get(id);
        if (card == null || card.zone() != Zone.BATTLEFIELD || !legal.test(derived.characteristics(id))) return Optional.empty();
        return Optional.of(TargetReference.card("permanent", card));
    }

    private static boolean isSpell(StackObject object) {
        return object.kind() == StackObjectKind.SPELL || object.kind() == StackObjectKind.SPELL_COPY;
    }

    /** Whether an object fits a description of a permanent, for example one of several things a spell affects. */
    static boolean matches(String filter, PlayerId controller, UUID source, GameState state, UUID id, DerivedCharacteristics c) {
        if (filter.equals("any")) return c.isCreature();
        if (filter.equals("player") || filter.equals("opponent")) return false;
        return Arrays.stream(filter.split("\\|"))
                .anyMatch(option -> Arrays.stream(option.split(" ")).allMatch(word -> word.startsWith("non") && !word.equals("nontoken") ? !matches(word.substring(3), controller, source, state, id, c) : switch (word) {
                    case "attacking" -> state.combat() != null
                            && state.combat().attackers().contains(state.cardInstances().get(id).objectReference());
                    case "blocking" -> state.combat() != null
                            && state.combat().blocks().containsKey(state.cardInstances().get(id).objectReference());
                    case "you_control" -> c.controllerId().equals(controller);
                    case "opponent_controls" -> !c.controllerId().equals(controller);
                    case "tapped" -> state.cardInstances().get(id).tapped();
                    case "untapped" -> !state.cardInstances().get(id).tapped();
                    case "token" -> state.cardInstances().get(id).token();
                    case "nontoken" -> !state.cardInstances().get(id).token();
                    case "enchanted" -> state.cardInstances().values().stream().anyMatch(aura -> aura.zone() == Zone.BATTLEFIELD
                            && state.cardInstances().get(id).matches(aura.attachedTo()));
                    case "this" -> id.equals(source);
                    case "another" -> !id.equals(source);
                    case "you_own" -> state.cardInstances().get(id).ownerId().equals(controller);
                    case "enchanted_by_this" -> state.cardInstances().get(source).attachedTo() != null
                            && state.cardInstances().get(source).attachedTo().instanceId().equals(id);
                    case "chosen_color" -> c.colors().contains(StaticEffects.note(state.cardInstances().get(source), "note:color="));
                    case "attacked_this_turn" -> happened(state, "attacked", id);
                    case "blocked_this_turn" -> happened(state, "blocked", id);
                    case "damaged_this_turn" -> state.scheduled().facts("damage").stream().anyMatch(fact -> id.equals(fact.target()));
                    case "damaged_by_this" -> state.scheduled().facts("damage").stream().anyMatch(fact -> id.equals(fact.target())
                            && fact.card().instanceId().equals(source));
                    case "unblocked" -> state.combat() != null && state.combat().blockersDeclared()
                            && state.combat().attackers().stream().anyMatch(ref -> ref.instanceId().equals(id) && !state.combat().blocked().contains(ref));
                    case "blocked_by_this" -> blocks(state, source, id);
                    case "blocking_this" -> blocks(state, id, source);
                    case "fighting_this" -> blocks(state, source, id) || blocks(state, id, source);
                    // The creature it blocked or was blocked by may have left combat, or the source may have.
                    // Tidal Flats
                    case "blocking_unpaid" -> state.scheduled().facts("unpaid").stream().anyMatch(fact -> state.combat() != null && state.cardInstances().get(fact.card().instanceId()).matches(fact.card())
                            && state.combat().isBlocking(id, fact.card().instanceId()));
                    case "banded_with_this" -> state.combat() != null && !id.equals(source)
                            && state.combat().bandOf(state.cardInstances().get(source).objectReference()).contains(state.cardInstances().get(id).objectReference());
                    case "tapped_for_this" -> state.scheduled().facts("tapped_to_pay").stream()
                            .anyMatch(fact -> source.equals(fact.target()) && state.cardInstances().get(id).matches(fact.card()));
                    case "fought_this" -> state.scheduled().facts("blocked").stream().anyMatch(fact -> state.cardInstances().get(id).matches(fact.card()) && source.equals(fact.target())
                            || id.equals(fact.target()) && fact.card().instanceId().equals(source));
                    case "targets_your_permanent" -> state.stack().stream().filter(object -> id.equals(object.cardInstanceId())).flatMap(object -> object.targets().stream())
                            .map(target -> state.cardInstances().get(target.targetId()))
                            .anyMatch(card -> card != null && card.zone() == Zone.BATTLEFIELD && card.controllerId().equals(controller));
                    case "dealt_damage_to_opponent" -> state.scheduled().facts("damaged").stream().anyMatch(fact -> state.cardInstances().get(id).matches(fact.card())
                            && !fact.player().equals(controller));
                    case "since_turn_began" -> state.presentSinceControllersTurnBegan(state.cardInstances().get(id));
                    case "attacked_last_turn" -> state.cardInstances().get(id).counters("note:attacked_last_turn") > 0;
                    case "defending" -> !c.controllerId().equals(state.activePlayerId());
                    case "could_attack", "spared", "left_pile", "left_attacker" -> happened(state, word, id);
                    case "drawn_this_turn" -> happened(state, "drew", id);
                    case "created_by_this" -> remembers(state, id, "note:created_by=" + source);
                    case "mired_by_this" -> remembers(state, id, "note:mired_by=" + source);
                    case "animated" -> state.cardInstances().get(id).counters(StateBasedActionEngine.ANIMATED) > 0;
                    case "enchantable_by_this" -> canEnchant(state, source, id, c);
                    // The mark is about the name, so it stays when a permanent loses its abilities.
                    case "originally_antiquities" -> state.cardDefinitions().get(state.cardInstances().get(id).cardDefinitionId()).abilities().contains(word);
                    case "started_untapped" -> happened(state, "started_untapped", id);
                    case "sacrificed" -> state.scheduled().facts("sacrificed").stream().anyMatch(fact -> fact.card().instanceId().equals(id));
                    case "damaged_this" -> state.scheduled().facts("damage").stream().anyMatch(fact -> source.equals(fact.target())
                            && state.cardInstances().get(id).matches(fact.card()));
                    case "attached_to_this" -> state.cardInstances().get(id).attachedTo() != null
                            && state.cardInstances().get(id).attachedTo().instanceId().equals(source);
                    case "has_mana" -> hasManaAbility(c);
                    case "has_rampage" -> c.abilities().stream().anyMatch(key -> key.startsWith("rampage_"));
                    case "chosen_by_this" -> state.cardInstances().get(source).counters().containsKey("note:" + id);
                    default -> {
                        int equals = word.indexOf('=');
                        String rest = word.substring(equals + 1);
                        yield switch (equals < 0 ? "" : word.substring(0, equals)) {
                            case "attached_to" -> attachedTo(state, id, rest);
                            case "attached_to_yours" -> attachedTo(state, id, rest)
                                    && state.cardInstances().get(state.cardInstances().get(id).attachedTo().instanceId()).controllerId().equals(controller);
                            case "greatest" -> hasGreatestManaValue(state, id, c, rest);
                            case "enchantable_by" -> !rest.equals("null") && canEnchant(state, UUID.fromString(rest), id, c);
                            case "other_host" -> !rest.equals("null") && otherHost(state, UUID.fromString(rest), id, c);
                            case "controlled_by" -> c.controllerId().value().toString().equals(rest);
                            case "controller_has" -> controls(state, c.controllerId(), rest);
                            case "owned_by" -> state.cardInstances().get(id).ownerId().value().toString().equals(rest);
                            case "blocking" -> state.combat() != null && !rest.equals("null") && state.combat().isBlocking(id, UUID.fromString(rest));
                            case "blocked_this_turn_by" -> state.scheduled().facts("blocked").stream()
                                    .anyMatch(fact -> id.equals(fact.target()) && fact.card().instanceId().toString().equals(rest));
                            default -> matchesWord(word, c);
                        };
                    }
                }));
    }

    /** Whether the player controls a permanent like this, after everything that changes it. */
    private static boolean controls(GameState state, PlayerId player, String filter) {
        return CombatEngine.controls(state, new RulesSequencer().project(state), player, filter);
    }

    /** Also for a permanent that has just left the battlefield. */
    private static boolean remembers(GameState state, UUID id, String note) {
        if (state.cardInstances().get(id).counters(note) > 0) return true;
        Scheduled.LastSeen last = state.cardInstances().get(id).zone() == Zone.BATTLEFIELD ? null : state.scheduled().lastSeen(id);
        return last != null && last.card().counters(note) > 0;
    }

    /** Whether the Aura could be attached to the permanent, which is not the same as being able to target it. */
    private static boolean canEnchant(GameState state, UUID aura, UUID id, DerivedCharacteristics c) {
        var card = state.cardDefinitions().get(state.cardInstances().get(aura).cardDefinitionId());
        return state.cardInstances().get(id).zone() == Zone.BATTLEFIELD && !id.equals(aura) && !Protection.isProtected(c, card.colors())
                && !c.abilities().contains("no_other_auras") && !c.abilities().contains("cannot_be_enchanted")
                && StateBasedActionEngine.enchantAllows(card.oracleText(), state.cardInstances().get(aura).controllerId(), c);
    }

    private static boolean otherHost(GameState state, UUID aura, UUID id, DerivedCharacteristics c) {
        CardObjectReference host = state.cardInstances().get(aura).attachedTo();
        return host != null && !host.instanceId().equals(id) && canEnchant(state, aura, id, c)
                && (attachedTo(state, aura, "creature") && c.isCreature() || attachedTo(state, aura, "land") && c.isLand());
    }

    private static boolean hasGreatestManaValue(GameState state, UUID id, DerivedCharacteristics c, String type) {
        int value = c.manaCost().manaValue();
        return state.cardInstances().get(id).zone() == Zone.BATTLEFIELD && matchesWord(type, c)
                && state.players().get(c.controllerId()).battlefield().stream().map(other -> state.cardDefinitions().get(state.cardInstances().get(other).cardDefinitionId()))
                        .filter(other -> Arrays.stream(other.typeLine().split(" ")).anyMatch(type::equalsIgnoreCase)).allMatch(other -> other.manaCost().manaValue() <= value);
    }

    private static boolean hasManaAbility(DerivedCharacteristics c) {
        return !ManaAbility.of(c).isEmpty() || c.abilities().stream().anyMatch(key -> key.startsWith("mana_tap") || key.startsWith("mana_instead")
                || ActivatedAbility.isKey(key) && ActivatedAbility.parse(key).makesMana());
    }

    static boolean happened(GameState state, String key, UUID id) {
        return state.scheduled().facts(key).stream().anyMatch(fact -> state.cardInstances().get(id).matches(fact.card()));
    }

    private static boolean blocks(GameState state, UUID blocker, UUID attacker) {
        return state.combat() != null && state.combat().isBlocking(blocker, attacker);
    }

    /** Whether an Aura is on a permanent with this printed type. */
    private static boolean attachedTo(GameState state, UUID aura, String type) {
        CardObjectReference host = state.cardInstances().get(aura).attachedTo();
        return host != null && Arrays.stream(state.cardDefinitions().get(state.cardInstances().get(host.instanceId()).cardDefinitionId())
                .typeLine().split(" ")).anyMatch(type::equalsIgnoreCase);
    }

    private static boolean compare(Integer value, String condition) {
        if (value == null) return false;
        int number = Integer.parseInt(condition.replaceAll("^[<>=]+", ""));
        return condition.startsWith("<=") ? value <= number : condition.startsWith(">=") ? value >= number : value == number;
    }

    private static boolean matchesWord(String word, DerivedCharacteristics c) {
        if (word.equals("permanent")) return true;
        if (COLORS.containsKey(word)) return c.colors().contains(COLORS.get(word));
        if (word.matches("(power|toughness|mv)[<>]?=\\d+")) {
            int at = word.replaceAll("[<>=].*", "").length();
            return compare(word.startsWith("power") ? c.power() : word.startsWith("tough") ? c.toughness() : (Integer) c.manaCost().manaValue(), word.substring(at));
        }
        if (word.startsWith("name=")) return c.name().equals(word.substring(5).replace('_', ' '));
        return c.abilities().contains(word) || c.supertypes().stream().anyMatch(word::equalsIgnoreCase)
                || c.cardTypes().stream().anyMatch(word::equalsIgnoreCase)
                || c.subtypes().stream().anyMatch(word::equalsIgnoreCase);
    }
}
