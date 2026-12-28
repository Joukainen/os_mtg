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
        CardInstance arrived = destination == Zone.BATTLEFIELD
                ? card.moveTo(destination, holder, state.revision() + 1)
                : card.moveTo(destination, holder);
        cards.put(cardId, destination == Zone.BATTLEFIELD && card.zone() != Zone.BATTLEFIELD ? entering(state, arrived) : arrived);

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

    static GameState withPlayer(GameState state, PlayerState player) {
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(player.id(), player);
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }

    static GameState withCard(GameState state, CardInstance card) {
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(card.instanceId(), card);
        return state.next(state.players(), cards, state.stack(), state.step(), state.priority());
    }

    static GameState withStack(GameState state, List<StackObject> stack) {
        return state.next(state.players(), state.cardInstances(), stack, state.step(), state.priority());
    }

    /** Puts a permanent into its owner's graveyard, or where something else says it goes instead. */
    static GameState bury(GameState state, DerivedGameState derived, UUID permanentId) {
        CardInstance permanent = state.cardInstances().get(permanentId);
        GameState moved = move(state, permanentId, permanent.zone() != Zone.BATTLEFIELD ? Zone.GRAVEYARD
                : StateBasedActionEngine.graveyardOrInstead(state, permanent, derived.characteristics(permanentId)), null, state.stack());
        CardInstance gone = moved.cardInstances().get(permanentId);
        return gone.zone() == Zone.HAND ? withCard(moved, StateBasedActionEngine.inHand(gone, derived.characteristics(permanentId))) : moved;
    }

    /** Puts a card at the top or the bottom of its owner's library. */
    static GameState toLibrary(GameState state, UUID card, boolean top) {
        // It goes to the bottom first, because that is where a moved card ends up.
        GameState moved = state.cardInstances().get(card).zone() == Zone.LIBRARY ? state : move(state, card, Zone.LIBRARY, null, state.stack());
        PlayerState owner = moved.players().get(moved.cardInstances().get(card).ownerId());
        List<UUID> library = new ArrayList<>(owner.library());
        library.remove(card);
        if (top) library.addFirst(card);
        else library.addLast(card);
        return withPlayer(moved, owner.withZones(library, owner.hand(), owner.battlefield(), owner.graveyard(), owner.exile(), owner.landPlaysThisTurn()));
    }

    /** Puts cards from a player's hand or graveyard into their library, and shuffles it. */
    static GameState shuffleIntoLibrary(GameState state, PlayerId owner, List<UUID> returning, RandomGenerator random) {
        PlayerState player = state.players().get(owner);
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        returning.forEach(id -> cards.put(id, cards.get(id).moveTo(Zone.LIBRARY, owner)));
        List<UUID> library = new ArrayList<>(player.library());
        library.addAll(returning);
        library = LibraryShuffler.shuffled(state, owner, library, random);
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(owner, player.withZones(library,
                player.hand().stream().filter(id -> !returning.contains(id)).toList(), player.battlefield(),
                player.graveyard().stream().filter(id -> !returning.contains(id)).toList(), player.exile(),
                player.landPlaysThisTurn()));
        return LibraryShuffler.counted(state.next(players, cards, state.stack(), state.step(), state.priority()), owner, random);
    }

    static GameState discard(GameState state, PlayerId actor, List<UUID> chosen, List<EngineEvent> events) {
        PlayerState player = state.players().get(actor);
        List<UUID> hand = new ArrayList<>(player.hand());
        List<UUID> graveyard = new ArrayList<>(player.graveyard());
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        List<UUID> exile = new ArrayList<>(player.exile());
        List<StackObject> madness = new ArrayList<>();
        for (UUID id : chosen) {
            hand.remove(id);
            boolean mad = Madness.of(state.cardDefinitions().get(cards.get(id).cardDefinitionId())).isPresent();
            (mad ? exile : graveyard).add(id);
            cards.put(id, cards.get(id).moveTo(mad ? Zone.EXILE : Zone.GRAVEYARD, actor));
            if (mad) madness.add(Madness.trigger(actor, cards.get(id)));
            events.add(EngineEvent.of(EngineEvent.EventType.CARD_DISCARDED, actor.value(), id));
        }
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(actor, player.withZones(player.library(), hand, player.battlefield(), graveyard,
                exile, player.landPlaysThisTurn()));
        GameState next = state.next(players, cards, state.stack(), state.step(), state.priority());
        return madness.isEmpty() ? next : next.withScheduled(next.scheduled().with(edit -> edit.waiting.addAll(madness)));
    }

    /**
     * How a permanent enters: {@code enters_tapped}, {@code enters_with:<number> <kind of counter>}, and
     * {@code others_enter_tapped=<filter>} on a permanent an opponent controls.
     */
    static CardInstance entering(GameState state, CardInstance card) {
        CardInstance entered = card;
        DerivedCharacteristics c = new ContinuousEffectEngine().project(state, List.of()).characteristics(card.instanceId());
        for (String key : state.cardDefinitions().get(card.cardDefinitionId()).abilities()) {
            if (key.equals("enters_tapped")) entered = entered.enteringTapped(true);
            if (key.startsWith("enters_with:")) {
                String[] parts = key.substring("enters_with:".length()).split(" ", 2);
                int count = !parts[0].equals("X") ? Integer.parseInt(parts[0]) : state.stack().stream()
                        .filter(object -> card.instanceId().equals(object.cardInstanceId())).mapToInt(StackObject::chosenX).findFirst().orElse(0);
                entered = entered.withCounters(parts[1], count);
            }
        }
        for (CardInstance other : state.cardInstances().values()) {
            if (other.zone() != Zone.BATTLEFIELD || other.controllerId().equals(card.controllerId()) || entered.tapped()) continue;
            for (String key : state.cardDefinitions().get(other.cardDefinitionId()).abilities()) {
                if (key.startsWith("others_enter_tapped=") && Targets.matches(key.substring("others_enter_tapped=".length()), card.controllerId(),
                        other.instanceId(), state, card.instanceId(), c)) entered = entered.enteringTapped(true);
            }
        }
        return entered;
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
