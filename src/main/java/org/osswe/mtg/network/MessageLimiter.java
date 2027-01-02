package org.osswe.mtg.network;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;

/** Keeps one player from sending so many messages that the server gets slow for the others. Nobody who plays gets near the limit. */
final class MessageLimiter {
    enum Answer { ACCEPT, REFUSE, DISCONNECT }

    /** So many messages can come at once, for example when the page is loaded. */
    static final int AT_ONCE = 80;
    static final int EACH_SECOND = 20;
    /** Refused messages count too. After so many of them the connection is closed. */
    static final int REFUSED = 400;

    private record Allowance(double left, Instant at) {}

    private final InstantSource time;
    private final int atOnce, eachSecond;
    private final Map<String, Allowance> players = new HashMap<>();

    MessageLimiter(InstantSource time) { this(time, AT_ONCE, EACH_SECOND); }

    MessageLimiter(InstantSource time, int atOnce, int eachSecond) {
        this.time = time;
        this.atOnce = atOnce;
        this.eachSecond = eachSecond;
    }

    synchronized Answer next(String player) {
        double left = left(player) - 1;
        if (left <= -REFUSED) return Answer.DISCONNECT;
        players.put(player, new Allowance(left, time.instant()));
        return left < 0 ? Answer.REFUSE : Answer.ACCEPT;
    }

    /** Forgets everybody who has not sent much lately. */
    synchronized void removeOld() { players.keySet().removeIf(player -> left(player) >= atOnce); }

    private double left(String player) {
        Allowance known = players.get(player);
        if (known == null) return atOnce;
        double seconds = Math.max(0, Duration.between(known.at(), time.instant()).toMillis() / 1000.0);
        return Math.min(atOnce, known.left() + seconds * eachSecond);
    }
}
