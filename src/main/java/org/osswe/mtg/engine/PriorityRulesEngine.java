package org.osswe.mtg.engine;

import org.osswe.mtg.game.GameState;
import org.osswe.mtg.game.GameStatus;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.game.PlayerId;
import org.osswe.mtg.game.PriorityState;

import java.util.Objects;

/**
 * Rules-level priority transitions for a two-player game.
 *
 * This class deliberately does not resolve spells or advance turn steps. It returns a
 * sequencer instruction so the caller can run resolution, SBAs, waiting triggers and
 * turn-step actions in the required order before granting priority again.
 */
public final class PriorityRulesEngine {
    public enum PassOutcome {
        /** The opponent receives the next priority opportunity. */
        OPPONENT_RECEIVES_PRIORITY,
        /** Both players passed with a non-empty stack; resolve its top object. */
        RESOLVE_TOP_OF_STACK,
        /** Both players passed with an empty stack; the turn sequencer may advance. */
        ADVANCE_TURN_SEQUENCE
    }

    public record PassResult(GameState state, PassOutcome outcome) {
        public PassResult {
            Objects.requireNonNull(state, "state is required");
            Objects.requireNonNull(outcome, "outcome is required");
        }
    }

    /** Opens a priority checkpoint for the active player after turn-based actions, SBAs and triggers. */
    public GameState openCheckpoint(GameState state) {
        Objects.requireNonNull(state, "state is required");
        if (state.status() != GameStatus.ACTIVE) {
            throw new GameRuleViolation("The game is not active");
        }
        if (state.step() == GameStep.UNTAP) {
            throw new GameRuleViolation("No player receives priority during the untap step");
        }
        if (state.priority().isOpen()) {
            throw new GameRuleViolation("Priority is already open");
        }
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(),
                PriorityState.forPlayer(state.activePlayerId()));
    }

    /**
     * Records a player's pass. The first pass gives priority to the opponent. A second
     * consecutive pass closes the checkpoint and asks the central sequencer either to
     * resolve the top stack object or advance the turn sequence.
     */
    public PassResult pass(GameState state, PlayerId actor) {
        Objects.requireNonNull(state, "state is required");
        Objects.requireNonNull(actor, "actor is required");
        if (state.status() != GameStatus.ACTIVE) {
            throw new GameRuleViolation("The game is not active");
        }
        PlayerId holder = state.priority().playerWithPriority()
                .orElseThrow(() -> new GameRuleViolation("There is no open priority window"));
        if (!holder.equals(actor)) {
            throw new GameRuleViolation("Only the player with priority may pass");
        }

        PlayerId opponent = state.players().keySet().stream()
                .filter(id -> !id.equals(actor))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("A two-player game must have an opponent"));

        if (state.priority().consecutivePasses() == 0) {
            GameState next = state.next(state.players(), state.cardInstances(), state.stack(), state.step(),
                    new PriorityState(java.util.Optional.of(opponent), 1));
            return new PassResult(next, PassOutcome.OPPONENT_RECEIVES_PRIORITY);
        }

        PassOutcome outcome = state.stack().isEmpty()
                ? PassOutcome.ADVANCE_TURN_SEQUENCE
                : PassOutcome.RESOLVE_TOP_OF_STACK;
        GameState closed = state.next(state.players(), state.cardInstances(), state.stack(), state.step(),
                PriorityState.closed());
        return new PassResult(closed, outcome);
    }

    /**
     * After a player casts a spell or activates a non-mana ability, that same player
     * receives priority again (CR 117.3c). The caller supplies the already-updated stack.
     */
    public GameState afterStackAction(GameState state, PlayerId actor) {
        Objects.requireNonNull(state, "state is required");
        Objects.requireNonNull(actor, "actor is required");
        PlayerId holder = state.priority().playerWithPriority()
                .orElseThrow(() -> new GameRuleViolation("A stack action requires priority"));
        if (!holder.equals(actor)) {
            throw new GameRuleViolation("Only the player with priority may take a stack action");
        }
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(),
                PriorityState.forPlayer(actor));
    }

    /** A special action such as playing a land retains priority and clears pass history. */
    public GameState afterSpecialAction(GameState state, PlayerId actor) {
        Objects.requireNonNull(state, "state is required");
        Objects.requireNonNull(actor, "actor is required");
        if (state.priority().playerWithPriority().filter(actor::equals).isEmpty()) {
            throw new GameRuleViolation("A special action requires priority");
        }
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(),
                PriorityState.forPlayer(actor));
    }
}
