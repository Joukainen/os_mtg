package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/**
 * Players around a table who open packs, take one card each and pass the rest on. The packs go to the left in the first
 * round, to the right in the second, and so on. A new round begins when every card of the last one is taken.
 *
 * <p>Nobody waits for the whole table: a player who is quick gets the next pack as soon as the neighbour has passed it.
 * Not safe for several threads. Use a {@link java.security.SecureRandom} for real drafts, so that nobody can predict the packs.
 */
public final class Draft implements CardDraft {
    public static final int MOST_SEATS = 8;

    /**
     * @param packs    how many packs each player opens
     * @param packSize how many cards are in a pack
     * @param shortest how long a player always has for a pick
     * @param perCard  how much more time there is for each card in the pack
     */
    public record Settings(int packs, int packSize, Duration shortest, Duration perCard) {
        /** Three packs of 15, with 55 seconds for the first pick and less when there are fewer cards. The times are only a proposal. */
        public static final Settings STANDARD = new Settings(3, 15, Duration.ofSeconds(10), Duration.ofSeconds(3));

        public Settings {
            if (packs < 1 || packSize < 1 || shortest.isNegative() || perCard.isNegative()) throw new IllegalArgumentException("Impossible draft: " + packs + " packs of " + packSize);
        }

        /** For a pick from this many cards. */
        public Duration timeFor(int cards) { return shortest.plus(perCard.multipliedBy(cards)); }
    }

    /** After this many picks in a row without a choice, the player is probably away, and the others do not wait long for them. */
    public static final int MISSED = 2;
    /** The most time for a pick for such a player, until they take a card themselves. */
    public static final Duration HURRIED = Duration.ofSeconds(5);

    /** @param robot true if nobody sits there */
    public record Player(String name, boolean robot) {}

    /**
     * What one player may see. It says nothing about what is in the other packs or what the others have taken.
     *
     * @param round   from 1; stays at the last one when the draft is over
     * @param toRight whether the packs are passed to the right in this round
     * @param pack    the cards to choose from; empty while the player waits for a pack
     * @param picks   what the player has taken, in order
     * @param left    the time for this pick; null while the player waits
     * @param full    how much of it there was at the start; null while the player waits
     * @param hurried whether there is less time because the player has let it run out several times
     * @param waiting how many packs lie in front of the player, with the one they look at
     * @param others  the players in the order of the table, starting to the left of this one
     */
    public record View(int round, boolean toRight, List<CardDefinition> pack, List<CardDefinition> picks, Duration left, Duration full, boolean hurried, int waiting, boolean over, List<Other> others) {}

    /** @param waiting how many packs lie in front of this player */
    public record Other(String name, boolean robot, int waiting, int picked) {}

    /**
     * Everything that is needed to go on after a restart, with cards by name. It contains the packs that nobody has seen,
     * so it must never be sent to a player.
     */
    public record Saved(Settings settings, int round, List<SavedSeat> seats, List<List<String>> unopened) {}

    public record SavedSeat(String name, boolean robot, List<List<String>> packs, List<String> picks) {}

    private static final class Seat {
        Player player;
        /** The first one is the pack the player is looking at. */
        final Deque<List<CardDefinition>> packs = new ArrayDeque<>();
        final List<CardDefinition> picks = new ArrayList<>();
        /** When the player got to see the first pack. */
        Instant since;
        /** How many picks in a row the time has run out for. */
        int missed;

        Seat(Player player) { this.player = player; }
    }

    private final Settings settings;
    private final InstantSource time;
    private final List<Seat> seats;
    /** Which robots follow the {@link DraftPlan}. */
    private final Predicate<String> planned;
    /** What will be opened in the coming rounds, one pack after another. */
    private final Deque<List<CardDefinition>> unopened = new ArrayDeque<>();
    private int round;

    /**
     * @param players in the order of the table, clockwise
     * @param strong  whether the packs have more of the strongest cards
     */
    public Draft(List<Player> players, Cube cube, boolean strong, Settings settings, RandomGenerator random, InstantSource time) { this(players, cube, strong, settings, random, time, robot -> false); }

    /** @param planned which robots follow the {@link DraftPlan}, by name */
    Draft(List<Player> players, Cube cube, boolean strong, Settings settings, RandomGenerator random, InstantSource time, Predicate<String> planned) {
        this.planned = planned;
        if (players.size() < 2 || players.size() > MOST_SEATS) throw new IllegalArgumentException("A draft is for 2 to " + MOST_SEATS + " players");
        if (new HashSet<>(players.stream().map(Player::name).toList()).size() < players.size()) throw new IllegalArgumentException("A player can only have one seat");
        this.settings = settings;
        this.time = time;
        seats = players.stream().map(Seat::new).toList();
        unopened.addAll(cube.packs(players.size() * settings.packs(), settings.packSize(), strong, random));
        openPacks();
        goOn();
    }

    /** Everybody gets the full time for their pick again. */
    public Draft(Saved saved, CardCatalog catalog, InstantSource time) { this(saved, catalog, time, robot -> false); }

