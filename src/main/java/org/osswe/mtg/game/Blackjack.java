package org.osswe.mtg.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * A quick blackjack that replaces the physical flip of Chaos Orb and Falling Star. This is a house rule of this game, decided by the
 * project owner on 2026-12-21. It is not from the card or from any tournament rules.
 *
 * <p>Alone, the flipping player hits with 15 to 21 (the owner's decision on 2026-12-28; it was 16 before). In "gentleman blackjack", which the flipping player may choose, they
 * need at least as much as the opponent; the owner decided on 2026-12-28 that a tie hits. More than 21 always loses. One deck of 52 cards is used for each flip.
 *
 * <p>Falling Star can be aimed at up to {@value #MOST_AIMS} creatures that are laid together, as the Swedish rules allow. Each creature after
 * the first makes it harder: 16 to 21 for two, up to 20 or 21 for six. From two creatures, that number is needed against an opponent too.
 *
 * <p>The flipping player can also flip a real card on their own table and say whether it hit, if the opponent agrees; the owner decided this on
 * 2026-12-30. No playing cards are drawn then, and nobody checks it: it is a matter of trust.
 *
 * @param card      the name of the card that is flipped
 * @param aims      the permanents that are hit if the flip succeeds, which are chosen before any cards are drawn
 * @param gentleman whether the opponent plays too
 * @param hands     the cards of each player who has started, such as {@code 10♥}
 */
public record Blackjack(String card, PlayerId flipper, List<UUID> aims, boolean gentleman, Map<PlayerId, List<String>> hands, Result result) {
    public enum Result { PLAYING, HIT, MISS }

    public static final int MOST_AIMS = 6;
    private static final int LOWEST_HIT_ALONE = 15;

    public Blackjack {
        aims = List.copyOf(aims);
        Map<PlayerId, List<String>> copy = new HashMap<>();
        hands.forEach((player, cards) -> copy.put(player, List.copyOf(cards)));
        hands = Map.copyOf(copy);
    }

    public static Blackjack start(String card, PlayerId flipper, List<UUID> aims) {
        return new Blackjack(card, flipper, aims, false, Map.of(), Result.PLAYING);
    }

    /** Says whether the opponent plays too, before the first card is drawn. */
    public Blackjack withGentleman(boolean both) { return new Blackjack(card, flipper, aims, both, hands, result); }

    /** What the flipper needs to hit alone. */
    public int lowestHit() { return LOWEST_HIT_ALONE + Math.max(0, aims.size() - 1); }

    /** Whether the flipper has enough, before the opponent has drawn any cards. */
    public boolean canHit() { return total(flipper) <= 21 && (gentleman && aims.size() < 2 || total(flipper) >= lowestHit()); }

    /** Whether the opponent can still stop the flip, by getting more than the flipper without passing 21. */
    public boolean canBeStopped() { return gentleman && canHit() && total(flipper) < 21; }

    /** Gives the player a card that has not been used in this round. */
    public Blackjack draw(PlayerId player, RandomGenerator random) {
        List<String> deck = new ArrayList<>();
        for (String suit : List.of("♠", "♥", "♦", "♣")) {
            for (String rank : List.of("A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")) deck.add(rank + suit);
        }
        hands.values().forEach(deck::removeAll);
        List<String> cards = new ArrayList<>(hands.getOrDefault(player, List.of()));
        cards.add(deck.get(random.nextInt(deck.size())));
        Map<PlayerId, List<String>> next = new HashMap<>(hands);
        next.put(player, cards);
        return new Blackjack(card, flipper, aims, gentleman, next, result);
    }

    /** An ace counts as 11 if that does not make more than 21, otherwise as 1. */
    public int total(PlayerId player) {
        int total = 0;
        boolean ace = false;
        for (String drawn : hands.getOrDefault(player, List.of())) {
            String rank = drawn.substring(0, drawn.length() - 1);
            ace |= rank.equals("A");
            total += rank.equals("A") ? 1 : "JQK".contains(rank) ? 10 : Integer.parseInt(rank);
        }
        return ace && total <= 11 ? total + 10 : total;
    }

    /** The flipper has flipped a real card, and says whether it hit. */
    public Blackjack said(boolean hit) { return new Blackjack(card, flipper, aims, false, Map.of(), hit ? Result.HIT : Result.MISS); }

    /** Whether the result is of a real card. In a blackjack somebody always has cards by then. */
    public boolean wasReal() { return result != Result.PLAYING && hands.isEmpty(); }

    /** Settles the round when everybody has finished drawing. */
    public Blackjack finish() {
        int own = total(flipper);
        int other = hands.keySet().stream().filter(id -> !id.equals(flipper)).mapToInt(this::total).findFirst().orElse(0);
        boolean hit = canHit() && (!gentleman || other > 21 || own >= other);
        return new Blackjack(card, flipper, aims, gentleman, hands, hit ? Result.HIT : Result.MISS);
    }
}
