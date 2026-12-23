package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.GameOpening.Decision;
import org.osswe.mtg.engine.GameOpening.DecisionKind;
import org.osswe.mtg.engine.GameSetup.Seat;
import org.osswe.mtg.game.*;
import org.osswe.mtg.network.PlayerViewFactory;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Starting a game: decks, shuffling, opening hands and mulligans (CR 103). */
class GameSetupTest {
    private static final Deck DECK = Deck.of(CardCatalog.load(), Map.of("Forest", 24, "Mountain", 20,
            "Grizzly Bears", 4, "Hill Giant", 4, "Lightning Bolt", 4, "Giant Growth", 4));

    private final PlayerId one = PlayerId.create(), two = PlayerId.create();
    private final GameSetup setup = new GameSetup(new Random(1));

    private GameOpening deal(PlayerId starting) {
        return setup.deal(new Seat(one, "A", DECK), new Seat(two, "B", DECK), starting);
    }

    private static List<UUID> hand(GameOpening opening, PlayerId player) { return opening.table().players().get(player).hand(); }
    private static List<UUID> library(GameOpening opening, PlayerId player) { return opening.table().players().get(player).library(); }

    private void waitsFor(GameOpening opening, DecisionKind kind, PlayerId player, int cards) {
        assertEquals(Optional.of(new Decision(kind, player, cards)), setup.pendingDecision(opening));
    }

    @Test
    void bothPlayersGetSevenCardsAndTwentyLife() {
        GameOpening opening = deal(two);
        for (PlayerId player : List.of(one, two)) {
            assertEquals(7, hand(opening, player).size());
            assertEquals(53, library(opening, player).size());
            assertEquals(20, opening.table().players().get(player).lifeTotal());
        }
        assertEquals(120, opening.table().cardInstances().size());
        assertEquals(two, opening.table().activePlayerId());
        assertEquals(14, opening.events().stream().filter(e -> e.type() == EventType.CARD_DRAWN).count());
    }

    /** The cards outside the game are known, but they are in no zone. */
    @Test
    void theSideboardIsOutsideTheGame() {
        CardCatalog catalog = CardCatalog.load();
        var tranquility = catalog.find("Tranquility").orElseThrow();
        GameState table = setup.deal(new Seat(one, "A", DECK, List.of(tranquility, tranquility)), new Seat(two, "B", DECK), one, false).table();
        assertEquals(120, table.cardInstances().size());
        assertEquals(tranquility, table.cardDefinitions().get(tranquility.oracleId()));
        assertEquals(List.of(one, one), table.scheduled().facts(GameSetup.OUTSIDE).stream().map(Scheduled.Fact::player).toList());
    }

    @Test
    void shufflingFollowsTheRandomSource() {
        assertEquals(names(new GameSetup(new Random(5))), names(new GameSetup(new Random(5))));
        assertNotEquals(names(new GameSetup(new Random(5))), names(new GameSetup(new Random(6))));
    }

    private List<String> names(GameSetup other) {
        GameState table = other.deal(new Seat(one, "A", DECK), new Seat(two, "B", DECK), one).table();
        return table.players().get(one).library().stream()
                .map(id -> table.cardDefinitions().get(table.cardInstances().get(id).cardDefinitionId()).name()).toList();
    }

    @Test
    void keepingBothHandsStartsTheGameWithoutADrawForTheStartingPlayer() {
        GameOpening opening = deal(two);
        waitsFor(opening, DecisionKind.KEEP_OR_MULLIGAN, two, 0);
        opening = setup.keep(opening, two);
        waitsFor(opening, DecisionKind.KEEP_OR_MULLIGAN, one, 0);
        opening = setup.keep(opening, one);
        assertTrue(opening.isComplete());
        assertTrue(setup.pendingDecision(opening).isEmpty());

        RulesSequencer sequencer = new RulesSequencer();
        GameState state = sequencer.start(setup.finish(opening)).state();
        assertEquals(GameStep.UPKEEP, state.step());
        assertEquals(Optional.of(two), state.priority().playerWithPriority());
        state = sequencer.pass(sequencer.pass(state, two).state(), one).state();
        assertEquals(GameStep.PRECOMBAT_MAIN, state.step());
        assertEquals(7, state.players().get(two).hand().size());
    }

