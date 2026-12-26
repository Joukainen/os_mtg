package org.osswe.mtg.network;

import org.osswe.mtg.engine.EngineEvent;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.RulesSequencer;
import org.osswe.mtg.game.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Something that happened, as one player may see it. Clients animate these in order.
 *
 * @param type   an engine event type, or {@code CARD_MOVED}, {@code LIFE_CHANGED}, {@code TAPPED}, {@code UNTAPPED} or {@code TURNED_FACE_UP}
 * @param cardId the card concerned; null if this player may not know which card it is
 * @param amount damage, or the change for {@code LIFE_CHANGED}
 * @param name   what the card is, for {@code CARD_REVEALED} and {@code TURNED_FACE_UP}; otherwise null
 */
public record EventView(String type, UUID playerId, UUID cardId, UUID targetId, int amount, GameStep step, Zone from, Zone to, String name) {
    EventView(String type, UUID playerId, UUID cardId, UUID targetId, int amount, GameStep step, Zone from, Zone to) {
        this(type, playerId, cardId, targetId, amount, step, from, to, null);
    }

    private static final Set<EventType> SECRET = Set.of(EventType.CARD_DRAWN, EventType.CARD_PUT_ON_BOTTOM);

    /** Events while the opening hands are settled. {@code before} is null for the first deal. */
    static List<EventView> ofOpening(List<EngineEvent> events, GameState before, PlayerId viewer) {
        List<EventView> result = new ArrayList<>();
        for (EngineEvent event : events) {
            PlayerId owner = new PlayerId(event.playerId());
            if (event.type() == EventType.LIBRARY_SHUFFLED && before != null) {
                before.players().get(owner).hand().forEach(card -> result.add(moved(owner, card, Zone.HAND, Zone.LIBRARY, viewer)));
            }
            result.add(of(event, viewer));
            if (event.type() == EventType.CARD_DRAWN) result.add(moved(owner, event.cardInstanceId(), Zone.LIBRARY, Zone.HAND, viewer));
            if (event.type() == EventType.CARD_PUT_ON_BOTTOM) result.add(moved(owner, event.cardInstanceId(), Zone.HAND, Zone.LIBRARY, viewer));
        }
        return result;
    }

