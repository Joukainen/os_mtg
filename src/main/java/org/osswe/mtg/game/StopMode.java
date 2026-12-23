package org.osswe.mtg.game;

/** Where a player who can do something is asked when the stack is empty. */
public enum StopMode {
    /** Where MTG Arena stops: the main phases of your own turn, the opponent's beginning of combat and end step, and every attack. */
    ARENA_STYLE,
    /** Every step of both turns, but in combat the same as {@link #ARENA_STYLE}. Your own second main phase is a fixed stop. */
    EVERY_PHASE
}
