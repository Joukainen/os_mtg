package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.*;
import java.util.function.Supplier;

/**
 * Turns static abilities of permanents into continuous effects.
 *
 * <p>The general ability key is {@code static:<condition>:<change>:<whom>}. The condition is as in {@link Amounts#holds}
 * and often empty, the change as in {@link Changes}, and whom is {@code @this}, {@code @enchanted} or a filter as in
 * {@link Targets}. There are shorter keys for the most common ones:
 * <ul>
 * <li>{@code enchanted_pt:<power>/<toughness>}, for example Holy Strength {@code enchanted_pt:+1/+2}
 * <li>{@code enchanted_ability:<key>}, for example Flight {@code enchanted_ability:flying}
 * <li>{@code all_pt:<power>/<toughness>:<filter>}, for example Bad Moon {@code all_pt:+1/+1:creature black}
 * <li>{@code all_ability:<key>:<filter>} and {@code all_lose:<key>:<filter>}. The key may contain colons itself.
 * <li>{@code pt_while:<power>/<toughness>:<filter>}: this gets it while a permanent matches the filter
 * <li>{@code count_pt:<power>/<toughness>:<filter>}: this has that size, where {@code n} is how many permanents match.
 *     Example: Gaea's Avenger {@code count_pt:1+n/1+n:artifact opponent_controls}
 * </ul>
 * {@code lingers} on the same card means that these effects continue until end of turn when it leaves the battlefield.
 */
final class StaticEffects {
    private static final ContinuousEffectEngine LAYERS = new ContinuousEffectEngine();
    private static final Set<String> PREFIXES = Set.of("static", "enchanted_pt", "enchanted_ability", "all_pt", "all_ability", "all_lose", "pt_while", "count_pt");

    private static final String LINGERS = "lingers";

    private StaticEffects() {}

    /** @param stage as in {@link Changes#stage} */
    private record Static(CardInstance card, String key, int index, int stage, String condition, String change, String whom) {
        boolean needsTheTable() {
            return !condition.isEmpty() || !whom.startsWith("@") || change.matches(".*(count=|theirs=|grave=|counters|mv|power|toughness|hand|life).*");
        }
    }

    static List<ContinuousEffect> collect(GameState state) {
        List<ContinuousEffect> effects = new ArrayList<>();
        for (Scheduled.Lasting lasting : state.scheduled().lasting()) {
            if (TemporaryEffects.lasts(state, lasting)) effects.add(lasting.effect());
        }
        List<Static> all = new ArrayList<>();
        for (CardInstance card : state.cardInstances().values()) {
            if (card.zone() != Zone.BATTLEFIELD) continue;
            int index = 0;
            for (String key : state.cardDefinitions().get(card.cardDefinitionId()).abilities()) {
                if (PREFIXES.contains(key.substring(0, Math.max(0, key.indexOf(':'))))) all.add(read(card, key, 16 * index++));
            }
        }
        // "If this leaves the battlefield, this effect continues until end of turn."
        if (state.scheduled().seen() != null) {
            for (Scheduled.LastSeen last : state.scheduled().seen().gone().values()) {
                if (!last.characteristics().abilities().contains(LINGERS)) continue;
                int index = 0;
                for (String key : state.cardDefinitions().get(last.card().cardDefinitionId()).abilities()) {
                    if (PREFIXES.contains(key.substring(0, Math.max(0, key.indexOf(':'))))) all.add(read(last.card(), key, 16 * index++));
                }
            }
        }
        // What an effect applies to is settled in the first layer that it has a change in (CR 613.6).
        for (int stage = 0; stage < 4; stage++) {
            int current = stage;
            List<Static> now = all.stream().filter(one -> one.stage() == current)
                    .sorted(Comparator.comparingLong(one -> one.card().battlefieldTimestamp())).toList();
            if (now.isEmpty()) continue;
            boolean silenced = effects.stream().anyMatch(effect -> effect.operation() == ContinuousEffect.Operation.REMOVE_ALL_ABILITIES
                    || effect.operation() == ContinuousEffect.Operation.SET_LAND_TYPE);
            DerivedGameState derived = null;
            if (silenced || now.stream().anyMatch(Static::needsTheTable)) {
                List<ContinuousEffect> earlier = new ArrayList<>(effects);
                earlier.addAll(state.untilEndOfTurn());
                derived = LAYERS.project(state, earlier);
            }
            List<ContinuousEffect> added = new ArrayList<>();
            for (Static one : now) {
                if (silenced && !derived.characteristics(one.card().instanceId()).abilities().contains(one.key())) continue;
                apply(state, derived, one, added);
            }
            effects.addAll(added);
        }
        return effects;
    }

