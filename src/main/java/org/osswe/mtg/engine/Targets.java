package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Finds and rechecks targets.
 *
 * <p>Filters: {@code any} (creature or player), {@code player}, {@code spell}, or a description of a
 * permanent. A description lists words that must all match, with {@code |} between alternatives. A word is
 * a card type, a color, a subtype or {@code permanent}, and {@code non} in front of a type or color negates it.
 */
final class Targets {
    private static final Map<String, String> COLORS = Map.of("white", "W", "blue", "U", "black", "B", "red", "R", "green", "G");

    private Targets() {}

    static Optional<TargetReference> find(String filter, GameState state, DerivedGameState derived, UUID id) {
        if (filter.equals("spell")) {
            return state.stack().stream().filter(o -> o.objectId().equals(id) && isSpell(o)).findFirst()
                    .map(o -> new TargetReference("spell", id));
        }
        if ((filter.equals("any") || filter.equals("player")) && state.players().containsKey(new PlayerId(id))) {
            return Optional.of(new TargetReference("player", id));
        }
        return permanent(state, derived, id, c -> matches(filter, c));
    }

    /** The target of an Aura spell is defined by its enchant ability (CR 303.4a). */
    static Optional<TargetReference> findEnchantable(String auraText, PlayerId auraController, GameState state,
                                                     DerivedGameState derived, UUID id) {
        return permanent(state, derived, id, c -> StateBasedActionEngine.enchantAllows(auraText, auraController, c));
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

    private static boolean matches(String filter, DerivedCharacteristics c) {
        if (filter.equals("any")) return c.isCreature();
        if (filter.equals("player")) return false;
        return Arrays.stream(filter.split("\\|"))
                .anyMatch(option -> Arrays.stream(option.split(" ")).allMatch(word -> matchesWord(word, c)));
    }

    private static boolean matchesWord(String word, DerivedCharacteristics c) {
        if (word.equals("permanent")) return true;
        if (word.startsWith("non")) return !matchesWord(word.substring(3), c);
        if (COLORS.containsKey(word)) return c.colors().contains(COLORS.get(word));
        return c.cardTypes().stream().anyMatch(word::equalsIgnoreCase)
                || c.subtypes().stream().anyMatch(word::equalsIgnoreCase);
    }
}
