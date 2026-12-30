package org.osswe.mtg.network;

import org.osswe.mtg.engine.GameRuleViolation;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Who has been asked to sit down at which draft table. An invitation keeps no seat, since the tables are open to everybody.
 * Not safe for several threads; the lobby guards it, and checks that the players are free.
 */
final class DraftInvitations {
    /** How long before somebody who said no can be asked again by the same player, also to another table. */
    static final Duration QUIET = Duration.ofMinutes(10);

    record Invitation(UUID draft, String from, String to) {}

    private record Pair(String from, String to) {}

    private final InstantSource time;
    /** The oldest first. */
    private final Set<Invitation> open = new LinkedHashSet<>();
    private final Map<Pair, Instant> declined = new HashMap<>();

    DraftInvitations(InstantSource time) { this.time = time; }

    /** Does nothing if somebody at the table has asked the player already. */
    void invite(String from, String to, UUID draft) {
        declined.values().removeIf(since -> !time.instant().isBefore(since.plus(QUIET)));
        if (declined.containsKey(new Pair(from, to))) throw new GameRuleViolation("You can invite this player again in a few minutes");
        if (!invited(draft).contains(to)) open.add(new Invitation(draft, from, to));
    }

    void decline(String player, UUID draft) {
        for (Invitation invitation : List.copyOf(open)) {
            if (!invitation.to().equals(player) || !invitation.draft().equals(draft)) continue;
            open.remove(invitation);
            declined.put(new Pair(invitation.from(), player), time.instant());
        }
    }

    /** Removes everything to and from a player who is gone. */
    void forget(String player) {
        open.removeIf(invitation -> invitation.from().equals(player) || invitation.to().equals(player));
        declined.keySet().removeIf(pair -> pair.from().equals(player) || pair.to().equals(player));
    }

    void keepOnly(Predicate<Invitation> isOpen) { open.removeIf(isOpen.negate()); }

    List<Invitation> of(String player) { return open.stream().filter(invitation -> invitation.to().equals(player)).toList(); }

    /** Those who have not answered yet. */
    List<String> invited(UUID draft) { return open.stream().filter(invitation -> invitation.draft().equals(draft)).map(Invitation::to).toList(); }
}
