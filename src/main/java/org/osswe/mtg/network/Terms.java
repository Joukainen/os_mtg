package org.osswe.mtg.network;

import org.osswe.mtg.card.Ruleset;

/**
 * What two players have to agree on before they play.
 *
 * @param bestOf  1 or 3 games
 * @param ruleset for decks and points
 * @param format  what they play with
 */
record Terms(int bestOf, Ruleset ruleset, Format format) {
    enum Format {
        /** By the ruleset. */
        CONSTRUCTED,
        /** Any decks from drafts that the players have kept. */
        LIMITED,
        /** The decks of the draft they have just finished together, so there is nothing to choose. */
        SAME_DRAFT,
        /** A match in the league, which counts for the rank. The two cannot choose each other themselves, see {@link Leagues}. */
        LEAGUE
    }

    Terms(int bestOf, Ruleset ruleset) { this(bestOf, ruleset, Format.CONSTRUCTED); }
}
