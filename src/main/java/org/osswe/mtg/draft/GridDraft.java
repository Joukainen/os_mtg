package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

/**
 * A draft for two with open cards. Nine cards lie in three rows of three. One player takes a whole row or a whole column, and the other
 * one takes a row or a column of what is left. The rest is gone, nine new cards are laid out, and the other player chooses first.
 * Both can see everything, also what the opponent has taken.
 *
 * <p>Not safe for several threads. Use a {@link java.security.SecureRandom} for real drafts, so that nobody can predict the cards.
 */
public final class GridDraft implements CardDraft {
    /** How many times nine cards are laid out. */
    public static final int GRIDS = 18;
    private static final int SIDE = 3;
    public static final int CARDS = SIDE * SIDE;
    /** Three rows from the top, and then three columns from the left. */
    public static final int LINES = 2 * SIDE;
    /** There are up to nine cards to read, and three of them to choose, so there is as much time as for a pack of 15. A choice for this server. */
    private static final int AS_LONG_AS = 15;
    /** A robot waits a little, so that the player can see what it takes. */
    static final Duration THINKING = Duration.ofSeconds(2);
    /** It waits longer before nine new cards. It has often just taken the last ones, and the player must see that this is another grid. */
    static final Duration READING = Duration.ofSeconds(5);

    /** @param cards in the order of the grid, without those that were gone */
    public record Taken(int grid, String player, int line, List<CardDefinition> cards) {}

    /**
     * What both players may see.
     *
     * @param grid    from 1; stays at the last one when the draft is over
     * @param cards   row by row; null where a card is taken. Empty when the draft is over
     * @param turn    who chooses now; null when the draft is over
     * @param last    the last choice; null before the first one
     * @param left    the time for this choice; null when the draft is over
     * @param full    how much of it there was at the start
     * @param hurried whether there is less time because this player has let it run out several times
     */
    public record View(int grid, int grids, List<CardDefinition> cards, String turn, Taken last, Duration left, Duration full, boolean hurried) {}

    /** Everything that is needed to go on after a restart, with cards by name. It has the cards nobody has seen, so it must never be sent to a player. */
    public record Saved(Draft.Settings settings, int grid, int turn, List<String> open, List<SavedSeat> seats, List<List<String>> unopened) {}

    /** @param sizes how many cards the player took each time */
    public record SavedSeat(String name, boolean robot, List<String> picks, List<Integer> sizes) {}

    private static final class Seat {
        Draft.Player player;
        final List<CardDefinition> picks = new ArrayList<>();
        /** How many of them were taken each time. */
        final List<Integer> sizes = new ArrayList<>();
        /** How many choices in a row the time has run out for. */
        int missed;

        Seat(Draft.Player player) { this.player = player; }
    }

    private final Draft.Settings settings;
    private final InstantSource time;
    private final List<Seat> seats;
    /** The coming grids are the last ones. */
    private final List<List<CardDefinition>> unopened;
    /** Null where a card is taken. */
    private final CardDefinition[] open = new CardDefinition[CARDS];
    private int grid;
    /** The number of the seat that chooses. */
    private int turn;
    private Instant since;
    private Taken last;
    /** Which robots follow the {@link DraftPlan}. */
    private final Predicate<String> planned;

    /** @param strong whether there are more of the strongest cards */
    public GridDraft(List<Draft.Player> players, Cube cube, boolean strong, Draft.Settings settings, RandomGenerator random, InstantSource time) { this(players, cube, strong, settings, random, time, robot -> false); }

    /** @param planned which robots follow the {@link DraftPlan}, by name */
    GridDraft(List<Draft.Player> players, Cube cube, boolean strong, Draft.Settings settings, RandomGenerator random, InstantSource time, Predicate<String> planned) {
        this.planned = planned;
        if (players.size() != 2 || players.getFirst().name().equals(players.getLast().name())) throw new IllegalArgumentException("This draft is for two players");
        this.settings = settings;
        this.time = time;
        seats = players.stream().map(Seat::new).toList();
        // In a pack the rares lie first, but here every place is as good as the others.
        unopened = new ArrayList<>(cube.packs(GRIDS, CARDS, strong, random).stream().map(cards -> {
            List<CardDefinition> mixed = new ArrayList<>(cards);
            Collections.shuffle(mixed, java.util.Random.from(random));
            return List.copyOf(mixed);
        }).toList());
        turn = random.nextInt(2);
        layOut();
    }

    /** The player gets the full time for the choice again. */
    public GridDraft(Saved saved, CardCatalog catalog, InstantSource time) { this(saved, catalog, time, robot -> false); }

    GridDraft(Saved saved, CardCatalog catalog, InstantSource time, Predicate<String> planned) {
        this.planned = planned;
        settings = saved.settings();
        this.time = time;
        grid = saved.grid();
        turn = saved.turn();
        since = time.instant();
        for (int place = 0; place < saved.open().size(); place++) if (saved.open().get(place) != null) open[place] = card(catalog, saved.open().get(place));
        seats = saved.seats().stream().map(former -> {
            Seat seat = new Seat(new Draft.Player(former.name(), former.robot()));
            former.picks().forEach(name -> seat.picks.add(card(catalog, name)));
            seat.sizes.addAll(former.sizes());
            return seat;
        }).toList();
        unopened = new ArrayList<>(saved.unopened().stream().map(cards -> cards.stream().map(name -> card(catalog, name)).toList()).toList());
    }

