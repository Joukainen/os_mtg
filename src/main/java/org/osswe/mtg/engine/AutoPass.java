package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.Objects;

/**
 * Decides when to pass for a player, so that they are asked only where they can do something and have chosen to stop.
 *
 * <p>This is a convenience, not a rule: the player still receives priority, and the pass is an ordinary pass.
 */
public final class AutoPass {
    private final LegalChoices choices;

    public AutoPass(LegalChoices choices) { this.choices = Objects.requireNonNull(choices); }

    /**
     * True if the player with priority should pass without being asked.
     *
     * @param hasActed whether the player has already done something in this step
     */
    public boolean passes(GameState state, PlayerId player, PlayerStopPreferences stops, StopMode mode, boolean hasActed) {
        if (!state.stack().isEmpty()) {
            // Your own spell or ability resolves unless you hold priority to respond to it, or it would cost you something that you can save.
            return topIsControlledBy(state, player) ? !stops.holdPriorityAfterAction() && !choices.canAnswerOwnSacrifice(state, player)
                    : !choices.canActUsefully(state, player) && !choices.canSaveMana(state, player);
        }
        boolean ownTurn = player.equals(state.activePlayerId());
        if (stops.wantsStop(ownTurn, state.step())) return false;
        // As in Arena you are always asked in your own first main phase, but after you have done something there, only if you can do more.
        if (ownTurn && state.step() == GameStep.PRECOMBAT_MAIN && !hasActed) return false;
        // The owner wants the second main phase to be a fixed stop, also for a player with nothing to play.
        if (mode == StopMode.EVERY_PHASE && ownTurn && state.step() == GameStep.POSTCOMBAT_MAIN) return false;
        // Without an attacker the whole combat is skipped, so this is the last chance to attack with Mishra's Factory.
        if (ownTurn && state.step() == GameStep.BEGIN_COMBAT && choices.canMakeAttacker(state, player)) return false;
        // Unspent mana would be lost when the step ends.
        if (state.players().get(player).manaPool().total() > 0) return false;
        // Arena also stops in the step before something of the opponent's triggers, as a hint that this is the last chance before it.
        return !stops(state, ownTurn, mode) && choices.triggersNext(state, player).isEmpty() || !choices.canActUsefully(state, player);
    }

    /** Whether a player who can do something is asked in this step. The settings and the log of MTG Arena show the same stops. */
    private static boolean stops(GameState state, boolean ownTurn, StopMode mode) {
        return switch (state.step()) {
            case BEGIN_COMBAT -> !ownTurn;
            case DECLARE_ATTACKERS, DECLARE_BLOCKERS -> state.combat() != null && state.combat().attackDeclared();
            case COMBAT_DAMAGE, END_COMBAT -> false;
            case PRECOMBAT_MAIN, POSTCOMBAT_MAIN -> ownTurn || mode == StopMode.EVERY_PHASE;
            case END_STEP -> !ownTurn || mode == StopMode.EVERY_PHASE;
            default -> mode == StopMode.EVERY_PHASE;
        };
    }

    /** The same question for a player who has chosen to pass the rest of the turn. */
    public boolean passesRestOfTurn(GameState state, PlayerId player) {
        return state.stack().isEmpty() || topIsControlledBy(state, player) && !choices.canAnswerOwnSacrifice(state, player) || !choices.canActUsefully(state, player);
    }

    private static boolean topIsControlledBy(GameState state, PlayerId player) {
        return state.stack().getLast().controllerId().equals(player);
    }
}
