package org.osswe.mtg.game;

/** Where a player who can do something is asked when the stack is empty. */
public enum StopMode {
    /**
     * Where MTG Arena stops: the main phases of your own turn (the first one also when you come to it with nothing to play), the opponent's beginning of combat and end step,
     * every attack, and the step before something of the opponent's triggers in a draw step or an end step.
     */
    ARENA_STYLE,
    /** Every step of both turns, but in combat the same as {@link #ARENA_STYLE}. Your own second main phase is a fixed stop. */
    EVERY_PHASE;

    /** For a player who has not chosen. */
    public static final StopMode STANDARD = ARENA_STYLE;
}
