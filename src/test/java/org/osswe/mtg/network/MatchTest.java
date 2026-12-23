package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Best of three, with sideboards. The players know nothing but the JSON messages. */
class MatchTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    /** Every card says whose it is, so that a message with the wrong one is easy to find. */
    private static final Map<String, Integer> RED = Map.of("Mountain", 57, "Lightning Bolt", 3), RED_SIDE = Map.of("Shatter", 4, "Red Elemental Blast", 2),
            GREEN = Map.of("Forest", 60), GREEN_SIDE = Map.of("Crumble", 4, "Tranquility", 3);

    private final Map<UUID, byte[]> saved = new HashMap<>();
    private final GameStore store = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { saved.put(gameId, game); }
        @Override public void delete(UUID gameId) { saved.remove(gameId); }
        @Override public Map<UUID, byte[]> load() { return Map.copyOf(saved); }
    };
    private final JsonMapper json = JsonMapper.builder().build();
    private Instant now = Instant.EPOCH;
    private GameCommandDispatcher dispatcher;
    private final Map<String, JsonNode> views = new HashMap<>(), matches = new HashMap<>(), lobbies = new HashMap<>();
    private final Map<String, StringBuilder> sent = new HashMap<>();
    private String gameId;

    @BeforeEach
    void startServer() {
        GameClock.Limits limits = new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5),
                Duration.ofSeconds(30), Duration.ofMinutes(10));
        dispatcher = new GameCommandDispatcher(new GameLobby(CATALOG, store, new MemoryProfiles(), () -> now, limits), json);
        for (String player : List.of("anna", "Bo")) dispatcher.connectionChanged(player, () -> true, this::push);
    }

    private void push(String player, ServerMessage message) {
        String text = json.writeValueAsString(message);
        sent.computeIfAbsent(player, any -> new StringBuilder()).append(text).append('\n');
        JsonNode payload = json.readTree(text).get("payload");
        switch (message.type()) {
            case "GAME_UPDATE", "GAME_SNAPSHOT" -> {
                views.put(player, payload.get("view"));
                matches.put(player, payload.get("view").get("match"));
                gameId = message.gameId().toString();
            }
            case "MATCH" -> {
                assertEquals(gameId, message.gameId().toString());
                matches.put(player, payload);
            }
            case "LOBBY" -> lobbies.put(player, payload);
            default -> { }
        }
    }

    private JsonNode send(String player, String type, Object payload) {
        ClientCommand command = new ClientCommand(type, UUID.randomUUID(), gameId == null ? null : UUID.fromString(gameId), null, payload == null ? null : json.valueToTree(payload));
        return dispatcher.dispatch(player, command, this::push).map(answer -> {
            if (answer.type().equals("GAME_SNAPSHOT")) push(player, answer);
            return json.<JsonNode>valueToTree(answer);
        }).orElse(null);
    }

    private void accepted(String player, String type, Object payload) { assertNull(send(player, type, payload)); }

    private void refused(String code, String player, String type, Object payload) { assertEquals(code, send(player, type, payload).get("code").asString()); }

    private static Map<String, Object> cards(Map<String, Integer> deck, Map<String, Integer> sideboard) { return new HashMap<>(Map.of("deck", deck, "sideboard", sideboard)); }

    private static Map<String, Object> cards(Map<String, Integer> deck, Map<String, Integer> sideboard, boolean begin) {
        Map<String, Object> cards = cards(deck, sideboard);
        cards.put("begin", begin);
        return cards;
    }

    /** Anna is red and Bo is green. */
    private void startMatch() {
        accepted("anna", "CHALLENGE", Map.of("player", "Bo", "bestOf", 3));
        assertEquals(3, lobbies.get("Bo").get("incoming").get(0).get("bestOf").asInt());
        accepted("Bo", "ACCEPT_CHALLENGE", Map.of("player", "anna"));
        assertEquals(3, lobbies.get("Bo").get("match").get("bestOf").asInt());
        accepted("anna", "CHOOSE_DECK", cards(RED, RED_SIDE));
        accepted("Bo", "CHOOSE_DECK", cards(GREEN, GREEN_SIDE));
        assertMatch("anna", 1, 0, 0);
    }

    private void assertMatch(String player, int game, int yourWins, int opponentsWins) {
        JsonNode match = matches.get(player);
        assertEquals(List.of(3, game, yourWins, opponentsWins), List.of(match.get("bestOf").asInt(), match.get("game").asInt(),
                match.get("yourWins").asInt(), match.get("opponentsWins").asInt()));
    }

    private JsonNode sideboarding(String player) { return matches.get(player).get("sideboarding"); }

    private String phase(String player) { return views.get(player).get("phase").asString(); }

    /** The name of the player who takes the first turn. */
    private String beginner() {
        for (JsonNode player : views.get("anna").get("players")) {
            if (player.get("id").equals(views.get("anna").get("activePlayer"))) return player.get("name").asString();
        }
        throw new AssertionError("Nobody begins");
    }

    @Test
    void theFirstToWinTwoGamesWinsTheMatch() {
        startMatch();
        assertTrue(sideboarding("anna").isNull());
        refused("ILLEGAL_ACTION", "anna", "SIDEBOARD", cards(RED, RED_SIDE));
        String first = gameId;
        accepted("anna", "CONCEDE", null);
        assertEquals("FINISHED", phase("Bo"));
        assertMatch("anna", 1, 0, 1);
        assertMatch("Bo", 1, 1, 0);
        assertTrue(sideboarding("anna").get("youChoose").asBoolean());
        assertTrue(sideboarding("anna").get("youBegin").asBoolean());
        assertFalse(sideboarding("Bo").get("youChoose").asBoolean());
        assertTrue(sideboarding("Bo").get("youBegin").isNull());
        refused("ILLEGAL_ACTION", "anna", "CONCEDE", null);
        refused("ILLEGAL_ACTION", "anna", "CREATE_GAME", cards(RED, Map.of()));
        assertEquals(1, saved.size());

        accepted("anna", "SIDEBOARD", cards(Map.of("Mountain", 57, "Shatter", 4), Map.of("Lightning Bolt", 3, "Red Elemental Blast", 2), false));
        assertTrue(sideboarding("anna").get("ready").asBoolean());
        assertTrue(sideboarding("Bo").get("opponentReady").asBoolean());
        assertEquals(first, gameId);
        accepted("Bo", "SIDEBOARD", cards(GREEN, GREEN_SIDE));
        assertNotEquals(first, gameId);
        assertEquals(Set.of(UUID.fromString(gameId)), saved.keySet(), "Only the new game is kept");
        assertEquals("OPENING_HANDS", phase("anna"));
        assertMatch("anna", 2, 0, 1);
        assertEquals("Bo", beginner());

        accepted("Bo", "CONCEDE", null);
        assertMatch("Bo", 2, 1, 1);
        assertTrue(sideboarding("Bo").get("youChoose").asBoolean());
        // The deck is as it was in the last game.
        assertEquals(4, sideboarding("anna").get("main").get("Shatter").asInt());
        accepted("Bo", "SIDEBOARD", cards(GREEN, GREEN_SIDE));
        accepted("anna", "SIDEBOARD", cards(RED, RED_SIDE));
        assertMatch("Bo", 3, 1, 1);
        assertEquals("Bo", beginner(), "Bo has not said anything else");
        accepted("Bo", "CONCEDE", null);
        assertEquals("anna", matches.get("Bo").get("winner").asString());
        assertMatch("anna", 3, 2, 1);
        assertTrue(sideboarding("anna").isNull());
        assertTrue(saved.isEmpty());
        gameId = null;
        assertEquals("GAME_CREATED", send("anna", "CREATE_GAME", cards(RED, Map.of())).get("type").asString());
    }

    @Test
    void theCardsAreInTheNextGame() {
        startMatch();
        accepted("anna", "CONCEDE", null);
        Map<String, Integer> main = Map.of("Mountain", 56, "Shatter", 4), side = Map.of("Mountain", 1, "Lightning Bolt", 3, "Red Elemental Blast", 2);
        accepted("anna", "SIDEBOARD", cards(main, side));
        accepted("Bo", "SIDEBOARD", cards(GREEN, GREEN_SIDE));
        SavedGame game = SavedGame.fromJson(saved.get(UUID.fromString(gameId)));
        Map<String, Integer> played = new HashMap<>();
        game.state().cardInstances().values().forEach(card -> played.merge(game.state().cardDefinitions().get(card.cardDefinitionId()).name(), 1, Integer::sum));
        Map<String, Integer> expected = new HashMap<>(main);
        expected.putAll(GREEN);
        assertEquals(expected, played);
    }

    @Test
    void onlyTheSameCardsCanBeUsed() {
        startMatch();
        accepted("anna", "CONCEDE", null);
        refused("ILLEGAL_ACTION", "anna", "SIDEBOARD", cards(Map.of("Mountain", 56, "Lightning Bolt", 4), RED_SIDE));
        refused("ILLEGAL_ACTION", "anna", "SIDEBOARD", cards(RED, Map.of()));
        refused("INVALID_PAYLOAD", "anna", "SIDEBOARD", cards(Map.of("Mountain", 57), Map.of("Lightning Bolt", 3, "Shatter", 4, "Red Elemental Blast", 2)));
        refused("ILLEGAL_ACTION", "Bo", "SIDEBOARD", cards(GREEN, GREEN_SIDE, true));
        assertFalse(sideboarding("anna").get("ready").asBoolean());
        accepted("anna", "SIDEBOARD", cards(Map.of("Mountain", 57, "Lightning Bolt", 3, "Shatter", 4, "Red Elemental Blast", 2), Map.of()));
        accepted("anna", "SIDEBOARD", cards(RED, RED_SIDE));
        assertMatch("anna", 1, 0, 1);
    }

    @Test
    void theOpponentNeverSeesTheSideboard() {
        startMatch();
        accepted("anna", "CONCEDE", null);
        accepted("anna", "SIDEBOARD", cards(Map.of("Mountain", 57, "Shatter", 4), Map.of("Lightning Bolt", 3, "Red Elemental Blast", 2)));
        send("Bo", "SYNC", null);
        accepted("Bo", "SIDEBOARD", cards(GREEN, GREEN_SIDE));
        send("Bo", "SYNC", null);
        accepted("Bo", "CONCEDE", null);
        send("anna", "SYNC", null);
        assertTrue(sent.get("anna").toString().contains("Red Elemental Blast"));
        for (String card : List.of("Mountain", "Lightning Bolt", "Shatter", "Red Elemental Blast")) assertFalse(sent.get("Bo").toString().contains(card), card);
        for (String card : List.of("Forest", "Crumble", "Tranquility")) assertFalse(sent.get("anna").toString().contains(card), card);
    }

    @Test
    void theNextGameStartsWhenTheTimeIsUp() {
        startMatch();
        accepted("Bo", "CONCEDE", null);
        assertEquals(180, sideboarding("anna").get("secondsLeft").asInt());
        accepted("anna", "SIDEBOARD", cards(Map.of("Mountain", 57, "Shatter", 4), Map.of("Lightning Bolt", 3, "Red Elemental Blast", 2)));
        now = now.plus(BestOfThree.SIDEBOARDING).minusSeconds(1);
        dispatcher.tellNews(this::push);
        assertMatch("anna", 1, 1, 0);
        now = now.plusSeconds(1);
        dispatcher.tellNews(this::push);
        assertMatch("anna", 2, 1, 0);
        assertEquals("Bo", beginner());
        refused("ILLEGAL_ACTION", "Bo", "SIDEBOARD", cards(GREEN, GREEN_SIDE));
    }

    @Test
    void theMatchGoesOnAfterARestart() {
        startMatch();
        accepted("anna", "CONCEDE", null);
        accepted("anna", "SIDEBOARD", cards(Map.of("Mountain", 57, "Shatter", 4), Map.of("Lightning Bolt", 3, "Red Elemental Blast", 2), false));
        JsonNode before = matches.get("anna");
        startServer();
        send("anna", "SYNC", null);
        send("Bo", "SYNC", null);
        assertEquals(before, matches.get("anna"));
        byte[] finished = saved.values().iterator().next();
        UUID first = UUID.fromString(gameId);
        accepted("Bo", "SIDEBOARD", cards(GREEN, GREEN_SIDE));
        assertMatch("anna", 2, 0, 1);
        assertEquals("Bo", beginner());

        // The server stopped after the new game was saved, but before the old one was deleted.
        saved.put(first, finished);
        String second = gameId;
        startServer();
        send("anna", "SYNC", null);
        assertEquals(second, gameId);
        assertEquals(Set.of(UUID.fromString(second)), saved.keySet());
        accepted("anna", "CONCEDE", null);
        assertEquals("Bo", matches.get("anna").get("winner").asString());
    }

    @Test
    void aPlayerCanLeaveTheMatchBetweenTheGames() {
        startMatch();
        accepted("Bo", "LEAVE_MATCH", null);
        assertTrue(matches.get("Bo").get("winner").isNull(), "It does nothing during a game");
        accepted("anna", "CONCEDE", null);
        accepted("Bo", "LEAVE_MATCH", null);
        for (String player : List.of("anna", "Bo")) assertEquals("anna", matches.get(player).get("winner").asString());
        assertMatch("Bo", 1, 1, 0);
        assertTrue(saved.isEmpty());
        assertEquals("FREE", lobbies.get("anna").get("players").get(0).get("status").asString());
        refused("ILLEGAL_ACTION", "anna", "SIDEBOARD", cards(RED, RED_SIDE));
    }

    @Test
    void tooMuchTimeLosesTheWholeMatch() {
        startMatch();
        String slow = views.get("anna").get("waitingFor").equals(views.get("anna").get("you")) ? "anna" : "Bo", other = slow.equals("anna") ? "Bo" : "anna";
        now = now.plus(Duration.ofMinutes(10));
        accepted(other, "CLAIM_WIN", null);
        assertEquals(other, matches.get(slow).get("winner").asString());
        assertTrue(sideboarding(slow).isNull());
        assertTrue(saved.isEmpty());
    }

    @Test
    void thePrivateGameCanBeAMatchToo() {
        Map<String, Object> host = cards(RED, RED_SIDE);
        host.put("bestOf", 2);
        refused("INVALID_PAYLOAD", "anna", "CREATE_GAME", host);
        host.put("bestOf", 3);
        gameId = send("anna", "CREATE_GAME", host).get("gameId").asString();
        refused("INVALID_PAYLOAD", "Bo", "JOIN_GAME", cards(GREEN, Map.of("Crumble", 16)));
        refused("INVALID_PAYLOAD", "Bo", "JOIN_GAME", cards(GREEN, Map.of("Contract from Below", 1)));
        accepted("Bo", "JOIN_GAME", cards(GREEN, GREEN_SIDE));
        assertMatch("Bo", 1, 0, 0);
    }

    @Test
    void aSingleGameHasNoMatch() {
        gameId = send("anna", "CREATE_GAME", cards(RED, RED_SIDE)).get("gameId").asString();
        accepted("Bo", "JOIN_GAME", Map.of("deck", GREEN));
        assertTrue(matches.get("anna").isNull());
        accepted("anna", "CONCEDE", null);
        assertTrue(matches.get("anna").isNull());
        refused("ILLEGAL_ACTION", "anna", "SIDEBOARD", cards(RED, RED_SIDE));
        assertTrue(saved.isEmpty());
    }

    @Test
    void theRulesetIsAgreedInTheChallengeAndLastsTheWholeMatch() {
        Map<String, Integer> strips = Map.of("Mountain", 56, "Strip Mine", 4), stripSide = Map.of("Shatter", 4);
        accepted("anna", "CHALLENGE", Map.of("player", "Bo", "bestOf", 3, "ruleset", "PACIFIC"));
        assertEquals("PACIFIC", lobbies.get("Bo").get("incoming").get(0).get("ruleset").asString());
        accepted("Bo", "CHALLENGE", Map.of("player", "anna", "bestOf", 3, "ruleset", "ATLANTIC"));
        assertTrue(lobbies.get("Bo").get("match").isNull(), "Other rules are a counteroffer");
        accepted("anna", "ACCEPT_CHALLENGE", Map.of("player", "Bo"));
        assertEquals("ATLANTIC", lobbies.get("anna").get("match").get("ruleset").asString());
        String refusal = send("anna", "CHOOSE_DECK", cards(strips, stripSide)).get("message").asString();
        assertTrue(refusal.startsWith("This deck cannot be played by the Atlantic rules") && refusal.contains("4 copies of Strip Mine"), refusal);
        accepted("Bo", "LEAVE_MATCH", null);

        accepted("anna", "CHALLENGE", Map.of("player", "Bo", "bestOf", 3, "ruleset", "PACIFIC"));
        accepted("Bo", "ACCEPT_CHALLENGE", Map.of("player", "anna"));
        accepted("anna", "CHOOSE_DECK", cards(strips, stripSide));
        accepted("Bo", "CHOOSE_DECK", cards(GREEN, GREEN_SIDE));
        assertEquals("PACIFIC", views.get("Bo").get("ruleset").asString());
        accepted("anna", "CONCEDE", null);
        startServer();
        send("anna", "SYNC", null);
        Map<String, Integer> changed = Map.of("Mountain", 55, "Strip Mine", 4, "Shatter", 1);
        refused("INVALID_PAYLOAD", "anna", "SIDEBOARD", cards(Map.of("Mountain", 55, "Strip Mine", 5), stripSide));
        accepted("anna", "SIDEBOARD", cards(changed, Map.of("Mountain", 1, "Shatter", 3)));
        accepted("Bo", "SIDEBOARD", cards(GREEN, GREEN_SIDE));
        assertMatch("anna", 2, 0, 1);
        assertEquals("PACIFIC", views.get("anna").get("ruleset").asString());
    }

    @Test
    void nobodyJoinsAPrivateGameWithOtherRulesThanTheyExpect() {
        Map<String, Object> host = cards(RED, RED_SIDE), guest = cards(GREEN, GREEN_SIDE);
        host.put("ruleset", "VINTAGE");
        refused("INVALID_PAYLOAD", "anna", "CREATE_GAME", host);
        host.put("ruleset", "X_POINTS");
        gameId = send("anna", "CREATE_GAME", host).get("gameId").asString();
        assertEquals("This game is played by the X-points rules. Choose them to join it", send("Bo", "JOIN_GAME", guest).get("message").asString());
        guest.put("ruleset", "X_POINTS");
        guest.put("deck", Map.of("Forest", 56, "Black Lotus", 1, "Library of Alexandria", 1, "Mox Emerald", 1, "Mox Jet", 1, "Mishra's Factory", 1));
        String refusal = send("Bo", "JOIN_GAME", guest).get("message").asString();
        assertTrue(refusal.contains("cost 11 points; at most 10"), refusal);
        guest.put("deck", GREEN);
        accepted("Bo", "JOIN_GAME", guest);
        assertEquals("X_POINTS", views.get("Bo").get("ruleset").asString());
    }

    @Test
    void anotherNumberOfGamesIsACounteroffer() {
        accepted("anna", "CHALLENGE", Map.of("player", "Bo", "bestOf", 3));
        accepted("Bo", "CHALLENGE", Map.of("player", "anna"));
        assertTrue(lobbies.get("Bo").get("match").isNull());
        assertTrue(lobbies.get("anna").get("outgoing").isNull());
        assertEquals(1, lobbies.get("anna").get("incoming").get(0).get("bestOf").asInt());
        accepted("anna", "ACCEPT_CHALLENGE", Map.of("player", "Bo"));
        assertEquals(1, lobbies.get("Bo").get("match").get("bestOf").asInt());
    }
}
