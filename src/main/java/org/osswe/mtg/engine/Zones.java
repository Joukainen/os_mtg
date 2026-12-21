package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.*;
import java.util.random.RandomGenerator;

/** Moves cards between zones and keeps every zone index consistent. */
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

    /** Puts cards from a player's hand or graveyard into their library, and shuffles it. */
    static GameState shuffleIntoLibrary(GameState state, PlayerId owner, List<UUID> returning, RandomGenerator random) {
        PlayerState player = state.players().get(owner);
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        returning.forEach(id -> cards.put(id, cards.get(id).moveTo(Zone.LIBRARY, owner)));
        List<UUID> library = new ArrayList<>(player.library());
        library.addAll(returning);
        Collections.shuffle(library, random);
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(owner, player.withZones(library,
                player.hand().stream().filter(id -> !returning.contains(id)).toList(), player.battlefield(),
                player.graveyard().stream().filter(id -> !returning.contains(id)).toList(), player.exile(),
                player.landPlaysThisTurn()));
        return state.next(players, cards, state.stack(), state.step(), state.priority());
    }

    static GameState discard(GameState state, PlayerId actor, List<UUID> chosen, List<EngineEvent> events) {
        PlayerState player = state.players().get(actor);
        List<UUID> hand = new ArrayList<>(player.hand());
        List<UUID> graveyard = new ArrayList<>(player.graveyard());
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        for (UUID id : chosen) {
            hand.remove(id);
            graveyard.add(id);
            cards.put(id, cards.get(id).moveTo(Zone.GRAVEYARD, actor));
            events.add(EngineEvent.of(EngineEvent.EventType.CARD_DISCARDED, actor.value(), id));
        }
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(actor, player.withZones(player.library(), hand, player.battlefield(), graveyard,
                player.exile(), player.landPlaysThisTurn()));
        return state.next(players, cards, state.stack(), state.step(), state.priority());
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
