package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.*;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Destroying permanents, which regeneration can replace (CR 701.8, 701.15). Sacrificing is something else. */
final class Destruction {
    private Destruction() {}

    /** Destroys a permanent, unless it is {@code indestructible} or regenerates. */
    static GameState destroy(GameState state, DerivedGameState derived, UUID permanentId) {
        CardInstance permanent = state.cardInstances().get(permanentId);
        DerivedCharacteristics c = derived.characteristics(permanentId);
        if (c.abilities().contains("indestructible")) return state;
        if (state.scheduled().facts("land_shield").stream().anyMatch(fact -> permanent.matches(fact.card()))) {
            return Zones.withCard(state.withScheduled(state.scheduled().with(edit -> edit.facts.remove(edit.facts.stream()
                    .filter(fact -> fact.key().equals("land_shield") && permanent.matches(fact.card())).findFirst().orElseThrow()))), permanent.withMarkedDamage(0));
        }
        if (always(state, permanent, c)) {
            return used(Zones.withCard(state, healed(permanent)), List.of(permanent.objectReference()));
        }
        if (!canRegenerate(state, permanent.objectReference(), 0)) return bury(state, derived, permanentId);
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(permanentId, healed(permanent));
        return used(state.next(state.players(), cards, state.stack(), state.step(), state.priority()), List.of(permanent.objectReference()));
    }

    /** Destroys a permanent that cannot be regenerated. */
    static GameState bury(GameState state, DerivedGameState derived, UUID permanentId) {
        return derived.characteristics(permanentId).abilities().contains("indestructible") ? state : Zones.bury(state, derived, permanentId);
    }

    static GameState destroyAll(GameState state, DerivedGameState derived, Collection<CardObjectReference> permanents, boolean regenerate) {
        GameState next = state;
        for (CardObjectReference permanent : permanents) {
            next = regenerate ? destroy(next, derived, permanent.instanceId()) : bury(next, derived, permanent.instanceId());
        }
        return next;
    }

    /**
     * Regenerates creatures that would be destroyed by lethal damage.
     *
     * @param regenerated collects the regenerated creatures; give them to {@link #used} afterwards
     */
    static BiFunction<GameState, CardInstance, CardInstance> replacement(List<CardObjectReference> regenerated) {
        return (state, creature) -> {
            CardObjectReference reference = creature.objectReference();
            DerivedCharacteristics c = new ContinuousEffectEngine().project(state, StaticEffects.collect(state)).characteristics(creature.instanceId());
            if (c.abilities().contains("indestructible")) return creature.withMarkedDamage(0);
            if (!always(state, creature, c) && !canRegenerate(state, reference, Collections.frequency(regenerated, reference))) return null;
            regenerated.add(reference);
            return healed(creature);
        };
    }

    /** Removes the shields that were used, and takes the creatures out of combat. */
    static GameState used(GameState state, List<CardObjectReference> regenerated) {
        GameState next = state;
        for (CardObjectReference reference : regenerated) next = next.withScheduled(next.scheduled().useRegeneration(reference));
        CombatState combat = next.combat();
        if (combat == null || regenerated.isEmpty()) return next;
        Set<CardObjectReference> remaining = Stream.concat(combat.attackers().stream(), combat.blocks().keySet().stream())
                .filter(fighter -> !regenerated.contains(fighter)).collect(Collectors.toSet());
        return next.withCombat(combat.retain(remaining));
    }

    /** "If this creature would be destroyed, regenerate it." */
    private static boolean always(GameState state, CardInstance permanent, DerivedCharacteristics c) {
        return c.abilities().contains("always_regenerates") && !state.scheduled().noRegeneration().contains(permanent.objectReference());
    }

    private static boolean canRegenerate(GameState state, CardObjectReference permanent, int alreadyUsed) {
        return !state.scheduled().noRegeneration().contains(permanent)
                && Collections.frequency(state.scheduled().regeneration(), permanent) > alreadyUsed;
    }

    private static CardInstance healed(CardInstance permanent) { return permanent.withTapped(true).withMarkedDamage(0); }
}
