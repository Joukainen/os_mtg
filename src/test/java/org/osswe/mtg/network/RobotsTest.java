package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** The robots that anyone can play against. Anna sees and sends only what a client does. */
class RobotsTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final List<SharedDeck> DECKS = sharedDecks();
    private static final String ROBOT = "Robot 1";

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<UUID, byte[]> saved = new LinkedHashMap<>();
    private final Map<String, Map<String, JsonNode>> latest = new HashMap<>();
    private final Random random = new Random(7);
    private Instant now = Instant.EPOCH;
    private GameLobby lobby;
    private GameCommandDispatcher dispatcher;
    private Robots robots;

    private final GameStore store = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { saved.put(gameId, game); }
        @Override public void delete(UUID gameId) { saved.remove(gameId); }
        @Override public Map<UUID, byte[]> load() { return new LinkedHashMap<>(saved); }
    };

    private static List<SharedDeck> sharedDecks() {
        try (InputStream input = RobotsTest.class.getResourceAsStream("/decks/shared-decks.json")) {
            List<SharedDeck> decks = new ArrayList<>();
            for (JsonNode deck : JsonMapper.builder().build().readTree(input)) {
                Map<String, Integer> main = cards(deck.get("main")), sideboard = cards(deck.get("sideboard"));
                List<Ruleset> rulesets = Stream.of(Ruleset.values()).filter(ruleset -> isLegal(ruleset, main, sideboard)).toList();
                decks.add(new SharedDeck(UUID.randomUUID(), deck.get("name").asString(), "", main, sideboard, rulesets));
            }
            return decks;
        } catch (IOException impossible) {
            throw new java.io.UncheckedIOException(impossible);
        }
    }

    private static Map<String, Integer> cards(JsonNode list) {
        Map<String, Integer> cards = new HashMap<>();
        if (list != null) list.properties().forEach(card -> cards.put(card.getKey(), card.getValue().asInt()));
        return cards;
    }

    private static boolean isLegal(Ruleset ruleset, Map<String, Integer> main, Map<String, Integer> sideboard) {
        try {
            DeckList.of(CATALOG, ruleset, main, sideboard);
            return true;
        } catch (RuntimeException illegal) {
            return false;
        }
    }

    private void startServer(int count) {
        latest.clear();
        lobby = new GameLobby(CATALOG, store, new MemoryProfiles(), () -> now,
                new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10)));
        dispatcher = new GameCommandDispatcher(lobby, json);
        robots = new Robots(count, lobby, dispatcher, this::push, DECKS, json, () -> now, random);
        robots.enter();
        connect("anna", true);
    }

    private void push(String player, ServerMessage message) { latest.computeIfAbsent(player, any -> new HashMap<>()).put(message.type(), json.valueToTree(message)); }

    private void connect(String player, boolean connected) { dispatcher.connectionChanged(player, () -> connected, this::push); }

    private Optional<ServerMessage> send(String type, UUID game, Long revision, Object payload) {
        return dispatcher.dispatch("anna", new ClientCommand(type, UUID.randomUUID(), game, revision, payload == null ? null : json.valueToTree(payload)), this::push);
    }

    private void robotActs() {
        now = now.plus(Robots.PAUSE);
        robots.act();
    }

    private JsonNode online() { return latest.get("anna").get("LOBBY").get("payload").get("players"); }

    private GameRoom start(int bestOf, Ruleset ruleset, SharedDeck deck) {
        assertEquals(Optional.empty(), send("CHALLENGE", null, null, Map.of("player", ROBOT, "bestOf", bestOf, "ruleset", ruleset)));
        robotActs();
        assertEquals(Optional.empty(), send("CHOOSE_DECK", null, null, Map.of("deck", deck.main(), "sideboard", deck.sideboard())));
        robotActs();
        return lobby.roomOf("anna").orElseThrow();
    }

    /** Anna decides like a robot, too. */
    private void annaActs(GameRoom room, List<PlayerDecision> refused) {
        GameView view = room.view("anna");
        PlayerDecision decision = new RobotPlayer(view, random).decide(refused, 0);
        Optional<ServerMessage> answer = send("DECIDE", view.gameId(), view.revision(), decision);
        if (answer.isPresent() && answer.get().type().equals("CONFIRM_PAYMENT")) {
            answer = send("DECIDE", view.gameId(), view.revision(), decision.paidWith(json.treeToValue(answer.get().payload(), GameView.PaymentView.class).taps()));
        }
        if (answer.isEmpty()) {
            refused.clear();
            return;
        }
        assertEquals("ILLEGAL_ACTION", answer.get().code(), () -> decision + " for " + view.decision());
        refused.add(decision);
        assertTrue(refused.size() < 30, () -> "No answer to " + view.decision());
    }

    private void playOn(GameRoom room) {
        List<PlayerDecision> refused = new ArrayList<>();
        for (int steps = 0; !room.isFinished(); steps++) {
            assertTrue(steps < 20_000, "The game never ends");
            if (room.waitsFor("anna")) annaActs(room, refused);
            else robotActs();
        }
    }

    @Test
    void robotsAreShownLastAndNoAccountCanHaveTheirName() {
        startServer(2);
        connect("Zeb", true);
        assertEquals(List.of("Zeb", "Robot 1", "Robot 2"), online().valueStream().map(player -> player.get("name").asString()).toList());
        assertEquals(List.of(false, true, true), online().valueStream().map(player -> player.get("robot").asBoolean()).toList());
        assertFalse(java.util.regex.Pattern.compile("[\\p{IsLatin}0-9_-]{2,20}").matcher(ROBOT).matches());
    }

    @Test
    void robotsAreNotCountedAsPlayers() {
        startServer(3);
        assertEquals(new Usage.Activity(Set.of("anna"), 1, 0, 0, 0), lobby.activity());
        start(1, Ruleset.SWEDISH, DECKS.getFirst());
        assertEquals(new Usage.Activity(Set.of("anna"), 1, 1, 0, 1), lobby.activity());
        connect("anna", false);
        lobby.activity();
        assertEquals(new Usage.Activity(Set.of(), 0, 0, 0, 0), lobby.activity());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void aRobotPlaysWholeGamesByEveryRulesetThatHasADeckForIt(int number) {
        startServer(1);
        SharedDeck deck = DECKS.get(number);
        for (Ruleset ruleset : deck.rulesets()) {
            GameRoom room = start(1, ruleset, deck);
            playOn(room);
            assertTrue(room.view("anna").turn() > 2);
        }
    }

    @Test
    void aRobotPlaysAMatchAndIsThenFreeForAnother() {
        startServer(1);
        start(3, Ruleset.SWEDISH, DECKS.get(1));
        for (int games = 0; games < 20; games++) {
            GameRoom room = lobby.roomOf("anna").orElseThrow();
            playOn(room);
            if (room.isOver()) break;
            GameView.SideboardingView cards = room.view("anna").match().sideboarding();
            send("SIDEBOARD", room.gameId(), null, Map.of("deck", cards.main(), "sideboard", cards.sideboard()));
            robotActs();
            dispatcher.tellNews(this::push);
        }
        assertTrue(lobby.roomOf("anna").orElseThrow().isOver());
        robotActs();
        dispatcher.tellNews(this::push);
        assertEquals("FREE", online().get(0).get("status").asString());
        assertFalse(start(1, Ruleset.SWEDISH, DECKS.getFirst()).isFinished());
    }

    @Test
    void aRobotGoesOnAfterARestartAndDoesNotWaitForeverForSomebodyWhoLeaves() {
        startServer(1);
        UUID game = start(1, Ruleset.SWEDISH, DECKS.getFirst()).gameId();
        startServer(1);
        GameRoom room = lobby.roomOf("anna").orElseThrow();
        assertEquals(game, room.gameId());
        List<PlayerDecision> refused = new ArrayList<>();
        for (int steps = 0; room.view("anna").turn() < 4; steps++) {
            assertTrue(steps < 5_000 && !room.isFinished());
            if (room.waitsFor("anna")) annaActs(room, refused);
            else robotActs();
        }
        connect("anna", false);
        for (int minutes = 0; !room.isFinished(); minutes++) {
            assertTrue(minutes < 60);
            for (int i = 0; i < 100 && room.waitsFor(ROBOT); i++) robotActs();
            now = now.plusSeconds(60);
            robots.act();
        }
        assertEquals(Optional.of(ROBOT), room.winner());
    }

    @Test
    void aRobotGivesTheOpponentTimeToSeeWhatItDoes() {
        startServer(1);
        GameRoom room = start(1, Ruleset.SWEDISH, DECKS.get(1));
        List<PlayerDecision> refused = new ArrayList<>();
        while (room.view("anna").players().getLast().battlefield().isEmpty()) {
            if (room.waitsFor("anna")) annaActs(room, refused);
            else robotActs();
        }
        long revision = room.view("anna").revision();
        for (int i = 0; i < 10; i++) robots.act();
        assertEquals(revision, room.view("anna").revision());
    }
}
