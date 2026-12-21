package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;
import org.osswe.mtg.game.ContinuousEffect.Layer;
import org.osswe.mtg.game.ContinuousEffect.Operation;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Creates "until end of turn" effects from resolving spells.
 *
 * <p>A change is one of: {@code <power>/<toughness>} with explicit signs, where a number may be {@code X}
 * ({@code +3/+3}, {@code +X/+0}); {@code switch} for switching power and toughness; or the ability key of a
 * gained keyword ({@code flying}).
 */
final class TemporaryEffects {
    private static final String SWITCH = "switch";

    private TemporaryEffects() {}

    /** The affected objects are fixed when the effect begins and never change afterwards (CR 611.2c). */
    static GameState add(GameState state, String change, int chosenX, Set<CardObjectReference> affected) {
        if (affected.isEmpty()) return state;
        // CR 613.7b: the timestamp is the moment the effect is created.
        return state.addUntilEndOfTurn(effect(change, chosenX, affected, state.revision() + 1));
    }

    private static ContinuousEffect effect(String change, int chosenX, Set<CardObjectReference> affected, long timestamp) {
        UUID id = UUID.randomUUID();
        if (change.equals(SWITCH)) {
            return new ContinuousEffect(id, timestamp, Layer.POWER_TOUGHNESS, 4, affected, Set.of(),
                    Operation.SWITCH_POWER_TOUGHNESS, Map.of(), 0, 0, null);
        }
        if (change.contains("/")) {
            String[] parts = change.split("/", -1);
            if (parts.length != 2) throw new IllegalStateException("Malformed power/toughness change: " + change);
            return new ContinuousEffect(id, timestamp, Layer.POWER_TOUGHNESS, 3, affected, Set.of(),
                    Operation.MODIFY_POWER_TOUGHNESS, Map.of(), number(parts[0], chosenX), number(parts[1], chosenX), null);
        }
        return new ContinuousEffect(id, timestamp, Layer.ABILITY, 0, affected, Set.of(),
                Operation.ADD_ABILITY, Map.of("value", change), 0, 0, null);
    }

    private static int number(String text, int chosenX) {
        return Integer.parseInt(text.replace("X", Integer.toString(chosenX)));
    }
}