    private static CardDefinition card(CardCatalog catalog, String name) {
        return catalog.find(name).orElseThrow(() -> new IllegalArgumentException("Unknown card: " + name));
    }

    public Saved saved() {
        return new Saved(settings, grid, turn, Arrays.stream(open).map(card -> card == null ? null : card.name()).toList(),
                seats.stream().map(seat -> new SavedSeat(seat.player.name(), seat.player.robot(), names(seat.picks), List.copyOf(seat.sizes))).toList(), unopened.stream().map(GridDraft::names).toList());
    }

    private static List<String> names(List<CardDefinition> cards) { return cards.stream().map(CardDefinition::name).toList(); }

    /** The places in this row or column. */
    static List<Integer> places(int line) {
        if (line < 0 || line >= LINES) throw new IllegalArgumentException("There are three rows and three columns");
        return IntStream.range(0, SIDE).mapToObj(step -> line < SIDE ? line * SIDE + step : step * SIDE + line - SIDE).toList();
    }

    private List<CardDefinition> cardsIn(int line) { return places(line).stream().map(place -> open[place]).filter(Objects::nonNull).toList(); }

    @Override public boolean isOver() { return unopened.isEmpty() && Arrays.stream(open).allMatch(Objects::isNull); }

    @Override public void leave(String player) { seat(player).player = new Draft.Player(player, true); }

    @Override public List<CardDefinition> picks(String player) { return List.copyOf(seat(player).picks); }

    /** What the player took the last times, the newest first. */
    public List<List<CardDefinition>> recent(String player, int times) {
        Seat seat = seat(player);
        List<List<CardDefinition>> recent = new ArrayList<>();
        int end = seat.picks.size();
        for (int size : seat.sizes.reversed().stream().limit(times).toList()) {
            recent.add(List.copyOf(seat.picks.subList(end - size, end)));
            end -= size;
        }
        return recent;
    }

    /**
     * @param grid the one that the player looked at. The time can have run out, and then this is a choice from cards that are gone
     * @param line 0 to 2 is a row from the top, and 3 to 5 a column from the left
     */
    public void take(String player, int grid, int line) {
        Seat seat = seat(player);
        if (isOver() || seats.get(turn) != seat || grid != this.grid) throw new IllegalArgumentException("It is not your turn to choose");
        if (cardsIn(line).isEmpty()) throw new IllegalArgumentException("There is nothing left there");
        seat.missed = 0;
        take(line);
    }

    @Override public boolean timePasses() {
        if (isOver()) return false;
        Seat seat = seats.get(turn);
        boolean robot = seat.player.robot();
        if (robot ? Duration.between(since, time.instant()).compareTo(isFirst() ? READING : THINKING) < 0 : !left().isZero()) return false;
        if (!robot) seat.missed++;
        take(DraftRobot.chooseLine(IntStream.range(0, LINES).mapToObj(this::cardsIn).toList(), seat.picks, isFirst() ? seats.get(1 - turn).picks : null, !robot ? DraftRobot.Style.PLAIN : planned.test(seat.player.name()) ? DraftRobot.Style.PLAN : DraftRobot.Style.LEARNED));
        return true;
    }

    public View view() {
        boolean over = isOver();
        return new View(grid, GRIDS, over ? List.of() : Collections.unmodifiableList(new ArrayList<>(Arrays.asList(open))), over ? null : seats.get(turn).player.name(),
                last, over ? null : left(), over ? null : full(), !over && hurried());
    }

    /** Whether nobody has taken anything from this grid. */
    private boolean isFirst() { return Arrays.stream(open).noneMatch(Objects::isNull); }

    private Seat seat(String player) {
        return seats.stream().filter(seat -> seat.player.name().equals(player)).findFirst().orElseThrow(() -> new IllegalArgumentException("You are not in this draft"));
    }

    private boolean hurried() { return seats.get(turn).missed >= Draft.MISSED; }

    private Duration full() {
        Duration full = settings.timeFor(AS_LONG_AS);
        return hurried() && full.compareTo(Draft.HURRIED) > 0 ? Draft.HURRIED : full;
    }

    private Duration left() {
        Duration left = full().minus(Duration.between(since, time.instant()));
        return left.isNegative() ? Duration.ZERO : left;
    }

    private void layOut() {
        grid++;
        List<CardDefinition> cards = unopened.removeLast();
        for (int place = 0; place < CARDS; place++) open[place] = cards.get(place);
        since = time.instant();
    }

    private void take(int line) {
        boolean first = isFirst();
        Seat seat = seats.get(turn);
        last = new Taken(grid, seat.player.name(), line, cardsIn(line));
        seat.picks.addAll(last.cards());
        seat.sizes.add(last.cards().size());
        places(line).forEach(place -> open[place] = null);
        since = time.instant();
        if (first) {
            turn = 1 - turn;
            return;
        }
        // The one who chose last is the first one at the next grid.
        Arrays.fill(open, null);
        if (!unopened.isEmpty()) layOut();
    }
}
