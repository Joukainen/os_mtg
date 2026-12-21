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
 * <p>Words with the id of an object or player are filled in while an ability resolves: {@code controlled_by=}, {@code owned_by=},
 * {@code blocking=} and {@code blocked_this_turn_by=}. {@code attached_to_yours=<type>} is about Auras on a permanent you control.
 *
 * <p>{@code spell}, {@code card_in_your_graveyard}, {@code card_in_graveyard} and {@code ability} can have words after them that
 * describe the card. An {@code ability} is an activated one on the stack. {@code opponent} is a player.
 */
final class Targets {
    private static final Map<String, String> COLORS = Map.of("white", "W", "blue", "U", "black", "B", "red", "R", "green", "G");

    private static final String SPELL = "spell";
    private static final String IN_GRAVEYARD = "card_in_your_graveyard";
    private static final String ANY_GRAVEYARD = "card_in_graveyard ";
    private static final String ABILITY = "ability ";

    private Targets() {}

    /** @param source the spell or permanent that has the target; its colors matter for protection */
    static Optional<TargetReference> find(String filter, PlayerId controller, UUID source, GameState state, DerivedGameState derived, UUID id) {
        if (filter.contains("|") && Arrays.stream(filter.split("\\|")).anyMatch(Targets::isNotForPermanents)) {
            return Arrays.stream(filter.split("\\|")).map(option -> find(option, controller, source, state, derived, id))
                    .flatMap(Optional::stream).findFirst();
        }
        if (filter.startsWith(SPELL)) {
            return state.stack().stream().filter(o -> o.objectId().equals(id) && isSpell(o))
                    .filter(o -> filter.equals(SPELL) || o.cardInstanceId() != null && isSuch(o, filter.substring(SPELL.length() + 1), controller, source, state, derived))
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
        DerivedCharacteristics c = derived.characteristics(spell.cardInstanceId());
        return Arrays.stream(filter.split(" ")).allMatch(word -> word.matches("mv[<>]?=\\d+") ? compare(c.manaCost().manaValueOnStack(spell.chosenX()), word.substring(2))
                : matches(word, controller, source, state, spell.cardInstanceId(), c));
    }

    private static boolean isNotForPermanents(String option) { return option.startsWith(SPELL) || option.startsWith(IN_GRAVEYARD) || option.startsWith(ABILITY); }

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
                    case "fought_this" -> state.scheduled().facts("blocked").stream().anyMatch(fact -> state.cardInstances().get(id).matches(fact.card()) && source.equals(fact.target())
                            || id.equals(fact.target()) && fact.card().instanceId().equals(source));
                    case "targets_your_permanent" -> state.stack().stream().filter(object -> id.equals(object.cardInstanceId())).flatMap(object -> object.targets().stream())
                            .map(target -> state.cardInstances().get(target.targetId()))
                            .anyMatch(card -> card != null && card.zone() == Zone.BATTLEFIELD && card.controllerId().equals(controller));
                    case "dealt_damage_to_opponent" -> state.scheduled().facts("damaged").stream().anyMatch(fact -> state.cardInstances().get(id).matches(fact.card())
                            && !fact.player().equals(controller));
                    case "since_turn_began" -> state.presentSinceControllersTurnBegan(state.cardInstances().get(id));
                    case "attacked_last_turn" -> state.cardInstances().get(id).counters("note:attacked_last_turn") > 0;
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
                            case "controlled_by" -> c.controllerId().value().toString().equals(rest);
                            case "owned_by" -> state.cardInstances().get(id).ownerId().value().toString().equals(rest);
                            case "blocking" -> state.combat() != null && state.combat().blocks().entrySet().stream()
                                    .anyMatch(block -> block.getKey().instanceId().equals(id) && block.getValue().instanceId().toString().equals(rest));
                            case "blocked_this_turn_by" -> state.scheduled().facts("blocked").stream()
                                    .anyMatch(fact -> id.equals(fact.target()) && fact.card().instanceId().toString().equals(rest));
                            default -> matchesWord(word, c);
                        };
                    }
                }));
    }

    private static boolean hasManaAbility(DerivedCharacteristics c) {
        return !ManaAbility.of(c).isEmpty() || c.abilities().stream().anyMatch(key -> key.startsWith("mana_tap") || key.startsWith("mana_instead")
                || ActivatedAbility.isKey(key) && ActivatedAbility.parse(key).makesMana());
    }

    private static boolean happened(GameState state, String key, UUID id) {
        return state.scheduled().facts(key).stream().anyMatch(fact -> state.cardInstances().get(id).matches(fact.card()));
    }

    private static boolean blocks(GameState state, UUID blocker, UUID attacker) {
        return state.combat() != null && state.combat().blocks().entrySet().stream()
                .anyMatch(block -> block.getKey().instanceId().equals(blocker) && block.getValue().instanceId().equals(attacker));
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