    @Test
    void noNewHandIsDealtBeforeBothPlayersHaveDeclared() {
        GameOpening dealt = deal(one);
        GameOpening declared = setup.mulligan(dealt, one);
        assertEquals(hand(dealt, one), hand(declared, one));
        assertTrue(declared.table().revision() > dealt.table().revision());
        waitsFor(declared, DecisionKind.KEEP_OR_MULLIGAN, two, 0);

        GameOpening both = setup.mulligan(declared, two);
        assertNotEquals(hand(dealt, one), hand(both, one));
        assertNotEquals(hand(dealt, two), hand(both, two));
        // Both see seven cards and choose again before any card is put back.
        assertEquals(7, hand(both, one).size());
        waitsFor(both, DecisionKind.KEEP_OR_MULLIGAN, one, 0);
        GameOpening first = setup.keep(both, one);
        waitsFor(first, DecisionKind.PUT_ON_BOTTOM, one, 1);
        first = setup.putOnBottom(first, one, hand(first, one).subList(0, 1));
        waitsFor(first, DecisionKind.KEEP_OR_MULLIGAN, two, 0);
        first = setup.keep(first, two);
        waitsFor(first, DecisionKind.PUT_ON_BOTTOM, two, 1);
        assertTrue(setup.putOnBottom(first, two, hand(first, two).subList(0, 1)).isComplete());
    }

    @Test
    void aMulliganDrawsSevenAndPutsChosenCardsOnTheBottomInOrder() {
        GameOpening opening = setup.mulligan(setup.keep(deal(one), one), two);
        assertEquals(7, hand(opening, two).size());
        // The player who kept is not asked again.
        waitsFor(opening, DecisionKind.KEEP_OR_MULLIGAN, two, 0);
        opening = setup.mulligan(opening, two);
        assertEquals(7, hand(opening, two).size());
        waitsFor(opening, DecisionKind.KEEP_OR_MULLIGAN, two, 0);
        opening = setup.keep(opening, two);
        waitsFor(opening, DecisionKind.PUT_ON_BOTTOM, two, 2);
        List<UUID> chosen = List.of(hand(opening, two).get(5), hand(opening, two).get(0));
        opening = setup.putOnBottom(opening, two, chosen);
        assertEquals(chosen, library(opening, two).subList(53, 55));
        assertEquals(5, hand(opening, two).size());
        assertTrue(opening.isComplete());
    }

    /** One player keeps a new hand while the other has already declared another mulligan. */
    @Test
    void aKeptHandIsFinishedBeforeTheOtherPlayerDecidesAboutTheirNewOne() {
        GameOpening opening = setup.mulligan(setup.mulligan(deal(one), one), two);
        opening = setup.keep(setup.mulligan(opening, one), two);
        waitsFor(opening, DecisionKind.PUT_ON_BOTTOM, two, 1);
        opening = setup.putOnBottom(opening, two, hand(opening, two).subList(0, 1));
        assertEquals(7, hand(opening, one).size());
        waitsFor(opening, DecisionKind.KEEP_OR_MULLIGAN, one, 0);
        opening = setup.keep(opening, one);
        waitsFor(opening, DecisionKind.PUT_ON_BOTTOM, one, 2);
        opening = setup.putOnBottom(opening, one, hand(opening, one).subList(0, 2));
        assertTrue(opening.isComplete());
        assertEquals(List.of(5, 6), List.of(hand(opening, one).size(), hand(opening, two).size()));
    }

