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
 * {@code nontoken}, {@code you_control} and {@code opponent_controls} describe the current situation. {@code this} and
 * {@code another} compare with the source. {@code power<=2} and {@code power>=3} limit the power, {@code name=Plague_Rats}
 * asks for a name, and the name of a keyword, such as {@code flying}, for that ability.
 *
 * <p>{@code spell} and {@code card_in_your_graveyard} can have words after them that describe the card.
 */
final class Targets {
    private static final Map<String, String> COLORS = Map.of("white", "W", "blue", "U", "black", "B", "red", "R", "green", "G");

    private static final String SPELL = "spell";
    private static final String IN_GRAVEYARD = "card_in_your_graveyard";

    private Targets() {}

    /** @param source the spell or permanent that has the target; its colors matter for protection */
    static Optional<TargetReference> find(String filter, PlayerId controller, UUID source, GameState state, DerivedGameState derived, UUID id) {
        if (filter.contains("|") && Arrays.stream(filter.split("\\|")).anyMatch(Targets::isNotForPermanents)) {
            return Arrays.stream(filter.split("\\|")).map(option -> find(option, controller, source, state, derived, id))
                    .flatMap(Optional::stream).findFirst();
        }
        if (filter.startsWith(SPELL)) {
            return state.stack().stream().filter(o -> o.objectId().equals(id) && isSpell(o))
                    .filter(o -> filter.equals(SPELL) || o.cardInstanceId() != null && matches(filter.substring(SPELL.length() + 1),
                            controller, source, state, o.cardInstanceId(), derived.characteristics(o.cardInstanceId())))
                    .findFirst().map(o -> new TargetReference("spell", id));
        }
        if (filter.startsWith(IN_GRAVEYARD)) {
            return state.players().get(controller).graveyard().contains(id) && (filter.equals(IN_GRAVEYARD)
                    || matches(filter.substring(IN_GRAVEYARD.length() + 1), controller, source, state, id, derived.characteristics(id)))
                    ? Optional.of(TargetReference.card("card", state.cardInstances().get(id))) : Optional.empty();
        }
        if ((filter.equals("any") || filter.equals("player")) && state.players().containsKey(new PlayerId(id))) {
            return Optional.of(new TargetReference("player", id));
        }
        return permanent(state, derived, id, c -> matches(filter, controller, source, state, id, c)
                && !Protection.isProtected(c, derived.characteristics(source).colors()));
    }

    private static boolean isNotForPermanents(String option) { return option.startsWith(SPELL) || option.startsWith(IN_GRAVEYARD); }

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
                && !Protection.isProtected(c, derived.characteristics(aura).colors()));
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
        if (filter.equals("player")) return false;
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
                    default -> matchesWord(word, c);
                }));
    }

    private static boolean matchesWord(String word, DerivedCharacteristics c) {
        if (word.equals("permanent")) return true;
        if (COLORS.containsKey(word)) return c.colors().contains(COLORS.get(word));
        if (word.startsWith("power<=")) return c.power() != null && c.power() <= Integer.parseInt(word.substring(7));
        if (word.startsWith("power>=")) return c.power() != null && c.power() >= Integer.parseInt(word.substring(7));
        if (word.startsWith("name=")) return c.name().equals(word.substring(5).replace('_', ' '));
        return c.abilities().contains(word) || c.supertypes().stream().anyMatch(word::equalsIgnoreCase)
                || c.cardTypes().stream().anyMatch(word::equalsIgnoreCase)
                || c.subtypes().stream().anyMatch(word::equalsIgnoreCase);
    }
}
