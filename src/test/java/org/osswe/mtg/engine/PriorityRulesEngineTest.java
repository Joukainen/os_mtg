package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.game.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PriorityRulesEngineTest {
    private final PriorityRulesEngine engine = new PriorityRulesEngine();

    @Test
    void checkpointStartsWithActivePlayer() {
        Fixture f = fixture(List.of());
        GameState opened = engine.openCheckpoint(f.state);
        assertEquals(f.active, opened.priority().playerWithPriority().orElseThrow());
        assertEquals(0, opened.priority().consecutivePasses());
    }

    @Test
    void firstPassGivesOpponentPriorityAndSecondPassRequestsStackResolution() {
        Fixture f = fixture(List.of());
        GameState withStack = f.state.next(f.state.players(), f.state.cardInstances(),
                List.of(spell(f.active)), f.state.step(), f.state.priority());
        GameState opened = engine.openCheckpoint(withStack);
        var first = engine.pass(opened, f.active);
        assertEquals(PriorityRulesEngine.PassOutcome.OPPONENT_RECEIVES_PRIORITY, first.outcome());
        assertEquals(f.nonActive, first.state().priority().playerWithPriority().orElseThrow());
        assertEquals(1, first.state().priority().consecutivePasses());

        var second = engine.pass(first.state(), f.nonActive);
        assertEquals(PriorityRulesEngine.PassOutcome.RESOLVE_TOP_OF_STACK, second.outcome());
        assertFalse(second.state().priority().isOpen());
    }

    @Test
    void twoPassesWithEmptyStackRequestTurnSequenceAdvance() {
        Fixture f = fixture(List.of());
        GameState opened = engine.openCheckpoint(f.state);
        var first = engine.pass(opened, f.active);
        var second = engine.pass(first.state(), f.nonActive);
        assertEquals(PriorityRulesEngine.PassOutcome.ADVANCE_TURN_SEQUENCE, second.outcome());
        assertFalse(second.state().priority().isOpen());
    }

    @Test
    void nonPriorityPlayerCannotPass() {
        Fixture f = fixture(List.of());
        GameState opened = engine.openCheckpoint(f.state);
        assertThrows(GameRuleViolation.class, () -> engine.pass(opened, f.nonActive));
    }

    @Test
    void stackActionReturnsPriorityToActingPlayer() {
        Fixture f = fixture(List.of());
        GameState opened = engine.openCheckpoint(f.state);
        GameState after = engine.afterStackAction(opened, f.active);
        assertEquals(f.active, after.priority().playerWithPriority().orElseThrow());
        assertEquals(0, after.priority().consecutivePasses());
    }

    @Test
    void specialActionRetainsPriority() {
        Fixture f = fixture(List.of());
        GameState opened = engine.openCheckpoint(f.state);
        GameState after = engine.afterSpecialAction(opened, f.active);
        assertEquals(f.active, after.priority().playerWithPriority().orElseThrow());
        assertEquals(0, after.priority().consecutivePasses());
    }

    private Fixture fixture(List<StackObject> stack) {
        PlayerId active = PlayerId.create();
        PlayerId nonActive = PlayerId.create();
        PlayerState a = new PlayerState(active, "A", 20, ManaPool.empty(),
                List.of(), List.of(), List.of(), List.of(), List.of(), 0);
        PlayerState b = new PlayerState(nonActive, "B", 20, ManaPool.empty(),
                List.of(), List.of(), List.of(), List.of(), List.of(), 0);
        GameState state = new GameState(UUID.randomUUID(), 0, 1, active, GameStep.PRECOMBAT_MAIN,
                GameStatus.ACTIVE, Map.of(active, a, nonActive, b), Map.of(), Map.of(), stack,
                PriorityState.closed());
        return new Fixture(state, active, nonActive);
    }

    private StackObject spell(PlayerId controller) {
        return new StackObject(UUID.randomUUID(), StackObjectKind.SPELL_COPY, controller,
                null, null, null, List.of(), UUID.randomUUID());
    }

    private record Fixture(GameState state, PlayerId active, PlayerId nonActive) {}
}