    Draft(Saved saved, CardCatalog catalog, InstantSource time, Predicate<String> planned) {
        this.planned = planned;
        settings = saved.settings();
        this.time = time;
        round = saved.round();
        seats = saved.seats().stream().map(former -> {
            Seat seat = new Seat(new Player(former.name(), former.robot()));
            former.packs().forEach(pack -> seat.packs.add(cards(catalog, pack)));
            seat.picks.addAll(cards(catalog, former.picks()));
            seat.since = time.instant();
            return seat;
        }).toList();
        saved.unopened().forEach(pack -> unopened.add(cards(catalog, pack)));
    }

    public Saved saved() {
        return new Saved(settings, round, seats.stream().map(seat -> new SavedSeat(seat.player.name(), seat.player.robot(),
                seat.packs.stream().map(Draft::names).toList(), names(seat.picks))).toList(), unopened.stream().map(Draft::names).toList());
    }

    private static List<CardDefinition> cards(CardCatalog catalog, List<String> names) {
        return names.stream().map(name -> catalog.find(name).orElseThrow(() -> new IllegalArgumentException("Unknown card: " + name))).toList();
    }

    private static List<String> names(List<CardDefinition> cards) { return cards.stream().map(CardDefinition::name).toList(); }

    public Settings settings() { return settings; }

    /** A robot picks for a player who has left. */
    @Override public void leave(String player) {
        seat(player).player = new Player(player, true);
        goOn();
    }

    @Override public List<CardDefinition> picks(String player) { return List.copyOf(seat(player).picks); }

    @Override public boolean isOver() { return unopened.isEmpty() && seats.stream().allMatch(seat -> seat.packs.isEmpty()); }

    /** Takes a card from the pack in front of the player, and passes the rest on. */
    public void pick(String player, String card) {
        Seat seat = seat(player);
        CardDefinition chosen = seat.packs.isEmpty() ? null : seat.packs.peek().stream().filter(other -> other.name().equals(card)).findFirst().orElse(null);
        // It can have been taken for the player because the time was up.
        if (chosen == null) throw new IllegalArgumentException("This card is not in your pack");
        seat.missed = 0;
        take(seat, chosen);
        goOn();
    }

    /** Picks for the players who have no time left. Call it now and then. Returns whether anything has changed. */
    @Override public boolean timePasses() {
        List<Seat> late = seats.stream().filter(seat -> !seat.packs.isEmpty() && left(seat).isZero()).toList();
        for (Seat seat : late) {
            seat.missed++;
            take(seat, DraftRobot.choose(seat.packs.peek(), seat.picks));
        }
        goOn();
        return !late.isEmpty();
    }

    public View view(String player) {
        Seat seat = seat(player);
        int place = seats.indexOf(seat);
        List<Other> others = new ArrayList<>();
        for (int step = 1; step < seats.size(); step++) {
            Seat other = seats.get((place + step) % seats.size());
            others.add(new Other(other.player.name(), other.player.robot(), other.packs.size(), other.picks.size()));
        }
        return new View(round, toRight(), seat.packs.isEmpty() ? List.of() : seat.packs.peek(), List.copyOf(seat.picks),
                seat.packs.isEmpty() ? null : left(seat), seat.packs.isEmpty() ? null : full(seat), hurried(seat), seat.packs.size(), isOver(), others);
    }

    private Seat seat(String player) {
        return seats.stream().filter(seat -> seat.player.name().equals(player)).findFirst().orElseThrow(() -> new IllegalArgumentException("You are not in this draft"));
    }

    private boolean toRight() { return round % 2 == 0; }

    private static boolean hurried(Seat seat) { return seat.missed >= MISSED; }

    private Duration full(Seat seat) {
        Duration full = settings.timeFor(seat.packs.peek().size());
        return hurried(seat) && full.compareTo(HURRIED) > 0 ? HURRIED : full;
    }

    private Duration left(Seat seat) {
        Duration left = full(seat).minus(Duration.between(seat.since, time.instant()));
        return left.isNegative() ? Duration.ZERO : left;
    }

    private void openPacks() {
        round++;
        for (Seat seat : seats) receive(seat, unopened.remove());
    }

    private void receive(Seat seat, List<CardDefinition> pack) {
        if (seat.packs.isEmpty()) seat.since = time.instant();
        seat.packs.add(pack);
    }

    private void take(Seat seat, CardDefinition card) {
        List<CardDefinition> rest = new ArrayList<>(seat.packs.remove());
        rest.remove(card);
        seat.picks.add(card);
        seat.since = time.instant();
        if (rest.isEmpty()) return;
        int place = seats.indexOf(seat);
        receive(seats.get(Math.floorMod(place + (toRight() ? -1 : 1), seats.size())), List.copyOf(rest));
    }

    /** Robots pick at once, the last card of a pack needs no decision, and the next packs are opened when the round is over. */
    private void goOn() {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Seat seat : seats) {
                while (!seat.packs.isEmpty() && (seat.player.robot() || seat.packs.peek().size() == 1)) {
                    take(seat, DraftRobot.choose(seat.packs.peek(), seat.picks, seat.player.robot() && planned.test(seat.player.name())));
                    changed = true;
                }
            }
            if (!unopened.isEmpty() && seats.stream().allMatch(seat -> seat.packs.isEmpty())) {
                openPacks();
                changed = true;
            }
        }
    }
}
