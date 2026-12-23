package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Where a player with nothing to play is asked, and where the server passes for them. */
class AutoPassTest extends CardRulesTest {
    private boolean isAsked(GameState state, PlayerId player) { return isAsked(state, player, StopMode.EVERY_PHASE); }

    private boolean isAsked(GameState state, PlayerId player, StopMode mode) {
        return !new AutoPass(new LegalChoices(sequencer)).passes(state, player, PlayerStopPreferences.none(), mode);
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
    void inTheArenaStyleTheSecondMainPhaseStopsOnlyWithSomethingToPlay() {
        assertFalse(isAsked(nothingToPlay(GameStep.POSTCOMBAT_MAIN), t.one, StopMode.ARENA_STYLE));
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
        assertFalse(isAsked(pools(main(), ManaPool.empty(), null), t.one));
        assertFalse(isAsked(nothingToPlay(GameStep.END_STEP), t.one));
    }
}
