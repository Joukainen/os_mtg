package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardDefinition;

import java.util.List;

/** What a {@link DraftTable} needs to know about a way to share out the cards. */
interface CardDraft {
    boolean isOver();

    /** A robot goes on for a player who has left. */
    void leave(String player);

    /** Chooses for the players who have no time left. Call it now and then. Returns whether anything has changed. */
    boolean timePasses();

    /** What the player has taken, in order. */
    List<CardDefinition> picks(String player);
}