    /** The engine's events, followed by what changed on the table. A lost game comes last. */
    static List<EventView> ofGame(List<EngineEvent> events, GameState before, GameState after, PlayerId viewer) {
        List<EventView> result = new ArrayList<>();
        // Shahrazad: the table is another one, so there is nothing to compare. The view shows everything on it.
        if (RulesSequencer.subgames(before) != RulesSequencer.subgames(after)) return events.stream().map(event -> of(event, viewer)).toList();
        events.stream().filter(event -> event.type() != EventType.PLAYER_LOST).forEach(event -> result.add(event.type() != EventType.CARD_REVEALED ? hidden(of(event, viewer), before, after, viewer)
                : shown("CARD_REVEALED", after, new PlayerId(event.playerId()), event.cardInstanceId())));
        after.players().forEach((id, player) -> {
            int change = player.lifeTotal() - before.players().get(id).lifeTotal();
            if (change != 0) result.add(new EventView("LIFE_CHANGED", id.value(), null, null, change, null, null, null));
        });
        Set<PlayerId> shuffled = events.stream().filter(event -> event.type() == EventType.HAND_AND_GRAVEYARD_SHUFFLED
                        || event.type() == EventType.LIBRARY_SHUFFLED && RulesSequencer.isOpeningSubgame(before))
                .map(event -> new PlayerId(event.playerId())).collect(Collectors.toSet());
        List<EventView> moves = new ArrayList<>();
        // Every card is shown going into the library and every card in hand coming out of it. Showing only the
        // difference would tell the opponent which cards were drawn again.
        for (PlayerId owner : shuffled) {
            before.players().get(owner).hand().forEach(card -> moves.add(moved(owner, card, Zone.HAND, Zone.LIBRARY, viewer)));
            before.players().get(owner).graveyard().forEach(card -> moves.add(moved(owner, card, Zone.GRAVEYARD, Zone.LIBRARY, viewer)));
            after.players().get(owner).hand().forEach(card -> moves.add(moved(owner, card, Zone.LIBRARY, Zone.HAND, viewer)));
        }
        after.cardInstances().forEach((id, card) -> {
            CardInstance old = before.cardInstances().get(id);
            if (old == null && card.isFaceDown()) {
                // It got a new id when it was cast face down. Only its owner may know which card in the hand that was.
                before.cardInstances().keySet().stream().filter(gone -> before.players().get(card.ownerId()).hand().contains(gone) && !after.cardInstances().containsKey(gone)).findFirst()
                        .ifPresent(gone -> moves.add(new EventView("CARD_MOVED", card.ownerId().value(), viewer.equals(card.ownerId()) ? gone : id, null, 0, null, Zone.HAND, card.zone())));
            }
            if (old == null || shuffled.contains(card.ownerId())
                    && Set.of(Zone.HAND, Zone.LIBRARY, Zone.GRAVEYARD).contains(old.zone())) return;
            // A face-down creature is shown to everybody when it is turned up, and also when it leaves (CR 708.9).
            if (old.isFaceDown() && !card.isFaceDown()) result.add(shown(card.zone() == Zone.BATTLEFIELD ? "TURNED_FACE_UP" : "CARD_REVEALED", after, card.ownerId(), id));
            if (old.zone() != card.zone()) {
                // Not even its owner may look at a card that is exiled face down.
                moves.add(isExiledFaceDown(card) || isHidden(old) && isHidden(card) && !viewer.equals(card.ownerId())
                        ? new EventView("CARD_MOVED", card.ownerId().value(), null, null, 0, null, old.zone(), card.zone())
                        : new EventView("CARD_MOVED", card.ownerId().value(), id, null, 0, null, old.zone(), card.zone()));
            } else if (old.tapped() != card.tapped()) {
                result.add(new EventView(card.tapped() ? "TAPPED" : "UNTAPPED", card.controllerId().value(), id, null, 0, null, null, null));
            }
        });
        result.addAll(moves);
        events.stream().filter(event -> event.type() == EventType.PLAYER_LOST).forEach(event -> result.add(of(event, viewer)));
        return result;
    }

    private static EventView shown(String type, GameState state, PlayerId player, UUID card) {
        return new EventView(type, player.value(), card, null, 0, null, null, null, state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).name());
    }

    /** An ability can come from a card that has gone back to a hand or library, and then only its owner may know which card it is. */
    private static EventView hidden(EventView event, GameState before, GameState after, PlayerId viewer) {
        CardInstance old = event.cardId() == null ? null : before.cardInstances().get(event.cardId()), now = old == null ? null : after.cardInstances().get(event.cardId());
        return now == null || !isHidden(old) || !isHidden(now) || now.ownerId().equals(viewer) ? event
                : new EventView(event.type(), event.playerId(), null, event.targetId(), event.amount(), event.step(), event.from(), event.to());
    }

    private static EventView of(EngineEvent event, PlayerId viewer) {
        boolean secret = SECRET.contains(event.type()) && !viewer.value().equals(event.playerId());
        return new EventView(event.type().name(), event.playerId(), secret ? null : event.cardInstanceId(), event.targetId(),
                event.amount(), event.step(), null, null);
    }

    private static EventView moved(PlayerId owner, UUID card, Zone from, Zone to, PlayerId viewer) {
        boolean secret = isHidden(from) && isHidden(to) && !viewer.equals(owner);
        return new EventView("CARD_MOVED", owner.value(), secret ? null : card, null, 0, null, from, to);
    }

    /** A card that Knowledge Vault has put away. */
    static boolean isExiledFaceDown(CardInstance card) { return card.zone() == Zone.EXILE && card.counters("note:face_down") > 0; }

    private static boolean isHidden(CardInstance card) { return isHidden(card.zone()) || isExiledFaceDown(card); }

    private static boolean isHidden(Zone zone) { return zone == Zone.LIBRARY || zone == Zone.HAND; }
}
