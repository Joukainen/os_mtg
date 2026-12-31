package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.Set;
import java.util.UUID;

/**
 * Protection from colors, and permanents that some sources cannot damage.
 *
 * <p>Ability keys: {@code protection_<color letter>}, and {@code no_damage_from=<filter>} with a filter for the source
 * as in {@link Targets}.
 */
final class Protection {
    static final String PROTECTION = "protection_";
    static final String NO_DAMAGE_FROM = "no_damage_from=";

    private Protection() {}

    /** Whether something with these colors may not target, block or damage the object (CR 702.16). */
    static boolean isProtected(DerivedCharacteristics object, Set<String> colors) {
        return colors.stream().anyMatch(color -> object.abilities().contains(PROTECTION + color));
    }

    /**
     * Whether something may target the object. Ability keys: {@code shroud}, {@code no_spell_targets}, {@code no_aura_targets}
     * for Aura spells, {@code no_ability_targets_from=<filter>} for abilities of matching sources, and {@code no_targets_from=<filter>} for spells too.
     */
    static boolean canBeTargeted(GameState state, DerivedCharacteristics object, UUID id, UUID source, DerivedCharacteristics from) {
        if (isProtected(object, from.colors()) || object.abilities().contains("shroud")) return false;
        if (object.abilities().stream().filter(key -> key.startsWith("no_targets_from="))
                .anyMatch(key -> Targets.matches(key.substring("no_targets_from=".length()), object.controllerId(), id, state, source, from))) return false;
        Zone zone = state.cardInstances().get(source).zone();
        // A spell with flashback is still in the graveyard when its targets are looked for. Only an ability has a trace of the card on the stack.
        boolean flashback = zone == Zone.GRAVEYARD && state.stack().stream().noneMatch(one -> source.equals(one.sourceCardInstanceId()))
                && state.cardDefinitions().get(state.cardInstances().get(source).cardDefinitionId()).abilities().stream().anyMatch(key -> key.startsWith("flashback:"));
        if (zone == Zone.HAND || zone == Zone.STACK || flashback) {
            return !object.abilities().contains("no_spell_targets") && !(object.abilities().contains("no_aura_targets") && from.subtypes().contains("Aura"));
        }
        return object.abilities().stream().filter(key -> key.startsWith("no_ability_targets_from="))
                .noneMatch(key -> Targets.matches(key.substring("no_ability_targets_from=".length()), object.controllerId(), id, state, source, from));
    }

    /** Whether all damage from this source to this permanent is prevented. */
    static boolean preventsDamage(GameState state, DerivedGameState derived, UUID source, UUID permanent) {
        DerivedCharacteristics from = Amounts.characteristics(state, derived, source), to = derived.characteristics(permanent);
        return isProtected(to, from.colors()) || to.abilities().stream().filter(key -> key.startsWith(NO_DAMAGE_FROM))
                .anyMatch(key -> Targets.matches(key.substring(NO_DAMAGE_FROM.length()), to.controllerId(), permanent, state, source, from));
    }
}
