package org.osswe.mtg.network;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.draft.Draft;
import org.osswe.mtg.draft.DraftTable;
import org.osswe.mtg.draft.DraftTable.Entrant;
import org.osswe.mtg.draft.GridDraft;
import org.osswe.mtg.network.LobbyView.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * What one player sees of a draft: the pack in front of them, and what they have taken themselves. Nothing is said about
 * the other packs, or about what the others have taken or play with. In a grid you see what your opponent took the last times, but not all of it.
 * Cards are given by name.
 *
 * @param host     who starts the draft
 * @param seats    how many play when it starts
 * @param players  in the order of the table, to the left of each other. You are the first one, except in an {@code OPEN} table.
 *                 The ghosts are only there while you draft
 * @param picking  only while you draft from packs
 * @param grid     only while two players draft open cards
 * @param building only while the decks are built
 * @param playing  during the rounds and afterwards
 * @param cube     what is drafted if somebody has made it; otherwise null
 * @param open     whether it is a draft of open cards for two
 * @param learning whether you let the robots learn from your draft; the others are not told
 * @param waits    whether the time stands still, because you play a person outside the draft
 */
record DraftView(UUID id, DraftTable.Phase phase, String host, int seats, boolean withPower, boolean strong, int bestOf, List<Seat> players,
                 Picking picking, Building building, Playing playing, boolean learning, ShownCube cube, boolean open, Grid grid, boolean waits) {
    /** @param cards by name, before the draft starts, so that nobody knows more about the cube than the others; null afterwards */
    record ShownCube(String name, int size, List<String> cards) {}

    /**
     * @param robot     true for a robot, a ghost, and a player who has left
     * @param ghost     whether it only drafts, and does not play
     * @param connected always true for a robot
     * @param packs     how many packs wait in front of this player
     * @param picked    how many cards this player has taken
     * @param ready     whether the deck is finished, or the player is ready for the next match. Always true for a robot that plays
     */
    record Seat(String name, String affiliation, String avatar, boolean robot, boolean ghost, boolean connected, int packs, int picked, boolean ready) {}

    /**
     * @param pack       from 1
     * @param packSize   how many cards were in it when it was opened
     * @param toRight    whether the packs are passed to the right now
     * @param cards      the cards to choose from; empty while you wait for a pack
     * @param picks      what you have taken, in order
     * @param millisLeft for this pick, when the message was sent; null while you wait. A robot then picks for you
     * @param millisFull how long you had when you got the pack
     * @param hurried    whether you have less time, because it ran out several times. You get all of it back when you take a card
     */
    record Picking(int pack, int packs, int packSize, boolean toRight, List<String> cards, List<String> picks, Long millisLeft, Long millisFull, boolean hurried) {}

    /**
     * Nine open cards. The players take turns to take a row or a column.
     *
     * @param number     from 1
     * @param cards      row by row; null where a card is taken
     * @param turn       who chooses now
     * @param picks      what you have taken, in order
     * @param recent     what you took the last three times, the newest first
     * @param theirRecent the same for the opponent. The older ones are not shown again, so you have to remember them
     * @param last       the last choice; null before the first one
     * @param millisLeft for this choice, when the message was sent
     * @param hurried    whether the one who chooses has less time, because it ran out several times
     */
    record Grid(int number, int of, List<String> cards, String turn, List<String> picks, List<List<String>> recent, List<List<String>> theirRecent, Taken last, long millisLeft, long millisFull, boolean hurried) {}

    /** How many of the last choices are shown. */
    private static final int RECENT = 3;

    /** @param line 0 to 2 is a row from the top, and 3 to 5 a column from the left */
    record Taken(int number, String player, int line, List<String> cards) {}

    /**
     * @param drafted everything you have taken
     * @param deck    what you sent last, with basic lands
     * @param minimum how many cards a deck needs
     */
    record Building(List<String> drafted, Map<String, Integer> deck, boolean ready, int minimum, long secondsLeft) {}

    /**
     * @param round       from 1; 0 if there was nobody to play against
     * @param secondsLeft until the matches that have not started do so without waiting for the players
     * @param matches     of this round
     * @param deck        what you play with, with basic lands
     */
    record Playing(int round, int rounds, long secondsLeft, List<DraftTable.Match> matches, List<DraftTable.Standing> standings, Map<String, Integer> deck) {}

    static DraftView of(DraftTable table, String player, Function<String, Player> shown, Predicate<String> online, boolean waits) {
        DraftTable.Phase phase = table.phase();
        DraftTable.Options options = table.options();
        List<Seat> seats = new ArrayList<>();
        Picking picking = null;
        Building building = null;
        Playing playing = null;
        Grid grid = null;
        if (phase == DraftTable.Phase.OPEN) {
            table.entrants().forEach(entrant -> seats.add(seat(entrant, 0, 0, shown, online)));
        } else {
            Draft.View view = options.grid() ? null : table.draftView(player);
            Entrant you = table.entrant(player);
            List<String> picks = names(table.picks(player));
            seats.add(seat(you, view == null ? 0 : view.waiting(), picks.size(), shown, online));
            if (view == null) {
                Entrant opponent = table.entrants().stream().filter(entrant -> entrant != you).findFirst().orElseThrow();
                int picked = table.picks(opponent.player()).size();
                seats.add(opponent.robot() ? new Seat(opponent.player(), null, Profiles.GRID_KEEPER, true, false, true, 0, picked, phase != DraftTable.Phase.DRAFTING) : seat(opponent, 0, picked, shown, online));
                if (phase == DraftTable.Phase.DRAFTING) grid = grid(table, player, opponent.player());
            } else for (Draft.Other other : view.others()) {
                boolean ghost = table.isGhost(other.name());
                if (ghost && phase != DraftTable.Phase.DRAFTING) continue;
                seats.add(other.robot() ? new Seat(other.name(), null, null, true, ghost, true, other.waiting(), other.picked(), phase != DraftTable.Phase.DRAFTING && table.robots().contains(other.name()))
                        : seat(table.entrant(other.name()), other.waiting(), other.picked(), shown, online));
            }
            if (phase == DraftTable.Phase.DRAFTING && view != null) {
                picking = new Picking(view.round(), table.settings().packs(), table.settings().packSize(), view.toRight(), names(view.pack()), names(view.picks()),
                        view.left() == null ? null : view.left().toMillis(), view.full() == null ? null : view.full().toMillis(), view.hurried());
            } else if (phase == DraftTable.Phase.BUILDING) {
                building = new Building(picks, you.deck(), you.ready(), Deck.LIMITED_MINIMUM_SIZE, table.left().plusMillis(999).toSeconds());
            } else if (phase != DraftTable.Phase.DRAFTING) {
                playing = new Playing(table.round(), table.roundsToPlay(), table.left().plusMillis(999).toSeconds(), table.currentRound(), table.standings(), you.deck());
            }
        }
        DraftTable.OwnCube cube = options.cube();
        return new DraftView(table.id(), phase, table.host(), options.seats(), options.withPower(), options.strong(), options.bestOf(), seats, picking, building, playing, table.learning(player).allowed(),
                cube == null ? null : new ShownCube(cube.name(), cube.cards().size(), phase == DraftTable.Phase.OPEN ? cube.cards() : null), options.grid(), grid, waits);
    }

    private static Seat seat(Entrant entrant, int packs, int picked, Function<String, Player> shown, Predicate<String> online) {
        Player player = shown.apply(entrant.player());
        return new Seat(player.name(), player.affiliation(), player.avatar(), entrant.left(), false, entrant.left() || online.test(entrant.player()), packs, picked, entrant.ready());
    }

    private static Grid grid(DraftTable table, String player, String opponent) {
        GridDraft.View view = table.gridView();
        GridDraft.Taken last = view.last();
        List<String> cards = new ArrayList<>();
        view.cards().forEach(card -> cards.add(card == null ? null : card.name()));
        return new Grid(view.grid(), view.grids(), cards, view.turn(), names(table.picks(player)), recent(table, player), recent(table, opponent), last == null ? null : new Taken(last.grid(), last.player(), last.line(), names(last.cards())),
                view.left().toMillis(), view.full().toMillis(), view.hurried());
    }

    private static List<List<String>> recent(DraftTable table, String player) { return table.recent(player, RECENT).stream().map(DraftView::names).toList(); }

    private static List<String> names(List<CardDefinition> cards) { return cards.stream().map(CardDefinition::name).toList(); }
}
