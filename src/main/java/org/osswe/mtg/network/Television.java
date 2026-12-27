package org.osswe.mtg.network;

import jakarta.annotation.PreDestroy;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import org.osswe.mtg.network.GameRoom.Update;
import org.osswe.mtg.network.GameView.CardView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * A channel for a screen in the living room: two robots play each other, one game after the other, with both hands open. Nobody has to log in.
 * Between the games it shows which deck beats which.
 *
 * <p>It makes its own games and has no way to the games in the lobby, so it can never show what a person holds. The game that is shown only goes
 * on while somebody watches. Others can be played without a picture, so that the table has more to tell. Everybody sees the same, and each frame has the whole table, so a screen can begin with any of them.
 */
@Controller
class Television {
    private static final Logger LOG = LoggerFactory.getLogger(Television.class);
    private static final long TICK_MILLIS = 250;
    /** How far the games are ahead of the screens. */
    private static final Duration AHEAD = Duration.ofSeconds(5);
    /** When nobody has asked for this long, the game waits. */
    private static final Duration UNWATCHED = Duration.ofSeconds(30);
    private static final int KEPT = 40;
    /** So that a game in which nothing can be seen does not keep the thread. */
    private static final int MOST_DECISIONS = 200;
    /** The results are also shown during a long game. */
    private static final int TURNS_BETWEEN_RESULTS = 6;
    /** Change it when the robots play differently, so that the table begins again. */
    private static final int ROBOTS = 2;
    /** How long the games without a picture work, and rest, at a time. */
    private static final Duration WORK = Duration.ofMillis(200), REST = Duration.ofMillis(200);
    private static final List<String> NAMES = List.of("Ask", "Embla", "Frode", "Gyda", "Hauk", "Idunn", "Kark", "Liv", "Orm", "Ragna", "Skade", "Tora");

    /** A robot that plays a shared deck with advice. It is counted apart from the same deck without it, so that everybody sees what the advice does. */
    private record Advised(String robot, String deck, DeckAdvice advice) {
        String title() { return robot + ": " + deck; }
    }

    private static final List<Advised> ADVISED = List.of(new Advised("Spellslingerx13", "Grixis Tempo Flying", new GrixisTempoAdvice()));

    /** @param at when it is shown */
    private record Frame(long number, Instant at, String json) {}

    private final boolean on;
    private final Map<String, SharedDeck> decks = new LinkedHashMap<>();
    private final RobotResults results;
    private final CardCatalog catalog = CardCatalog.load();
    private final JsonMapper json;
    private final InstantSource time;
    private final RandomGenerator random;
    private final Deque<Frame> frames = new ArrayDeque<>();
    private volatile Instant asked = Instant.EPOCH;
    private long number;
    private Instant ends = Instant.EPOCH;
    private ScheduledExecutorService worker;
    private ScheduledExecutorService others;

    private RobotGame game;
    private int shownTurn;
    /** The updates of one robot, until the other one has got the same. */
    private final Map<String, Deque<Update>> received = new HashMap<>();
    private RobotGame unseen;

    /** @param more whether to play games without a picture all the time, for the table */
    @Autowired
    Television(@Value("${os-swe.tv.enabled}") boolean on, @Value("${os-swe.tv.more-games}") boolean more, @Value("${os-swe.tv.results-file}") String file, DeckLibrary library, JsonMapper json) {
        this(on, library.sharedDecks(), json, Path.of(file), InstantSource.system(), new SecureRandom());
        if (on && more) startUnseen();
    }

    /** @param file where the results are kept; null to keep nothing */
    Television(boolean on, List<SharedDeck> decks, JsonMapper json, Path file, InstantSource time, RandomGenerator random) {
        decks.stream().filter(deck -> deck.rulesets().contains(Ruleset.SWEDISH)).forEach(deck -> this.decks.put(deck.name(), deck));
        for (Advised advised : ADVISED) {
            SharedDeck deck = this.decks.get(advised.deck());
            if (deck != null) this.decks.put(advised.title(), new SharedDeck(deck.id(), advised.title(), deck.creator(), deck.main(), deck.sideboard(), deck.rulesets()));
        }
        this.on = on && this.decks.size() > 1;
        this.json = json;
        this.time = time;
        this.random = random;
        results = new RobotResults(List.copyOf(this.decks.keySet()), ROBOTS, json, file);
    }

    @GetMapping("/tv")
    String page() { return "forward:/tv.html"; }

    /**
     * What to show next.
     *
     * @param after the number of the last frame the screen has; without it, it gets the one that is shown now and those that follow
     */
    @GetMapping(path = "/api/tv", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    ResponseEntity<String> frames(@RequestParam(required = false) Long after) {
        if (!on) return ResponseEntity.notFound().build();
        Instant now = time.instant();
        asked = now;
        synchronized (frames) {
            startWorker();
            long shown = frames.stream().filter(frame -> !frame.at().isAfter(now)).mapToLong(Frame::number).max().orElse(0);
            // A number from before a restart of the server is too high.
            long from = after == null || after < shown - 10 || after > number ? shown - 1 : after;
            return ResponseEntity.ok(frames.stream().filter(frame -> frame.number() > from).map(Frame::json).collect(Collectors.joining(",", "{\"frames\":[", "]}")));
        }
    }

    private void startWorker() {
        if (worker != null) return;
        worker = threadFor("television");
        worker.scheduleWithFixedDelay(this::play, 0, TICK_MILLIS, TimeUnit.MILLISECONDS);
    }

    private static ScheduledExecutorService threadFor(String name) {
        return Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name(name).factory());
    }

