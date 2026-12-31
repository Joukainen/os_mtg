package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.deck.CardAccess;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Players on a server where only anna and Bo can play Premodern. A client that says something else must not get further. */
class PremodernLobbyTest {
    private static final Map<String, Integer> PUPS = Map.of("Mountain", 56, "Jackal Pup", 4);
    private static final String CLOSED = "You cannot play by the Premodern rules here yet";

    private static final GameStore NO_STORE = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { }
        @Override public void delete(UUID gameId) { }
        @Override public Map<UUID, byte[]> load() { return Map.of(); }
    };

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Map<String, JsonNode>> latest = new HashMap<>();
    private GameLobby lobby;
    private GameCommandDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        CardAccess access = new CardAccess(false, List.of("Anna", "bo"));
        lobby = new GameLobby(access.all(), NO_STORE, new MemoryProfiles(), () -> Instant.EPOCH,
                new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10)));
        lobby.access(access);
        dispatcher = new GameCommandDispatcher(lobby, json);
        for (String player : List.of("anna", "Bo", "cilla")) dispatcher.connectionChanged(player, () -> true, this::push);
    }

    private void push(String player, ServerMessage message) { latest.computeIfAbsent(player, any -> new HashMap<>()).put(message.type(), json.valueToTree(message)); }

    private JsonNode send(String player, String type, UUID game, Map<String, Object> payload) {
        return dispatcher.dispatch(player, new ClientCommand(type, UUID.randomUUID(), game, null, json.valueToTree(payload)), this::push).map(answer -> json.<JsonNode>valueToTree(answer)).orElse(null);
    }

    private void refused(String message, JsonNode answer) {
        assertNotNull(answer, "It was allowed");
        assertEquals(message, answer.get("message").asString());
    }

    private static Map<String, Object> deck(String ruleset) { return Map.of("deck", PUPS, "ruleset", ruleset); }

    private static Map<String, Object> to(String player, String ruleset) { return Map.of("player", player, "ruleset", ruleset); }

    private JsonNode lobby(String player) {
        dispatcher.tellNews(this::push);
        return latest.get(player).get("LOBBY").get("payload");
    }

    @Test
    void twoWhoAreChosenCanChallengeEachOther() {
        assertNull(send("anna", "CHALLENGE", null, to("Bo", "PREMODERN")));
        assertNull(send("Bo", "ACCEPT_CHALLENGE", null, Map.of("player", "anna")));
        assertNull(send("anna", "CHOOSE_DECK", null, Map.of("deck", PUPS)));
        assertNull(send("Bo", "CHOOSE_DECK", null, Map.of("deck", PUPS)));
        assertEquals("PREMODERN", latest.get("Bo").get("GAME_UPDATE").get("payload").get("view").get("ruleset").asString());
    }

    @Test
    void nobodyElseCanChallengeOrBeChallengedToPremodern() {
        refused(CLOSED, send("cilla", "CHALLENGE", null, to("anna", "PREMODERN")));
        refused("cilla cannot play by the Premodern rules here yet", send("anna", "CHALLENGE", null, to("cilla", "PREMODERN")));
        assertTrue(lobby("cilla").get("incoming").isEmpty() && lobby("anna").get("incoming").isEmpty());
        assertNull(send("anna", "CHALLENGE", null, to("cilla", "ATLANTIC")));
        assertEquals(1, lobby("cilla").get("incoming").size());
    }

    @Test
    void aGameCodeIsNotAWayIn() {
        refused(CLOSED, send("cilla", "CREATE_GAME", null, deck("PREMODERN")));
        UUID game = UUID.fromString(send("anna", "CREATE_GAME", null, deck("PREMODERN")).get("gameId").asString());
        for (String ruleset : List.of("PREMODERN", "SWEDISH")) refused(CLOSED, send("cilla", "JOIN_GAME", game, deck(ruleset)));
        assertNull(send("Bo", "JOIN_GAME", game, deck("PREMODERN")));
        assertTrue(lobby.roomOf("anna").isPresent());
    }

    @Test
    void theSearchForAnOpponentIsClosedTooAndDoesNotTellThatSomebodyLooks() {
        Map<String, Object> search = Map.of("kind", "CASUAL", "deck", PUPS, "ruleset", "PREMODERN");
        refused(CLOSED, send("cilla", "FIND_MATCH", null, search));
        assertNull(send("anna", "FIND_MATCH", null, search));
        assertEquals(1, lobby("Bo").get("looking").get("casual").asInt());
        assertEquals(0, lobby("cilla").get("looking").get("casual").asInt());
    }

    @Test
    void theCardsAreUnknownInAnOldSchoolDeck() {
        assertTrue(send("cilla", "CREATE_GAME", null, deck("SWEDISH")).get("message").asString().contains("Unknown card: Jackal Pup"));
    }

    @Test
    void aRobotPlaysPremodernWithTheChosenOnly() {
        lobby.addRobot("Robot 1");
        dispatcher.connectionChanged("Robot 1", () -> true, this::push);
        refused(CLOSED, send("cilla", "CHALLENGE", null, to("Robot 1", "PREMODERN")));
        assertNull(send("anna", "CHALLENGE", null, to("Robot 1", "PREMODERN")));
        assertNull(send("Robot 1", "ACCEPT_CHALLENGE", null, Map.of("player", "anna")));
        assertNull(send("Robot 1", "CHOOSE_DECK", null, Map.of("deck", PUPS)));
        assertNull(send("anna", "CHOOSE_DECK", null, Map.of("deck", PUPS)));
        assertEquals("PREMODERN", latest.get("anna").get("GAME_UPDATE").get("payload").get("view").get("ruleset").asString());
    }
}
