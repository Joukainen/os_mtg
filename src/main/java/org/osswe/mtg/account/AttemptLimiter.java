package org.osswe.mtg.account;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** Allows a number of attempts per key in a period. Counts are kept in memory. */
public final class AttemptLimiter {
    private record Attempts(int count, Instant end) {}

    private final int maximum;
    private final Duration period;
    private final Clock clock;
    private final Map<String, Attempts> attempts = new HashMap<>();
    private Instant cleaned = Instant.MIN;

    public AttemptLimiter(int maximum, Duration period, Clock clock) {
        this.maximum = maximum;
        this.period = period;
        this.clock = clock;
    }

    /** Counts an attempt. Returns false if there have been too many. */
    public synchronized boolean allow(String key) {
        Instant now = clock.instant();
        // Not every time, since there can be very many when somebody attacks the server.
        if (cleaned.isBefore(now.minusSeconds(10))) {
            attempts.values().removeIf(old -> !old.end().isAfter(now));
            cleaned = now;
        }
        Attempts current = attempts.get(key);
        if (current == null || !current.end().isAfter(now)) current = new Attempts(0, now.plus(period));
        if (current.count() >= maximum) return false;
        attempts.put(key, new Attempts(current.count() + 1, current.end()));
        return true;
    }

    synchronized void forget(String key) { attempts.remove(key); }
}
