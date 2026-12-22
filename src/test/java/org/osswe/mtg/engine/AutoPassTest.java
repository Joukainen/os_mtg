package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.game.*;

import static org.junit.jupiter.api.Assertions.*;

/** Where a player with nothing to play is asked, and where the server passes for them. */
class AutoPassTest extends CardRulesTest {
    private boolean isAsked(GameState state, PlayerId player) {
        return !new AutoPass(new LegalChoices(sequencer)).passes(state, player, PlayerStopPreferences.none());
    }

    private GameState nothingToPlay(GameStep step) { return pools(passUntil(main(), step), ManaPool.empty(), null); }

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
