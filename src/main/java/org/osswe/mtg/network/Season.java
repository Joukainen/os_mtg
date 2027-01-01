package org.osswe.mtg.network;

import java.time.Instant;

/**
 * A time when ranked matches also count for a prize. The ratings go on as before, and are not set back.
 *
 * @param end     when the best are written down. If too few have played, the season goes on until enough have
 * @param players how many must have played {@link #MATCHES} ranked matches in the season before it can end
 */
record Season(int number, Instant start, Instant end, int players) {
    /** What it takes to be counted as somebody who plays. */
    static final int MATCHES = 10;
    /** How many places there are, and how many of them get a badge. */
    static final int PLACES = 10, BADGES = 3;
    /** What it takes to have a place, so that nobody gets there by beating an extra account of their own. */
    static final int PLACE_MATCHES = 20, PLACE_OPPONENTS = 8;

    Season {
        if (number < 1 || players < 1 || !start.isBefore(end)) throw new IllegalArgumentException("Season " + number + " cannot go from " + start + " to " + end + " with " + players + " players");
    }
}
