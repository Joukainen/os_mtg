package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.ControlEffect;

import java.util.*;
import java.util.function.Function;

/**
 * Decides who controls each permanent. {@code CardInstance.controllerId} always has the answer, and this class keeps it up
 * to date when an effect begins or ends. An Aura with {@code control_enchanted} gives its controller the permanent.
 */
final class Control {
    static final String CONTROL_ENCHANTED = "control_enchanted";
    private static final String CANNOT_BE_STOLEN = "cannot_be_stolen";

    private Control() {}

    /** @return the same state if nobody gains or loses control of anything */
    static GameState update(GameState state, Function<GameState, DerivedGameState> project) {
        GameState next = state;
        // One change can end another one, for example when the source of an effect is stolen.
        for (int i = 0; i < 8; i++) {
            GameState updated = once(next, project);
            if (updated == next) return next;
            next = updated;
        }
        return next;
    }

    private static GameState once(GameState state, Function<GameState, DerivedGameState> project) {
        Scheduled scheduled = state.scheduled();
        List<ControlEffect> effects = new ArrayList<>();
        for (CardInstance aura : state.cardInstances().values()) {
            if (aura.zone() == Zone.BATTLEFIELD && aura.attachedTo() != null
                    && state.cardDefinitions().get(aura.cardDefinitionId()).abilities().contains(CONTROL_ENCHANTED)) {
                effects.add(new ControlEffect(aura.attachedTo(), aura.controllerId(), aura.objectReference(), "aura", aura.battlefieldTimestamp()));
            }
        }
        if (effects.isEmpty() && scheduled.control().isEmpty() && scheduled.baseControllers().isEmpty()) return state;
        List<ControlEffect> lasting = scheduled.control().stream().filter(effect -> lasts(state, effect, project)).toList();
        effects.addAll(lasting);
        effects.sort(Comparator.comparingLong(ControlEffect::timestamp));

        Map<CardObjectReference, PlayerId> base = new HashMap<>(), wanted = new HashMap<>();
        scheduled.baseControllers().forEach((ref, player) -> {
            if (present(state, ref)) {
                base.put(ref, player);
                wanted.put(ref, player);
            }
        });
        // Guardian Beast keeps other players from gaining control of some artifacts.
        boolean guarded = state.cardInstances().values().stream().anyMatch(card -> card.zone() == Zone.BATTLEFIELD
                && state.cardDefinitions().get(card.cardDefinitionId()).abilities().stream().anyMatch(key -> key.contains(CANNOT_BE_STOLEN)));
        DerivedGameState derived = guarded ? project.apply(state) : null;
        if (guarded) effects.removeIf(effect -> present(state, effect.permanent()) && derived.characteristics(effect.permanent().instanceId()).abilities().contains(CANNOT_BE_STOLEN)
                && !state.cardInstances().get(effect.permanent().instanceId()).controllerId().equals(effect.controller()));
        for (ControlEffect effect : effects) {
            CardObjectReference ref = effect.permanent();
            if (!present(state, ref)) continue;
            base.putIfAbsent(ref, state.cardInstances().get(ref.instanceId()).controllerId());
            wanted.put(ref, effect.controller());
        }
        base.keySet().removeIf(ref -> effects.stream().noneMatch(effect -> effect.permanent().equals(ref)));
        GameState next = state;
        if (!lasting.equals(scheduled.control()) || !base.equals(scheduled.baseControllers())) {
            next = next.withScheduled(scheduled.with(edit -> {
                edit.control.clear();
                edit.control.addAll(lasting);
                edit.baseControllers.clear();
                edit.baseControllers.putAll(base);
            }));
        }
        for (var entry : wanted.entrySet()) next = give(next, entry.getKey().instanceId(), entry.getValue());
        return next;
    }

    private static boolean present(GameState state, CardObjectReference ref) {
        CardInstance card = state.cardInstances().get(ref.instanceId());
        return card != null && card.matches(ref) && card.zone() == Zone.BATTLEFIELD;
    }

    private static boolean lasts(GameState state, ControlEffect effect, Function<GameState, DerivedGameState> project) {
        if (!present(state, effect.permanent())) return false;
        if (effect.duration().equals("turn") || effect.duration().equals("forever")) return true;
        if (effect.source() == null || !present(state, effect.source())) return false;
        CardInstance source = state.cardInstances().get(effect.source().instanceId());
        return switch (effect.duration()) {
            case "present" -> true;
            case "source" -> source.controllerId().equals(effect.controller());
            case "source_tapped" -> source.controllerId().equals(effect.controller()) && source.tapped();
            case "tapped" -> source.tapped();
            case "weaker" -> source.tapped() && power(state, project, effect.permanent()) <= power(state, project, effect.source());
            default -> throw new IllegalStateException("Unknown duration: " + effect.duration());
        };
    }

    private static int power(GameState state, Function<GameState, DerivedGameState> project, CardObjectReference creature) {
        Integer power = project.apply(state).characteristics(creature.instanceId()).power();
        return power == null ? 0 : power;
    }

    private static GameState give(GameState state, UUID id, PlayerId controller) {
        CardInstance card = state.cardInstances().get(id);
        if (card.controllerId().equals(controller)) return state;
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(id, card.withController(controller, state.revision() + 1));
        Map<PlayerId, PlayerState> players = new HashMap<>();
        state.players().forEach((player, owner) -> {
            List<UUID> battlefield = new ArrayList<>(owner.battlefield());
            battlefield.remove(id);
            if (player.equals(controller)) battlefield.add(id);
            players.put(player, owner.withZones(owner.library(), owner.hand(), battlefield, owner.graveyard(), owner.exile(), owner.landPlaysThisTurn()));
        });
        return state.next(players, cards, state.stack(), state.step(), state.priority());
    }

    static GameState gain(GameState state, UUID permanent, PlayerId controller, CardObjectReference source, String duration) {
        CardObjectReference ref = state.cardInstances().get(permanent).objectReference();
        return state.withScheduled(state.scheduled().with(edit ->
                edit.control.add(new ControlEffect(ref, controller, source, duration, state.revision() + 1))));
    }
}
