package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Where a player with nothing to play is asked, and where the server passes for them. */
class AutoPassTest extends CardRulesTest {
    private boolean isAsked(GameState state, PlayerId player) { return isAsked(state, player, StopMode.EVERY_PHASE); }

    private boolean isAsked(GameState state, PlayerId player, StopMode mode) {
        return !new AutoPass(new LegalChoices(sequencer)).passes(state, player, PlayerStopPreferences.none(), mode, false);
    }

    private GameState nothingToPlay(GameStep step) { return pools(passUntil(main(), step), ManaPool.empty(), null); }

    /** The steps from here to the end of the turn in which the player is asked with an empty stack. */
    private Set<GameStep> asked(GameState from, PlayerId player, StopMode mode) {
        Set<GameStep> asked = EnumSet.noneOf(GameStep.class);
        for (GameState state = from; state.turnNumber() == from.turnNumber(); state = onwards(state)) {
            if (state.priority().playerWithPriority().filter(player::equals).isPresent()
                    && isAsked(pools(state, ManaPool.empty(), null), player, mode)) asked.add(state.step());
        }
        return asked;
    }

    private void everyoneHasABolt() {
        for (PlayerId player : List.of(t.one, t.two)) {
            add(player, Zone.BATTLEFIELD, "Mountain");
            hand(player, "Lightning Bolt");
        }
    }

    @Test
    void withAnInstantYouAreAskedInEveryStepOutsideCombat() {
        everyoneHasABolt();
        GameState turn = nextTurn(nextTurn(main()));
        Set<GameStep> outsideCombat = EnumSet.of(GameStep.UPKEEP, GameStep.DRAW, GameStep.PRECOMBAT_MAIN, GameStep.POSTCOMBAT_MAIN, GameStep.END_STEP);
        assertEquals(outsideCombat, asked(turn, t.one, StopMode.EVERY_PHASE));
        Set<GameStep> opponents = EnumSet.copyOf(outsideCombat);
        opponents.add(GameStep.BEGIN_COMBAT);
        assertEquals(opponents, asked(turn, t.two, StopMode.EVERY_PHASE));
    }

    /** The opponent does something in the player's main phase, and then the player has priority with an empty mana pool. */
    private GameState answering(GameState state) {
        GameState next = empty(state, t.one);
        return next.priority().playerWithPriority().filter(t.one::equals).isPresent() ? next : pass(next);
    }

    @Test
    void youMayTapAMoxBeforeTheOpponentsRelicBarrierDoes() {
        UUID mox = mine("Mox Jet"), vise = mine("Black Vise"), tome = mine("Jayemdae Tome"), barrier = theirs("Relic Barrier");
        for (int i = 0; i < 4; i++) mine("Island");
        GameState main = main();
        GameState reading = main;
        for (UUID land : main.players().get(t.one).battlefield()) {
            if (main.cardDefinitions().get(main.cardInstances().get(land).cardDefinitionId()).isLand()) reading = Zones.withCard(reading, reading.cardInstances().get(land).withTapped(true));
        }
        reading = pass(use(reading, t.one, tome, null));

        GameState onMox = answering(sequencer.activateAbility(rich(reading), t.two, barrier, mox).state());
        GameState onVise = answering(sequencer.activateAbility(rich(reading), t.two, barrier, vise).state());
        for (StopMode mode : StopMode.values()) {
            assertTrue(isAsked(onMox, t.one, mode), "The mana would be lost without a word");
            assertFalse(isAsked(onVise, t.one, mode), "Black Vise makes no mana");
        }
        GameState tapped = Zones.withCard(onMox, onMox.cardInstances().get(mox).withTapped(true));
        assertFalse(isAsked(tapped, t.one), "There is nothing left to save");
    }

    @Test
    void youMayTapEverythingBeforeHurkylsRecallAndManaShort() {
        UUID mox = mine("Mox Jet"), recall = hand(t.two, "Hurkyl's Recall"), drain = hand(t.two, "Mana Short");
        GameState main = pass(main());
        GameState recalled = answering(cast(main, t.two, recall, t.one.value()));
        assertTrue(isAsked(recalled, t.one));
        assertFalse(isAsked(Zones.withCard(recalled, recalled.cardInstances().get(mox).withTapped(true)), t.one));
        assertFalse(isAsked(answering(cast(main, t.two, drain, t.one.value())), t.one), "Mana Short only taps lands, and there are none");
    }

    @Test
    void inTheArenaStyleYouAreAskedWhereArenaStops() {
        everyoneHasABolt();
        GameState turn = nextTurn(nextTurn(main()));
        assertEquals(EnumSet.of(GameStep.PRECOMBAT_MAIN, GameStep.POSTCOMBAT_MAIN), asked(turn, t.one, StopMode.ARENA_STYLE));
        assertEquals(EnumSet.of(GameStep.BEGIN_COMBAT, GameStep.END_STEP), asked(turn, t.two, StopMode.ARENA_STYLE));
    }

    @Test
    void bothModesStopAfterTheAttackAndAfterTheBlocks() {
        UUID bears = mine("Grizzly Bears");
        everyoneHasABolt();
        GameState state = main();
        while (state.priority().isOpen()) state = pass(state);
        GameState attack = sequencer.choose(state, t.one, List.of(bears)).state();
        for (StopMode mode : StopMode.values()) {
            for (PlayerId player : List.of(t.one, t.two)) {
                Set<GameStep> asked = asked(attack, player, mode);
                asked.removeAll(Set.of(GameStep.POSTCOMBAT_MAIN, GameStep.END_STEP));
                assertEquals(EnumSet.of(GameStep.DECLARE_ATTACKERS, GameStep.DECLARE_BLOCKERS), asked);
            }
        }
    }