    @Test
    void theSeventhMulliganLeavesNoCardsAndEndsTheDecisions() {
        GameOpening opening = setup.keep(deal(one), one);
        for (int mulligans = 1; mulligans <= 7; mulligans++) {
            waitsFor(opening, DecisionKind.KEEP_OR_MULLIGAN, two, 0);
            opening = setup.mulligan(opening, two);
        }
        waitsFor(opening, DecisionKind.PUT_ON_BOTTOM, two, 7);
        opening = setup.putOnBottom(opening, two, hand(opening, two));
        assertTrue(hand(opening, two).isEmpty());
        assertEquals(60, library(opening, two).size());
        assertTrue(opening.isComplete());
    }

    @Test
    void illegalDecisionsAreRejected() {
        GameOpening dealt = deal(one);
        assertThrows(GameRuleViolation.class, () -> setup.keep(dealt, two));
        assertThrows(GameRuleViolation.class, () -> setup.putOnBottom(dealt, one, List.of()));
        assertThrows(GameRuleViolation.class, () -> setup.finish(dealt));
        GameOpening kept = setup.keep(dealt, one);
        assertThrows(GameRuleViolation.class, () -> setup.mulligan(kept, one));
        GameOpening dealtAgain = setup.mulligan(kept, two);
        assertThrows(GameRuleViolation.class, () -> setup.putOnBottom(dealtAgain, two, hand(dealtAgain, two).subList(0, 1)));
        GameOpening again = setup.keep(dealtAgain, two);
        assertThrows(GameRuleViolation.class, () -> setup.keep(again, two));
        assertThrows(GameRuleViolation.class, () -> setup.mulligan(again, two));
        assertThrows(GameRuleViolation.class, () -> setup.putOnBottom(again, two, null));
        assertThrows(GameRuleViolation.class, () -> setup.putOnBottom(again, two, List.of()));
        assertThrows(GameRuleViolation.class, () -> setup.putOnBottom(again, two, hand(again, two).subList(0, 2)));
        assertThrows(GameRuleViolation.class, () -> setup.putOnBottom(again, two, hand(again, one).subList(0, 1)));
        GameOpening done = setup.putOnBottom(again, two, hand(again, two).subList(0, 1));
        assertThrows(GameRuleViolation.class, () -> setup.keep(done, two));
    }

    @Test
    void theViewDuringTheOpeningShowsOnlyYourOwnHand() {
        GameOpening opening = deal(one);
        var view = new PlayerViewFactory().create(opening.table(), one);
        assertEquals(hand(opening, one), view.ownHand().stream().map(card -> card.instanceId()).toList());
        hand(opening, two).forEach(card -> assertFalse(view.toString().contains(card.toString())));
    }

    @Test
    void dealtGamesArePlayedToTheEnd() {
        for (int seed = 0; seed < 5; seed++) {
            Random random = new Random(seed);
            GameSetup seeded = new GameSetup(random);
            GameOpening opening = seeded.deal(new Seat(one, "A", DECK), new Seat(two, "B", DECK), seeded.flipCoin(one, two));
            while (!opening.isComplete()) {
                Decision decision = seeded.pendingDecision(opening).orElseThrow();
                PlayerId player = decision.playerId();
                if (decision.kind() == DecisionKind.PUT_ON_BOTTOM) {
                    opening = seeded.putOnBottom(opening, player, hand(opening, player).subList(0, decision.cardsToPutBack()));
                } else {
                    opening = random.nextInt(3) == 0 ? seeded.mulligan(opening, player) : seeded.keep(opening, player);
                }
            }
            RulesSequencer sequencer = new RulesSequencer();
            RandomPlayer players = new RandomPlayer(sequencer, random);
            GameState state = sequencer.start(seeded.finish(opening)).state();
            for (int commands = 0; state.status() == GameStatus.ACTIVE; commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                state = players.act(state).state();
            }
            assertEquals(120, state.cardInstances().size());
        }
    }
}