    private void startUnseen() {
        others = threadFor("television-unseen");
        others.scheduleWithFixedDelay(this::playUnseen, REST.toMillis(), REST.toMillis(), TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() {
        synchronized (frames) { if (worker != null) worker.shutdown(); }
        if (others != null) others.shutdown();
    }

    /** Plays until there is enough to show. */
    synchronized void play() {
        try {
            Instant now = time.instant();
            if (asked.plus(UNWATCHED).isBefore(now)) return;
            if (ends.isBefore(now)) ends = now;
            for (int decisions = 0; decisions < MOST_DECISIONS && ends.isBefore(now.plus(AHEAD)); decisions++) {
                if (game == null) begin();
                else game.decide();
                if (game.isOver()) {
                    count(game);
                    game = null;
                    showResults();
                }
            }
        } catch (RuntimeException failure) {
            LOG.error("The game on the television could not go on", failure);
            game = null;
        }
    }

    /** Goes on for a moment with a game that nobody sees. Only its own thread comes here. */
    void playUnseen() {
        try {
            for (long end = System.nanoTime() + WORK.toNanos(); System.nanoTime() < end;) {
                if (unseen == null) {
                    unseen = newGame((robot, update) -> { });
                    unseen.begin();
                }
                unseen.decide();
                if (unseen.isOver()) {
                    count(unseen);
                    unseen = null;
                }
            }
        } catch (RuntimeException failure) {
            LOG.error("A game between robots could not go on", failure);
            unseen = null;
        }
    }

    RobotResults.Table results() { return results.table(); }

    private void count(RobotGame over) {
        if (over.hasFailed()) return;
        List<String> met = over.robots().stream().map(robot -> over.deckOf(robot).name()).toList();
        results.add(met.getFirst(), met.getLast(), over.winner().map(SharedDeck::name).orElse(null));
    }

    private RobotGame newGame(BiConsumer<String, Update> publish) {
        java.util.Random shuffler = java.util.Random.from(random);
        List<String> met = results.nextPair(shuffler), names = new ArrayList<>(NAMES);
        Collections.shuffle(names, shuffler);
        return new RobotGame(pilotOf(met.getFirst(), names.getFirst()), pilotOf(met.getLast(), names.getLast()), catalog, time, random, publish);
    }

    private RobotGame.Pilot pilotOf(String title, String name) {
        return ADVISED.stream().filter(advised -> advised.title().equals(title)).findFirst()
                .map(advised -> new RobotGame.Pilot(Robots.NAME + advised.robot(), decks.get(title), advised.advice()))
                .orElseGet(() -> new RobotGame.Pilot(Robots.NAME + name, decks.get(title), DeckAdvice.NONE));
    }

    private void begin() {
        received.clear();
        shownTurn = 0;
        game = newGame(this::received);
        game.begin();
    }

    private void received(String robot, Update update) {
        received.computeIfAbsent(robot, any -> new ArrayDeque<>()).add(update);
        if (game.robots().stream().allMatch(name -> received.containsKey(name) && !received.get(name).isEmpty())) {
            List<Update> same = game.robots().stream().map(name -> received.get(name).remove()).toList();
            show(same.getFirst(), same.getLast());
        }
    }

    private void show(Update own, Update other) {
        GameView view = own.view();
        long millis = millisFor(own.events(), view);
        if (millis == 0) return;
        if (view.turn() / TURNS_BETWEEN_RESULTS > shownTurn / TURNS_BETWEEN_RESULTS && view.phase() == GameView.Phase.PLAYING) showResults();
        shownTurn = view.turn();
        ObjectNode frame = json.createObjectNode();
        ObjectNode table = json.valueToTree(view);
        // The rest of the view is about what a player can do.
        table.remove(List.of("you", "hand", "decision", "automation", "clock", "match"));
        frame.set("view", table);
        frame.set("hands", json.valueToTree(List.<List<CardView>>of(own.view().hand(), other.view().hand())));
        frame.set("decks", json.valueToTree(game.robots().stream().map(robot -> game.deckOf(robot).name()).toList()));
        frame.set("events", json.valueToTree(own.events()));
        add(frame, millis);
    }

    private void showResults() {
        ObjectNode frame = json.createObjectNode();
        frame.set("results", json.valueToTree(results.table()));
        add(frame, 15_000);
    }

    private void add(ObjectNode frame, long millis) {
        frame.put("number", ++number).put("millis", millis);
        synchronized (frames) {
            frames.add(new Frame(number, ends, json.writeValueAsString(frame)));
            if (frames.size() > KEPT) frames.remove();
        }
        ends = ends.plusMillis(millis);
    }

    /** How long people need to see what has happened. 0 if there is nothing to see, since the next frame has the whole table too. */
    private long millisFor(List<EventView> events, GameView view) {
        if (view.phase() == GameView.Phase.FINISHED) return 10_000;
        long most = view.turn() != shownTurn ? 2_000 : 0;
        for (EventView event : events) {
            most = Math.max(most, switch (event.type()) {
                case "SPELL_CAST" -> 6_500;
                case "ATTACKER_DECLARED", "SPELL_COUNTERED", "MANA_REPEATED" -> 5_500;
                case "ABILITY_ACTIVATED", "BLOCKER_DECLARED", "HAND_KEPT", "MULLIGAN_DECLARED", "LIFE_CHANGED" -> 4_500;
                case "DAMAGE_DEALT", "LAND_PLAYED" -> 3_500;
                case "CARD_MOVED" -> 2_500;
                default -> 0;
            });
        }
        return most;
    }
}
