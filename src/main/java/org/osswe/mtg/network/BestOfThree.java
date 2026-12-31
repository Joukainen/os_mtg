package org.osswe.mtg.network;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.engine.GameRuleViolation;
import org.osswe.mtg.network.GameView.MatchView;
import org.osswe.mtg.network.GameView.SideboardingView;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Two players who play until one of them has won two games. Between the games, both may change cards between their deck
 * and their sideboard, and the loser of the last game chooses who begins (CR 103.1); before the first one it is decided by dice, or by chance. A drawn game does not count, and the
 * one who chose before it chooses again. All methods are safe to call from several threads.
 */
final class BestOfThree {
    static final int GAMES = 3;
    private static final int WINS = 2;
    /** How long the players may change their decks. The game then starts with what they have. A house rule of this server. */
    static final Duration SIDEBOARDING = Duration.ofMinutes(3);

    /** @param ready whether the player is done with the sideboard before the next game */
    record Seat(String player, DeckList cards, int wins, boolean ready) {}

    /**
     * What is saved with the game. It contains both decks, so it must never be sent to a player.
     *
     * @param chooser      who chooses who begins the next game, or did so before this one
     * @param sideboarding whether the players are changing their decks now
     * @param winner       null until the match is over
     */
    record Saved(int game, List<Seat> seats, String chooser, boolean chooserBegins, boolean sideboarding, String winner) {}

    private final CardCatalog catalog;
    private final InstantSource time;
    private final Map<String, Seat> seats = new LinkedHashMap<>();
    private int game = 1;
    private String chooser;
    private boolean chooserBegins = true;
    /** When the players began to change their decks; null while a game is played and when the match is over. */
    private Instant sideboardingSince;
    private String winner;

    BestOfThree(CardCatalog catalog, InstantSource time, RandomGenerator random, String one, DeckList cardsOne, String two, DeckList cardsTwo) {
        this.catalog = catalog;
        this.time = time;
        seats.put(one, new Seat(one, cardsOne, 0, false));
        seats.put(two, new Seat(two, cardsTwo, 0, false));
        chooser = random.nextBoolean() ? one : two;
    }

    /** Goes on after the server has been restarted. The players get the full time for their sideboards again. */
    BestOfThree(CardCatalog catalog, InstantSource time, Saved saved) {
        this.catalog = catalog;
        this.time = time;
        saved.seats().forEach(seat -> seats.put(seat.player(), seat));
        game = saved.game();
        chooser = saved.chooser();
        chooserBegins = saved.chooserBegins();
        sideboardingSince = saved.sideboarding() ? time.instant() : null;
        winner = saved.winner();
    }

    synchronized Saved saved() { return new Saved(game, List.copyOf(seats.values()), chooser, chooserBegins, sideboardingSince != null, winner); }

    Set<String> players() { return seats.keySet(); }

    synchronized Deck deckOf(String player) { return seats.get(player).cards().deck(catalog); }

    synchronized List<CardDefinition> sideboardOf(String player) { return seats.get(player).cards().sideboardCards(catalog); }

    synchronized String beginner() { return chooserBegins ? chooser : opponentOf(chooser); }

    synchronized boolean isFirstGame() { return game == 1; }

    /** Who begins the first game, when a player has won the choice. */
    synchronized void chosen(String player, boolean begins) {
        chooser = player;
        chooserBegins = begins;
    }

    synchronized boolean isOver() { return winner != null; }

    /** Null until the match is over. */
    synchronized String winner() { return winner; }

    /** How many games the player has won. */
    synchronized int winsOf(String player) { return seats.get(player).wins(); }

    /** How many games nobody won. Only when the match is over. */
    synchronized int drawn() { return game - seats.values().stream().mapToInt(Seat::wins).sum(); }

    synchronized boolean isSideboarding() { return sideboardingSince != null; }

    /** @param gameWinner null for a draw */
    synchronized void gameEnded(String gameWinner) {
        if (gameWinner != null) {
            Seat seat = seats.computeIfPresent(gameWinner, (player, won) -> new Seat(player, won.cards(), won.wins() + 1, false));
            if (winner == null && seat.wins() == WINS) winner = gameWinner;
            chooser = opponentOf(gameWinner);
            chooserBegins = true;
        }
        if (winner == null) sideboardingSince = time.instant();
    }

    /** The player gives up the whole match, or has lost it by using too much time. */
    synchronized void forfeit(String loser) {
        if (winner != null) throw new GameRuleViolation("The match is over");
        winner = opponentOf(loser);
        sideboardingSince = null;
    }

    /** Gives up the match, but only between two games. Checked and done in one step, so that the next game cannot start in between. */
    synchronized boolean forfeitBetweenGames(String loser) {
        if (sideboardingSince == null) return false;
        forfeit(loser);
        return true;
    }

    /** The player is done with the sideboard. They may change it again until the other one is done too. */
    synchronized void choose(String player, Map<String, Integer> main, Map<String, Integer> sideboard, Boolean beginNext) {
        requireSideboarding();
        Seat seat = seats.get(player);
        DeckList cards = seat.cards().changed(catalog, main, sideboard);
        if (!cards.hasSameCardsAs(seat.cards())) throw new GameRuleViolation("The deck and sideboard must have the same cards as before, together");
        if (beginNext != null) {
            if (!player.equals(chooser)) throw new GameRuleViolation("Your opponent lost the last game and chooses who begins");
            chooserBegins = beginNext;
        }
        seats.put(player, new Seat(player, cards, seat.wins(), true));
    }

    private void requireSideboarding() {
        if (sideboardingSince == null) throw new GameRuleViolation("You can only change your deck between the games of a match");
    }

    /** Whether the next game can start, because both players are done or the time is up. */
    synchronized boolean isReady() {
        return sideboardingSince != null && (left().isZero() || seats.values().stream().allMatch(Seat::ready));
    }

    private Duration left() {
        Duration left = SIDEBOARDING.minus(Duration.between(sideboardingSince, time.instant()));
        return left.isNegative() ? Duration.ZERO : left;
    }

    synchronized void startNextGame() {
        requireSideboarding();
        sideboardingSince = null;
        game++;
        seats.replaceAll((player, seat) -> new Seat(player, seat.cards(), seat.wins(), false));
    }

    synchronized MatchView view(String player) {
        Seat you = seats.get(player), opponent = seats.get(opponentOf(player));
        // Nothing about the opponent's cards may be added here.
        SideboardingView sideboarding = sideboardingSince == null ? null : new SideboardingView(you.cards().main(), you.cards().sideboard(), you.cards().kind() == Deck.Kind.LIMITED,
                you.ready(), opponent.ready(), player.equals(chooser), player.equals(chooser) ? chooserBegins : null, left().plusMillis(999).toSeconds());
        return new MatchView(GAMES, game, you.wins(), opponent.wins(), winner, sideboarding);
    }

    private String opponentOf(String player) { return seats.keySet().stream().filter(other -> !other.equals(player)).findFirst().orElseThrow(); }
}
