package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.*;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Destroying permanents, which regeneration can replace (CR 701.8, 701.15). Sacrificing is something else. */
final class Destruction {
    private Destruction() {}

    static GameState destroy(GameState state, UUID permanentId) {
        CardInstance permanent = state.cardInstances().get(permanentId);
        if (!canRegenerate(state, permanent.objectReference(), 0)) return bury(state, permanentId);
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(permanentId, healed(permanent));
        return used(state.next(state.players(), cards, state.stack(), state.step(), state.priority()), List.of(permanent.objectReference()));
    }

    /** Destroys a permanent that cannot be regenerated. */
    static GameState bury(GameState state, UUID permanentId) {
        return Zones.move(state, permanentId, Zone.GRAVEYARD, null, state.stack());
    }

    static GameState destroyAll(GameState state, Collection<CardObjectReference> permanents, boolean regenerate) {
        GameState next = state;
        for (CardObjectReference permanent : permanents) {
            next = regenerate ? destroy(next, permanent.instanceId()) : bury(next, permanent.instanceId());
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
            if (!canRegenerate(state, reference, Collections.frequency(regenerated, reference))) return null;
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

    private static boolean canRegenerate(GameState state, CardObjectReference permanent, int alreadyUsed) {
        return !state.scheduled().noRegeneration().contains(permanent)
                && Collections.frequency(state.scheduled().regeneration(), permanent) > alreadyUsed;
    }

    private static CardInstance healed(CardInstance permanent) { return permanent.withTapped(true).withMarkedDamage(0); }
}
