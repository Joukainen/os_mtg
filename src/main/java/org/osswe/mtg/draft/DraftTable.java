package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.engine.GameRuleViolation;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * A draft from beginning to end: the players sit down, draft, build decks, and play some rounds. It says which matches can
 * start, and must be told how they end. Not safe for several threads.
 *
 * <p>There are always {@value Draft#MOST_SEATS} packs around the table, so that a pack is as small when it comes back in a draft for two as
 * in a full one. Ghosts draft where nobody plays: they only take cards, and are gone when the draft is over. Two players can also
 * draft open cards without packs and ghosts; see {@link GridDraft}.
 *
 * <p>The times, the number of rounds and the points are choices for this server.
 */
public final class DraftTable {
    public enum Phase { OPEN, DRAFTING, BUILDING, PLAYING, OVER }

    /** How long the players may build their decks. An unfinished deck is then completed for them. */
    public static final Duration BUILDING = Duration.ofMinutes(10);
    /** How long a match waits for both players to say that they are ready. */
    public static final Duration BREAK = Duration.ofMinutes(1);
    /** No account can have a name with a space. */
    private static final String GHOST = "Ghost ";

    /**
     * @param seats     how many draft and then play. Robots take the seats that are empty when the draft starts, and ghosts the places
     *                  that are left at the table
     * @param withPower whether the nine power cards are in the cube
     * @param strong    whether the packs have more of the strongest cards
     * @param bestOf    how many games each match can have: 1 or 3
     * @param cube      what somebody has made; null for all cards
     * @param grid      whether two players choose rows and columns of open cards, instead of cards from packs
     */
    public record Options(int seats, boolean withPower, boolean strong, int bestOf, OwnCube cube, boolean grid) {
        public Options {
            if (grid && seats != 2) throw new IllegalArgumentException("A grid is for two players");
            if (seats < 2 || seats > Draft.MOST_SEATS) throw new IllegalArgumentException("A draft has 2 to " + Draft.MOST_SEATS + " seats");
        }

        public Options(int seats, boolean withPower, boolean strong, int bestOf) { this(seats, withPower, strong, bestOf, null, false); }

        /** A draft of a cube that somebody has made. The one who made it has decided how strong it is. */
        public Options(int seats, int bestOf, OwnCube cube) { this(seats, cube.cards().stream().anyMatch(Cube.POWER::contains), false, bestOf, cube, false); }

        /** The same for two players with open cards. */
        public Options asGrid() { return new Options(seats, withPower, strong, bestOf, cube, true); }
    }

    /** @param cards by name */
    public record OwnCube(String name, List<String> cards) {
        public OwnCube { cards = List.copyOf(cards); }
    }

    /**
     * @param two     null if the first one has no opponent and wins the round
     * @param started whether the match has begun
     * @param winner  null for a draw, and until it is over
     * @param score   how many games each of them won; null until it is over
     */
    public record Match(String one, String two, boolean started, boolean over, String winner, Score score) {
        boolean has(String player) { return player.equals(one) || player.equals(two); }

        /** Null if there is none. */
        public String opponentOf(String player) { return player.equals(one) ? two : one; }
    }

    /** The games of a match that is over, for the two players in the same order as in the match. */
    public record Score(int one, int two, int drawn) {}

    /**
     * What is known about a player who drafts. It has their deck, so only parts of it may be sent to the others.
     *
     * @param deck  what they have in their deck so far, by name
     * @param ready whether the deck is finished, and during the rounds whether they are ready for the next match
     * @param left  whether they have left the table
     * @param robot whether it took an empty seat. A robot builds a deck and plays like the others, but nobody waits for it
     */
    public record Entrant(String player, Map<String, Integer> deck, boolean ready, boolean left, boolean robot) {
        private Entrant with(Map<String, Integer> deck, boolean ready) { return new Entrant(player, deck, ready, left, robot); }

        private boolean needsNoTime() { return ready || left || robot; }
    }

    /**
     * The three shares are the official tiebreakers, in this order, see {@link Tiebreakers}. They are between 0 and 1.
     *
     * @param place from 1; players share it if they have the same points and the same tiebreakers
     */
    public record Standing(int place, String player, int points, int wins, int draws, int losses, double opponentsMatches, double games, double opponentsGames) {}

    /**
     * What a player took themselves. A pick that the server made because the time was up is not here.
     *
     * @param pack  from 1; in a grid the number of the grid, and there is one of these for each card in the row or column
     * @param cards what they could choose from
     */
    public record Choice(int pack, List<String> cards, String taken) {}

    /** @param allowed whether the robots may learn from this player's draft. Nothing is kept after the draft without it */
    public record Learning(boolean allowed, List<Choice> choices) {
        private static final Learning NOTHING = new Learning(false, List.of());

        private Learning with(Choice choice) {
            List<Choice> more = new ArrayList<>(choices);
            more.add(choice);
            return new Learning(allowed, List.copyOf(more));
        }
    }

    /**
     * Everything that is needed to go on after a restart. It must never be sent to a player.
     *
     * @param draft    null if it is a grid
     * @param learning by player
     * @param grid     null if it is not a grid
     */
    public record Saved(UUID id, Options options, Phase phase, Draft.Saved draft, List<Entrant> entrants, List<List<Match>> rounds, Map<String, Learning> learning,
                        GridDraft.Saved grid) {}

    private final UUID id;
    private final Options options;
    private final Draft.Settings settings;
    private final CardCatalog catalog;
    private final RandomGenerator random;
    private final InstantSource time;
    /** The robots that belong to somebody. */
    @FunctionalInterface
    public interface Owners {
        boolean owns(String player, String robot);

        /** Whether this robot follows the {@link DraftPlan}. */
        default boolean isPlanned(String robot) { return false; }
    }

    private final Owners owns;
    private Phase phase = Phase.OPEN;
    /** Those who sit at the table, in its order. The first one opened it. */
    private final List<Entrant> entrants = new ArrayList<>();
    /** Null until the draft starts. It is kept afterwards, because it knows what everybody has drafted. */
    private Draft draft;
    /** The same for two players with open cards. One of them is always null. */
    private GridDraft grid;
    private final List<List<Match>> rounds = new ArrayList<>();
    private final Map<String, Learning> learning = new HashMap<>();
    /** When the time for the decks, or for the break before the matches of this round, began. */
    private Instant since;
    private long revision;

    public DraftTable(CardCatalog catalog, Options options, Draft.Settings settings, String host, RandomGenerator random, InstantSource time) {
        this(catalog, options, settings, host, random, time, (player, robot) -> false);
    }

    public DraftTable(CardCatalog catalog, Options options, Draft.Settings settings, String host, RandomGenerator random, InstantSource time, Owners owns) {
        this(UUID.randomUUID(), options, settings, catalog, random, time, owns);
        int needed = options.grid() ? GridDraft.GRIDS * GridDraft.CARDS : Draft.MOST_SEATS * settings.packs() * settings.packSize();
        if (options.cube() != null && options.cube().cards().size() < needed) {
            throw new GameRuleViolation("This cube has " + options.cube().cards().size() + " cards. A draft needs " + needed);
        }
        cube();
        sit(host);
    }

    private DraftTable(UUID id, Options options, Draft.Settings settings, CardCatalog catalog, RandomGenerator random, InstantSource time, Owners owns) {
        this.id = id;
        this.owns = owns;
        this.options = options;
        this.settings = settings;
        this.catalog = catalog;
        this.random = random;
        this.time = time;
        since = time.instant();
    }

    /**
     * Goes on after a restart. Everybody gets the full time again.
     *
     * @param isPlayed whether these two have a match that is not over. A match that is gone is played again
     */
    public DraftTable(CardCatalog catalog, Saved saved, java.util.function.Predicate<Match> isPlayed, RandomGenerator random, InstantSource time) {
        this(catalog, saved, isPlayed, random, time, (player, robot) -> false);
    }

    public DraftTable(CardCatalog catalog, Saved saved, java.util.function.Predicate<Match> isPlayed, RandomGenerator random, InstantSource time, Owners owns) {
        this(saved.id(), saved.options(), saved.grid() == null ? saved.draft().settings() : saved.grid().settings(), catalog, random, time, owns);
        phase = saved.phase();
        if (saved.grid() == null) draft = new Draft(saved.draft(), catalog, time, owns::isPlanned);
        else grid = new GridDraft(saved.grid(), catalog, time, owns::isPlanned);
        entrants.addAll(saved.entrants());
        learning.putAll(saved.learning());
        for (List<Match> round : saved.rounds()) {
            rounds.add(new ArrayList<>(round.stream().map(match -> match.over() ? match
                    : new Match(match.one(), match.two(), isPlayed.test(match), false, null, null)).toList()));
        }
    }

    private Cube cube() { return options.cube() == null ? Cube.ofAll(catalog, options.withPower()) : Cube.chosen(catalog, options.cube().cards()); }

    /** Only after the draft has started. */
    public Saved saved() { return new Saved(id, options, phase, draft == null ? null : draft.saved(), List.copyOf(entrants), rounds.stream().map(List::copyOf).toList(), Map.copyOf(learning),
            grid == null ? null : grid.saved()); }

    public UUID id() { return id; }
    public Options options() { return options; }
    public Draft.Settings settings() { return settings; }
    public Phase phase() { return phase; }
    /** Increases with every change. */
    public long revision() { return revision; }
    public List<Entrant> entrants() { return List.copyOf(entrants); }
    /** The people who have not left. */
    public List<String> players() { return entrants.stream().filter(entrant -> !entrant.left() && !entrant.robot()).map(Entrant::player).toList(); }
    public List<String> robots() { return entrants.stream().filter(Entrant::robot).map(Entrant::player).toList(); }
    /** Whether this name in the draft only takes cards, and does not play. */
    public boolean isGhost(String name) { return entrants.stream().noneMatch(entrant -> entrant.player().equals(name)); }
    public String host() { return entrants.stream().filter(entrant -> !entrant.robot()).findFirst().orElseThrow().player(); }
    public List<Match> currentRound() { return rounds.isEmpty() ? List.of() : List.copyOf(rounds.getLast()); }
    public int round() { return rounds.size(); }
    /** Two players meet once. Otherwise there are three rounds, which is enough to find one winner among 8. */
    public int roundsToPlay() { return entrants.size() == 2 ? 1 : 3; }

    private CardDraft cards() { return grid == null ? draft : grid; }

    /** What both players may see of a grid. */
    public GridDraft.View gridView() { return grid.view(); }

    /** What the player took from a grid the last times, the newest first. */
    public List<List<CardDefinition>> recent(String player, int times) { return grid.recent(player, times); }

    /** What the player has taken. */
    public List<CardDefinition> picks(String player) { return cards().picks(player); }

    /** What this player may see of the draft itself, if it is not a grid. */
    public Draft.View draftView(String player) { return draft.view(player); }

    public Entrant entrant(String player) {
        return entrants.stream().filter(entrant -> entrant.player().equals(player)).findFirst().orElseThrow(() -> new GameRuleViolation("You are not at this table"));
    }

    public Learning learning(String player) { return learning.getOrDefault(player, Learning.NOTHING); }

    /** The player can change their mind until the draft is over. */
    public void allowLearning(String player, boolean allowed) {
        if (phase == Phase.OVER) throw new GameRuleViolation("This draft is over");
        requireSeat(player);
        learning.put(player, new Learning(allowed, learning(player).choices()));
        revision++;
    }

    /** The time for the decks or before the matches; zero when it is up. */
    public Duration left() {
        Duration left = (phase == Phase.BUILDING ? BUILDING : BREAK).minus(Duration.between(since, time.instant()));
        return left.isNegative() ? Duration.ZERO : left;
    }

    public void sit(String player) {
        require(Phase.OPEN, "This draft has already started");
        if (entrants.size() == options.seats()) throw new GameRuleViolation("This table is full");
        entrants.add(new Entrant(player, Map.of(), false, false, false));
        revision++;
    }

    /** @param robotNames for the empty seats; more than enough, and none of them the name of a player */
    public void start(String player, List<String> robotNames) {
        require(Phase.OPEN, "This draft has already started");
        if (!player.equals(host())) throw new GameRuleViolation(host() + " starts this draft");
        // Friends must not be able to choose who sits next to them.
        Collections.shuffle(entrants, java.util.Random.from(random));
        List<Draft.Player> seats = new ArrayList<>(entrants.stream().map(entrant -> new Draft.Player(entrant.player(), false)).toList());
        int robots = options.seats() - seats.size(), ghosts = options.grid() ? 0 : Draft.MOST_SEATS - options.seats();
        // The robots are spread between the players, and the ghosts between all of them.
        for (int robot = 1; robot <= robots; robot++) {
            int place = spread(robot, robots, options.seats());
            seats.add(place, new Draft.Player(robotNames.get(robot - 1), true));
            entrants.add(place, new Entrant(robotNames.get(robot - 1), Map.of(), false, false, true));
        }
        for (int ghost = 1; ghost <= ghosts; ghost++) seats.add(spread(ghost, ghosts, Draft.MOST_SEATS), new Draft.Player(GHOST + ghost, true));
        if (options.grid()) grid = new GridDraft(seats, cube(), options.strong(), settings, random, time, owns::isPlanned);
        else draft = new Draft(seats, cube(), options.strong(), settings, random, time, owns::isPlanned);
        phase = Phase.DRAFTING;
        revision++;
    }

    /** Where number {@code one} of {@code many} sits, counted from 1, when they are put between the others at a table of this size. */
    private static int spread(int one, int many, int size) { return (one * size - 1) / many; }

    public void pick(String player, String card) {
        require(Phase.DRAFTING, "The draft is over");
        requireSeat(player);
        if (draft == null) throw new GameRuleViolation("Choose a row or a column");
        Draft.View seen = draft.view(player);
        try {
            draft.pick(player, card);
        } catch (IllegalArgumentException late) {
            throw new GameRuleViolation(late.getMessage());
        }
        learning.put(player, learning(player).with(new Choice(seen.round(), seen.pack().stream().map(CardDefinition::name).toList(), card)));
        revision++;
        goOn();
    }

    /**
     * @param number the grid that the player looked at
     * @param line   0 to 2 is a row from the top, and 3 to 5 a column from the left
     */
    public void takeLine(String player, int number, int line) {
        require(Phase.DRAFTING, "The draft is over");
        requireSeat(player);
        if (grid == null) throw new GameRuleViolation("Choose a card");
        List<String> seen = grid.view().cards().stream().filter(java.util.Objects::nonNull).map(CardDefinition::name).toList();
        try {
            grid.take(player, number, line);
        } catch (IllegalArgumentException late) {
            throw new GameRuleViolation(late.getMessage());
        }
        for (CardDefinition card : grid.view().last().cards()) learning.put(player, learning(player).with(new Choice(number, seen, card.name())));
        revision++;
        goOn();
    }

    /**
     * Keeps the player's deck. It can be changed until everybody is ready.
     *
     * @param ready false for a deck that is not finished, which can break the rules for its size
     */
    public void build(String player, Map<String, Integer> deck, boolean ready) {
        require(Phase.BUILDING, "You cannot change your deck now");
        requireSeat(player);
        if (ready) DeckList.limited(catalog, drafted(player), deck);
        else requireDrafted(player, deck);
        replace(entrant(player).with(Map.copyOf(deck), ready));
        goOn();
    }

    private void requireDrafted(String player, Map<String, Integer> deck) {
        Map<String, Integer> left = new HashMap<>();
        for (CardDefinition card : drafted(player)) left.merge(card.name(), 1, Integer::sum);
        deck.forEach((name, copies) -> {
            boolean land = Cube.BASIC_LANDS.contains(name);
            if (copies < 1 || copies > (land ? 100 : left.getOrDefault(name, 0))) throw new IllegalArgumentException("You have not drafted that many " + name);
        });
    }

    /** The player does not need more of the break before their match. */
    public void ready(String player) {
        require(Phase.PLAYING, "There is no match now");
        requireSeat(player);
        if (!isWaitingToPlay(player)) throw new GameRuleViolation("There is no match to be ready for");
        replace(entrant(player).with(entrant(player).deck(), true));
    }

    private boolean isWaitingToPlay(String player) { return currentRound().stream().anyMatch(match -> match.has(player) && !match.started() && !match.over()); }

    /** Whether the player has a match that has started and is not over. */
    public boolean isPlaying(String player) { return currentRound().stream().anyMatch(match -> match.has(player) && match.started() && !match.over()); }

    /** A robot goes on drafting for a player who leaves, and the opponent wins a match that has not started. */
    public void leave(String player) {
        requireSeat(player);
        if (isPlaying(player)) throw new GameRuleViolation("Finish your match, or concede it, before you leave the draft");
        if (phase == Phase.OPEN) {
            entrants.remove(entrant(player));
            learning.remove(player);
            revision++;
            return;
        }
        replace(new Entrant(player, entrant(player).deck(), false, true, false));
        if (phase == Phase.DRAFTING) cards().leave(player);
        if (phase == Phase.PLAYING) {
            List<Match> round = rounds.getLast();
            round.replaceAll(match -> match.has(player) && !match.over() ? withoutPlaying(match, match.opponentOf(player)) : match);
        }
        goOn();
    }

    /** What the player plays with, once the decks are finished. */
    public DeckList deck(String player) { return DeckList.limited(catalog, drafted(player), entrant(player).deck()); }

    private List<CardDefinition> drafted(String player) { return picks(player); }

    /** The matches that shall start now. Tell with {@link #started} when they have. */
    public List<Match> matchesToStart() {
        if (phase != Phase.PLAYING) return List.of();
        return currentRound().stream().filter(match -> !match.started() && !match.over()
                && (left().isZero() || entrant(match.one()).needsNoTime() && entrant(match.two()).needsNoTime())).toList();
    }

    public void started(Match started) {
        rounds.getLast().replaceAll(match -> match.equals(started) ? new Match(match.one(), match.two(), true, false, null, null) : match);
        // If the match must be played again after a restart, both are asked again.
        entrants.replaceAll(entrant -> started.has(entrant.player()) ? entrant.with(entrant.deck(), false) : entrant);
        revision++;
    }

    /** A win without a game counts as if all the games that were needed had been won. */
    private Match withoutPlaying(Match match, String winner) {
        int needed = options.bestOf() / 2 + 1;
        return new Match(match.one(), match.two(), false, true, winner, new Score(winner.equals(match.one()) ? needed : 0, winner.equals(match.two()) ? needed : 0, 0));
    }

    /**
     * @param winner null for a draw
     * @param score  what was played. The winner of a match that somebody gave up gets the games that were left to win it
     */
    public void ended(Match ended, String winner, Score score) {
        int needed = options.bestOf() / 2 + 1;
        Score full = new Score(ended.one().equals(winner) ? needed : score.one(), winner != null && winner.equals(ended.two()) ? needed : score.two(), score.drawn());
        rounds.getLast().replaceAll(match -> match.equals(ended) ? new Match(match.one(), match.two(), true, true, winner, full) : match);
        revision++;
        goOn();
    }

    /**
     * Goes on when the time is up. Call it often.
     *
     * @param absent whether a player has been without a connection for so long that those who have a deck need not wait for theirs
     */
    public void timePasses(java.util.function.Predicate<String> absent) {
        if (phase == Phase.DRAFTING && cards().timePasses()) revision++;
        if (phase == Phase.BUILDING && entrants.stream().anyMatch(Entrant::ready)
                && entrants.stream().allMatch(entrant -> entrant.needsNoTime() || absent.test(entrant.player()))) beginRounds();
        goOn();
    }

    private void goOn() {
        if (phase == Phase.DRAFTING && cards().isOver()) {
            begin(Phase.BUILDING);
        }
        if (phase == Phase.BUILDING && (left().isZero() || entrants.stream().allMatch(Entrant::needsNoTime))) {
            beginRounds();
        }
        while (phase == Phase.PLAYING && currentRound().stream().allMatch(Match::over)) nextRound();
    }

    private void beginRounds() {
        entrants.replaceAll(entrant -> entrant.with(entrant.ready() ? entrant.deck() : completed(entrant), false));
        begin(Phase.PLAYING);
        nextRound();
    }

    private Map<String, Integer> completed(Entrant entrant) {
        return Map.copyOf(entrant.robot() ? DraftRobot.complete(catalog, drafted(entrant.player()), entrant.deck(), owns.isPlanned(entrant.player()) ? DraftRobot.Style.PLAN : options.grid() ? DraftRobot.Style.LEARNED : DraftRobot.Style.PLAIN)
                : DraftRobot.finish(catalog, drafted(entrant.player()), entrant.deck()));
    }

    private void nextRound() {
        List<String> players = entrants.stream().filter(entrant -> !entrant.left()).map(Entrant::player).toList();
        // Robots do not go on by themselves.
        if (players.size() < 2 || players().isEmpty() || rounds.size() == roundsToPlay()) {
            begin(Phase.OVER);
            return;
        }
        Map<String, Integer> points = new HashMap<>();
        standings().forEach(standing -> points.put(standing.player(), standing.points()));
        Map<String, Set<String>> met = new HashMap<>();
        for (String player : players) {
            met.put(player, new HashSet<>());
            rounds.forEach(round -> round.stream().filter(match -> match.has(player)).forEach(match -> met.get(player).add(match.opponentOf(player))));
        }
        List<Pairings.Pair> pairs = new ArrayList<>();
        List<String> left = new ArrayList<>(players);
        // Those who have a robot of their own want to play it, so that comes first.
        if (rounds.isEmpty()) for (String player : players()) {
            left.stream().filter(robot -> robots().contains(robot) && owns.owns(player, robot)).findFirst().ifPresent(robot -> {
                pairs.add(new Pairings.Pair(player, robot));
                left.removeAll(List.of(player, robot));
            });
        }
        pairs.addAll(Pairings.next(left, points, met));
        rounds.add(new ArrayList<>(pairs.stream()
                .map(pair -> new Match(pair.one(), pair.two(), false, false, null, null)).map(match -> match.two() == null ? withoutPlaying(match, match.one()) : match).toList()));
        entrants.replaceAll(entrant -> entrant.with(entrant.deck(), false));
        begin(Phase.PLAYING);
    }

    private void begin(Phase next) {
        phase = next;
        since = time.instant();
        revision++;
    }

    /** The best first. A match that is not over does not count yet. */
    public List<Standing> standings() {
        return Tiebreakers.standings(entrants.stream().map(Entrant::player).toList(), rounds.stream().flatMap(List::stream).filter(Match::over).toList());
    }

    private void replace(Entrant changed) {
        entrants.replaceAll(entrant -> entrant.player().equals(changed.player()) ? changed : entrant);
        revision++;
    }

    private void require(Phase needed, String problem) {
        if (phase != needed) throw new GameRuleViolation(problem);
    }

    private void requireSeat(String player) {
        if (entrant(player).left()) throw new GameRuleViolation("You have left this draft");
    }
}
