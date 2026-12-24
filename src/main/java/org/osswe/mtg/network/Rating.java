package org.osswe.mtg.network;

/**
 * How well a player does in one kind of match, by Elo. A whole match counts once, whether it is one game or best of three.
 *
 * @param rating starts at {@link #START}, like on ManaLadder, so that players can compare the two
 */
record Rating(int rating, int wins, int losses, int draws) {
    /** What a match counts for. */
    enum Kind { CASUAL, RANKED }

    /** The highest is last. */
    enum Rank {
        BRONZE_APPRENTICE, SILVER_DUELIST, GOLD_VETERAN, SAPPHIRE_ARCHMAGE, RUBY_LEGEND,
        /** Only for the {@link Rating#MOXEN} best players, who can lose it to somebody else. */
        THE_NINE_MOXEN
    }

    static final int START = 1500;
    /** Until a player has this many matches, the rating moves faster and gives no rank. */
    static final int PLACEMENT = 10;
    static final int MOXEN = 9;
    /** What it takes to be a Ruby Legend, and to be among the nine. */
    static final int RUBY = 1750;
    private static final int FAST = 40, NORMAL = 24;
    static final Rating NEW = new Rating(START, 0, 0, 0);

    int matches() { return wins + losses + draws; }

    boolean isProvisional() { return matches() < PLACEMENT; }

    /** @param score 1 for a win, 0.5 for a draw and 0 for a loss */
    Rating after(double score, Rating opponent) {
        double expected = 1 / (1 + Math.pow(10, (opponent.rating - rating) / 400.0));
        int change = (int) Math.round((isProvisional() ? FAST : NORMAL) * (score - expected));
        return new Rating(Math.max(0, rating + change), wins + (score == 1 ? 1 : 0), losses + (score == 0 ? 1 : 0), draws + (score == 0.5 ? 1 : 0));
    }

    /** Null while the rating is provisional. */
    Rank rank(boolean amongTheBest) {
        if (isProvisional()) return null;
        if (rating >= RUBY) return amongTheBest ? Rank.THE_NINE_MOXEN : Rank.RUBY_LEGEND;
        return rating >= 1650 ? Rank.SAPPHIRE_ARCHMAGE : rating >= 1550 ? Rank.GOLD_VETERAN : rating >= 1450 ? Rank.SILVER_DUELIST : Rank.BRONZE_APPRENTICE;
    }
}
