package org.osswe.mtg.network;

import jakarta.annotation.PreDestroy;
import org.osswe.mtg.deck.DeckLibrary;
import org.osswe.mtg.network.GameView.MatchView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

/**
 * Opponents for somebody who has nobody to play against. A robot is in the list of players like everybody else, takes every challenge,
 * and plays one of the shared decks. It sends the same commands as a client and is told the same as one.
 *
 * <p>The robots at the draft tables play here too, with the decks they have drafted. Two of them play each other without pauses.
 *
 * <p>The names have a space, which no account can have, so a robot can never be mistaken for a player or the other way round.
 */
@Component
class Robots {
    private static final Logger LOG = LoggerFactory.getLogger(Robots.class);
    static final String NAME = "Robot ";
    /** Whoever drafts open cards alone meets this one. With more than one at the same time, the others get a number behind the name. */
    static final String GRID = NAME + "Thegridprotector";
    private static final long TICK_MILLIS = 300;
    /** How long the opponent has to see what the robot did, before it does something more. */
    static final Duration PAUSE = Duration.ofMillis(1_200);
    private static final int GIVES_UP = 30;
    /** How long robots that play each other may keep the others waiting at a time. */
    private static final Duration SHARE = Duration.ofMillis(100);
    /** Then a game between two robots is over. */
    private static final int LAST_TURN = 100;

    /** What one robot is in the middle of. */
    private static final class Seat {
        private UUID game;
        private long revision = -1;
        private int turn;
        /** What it has done this turn. */
        private final List<PlayerDecision> done = new ArrayList<>();
        private final List<PlayerDecision> refused = new ArrayList<>();
        private Instant next = Instant.EPOCH;
        /** What it plays by; null until it is known. */
        private DeckAdvice advice;
        /** How many decks it has chosen. */
        private int chosen;
        /** The last game it has seen the end of. */
        private UUID over;
    }

    private final GameLobby lobby;
    private final GameCommandDispatcher dispatcher;
    private final BiConsumer<String, ServerMessage> push;
    private final List<DeckLibrary.SharedDeck> decks;
    private final JsonMapper json;
    private final InstantSource time;
    private final RobotSchool school;
    private final RandomGenerator random;
    private final Map<String, Seat> seats = new HashMap<>();
    /** By name. The other robots play any shared deck without advice. */
    private final Map<String, OwnRobot> own = new HashMap<>();
    /** The same for the robots at the draft tables, which come and go. */
    private final Map<String, Seat> drafters = new HashMap<>();
    private ScheduledExecutorService worker;

    @Autowired
    Robots(@Value("${os-swe.robots}") int count, @Value("${os-swe.proxy13-deck}") String proxy13, GameLobby lobby, GameCommandDispatcher dispatcher, PlayerConnections connections, DeckLibrary library, JsonMapper json, RobotSchool school) {
        this(count, lobby, dispatcher, connections::sendToPlayer, library.sharedDecks(), json, InstantSource.system(), new SecureRandom(), school);
        if (!proxy13.isBlank()) add(OwnRobot.proxy13(Path.of(proxy13), decks));
    }

    Robots(int count, GameLobby lobby, GameCommandDispatcher dispatcher, BiConsumer<String, ServerMessage> push, List<DeckLibrary.SharedDeck> decks,
           JsonMapper json, InstantSource time, RandomGenerator random, RobotSchool school) {
        this.school = school;
        this.lobby = lobby;
        this.dispatcher = dispatcher;
        this.push = push;
        this.decks = decks;
        this.json = json;
        this.time = time;
        this.random = random;
        IntStream.rangeClosed(1, count).forEach(number -> seats.put(NAME + number, new Seat()));
    }

    void add(OwnRobot robot) {
        own.put(robot.name(), robot);
        seats.put(robot.name(), new Seat());
        school.enrol(robot);
        lobby.addOwner(robot.name(), robot.owner(), robot.avatar(), () -> school.draftsByPlan(robot.name()));
    }

