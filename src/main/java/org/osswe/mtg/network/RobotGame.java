package org.osswe.mtg.network;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import org.osswe.mtg.engine.GameRuleViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.InstantSource;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.random.RandomGenerator;

/**
 * One game between two robots with a shared deck each, outside the lobby. Each of them decides from what a player in its seat would see.
 * It is played one decision at a time by whoever has made it, in one thread.
 */
final class RobotGame {
    private static final Logger LOG = LoggerFactory.getLogger(RobotGame.class);
    private static final int GIVES_UP = 30;
    /** Then the game is stopped without a winner. */
    static final int LAST_TURN = 100;
    private static final Duration NEVER = Duration.ofDays(1);
    private static final GameStore NOWHERE = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { }
        @Override public void delete(UUID gameId) { }
        @Override public Map<UUID, byte[]> load() { return Map.of(); }
    };

    /** @param name begins with {@link Robots#NAME} */
    record Pilot(String name, SharedDeck deck, DeckAdvice advice) {}

    private final GameRoom room;
    /** In the order they were given. */
    private final Map<String, Pilot> pilots = new LinkedHashMap<>();
    private final RandomGenerator random;
    private final BiConsumer<String, GameRoom.Update> publish;
    private final List<PlayerDecision> refused = new ArrayList<>();
    /** What each of them has done this turn. */
    private final Map<String, List<PlayerDecision>> done = new HashMap<>();
    private long revision = -1;
    private int turn;
    private boolean stopped;
    private boolean failed;

    RobotGame(Pilot one, Pilot two, CardCatalog catalog, InstantSource time, RandomGenerator random, BiConsumer<String, GameRoom.Update> publish) {
        pilots.put(one.name(), one);
        pilots.put(two.name(), two);
        this.random = random;
        this.publish = publish;
        room = new GameRoom(UUID.randomUUID(), one.name(), listOf(one.deck(), catalog), two.name(), listOf(two.deck(), catalog), catalog, random,
                new GameClock(new GameClock.Limits(NEVER, NEVER, NEVER, NEVER, Duration.ZERO, NEVER), time), NOWHERE);
    }

    private static DeckList listOf(SharedDeck deck, CardCatalog catalog) { return DeckList.of(catalog, Ruleset.SWEDISH, deck.main(), deck.sideboard()); }

    Set<String> robots() { return pilots.keySet(); }

    SharedDeck deckOf(String robot) { return pilots.get(robot).deck(); }

    void begin() {
        room.begin(publish);
        pilots.values().stream().filter(pilot -> pilot.advice() != DeckAdvice.NONE)
                .forEach(pilot -> room.automate(pilot.name(), new GameView.Automation(pilot.advice().stops(), false, null), view -> { }));
    }

    boolean isOver() { return stopped || room.isFinished(); }

    /** Whether it says nothing about the decks, because a robot could not go on. */
    boolean hasFailed() { return failed; }

    /** Empty for a draw, and for a game that took too long. */
    Optional<SharedDeck> winner() { return stopped ? Optional.empty() : room.winner().map(this::deckOf); }

    void decide() {
        String robot = pilots.keySet().stream().filter(room::waitsFor).findFirst().orElseThrow();
        GameView view = room.view(robot);
        if (view.revision() != revision) refused.clear();
        if (view.turn() != turn) done.clear();
        revision = view.revision();
        turn = view.turn();
        if (view.turn() > LAST_TURN) {
            stopped = true;
            return;
        }
        if (view.decision() == null || refused.size() >= GIVES_UP) {
            LOG.warn("{} found no answer to {}", robot, view.decision() == null ? null : view.decision().kind() + ": " + view.decision().prompt());
            stopped = failed = true;
            return;
        }
        PlayerDecision decision = new RobotPlayer(view, random, pilots.get(robot).advice()).decide(refused, List.copyOf(done.getOrDefault(robot, List.of())));
        try {
            try {
                room.decide(robot, view.revision(), decision, publish);
            } catch (GameRoom.ConfirmPayment ask) {
                room.decide(robot, view.revision(), decision.paidWith(ask.payment().taps()), publish);
            }
            if (RobotPlayer.isVisible(decision)) done.computeIfAbsent(robot, any -> new ArrayList<>()).add(decision);
        } catch (GameRuleViolation | IllegalArgumentException refusal) {
            refused.add(decision);
        }
    }
}
