package org.osswe.mtg.network;

import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.engine.GameRuleViolation;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Challenges between players, and pairs who have agreed to play and are choosing their decks.
 * Not safe for several threads; the lobby guards it, and checks that the players are free.
 */
final class Challenges {
    /** How long a challenge waits for an answer. */
    static final Duration OPEN = Duration.ofMinutes(2);
    /** How long before the same player can be challenged again by the one they refused, or who changed their mind. */
    static final Duration QUIET = Duration.ofMinutes(2);
    /** How long two players may take to choose their decks. */
    static final Duration CHOOSING = Duration.ofMinutes(10);

    private record Challenge(String from, String to) {}

    /** @param bestOf 1 or 3 games */
    private record Offer(Instant made, int bestOf) {}

    /** @param decks what has been chosen so far, by player */
    record Match(String one, String two, int bestOf, Map<String, DeckList> decks, Instant since) {
        String opponentOf(String player) { return player.equals(one) ? two : one; }
    }

    private final InstantSource time;
    private final Map<Challenge, Offer> open = new LinkedHashMap<>();
    /** When each of these ended without a game. */
    private final Map<Challenge, Instant> ended = new HashMap<>();
    /** Each match is here twice, once for each player. */
    private final Map<String, Match> matches = new HashMap<>();

    Challenges(InstantSource time) { this.time = time; }

    /**
     * Replaces the player's earlier challenge. Two players who challenge each other to the same number of games have agreed.
     * With another number, the last challenge takes the place of the first.
     */
    void challenge(String from, String to, int bestOf) {
        removeOld();
        Challenge theirs = new Challenge(to, from);
        if (open.containsKey(theirs) && open.get(theirs).bestOf() == bestOf) {
            accept(to, from);
            return;
        }
        Challenge challenge = new Challenge(from, to);
        if (open.containsKey(challenge)) return;
        if (ended.containsKey(challenge)) throw new GameRuleViolation("You can challenge this player again in a few minutes");
        withdraw(from);
        open.remove(theirs);
        open.put(challenge, new Offer(time.instant(), bestOf));
    }

    void withdraw(String from) { outgoing(from).ifPresent(to -> end(new Challenge(from, to))); }

    void decline(String from, String to) { end(new Challenge(from, to)); }

    private void end(Challenge challenge) {
        if (open.remove(challenge) != null) ended.put(challenge, time.instant());
    }

    void accept(String from, String to) {
        removeOld();
        Offer offer = open.get(new Challenge(from, to));
        if (offer == null) throw new GameRuleViolation("This challenge is no longer open");
        forget(from);
        forget(to);
        Match match = new Match(from, to, offer.bestOf(), new HashMap<>(), time.instant());
        matches.put(from, match);
        matches.put(to, match);
    }

    /** Keeps the deck, and returns the match when both have chosen. The match is then over here. */
    Optional<Match> choose(String player, DeckList deck) {
        removeOld();
        Match match = matches.get(player);
        if (match == null) throw new GameRuleViolation("You have not agreed to play with anyone");
        match.decks().put(player, deck);
        if (match.decks().size() < 2) return Optional.empty();
        leave(player);
        return Optional.of(match);
    }

    void leave(String player) {
        Match match = matches.get(player);
        if (match == null) return;
        matches.remove(match.one());
        matches.remove(match.two());
    }

    /** Removes all challenges to and from a player who starts to play or leaves. */
    void forget(String player) { open.keySet().removeIf(challenge -> challenge.from().equals(player) || challenge.to().equals(player)); }

    void removeOld() {
        Instant now = time.instant();
        ended.values().removeIf(end -> !now.isBefore(end.plus(QUIET)));
        open.values().removeIf(offer -> !now.isBefore(offer.made().plus(OPEN)));
        matches.values().removeIf(match -> !now.isBefore(match.since().plus(CHOOSING)));
    }

    Optional<Match> matchOf(String player) { return Optional.ofNullable(matches.get(player)); }

    /** How many games the open challenge is for. */
    int bestOf(String from, String to) { return open.get(new Challenge(from, to)).bestOf(); }

    Optional<String> outgoing(String player) {
        return open.keySet().stream().filter(challenge -> challenge.from().equals(player)).map(Challenge::to).findFirst();
    }

    List<String> incoming(String player) {
        return open.keySet().stream().filter(challenge -> challenge.to().equals(player)).map(Challenge::from).toList();
    }
}