    @Test
    void inTheArenaStyleYouAreAskedBeforeSomethingOfTheOpponentsTriggers() {
        UUID mine = theirs("Howling Mine");
        everyoneHasABolt();
        GameState turn = nextTurn(nextTurn(main()));
        assertEquals(t.one, turn.activePlayerId());
        assertEquals(List.of(mine), new LegalChoices(sequencer).triggersNext(turn, t.one));
        assertEquals(List.of(), new LegalChoices(sequencer).triggersNext(turn, t.two));
        // In the draw step the trigger itself is on the stack, and can be answered.
        assertEquals(EnumSet.of(GameStep.UPKEEP, GameStep.DRAW, GameStep.PRECOMBAT_MAIN, GameStep.POSTCOMBAT_MAIN), asked(turn, t.one, StopMode.ARENA_STYLE));
        // Your own triggers are no news to you.
        assertEquals(EnumSet.of(GameStep.BEGIN_COMBAT, GameStep.END_STEP), asked(turn, t.two, StopMode.ARENA_STYLE));
    }

    @Test
    void theHintAlsoStopsInTheOpponentsSecondMainPhase() {
        UUID raiders = theirs("Erg Raiders");
        everyoneHasABolt();
        GameState turn = nextTurn(main());
        assertEquals(t.two, turn.activePlayerId());
        assertEquals(List.of(raiders), new LegalChoices(sequencer).triggersNext(passUntil(turn, GameStep.POSTCOMBAT_MAIN), t.one));
        assertTrue(asked(turn, t.one, StopMode.ARENA_STYLE).contains(GameStep.POSTCOMBAT_MAIN));
    }

    /** Pestilence is sacrificed in the end step only when there are no creatures. */
    @Test
    void theHintLooksAtTheConditionOfTheTrigger() {
        UUID pestilence = theirs("Pestilence");
        GameState state = passUntil(main(), GameStep.POSTCOMBAT_MAIN);
        assertEquals(List.of(pestilence), new LegalChoices(sequencer).triggersNext(state, t.one));
        mine("Grizzly Bears");
        assertEquals(List.of(), new LegalChoices(sequencer).triggersNext(passUntil(main(), GameStep.POSTCOMBAT_MAIN), t.one));
    }

    @Test
    void theHintDoesNotStopAPlayerWhoCanDoNothingOrATappedHowlingMine() {
        UUID mine = theirs("Howling Mine");
        GameState turn = nextTurn(nextTurn(main()));
        assertEquals(List.of(mine), new LegalChoices(sequencer).triggersNext(turn, t.one));
        assertFalse(isAsked(pools(turn, ManaPool.empty(), null), t.one, StopMode.ARENA_STYLE));
        Map<UUID, CardInstance> cards = new HashMap<>(turn.cardInstances());
        cards.put(mine, cards.get(mine).withTapped(true));
        GameState tapped = turn.next(turn.players(), cards, turn.stack(), turn.step(), turn.priority());
        assertEquals(List.of(), new LegalChoices(sequencer).triggersNext(tapped, t.one));
    }

    @Test
    void inTheArenaStyleTheSecondMainPhaseStopsOnlyWithSomethingToPlay() {
        assertFalse(isAsked(nothingToPlay(GameStep.POSTCOMBAT_MAIN), t.one, StopMode.ARENA_STYLE));
    }

    @Test
    void yourOwnFirstMainPhaseIsAFixedStopAlsoWithNothingToPlay() {
        GameState state = nothingToPlay(GameStep.PRECOMBAT_MAIN);
        for (StopMode mode : StopMode.values()) {
            assertTrue(isAsked(state, t.one, mode));
            assertFalse(isAsked(state, t.two, mode));
        }
    }

    @Test
    void onceYouHaveActedInYourFirstMainPhaseYouAreAskedOnlyIfYouCanDoMore() {
        AutoPass autoPass = new AutoPass(new LegalChoices(sequencer));
        GameState nothing = nothingToPlay(GameStep.PRECOMBAT_MAIN);
        everyoneHasABolt();
        GameState more = nothingToPlay(GameStep.PRECOMBAT_MAIN);
        for (StopMode mode : StopMode.values()) {
            assertTrue(autoPass.passes(nothing, t.one, PlayerStopPreferences.none(), mode, true));
            assertFalse(autoPass.passes(more, t.one, PlayerStopPreferences.none(), mode, true));
        }
    }

    @Test
    void theSecondMainPhaseIsAFixedStopAlsoWithNothingToPlay() {
        GameState state = nothingToPlay(GameStep.POSTCOMBAT_MAIN);
        assertEquals(t.one, state.activePlayerId());
        assertTrue(new LegalChoices(sequencer).actions(state, t.one).isEmpty());
        assertTrue(isAsked(state, t.one));
    }

    @Test
    void theOpponentIsNotAskedInYourSecondMainPhase() {
        GameState state = pass(nothingToPlay(GameStep.POSTCOMBAT_MAIN));
        assertEquals(GameStep.POSTCOMBAT_MAIN, state.step());
        assertEquals(t.two, state.priority().playerWithPriority().orElseThrow());
        assertFalse(isAsked(state, t.two));
    }

    @Test
    void otherStepsAreStillPassedWithNothingToPlay() {
        assertFalse(isAsked(nothingToPlay(GameStep.END_STEP), t.one));
    }
}
