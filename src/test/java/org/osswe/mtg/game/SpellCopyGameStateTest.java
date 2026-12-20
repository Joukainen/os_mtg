package org.osswe.mtg.game;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SpellCopyGameStateTest {
    @Test
    void gameStateAcceptsSpellCopyWithoutPhysicalCardInstance() {
        PlayerId one = PlayerId.create();
        PlayerId two = PlayerId.create();
        UUID copiedStackObjectId = UUID.randomUUID();
        StackObject copy = new StackObject(UUID.randomUUID(), StackObjectKind.SPELL_COPY,
                one, null, null, null, List.of(), copiedStackObjectId);

        GameState state = new GameState(UUID.randomUUID(), 0, 1, one, GameStep.PRECOMBAT_MAIN,
                GameStatus.ACTIVE, Map.of(one, PlayerState.empty(one, "A"), two, PlayerState.empty(two, "B")),
                Map.of(), Map.of(), List.of(copy), PriorityState.forPlayer(one));

        assertEquals(1, state.stack().size());
        assertEquals(StackObjectKind.SPELL_COPY, state.stack().getFirst().kind());
        assertTrue(state.cardInstances().isEmpty());
    }
}
