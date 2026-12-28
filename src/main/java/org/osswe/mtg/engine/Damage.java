package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.Shield;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Everything that happens to damage before it is dealt, for damage from combat, spells and abilities alike.
 *
 * <p>Ability keys on the permanent that would be dealt damage, besides those of {@link Protection}:
 * {@code no_combat_damage_to}, {@code no_combat_damage_from=<filter>}, and {@code damage_removes_counters} (Rock Hydra).
 * On the source: {@code no_combat_damage_by}. On a permanent of the player who would be dealt damage:
 * {@code redirect_to_this=<filter>} and {@code redirect_combat_to_this=<filter>} while it is untapped,
 * {@code caps_damage_from=<filter>} (Forethought Amulet) and {@code damage_leaves_one_life} (Ali from Cairo).
 */
final class Damage {
    private Damage() {}

    /** The fact that no damage can be prevented this turn. Effects that would prevent it are not used up, and can still do other things (CR 615.12). */
    static final String UNPREVENTABLE = "unpreventable";

    static boolean canBePrevented(GameState state) { return state.scheduled().facts(UNPREVENTABLE).isEmpty(); }

    /** Only for gaining life, which can be drawing cards instead. Nothing is random in that. */
    private static final Effects LIFE = new Effects(null, state -> new RulesSequencer().project(state));

    static boolean nobodyGainsLife(GameState state, DerivedGameState derived) {
        return state.players().values().stream().anyMatch(player -> has(derived, player, "nobody_gains_life"));
    }

    /** @param controller the controller of the source, for the event */
    static GameState deal(GameState state, DerivedGameState derived, UUID source, PlayerId controller, UUID recipient, int amount,
                          boolean combat, List<EngineEvent> events) {
        if (amount <= 0) return state;
        // Illusionary Mask: a face-down creature that would deal or be dealt damage is turned face up instead, and then it happens.
        GameState shown = FaceDown.turnUp(FaceDown.turnUp(state, source), recipient);
        if (shown != state || FaceDown.isOutdated(state, derived, source) || FaceDown.isOutdated(state, derived, recipient)) {
            return deal(shown, new ContinuousEffectEngine().project(shown, Stream.concat(StaticEffects.collect(shown).stream(), shown.untilEndOfTurn().stream()).toList()),
                    source, controller, recipient, amount, combat, events);
        }
        boolean preventable = canBePrevented(state);
        PlayerState player = state.players().get(new PlayerId(recipient));
        CardInstance permanent = player == null ? state.cardInstances().get(recipient) : null;
        if (player == null && (permanent == null || permanent.zone() != Zone.BATTLEFIELD)) return state;
        DerivedCharacteristics from = Amounts.characteristics(state, derived, source);
        StackObject resolving = combat || state.stack().isEmpty() ? null : state.stack().getLast();
        boolean spell = resolving != null && (resolving.kind() == StackObjectKind.SPELL || resolving.kind() == StackObjectKind.SPELL_COPY) && source.equals(Amounts.source(resolving));
        // Reverberation
        if (spell && !recipient.equals(controller.value()) && state.scheduled().facts("reverberates").stream().anyMatch(fact -> resolving.objectId().equals(fact.target()))) {
            return deal(state, derived, source, controller, controller.value(), amount, false, events);
        }
        if (permanent != null) {
            // Blood of the Martyr
            for (Scheduled.Fact martyr : state.scheduled().facts("martyred")) {
                if (permanent.matches(martyr.card())) return deal(state, derived, source, controller, martyr.player().value(), amount, combat, events);
            }
            boolean targeted = resolving != null && resolving.targets().stream().anyMatch(target -> target.targetId().equals(recipient));
            // Silhouette, and Bronze Horse
            if (preventable && targeted && state.scheduled().facts("silhouette").stream().anyMatch(fact -> permanent.matches(fact.card()))) return state;
            if (preventable && targeted && spell && derived.characteristics(recipient).abilities().contains("ignores_targeting_spells")
                    && !Targets.all("creature you_control another", permanent.controllerId(), recipient, state, derived).isEmpty()) return state;
            // Camel
            if (preventable && from.subtypes().contains("Desert") && state.combat() != null && state.combat().attackers().contains(permanent.objectReference())
                    && state.combat().bandOf(permanent.objectReference()).stream().anyMatch(one -> derived.characteristics(one.instanceId()).abilities().contains("band_ignores_deserts"))) return state;
        }
        GameState next = state;
        int left = amount;
        boolean certain = state.scheduled().facts("certain_damage").stream().anyMatch(fact -> recipient.equals(fact.target()));
        if (!certain) {
            if (preventable && state.scheduled().facts("deals_no_damage").stream().anyMatch(fact -> source.equals(fact.target()) && state.cardInstances().get(source).matches(fact.card()))) return state;
            if (preventable && combat && (state.scheduled().noCombat() || from.abilities().contains("no_combat_damage_by")
                    || contains(state, state.scheduled().noCombatDamage(), source) || contains(state, state.scheduled().noCombatDamage(), recipient)
                    || contains(state, state.scheduled().noDamageBy(), source))) return state;
            if (permanent != null) {
                DerivedCharacteristics to = derived.characteristics(recipient);
                if (preventable && Protection.preventsDamage(state, derived, source, recipient)) return state;
                if (preventable && combat && (to.abilities().contains("no_combat_damage_to") || to.abilities().stream()
                        .filter(key -> key.startsWith("no_combat_damage_from=")).anyMatch(key -> Targets.matches(
                                key.substring("no_combat_damage_from=".length()), to.controllerId(), recipient, state, source, from)))) return state;
            } else {
                for (UUID id : player.battlefield()) {
                    for (String key : derived.characteristics(id).abilities()) {
                        if (id.equals(source) || state.cardInstances().get(id).tapped()) continue;
                        String filter = key.startsWith("redirect_to_this=") ? key.substring("redirect_to_this=".length())
                                : combat && key.startsWith("redirect_combat_to_this=") ? key.substring("redirect_combat_to_this=".length()) : null;
                        if (filter != null && Targets.matches(filter, player.id(), id, state, source, from)) {
                            return deal(state, derived, source, controller, id, amount, combat, events);
                        }
                    }
                }
                if (left >= 3 && controls(derived, player, "caps_damage_from=", state, source, from)) left = 2;
            }
            for (Shield shield : state.scheduled().shields()) {
                if (left <= 0) break;
                if (!next.scheduled().shields().contains(shield) || !applies(state, shield, recipient, source, from) || shield.result().equals(ONLY_COMBAT) && !combat) continue;
                if (!preventable && !Set.of("reflect", "redirect").contains(shield.result())) continue;
                int stopped = shield.amount() < 0 ? left : Math.min(left, shield.amount());
                next = next.withScheduled(next.scheduled().with(edit -> {
                    int index = edit.shields.indexOf(shield);
                    if (shield.once() || shield.amount() >= 0 && shield.amount() <= stopped) edit.shields.remove(index);
                    else if (shield.amount() >= 0) edit.shields.set(index, shield.withAmount(shield.amount() - stopped));
                }));
                switch (shield.result()) {
                    case "" -> left -= stopped;
                    case "gain" -> {
                        left -= stopped;
                        next = LIFE.gainLife(next, derived, new PlayerId(recipient), stopped, events);
                    }
                    case "half" -> left -= left / 2;
                    case ONLY_COMBAT -> left = 1;
                    // Eye for an Eye is the source of this damage.
                    case "reflect" -> next = deal(next, derived, shield.other(), new PlayerId(recipient), from.controllerId().value(), left, false, events);
                    case "redirect" -> {
                        left -= stopped;
                        next = deal(next, derived, source, controller, shield.other(), stopped, combat, events);
                    }
                    default -> throw new IllegalStateException("Unknown shield: " + shield.result());
                }
            }
            if (permanent != null && derived.characteristics(recipient).abilities().contains("damage_removes_counters")) {
                CardInstance hydra = next.cardInstances().get(recipient);
                int removed = Math.min(left, hydra.counters("+1/+1"));
                if (preventable) left -= removed;
                next = Zones.withCard(next, hydra.withCounters("+1/+1", hydra.counters("+1/+1") - removed));
            }
        }
        if (left <= 0) return next;
        if (player != null) {
            PlayerState now = next.players().get(player.id());
            events.add(EngineEvent.damage(controller.value(), source, recipient, left));
            int life = now.lifeTotal() - left;
            if (life < 1 && now.lifeTotal() >= 1 && has(derived, now, "damage_leaves_one_life")) life = 1;
            return Zones.withPlayer(next, now.withLifeTotal(life));
        }
        CardInstance now = next.cardInstances().get(recipient);
        if (now.zone() != Zone.BATTLEFIELD) return next;
        events.add(EngineEvent.damage(controller.value(), source, recipient, left));
        // Runesword
        if (state.scheduled().facts("runed").stream().anyMatch(fact -> fact.card().instanceId().equals(source)) && derived.characteristics(recipient).isCreature()) {
            next = next.withScheduled(next.scheduled().with(edit -> {
                edit.noRegeneration.add(now.objectReference());
                edit.exileIfDies.add(now.objectReference());
            }));
        }
        return Zones.withCard(next, now.withMarkedDamage(now.markedDamage() + left));
    }

