package org.osswe.mtg.network;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

/** The time at one draft table. It stands still while the table waits, and nobody there, robots neither, notices that time has passed. */
final class DraftClock implements InstantSource {
    private final InstantSource time;
    private Duration behind = Duration.ZERO;
    /** What the time was when it stopped; null while it goes. */
    private Instant stopped;

    DraftClock(InstantSource time) { this.time = time; }

    @Override public Instant instant() { return stopped != null ? stopped : time.instant().minus(behind); }

    boolean isStopped() { return stopped != null; }

    void stop() { if (stopped == null) stopped = instant(); }

    void go() {
        if (stopped == null) return;
        behind = Duration.between(stopped, time.instant());
        stopped = null;
    }
}
