package org.osswe.mtg.game;

/** Where a player who can do something is asked when the stack is empty. */
public enum StopMode {
    /**
     * Where MTG Arena stops: the main phases of your own turn (the first one also with nothing to play), the opponent's beginning of combat and end step,
     * every attack, and the step before something of the opponent's triggers in a draw step or an end step.
     */
    ARENA_STYLE,
    /** Every step of both turns, but in combat the same as {@link #ARENA_STYLE}. Both of your own main phases are fixed stops. */
    EVERY_PHASE
}
