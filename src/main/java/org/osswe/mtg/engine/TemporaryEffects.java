package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;

/** Creates continuous effects from resolving spells and abilities. What they do is written as in {@link Changes}. */
final class TemporaryEffects {
    private TemporaryEffects() {}

    /** An effect until end of turn. The affected objects are fixed when it begins and never change afterwards (CR 611.2c). */
    static GameState add(GameState state, String change, ToIntFunction<String> number, Set<CardObjectReference> affected) {
        if (affected.isEmpty()) return state;
        GameState next = state;
        // CR 613.7b: the timestamp is the moment the effect is created.
        for (ContinuousEffect effect : Changes.of(change, affected, state.revision() + 1, number, UUID::randomUUID)) {
            next = next.addUntilEndOfTurn(effect);
        }
        return next;
    }

    /** An effect that lasts longer; see {@link Scheduled.Lasting}. */
    static GameState addLasting(GameState state, String change, ToIntFunction<String> number, Set<CardObjectReference> affected,
                                CardObjectReference source, String duration, PlayerId player) {
        if (affected.isEmpty()) return state;
        return state.withScheduled(state.scheduled().with(edit -> Changes.of(change, affected, state.revision() + 1, number, UUID::randomUUID)
                .forEach(effect -> edit.lasting.add(new Scheduled.Lasting(effect, source, duration, player)))));
    }

    /** Whether an effect that depends on something else than the turn still lasts. */
    static boolean lasts(GameState state, Scheduled.Lasting effect) {
        // Cyclopean Tomb: "for as long as it has a mire counter on it"
        if (effect.duration().equals("while_mire")) return effect.effect().affectedObjects().stream().anyMatch(ref -> state.cardInstances().containsKey(ref.instanceId())
                && state.cardInstances().get(ref.instanceId()).counters("mire") > 0);
        if (effect.source() == null || !effect.duration().startsWith("source")) return true;
        CardInstance source = state.cardInstances().get(effect.source().instanceId());
        return source != null && source.matches(effect.source()) && source.zone() == Zone.BATTLEFIELD
                && (!effect.duration().equals("source_tapped") || source.tapped());
    }

    /**
     * Adds card types, a creature type, and power and toughness. It keeps its other types.
     *
     * @param change power and toughness, the creature type and the card types, such as {@code 2/2 Assembly-Worker Artifact Creature}
     */
    static GameState becomeCreature(GameState state, String change, CardObjectReference permanent) {
        String[] words = change.split(" ");
        StringBuilder changes = new StringBuilder("subtype+" + words[1]);
        for (int i = 2; i < words.length; i++) changes.append(";type+").append(words[i]);
        return add(state, changes.append(";=").append(words[0]).toString(), Integer::parseInt, Set.of(permanent));
    }
}
