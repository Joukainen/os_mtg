package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.*;

/** Moves one card between zones and keeps every zone index consistent. */
final class Zones {
    private Zones() {}

    /**
     * Moves a card and replaces the stack in the same transition, because a card in the stack zone must
     * always have a matching stack object. The controller only matters for the battlefield and the stack.
     */
    static GameState move(GameState state, UUID cardId, Zone destination, PlayerId controller, List<StackObject> newStack) {
        CardInstance card = state.cardInstances().get(cardId);
        boolean controlled = destination == Zone.BATTLEFIELD || destination == Zone.STACK;
        PlayerId holder = controlled ? controller : card.ownerId();

        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(cardId, destination == Zone.BATTLEFIELD
                ? card.moveTo(destination, holder, state.revision() + 1)
                : card.moveTo(destination, holder));

        Map<PlayerId, PlayerState> players = new HashMap<>();
        for (PlayerState p : state.players().values()) {
            boolean receives = p.id().equals(holder);
            players.put(p.id(), p.withZones(
                    reindex(p.library(), cardId, receives && destination == Zone.LIBRARY),
                    reindex(p.hand(), cardId, receives && destination == Zone.HAND),
                    reindex(p.battlefield(), cardId, receives && destination == Zone.BATTLEFIELD),
                    reindex(p.graveyard(), cardId, receives && destination == Zone.GRAVEYARD),
                    reindex(p.exile(), cardId, receives && destination == Zone.EXILE),
                    p.landPlaysThisTurn()));
        }
        return state.next(players, cards, rememberSource(newStack, card), state.step(), state.priority());
    }

    /** Last known information is the source's state right before it leaves its zone (CR 113.7a, 608.2h). */
    private static List<StackObject> rememberSource(List<StackObject> stack, CardInstance leaving) {
        return stack.stream().map(object -> object.source() == null || !leaving.matches(object.source().object()) ? object
                : object.withSource(new StackObject.SourceSnapshot(leaving.objectReference(), leaving.tapped()))).toList();
    }

    private static List<UUID> reindex(List<UUID> zone, UUID cardId, boolean add) {
        if (!add && !zone.contains(cardId)) return zone;
        List<UUID> result = new ArrayList<>(zone);
        result.remove(cardId);
        if (add) result.add(cardId);
        return result;
    }
}
