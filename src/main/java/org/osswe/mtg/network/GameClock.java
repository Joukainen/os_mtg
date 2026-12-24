package org.osswe.mtg.network;

import org.osswe.mtg.game.PlayerId;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Measures how long the game waits for each player. Every decision has some free time. After that, it uses the time the
 * player has saved, and quick turns save more. It stands still while both players are gone. The clock never ends a game by itself: when a player has no time left,
 * the opponent may claim the win, and may also choose to go on waiting.
 *
 * <p>The limits are house rules of this server and not from any tournament rules. Not safe for several threads; the room guards it.
 */
final class GameClock {
    /**
     * @param away   how long the game waits for a player without a connection
     * @param free   how long each decision may take without using saved time
     * @param turn   how much free time a player can get in one turn, so that nobody can wait forever by doing small things
     * @param start  the saved time each player begins with
     * @param reward what a player saves by finishing a turn without having used saved time since their previous turn
     * @param most   the most a player can have saved
     */
    record Limits(Duration away, Duration free, Duration turn, Duration start, Duration reward, Duration most) {}

    private final Limits limits;
    private final InstantSource time;
    private final Map<PlayerId, Duration> saved = new HashMap<>();
    /** Those who have used saved time since their previous turn ended. A restart of the server forgets it. */
    private final Set<PlayerId> slow = new HashSet<>();
    /** The free time each player has used in this turn. */
    private final Map<PlayerId, Duration> usedFree = new HashMap<>();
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
        if (waitingFor != null) {
            Duration free = free(), waited = waited();
            if (waited.compareTo(free) > 0) {
                saved.put(waitingFor, left(waitingFor));
                slow.add(waitingFor);
            }
            usedFree.merge(waitingFor, waited.compareTo(free) > 0 ? free : waited, Duration::plus);
        }
        waitingFor = player;
        since = time.instant();
    }

    /** Rewards a player who was quick. Call it after {@link #waitFor}, so that the last decision of the turn counts. */
    void turnEnded(PlayerId player) {
        usedFree.clear();
        if (slow.remove(player)) return;
        Duration more = saved.getOrDefault(player, limits.start()).plus(limits.reward());
        saved.put(player, more.compareTo(limits.most()) > 0 ? limits.most() : more);
    }

    void connected(PlayerId player, boolean connected) {
        Instant now = time.instant();
        if (!connected) {
            away.putIfAbsent(player, now);
            return;
        }
        Instant lost = away.remove(player);
        if (lost == null || away.isEmpty()) return;
        // Both may have been lost at the same time, for example with the server. The other one gets the full time to return,
        // and nobody has lost time for the decision.
        Instant bothLost = lost;
        for (Instant other : away.values()) if (other.isAfter(bothLost)) bothLost = other;
        if (since != null) since = since.plus(Duration.between(since.isAfter(bothLost) ? since : bothLost, now));
        away.replaceAll((other, whenLost) -> now);
    }

    boolean isConnected(PlayerId player) { return !away.containsKey(player); }

    /** The time the player has saved now. */
    Duration left(PlayerId player) {
        Duration left = saved.getOrDefault(player, limits.start());
        if (player.equals(waitingFor)) left = left.minus(notNegative(waited().minus(free())));
        return notNegative(left);
    }

    /** What is left of the free time for the decision the game waits for; null if it waits for nobody. */
    Duration freeLeft() { return waitingFor == null ? null : notNegative(free().minus(waited())); }

    /** The free time for the decision the game waits for. */
    private Duration free() {
        Duration rest = notNegative(limits.turn().minus(usedFree.getOrDefault(waitingFor, Duration.ZERO)));
        return rest.compareTo(limits.free()) < 0 ? rest : limits.free();
    }

    /** How long until the opponent of the player the game waits for may claim the win; null if it waits for nobody. */
    Duration untilClaim() {
        if (waitingFor == null) return null;
        Duration until = freeLeft().plus(left(waitingFor));
        Instant lost = away.get(waitingFor);
        if (lost != null) {
            Duration back = notNegative(limits.away().minus(Duration.between(lost.isAfter(since) ? lost : since, time.instant())));
            if (back.compareTo(until) < 0) until = back;
        }
        return until;
    }

    private Duration waited() { return Duration.between(since, time.instant()); }

    private static Duration notNegative(Duration duration) { return duration.isNegative() ? Duration.ZERO : duration; }

    Map<PlayerId, Long> savedMillis() {
        Map<PlayerId, Long> millis = new HashMap<>();
        saved.forEach((player, duration) -> millis.put(player, duration.toMillis()));
        return millis;
    }

    void restore(Map<PlayerId, Long> savedMillis) { savedMillis.forEach((player, millis) -> saved.put(player, Duration.ofMillis(millis))); }
}
