package org.osswe.mtg.engine;

import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.GameOpening.Decision;
import org.osswe.mtg.engine.GameOpening.DecisionKind;
import org.osswe.mtg.engine.GameOpening.Hand;
import org.osswe.mtg.engine.GameOpening.Progress;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.random.RandomGenerator;

/**
 * The Magic game inside the game that Shahrazad starts (CR 729).
 *
 * <p>It is a {@link GameState} of its own with the two libraries as decks, and {@link Scheduled#outer} is the game that waits.
 * Nothing from one game has any meaning in the other (CR 729.4). The opening hands are settled with facts that say how far each
 * player has come, because the engine and not the server decides when such a game begins.
 */
final class Subgame {
    private static final String OPENING = "kept:opening ", KEEP = "Keep", MULLIGAN = "Mulligan";

    private Subgame() {}

    static int depth(GameState state) {
        int depth = 0;
        for (GameState outer = state.scheduled().outer(); outer != null; outer = outer.scheduled().outer()) depth++;
        return depth;
    }

    // The beginning (CR 729.1, 729.2)

    static GameState begin(GameState outer, GameSetup setup, List<EngineEvent> events) {
        Map<PlayerId, PlayerState> players = new HashMap<>();
        Map<UUID, CardInstance> cards = new HashMap<>();
        for (PlayerState player : outer.players().values()) {
            players.put(player.id(), PlayerState.empty(player.id(), player.displayName()).withZones(player.library(), List.of(), List.of(), List.of(), List.of(), 0));
            player.library().forEach(id -> cards.put(id, outer.cardInstances().get(id)));
        }
        List<PlayerId> both = List.copyOf(outer.players().keySet());
        PlayerId first = setup.flipCoin(both.get(0), both.get(1));
        GameState table = new GameState(outer.gameId(), outer.revision() + 1, 1, first, GameStep.UNTAP, GameStatus.ACTIVE, players, outer.cardDefinitions(), cards,
                List.of(), PriorityState.closed(), false, Map.of(), null, List.of(), Scheduled.nothing().with(edit -> {
                    edit.outer = outer;
                    outer.scheduled().facts(ManaBurn.KEY).forEach(edit.facts::add);
                    outer.scheduled().facts(LibraryShuffler.COUNT).forEach(edit.facts::add);
                }));
        events.add(EngineEvent.of(EventType.SUBGAME_BEGAN, first.value(), null));
        return with(setup.open(table), events);
    }

    static boolean isOpening(GameState state) { return state.scheduled().facts().stream().anyMatch(fact -> fact.key().startsWith(OPENING)); }

    static int mulligans(GameState state, PlayerId player) {
        return state.scheduled().facts().stream().filter(fact -> fact.key().startsWith(OPENING) && fact.player().equals(player)).mapToInt(Scheduled.Fact::amount).sum();
    }

    private static GameOpening opening(GameState state) {
        Map<PlayerId, Hand> hands = new HashMap<>();
        for (Scheduled.Fact fact : state.scheduled().facts()) {
            if (fact.key().startsWith(OPENING)) hands.put(fact.player(), new Hand(Progress.valueOf(fact.key().substring(OPENING.length())), fact.amount()));
        }
        return new GameOpening(state, hands, List.of());
    }

    private static GameState with(GameOpening opening, List<EngineEvent> events) {
        events.addAll(opening.events());
        GameState table = opening.table();
        return table.withScheduled(table.scheduled().with(edit -> {
            edit.facts.removeIf(fact -> fact.key().startsWith(OPENING));
            if (!opening.isComplete()) {
                opening.hands().forEach((player, hand) -> edit.facts.add(new Scheduled.Fact(OPENING + hand.progress(), player, null, null, hand.mulligans())));
                return;
            }
            // CR 729.3: a player whose deck has fewer than seven cards loses as soon as that is checked, whatever hand they kept.
            for (PlayerState player : table.players().values()) {
                if (player.library().size() + player.hand().size() < GameSetup.STARTING_HAND_SIZE) edit.facts.add(new Scheduled.Fact("loses", player.id(), null, null, 1));
            }
        }));
    }

