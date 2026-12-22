package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.Objects;

/**
 * Decides when to pass for a player, so that they are asked in every step in which they can do something, and not in the others.
 *
 * <p>This is a convenience, not a rule: the player still receives priority, and the pass is an ordinary pass.
 */
public final class AutoPass {
    private final LegalChoices choices;

    public AutoPass(LegalChoices choices) { this.choices = Objects.requireNonNull(choices); }

    /** True if the player with priority should pass without being asked. */
    public boolean passes(GameState state, PlayerId player, PlayerStopPreferences stops) {
        if (!state.stack().isEmpty()) {
            // Your own spell or ability resolves unless you hold priority to respond to it.
            return topIsControlledBy(state, player) ? !stops.holdPriorityAfterAction() : !choices.canActUsefully(state, player);
        }
        boolean ownTurn = player.equals(state.activePlayerId());
        if (stops.wantsStop(ownTurn, state.step())) return false;
        // The owner wants the second main phase to be a fixed stop, also for a player with nothing to play.
        if (ownTurn && state.step() == GameStep.POSTCOMBAT_MAIN) return false;
        // Unspent mana would be lost when the step ends.
        if (state.players().get(player).manaPool().total() > 0) return false;
        return !choices.canActUsefully(state, player);
    }

    /** The same question for a player who has chosen to pass the rest of the turn. */
    public boolean passesRestOfTurn(GameState state, PlayerId player) {
        return state.stack().isEmpty() || topIsControlledBy(state, player) || !choices.canActUsefully(state, player);
    }

    private static boolean topIsControlledBy(GameState state, PlayerId player) {
        return state.stack().getLast().controllerId().equals(player);
    }
}
