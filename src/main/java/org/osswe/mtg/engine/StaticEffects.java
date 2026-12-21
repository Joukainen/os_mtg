package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;
import org.osswe.mtg.game.ContinuousEffect.Layer;
import org.osswe.mtg.game.ContinuousEffect.Operation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Turns static abilities of permanents into continuous effects.
 *
 * <p>Ability keys, with filters as in {@link Targets}:
 * <ul>
 * <li>{@code enchanted_pt:<power>/<toughness>}, for example Holy Strength {@code enchanted_pt:+1/+2}
 * <li>{@code enchanted_ability:<key>}, for example Flight {@code enchanted_ability:flying}
 * <li>{@code all_pt:<power>/<toughness>:<filter>}, for example Bad Moon {@code all_pt:+1/+1:creature black}
 * <li>{@code all_ability:<key>:<filter>} and {@code all_lose:<key>:<filter>}. The key may contain colons itself.
 * <li>{@code pt_while:<power>/<toughness>:<filter>}: this gets it while a permanent matches the filter
 * <li>{@code count_pt:<power>/<toughness>:<filter>}: this has that size, where {@code n} is how many permanents match.
 *     Example: Gaea's Avenger {@code count_pt:1+n/1+n:artifact opponent_controls}
 * </ul>
 */
final class StaticEffects {
    private static final ContinuousEffectEngine LAYERS = new ContinuousEffectEngine();

    private StaticEffects() {}

    static List<ContinuousEffect> collect(GameState state) {
        List<ContinuousEffect> effects = new ArrayList<>();
        List<Filtered> filtered = new ArrayList<>();
        for (CardInstance card : state.cardInstances().values()) {
            if (card.zone() != Zone.BATTLEFIELD) continue;
            int index = 0;
            for (String key : state.cardDefinitions().get(card.cardDefinitionId()).abilities()) {
                String[] parts = key.split(":", 3);
                UUID id = new UUID(card.instanceId().getMostSignificantBits(), card.instanceId().getLeastSignificantBits() + index++);
                switch (parts[0]) {
                    case "enchanted_pt" -> {
                        if (card.attachedTo() != null) effects.add(size(id, card, parts[1], Set.of(card.attachedTo())));
                    }
                    case "enchanted_ability" -> {
                        if (card.attachedTo() != null) effects.add(ability(id, card, Operation.ADD_ABILITY, parts[1], Set.of(card.attachedTo())));
                    }
                    case "all_pt", "all_ability", "all_lose", "pt_while", "count_pt" -> {
                        // The filter is what follows the last colon, because an ability key can have colons too.
                        int last = key.lastIndexOf(':');
                        filtered.add(new Filtered(id, card, new String[] {parts[0], key.substring(parts[0].length() + 1, last), key.substring(last + 1)}));
                    }
                    default -> { }
                }
            }
        }
        if (filtered.isEmpty()) return effects;

        // What the filters ask for, types and colors, is settled in earlier layers than what these effects change (CR 613.1).
        List<ContinuousEffect> earlier = new ArrayList<>(effects);
        earlier.addAll(state.untilEndOfTurn());
        DerivedGameState derived = LAYERS.project(state, earlier);
        for (Filtered effect : filtered) {
            CardInstance card = effect.card();
            Set<CardObjectReference> matching = Targets.all(effect.parts()[2], card.controllerId(), card.instanceId(), state, derived);
            Set<CardObjectReference> self = Set.of(card.objectReference());
            String change = effect.parts()[1];
            if (effect.parts()[0].equals("count_pt")) {
                effects.add(counted(effect.id(), change, matching.size(), self));
            } else if (!matching.isEmpty()) {
                effects.add(switch (effect.parts()[0]) {
                    case "all_pt" -> size(effect.id(), card, change, matching);
                    case "pt_while" -> size(effect.id(), card, change, self);
                    case "all_lose" -> ability(effect.id(), card, Operation.REMOVE_ABILITY, change, matching);
                    default -> ability(effect.id(), card, Operation.ADD_ABILITY, change, matching);
                });
            }
        }
        return effects;
    }

    private record Filtered(UUID id, CardInstance card, String[] parts) {}

    private static ContinuousEffect size(UUID id, CardInstance source, String change, Set<CardObjectReference> affected) {
        String[] numbers = change.split("/");
        return new ContinuousEffect(id, source.battlefieldTimestamp(), Layer.POWER_TOUGHNESS, 3, affected, Set.of(),
                Operation.MODIFY_POWER_TOUGHNESS, Map.of(), Integer.parseInt(numbers[0]), Integer.parseInt(numbers[1]), null);
    }

    private static ContinuousEffect ability(UUID id, CardInstance source, Operation operation, String key, Set<CardObjectReference> affected) {
        return new ContinuousEffect(id, source.battlefieldTimestamp(), Layer.ABILITY, 0, affected, Set.of(), operation,
                Map.of("value", key), 0, 0, null);
    }

    /** The timestamp is zero because a characteristic-defining ability applies before other effects (CR 613.3). */
    private static ContinuousEffect counted(UUID id, String change, int count, Set<CardObjectReference> self) {
        String[] size = change.split("/");
        return new ContinuousEffect(id, 0, Layer.POWER_TOUGHNESS, 2, self, Set.of(), Operation.SET_POWER_TOUGHNESS,
                Map.of("power", number(size[0], count), "toughness", number(size[1], count)), 0, 0, null);
    }

    private static String number(String text, int count) {
        if (!text.endsWith("n")) return text;
        return Integer.toString(count + (text.equals("n") ? 0 : Integer.parseInt(text.substring(0, text.length() - 2))));
    }
}