    static PendingChoice pending(GameState state, GameSetup setup) {
        Decision decision = setup.pendingDecision(opening(state)).orElseThrow();
        if (decision.kind() == DecisionKind.PUT_ON_BOTTOM) {
            return new PendingChoice(ChoiceKind.PUT_ON_BOTTOM, decision.playerId(), state.players().get(decision.playerId()).hand(), decision.cardsToPutBack(), decision.cardsToPutBack());
        }
        UUID keep = Effects.optionId(KEEP), mulligan = Effects.optionId(MULLIGAN);
        return new PendingChoice(ChoiceKind.KEEP_OR_MULLIGAN, decision.playerId(), List.of(keep, mulligan), 1, 1, Map.of(keep, KEEP, mulligan, MULLIGAN));
    }

    /** Goes on with the opening hands. The game can start when {@link #isOpening} is no longer true. */
    static GameState answer(GameState state, PlayerId actor, ChoiceKind kind, List<UUID> chosen, GameSetup setup, List<EngineEvent> events) {
        GameOpening opening = opening(state);
        return with(kind == ChoiceKind.PUT_ON_BOTTOM ? setup.putOnBottom(opening, actor, chosen)
                : chosen.getFirst().equals(Effects.optionId(KEEP)) ? setup.keep(opening, actor) : setup.mulligan(opening, actor), events);
    }

    // The end (CR 729.5)

    /**
     * Goes back to the game that waited. Every card of the subgame goes into its owner's library, and "each player who doesn't
     * win the subgame loses half their life, rounded up", which is both of them after a draw.
     */
    static GameState end(GameState subgame, RandomGenerator random, List<EngineEvent> events) {
        GameState outer = subgame.scheduled().outer();
        Set<UUID> losers = new HashSet<>();
        events.replaceAll(event -> {
            if (event.type() != EventType.PLAYER_LOST) return event;
            losers.add(event.playerId());
            return EngineEvent.of(EventType.SUBGAME_LOST, event.playerId(), null);
        });
        events.add(EngineEvent.of(EventType.SUBGAME_ENDED, outer.activePlayerId().value(), null));
        Map<PlayerId, PlayerState> players = new HashMap<>();
        Map<UUID, CardInstance> cards = new HashMap<>(outer.cardInstances());
        for (PlayerState player : outer.players().values()) {
            List<UUID> library = new ArrayList<>(player.library());
            library.forEach(id -> cards.put(id, subgame.cardInstances().get(id).moveTo(Zone.LIBRARY, player.id())));
            library = LibraryShuffler.shuffled(subgame, player.id(), library, random);
            int lost = losers.contains(player.id().value()) ? Math.ceilDiv(Math.max(0, player.lifeTotal()), 2) : 0;
            players.put(player.id(), player.withZones(library, player.hand(), player.battlefield(), player.graveyard(), player.exile(), player.landPlaysThisTurn())
                    .withLifeTotal(player.lifeTotal() - lost));
            events.add(EngineEvent.of(EventType.LIBRARY_SHUFFLED, player.id().value(), null));
        }
        GameState after = new GameState(outer.gameId(), subgame.revision() + 1, outer.turnNumber(), outer.activePlayerId(), outer.step(), outer.status(), players, outer.cardDefinitions(),
                cards, outer.stack(), outer.priority(), outer.normalDrawPerformedThisTurn(), outer.turnStartRevisions(), outer.combat(), outer.untilEndOfTurn(), outer.scheduled());
        // The libraries have also been shuffled inside the subgame.
        for (PlayerId player : players.keySet()) after = LibraryShuffler.counted(LibraryShuffler.withCount(after, player, LibraryShuffler.count(subgame, player)), player, random);
        return after;
    }
}
