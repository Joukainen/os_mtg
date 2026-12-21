package org.osswe.mtg.engine;

import org.osswe.mtg.game.CardObjectReference;
import org.osswe.mtg.game.ContinuousEffect;
import org.osswe.mtg.game.ContinuousEffect.Layer;
import org.osswe.mtg.game.ContinuousEffect.Operation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * Reads what a continuous effect does. Several changes have {@code ;} between them, and each is one of:
 * <ul>
 * <li>{@code <power>/<toughness>} with explicit signs, such as {@code +3/+3}, where a number is an amount as in {@link Amounts}
 * <li>{@code =<power>/<toughness>} for exactly those numbers, where {@code _} keeps the number it has;
 *     {@code size=} is the same for a card that defines its own size
 * <li>{@code switch} for switching power and toughness
 * <li>{@code type+<card type>}, {@code type-<card type>}, {@code subtype+<subtype>}, and {@code land=<basic land type>}
 * <li>{@code color=<letters>}, such as {@code color=R} or {@code color=BR}
 * <li>{@code lose_all}, for all abilities
 * <li>an ability key, with {@code -} in front if it is lost; a lost key can end with {@code *}
 * </ul>
 */
final class Changes {
    private Changes() {}

    static List<ContinuousEffect> of(String changes, Set<CardObjectReference> affected, long timestamp, ToIntFunction<String> number, Supplier<UUID> ids) {
        List<ContinuousEffect> effects = new ArrayList<>();
        for (String change : changes.split(";")) {
            if (change.equals("switch")) {
                effects.add(new ContinuousEffect(ids.get(), timestamp, Layer.POWER_TOUGHNESS, 4, affected, Set.of(),
                        Operation.SWITCH_POWER_TOUGHNESS, Map.of(), 0, 0, null));
            } else if (change.startsWith("size=")) {
                // A characteristic-defining ability applies before other effects (CR 613.3).
                effects.add(exact(change.substring(5), affected, 0, number, ids));
            } else if (change.startsWith("=")) {
                effects.add(exact(change.substring(1), affected, timestamp, number, ids));
            } else if (change.matches("[+-][^/:]+/[+-][^/:]+")) {
                String[] parts = change.split("/");
                effects.add(new ContinuousEffect(ids.get(), timestamp, Layer.POWER_TOUGHNESS, 3, affected, Set.of(),
                        Operation.MODIFY_POWER_TOUGHNESS, Map.of(), signed(parts[0], number), signed(parts[1], number), null));
            } else if (change.startsWith("land=")) {
                effects.add(of(Operation.SET_LAND_TYPE, Layer.TYPE, change.substring(5), affected, timestamp, ids));
            } else if (change.startsWith("type+") || change.startsWith("type-")) {
                effects.add(of(change.charAt(4) == '+' ? Operation.ADD_CARD_TYPE : Operation.REMOVE_CARD_TYPE, Layer.TYPE, change.substring(5), affected, timestamp, ids));
            } else if (change.startsWith("subtype+")) {
                effects.add(of(Operation.ADD_SUBTYPE, Layer.TYPE, change.substring(8), affected, timestamp, ids));
            } else if (change.startsWith("color=")) {
                effects.add(new ContinuousEffect(ids.get(), timestamp, Layer.COLOR, 0, affected, Set.of(), Operation.SET_COLORS,
                        Map.of("values", String.join(",", change.substring(6).split(""))), 0, 0, null));
            } else if (change.equals("lose_all")) {
                effects.add(of(Operation.REMOVE_ALL_ABILITIES, Layer.ABILITY, "all", affected, timestamp, ids));
            } else if (change.startsWith("-")) {
                effects.add(of(Operation.REMOVE_ABILITY, Layer.ABILITY, change.substring(1), affected, timestamp, ids));
            } else {
                effects.add(of(Operation.ADD_ABILITY, Layer.ABILITY, change, affected, timestamp, ids));
            }
        }
        return effects;
    }

    /** The first layer that any of the changes belongs to: 0 for land types, 1 for types and colors, 2 for abilities, 3 for size. */
    static int stage(String changes) {
        int stage = 3;
        for (String change : changes.split(";")) {
            stage = Math.min(stage, change.startsWith("land=") ? 0
                    : change.startsWith("type") || change.startsWith("subtype") || change.startsWith("color=") ? 1
                    : change.startsWith("=") || change.startsWith("size=") || change.equals("switch") || change.matches("[+-][^/:]+/[+-][^/:]+") ? 3 : 2);
        }
        return stage;
    }

    /** Whether the numbers depend on the permanent that is changed. */
    static boolean dependsOnTheAffected(String changes) { return changes.matches(".*\\b(mv|power|toughness|target_counters)\\b.*"); }

    private static ContinuousEffect of(Operation operation, Layer layer, String value, Set<CardObjectReference> affected, long timestamp, Supplier<UUID> ids) {
        return new ContinuousEffect(ids.get(), timestamp, layer, 0, affected, Set.of(), operation, Map.of("value", value), 0, 0, null);
    }

    private static ContinuousEffect exact(String size, Set<CardObjectReference> affected, long timestamp, ToIntFunction<String> number, Supplier<UUID> ids) {
        String[] parts = size.split("/");
        Map<String, String> values = new java.util.HashMap<>();
        if (!parts[0].equals("_")) values.put("power", Integer.toString(number.applyAsInt(parts[0])));
        if (!parts[1].equals("_")) values.put("toughness", Integer.toString(number.applyAsInt(parts[1])));
        return new ContinuousEffect(ids.get(), timestamp, Layer.POWER_TOUGHNESS, 2, affected, Set.of(),
                Operation.SET_POWER_TOUGHNESS, values, 0, 0, null);
    }

    private static int signed(String text, ToIntFunction<String> number) {
        int value = number.applyAsInt(text.substring(1));
        return text.charAt(0) == '-' ? -value : value;
    }
}
