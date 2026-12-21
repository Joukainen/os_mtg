package org.osswe.mtg.network;

import org.osswe.mtg.game.PlayerId;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;

/**
 * Measures how long the game waits for each player. It never ends a game by itself: when a player has used too much time,
 * the opponent may claim the win, and may also choose to go on waiting.
 *
 * <p>The limits are house rules of this server and not from any tournament rules. Not safe for several threads; the room guards it.
 */
final class GameClock {
    /**
     * @param away     how long the game waits for a player without a connection
     * @param decision how long it waits for one decision
     * @param total    how long a player may think in the whole game
     */
    record Limits(Duration away, Duration decision, Duration total) {}

    private final Limits limits;
    private final InstantSource time;
    private final Map<PlayerId, Duration> used = new HashMap<>();
    /** When each player without a connection was lost. */
    private final Map<PlayerId, Instant> away = new HashMap<>();
    private PlayerId waitingFor;
    private Instant since;

    GameClock(Limits limits, InstantSource time) {
        this.limits = limits;
        this.time = time;
    }

    /** Starts to wait for a new decision of this player, or for nobody. */
    void waitFor(PlayerId player) {
        Instant now = time.instant();
        if (waitingFor != null) used.merge(waitingFor, Duration.between(since, now), Duration::plus);
        waitingFor = player;
        since = now;
    }

    void connected(PlayerId player, boolean connected) {
        Instant now = time.instant();
        if (!connected) {
            away.putIfAbsent(player, now);
        } else if (away.remove(player) != null) {
            // Both may have been lost at the same time, for example with the server. The other one gets the full time to return.
            away.replaceAll((other, lost) -> now);
        }
    }

    boolean isConnected(PlayerId player) { return !away.containsKey(player); }

    /** How long the player may still think in this game. */
    Duration left(PlayerId player) {
        Duration left = limits.total().minus(used.getOrDefault(player, Duration.ZERO));
        if (player.equals(waitingFor)) left = left.minus(waited());
        return left.isNegative() ? Duration.ZERO : left;
    }

    /** How long until the opponent of the player the game waits for may claim the win; null if it waits for nobody. */
    Duration untilClaim() {
        if (waitingFor == null) return null;
        Duration until = limits.decision().minus(waited());
        if (left(waitingFor).compareTo(until) < 0) until = left(waitingFor);
        Instant lost = away.get(waitingFor);
        if (lost != null) {
            Duration back = limits.away().minus(Duration.between(lost.isAfter(since) ? lost : since, time.instant()));
            if (back.compareTo(until) < 0) until = back;
        }
        return until.isNegative() ? Duration.ZERO : until;
    }

    private Duration waited() { return Duration.between(since, time.instant()); }

    Map<PlayerId, Long> usedMillis() {
        Map<PlayerId, Long> millis = new HashMap<>();
        used.forEach((player, duration) -> millis.put(player, duration.toMillis()));
        return millis;
    }

    void restore(Map<PlayerId, Long> usedMillis) { usedMillis.forEach((player, millis) -> used.put(player, Duration.ofMillis(millis))); }
}
