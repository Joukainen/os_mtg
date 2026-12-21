package org.osswe.mtg.engine;

import org.osswe.mtg.game.GameState;
import org.osswe.mtg.game.PlayerId;

import java.util.List;
import java.util.Map;

/**
 * A game whose opening hands are not settled yet. The active player of {@code table} is the starting player.
 * Immutable; {@link GameSetup} produces the next one.
 */
public record GameOpening(GameState table, Map<PlayerId, Hand> hands, List<EngineEvent> events) {
    public enum Progress { DECIDING, WILL_MULLIGAN, PUTTING_BACK, KEPT }

    /** How far one player has come, and how many mulligans that player has taken. */
    public record Hand(Progress progress, int mulligans) {}

    public enum DecisionKind { KEEP_OR_MULLIGAN, PUT_ON_BOTTOM }

    /** The decision the game waits for. {@code cardsToPutBack} is zero for {@code KEEP_OR_MULLIGAN}. */
    public record Decision(DecisionKind kind, PlayerId playerId, int cardsToPutBack) {}

    public GameOpening {
        hands = Map.copyOf(hands);
        events = List.copyOf(events);
        if (!hands.keySet().equals(table.players().keySet())) {
            throw new IllegalArgumentException("Every player needs an opening hand");
        }
    }

    public boolean isComplete() {
        return hands.values().stream().allMatch(hand -> hand.progress() == Progress.KEPT);
    }
}