    private static Static read(CardInstance card, String key, int index) {
        String prefix = key.substring(0, key.indexOf(':')), rest = key.substring(prefix.length() + 1);
        // The filter is what follows the last colon, because an ability key can have colons too.
        int last = rest.lastIndexOf(':');
        String before = last < 0 ? rest : rest.substring(0, last), filter = last < 0 ? "" : rest.substring(last + 1);
        String condition = "", change = before, whom = filter;
        switch (prefix) {
            case "static" -> {
                condition = before.substring(0, before.indexOf(':'));
                change = before.substring(before.indexOf(':') + 1);
            }
            case "enchanted_pt", "enchanted_ability" -> {
                change = rest;
                whom = SpellAbility.ENCHANTED;
            }
            case "all_lose" -> change = "-" + before;
            case "pt_while" -> {
                condition = "any=" + filter;
                whom = "@this";
            }
            case "count_pt" -> {
                change = "size=" + before.replace("n", "count=" + filter);
                whom = "@this";
            }
            default -> { }
        }
        return new Static(card, key, index, Changes.stage(change), condition, change, whom);
    }

    private static void apply(GameState state, DerivedGameState derived, Static one, List<ContinuousEffect> effects) {
        CardInstance card = one.card();
        if (one.whom().equals(SpellAbility.ENCHANTED) && card.attachedTo() == null) return;
        StackObject source = new StackObject(card.instanceId(), StackObjectKind.TRIGGERED_ABILITY, card.controllerId(), null, card.instanceId(),
                one.key(), List.of(), null, new StackObject.SourceSnapshot(card.objectReference(), card.tapped()), 0);
        UUID enchanted = card.attachedTo() == null ? null : card.attachedTo().instanceId();
        if (enchanted != null && !state.cardInstances().containsKey(enchanted)) return;
        if (!one.condition().isEmpty() && !Amounts.holds(one.condition(), state, derived, source, enchanted, card.controllerId())) return;
        Set<CardObjectReference> affected = switch (one.whom()) {
            case "@this" -> Set.of(card.objectReference());
            case SpellAbility.ENCHANTED -> Set.of(card.attachedTo());
            default -> Targets.all(one.whom(), card.controllerId(), card.instanceId(), state, derived);
        };
        if (affected.isEmpty()) return;
        long most = card.instanceId().getMostSignificantBits(), least = card.instanceId().getLeastSignificantBits() + one.index();
        int[] used = {0};
        Supplier<UUID> ids = () -> new UUID(most, least + used[0]++);
        String change = one.change();
        for (String chosen : new String[] {"land", "color", "number"}) {
            if (!change.contains("chosen_" + chosen)) continue;
            String note = note(card, "note:" + chosen + "=");
            // The choice is made as it enters, so there is only a moment without one.
            if (note.isEmpty()) return;
            change = change.replace("chosen_" + chosen, note);
        }
        if (Changes.dependsOnTheAffected(change)) {
            for (CardObjectReference each : affected) {
                Supplier<UUID> perObject = () -> new UUID(each.instanceId().getMostSignificantBits() ^ most, each.instanceId().getLeastSignificantBits() ^ least + used[0]++);
                effects.addAll(Changes.of(change, Set.of(each), card.battlefieldTimestamp(),
                        text -> Amounts.value(text, state, derived, source, each.instanceId(), card.controllerId()), perObject));
            }
            return;
        }
        effects.addAll(Changes.of(change, affected, card.battlefieldTimestamp(),
                text -> Amounts.value(text, state, derived, source, enchanted, card.controllerId()), ids));
    }

    /** What a permanent remembers, such as a color that was chosen as it entered. */
    static String note(CardInstance card, String prefix) {
        return card.counters().keySet().stream().filter(kind -> kind.startsWith(prefix)).findFirst().map(kind -> kind.substring(prefix.length())).orElse("");
    }
}
