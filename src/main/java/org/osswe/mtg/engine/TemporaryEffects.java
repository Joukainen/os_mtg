package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;
import org.osswe.mtg.game.ContinuousEffect.Layer;
import org.osswe.mtg.game.ContinuousEffect.Operation;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Creates "until end of turn" effects from resolving spells and abilities.
 *
 * <p>A change is one of: {@code <power>/<toughness>} with explicit signs, where a number may be {@code X}
 * ({@code +3/+3}, {@code +X/+0}); {@code switch} for switching power and toughness; or the ability key of a
 * gained keyword ({@code flying}), with {@code -} in front of a lost one ({@code -flying}). With {@code =} in front,
 * power and toughness become exactly those numbers ({@code =0/2}). Several changes have {@code ;} between them.
 */
final class TemporaryEffects {
    private static final String SWITCH = "switch";

    private TemporaryEffects() {}

    /** The affected objects are fixed when the effect begins and never change afterwards (CR 611.2c). */
    static GameState add(GameState state, String change, int chosenX, Set<CardObjectReference> affected) {
        if (affected.isEmpty()) return state;
        // CR 613.7b: the timestamp is the moment the effect is created.
        GameState next = state;
        for (String one : change.split(";")) next = next.addUntilEndOfTurn(effect(one, chosenX, affected, state.revision() + 1));
        return next;
    }

    /**
     * Adds card types, a creature type, and power and toughness. It keeps its other types.
     *
     * @param change power and toughness, the creature type and the card types, such as {@code 2/2 Assembly-Worker Artifact Creature}
     */
    static GameState becomeCreature(GameState state, String change, CardObjectReference permanent) {
        String[] words = change.split(" ");
        String[] size = words[0].split("/");
        long timestamp = state.revision() + 1;
        Set<CardObjectReference> affected = Set.of(permanent);
        GameState next = state.addUntilEndOfTurn(new ContinuousEffect(UUID.randomUUID(), timestamp, Layer.TYPE, 0, affected,
                Set.of(), Operation.ADD_SUBTYPE, Map.of("value", words[1]), 0, 0, null));
        for (int i = 2; i < words.length; i++) {
            next = next.addUntilEndOfTurn(new ContinuousEffect(UUID.randomUUID(), timestamp, Layer.TYPE, 0, affected,
                    Set.of(), Operation.ADD_CARD_TYPE, Map.of("value", words[i]), 0, 0, null));
        }
        return next.addUntilEndOfTurn(new ContinuousEffect(UUID.randomUUID(), timestamp, Layer.POWER_TOUGHNESS, 2, affected,
                Set.of(), Operation.SET_POWER_TOUGHNESS, Map.of("power", size[0], "toughness", size[1]), 0, 0, null));
    }

    private static ContinuousEffect effect(String change, int chosenX, Set<CardObjectReference> affected, long timestamp) {
        UUID id = UUID.randomUUID();
        if (change.equals(SWITCH)) {
            return new ContinuousEffect(id, timestamp, Layer.POWER_TOUGHNESS, 4, affected, Set.of(),
                    Operation.SWITCH_POWER_TOUGHNESS, Map.of(), 0, 0, null);
        }
        if (change.startsWith("=")) {
            String[] size = change.substring(1).split("/", -1);
            return new ContinuousEffect(id, timestamp, Layer.POWER_TOUGHNESS, 2, affected, Set.of(),
                    Operation.SET_POWER_TOUGHNESS, Map.of("power", size[0], "toughness", size[1]), 0, 0, null);
        }
        if (change.startsWith("-") && !change.contains("/")) {
            return new ContinuousEffect(id, timestamp, Layer.ABILITY, 0, affected, Set.of(),
                    Operation.REMOVE_ABILITY, Map.of("value", change.substring(1)), 0, 0, null);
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
