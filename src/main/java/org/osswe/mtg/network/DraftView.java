package org.osswe.mtg.network;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.draft.Draft;
import org.osswe.mtg.draft.DraftTable;
import org.osswe.mtg.draft.DraftTable.Entrant;
import org.osswe.mtg.network.LobbyView.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * What one player sees of a draft: the pack in front of them, and what they have taken themselves. Nothing is said about
 * the other packs, or about what the others have taken or play with. Cards are given by name.
 *
 * @param host     who starts the draft
 * @param seats    how many play when it starts
 * @param players  in the order of the table, to the left of each other. You are the first one, except in an {@code OPEN} table.
 *                 The ghosts are only there while you draft
 * @param picking  only while you draft
 * @param building only while the decks are built
 * @param playing  during the rounds and afterwards
 * @param cube     what is drafted if somebody has made it; otherwise null
 * @param learning whether you let the robots learn from your draft; the others are not told
 */
record DraftView(UUID id, DraftTable.Phase phase, String host, int seats, boolean withPower, boolean strong, int bestOf, List<Seat> players,
                 Picking picking, Building building, Playing playing, boolean learning, ShownCube cube) {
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

    static DraftView of(DraftTable table, String player, Function<String, Player> shown, Predicate<String> online) {
        DraftTable.Phase phase = table.phase();
        DraftTable.Options options = table.options();
        List<Seat> seats = new ArrayList<>();
        Picking picking = null;
        Building building = null;
        Playing playing = null;
        if (phase == DraftTable.Phase.OPEN) {
            table.entrants().forEach(entrant -> seats.add(seat(entrant, 0, 0, shown, online)));
        } else {
            Draft.View view = table.draftView(player);
            Entrant you = table.entrant(player);
            seats.add(seat(you, view.waiting(), view.picks().size(), shown, online));
            for (Draft.Other other : view.others()) {
                boolean ghost = table.isGhost(other.name());
                if (ghost && phase != DraftTable.Phase.DRAFTING) continue;
                seats.add(other.robot() ? new Seat(other.name(), null, null, true, ghost, true, other.waiting(), other.picked(), phase != DraftTable.Phase.DRAFTING && table.robots().contains(other.name()))
                        : seat(table.entrant(other.name()), other.waiting(), other.picked(), shown, online));
            }
            if (phase == DraftTable.Phase.DRAFTING) {
                picking = new Picking(view.round(), table.settings().packs(), table.settings().packSize(), view.toRight(), names(view.pack()), names(view.picks()),
                        view.left() == null ? null : view.left().toMillis(), view.full() == null ? null : view.full().toMillis(), view.hurried());
            } else if (phase == DraftTable.Phase.BUILDING) {
                building = new Building(names(view.picks()), you.deck(), you.ready(), Deck.LIMITED_MINIMUM_SIZE, table.left().plusMillis(999).toSeconds());
            } else {
                playing = new Playing(table.round(), table.roundsToPlay(), table.left().plusMillis(999).toSeconds(), table.currentRound(), table.standings(), you.deck());
            }
        }
        DraftTable.OwnCube cube = options.cube();
        return new DraftView(table.id(), phase, table.host(), options.seats(), options.withPower(), options.strong(), options.bestOf(), seats, picking, building, playing, table.learning(player).allowed(),
                cube == null ? null : new ShownCube(cube.name(), cube.cards().size(), phase == DraftTable.Phase.OPEN ? cube.cards() : null));
    }

    private static Seat seat(Entrant entrant, int packs, int picked, Function<String, Player> shown, Predicate<String> online) {
        Player player = shown.apply(entrant.player());
        return new Seat(player.name(), player.affiliation(), player.avatar(), entrant.left(), false, entrant.left() || online.test(entrant.player()), packs, picked, entrant.ready());
    }

    private static List<String> names(List<CardDefinition> cards) { return cards.stream().map(CardDefinition::name).toList(); }
}
