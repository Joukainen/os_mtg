package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.GameRuleViolation;
import org.osswe.mtg.card.CardCatalog;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

/** Players who find each other in the list. They know nothing but the JSON messages. */
class LobbyTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final Map<String, Object> RED = Map.of("deck", Map.of("Mountain", 60)), GREEN = Map.of("deck", Map.of("Forest", 60));

    private static final GameStore NO_STORE = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { }
        @Override public void delete(UUID gameId) { }
        @Override public Map<UUID, byte[]> load() { return Map.of(); }
    };

    private final JsonMapper json = JsonMapper.builder().build();
    private Instant now = Instant.EPOCH;
    private final GameLobby players = new GameLobby(CATALOG, NO_STORE, new MemoryProfiles(), () -> now,
            new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10)));
    private final GameCommandDispatcher dispatcher = new GameCommandDispatcher(players, json);
    /** The latest message of each type, by player. */
    private final Map<String, Map<String, JsonNode>> latest = new HashMap<>();
    private final List<String> sent = new ArrayList<>();

    @BeforeEach
    void setUp() { for (String player : List.of("anna", "Bo", "cilla")) connect(player, true); }

    private void push(String player, ServerMessage message) {
        String text = json.writeValueAsString(message);
        sent.add(player + " " + text);
        latest.computeIfAbsent(player, any -> new HashMap<>()).put(message.type(), json.readTree(text));
    }

    private void connect(String player, boolean connected) { dispatcher.connectionChanged(player, () -> connected, this::push); }

    private JsonNode send(String player, String type, Object payload) {
        return dispatcher.dispatch(player, new ClientCommand(type, UUID.randomUUID(), null, null, payload == null ? null : json.valueToTree(payload)), this::push)
                .map(answer -> json.<JsonNode>valueToTree(answer)).orElse(null);
    }

    private void accepted(String player, String type, Object payload) { assertNull(send(player, type, payload)); }

    /** Whoever won the roll plays first, and the hands are dealt. */
    private void playFirst(String... players) {
        for (String player : players) {
            JsonNode view = latest.get(player).get("GAME_UPDATE").get("payload").get("view");
            if (view.get("decision").isNull()) continue;
            assertEquals("PLAY_OR_DRAW", view.get("decision").get("kind").asString());
            assertNull(dispatcher.dispatch(player, new ClientCommand("DECIDE", UUID.randomUUID(), UUID.fromString(view.get("gameId").asString()), view.get("revision").asLong(),
                    json.valueToTree(Map.of("action", "PLAY_FIRST"))), this::push).orElse(null));
            return;
        }
        fail("Nobody was asked");
    }

    private void refused(String player, String type, Object payload) {
        List<Map<String, JsonNode>> before = List.of("anna", "Bo", "cilla").stream().map(this::lobby).map(view -> Map.of("lobby", view)).toList();
        assertEquals("ILLEGAL_ACTION", send(player, type, payload).get("code").asString());
        assertEquals(before, List.of("anna", "Bo", "cilla").stream().map(this::lobby).map(view -> Map.of("lobby", view)).toList());
    }

    private static Map<String, String> to(String player) { return Map.of("player", player); }

    private JsonNode lobby(String player) { return latest.get(player).get("LOBBY").get("payload"); }

    /** For example {@code Bo FREE}, or only the names where there is no status. */
    private List<String> names(String player, String list) {
        return StreamSupport.stream(lobby(player).get(list).spliterator(), false)
                .map(other -> other.get("name").asString() + (other.has("status") ? " " + other.get("status").asString() : "")).toList();
    }

    private String phase(String player) { return latest.get(player).get("GAME_UPDATE").get("payload").get("view").get("phase").asString(); }

    /** Anna and Bo agree to play. */
    private void agree() {
        accepted("anna", "CHALLENGE", to("Bo"));
        accepted("Bo", "ACCEPT_CHALLENGE", to("anna"));
    }

    @Test
    void everybodySeesWhoIsOnline() {
        assertEquals(List.of("anna FREE", "cilla FREE"), names("Bo", "players"));
        assertEquals("Bo", lobby("Bo").get("you").get("name").asString());
        connect("cilla", false);
        assertEquals(List.of("anna FREE"), names("Bo", "players"));
        connect("cilla", true);
        assertEquals(List.of("anna FREE", "Bo FREE"), names("cilla", "players"));
    }

    @Test
    void somebodyWhoChangesSomethingAllTheTimeDoesNotMakeWorkForEverybody() {
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now; }
        };
        GameCommandDispatcher limited = new GameCommandDispatcher(players, json, TrainingGames.NONE, RobotSchool.NONE, GameCommandDispatcher.fewAtOnce(clock));
        sent.clear();
        for (int i = 0; i < 301; i++) {
            limited.dispatch("anna", new ClientCommand("SET_PROFILE", UUID.randomUUID(), null, null, json.valueToTree(Map.of("hidden", i % 2 == 0))), this::push);
        }
        long toOthers = sent.stream().filter(message -> !message.startsWith("anna ")).count();
        assertTrue(toOthers <= 20 * 2, toOthers + " messages");
        assertEquals(300 % 2 == 0, lobby("anna").get("hidden").asBoolean(), "Anna sees her own change at once");
        // Nobody else has to wait, and the last change is told with the other news.
        limited.dispatch("Bo", new ClientCommand("CHALLENGE", UUID.randomUUID(), null, null, json.valueToTree(to("cilla"))), this::push);
        assertEquals(List.of("Bo"), names("cilla", "incoming"));
        limited.tellNews(this::push);
        assertTrue(names("Bo", "players").stream().noneMatch(name -> name.startsWith("anna")), "Anna is hidden");
    }

    @Test
    void aPlayerWhoDeletesTheAccountIsForgottenButNotInTheMiddleOfAGame() {
        List<String> deleted = new ArrayList<>();
        agree();
        assertThrows(GameRuleViolation.class, () -> players.forget("anna", () -> deleted.add("anna")));
        accepted("anna", "LEAVE_MATCH", null);
        accepted("anna", "OPEN_DRAFT", Map.of("seats", 2, "withPower", true));
        assertThrows(GameRuleViolation.class, () -> players.forget("anna", () -> deleted.add("anna")));
        accepted("anna", "LEAVE_DRAFT", null);
        assertEquals(List.of(), deleted);

        accepted("anna", "CHALLENGE", to("Bo"));
        assertEquals(List.of("anna"), names("Bo", "incoming"));
        players.forget("anna", () -> deleted.add("anna"));
        dispatcher.tellNews(this::push);
        assertEquals(List.of("anna"), deleted);
        assertEquals(List.of(), names("Bo", "incoming"));
        assertEquals(List.of("cilla FREE"), names("Bo", "players"));
        connect("anna", false);
        connect("anna", true);
        assertEquals(List.of("anna FREE", "cilla FREE"), names("Bo", "players"), "Somebody else can use the name");
    }

    @Test
    void messagesAreOnlySentWhenSomethingIsDifferentAndAreNumbered() {
        sent.clear();
        dispatcher.tellNews(this::push);
        accepted("anna", "WITHDRAW_CHALLENGE", null);
        assertEquals(List.of(), sent);
        long number = latest.get("Bo").get("LOBBY").get("revision").asLong();
        send("Bo", "SYNC", null);
        assertEquals(1, sent.size());
        assertTrue(latest.get("Bo").get("LOBBY").get("revision").asLong() > number);
    }

    @Test
    void theDecksAreChosenAfterTheChallengeIsAccepted() {
        accepted("anna", "CHALLENGE", to("Bo"));
        assertEquals("Bo", lobby("anna").get("outgoing").get("name").asString());
        assertEquals(List.of("anna"), names("Bo", "incoming"));
        assertEquals(List.of(), names("cilla", "incoming"));
        accepted("Bo", "ACCEPT_CHALLENGE", to("anna"));
        assertTrue(lobby("anna").get("outgoing").isNull());
        assertEquals("Bo", lobby("anna").get("match").get("opponent").get("name").asString());
        assertEquals("anna", lobby("Bo").get("match").get("opponent").get("name").asString());
        assertTrue(lobby("cilla").get("match").isNull());
        assertEquals(List.of("anna PLAYING", "Bo PLAYING"), names("cilla", "players"));
        assertEquals("NO_GAME", send("anna", "SYNC", null).get("type").asString());

        sent.clear();
        accepted("anna", "CHOOSE_DECK", RED);
        assertTrue(lobby("anna").get("match").get("ready").asBoolean());
        assertTrue(lobby("Bo").get("match").get("opponentReady").asBoolean());
        assertTrue(sent.stream().noneMatch(text -> text.contains("Mountain") || text.contains("deck")), "Nobody is told what was chosen");
        assertNull(latest.get("anna").get("GAME_UPDATE"));

        accepted("Bo", "CHOOSE_DECK", GREEN);
        for (String player : List.of("anna", "Bo")) {
            assertEquals("OPENING_HANDS", phase(player));
            assertTrue(lobby(player).get("match").isNull());
            JsonNode hand = latest.get(player).get("GAME_UPDATE").get("payload").get("view").get("hand");
            hand.forEach(card -> assertEquals(player.equals("anna") ? "Mountain" : "Forest", card.get("name").asString()));
        }
        assertEquals(List.of("anna PLAYING", "Bo PLAYING"), names("cilla", "players"));
        assertTrue(sent.stream().noneMatch(text -> text.startsWith("cilla") && !text.contains("LOBBY")));
    }

    @Test
    void playersAreFreeAgainAfterTheGame() {
        agree();
        accepted("anna", "CHOOSE_DECK", RED);
        accepted("Bo", "CHOOSE_DECK", GREEN);
        refused("cilla", "CHALLENGE", to("Bo"));
        refused("anna", "CHALLENGE", to("cilla"));
        UUID game = UUID.fromString(latest.get("anna").get("GAME_UPDATE").get("gameId").asString());
        dispatcher.dispatch("anna", new ClientCommand("CONCEDE", UUID.randomUUID(), game, null, null), this::push);
        assertEquals("FINISHED", phase("Bo"));
        assertEquals(List.of("anna FREE", "Bo FREE"), names("cilla", "players"));
        accepted("cilla", "CHALLENGE", to("Bo"));
        accepted("Bo", "ACCEPT_CHALLENGE", to("cilla"));
        assertEquals("NO_GAME", send("Bo", "SYNC", null).get("type").asString(), "The new game matters more than the finished one");
    }

    @Test
    void aWrongDeckCanBeChosenAgain() {
        agree();
        assertEquals("INVALID_PAYLOAD", send("anna", "CHOOSE_DECK", Map.of("deck", Map.of("Mountain", 59))).get("code").asString());
        assertFalse(lobby("anna").get("match").get("ready").asBoolean());
        accepted("anna", "CHOOSE_DECK", GREEN);
        accepted("anna", "CHOOSE_DECK", RED);
        accepted("Bo", "CHOOSE_DECK", GREEN);
        playFirst("anna", "Bo");
        assertEquals("Mountain", latest.get("anna").get("GAME_UPDATE").get("payload").get("view").get("hand").get(0).get("name").asString());
    }

    @Test
    void aRefusedPlayerMustWaitBeforeAskingAgain() {
        accepted("anna", "CHALLENGE", to("Bo"));
        accepted("Bo", "DECLINE_CHALLENGE", to("anna"));
        assertEquals(List.of(), names("Bo", "incoming"));
        assertTrue(lobby("anna").get("outgoing").isNull());
        refused("anna", "CHALLENGE", to("Bo"));
        refused("Bo", "ACCEPT_CHALLENGE", to("anna"));
        accepted("Bo", "CHALLENGE", to("anna"));
        accepted("anna", "DECLINE_CHALLENGE", to("Bo"));
        now = now.plus(Challenges.QUIET);
        accepted("anna", "CHALLENGE", to("Bo"));
    }

    @Test
    void aPlayerHasOnlyOneOpenChallenge() {
        accepted("anna", "CHALLENGE", to("Bo"));
        accepted("anna", "CHALLENGE", to("cilla"));
        assertEquals(List.of(), names("Bo", "incoming"));
        assertEquals(List.of("anna"), names("cilla", "incoming"));
        accepted("anna", "WITHDRAW_CHALLENGE", null);
        assertEquals(List.of(), names("cilla", "incoming"));
        refused("cilla", "ACCEPT_CHALLENGE", to("anna"));
    }

    @Test
    void challengingEachOtherIsAnAgreement() {
        accepted("anna", "CHALLENGE", to("Bo"));
        accepted("cilla", "CHALLENGE", to("Bo"));
        accepted("Bo", "CHALLENGE", to("anna"));
        assertEquals("Bo", lobby("anna").get("match").get("opponent").get("name").asString());
        assertTrue(lobby("cilla").get("outgoing").isNull(), "Bo is no longer free");
    }

    @Test
    void challengesAndAgreementsRunOut() {
        accepted("anna", "CHALLENGE", to("Bo"));
        now = now.plus(Challenges.OPEN);
        dispatcher.tellNews(this::push);
        assertEquals(List.of(), names("Bo", "incoming"));
        agree();
        now = now.plus(Challenges.CHOOSING);
        dispatcher.tellNews(this::push);
        assertTrue(lobby("anna").get("match").isNull());
        refused("anna", "CHOOSE_DECK", RED);
    }

    @Test
    void aChallengeEndsWhenEitherPlayerLeaves() {
        accepted("anna", "CHALLENGE", to("Bo"));
        connect("anna", false);
        assertEquals(List.of(), names("Bo", "incoming"));
        connect("anna", true);
        accepted("anna", "CHALLENGE", to("Bo"));
        connect("Bo", false);
        assertTrue(lobby("anna").get("outgoing").isNull());
        refused("anna", "CHALLENGE", to("Bo"));
    }

    @Test
    void reloadingThePageKeepsTheAgreementAndEitherPlayerCanCancelIt() {
        agree();
        connect("Bo", false);
        assertFalse(lobby("anna").get("match").get("opponentConnected").asBoolean());
        connect("Bo", true);
        assertEquals("anna", lobby("Bo").get("match").get("opponent").get("name").asString());
        accepted("Bo", "LEAVE_MATCH", null);
        assertTrue(lobby("anna").get("match").isNull());
        assertEquals(List.of("anna FREE", "Bo FREE"), names("cilla", "players"));
    }

    @Test
    void anAgreementAndAGameCodeCannotBeMixed() {
        String code = send("anna", "CREATE_GAME", RED).get("gameId").asString();
        agree();
        assertEquals("ILLEGAL_ACTION", dispatcher.dispatch("cilla", new ClientCommand("JOIN_GAME", UUID.randomUUID(), UUID.fromString(code), null,
                json.valueToTree(GREEN)), this::push).orElseThrow().code());
        refused("anna", "CREATE_GAME", RED);
    }

    @Test
    void aHiddenPlayerCannotBeFoundOrChallenged() {
        accepted("Bo", "SET_PROFILE", Map.of("hidden", true));
        assertTrue(lobby("Bo").get("hidden").asBoolean());
        assertEquals(List.of("cilla FREE"), names("anna", "players"));
        String hidden = send("anna", "CHALLENGE", to("Bo")).get("message").asString();
        assertEquals(send("anna", "CHALLENGE", to("Nobody")).get("message").asString(), hidden);
        connect("Bo", false);
        assertEquals(hidden, send("anna", "CHALLENGE", to("Bo")).get("message").asString());
        connect("Bo", true);

        accepted("Bo", "CHALLENGE", to("anna"));
        accepted("anna", "CHALLENGE", to("Bo"));
        assertEquals("anna", lobby("Bo").get("match").get("opponent").get("name").asString());
    }

    @Test
    void everybodyLearnsWhoBuildsTheGameFromTheServer() {
        assertTrue(lobby("anna").get("developers").isEmpty());
        players.developers(List.of("cilla"));
        accepted("anna", "SET_PROFILE", Map.of("affiliation", "cilla", "hidden", false));
        assertEquals(List.of("cilla"), lobby("anna").get("developers").valueStream().map(name -> name.asString()).toList());
    }

    @Test
    void theAffiliationIsShownInTheListAndInTheGame() {
        players.ownCards(new OwnCards(List.of("Anna=Preacher=demon"), edition -> new org.springframework.core.io.ByteArrayResource(new byte[1])));
        Map<String, Object> profile = new HashMap<>(Map.of("hidden", false, "affiliation", "WAK"));
        accepted("anna", "SET_PROFILE", profile);
        assertEquals("WAK", lobby("Bo").get("players").get(0).get("affiliation").asString());
        assertEquals("WAK", lobby("anna").get("you").get("affiliation").asString());
        profile.put("avatar", "undertow");
        accepted("anna", "SET_PROFILE", profile);
        profile.remove("avatar");
        accepted("anna", "SET_PROFILE", profile);
        assertEquals("undertow", lobby("Bo").get("players").get(0).get("avatar").asString(), "It stays when it is left out");
        assertEquals("INVALID_PAYLOAD", send("anna", "SET_PROFILE", Map.of("hidden", false, "avatar", "nobody")).get("code").asString());
        assertEquals("INVALID_PAYLOAD", send("anna", "SET_PROFILE", Map.of("hidden", false, "avatar", Profiles.GRID_KEEPER)).get("code").asString(), "It belongs to a robot");
        assertTrue(lobby("anna").get("sleeve").isNull());
        accepted("anna", "SET_PROFILE", Map.of("hidden", false, "affiliation", "WAK", "sleeve", "lmc"));
        accepted("anna", "SET_PROFILE", profile);
        assertEquals("lmc", lobby("anna").get("sleeve").asString(), "They stay when they are left out");
        assertEquals("undertow", lobby("anna").get("you").get("avatar").asString());
        assertEquals("INVALID_PAYLOAD", send("anna", "SET_PROFILE", Map.of("hidden", false, "sleeve", "nothing")).get("code").asString());
        profile.put("affiliation", "[admin]");
        JsonNode refused = send("anna", "SET_PROFILE", profile);
        assertEquals("INVALID_PAYLOAD", refused.get("code").asString());
        assertTrue(refused.get("message").asString().contains("clan"));

        accepted("anna", "CHALLENGE", to("Bo"));
        assertEquals("WAK", lobby("Bo").get("incoming").get(0).get("affiliation").asString());
        accepted("Bo", "ACCEPT_CHALLENGE", to("anna"));
        accepted("anna", "CHOOSE_DECK", RED);
        accepted("Bo", "CHOOSE_DECK", GREEN);
        JsonNode players = latest.get("Bo").get("GAME_UPDATE").get("payload").get("view").get("players");
        assertTrue(players.get(0).get("affiliation").isNull());
        assertEquals("WAK", players.get(1).get("affiliation").asString());
        assertEquals("undertow", players.get(1).get("avatar").asString());
        assertTrue(players.get(0).get("avatar").isNull());
        assertEquals("lmc", players.get(1).get("sleeve").asString(), "The opponent sees them too");
        assertTrue(players.get(0).get("sleeve").isNull());
        assertEquals("demon", players.get(1).get("ownCards").get("Preacher").asString(), "The opponent sees the painting that only anna has");
        assertTrue(players.get(0).get("ownCards").isEmpty());
        assertEquals("demon", latest.get("anna").get("GAME_UPDATE").get("payload").get("view").get("players").get(0).get("ownCards").get("Preacher").asString());
        assertEquals("anna", players.get(1).get("name").asString());
    }

    @Test
    void aLockedSleeveGoesToTheFirstWhoWritesItsCode() {
        Map<String, Object> locked = Map.of("hidden", false, "sleeve", "tryllepapp");
        assertEquals(Profiles.SLEEVES, lobby("anna").get("sleeves").valueStream().map(name -> name.asString()).toList());
        assertEquals("INVALID_PAYLOAD", send("anna", "SET_PROFILE", locked).get("code").asString());
        refused("anna", "UNLOCK_SLEEVE", Map.of("code", "open sesame"));
        players.sleeveCodes(List.of("tryllepapp=OpenSesame", "nothing=x", "fire=y", ""));
        refused("anna", "UNLOCK_SLEEVE", Map.of("code", "tryllepapp"));
        accepted("anna", "SET_PROFILE", Map.of("hidden", false, "affiliation", "WAK"));
        accepted("anna", "UNLOCK_SLEEVE", Map.of("code", " opensesame "));
        assertEquals("tryllepapp", lobby("anna").get("sleeve").asString(), "The cards get it at once");
        assertEquals("WAK", lobby("anna").get("you").get("affiliation").asString());
        assertTrue(send("Bo", "UNLOCK_SLEEVE", Map.of("code", "OpenSesame")).get("message").asString().contains("already"));
        assertEquals("INVALID_PAYLOAD", send("Bo", "SET_PROFILE", locked).get("code").asString());
        assertEquals(Profiles.SLEEVES, lobby("Bo").get("sleeves").valueStream().map(name -> name.asString()).toList(), "Nobody else is told that it exists");
        accepted("anna", "SET_PROFILE", Map.of("hidden", false, "sleeve", "fire"));
        accepted("anna", "SET_PROFILE", locked);
        assertEquals("INVALID_PAYLOAD", send("anna", "UNLOCK_SLEEVE", Map.of()).get("code").asString());
    }

    @Test
    void nobodyCanTryAllTheCodes() {
        players.sleeveCodes(List.of("tryllepapp=OpenSesame"));
        for (int i = 0; i < 5; i++) assertTrue(send("anna", "UNLOCK_SLEEVE", Map.of("code", "guess" + i)).get("message").asString().contains("does not work"));
        assertTrue(send("anna", "UNLOCK_SLEEVE", Map.of("code", "OpenSesame")).get("message").asString().contains("Wait"));
        now = now.plusSeconds(601);
        accepted("anna", "UNLOCK_SLEEVE", Map.of("code", "OpenSesame"));
    }

    @Test
    void wrongPayloadsAreRefused() {
        assertEquals("INVALID_PAYLOAD", send("anna", "CHALLENGE", null).get("code").asString());
        assertEquals("INVALID_PAYLOAD", send("anna", "CHALLENGE", Map.of()).get("code").asString());
        assertEquals("INVALID_PAYLOAD", send("anna", "SET_PROFILE", Map.of("affiliation", "WAK")).get("code").asString());
        refused("anna", "CHALLENGE", to("anna"));
        refused("anna", "ACCEPT_CHALLENGE", to("Bo"));
        refused("anna", "CHOOSE_DECK", RED);
    }
}
