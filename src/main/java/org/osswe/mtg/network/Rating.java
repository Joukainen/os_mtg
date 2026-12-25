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
        BRONZE_APPRENTICE(0), SILVER_DUELIST(1450), GOLD_VETERAN(1550), SAPPHIRE_ARCHMAGE(1650), RUBY_LEGEND(RUBY),
        /** Only for the {@link Rating#MOXEN} best players, who can lose it to somebody else. */
        THE_NINE_MOXEN(RUBY);

        /** The lowest rating that gives it. */
        final int from;

        Rank(int from) { this.from = from; }
    }

    static final int START = 1500;
    /** Until a player has this many matches, the rating moves faster and gives no rank. */
    static final int PLACEMENT = 10;
    static final int MOXEN = 9;
    /** What it takes to be a Ruby Legend, and to be among the nine. */
    static final int RUBY = 1750;
    /** The most a rating can move in one match, during the placement matches and after them. */
    static final int FAST = 40, NORMAL = 24;
    static final Rating NEW = new Rating(START, 0, 0, 0);

    int matches() { return wins + losses + draws; }

    boolean isProvisional() { return matches() < PLACEMENT; }

    /** How likely a win is, from 0 to 1. */
    double chance(Rating opponent) { return 1 / (1 + Math.pow(10, (opponent.rating - rating) / 400.0)); }

    /** How much the match moves the rating, negative when it goes down. A rating never goes below 0.
     *  @param score 1 for a win, 0.5 for a draw and 0 for a loss */
    int change(double score, Rating opponent) {
        return Math.max(-rating, (int) Math.round((isProvisional() ? FAST : NORMAL) * (score - chance(opponent))));
    }

    /** @param score as in {@link #change} */
    Rating after(double score, Rating opponent) {
        return new Rating(rating + change(score, opponent), wins + (score == 1 ? 1 : 0), losses + (score == 0 ? 1 : 0), draws + (score == 0.5 ? 1 : 0));
    }

    /** Null while the rating is provisional. */
    Rank rank(boolean amongTheBest) {
        if (isProvisional()) return null;
        if (rating >= RUBY) return amongTheBest ? Rank.THE_NINE_MOXEN : Rank.RUBY_LEGEND;
        return rating >= Rank.SAPPHIRE_ARCHMAGE.from ? Rank.SAPPHIRE_ARCHMAGE : rating >= Rank.GOLD_VETERAN.from ? Rank.GOLD_VETERAN
                : rating >= Rank.SILVER_DUELIST.from ? Rank.SILVER_DUELIST : Rank.BRONZE_APPRENTICE;
    }
}