    /** They have a thread of their own, so that nobody waits for a robot that thinks. */
    @EventListener(ApplicationReadyEvent.class)
    void start() {
        enter();
        worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("robots").factory());
        worker.scheduleWithFixedDelay(this::act, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() { if (worker != null) worker.shutdown(); }

    /** Games from before a restart go on. */
    void enter() {
        for (String robot : seats.keySet()) {
            lobby.addRobot(robot);
            dispatcher.connectionChanged(robot, () -> true, push);
        }
    }

    void act() {
        List<String> playing = lobby.robotsAtDrafts();
        seats.forEach((robot, seat) -> {
            if (!playing.contains(robot)) tryToAct(robot, seat);
        });
        List<String> quick = playing.stream().filter(this::isAmongRobots).toList();
        drafters.keySet().retainAll(playing);
        for (String robot : playing) if (!quick.contains(robot)) tryToAct(robot, drafters.computeIfAbsent(robot, this::drafter));
        long end = System.nanoTime() + SHARE.toNanos();
        while (!quick.isEmpty() && System.nanoTime() < end) {
            for (String robot : quick) tryToAct(robot, drafters.computeIfAbsent(robot, this::drafter));
            quick = quick.stream().filter(this::isAmongRobots).toList();
        }
    }

    /** Nobody has given advice for a deck that is made at the table, but what a robot has been taught still counts. */
    private Seat drafter(String robot) {
        Seat seat = new Seat();
        seat.advice = own.containsKey(robot) ? school.taught(robot, null, DeckAdvice.NONE) : DeckAdvice.NONE;
        return seat;
    }

    private boolean isAmongRobots(String robot) {
        return lobby.roomOf(robot).filter(room -> !room.isOver() && room.players().stream().allMatch(GameLobby::isRobot)).isPresent();
    }

    private void tryToAct(String robot, Seat seat) {
        try {
            act(robot, seat);
        } catch (RuntimeException failure) {
            LOG.error("{} could not go on", robot, failure);
            seat.next = time.instant().plusSeconds(10);
        }
    }

    private void pause(String robot, Seat seat) {
        if (isAmongRobots(robot)) return;
        Habit.Way pace = seat.advice == null ? Habit.Way.USUAL : seat.advice.way(Habit.PACE);
        seat.next = time.instant().plus(pace == Habit.Way.MORE ? PAUSE.dividedBy(3) : pace == Habit.Way.LESS ? PAUSE.multipliedBy(2) : PAUSE);
    }

    private void act(String robot, Seat seat) {
        if (time.instant().isBefore(seat.next) || school.waits(robot)) return;
        Optional<Terms> agreed = lobby.deckWanted(robot);
        if (agreed.isPresent()) {
            chooseDeck(robot, agreed.get(), seat);
            return;
        }
        lobby.roomOf(robot).filter(game -> game.isFinished() && !game.gameId().equals(seat.over)).ifPresent(game -> {
            seat.over = game.gameId();
            if (school.isLesson(robot, game.players())) school.finished(robot, game.view(robot));
        });
        GameRoom room = lobby.roomOf(robot).filter(game -> !game.isOver()).orElse(null);
        if (room == null) lobby.challengerOf(robot).ifPresent(challenger -> send(robot, "ACCEPT_CHALLENGE", null, null, Map.of("player", challenger)));
        else if (room.isFinished()) sideboard(robot, room, seat);
        else if (room.waitsFor(robot)) decide(robot, room, seat);
        // Its owner can take the time they need to teach it, as long as they are there.
        else if (room.canClaimWin(robot) && !(school.isLesson(robot, room.players()) && room.view(robot).clock().opponentConnected())) send(robot, "CLAIM_WIN", room.gameId(), null, null);
    }

    private void chooseDeck(String robot, Terms terms, Seat seat) {
        if (own.containsKey(robot)) {
            List<OwnRobot.Known> known = own.get(robot).decks().stream().filter(one -> one.deck().rulesets().contains(terms.ruleset())).toList();
            if (!known.isEmpty()) {
                Optional<OwnRobot.Known> wanted = school.deckOf(robot).filter(one -> one.deck().rulesets().contains(terms.ruleset()));
                OwnRobot.Known next = wanted.isPresent() ? wanted.get() : known.get(seat.chosen++ % known.size());
                seat.advice = school.taught(robot, next.deck().name(), next.advice());
                choose(robot, next.deck());
                return;
            }
        }
        seat.advice = DeckAdvice.NONE;
        List<DeckLibrary.SharedDeck> fitting = new ArrayList<>(decks.stream().filter(deck -> deck.rulesets().contains(terms.ruleset())).toList());
        if (fitting.isEmpty()) {
            send(robot, "LEAVE_MATCH", null, null, null);
            return;
        }
        Collections.shuffle(fitting, java.util.Random.from(random));
        choose(robot, fitting.getFirst());
    }

    private void choose(String robot, DeckLibrary.SharedDeck deck) {
        send(robot, "CHOOSE_DECK", null, null, Map.of("deck", deck.main(), "sideboard", deck.sideboard()))
                .ifPresent(refusal -> LOG.error("{} may not play {}: {}", robot, deck.name(), refusal.payload()));
    }

    /** It plays the next game with the same cards. */
    private void sideboard(String robot, GameRoom room, Seat seat) {
        MatchView match = room.view(robot).match();
        if (match == null || match.sideboarding() == null || match.sideboarding().ready()) return;
        Map<String, Object> cards = new HashMap<>(Map.of("deck", match.sideboarding().main(), "sideboard", match.sideboarding().sideboard()));
        if (match.sideboarding().youChoose()) cards.put("begin", seat.advice == null || seat.advice.way(Habit.START) != Habit.Way.MORE);
        send(robot, "SIDEBOARD", room.gameId(), null, cards);
        pause(robot, seat);
    }

    private void decide(String robot, GameRoom room, Seat seat) {
        GameView view = room.view(robot);
        if (view.decision() == null) return;
        if (seat.advice == null) seat.advice = own.containsKey(robot) ? school.adviceFor(robot, view) : DeckAdvice.NONE;
        GameView.Automation stops = new GameView.Automation(seat.advice.stops(), false, null);
        if (seat.advice != DeckAdvice.NONE && !stops.stops().equals(view.automation().stops())) {
            send(robot, "SET_AUTOMATION", view.gameId(), null, stops);
            // It can have changed whom the game waits for.
            return;
        }
        if (!view.gameId().equals(seat.game) || view.revision() != seat.revision) seat.refused.clear();
        if (!view.gameId().equals(seat.game) || view.turn() != seat.turn) seat.done.clear();
        seat.game = view.gameId();
        seat.revision = view.revision();
        seat.turn = view.turn();
        if (view.turn() > LAST_TURN && isAmongRobots(robot)) {
            send(robot, "CONCEDE", room.gameId(), null, null);
            return;
        }
        if (seat.refused.size() >= GIVES_UP) {
            LOG.error("{} found no answer to {}: {}", robot, view.decision().kind(), view.decision().prompt());
            send(robot, "CONCEDE", room.gameId(), null, null);
            return;
        }
        PlayerDecision decision = new RobotPlayer(view, random, seat.advice).decide(seat.refused, List.copyOf(seat.done));
        Optional<ServerMessage> answer = send(robot, "DECIDE", view.gameId(), view.revision(), decision);
        if (answer.filter(message -> message.type().equals("CONFIRM_PAYMENT")).isPresent()) {
            GameView.PaymentView payment = json.treeToValue(answer.get().payload(), GameView.PaymentView.class);
            answer = send(robot, "DECIDE", view.gameId(), view.revision(), decision.paidWith(payment.taps()));
        }
        if (answer.isPresent()) {
            LOG.debug("{} was refused {}: {}", robot, decision, answer.get());
            seat.refused.add(decision);
            return;
        }
        if (school.isLesson(robot, room.players())) school.decided(robot, view, decision);
        if (RobotPlayer.isVisible(decision)) {
            seat.done.add(decision);
            pause(robot, seat);
        }
    }

    private Optional<ServerMessage> send(String robot, String type, UUID game, Long revision, Object payload) {
        return dispatcher.dispatch(robot, new ClientCommand(type, UUID.randomUUID(), game, revision, payload == null ? null : json.valueToTree(payload)), push);
    }
}
