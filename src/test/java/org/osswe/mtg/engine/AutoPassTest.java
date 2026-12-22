package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Where a player with nothing to play is asked, and where the server passes for them. */
class AutoPassTest extends CardRulesTest {
    private boolean isAsked(GameState state, PlayerId player) {
        return !new AutoPass(new LegalChoices(sequencer)).passes(state, player, PlayerStopPreferences.none());
    }

    private GameState nothingToPlay(GameStep step) { return pools(passUntil(main(), step), ManaPool.empty(), null); }

    /** The steps from here to the end of the turn in which the player has priority with an empty stack, and those in which they are asked. */
    private void assertAskedWheneverTheyHavePriority(GameState from, PlayerId player, Set<GameStep> expected) {
        Set<GameStep> hadPriority = EnumSet.noneOf(GameStep.class), asked = EnumSet.noneOf(GameStep.class);
        for (GameState state = from; state.turnNumber() == from.turnNumber(); state = onwards(state)) {
            if (state.priority().playerWithPriority().filter(player::equals).isEmpty()) continue;
            hadPriority.add(state.step());
            if (isAsked(pools(state, ManaPool.empty(), null), player)) asked.add(state.step());
        }
        assertEquals(hadPriority, asked);
        assertEquals(expected, asked);
    }

    @Test
    void withAnInstantBothPlayersAreAskedInEveryStep() {
        mine("Mountain");
        theirs("Mountain");
        hand(t.one, "Lightning Bolt");
        hand(t.two, "Lightning Bolt");
        GameState turn = nextTurn(nextTurn(main()));
        Set<GameStep> withoutAttack = EnumSet.of(GameStep.UPKEEP, GameStep.DRAW, GameStep.PRECOMBAT_MAIN, GameStep.BEGIN_COMBAT,
                GameStep.DECLARE_ATTACKERS, GameStep.END_COMBAT, GameStep.POSTCOMBAT_MAIN, GameStep.END_STEP);
        assertAskedWheneverTheyHavePriority(turn, t.one, withoutAttack);
        assertAskedWheneverTheyHavePriority(turn, t.two, withoutAttack);
    }

    @Test
    void withAnInstantBothPlayersAreAskedInEveryStepOfAnAttack() {
        UUID bears = mine("Grizzly Bears");
        for (PlayerId player : List.of(t.one, t.two)) {
            add(player, Zone.BATTLEFIELD, "Mountain");
            hand(player, "Lightning Bolt");
        }
        GameState state = main();
        while (state.priority().isOpen()) state = pass(state);
        GameState attack = sequencer.choose(state, t.one, List.of(bears)).state();
        Set<GameStep> fromTheAttack = EnumSet.of(GameStep.DECLARE_ATTACKERS, GameStep.DECLARE_BLOCKERS, GameStep.COMBAT_DAMAGE,
                GameStep.END_COMBAT, GameStep.POSTCOMBAT_MAIN, GameStep.END_STEP);
        assertAskedWheneverTheyHavePriority(attack, t.one, fromTheAttack);
        assertAskedWheneverTheyHavePriority(attack, t.two, fromTheAttack);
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