    /** Forcefield: all but 1 of the next combat damage. Other damage from the creature does not use up the shield. */
    private static final String ONLY_COMBAT = "all_but_1";

    private static boolean applies(GameState state, Shield shield, UUID recipient, UUID source, DerivedCharacteristics from) {
        boolean possible = !shield.result().equals("redirect") || state.players().containsKey(new PlayerId(shield.other()))
                || state.cardInstances().get(shield.other()) != null && state.cardInstances().get(shield.other()).zone() == Zone.BATTLEFIELD;
        return possible && shield.recipient().equals(recipient)
                && (shield.card() == null || state.cardInstances().get(recipient).matches(shield.card()))
                && (shield.source() == null || shield.source().equals(source))
                && (shield.sourceFilter().isEmpty() || Targets.matches(shield.sourceFilter(), from.controllerId(), source, state, source, from));
    }

    static boolean has(DerivedGameState derived, PlayerState player, String ability) {
        return player.battlefield().stream().anyMatch(id -> derived.characteristics(id) != null && derived.characteristics(id).abilities().contains(ability));
    }

    private static boolean controls(DerivedGameState derived, PlayerState player, String prefix, GameState state, UUID source, DerivedCharacteristics from) {
        return player.battlefield().stream().anyMatch(id -> derived.characteristics(id).abilities().stream()
                .filter(key -> key.startsWith(prefix)).anyMatch(key -> Targets.matches(key.substring(prefix.length()), player.id(), id, state, source, from)));
    }

    private static boolean contains(GameState state, Set<CardObjectReference> creatures, UUID id) {
        CardInstance card = state.cardInstances().get(id);
        return card != null && creatures.contains(card.objectReference());
    }
}
