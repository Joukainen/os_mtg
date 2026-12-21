package org.osswe.mtg.engine;

import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;

import java.util.*;

/** Triggered abilities that are not tied to one step: "whenever an opponent draws", and delayed mana. */
final class TriggeredAbilities {
    /** Ability key for "Whenever an opponent draws a card, this deals 1 damage to that player." */
    static final String DAMAGE_WHEN_OPPONENT_DRAWS = "damage_when_opponent_draws";
    private static final String DELAYED_MANA = "delayed_mana:";

    private TriggeredAbilities() {}

    /** One trigger for each card drawn, for each such permanent the other player controls. */
    static List<StackObject> forDraws(GameState state, List<EngineEvent> events) {
        List<StackObject> triggers = new ArrayList<>();
        for (EngineEvent event : events) {
            if (event.type() != EventType.CARD_DRAWN) continue;
            state.cardInstances().values().stream()
                    .filter(card -> card.zone() == Zone.BATTLEFIELD && !card.controllerId().value().equals(event.playerId()))
                    .filter(card -> state.cardDefinitions().get(card.cardDefinitionId()).abilities().contains(DAMAGE_WHEN_OPPONENT_DRAWS))
                    .sorted(Comparator.comparing(CardInstance::instanceId))
                    .forEach(card -> triggers.add(StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, card.controllerId(),
                            card, DAMAGE_WHEN_OPPONENT_DRAWS, List.of())));
        }
        return triggers;
    }

    /** The active player's delayed mana. It is not a mana ability, so it uses the stack (CR 605.1b). */
    static List<StackObject> forMainPhase(GameState state) {
        return state.scheduled().delayedMana().stream().filter(mana -> mana.controllerId().equals(state.activePlayerId()))
                .map(mana -> StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, mana.controllerId(),
                        state.cardInstances().get(mana.sourceId()), DELAYED_MANA + mana.amount(), List.of())).toList();
    }

    static boolean resolves(String key) { return key.equals(DAMAGE_WHEN_OPPONENT_DRAWS) || key.startsWith(DELAYED_MANA); }

    static GameState resolve(GameState state, StackObject trigger, List<EngineEvent> events) {
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        PlayerId controller = trigger.controllerId();
        if (trigger.abilityKey().startsWith(DELAYED_MANA)) {
            ManaPool added = ManaPool.of("C".repeat(Integer.parseInt(trigger.abilityKey().substring(DELAYED_MANA.length()))));
            players.computeIfPresent(controller, (id, player) -> player.withManaPool(player.manaPool().plus(added)));
            events.add(EngineEvent.of(EventType.MANA_ADDED, controller.value(), trigger.sourceCardInstanceId()));
        } else {
            // With two players, the opponent who drew is always the other player.
            PlayerId drawer = players.keySet().stream().filter(id -> !id.equals(controller)).findFirst().orElseThrow();
            players.computeIfPresent(drawer, (id, player) -> player.withLifeTotal(player.lifeTotal() - 1));
            events.add(EngineEvent.damage(controller.value(), trigger.sourceCardInstanceId(), drawer.value(), 1));
        }
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }
}
