package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.engine.SpellEngine;
import org.osswe.mtg.game.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

/** Two players who know nothing but the JSON messages. No server or network is started. */
class NetworkGameTest {
    private static final Map<String, Integer> DECK = Map.of("Mountain", 20, "Forest", 20, "Grizzly Bears", 4,
            "Hill Giant", 4, "Lightning Bolt", 4, "Giant Growth", 4, "Winter Orb", 4);

    private static final Map<String, Integer> BOLTS = Map.of("Mountain", 56, "Lightning Bolt", 4);

    private static final Map<String, Integer> ANGELS = list("""
            1 Ancestral Recall, 2 Badlands, 1 Bayou, 3 Black Vise, 4 Boomerang, 1 Chaos Orb, 2 City of Brass, 1 Demonic Tutor,
            3 Disenchant, 2 Fellwar Stone, 1 Fireball, 1 Jayemdae Tome, 1 Library of Alexandria, 1 Maze of Ith,
            4 Mishra's Factory, 1 Mox Emerald, 1 Mox Jet, 1 Mox Pearl, 1 Mox Ruby, 1 Mox Sapphire, 3 Plains, 1 Regrowth,
            3 Serra Angel, 3 Sinkhole, 1 Sol Ring, 2 Stasis, 1 Strip Mine, 1 Swamp, 3 Swords to Plowshares, 1 Taiga,
            2 The Abyss, 1 Timetwister, 2 Tundra, 4 Underground Sea, 3 Underworld Dreams, 1 Wheel of Fortune""");
    private static final Map<String, Integer> VISE = list("""
            1 Ancestral Recall, 2 Badlands, 1 Balance, 4 Black Vise, 1 Boomerang, 1 Braingeyser, 1 Chaos Orb,
            1 City in a Bottle, 2 City of Brass, 2 Copy Artifact, 1 Counterspell, 1 Demonic Tutor, 1 Fireball, 3 Howling Mine,
            1 Library of Alexandria, 1 Mana Drain, 1 Maze of Ith, 4 Mishra's Factory, 1 Mox Emerald, 1 Mox Jet, 1 Mox Pearl,
            1 Mox Ruby, 1 Mox Sapphire, 2 Paralyze, 1 Recall, 4 Relic Barrier, 4 Sinkhole, 1 Sol Ring, 1 Strip Mine, 3 Swamp,
            2 The Abyss, 1 Time Walk, 1 Timetwister, 3 Tundra, 4 Underground Sea, 4 Underworld Dreams, 1 Wheel of Fortune,
            3 Winter Orb""");

    private static Map<String, Integer> list(String cards) {
        return Arrays.stream(cards.split(",")).map(String::strip)
                .collect(Collectors.toMap(card -> card.substring(card.indexOf(' ') + 1), card -> Integer.valueOf(card.substring(0, card.indexOf(' ')))));
    }

    private static final Set<String> KINDS = Set.of("KEEP_OR_MULLIGAN", "PUT_ON_BOTTOM", "PRIORITY", "DECLARE_ATTACKERS",
            "DECLARE_BLOCKERS", "ASSIGN_COMBAT_DAMAGE");
    private static final Set<String> ACTIONS = Set.of("PASS", "PLAY_LAND", "CAST", "ADD_MANA", "USE_ABILITY", "CHOOSE",
            "BLOCK", "ASSIGN_DAMAGE");

    private static final java.util.regex.Pattern UUIDS = java.util.regex.Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private final JsonMapper json = JsonMapper.builder().build();
    private static final CardCatalog CATALOG = CardCatalog.load();
    private final Map<UUID, byte[]> saved = new HashMap<>();
    private final GameStore store = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { saved.put(gameId, game); }
        @Override public void delete(UUID gameId) { saved.remove(gameId); }
        @Override public Map<UUID, byte[]> load() { return Map.copyOf(saved); }
    };
    private java.time.Instant now = java.time.Instant.EPOCH;
    private GameLobby lobby;
    private GameCommandDispatcher dispatcher = startServer();
    private final Map<String, JsonNode> latest = new HashMap<>();
    /** Every message since the last accepted command. */
    private final Map<String, List<JsonNode>> received = new HashMap<>(Map.of("anna", new ArrayList<>(), "bo", new ArrayList<>()));
    private String gameId;

    private GameCommandDispatcher startServer() {
        GameClock.Limits limits = new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5),
                Duration.ofSeconds(30), Duration.ofMinutes(10));
        GameCommandDispatcher server = new GameCommandDispatcher(lobby = new GameLobby(CATALOG, store, new MemoryProfiles(), () -> now, limits), json);
        for (String player : List.of("anna", "bo")) server.connectionChanged(player, () -> true, (to, message) -> { });
        return server;
    }

    private void connect(String player, boolean connected) {
        dispatcher.connectionChanged(player, () -> connected, (to, message) -> {
            if (message.type().equals("CLOCK")) latest.put(to + " clock", tree(message));
        });
    }

    /** Sends a command as JSON text, and returns the direct answer or null. */
    private JsonNode send(String player, String type, Object payload, Long revision) {
        Map<String, Object> command = new HashMap<>();
        command.put("type", type);
        command.put("commandId", UUID.randomUUID());
        command.put("gameId", gameId);
        command.put("expectedRevision", revision);
        command.put("payload", payload);
        ClientCommand parsed = json.readValue(json.writeValueAsString(command), ClientCommand.class);
        return dispatcher.dispatch(player, parsed, (to, message) -> {
            if (message.type().equals("LOBBY")) return;
            latest.put(to, tree(message));
            received.get(to).add(latest.get(to));
        }).map(this::tree).orElse(null);
    }

    private JsonNode tree(ServerMessage message) { return json.readTree(json.writeValueAsString(message)); }

    private JsonNode view(String player) { return latest.get(player).get("payload").get("view"); }

    private JsonNode decide(String player, Map<String, ?> decision) {
        return send(player, "DECIDE", decision, view(player).get("revision").asLong());
    }

    private static void assertError(String code, JsonNode answer) {
        assertNotNull(answer, "Expected " + code);
        assertEquals("ERROR", answer.get("type").asString());
        assertEquals(code, answer.get("code").asString(), answer.toString());
    }

    /** Starts a game in which both players are asked every time they have priority. */
    private void start(Map<String, Integer> anna, Map<String, Integer> bo) {
        startAutomatic(anna, bo);
        for (String player : List.of("anna", "bo")) automate(player, List.of(), List.of(), false, true);
    }

    private void automate(String player, List<String> own, List<String> opponents, boolean hold, boolean fullControl) {
        automate(player, own, opponents, hold, fullControl, "EVERY_PHASE");
    }

    private void automate(String player, List<String> own, List<String> opponents, boolean hold, boolean fullControl, String stopMode) {
        Map<String, ?> settings = Map.of("fullControl", fullControl, "stopMode", stopMode, "stops", Map.of("ownTurnStops", own,
                "opponentTurnStops", opponents, "holdPriorityAfterAction", hold));
        assertNull(send(player, "SET_AUTOMATION", settings, null));
        assertEquals("GAME_SNAPSHOT", latest.get(player).get("type").asString());
        assertEquals(json.valueToTree(settings), view(player).get("automation"));
    }

    /** What the next game is played by. {@link #deck} has cards of Fallen Empires if these rules do. */
    private Ruleset ruleset = Ruleset.SWEDISH;

    private void startAutomatic(Map<String, Integer> anna, Map<String, Integer> bo) {
        received.values().forEach(List::clear);
        JsonNode created = send("anna", "CREATE_GAME", Map.of("deck", legal(anna), "ruleset", ruleset), null);
        assertEquals("GAME_CREATED", created.get("type").asString(), created.toString());
        gameId = created.get("gameId").asString();
        assertNull(send("bo", "JOIN_GAME", Map.of("deck", legal(bo), "ruleset", ruleset), null));
        assertNull(decide(decider(), Map.of("action", "PLAY_FIRST")));
    }

    /** A random game can be so long that a test stops watching it. It must end before the players can begin another, and a subgame ends before the game around it. */
    private void endGame() {
        while (!view("anna").get("phase").asString().equals("FINISHED")) assertNull(send("anna", "CONCEDE", null, null));
    }

    /**
     * Many decks here were written with four of a restricted card, so that it is drawn often. The server allows one,
     * so the other copies become basic lands of the deck.
     */
    private static final CardCatalog RULES_CATALOG = CardCatalog.load();

    private static Map<String, Integer> legal(Map<String, Integer> deck) {
        Map<String, Integer> result = new TreeMap<>(deck);
        String land = deck.keySet().stream().filter(name -> RULES_CATALOG.find(name).orElseThrow().typeLine().startsWith("Basic Land"))
                .sorted().findFirst().orElse(null);
        for (String name : deck.keySet()) {
            int extra = deck.get(name) - 1;
            if (extra <= 0 || !Ruleset.SWEDISH.restricted().contains(name)) continue;
            result.put(name, 1);
            if (land != null) result.merge(land, extra, Integer::sum);
        }
        return result;
    }

    private String decider() { return view("anna").get("decision").isNull() ? "bo" : "anna"; }

    private static String other(String player) { return player.equals("anna") ? "bo" : "anna"; }

    private static List<String> ids(JsonNode cards) {
        return StreamSupport.stream(cards.spliterator(), false).map(card -> card.get("id").asString()).toList();
    }

    private static List<String> texts(JsonNode values) {
        return StreamSupport.stream(values.spliterator(), false).map(JsonNode::asString).toList();
    }

    @Test
    void joiningDealsBothHandsAndShowsEachPlayerOnlyTheirOwn() {
        start(DECK, DECK);
        for (String player : List.of("anna", "bo")) {
            JsonNode view = view(player);
            assertEquals("OPENING_HANDS", view.get("phase").asString());
            assertEquals(7, view.get("hand").size());
            assertEquals(player, view.get("players").get(0).get("name").asString());
            assertEquals(7, view.get("players").get(1).get("handSize").asInt());
        }
        assertHandsAreSecret();
        assertNotEquals(view("anna").get("decision").isNull(), view("bo").get("decision").isNull());
    }

    @Test
    void aBoltShowsWhereTheDamageGoesAndHowMuch() {
        start(BOLTS, BOLTS);
        for (int commands = 0; commands < 5_000 && view("anna").get("phase").asString().equals("PLAYING")
                || view("anna").get("phase").asString().equals("OPENING_HANDS"); commands++) {
            String player = decider();
            JsonNode view = view(player), decision = view.get("decision");
            if (decision.get("kind").asString().equals("PRIORITY")) {
                String opponent = view.get("players").get(1).get("id").asString();
                Optional<JsonNode> bolt = action(decision, "CAST");
                if (bolt.isPresent()) {
                    assertTrue(texts(bolt.get().get("targets")).contains(opponent));
                    accept(player, Map.of("action", "CAST", "cardId", bolt.get().get("cardId").asString(), "targetId", opponent));
                    assertEquals(List.of(opponent), texts(view(player).get("stack").get(0).get("targets")));
                    accept(player, Map.of("action", "PASS"));
                    accept(other(player), Map.of("action", "PASS"));
                    List<String> events = StreamSupport.stream(latest.get("anna").get("payload").get("events").spliterator(), false)
                            .map(e -> e.get("type").asString() + " " + e.get("targetId").asString("") + " " + e.get("amount").asInt()).toList();
                    assertTrue(events.contains("DAMAGE_DEALT " + opponent + " 3"), events.toString());
                    assertTrue(events.contains("LIFE_CHANGED  -3"), events.toString());
                    return;
                }
                boolean hasBolt = view.get("hand").toString().contains("Lightning Bolt");
                Optional<JsonNode> land = action(decision, "PLAY_LAND"), mana = action(decision, "ADD_MANA");
                if (land.isPresent()) accept(player, Map.of("action", "PLAY_LAND", "cardId", land.get().get("cardId").asString()));
                else if (hasBolt && mana.isPresent()) accept(player, Map.of("action", "ADD_MANA",
                        "cardId", mana.get().get("cardId").asString(), "mana", "R"));
                else accept(player, Map.of("action", "PASS"));
            } else {
                accept(player, simpleAnswer(decision, new Random(commands)));
            }
        }
        fail("No Lightning Bolt was cast");
    }

    @Test
    void aSpellTapsLandsByItselfAndAsksOnlyWithFullControl() {
        startAutomatic(BOLTS, Map.of("Mountain", 60));
        playUntil(() -> asked("anna", "PRECOMBAT_MAIN", true) && hasBoltAndMana("anna"));
        JsonNode bolt = action(view("anna").get("decision"), "CAST").orElseThrow();
        String land = bolt.get("taps").get(0).asString();
        assertEquals(1, bolt.get("taps").size());
        automate("anna", List.of(), List.of(), false, true);
        JsonNode before = view("anna");
        JsonNode question = decide("anna", castBolt("anna"));
        assertEquals("CONFIRM_PAYMENT", question.get("type").asString());
        assertEquals("{R}", question.get("payload").get("cost").asString());
        assertEquals(land, question.get("payload").get("taps").get(0).get("cardId").asString());
        assertEquals(0, question.get("payload").get("reasons").size());
        assertEquals(before, send("anna", "SYNC", null, null).get("payload").get("view"), "Asking changes nothing");
        // Lands of the other player cannot pay.
        List<String> theirs = ids(view("anna").get("players").get(1).get("battlefield"));
        Map<String, Object> cheating = new HashMap<>(castBolt("anna"));
        if (!theirs.isEmpty()) {
            cheating.put("taps", List.of(Map.of("cardId", theirs.getFirst(), "mana", "R")));
            assertError("ILLEGAL_ACTION", decide("anna", cheating));
        }
        cheating.put("taps", Arrays.asList((Object) null));
        assertError("INVALID_PAYLOAD", decide("anna", cheating));
        // What is kept is mana, it is in the pool, and it is said together with what to tap.
        assertEquals("", question.get("payload").get("keep").asString());
        Map<String, Object> keeping = new HashMap<>(castBolt("anna"));
        keeping.put("keep", "R");
        assertError("INVALID_PAYLOAD", decide("anna", keeping));
        keeping.put("taps", List.of(Map.of("cardId", land, "mana", "R")));
        assertError("ILLEGAL_ACTION", decide("anna", keeping));
        keeping.put("keep", "X");
        assertError("INVALID_PAYLOAD", decide("anna", keeping));
        assertEquals(before, send("anna", "SYNC", null, null).get("payload").get("view"), "Nothing was paid");
        automate("anna", List.of(), List.of(), false, false);
        assertNull(decide("anna", castBolt("anna")), "There is only one sensible way to pay");
        JsonNode tapped = StreamSupport.stream(view("anna").get("players").get(0).get("battlefield").spliterator(), false)
                .filter(card -> card.get("id").asString().equals(land)).findFirst().orElseThrow();
        assertTrue(tapped.get("tapped").asBoolean());
    }

    @Test
    void wrongCommandsAreRejectedAndChangeNothing() {
        assertError("ILLEGAL_ACTION", send("anna", "JOIN_GAME", Map.of("deck", DECK), null, UUID.randomUUID()));
        assertError("INVALID_PAYLOAD", send("anna", "CREATE_GAME", Map.of("deck", Map.of("Mountain", 10)), null));
        assertError("INVALID_PAYLOAD", send("anna", "CREATE_GAME", null, null));
        assertEquals("NO_GAME", send("anna", "SYNC", null, null).get("type").asString());
        start(DECK, DECK);
        JsonNode before = send("anna", "SYNC", null, null).get("payload");
        String player = decider(), opponent = other(player);
        long revision = view(player).get("revision").asLong();

        assertError("ILLEGAL_ACTION", decide(opponent, Map.of("action", "KEEP")));
        assertError("ILLEGAL_ACTION", decide(player, Map.of("action", "PASS")));
        assertError("STALE_REVISION", send(player, "DECIDE", Map.of("action", "KEEP"), revision - 1));
        assertError("INVALID_PAYLOAD", send(player, "DECIDE", Map.of("action", "KEEP"), null));
        assertError("INVALID_PAYLOAD", decide(player, Map.of("action", "CHEAT")));
        assertError("INVALID_PAYLOAD", decide(player, Map.of("action", "PLAY_LAND")));
        assertError("INVALID_PAYLOAD", decide(player, Map.of("action", "CHOOSE", "cards", Arrays.asList((Object) null))));
        assertError("ILLEGAL_ACTION", send("eve", "DECIDE", Map.of("action", "KEEP"), revision));
        assertError("ILLEGAL_ACTION", send("eve", "CONCEDE", null, null));
        assertError("ILLEGAL_ACTION", send(player, "CREATE_GAME", Map.of("deck", DECK), null));
        assertError("UNKNOWN_COMMAND", send(player, "WIN", null, null));
        assertEquals(before, send("anna", "SYNC", null, null).get("payload"));
    }

    @Test
    void triesToUseTheOpponentsCardsRevealNothing() {
        start(DECK, DECK);
        accept(decider(), Map.of("action", "KEEP"));
        accept(decider(), Map.of("action", "KEEP"));
        String player = decider();
        Set<String> messages = new HashSet<>();
        for (String card : ids(view(other(player)).get("hand"))) {
            JsonNode answer = decide(player, Map.of("action", "CAST", "cardId", card));
            assertError("ILLEGAL_ACTION", answer);
            messages.add(answer.get("message").asString());
        }
        messages.add(decide(player, Map.of("action", "CAST", "cardId", UUID.randomUUID())).get("message").asString());
        assertEquals(1, messages.size(), messages.toString());
    }

    @Test
    void theWaitingPlayerCanConcedeAndStartAgain() {
        start(DECK, DECK);
        String loser = other(decider());
        assertNull(send(loser, "CONCEDE", null, null));
        for (String player : List.of("anna", "bo")) {
            assertEquals("FINISHED", view(player).get("phase").asString());
            assertTrue(view(player).get("decision").isNull());
            int winner = player.equals(loser) ? 1 : 0;
            assertEquals(view(player).get("players").get(winner).get("id"), view(player).get("winner"));
        }
        assertError("ILLEGAL_ACTION", send(loser, "CONCEDE", null, null));
        start(DECK, DECK);
        assertEquals("OPENING_HANDS", view("anna").get("phase").asString());
    }

    /** Keeps both hands, then answers every question until the condition holds. Lands are played and nothing is cast. */
    private void playUntil(java.util.function.BooleanSupplier condition) {
        for (int commands = 0; commands < 3_000; commands++) {
            String player = decider();
            JsonNode decision = view(player).get("decision");
            assertFalse(decision.isNull(), "The game ended too early");
            if (condition.getAsBoolean()) return;
            Optional<JsonNode> land = action(decision, "PLAY_LAND");
            accept(player, switch (decision.get("kind").asString()) {
                case "KEEP_OR_MULLIGAN" -> Map.of("action", "KEEP");
                case "PRIORITY" -> land.isPresent() ? Map.of("action", "PLAY_LAND", "cardId", land.get().get("cardId").asString())
                        : Map.of("action", "PASS");
                case "DISCARD_TO_HAND_SIZE" -> Map.of("action", "CHOOSE", "cards", StreamSupport.stream(view(player).get("hand").spliterator(), false)
                        .sorted(Comparator.comparing((JsonNode card) -> card.get("name").asString().equals("Lightning Bolt")))
                        .map(card -> card.get("id").asString()).limit(decision.get("minimum").asInt()).toList());
                default -> simpleAnswer(decision, new Random(commands));
            });
        }
        fail("The condition never held");
    }

    private boolean asked(String player, String step, boolean ownTurn) {
        JsonNode view = view(player);
        return !view.get("decision").isNull() && view.get("decision").get("kind").asString().equals("PRIORITY")
                && view.get("step").asString().equals(step) && view.get("you").equals(view.get("activePlayer")) == ownTurn;
    }

    private Map<String, ?> castBolt(String player) {
        JsonNode bolt = action(view(player).get("decision"), "CAST").orElseThrow();
        return Map.of("action", "CAST", "cardId", bolt.get("cardId").asString(),
                "targetId", view(player).get("players").get(1).get("id").asString());
    }

    private Map<String, ?> tapMountain(String player) {
        JsonNode mana = action(view(player).get("decision"), "ADD_MANA").orElseThrow();
        return Map.of("action", "ADD_MANA", "cardId", mana.get("cardId").asString(), "mana", "R");
    }

    private boolean hasBoltAndMana(String player) {
        return view(player).get("hand").toString().contains("Lightning Bolt")
                && view(player).get("players").get(0).get("battlefield").size() > 0;
    }

    @Test
    void withoutAnythingElseToPlayYouAreAskedOnceInYourFirstMainPhase() { onlyLands("ARENA_STYLE", 0); }

    @Test
    void whenYouStopInEveryPhaseYouAreAlsoAskedOnceInYourSecondMainPhase() { onlyLands("EVERY_PHASE", 19); }

    private void onlyLands(String stopMode, int expectedSecondMainPhases) {
        startAutomatic(Map.of("Mountain", 60), Map.of("Mountain", 60));
        for (String player : List.of("anna", "bo")) automate(player, List.of(), List.of(), false, false, stopMode);
        int lands = 0, secondMainPhases = 0;
        while (view("anna").get("turn").asInt() < 20) {
            String player = decider();
            JsonNode decision = view(player).get("decision");
            if (asked(player, "POSTCOMBAT_MAIN", true)) {
                secondMainPhases++;
                accept(player, Map.of("action", "PASS"));
            } else if (decision.get("kind").asString().equals("PRIORITY")) {
                assertTrue(asked(player, "PRECOMBAT_MAIN", true));
                lands++;
                accept(player, Map.of("action", "PLAY_LAND", "cardId", action(decision, "PLAY_LAND").orElseThrow().get("cardId").asString()));
            } else {
                accept(player, decision.get("kind").asString().equals("KEEP_OR_MULLIGAN") ? Map.of("action", "KEEP")
                        : simpleAnswer(decision, new Random(1)));
            }
        }
        assertEquals(19, lands);
        assertEquals(expectedSecondMainPhases, secondMainPhases);
    }

    @Test
    void allManaCanBeTappedAndTakenBackUntilItIsUsed() {
        startAutomatic(BOLTS, Map.of("Mountain", 60));
        playUntil(() -> asked("anna", "PRECOMBAT_MAIN", true) && view("anna").get("decision").get("allMana").size() > 2 && hasBoltAndMana("anna"));
        JsonNode before = view("anna").get("players").get(0);
        int lands = view("anna").get("decision").get("allMana").size();
        assertEquals(0, view("anna").get("decision").get("undoMana").size());
        accept("anna", Map.of("action", "ADD_ALL_MANA"));
        assertEquals(lands, view("anna").get("decision").get("undoMana").size());
        assertTrue(view("bo").get("decision").isNull());
        accept("anna", Map.of("action", "UNDO_MANA", "cardId", view("anna").get("decision").get("undoMana").get(0).asString()));
        assertEquals(lands - 1, view("anna").get("decision").get("undoMana").size());
        accept("anna", Map.of("action", "UNDO_MANA"));
        assertEquals(before, view("anna").get("players").get(0));
        assertTrue(asked("anna", "PRECOMBAT_MAIN", true));
        accept("anna", Map.of("action", "ADD_ALL_MANA"));
        accept("anna", castBolt("anna"));
        // What the Bolt did not use can still be taken back, but not after the opponent has done something.
        playUntil(() -> asked("anna", "PRECOMBAT_MAIN", true));
        assertEquals(lands, view("anna").get("decision").get("undoMana").size());
        for (int left = lands - 1; left > 0; left--) {
            accept("anna", Map.of("action", "UNDO_MANA", "cardId", view("anna").get("decision").get("undoMana").get(0).asString()));
        }
        assertEquals(1, view("anna").get("players").get(0).get("battlefield").valueStream().filter(card -> card.get("tapped").asBoolean()).count());
        assertEquals(0, view("anna").get("decision").get("undoMana").size());
        JsonNode refused = send("anna", "DECIDE", Map.of("action", "UNDO_MANA"), view("anna").get("revision").asLong());
        assertEquals("ERROR", refused.get("type").asString());
    }

    /** Anna has Basalt Monolith with Power Artifact in her first main phase. Bo has a Bolt and a Mountain, or no cards in hand. */
    private void beginWithMonolith(boolean boCanRespond) {
        startAutomatic(BOLTS, BOLTS);
        playUntil(() -> asked("anna", "PRECOMBAT_MAIN", true) && view("anna").get("players").get(0).get("battlefield").size() > 2
                && view("bo").get("players").get(0).get("battlefield").size() > 0 && view("bo").get("hand").toString().contains("Lightning Bolt"));
        SavedGame game = SavedGame.fromJson(saved.get(UUID.fromString(gameId)));
        GameState state = game.state();
        PlayerId anna = game.seats().stream().filter(seat -> seat.name().equals("anna")).findFirst().orElseThrow().id();
        Map<UUID, CardDefinition> definitions = new HashMap<>(state.cardDefinitions());
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        List<UUID> lands = state.players().get(anna).battlefield();
        for (int each = 0; each < 2; each++) {
            CardDefinition definition = CATALOG.find(each == 0 ? "Basalt Monolith" : "Power Artifact").orElseThrow();
            definitions.put(definition.oracleId(), definition);
            CardInstance land = cards.get(lands.get(each));
            cards.put(land.instanceId(), new CardInstance(land.instanceId(), definition.oracleId(), anna, anna, Zone.BATTLEFIELD, false, 0, Map.of(), land.zoneChangeCount(),
                    each == 0 ? null : cards.get(lands.getFirst()).objectReference(), land.battlefieldTimestamp()));
        }
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        if (!boCanRespond) players.replaceAll((id, player) -> id.equals(anna) ? player : player.withZones(
                Stream.concat(player.library().stream(), player.hand().stream()).toList(), List.of(), player.battlefield(), player.graveyard(), player.exile(), player.landPlaysThisTurn()));
        if (!boCanRespond) state.players().forEach((id, player) -> { if (!id.equals(anna)) player.hand().forEach(card -> cards.put(card, new CardInstance(card,
                cards.get(card).cardDefinitionId(), id, id, Zone.LIBRARY, false, 0, Map.of(), cards.get(card).zoneChangeCount(), null, 0))); });
        GameState changed = new GameState(state.gameId(), state.revision(), state.turnNumber(), state.activePlayerId(), state.step(), state.status(), players, definitions, cards,
                state.stack(), state.priority(), state.normalDrawPerformedThisTurn(), state.turnStartRevisions(), state.combat(), state.untilEndOfTurn(),
                state.scheduled().with(edit -> edit.seen = null));
        saved.put(UUID.fromString(gameId), new SavedGame(game.format(), game.gameId(), game.seats(), game.opening(), changed, game.losers(), game.automation(),
                game.passingTurn(), game.savedMillis(), game.ruleset(), game.match(), game.counts(), game.shuffle()).toJson());
        dispatcher = startServer();
        for (String player : List.of("anna", "bo")) latest.put(player, send(player, "SYNC", null, null));
        assertTrue(asked("anna", "PRECOMBAT_MAIN", true));
    }

    /** Anna taps Basalt Monolith, and untaps it with its ability. */
    private void playRound() {
        String monolith = view("anna").get("players").get(0).get("battlefield").valueStream()
                .filter(card -> card.get("name").asString().equals("Basalt Monolith")).findFirst().orElseThrow().get("id").asString();
        accept("anna", Map.of("action", "ADD_MANA", "cardId", monolith, "mana", "CCC"));
        JsonNode untap = view("anna").get("decision").get("actions").valueStream()
                .filter(action -> action.get("kind").asString().equals("USE_ABILITY") && action.get("cardId").asString().equals(monolith)).findFirst().orElseThrow();
        accept("anna", Map.of("action", "USE_ABILITY", "cardId", monolith, "ability", untap.get("ability").asString()));
        if (asked("anna", "PRECOMBAT_MAIN", true) && !view("anna").get("stack").isEmpty()) accept("anna", Map.of("action", "PASS"));
    }

    /** The three rounds that are played one by one. */
    private void playFirstRounds(boolean boIsAsked) {
        for (int round = 1; round <= 3; round++) {
            assertEquals(0, view("anna").get("decision").get("manaLoops").size(), "Round " + round);
            playRound();
            assertEquals(boIsAsked, !view("bo").get("decision").isNull(), "Round " + round);
            if (boIsAsked) accept("bo", Map.of("action", "PASS"));
        }
        assertEquals(6, annasMana());
        assertEquals(1, view("anna").get("decision").get("manaLoops").size());
    }

    private Map<String, ?> repeat(int mana) { return Map.of("action", "REPEAT_FOR_MANA", "cardId", view("anna").get("decision").get("manaLoops").get(0).asString(), "x", mana); }

    private int annasMana() {
        return view("bo").get("players").get(1).get("mana").valueStream().mapToInt(JsonNode::asInt).sum();
    }

    @Test
    void theOpponentSeesHowMuchManaIsMadeAndCanStopItInAnyRound() {
        beginWithMonolith(true);
        playFirstRounds(true);
        accept("anna", repeat(999));
        JsonNode repeating = view("bo").get("decision").get("repeating");
        assertEquals(500, repeating.get("rounds").asInt());
        assertEquals(1006, repeating.get("total").asInt());
        for (int round : List.of(0, 1, 501)) {
            assertEquals("ERROR", send("bo", "DECIDE", Map.of("action", "PASS", "x", round), view("bo").get("revision").asLong()).get("type").asString());
        }
        accept("bo", Map.of("action", "PASS", "x", 4));
        assertEquals(497, view("bo").get("decision").get("repeating").get("rounds").asInt());
        assertEquals(1, view("bo").get("stack").size());
        accept("bo", castBolt("bo"));
        playUntil(() -> asked("anna", "PRECOMBAT_MAIN", true) && view("anna").get("stack").isEmpty());
        // The first three rounds, three more, and the one the Bolt was cast in.
        assertEquals(14, annasMana());
        assertEquals(1, view("anna").get("decision").get("manaLoops").size());
    }

    @Test
    void allTheManaIsMadeAtOnceWhenTheOpponentAllowsIt() {
        beginWithMonolith(true);
        playFirstRounds(true);
        accept("anna", repeat(1000));
        accept("bo", Map.of("action", "PASS"));
        assertEquals(1006, annasMana());
        assertTrue(asked("anna", "PRECOMBAT_MAIN", true));
    }

    @Test
    void anOpponentWhoCanDoNothingIsNotAskedAboutTheMana() {
        beginWithMonolith(false);
        playFirstRounds(false);
        accept("anna", repeat(7));
        assertEquals(14, annasMana());
        assertTrue(asked("anna", "PRECOMBAT_MAIN", true));
        for (int mana : List.of(0, 1001)) {
            assertEquals("ERROR", send("anna", "DECIDE", repeat(mana), view("anna").get("revision").asLong()).get("type").asString());
        }
    }

    @Test
    void anInstantStopsAtTheOpponentsEndStepAndThenResolvesByItself() {
        startAutomatic(BOLTS, Map.of("Mountain", 60));
        playUntil(() -> asked("anna", "END_STEP", false));
        accept("anna", tapMountain("anna"));
        assertTrue(asked("anna", "END_STEP", false), "Making mana must not pass priority");
        int life = view("bo").get("players").get(0).get("life").asInt();
        accept("anna", castBolt("anna"));
        assertEquals(1, received.get("bo").getFirst().get("payload").get("view").get("stack").size(), "The spell is shown first");
        assertEquals(life - 3, view("bo").get("players").get(0).get("life").asInt());
    }

    @Test
    void theStopModeDecidesWhereAnInstantStopsTheOpponentsTurn() {
        assertEquals(List.of("UPKEEP", "DRAW", "PRECOMBAT_MAIN", "BEGIN_COMBAT", "POSTCOMBAT_MAIN", "END_STEP"), stopsInTheOpponentsTurn("EVERY_PHASE"));
        send("anna", "CONCEDE", null, null);
        latest.clear();
        gameId = null;
        assertEquals(List.of("BEGIN_COMBAT", "END_STEP"), stopsInTheOpponentsTurn("ARENA_STYLE"));
    }

    @Test
    void theStopModeCanBeLeftOutButNotMadeUp() {
        startAutomatic(BOLTS, BOLTS);
        Map<String, ?> stops = Map.of("ownTurnStops", List.of(), "opponentTurnStops", List.of(), "holdPriorityAfterAction", false);
        automate("anna", List.of(), List.of(), false, false, "EVERY_PHASE");
        assertNull(send("anna", "SET_AUTOMATION", Map.of("stops", stops, "fullControl", false), null));
        assertEquals("ARENA_STYLE", view("anna").get("automation").get("stopMode").asString());
        assertError("INVALID_PAYLOAD", send("anna", "SET_AUTOMATION", Map.of("stops", stops, "fullControl", false, "stopMode", "SOMETIMES"), null));
    }

    /** From the first turn of the opponent in which Anna can cast an instant. */
    private List<String> stopsInTheOpponentsTurn(String stopMode) {
        startAutomatic(BOLTS, Map.of("Mountain", 60));
        automate("anna", List.of(), List.of("UPKEEP"), false, false, stopMode);
        playUntil(() -> asked("anna", "UPKEEP", false) && hasBoltAndMana("anna"));
        automate("anna", List.of(), List.of(), false, false, stopMode);
        int turn = view("anna").get("turn").asInt();
        List<String> steps = new ArrayList<>();
        while (view("anna").get("turn").asInt() == turn) {
            String player = decider();
            if (player.equals("anna")) steps.add(view("anna").get("step").asString());
            JsonNode decision = view(player).get("decision");
            accept(player, decision.get("kind").asString().equals("PRIORITY") ? Map.of("action", "PASS") : simpleAnswer(decision, new Random(1)));
        }
        // The first question was asked because of the stop.
        if (!stopMode.equals("EVERY_PHASE")) steps.removeFirst();
        return steps;
    }

    @Test
    void youAreAskedWhenYouCanRespondToASpell() {
        startAutomatic(BOLTS, BOLTS);
        playUntil(() -> asked("anna", "PRECOMBAT_MAIN", true) && hasBoltAndMana("anna") && hasBoltAndMana("bo"));
        accept("anna", tapMountain("anna"));
        accept("anna", castBolt("anna"));
        assertFalse(view("bo").get("decision").isNull());
        assertEquals(1, view("bo").get("stack").size());
        accept("bo", Map.of("action", "PASS"));
        assertEquals(0, view("bo").get("stack").size());
    }

    @Test
    void aStopAsksEvenWhenThereIsNothingToPlay() {
        startAutomatic(Map.of("Mountain", 60), Map.of("Mountain", 60));
        automate("anna", List.of("DRAW"), List.of("UPKEEP"), false, false);
        playUntil(() -> asked("anna", "UPKEEP", false));
        playUntil(() -> asked("anna", "DRAW", true));
        assertError("INVALID_PAYLOAD", send("anna", "SET_AUTOMATION", Map.of("fullControl", true), null));
        assertError("INVALID_PAYLOAD", send("anna", "SET_AUTOMATION", Map.of("fullControl", true, "stops",
                Map.of("ownTurnStops", Arrays.asList((Object) null), "opponentTurnStops", List.of(), "holdPriorityAfterAction", false)), null));
    }

    @Test
    void holdingPriorityLetsYouRespondToYourOwnSpell() {
        startAutomatic(BOLTS, Map.of("Mountain", 60));
        automate("anna", List.of(), List.of(), true, false);
        playUntil(() -> asked("anna", "PRECOMBAT_MAIN", true) && hasBoltAndMana("anna"));
        accept("anna", tapMountain("anna"));
        accept("anna", castBolt("anna"));
        assertFalse(view("anna").get("decision").isNull());
        assertEquals(1, view("anna").get("stack").size());
    }

    @Test
    void passingTheTurnLastsUntilTheNextTurn() {
        for (String action : List.of("PASS_TURN", "PASS_TURN_NO_RESPONSES")) {
            latest.clear();
            gameId = null;
            startAutomatic(BOLTS, BOLTS);
            playUntil(() -> asked("anna", "PRECOMBAT_MAIN", true) && hasBoltAndMana("anna") && hasBoltAndMana("bo"));
            int turn = view("anna").get("turn").asInt();
            accept("anna", Map.of("action", action));
            assertTrue(asked("bo", "BEGIN_COMBAT", false), "The opponent may still act");
            while (!asked("bo", "END_STEP", false)) accept("bo", Map.of("action", "PASS"));
            accept("bo", tapMountain("bo"));
            accept("bo", castBolt("bo"));
            // Only the first kind of passing still asks about the opponent's spells.
            // She may still have to discard, which is a required choice and not a question about responding.
            boolean asksAnna = asked("anna", "END_STEP", true) && view("anna").get("turn").asInt() == turn;
            assertEquals(action.equals("PASS_TURN"), asksAnna);
            playUntil(() -> view("anna").get("turn").asInt() > turn && asked("anna", "PRECOMBAT_MAIN", true));
            assertError("ILLEGAL_ACTION", decide("bo", Map.of("action", action)));
            send("anna", "CONCEDE", null, null);
        }
    }

    @Test
    void youStillChooseBlockersAfterPassingTheTurn() {
        blockAfter("PASS_TURN");
        blockAfter("PASS_TURN_NO_RESPONSES");
    }

    private void blockAfter(String action) {
        for (int game = 0; game < 20; game++) {
            Random random = new Random(game);
            latest.clear();
            gameId = null;
            Map<String, Integer> creatures = deck(Set.of("R", "G"), "Mountain", "Forest");
            startAutomatic(creatures, creatures);
            automate("anna", List.of(), List.of("UPKEEP"), false, false);
            int passedTurn = -1;
            while (view("anna").get("phase").asString().equals("OPENING_HANDS") || view("anna").get("phase").asString().equals("PLAYING")) {
                String player = decider();
                JsonNode view = view(player), decision = view.get("decision");
                String kind = decision.get("kind").asString();
                if (player.equals("anna") && kind.equals("DECLARE_BLOCKERS") && view.get("turn").asInt() == passedTurn) {
                    assertFalse(decision.get("blocks").isEmpty());
                    assertNull(send("anna", "CONCEDE", null, null));
                    return;
                }
                if (asked("anna", "UPKEEP", false)) {
                    passedTurn = view.get("turn").asInt();
                    accept("anna", Map.of("action", action));
                } else {
                    accept(player, kind.equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                }
            }
        }
        fail("Anna was never asked to block");
    }

    /**
     * Whole games with many different cards. Every offered choice must be accepted, hands must stay secret, and
     * a client that only follows the CARD_MOVED events must end up with the same cards as the view.
     */
    /** Decks with every card of Fallen Empires between them. */
    @Test
    void everyOfferedChoiceIsAcceptedWithFallenEmpires() throws java.io.IOException {
        ruleset = Ruleset.ATLANTIC;
        List<Map<String, Integer>> decks = new ArrayList<>();
        try (var input = getClass().getResourceAsStream("/fallen-empires-decks.json")) {
            for (JsonNode deck : json.readTree(input)) {
                Map<String, Integer> main = new TreeMap<>();
                deck.get("main").properties().forEach(card -> main.put(card.getKey(), card.getValue().asInt()));
                decks.add(main);
            }
        }
        int first = Integer.getInteger("fallen.from", 0), games = Integer.getInteger("fallen.games", 5);
        for (int seed = first; seed < first + games; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            startAutomatic(decks.get(seed % 5), decks.get((seed + 1 + seed / 5 % 4) % 5));
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                assertHandsAreSecret();
            }
        }
    }

    @Test
    void everyOfferedChoiceIsAcceptedInWholeGames() {
        Set<String> kinds = new TreeSet<>(), events = new TreeSet<>(), actions = new TreeSet<>();
        // Shuffles differ from run to run, so play until every kind of choice has been seen.
        for (int seed = 0; seed < 2 || seed < 25 && !(kinds.containsAll(KINDS) && actions.containsAll(ACTIONS)); seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            // Every other game is played with automatic passing.
            ruleset = seed % 2 == 0 ? Ruleset.SWEDISH : Ruleset.ATLANTIC;
            Map<String, Integer> anna = deck(Set.of("R", "G"), "Mountain", "Forest"), bo = deck(Set.of("W", "B"), "Plains", "Swamp");
            // Tramplers and blockers, so that damage is divided in most runs.
            anna.put("War Mammoth", 4);
            bo.put("Drudge Skeletons", 4);
            if (seed % 2 == 0) start(anna, bo); else startAutomatic(anna, bo);
            Map<String, Set<String>> hands = new HashMap<>();
            for (String player : List.of("anna", "bo")) hands.put(player, new HashSet<>());
            follow(hands, events);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                kinds.add(decision.get("kind").asString());
                Map<String, ?> answer = decision.get("kind").asString().equals("PRIORITY")
                        ? act(decision, random) : simpleAnswer(decision, random);
                actions.add(answer.get("action").toString());
                accept(player, answer);
                assertHandsAreSecret();
                follow(hands, events);
            }
        }
        assertTrue(kinds.containsAll(KINDS), kinds.toString());
        assertTrue(actions.containsAll(ACTIONS), actions.toString());
        assertTrue(events.containsAll(Set.of("CARD_MOVED", "DAMAGE_DEALT", "LIFE_CHANGED", "TAPPED", "UNTAPPED",
                "SPELL_CAST", "STEP_BEGAN", "PLAYER_LOST")), events.toString());
    }

    /** Searching a library and Timetwister move hidden cards; the opponent must never learn which. */
    @Test
    void searchingAndShufflingKeepHiddenCardsSecret() {
        Map<String, Integer> deck = Map.of("Swamp", 20, "Island", 20, "Black Lotus", 4, "Demonic Tutor", 4, "Timetwister", 4,
                "Underworld Dreams", 4, "Strip Mine", 4, "Mana Drain", 4, "Time Walk", 4);
        Set<String> kinds = new TreeSet<>(), events = new TreeSet<>();
        for (int seed = 0; seed < 25 && !(kinds.contains("SEARCH_LIBRARY") && events.contains("HAND_AND_GRAVEYARD_SHUFFLED")); seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            Map<String, Set<String>> hands = new HashMap<>(Map.of("anna", new HashSet<>(), "bo", new HashSet<>()));
            follow(hands, events);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                String kind = decision.get("kind").asString();
                kinds.add(kind);
                if (kind.equals("SEARCH_LIBRARY")) {
                    assertEquals(texts(decision.get("options")), ids(decision.get("cards")));
                    assertTrue(view(other(player)).get("decision").isNull());
                    assertFalse(latest.get(other(player)).toString().contains(decision.get("options").get(0).asString()));
                }
                accept(player, kind.equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                assertHandsAreSecret();
                follow(hands, events);
            }
        }
        assertTrue(kinds.contains("SEARCH_LIBRARY"), kinds.toString());
        assertTrue(events.contains("HAND_AND_GRAVEYARD_SHUFFLED"), events.toString());
    }

    /** The owner's two decks. Every offered choice must be accepted, and hidden cards must stay hidden. */
    @Test
    void theTwoPowerDecksCanBePlayedAgainstEachOther() {
        playPowerGames(ANGELS, VISE, 2, Set.of());
    }

    /** The same cards, but with more copies of those that ask for rare choices, so that few games are needed. */
    @Test
    void rareChoicesAreAcceptedOverTheNetwork() {
        Map<String, Integer> deck = Map.of("Island", 24, "Copy Artifact", 4, "Chaos Orb", 4, "Stasis", 4, "Recall", 4,
                "Black Vise", 4, "Mox Sapphire", 4, "Fellwar Stone", 4, "Mishra's Factory", 4, "Sol Ring", 4);
        playPowerGames(deck, deck, 0, Set.of("PAY_COST", "COPY_ARTIFACT", "ORB_GENTLEMAN", "ORB_DRAW", "ORB_AIM", "ORB_REAL", "ORB_HIT"));
    }

    /** In gentleman blackjack nobody knows the other player's cards before they have finished drawing. */
    private boolean assertBlackjackIsFair() {
        JsonNode anna = view("anna").get("blackjack"), bo = view("bo").get("blackjack");
        String player = view("anna").get("phase").asString().equals("FINISHED") ? null : decider();
        if (player == null || anna.isNull() || !anna.get("gentleman").asBoolean() || !view(player).get("decision").get("kind").asString().equals("ORB_DRAW")) {
            assertEquals(anna, bo);
            assertFalse(anna.toString().contains("?"));
            return false;
        }
        String id = view(player).get("you").asString();
        JsonNode own = view(player).get("blackjack"), others = view(other(player)).get("blackjack");
        assertFalse(own.toString().contains("?"));
        assertFalse(others.get("totals").has(id));
        assertEquals(own.get("hands").get(id).size(), others.get("hands").get(id).size());
        for (JsonNode card : others.get("hands").get(id)) assertEquals("?", card.asString());
        for (JsonNode card : own.get("hands").get(id)) assertFalse(latest.get(other(player)).toString().contains(card.asString()));
        return true;
    }

    @Test
    void fallingStarIsPlayedOverTheNetwork() {
        Map<String, Integer> deck = Map.of("Mountain", 24, "Falling Star", 4, "Hill Giant", 4, "Mons's Goblin Raiders", 4, "Ironclaw Orcs", 4,
                "Sol Ring", 4, "Mox Ruby", 4, "Gray Ogre", 4, "Hurloon Minotaur", 4, "Uthden Troll", 4);
        playPowerGames(deck, deck, 2, Set.of("ORB_GENTLEMAN", "ORB_DRAW", "ORB_AIM", "HIDDEN_HAND"));
    }

    /** Plays whole games, and then until every wanted kind of choice has been answered. */
    private void playPowerGames(Map<String, Integer> anna, Map<String, Integer> bo, int games, Set<String> wanted) {
        Set<String> kinds = new TreeSet<>();
        for (int seed = 0; seed < games || seed < 40 && !kinds.containsAll(wanted); seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            if (seed % 2 == 0) start(anna, bo); else startAutomatic(anna, bo);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                String kind = decision.get("kind").asString();
                kinds.add(kind);
                // A camera is only shown while a real card is flipped, and only to the opponent.
                assertEquals(kind.equals("ORB_HIT") ? Optional.of(other(player)) : Optional.empty(), dispatcher.seesFlipOf(player));
                assertEquals(Optional.empty(), dispatcher.seesFlipOf(other(player)));
                if (seed >= games && kinds.containsAll(wanted)) return;
                long revision = view(player).get("revision").asLong();
                Map<String, ?> answer = kind.equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random);
                // Both players must agree before a card is flipped for real. By chance alone, one run in 35 never saw it.
                String you = view(player).get("you").asString();
                if (wanted.contains("ORB_HIT") && random.nextBoolean()) {
                    if (kind.equals("ORB_REAL")) answer = Map.of("action", "CHOOSE", "cards", texts(decision.get("options")));
                    if (kind.equals("ORB_GENTLEMAN") && texts(decision.get("options")).contains(you)) answer = Map.of("action", "CHOOSE", "cards", List.of(you));
                }
                accept(player, answer);
                if (assertBlackjackIsFair()) kinds.add("HIDDEN_HAND");
                if (commands % 20 == 0 && view("anna").get("phase").asString().equals("PLAYING")) {
                    assertError("STALE_REVISION", send(player, "DECIDE", answer, revision));
                    for (String each : List.of("anna", "bo")) {
                        assertEquals(view(each), send(each, "SYNC", null, null).get("payload").get("view"));
                    }
                }
            }
        }
        assertTrue(kinds.containsAll(wanted), kinds.toString());
    }

    /** Only its controller is told what a creature cast with Illusionary Mask really is, until it is turned up or leaves. */
    @Test
    void aFaceDownCreatureIsSecretOverTheNetwork() {
        Map<String, Integer> deck = Map.of("Forest", 24, "Illusionary Mask", 4, "Llanowar Elves", 4, "Grizzly Bears", 4, "Scryb Sprites", 4,
                "Sol Ring", 4, "Mox Emerald", 4, "Black Lotus", 4, "War Mammoth", 4, "Icy Manipulator", 4);
        Set<String> events = new TreeSet<>();
        boolean seen = false;
        for (int seed = 0; seed < 25 && !(seen && events.contains("TURNED_FACE_UP")); seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            Map<String, Set<String>> hands = new HashMap<>(Map.of("anna", new HashSet<>(), "bo", new HashSet<>()));
            follow(hands, events);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                assertHandsAreSecret();
                follow(hands, events);
                if (view("anna").get("phase").asString().equals("FINISHED")) break;
                for (String each : List.of("anna", "bo")) {
                    String you = view(each).get("you").asString();
                    List<JsonNode> cards = new ArrayList<>();
                    view(each).get("players").forEach(one -> one.get("battlefield").forEach(cards::add));
                    view(each).get("stack").forEach(one -> { if (!one.get("card").isNull()) cards.add(one.get("card")); });
                    for (JsonNode card : cards) {
                        if (!card.get("name").asString().equals("Face-down creature")) continue;
                        seen = true;
                        assertEquals(card.get("controllerId").asString().equals(you), card.get("rulesText").asString().startsWith("This is "));
                    }
                }
            }
        }
        assertTrue(seen && events.contains("TURNED_FACE_UP"), events.toString());
    }

    @Test
    void theLimitOnADecisionHasRoomForEveryAbility() {
        int longest = CATALOG.all().stream().flatMap(card -> card.abilities().stream()).mapToInt(String::length).max().orElseThrow();
        assertTrue(longest * 2 < PlayerDecision.LONGEST_ABILITY, "The longest has " + longest);
        assertThrows(IllegalArgumentException.class, () -> new PlayerDecision(PlayerDecision.Action.USE_ABILITY, null, null, null, null, null, null, null,
                "x".repeat(PlayerDecision.LONGEST_ABILITY + 1), null, null, null, null, null, null));
    }

    /**
     * The strongest test of secrecy: in the middle of a game, all cards that a player cannot see become other cards. If anything at all changes
     * in what is sent to the player, it tells something about them.
     */
    @Test
    void nothingAPlayerIsSentDependsOnCardsTheyCannotSee() throws Exception {
        List<Set<String>> colors = List.of(Set.of("U", "B", "R"), Set.of("W", "G", "R"), Set.of("U", "W", "B"), Set.of("B", "G", "U"));
        List<String[]> lands = List.of(new String[]{"Island", "Swamp"}, new String[]{"Plains", "Forest"}, new String[]{"Plains", "Island"}, new String[]{"Swamp", "Forest"});
        java.lang.reflect.Field field = GameRoom.class.getDeclaredField("state");
        field.setAccessible(true);
        int compared = 0, games = Integer.getInteger("secrecy.games", 4);
        // Cards that have been somewhere else than in a hand or a library, or have been shown.
        Set<String> known = new HashSet<>();
        // How many times each card had moved after the former command.
        Map<UUID, Long> moves = new HashMap<>();
        Map<String, Integer> found = new TreeMap<>();
        for (int seed = Integer.getInteger("secrecy.from", 0), end = seed + games; seed < end; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            int one = seed % 4, two = (seed + 1) % 4;
            ruleset = seed % 2 == 0 ? Ruleset.ATLANTIC : Ruleset.SWEDISH;
            startAutomatic(deck(colors.get(one), lands.get(one)[0], lands.get(one)[1]), deck(colors.get(two), lands.get(two)[0], lands.get(two)[1]));
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED") && commands < 1_500; commands++) {
                String player = decider();
                JsonNode decision = view(player).get("decision");
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                if (view("anna").get("phase").asString().equals("FINISHED")) break;
                GameRoom room = lobby.roomOf("anna").orElseThrow();
                GameState real = (GameState) field.get(room);
                // The games that wait for a subgame to end lie open too.
                for (GameState game = real; game != null; game = game.scheduled().outer()) {
                    for (CardInstance card : game.cardInstances().values()) if (card.zone() != Zone.HAND && card.zone() != Zone.LIBRARY) known.add(card.instanceId().toString());
                }
                // A card can be played and be hidden again after one command: with Shahrazad, a land and Ankh of Mishra can end the subgame, and all of it
                // goes back to the library. What is sent is not enough to say so. The game itself must also have moved the card twice.
                for (String viewer : List.of("anna", "bo")) for (JsonNode message : received.get(viewer)) for (JsonNode event : message.path("payload").path("events")) {
                    if (!event.path("type").asString("").equals("CARD_MOVED") || !List.of("STACK", "BATTLEFIELD", "GRAVEYARD", "EXILE").contains(event.path("to").asString(""))) continue;
                    // Which card it was is only left out when it is exiled face down, such as with Knowledge Vault.
                    if (event.path("cardId").asString("").isEmpty()) {
                        if (!event.get("to").asString().equals("EXILE")) found.merge("A card without an id went to " + event.get("to").asString(), 1, Integer::sum);
                        continue;
                    }
                    CardInstance card = real.cardInstances().get(UUID.fromString(event.get("cardId").asString()));
                    if (card != null && card.zoneChangeCount() >= moves.getOrDefault(card.instanceId(), Long.MAX_VALUE - 2) + 2) known.add(card.instanceId().toString());
                }
                real.cardInstances().forEach((id, card) -> moves.put(id, card.zoneChangeCount()));
                for (String viewer : List.of("anna", "bo")) for (JsonNode message : received.get(viewer)) {
                    for (JsonNode event : message.path("payload").path("events")) if (event.path("type").asString("").equals("CARD_REVEALED")) known.add(event.get("cardId").asString());
                    // Such as with Field of Dreams or Revelation in play, which show these cards to everybody.
                    for (JsonNode seat : message.path("payload").path("view").path("players")) for (String shown : List.of("topCard", "revealed")) {
                        java.util.regex.Matcher id = UUIDS.matcher(seat.path(shown).toString());
                        while (id.find()) known.add(id.group());
                    }
                    // Such as with Glasses of Urza, which lets one player look at the hand of the other. The text of a card on the stack has to say so.
                    JsonNode asked = message.path("payload").path("view").path("decision");
                    boolean allowed = StreamSupport.stream(message.path("payload").path("view").path("stack").spliterator(), false)
                            .anyMatch(object -> CATALOG.find(nameIn(object)).map(card -> card.oracleText().toLowerCase(Locale.ROOT)).filter(rules -> rules.contains("look at") || rules.contains("reveal")).isPresent());
                    if (!asked.isMissingNode() && !asked.isNull() && allowed) UUIDS.matcher(asked.toString()).results().forEach(id -> known.add(viewer + id.group()));
                    String text = message.toString(), you = message.path("payload").path("view").path("you").asString("");
                    java.util.regex.Matcher id = UUIDS.matcher(text);
                    while (id.find()) {
                        CardInstance card = known.contains(id.group()) || known.contains(viewer + id.group()) ? null : real.cardInstances().get(UUID.fromString(id.group()));
                        if (card != null && !you.isEmpty() && !card.ownerId().value().toString().equals(you)) {
                            String moved = StreamSupport.stream(received.get(viewer).spliterator(), false).flatMap(sent -> StreamSupport.stream(sent.path("payload").path("events").spliterator(), false))
                                    .filter(event -> event.toString().contains(card.instanceId().toString())).map(event -> event.path("type").asString("") + " " + event.path("from").asString("") + ">" + event.path("to").asString("")).toList().toString();
                            found.merge("The id of a hidden card: " + real.cardDefinitions().get(card.cardDefinitionId()).name() + " in " + card.zone() + " " + moved + " " + text.substring(Math.max(0, id.start() - 160), id.start()), 1, Integer::sum);
                        }
                    }
                }
                if (!Boolean.getBoolean("secrecy.quick")) for (String viewer : List.of("anna", "bo")) {
                    String before = json.writeValueAsString(withoutClock(room.view(viewer)));
                    field.set(room, withOtherHiddenCards(real, room.view(viewer), before, random));
                    String after = json.writeValueAsString(withoutClock(room.view(viewer)));
                    field.set(room, real);
                    compared++;
                    if (!before.equals(after)) found.merge(difference(json.readTree(before), json.readTree(after), ""), 1, Integer::sum);
                }
            }
            endGame();
        }
        assertEquals(Map.of(), found);
        assertTrue(compared > 100 || Boolean.getBoolean("secrecy.quick"), "Compared " + compared);
    }

    /** Somebody who writes their own messages gets no further than somebody who uses the page: what is refused changes nothing, and nothing makes the server stumble. */
    @Test
    void messagesFromACheaterAreRefusedAndChangeNothing() throws Exception {
        List<Set<String>> colors = List.of(Set.of("U", "B", "R"), Set.of("W", "G", "R"), Set.of("U", "W", "B"), Set.of("B", "G", "U"));
        List<String[]> lands = List.of(new String[]{"Island", "Swamp"}, new String[]{"Plains", "Forest"}, new String[]{"Plains", "Island"}, new String[]{"Swamp", "Forest"});
        java.lang.reflect.Field field = GameRoom.class.getDeclaredField("state");
        field.setAccessible(true);
        Map<String, Integer> wrong = new TreeMap<>();
        int refused = 0, accepted = 0, games = Integer.getInteger("cheater.games", 2);
        for (int seed = Integer.getInteger("cheater.from", 0), end = seed + games; seed < end; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            int one = seed % 4, two = (seed + 1) % 4;
            ruleset = seed % 2 == 0 ? Ruleset.ATLANTIC : Ruleset.SWEDISH;
            startAutomatic(deck(colors.get(one), lands.get(one)[0], lands.get(one)[1]), deck(colors.get(two), lands.get(two)[0], lands.get(two)[1]));
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED") && commands < 600; commands++) {
                GameRoom room = lobby.roomOf("anna").orElseThrow();
                for (int tries = 0; tries < 4 && !view("anna").get("phase").asString().equals("FINISHED"); tries++) {
                    GameState before = (GameState) field.get(room);
                    String cheater = random.nextBoolean() ? "anna" : "bo";
                    Map<String, Object> message = nonsense(before, view(cheater).get("decision"), random);
                    long start = System.nanoTime();
                    JsonNode answer = decide(cheater, message);
                    long millis = (System.nanoTime() - start) / 1_000_000;
                    if (millis > 3_000) wrong.merge("Took " + millis + " ms: " + message.get("action"), 1, Integer::sum);
                    GameState after = (GameState) field.get(room);
                    if (answer != null && answer.get("type").asString().equals("ERROR")) {
                        refused++;
                        if (answer.get("code").asString().equals("INTERNAL_ERROR")) wrong.merge("Stumbled over " + message, 1, Integer::sum);
                        if (before != after) wrong.merge("Changed by a refused " + message.get("action"), 1, Integer::sum);
                    } else {
                        accepted++;
                    }
                    // Shahrazad: the cards that are not in the library wait outside the other game.
                    if (org.osswe.mtg.engine.RulesSequencer.subgames(before) == org.osswe.mtg.engine.RulesSequencer.subgames(after)) for (PlayerId player : after.players().keySet()) {
                        long cards = after.cardInstances().values().stream().filter(card -> card.ownerId().equals(player) && !card.token()).count();
                        long first = before.cardInstances().values().stream().filter(card -> card.ownerId().equals(player) && !card.token()).count();
                        if (cards != first) wrong.merge("Cards went from " + first + " to " + cards + " by " + message.get("action"), 1, Integer::sum);
                    }
                }
                if (view("anna").get("phase").asString().equals("FINISHED")) break;
                String player = decider();
                JsonNode decision = view(player).get("decision");
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
            }
            endGame();
        }
        // Abilities that have been read are remembered for good, so nobody may add their own.
        java.lang.reflect.Field parsed = Class.forName("org.osswe.mtg.engine.ActivatedAbility").getDeclaredField("PARSED");
        parsed.setAccessible(true);
        for (Object key : ((Map<?, ?>) parsed.get(null)).keySet()) if (key.toString().contains("draw:77:")) wrong.merge("Remembered " + key, 1, Integer::sum);
        assertEquals(Map.of(), wrong);
        assertTrue(refused > 200 && accepted > 0, refused + " refused, " + accepted + " accepted");
    }

    /** A decision put together at random, often with the ids of real cards, also those that the sender should not know. */
    private static Map<String, Object> nonsense(GameState state, JsonNode decision, Random random) {
        List<String> ids = new ArrayList<>(state.cardInstances().keySet().stream().map(UUID::toString).sorted().toList());
        state.stack().forEach(object -> ids.add(object.objectId().toString()));
        state.players().keySet().forEach(player -> ids.add(player.value().toString()));
        ids.add(new UUID(random.nextLong(), random.nextLong()).toString());
        java.util.function.Supplier<String> id = () -> pick(ids, random);
        List<String> numbers = List.of("-1", "0", "1", "2", "7", "2147483647", "-2147483648");
        List<String> texts = List.of("", "{G}", "{R}{R}{R}", "{X}", "{T}: Add {G}.", "W", "}{", "{1000000000}", "\u0000", "{T}: Draw three cards.",
                "activated:tap::draw:77:", "spell:damage:any:20", "spell:draw:77:", "spell:x");
        // Abilities that are really there, for another card.
        List<String> abilities = state.cardDefinitions().values().stream().flatMap(card -> card.abilities().stream()).sorted().toList();
        Map<String, Object> message = new HashMap<>();
        message.put("action", pick(List.of(PlayerDecision.Action.values()), random).name());
        if (random.nextInt(5) > 0) message.put("cardId", id.get());
        if (random.nextInt(2) == 0) message.put("targetId", id.get());
        if (random.nextInt(3) == 0) message.put("x", Integer.valueOf(pick(numbers, random)));
        if (random.nextInt(4) == 0) message.put("mana", pick(texts, random));
        if (random.nextInt(3) == 0) message.put("ability", abilities.isEmpty() || random.nextInt(3) == 0 ? pick(texts, random) : pick(abilities, random));
        if (random.nextInt(2) == 0) message.put("cards", Stream.generate(id).limit(random.nextInt(4)).toList());
        if (random.nextInt(4) == 0) message.put("moreTargets", Stream.generate(id).limit(random.nextInt(4)).toList());
        if (random.nextInt(5) == 0) message.put("bands", List.of(Stream.generate(id).limit(random.nextInt(4)).toList()));
        if (random.nextInt(4) == 0) message.put("blocks", Map.of(id.get(), id.get()));
        if (random.nextInt(5) == 0) message.put("moreBlocks", Map.of(id.get(), Stream.generate(id).limit(random.nextInt(4)).toList()));
        if (random.nextInt(4) == 0) message.put("damage", Map.of(id.get(), Map.of(id.get(), Integer.valueOf(pick(numbers, random)))));
        if (random.nextInt(6) == 0) message.put("always", random.nextBoolean());
        // Half of them are about something that could be chosen right now, so that they get further in.
        if (decision != null && !decision.isNull() && random.nextBoolean()) {
            List<String> close = new ArrayList<>();
            java.util.regex.Matcher found = UUIDS.matcher(decision.toString());
            while (found.find()) close.add(found.group());
            if (!close.isEmpty()) {
                message.put("cardId", pick(close, random));
                if (random.nextBoolean()) message.put("targetId", pick(close, random));
                if (random.nextBoolean()) message.put("cards", List.of(pick(close, random), pick(close, random)));
            }
        }
        return message;
    }

    /** What the first card in an object on the stack is called. */
    private static String nameIn(JsonNode object) {
        List<String> names = object.findValuesAsString("name");
        return names.isEmpty() ? "" : names.getFirst();
    }

    private JsonNode withoutClock(GameView view) {
        tools.jackson.databind.node.ObjectNode tree = json.valueToTree(view);
        tree.remove("clock");
        // It belongs to the very state that the mana was made in, which this test has replaced.
        if (tree.get("decision") instanceof tools.jackson.databind.node.ObjectNode decision) decision.remove("undoMana");
        return tree;
    }

    private static String difference(JsonNode one, JsonNode two, String path) {
        if (one.isObject() && two.isObject()) for (String name : one.propertyNames()) if (!one.get(name).equals(two.get(name))) return difference(one.get(name), two.path(name), path + "." + name);
        if (one.isArray() && two.isArray() && one.size() == two.size()) for (int i = 0; i < one.size(); i++) if (!one.get(i).equals(two.get(i))) return difference(one.get(i), two.get(i), path + "[]");
        return path + ": " + one.toString().substring(0, Math.min(200, one.toString().length())) + " / " + two.toString().substring(0, Math.min(200, two.toString().length()));
    }

    /** Every card in the opponent's hand and in both libraries becomes a random other card, unless the player is shown it just now. */
    private static GameState withOtherHiddenCards(GameState state, GameView view, String shown, Random random) {
        List<UUID> definitions = state.cardDefinitions().values().stream().filter(card -> card.manaCost() != null && !card.typeLine().startsWith("Token") && !card.name().equals("Face-down creature"))
                .map(CardDefinition::oracleId).sorted().toList();
        PlayerId viewer = new PlayerId(view.you());
        // Whoever searches their library may know which cards in it cannot be chosen.
        boolean searches = view.decision() != null && !view.decision().cards().isEmpty();
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        state.players().forEach((id, player) -> Stream.concat(id.equals(viewer) ? Stream.of() : player.hand().stream(), searches ? Stream.of() : player.library().stream())
                .filter(card -> !shown.contains(card.toString())).forEach(card -> {
                    CardInstance old = cards.get(card);
                    cards.put(card, new CardInstance(card, pick(definitions, random), old.ownerId(), old.controllerId(), old.zone(), false, 0, old.counters(), old.zoneChangeCount()));
                }));
        return new GameState(state.gameId(), state.revision(), state.turnNumber(), state.activePlayerId(), state.step(), state.status(), state.players(), state.cardDefinitions(), cards, state.stack(),
                state.priority(), state.normalDrawPerformedThisTurn(), state.turnStartRevisions(), state.combat(), state.untilEndOfTurn(), state.scheduled());
    }

    /** A card in a hand must not be named by the attack it was taken out of. */
    @Test
    void anAttackerThatIsReturnedToTheHandIsNoLongerShownAsAttacking() {
        Map<String, Integer> deck = Map.of("Island", 24, "Flying Men", 4, "Merfolk of the Pearl Trident", 4, "Phantom Monster", 4, "Air Elemental", 4,
                "Unsummon", 4, "Mox Sapphire", 4, "Sol Ring", 4, "Wall of Air", 4, "Prodigal Sorcerer", 4);
        int returned = 0;
        for (int seed = 0; seed < 25 && returned < 3; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            while (!view("anna").get("phase").asString().equals("FINISHED") && returned < 3) {
                String player = decider();
                JsonNode view = view(player), decision = view.get("decision");
                Set<String> attackers = new HashSet<>();
                view.get("attacks").forEach(attack -> attackers.add(attack.get("attackerId").asString()));
                Set<String> unsummons = new HashSet<>();
                view.get("hand").forEach(card -> { if (card.get("name").asString().equals("Unsummon")) unsummons.add(card.get("id").asString()); });
                Map<String, ?> answer = null;
                for (JsonNode action : decision.get("actions")) {
                    Optional<String> target = texts(action.get("targets")).stream().filter(attackers::contains).findFirst();
                    if (target.isPresent() && action.get("kind").asString().equals("CAST")) {
                        answer = Map.of("action", "CAST", "cardId", action.get("cardId").asString(), "targetId", target.get());
                    }
                }
                if (answer != null) returned++;
                if (answer == null) answer = decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random);
                // They are kept for an attack.
                if (unsummons.contains(String.valueOf(answer.get("cardId"))) && attackers.isEmpty()) answer = Map.of("action", "PASS");
                accept(player, answer);
                assertHandsAreSecret();
            }
        }
        assertEquals(3, returned);
    }

    /** A token that dies is not kept anywhere, and the game must go on in the middle of its combat. */
    @Test
    void aTokenCanDieInCombat() {
        Map<String, Integer> deck = Map.of("Island", 26, "The Hive", 4, "Sol Ring", 4, "Black Lotus", 4, "Mox Sapphire", 4, "Mox Jet", 4, "Mox Ruby", 4, "Mox Pearl", 4,
                "Flying Men", 4, "Phantom Monster", 2);
        int died = 0;
        for (int seed = 0; seed < 60 && died < 3; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED") && died < 3; commands++) {
                assertTrue(commands < 5_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                if (view("anna").get("phase").asString().equals("FINISHED")) break;
                if (!Set.of("DECLARE_BLOCKERS", "COMBAT_DAMAGE").contains(view("anna").get("step").asString())) continue;
                org.osswe.mtg.game.GameState state = SavedGame.fromJson(saved.get(UUID.fromString(gameId))).state();
                if (state.combat() != null && java.util.stream.Stream.concat(state.combat().attackers().stream(), state.combat().blocks().keySet().stream())
                        .anyMatch(fighter -> !state.cardInstances().containsKey(fighter.instanceId()))) died++;
            }
        }
        assertEquals(3, died);
    }

    /** Knowledge Vault exiles cards face down. Nobody may recognize them, not even from their ids, and their owner only when they reach the hand. */
    @Test
    void cardsExiledFaceDownAreSecretOverTheNetwork() {
        Map<String, Integer> deck = Map.of("Island", 24, "Knowledge Vault", 4, "Sol Ring", 4, "Mox Sapphire", 4, "Air Elemental", 4, "Timetwister", 4,
                "Merfolk of the Pearl Trident", 4, "Flying Men", 4, "Phantom Monster", 4, "Unsummon", 4);
        int piled = 0, taken = 0;
        for (int seed = 0; seed < 25 && (piled < 20 || taken < 3); seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED") && (piled < 20 || taken < 3); commands++) {
                assertTrue(commands < 5_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                assertHandsAreSecret();
                if (view("anna").get("phase").asString().equals("FINISHED")) break;
                org.osswe.mtg.game.GameState state = SavedGame.fromJson(saved.get(UUID.fromString(gameId))).state();
                Set<String> shown = new HashSet<>();
                for (JsonNode one : view("anna").get("players")) for (JsonNode card : one.get("exile")) {
                    if (card.get("name").asString().equals("Face-down card")) assertTrue(shown.add(card.get("id").asString()), "Each card has its own id");
                }
                int hidden = 0;
                for (org.osswe.mtg.game.CardInstance card : state.cardInstances().values()) {
                    if (card.zone() != org.osswe.mtg.game.Zone.EXILE || card.counters("note:face_down") == 0) continue;
                    hidden++;
                    for (String each : List.of("anna", "bo")) {
                        assertFalse(latest.get(each).toString().contains(card.instanceId().toString()), "A face-down card can be recognized by " + each);
                    }
                }
                assertEquals(hidden, shown.size());
                piled += hidden;
                for (JsonNode message : received.get("anna")) for (JsonNode event : message.get("payload").get("events")) {
                    if (event.get("from").asString("").equals("EXILE") && event.get("to").asString("").equals("HAND")) taken++;
                }
            }
        }
        assertTrue(piled >= 20 && taken >= 3, piled + " and " + taken);
    }

    /** Word of Command shows a hand to the other player, but only while they choose from it, and lets them answer for its owner. */
    @Test
    void anotherPlayersHandIsOnlyShownWhileAWordOfCommandIsAnswered() {
        Map<String, Integer> commander = Map.of("Swamp", 24, "Word of Command", 4, "Dark Ritual", 4, "Drain Life", 4,
                "Terror", 4, "Sacrifice", 4, "Black Knight", 4, "Mind Twist", 4, "Drudge Skeletons", 4, "Sol Ring", 4);
        Map<String, Integer> commanded = Map.of("Swamp", 36, "Demonic Tutor", 4, "Drain Life", 4, "Terror", 4, "Mind Twist", 4, "Dark Ritual", 4, "Sacrifice", 4);
        int shown = 0, searchedForAnother = 0;
        for (int seed = 0; seed < 25 && (shown < 5 || searchedForAnother == 0); seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(commander, commanded);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED") && (shown < 5 || searchedForAnother == 0); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                String tutor = null;
                if (!decision.get("cards").isEmpty()) {
                    String owner = decision.get("cards").get(0).get("ownerId").asString(), you = view(player).get("you").asString();
                    if (!owner.equals(you)) {
                        shown++;
                        if (decision.get("kind").asString().equals("SEARCH_LIBRARY")) searchedForAnother++;
                        else for (JsonNode card : decision.get("cards")) if (card.get("name").asString().equals("Demonic Tutor") && texts(decision.get("options")).contains(card.get("id").asString())) tutor = card.get("id").asString();
                    }
                }
                // Bo only plays lands, so that there is mana for Anna to use.
                JsonNode land = null;
                for (JsonNode action : decision.get("actions")) if (action.get("kind").asString().equals("PLAY_LAND")) land = action;
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? player.equals("anna") ? act(decision, random)
                        : land == null ? Map.of("action", "PASS") : Map.of("action", "PLAY_LAND", "cardId", land.get("cardId").asString())
                        : tutor != null ? Map.of("action", "CHOOSE", "cards", List.of(tutor)) : simpleAnswer(decision, random));
                assertHandsAreSecret();
            }
        }
        assertTrue(shown >= 5 && searchedForAnother > 0, shown + " and " + searchedForAnother);
    }

    /** A player who wants the same order every time is not asked again, and the server uses that order. */
    @Test
    void aChosenOrderOfTriggersCanBeKept() {
        Map<String, Integer> deck = Map.of("Mountain", 52, "Copper Tablet", 4, "The Rack", 4);
        List<String> wanted = List.of("Copper Tablet", "The Rack");
        Set<Integer> turns = new HashSet<>();
        for (int seed = 0; seed < 40 && turns.size() < 4; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            turns.clear();
            start(deck, Map.of("Mountain", 60));
            Set<Set<String>> known = new HashSet<>();
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED") && turns.size() < 4; commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode view = view(player), decision = view.get("decision");
                if (decision.get("kind").asString().equals("ORDER_TRIGGERS")) {
                    Map<String, String> labels = new HashMap<>();
                    decision.get("labels").properties().forEach(entry -> labels.put(entry.getKey(), entry.getValue().asString()));
                    assertTrue(known.add(Set.copyOf(labels.values())), "Asked again");
                    List<String> order = texts(decision.get("options")).stream().sorted(Comparator.comparing(id -> wanted.indexOf(labels.get(id).split(":")[0]))).toList();
                    accept(player, Map.of("action", "CHOOSE", "cards", order, "always", true));
                    continue;
                }
                List<String> stack = new ArrayList<>();
                for (JsonNode object : view.get("stack")) stack.addFirst(object.get("card").get("name").asString());
                if (new HashSet<>(stack).equals(Set.copyOf(wanted)) && view.get("step").asString().equals("UPKEEP")) {
                    assertEquals(stack.stream().sorted(Comparator.comparing(wanted::indexOf)).toList(), stack);
                    turns.add(view.get("turn").asInt());
                }
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
            }
        }
        assertTrue(turns.size() >= 4);
    }

    /** The server is restarted after the dice, before anybody has a card. */
    @Test
    void whoeverWonTheRollCanStillChooseAfterARestart() {
        for (String choice : List.of("PLAY_FIRST", "DRAW_FIRST")) {
            JsonNode created = send("anna", "CREATE_GAME", Map.of("deck", Map.of("Mountain", 60)), null);
            gameId = created.get("gameId").asString();
            assertNull(send("bo", "JOIN_GAME", Map.of("deck", Map.of("Forest", 60)), null));
            restart();
            String winner = decider();
            assertEquals("PLAY_OR_DRAW", view(winner).get("decision").get("kind").asString());
            assertTrue(view(winner).get("hand").isEmpty() && view(other(winner)).get("hand").isEmpty());
            accept(winner, Map.of("action", choice));
            assertEquals(view(choice.equals("PLAY_FIRST") ? winner : other(winner)).get("you"), view(winner).get("activePlayer"));
            assertEquals(7, view(winner).get("hand").size());
            restart();
            assertNull(send("anna", "CONCEDE", null, null));
        }
    }

    /** The sideboard of the deck is what Ring of Ma'rûf finds, also after a restart. The opponent only sees that the hand grows. */
    @Test
    void theRingFetchesACardFromTheSideboard() {
        JsonNode created = send("anna", "CREATE_GAME", Map.of("deck", legal(Map.of("Mountain", 56, "Ring of Ma'rûf", 4)), "sideboard", Map.of("Shatter", 2, "Flashfires", 1)), null);
        assertEquals("GAME_CREATED", created.get("type").asString(), created.toString());
        gameId = created.get("gameId").asString();
        assertNull(send("bo", "JOIN_GAME", Map.of("deck", Map.of("Forest", 60)), null));
        automate("anna", List.of(), List.of(), false, true);
        for (int commands = 0; ; commands++) {
            assertTrue(commands < 5_000, "The Ring was never used");
            String player = decider();
            JsonNode decision = view(player).get("decision");
            if (decision.get("kind").asString().equals("CHOOSE_OPTION")) break;
            List<JsonNode> actions = StreamSupport.stream(decision.get("actions").spliterator(), false).toList();
            // It replaces a draw later in the same turn.
            boolean upkeep = view(player).get("step").asString().equals("UPKEEP") && view(player).get("activePlayer").equals(view(player).get("you"));
            JsonNode next = Stream.of(upkeep ? "USE_ABILITY" : "CAST", "CAST", "PLAY_LAND").flatMap(kind -> actions.stream().filter(action -> action.get("kind").asString().equals(kind))).findFirst().orElse(null);
            Map<String, Object> answer = new HashMap<>(Map.of("action", "PASS"));
            if (next != null) {
                answer.putAll(Map.of("action", next.get("kind").asString(), "cardId", next.get("cardId").asString()));
                for (String key : List.of("mana", "ability")) if (!next.get(key).isNull()) answer.put(key, next.get(key).asString());
            }
            accept(player, decision.get("kind").asString().equals("PRIORITY") ? answer : simpleAnswer(decision, new Random(commands)));
        }
        restart();
        assertEquals("anna", decider());
        Map<String, String> names = new HashMap<>();
        view("anna").get("decision").get("labels").properties().forEach(entry -> names.put(entry.getValue().asString(), entry.getKey()));
        assertEquals(Set.of("Shatter", "Flashfires"), names.keySet());
        int before = view("bo").get("players").get(1).get("handSize").asInt();
        accept("anna", Map.of("action", "CHOOSE", "cards", List.of(names.get("Flashfires"))));
        assertTrue(StreamSupport.stream(view("anna").get("hand").spliterator(), false).anyMatch(card -> card.get("name").asString().equals("Flashfires")));
        assertEquals(before + 1, view("bo").get("players").get(1).get("handSize").asInt());
        assertFalse(received.get("bo").toString().contains("Flashfires"));
        restart();
    }

    /** Whole games with a game inside the game. Conceding the inner game does not end the outer one. */
    @Test
    void aSubgameCanBePlayedAndConcededOverTheNetwork() {
        Map<String, Integer> deck = Map.of("Plains", 24, "Shahrazad", 4, "Savannah Lions", 4, "White Knight", 4, "Mesa Pegasus", 4,
                "Sol Ring", 4, "Mox Pearl", 4, "Black Lotus", 4, "Holy Strength", 4, "Swords to Plowshares", 4);
        Set<String> events = new TreeSet<>();
        int deepest = 0, conceded = 0, finished = 0;
        for (int seed = 0; seed < 25 && (finished < 2 || conceded == 0 || deepest < 1); seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            Map<String, Set<String>> hands = new HashMap<>(Map.of("anna", new HashSet<>(), "bo", new HashSet<>()));
            follow(hands, events);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                int depth = view("anna").get("subgame").asInt();
                assertEquals(depth, view("bo").get("subgame").asInt());
                deepest = Math.max(deepest, depth);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                if (depth > 0 && random.nextInt(60) == 0) {
                    received.values().forEach(List::clear);
                    assertNull(send(player, "CONCEDE", null, null));
                    conceded++;
                    assertEquals(depth - 1, view("anna").get("subgame").asInt());
                } else {
                    accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                }
                assertHandsAreSecret();
                follow(hands, events);
            }
            if (deepest > 0) finished++;
        }
        assertTrue(deepest > 0 && conceded > 0 && events.containsAll(Set.of("SUBGAME_BEGAN", "SUBGAME_LOST", "SUBGAME_ENDED")), events.toString());
    }

    /** What was chosen for a permanent is open information. */
    @Test
    void bothPlayersSeeTheChosenColor() {
        Map<String, Integer> deck = Map.of("Mountain", 20, "Plains", 20, "Mox Ruby", 4, "Mox Pearl", 4, "Black Lotus", 4, "Jihad", 4, "Psychic Allergy", 4);
        String seen = null;
        for (int seed = 0; seed < 40 && seen == null; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            for (int commands = 0; seen == null && !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                for (JsonNode owner : view("anna").get("players")) for (JsonNode card : owner.get("battlefield")) {
                    // While nobody has priority, the color may still have to be chosen.
                    if (card.get("name").asString().equals("Jihad") && !view("anna").get("priority").isNull()) seen = card.get("id").asString();
                }
            }
        }
        assertNotNull(seen);
        for (String player : List.of("anna", "bo")) {
            for (JsonNode owner : view(player).get("players")) for (JsonNode card : owner.get("battlefield")) {
                if (card.get("id").asString().equals(seen)) assertTrue(card.get("rulesText").asString().contains("\nChosen color: "), card.toString());
            }
        }
    }

    @Test
    void theAbyssAsksTheActivePlayerOverTheNetwork() {
        Map<String, Integer> deck = new HashMap<>(Map.of("Swamp", 16, "Forest", 16, "The Abyss", 4, "Black Lotus", 4, "Mox Jet", 4));
        for (String creature : List.of("Grizzly Bears", "Llanowar Elves", "Scryb Sprites", "Black Knight", "Drudge Skeletons", "Juzám Djinn", "War Mammoth")) {
            deck.put(creature, 4);
        }
        for (int seed = 0; seed < 25; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            while (!view("anna").get("phase").asString().equals("FINISHED")) {
                String player = decider();
                JsonNode decision = view(player).get("decision");
                if (decision.get("kind").asString().equals("CHOOSE_UPKEEP_TARGET")) {
                    assertEquals(view(player).get("you"), view(player).get("activePlayer"));
                    String chosen = decision.get("options").get(0).asString();
                    accept(player, Map.of("action", "CHOOSE", "cards", List.of(chosen)));
                    // Another ability of the same upkeep, such as that of Juzám Djinn, can have to be put in order first.
                    for (JsonNode next = view(player).get("decision"); next.get("kind").asString().equals("ORDER_TRIGGERS"); next = view(player).get("decision")) {
                        accept(player, simpleAnswer(next, random));
                    }
                    assertTrue(view(player).get("stack").toString().contains(chosen));
                    return;
                }
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
            }
        }
        fail("The Abyss never asked");
    }

    /** Several connections of the same player send an answer at the same time; only one may count. */
    @Test
    void onlyOneOfSeveralSimultaneousCommandsIsAccepted() throws Exception {
        start(DECK, DECK);
        String player = decider();
        long revision = view(player).get("revision").asLong();
        try (var threads = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var ready = new java.util.concurrent.CountDownLatch(8);
            List<java.util.concurrent.Future<JsonNode>> answers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                answers.add(threads.submit(() -> {
                    ready.countDown();
                    ready.await();
                    return send(player, "DECIDE", Map.of("action", "KEEP"), revision);
                }));
            }
            int accepted = 0;
            for (var answer : answers) {
                if (answer.get() == null) accepted++;
                else assertError("STALE_REVISION", answer.get());
            }
            assertEquals(1, accepted);
        }
        assertEquals(view("anna").get("revision"), view("bo").get("revision"));
        assertEquals(view(player), send(player, "SYNC", null, null).get("payload").get("view"));
    }

    /**
     * The cards of a saved game can come in another order after a restart. Then the set of names in a view and the possible targets of an
     * action do too, and the server may suggest to tap another permanent that is just as good.
     */
    private static Object unordered(JsonNode value) {
        if (value.isObject()) {
            Map<String, Object> fields = new HashMap<>();
            boolean action = value.has("minimumTargets");
            // Mana cannot be taken back after a restart.
            value.properties().stream().filter(field -> !field.getKey().equals("undoMana")).forEach(field -> fields.put(field.getKey(), action && field.getKey().equals("taps") ? field.getValue().size()
                    : Set.of("colors", "abilities").contains(field.getKey()) || action && field.getKey().equals("targets") ? new HashSet<>(texts(field.getValue())) : unordered(field.getValue())));
            return fields;
        }
        return value.isArray() ? StreamSupport.stream(value.spliterator(), false).map(NetworkGameTest::unordered).toList() : value;
    }

    /** The server stops and starts again at any moment, and both players go on as if nothing had happened. */
    private void restart() {
        SavedGame before = SavedGame.fromJson(saved.get(UUID.fromString(gameId)));
        assertEquals(before, SavedGame.fromJson(before.toJson()));
        dispatcher = startServer();
        for (String player : List.of("anna", "bo")) {
            JsonNode view = send(player, "SYNC", null, null).get("payload").get("view");
            assertEquals(unordered(view(player)), unordered(view));
            assertTrue(view.get("decision").isNull() || view.get("decision").get("undoMana").isEmpty());
        }
    }

    @Test
    void gamesGoOnAfterTheServerIsRestartedAtAnyMoment() {
        Map<String, Integer> shahrazad = Map.of("Plains", 24, "Shahrazad", 4, "Savannah Lions", 4, "White Knight", 4, "Mesa Pegasus", 4,
                "Sol Ring", 4, "Mox Pearl", 4, "Black Lotus", 4, "Holy Strength", 4, "Swords to Plowshares", 4);
        ruleset = Ruleset.ATLANTIC;
        Map<String, Integer> varied = deck(Set.of("U", "B", "R"), "Island", "Swamp"), other = deck(Set.of("W", "G", "R"), "Plains", "Forest");
        int subgames = 0, openings = 0;
        for (int seed = 0; seed < 2 || seed < 25 && subgames == 0; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            if (seed % 2 == 0) startAutomatic(varied, other); else startAutomatic(shahrazad, shahrazad);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                // Every fourth decision is enough to stop at all kinds of moments, and much quicker.
                if (commands % 4 == 0) restart();
                if (view("anna").get("phase").asString().equals("OPENING_HANDS")) openings++;
                if (view("anna").get("subgame").asInt() > 0) subgames++;
                String player = decider();
                JsonNode decision = view(player).get("decision");
                accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                assertHandsAreSecret();
                if (commands % 50 == 0) lobby.roomOf("anna").orElseThrow().record();
            }
            assertTrue(saved.isEmpty(), "A finished game is not kept");
        }
        assertTrue(subgames > 0 && openings > 0);
    }

    @Test
    void aReportHasEverythingThatHappenedAndTheWholeTable() {
        start(DECK, DECK);
        String first = decider();
        accept(first, Map.of("action", "KEEP"));
        JsonNode record = json.readTree(SavedGame.JSON.writeValueAsString(lobby.roomOf("bo").orElseThrow().record()));
        assertEquals("PLAY_FIRST", record.get("history").get(0).get("decision").get("action").asString());
        JsonNode kept = record.get("history").get(1);
        assertEquals(first, kept.get("player").asString());
        assertEquals("KEEP", kept.get("decision").get("action").asString());
        assertEquals(gameId, record.get("now").get("gameId").asString());
        assertTrue(record.get("now").has("opening"));
    }

    @Test
    void aSavedGameThatCannotBeReadIsKeptAndDoesNotStopTheServer() {
        start(DECK, DECK);
        saved.put(UUID.randomUUID(), "{\"format\":0}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        dispatcher = startServer();
        assertEquals("GAME_SNAPSHOT", send("anna", "SYNC", null, null).get("type").asString());
        assertEquals(2, saved.size());
    }

    private void assertCannotClaim(String player) { assertError("ILLEGAL_ACTION", send(player, "CLAIM_WIN", null, null)); }

    @Test
    void theWinCanBeClaimedFromAPlayerWhoIsAway() {
        start(DECK, DECK);
        String slow = decider(), waiting = other(slow);
        connect(slow, false);
        JsonNode clock = latest.get(waiting + " clock");
        assertEquals("CLOCK", clock.get("type").asString());
        assertFalse(clock.get("payload").get("opponentConnected").asBoolean());
        assertEquals(180, clock.get("payload").get("claimIn").asInt());
        now = now.plusSeconds(100);
        assertCannotClaim(waiting);
        connect(slow, true);
        assertTrue(latest.get(waiting + " clock").get("payload").get("opponentConnected").asBoolean());
        connect(slow, false);
        now = now.plusSeconds(179);
        assertCannotClaim(waiting);
        now = now.plusSeconds(1);
        assertCannotClaim(slow);
        assertNull(send(waiting, "CLAIM_WIN", null, null));
        for (String player : List.of("anna", "bo")) {
            assertEquals("FINISHED", view(player).get("phase").asString());
            assertEquals(view(waiting).get("you"), view(player).get("winner"));
            assertTrue(view(player).get("clock").isNull());
        }
        assertCannotClaim(waiting);
    }

    @Test
    void whoeverReturnsFirstMustGiveTheOtherTimeToReturn() {
        start(DECK, DECK);
        String slow = decider(), waiting = other(slow);
        now = now.plusSeconds(90);
        connect(slow, false);
        connect(waiting, false);
        now = now.plus(Duration.ofMinutes(9));
        connect(waiting, true);
        assertCannotClaim(waiting);
        JsonNode clock = clock(waiting);
        assertEquals(180, clock.get("claimIn").asInt());
        assertEquals(4 * 60, clock.get("opponentsTime").asInt(), "The clock stands still while both are gone");
        now = now.plusSeconds(180);
        assertNull(send(waiting, "CLAIM_WIN", null, null));
    }

    private JsonNode clock(String player) { return send(player, "SYNC", null, null).get("payload").get("view").get("clock"); }

    /** Seconds left: free for this decision, saved by the player who decides, saved by the other. */
    private void assertTime(int free, int saved, int others) {
        JsonNode clock = clock(decider());
        assertEquals(List.of(free, saved, others, free + saved),
                Stream.of("freeTime", "yourTime", "opponentsTime", "claimIn").map(name -> clock.get(name).asInt()).toList());
    }

    /** Both players keep and pass until the turn begins, always within the free time. */
    private void quicklyUntilTurn(int turn) {
        for (int commands = 0; view("anna").get("turn").asInt() < turn || view("anna").get("phase").asString().equals("OPENING_HANDS"); commands++) {
            assertTrue(commands < 5000);
            now = now.plusSeconds(1);
            accept(decider(), simpleOrPass(view(decider()).get("decision")));
        }
    }

    @Test
    void quickTurnsSaveTimeUpToALimit() {
        start(Map.of("Mountain", 60), Map.of("Mountain", 60));
        String first = decider();
        quicklyUntilTurn(2);
        assertNotEquals(first, decider());
        assertTime(30, 300, 330);
        quicklyUntilTurn(3);
        assertTime(30, 330, 330);

        now = now.plusSeconds(29);
        assertTime(1, 330, 330);
        now = now.plusSeconds(51);
        assertTime(0, 280, 330);
        accept(first, simpleOrPass(view(first).get("decision")));
        quicklyUntilTurn(4);
        assertTime(30, 330, 280);
        quicklyUntilTurn(6);
        assertTime(30, 360, 310);

        quicklyUntilTurn(60);
        assertEquals(600, clock(first).get("yourTime").asInt());
        assertEquals(600, clock(other(first)).get("yourTime").asInt());
    }

    @Test
    void manySmallActionsInOneTurnDoNotGiveMoreAndMoreFreeTime() {
        start(Map.of("Mountain", 60), Map.of("Mountain", 60));
        quicklyUntilTurn(2);
        String player = decider();
        int free = 180;
        for (int commands = 0; view("anna").get("turn").asInt() == 2; commands++) {
            assertTrue(commands < 100);
            if (decider().equals(player)) {
                assertEquals(Math.min(30, free), clock(player).get("freeTime").asInt());
                now = now.plusSeconds(29);
                free = Math.max(0, free - 29);
            }
            accept(decider(), simpleOrPass(view(decider()).get("decision")));
        }
        assertEquals(0, free, "The turn has enough decisions");
        assertTrue(clock(player).get("yourTime").asInt() < 300);
        assertEquals(30, clock(decider()).get("freeTime").asInt());
    }

    @Test
    void aGameSavedByTheFormerVersionGoesOn() {
        start(DECK, DECK);
        String seats = new String(saved.get(UUID.fromString(gameId)), java.nio.charset.StandardCharsets.UTF_8);
        String id = view("anna").get("you").asString();
        String former = seats.replace("\"format\":" + SavedGame.FORMAT, "\"format\":1").replaceFirst(",\"shuffle\":\\{.*}}$", "}").replaceAll(",\"counts\":(null|\"CASUAL\")", "").replace(",\"ruleset\":\"SWEDISH\"", "").replace(",\"match\":null", "").replaceAll(",\"stopMode\":\"[A-Z_]+\"", "").replaceFirst("\"savedMillis\":\\{[^}]*}", "\"usedMillis\":{\"" + id + "\":7000}");
        assertTrue(former.contains("\"format\":1") && former.contains("usedMillis") && !former.contains("stopMode"));
        saved.put(UUID.fromString(gameId), former.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        dispatcher = startServer();
        assertTime(30, 300, 300);
    }

    /** Falling Star could only be aimed at one creature. */
    @Test
    void aFlipSavedByTheFormerVersionGoesOn() {
        Map<String, Integer> deck = Map.of("Mountain", 28, "Falling Star", 4, "Hill Giant", 4, "Mons's Goblin Raiders", 4, "Ironclaw Orcs", 4,
                "Sol Ring", 4, "Mox Ruby", 4, "Gray Ogre", 4, "Hurloon Minotaur", 4);
        for (int seed = 0; seed < 40; seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck, deck);
            while (!view("anna").get("phase").asString().equals("FINISHED")) {
                String player = decider();
                JsonNode decision = view(player).get("decision"), round = view(player).get("blackjack");
                if (!decision.get("kind").asString().equals("ORB_DRAW") || round.get("aimIds").size() != 1) {
                    accept(player, decision.get("kind").asString().equals("PRIORITY") ? act(decision, random) : simpleAnswer(decision, random));
                    continue;
                }
                String now = new String(saved.get(UUID.fromString(gameId)), java.nio.charset.StandardCharsets.UTF_8);
                String aim = round.get("aimIds").get(0).asString();
                String former = now.replace("\"format\":" + SavedGame.FORMAT, "\"format\":4").replaceFirst(",\"shuffle\":\\{.*}}$", "}").replaceAll(",\"counts\":(null|\"CASUAL\")", "").replace(",\"ruleset\":\"SWEDISH\"", "").replace("\"aims\":[\"" + aim + "\"]", "\"aim\":\"" + aim + "\"");
                assertTrue(former.contains("\"format\":4") && former.contains("\"aim\":") && !former.contains("\"aims\""));
                saved.put(UUID.fromString(gameId), former.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                dispatcher = startServer();
                assertEquals(unordered(round), unordered(send(player, "SYNC", null, null).get("payload").get("view").get("blackjack")));
                accept(player, Map.of("action", "CHOOSE", "cards", List.of()));
                return;
            }
        }
        fail("Nobody flipped Falling Star");
    }

    @Test
    void aRestartDoesNotCostAnyoneTimeForTheDecision() {
        start(DECK, DECK);
        String slow = decider(), waiting = other(slow);
        now = now.plus(Duration.ofMinutes(2));
        accept(slow, Map.of("action", "MULLIGAN"));
        now = now.plus(Duration.ofHours(5));
        dispatcher = startServer();
        assertEquals(210, clock(slow).get("yourTime").asInt());
        assertEquals(300, clock(waiting).get("yourTime").asInt());
        assertEquals(30, clock(slow).get("freeTime").asInt());
    }

    @Test
    void refusedCommandsDoNotGiveMoreTimeAndSavedTimeRunsOut() {
        start(DECK, DECK);
        String player = decider(), waiting = other(player);
        now = now.plus(Duration.ofMinutes(5));
        assertError("ILLEGAL_ACTION", decide(player, Map.of("action", "PASS")));
        automate(player, List.of(), List.of(), false, true);
        assertCannotClaim(waiting);
        now = now.plusSeconds(30);
        assertEquals(0, clock(waiting).get("claimIn").asInt());

        assertNull(send(waiting, "CLAIM_WIN", null, null));
        latest.clear();
        gameId = null;
        start(Map.of("Mountain", 60), Map.of("Mountain", 60));
        for (int commands = 0; view(decider()).get("clock").get("yourTime").asInt() > 0; commands++) {
            assertTrue(commands < 100, "Slow decisions use up the saved time");
            String slow = decider();
            now = now.plus(Duration.ofMinutes(2));
            accept(slow, simpleOrPass(view(slow).get("decision")));
            for (String each : List.of("anna", "bo")) latest.put(each, json.valueToTree(Map.of("payload", Map.of("view", send(each, "SYNC", null, null).get("payload").get("view")))));
        }
        String slow = decider();
        now = now.plusSeconds(29);
        assertCannotClaim(other(slow));
        now = now.plusSeconds(1);
        assertNull(send(other(slow), "CLAIM_WIN", null, null));
        assertEquals(view(other(slow)).get("you"), view(slow).get("winner"));
    }

    private static Map<String, ?> simpleOrPass(JsonNode decision) {
        return switch (decision.get("kind").asString()) {
            case "PRIORITY" -> Map.of("action", "PASS");
            case "KEEP_OR_MULLIGAN" -> Map.of("action", "KEEP");
            default -> Map.of("action", "CHOOSE", "cards", texts(decision.get("options")).subList(0, decision.get("minimum").asInt()));
        };
    }

    private boolean hasMenace(String player, String card) {
        for (JsonNode one : view(player).get("players").get(1).get("battlefield")) if (one.get("id").asString().equals(card)) return texts(one.get("abilities")).contains("menace");
        return false;
    }

    private void accept(String player, Map<String, ?> decision) {
        long revision = view(player).get("revision").asLong();
        JsonNode offered = view(player).get("decision");
        received.values().forEach(List::clear);
        JsonNode answer = decide(player, decision);
        if (answer != null && answer.get("type").asString().equals("CONFIRM_PAYMENT")) {
            assertTrue(received.values().stream().allMatch(List::isEmpty), "Nothing has happened yet");
            JsonNode payment = answer.get("payload");
            assertTrue(!payment.get("taps").isEmpty() || StreamSupport.stream(view(player).get("players").get(0).get("mana").spliterator(), false).anyMatch(amount -> amount.asInt() > 0),
                    "There is a land to tap, or unspent mana to keep");
            List<String> own = ids(view(player).get("players").get(0).get("battlefield"));
            payment.get("sources").forEach(source -> assertTrue(own.contains(source.get("cardId").asString()), source.toString()));
            Map<String, Object> confirmed = new HashMap<>(decision);
            confirmed.put("taps", payment.get("taps"));
            confirmed.put("keep", payment.get("keep").asString());
            accept(player, confirmed);
            return;
        }
        // Several targets must fit together, and X can have a rule of its own. Only the server knows that.
        if (answer != null && (decision.containsKey("moreTargets") || Integer.valueOf(0).equals(decision.get("x")))) {
            assertError("ILLEGAL_ACTION", answer);
            accept(player, Map.of("action", "PASS"));
            return;
        }
        // Menace, as Goblin War Drums gives: which blockers go together is not part of the offer.
        if (answer != null && answer.get("message").asString("").contains("menace")) {
            assertError("ILLEGAL_ACTION", answer);
            Map<String, Object> pairs = new HashMap<>();
            ((Map<?, ?>) decision.get("blocks")).forEach((blocker, attacker) -> pairs.put((String) blocker, attacker));
            List<Object> attackers = List.copyOf(pairs.values());
            assertTrue(pairs.values().removeIf(attacker -> java.util.Collections.frequency(attackers, attacker) == 1 && hasMenace(player, (String) attacker)), "Nothing was wrong with " + decision);
            Map<String, Object> without = new HashMap<>(decision);
            without.put("blocks", pairs);
            accept(player, without);
            return;
        }
        assertNull(answer, () -> decision + " was rejected: " + answer + " for " + offered);
        for (String each : List.of("anna", "bo")) {
            long last = revision;
            List<JsonNode> messages = received.get(each);
            for (JsonNode message : messages) {
                assertTrue(message.get("revision").asLong() > last);
                last = message.get("revision").asLong();
                assertFightersAreOnTheTable(message.get("payload").get("view"));
                if (message == messages.getLast()) continue;
                assertTrue(message.get("payload").get("view").get("waitingFor").isNull(), "Nobody is asked while the server moves on");
                assertTrue(message.get("payload").get("view").get("decision").isNull());
            }
        }
        assertEquals(view("anna").get("revision"), view("bo").get("revision"));
        assertFalse(latest.get(player).get("commandId").isNull());
        assertTrue(latest.get(other(player)).get("commandId").isNull());
    }

    private static void assertFightersAreOnTheTable(JsonNode view) {
        Set<String> table = new HashSet<>();
        view.get("players").forEach(player -> table.addAll(ids(player.get("battlefield"))));
        for (JsonNode attack : view.get("attacks")) {
            assertTrue(table.contains(attack.get("attackerId").asString()), "An attacker has left: " + attack);
            assertTrue(table.containsAll(texts(attack.get("blockers"))) && table.containsAll(texts(attack.get("band"))), "A blocker has left: " + attack);
        }
    }

    private void assertHandsAreSecret() {
        for (String player : List.of("anna", "bo")) {
            List<JsonNode> seen = received.get(player), others = received.get(other(player));
            assertEquals(seen.size(), others.size());
            for (int i = 0; i < seen.size(); i++) {
                JsonNode decision = seen.get(i).get("payload").get("view").get("decision");
                // Cards that this player is asked about are shown to them on purpose, but only in the question itself.
                List<String> shown = decision == null || decision.isNull() || decision.get("cards") == null ? List.of() : ids(decision.get("cards"));
                if (!seen.get(i).get("payload").get("view").get("players").get(1).get("revealed").isEmpty()) continue;
                String message = shown.isEmpty() ? seen.get(i).toString() : seen.get(i).toString().replace(decision.toString(), "");
                // A card that was just returned from a public zone is known, for example with Regrowth.
                JsonNode events = seen.get(i).get("payload").get("events");
                Set<String> known = events == null || events.isNull() ? Set.of() : StreamSupport.stream(events.spliterator(), false)
                        .filter(event -> Set.of("GRAVEYARD", "BATTLEFIELD").contains(event.get("from").asString(""))
                                && event.get("to").asString("").equals("HAND") || event.get("type").asString().equals("CARD_REVEALED"))
                        .map(event -> event.get("cardId").asString()).collect(Collectors.toSet());
                // So is one that another spell still targets, such as the second of two Unsummons on the same creature.
                Set<String> targeted = new HashSet<>();
                seen.get(i).get("payload").get("view").get("stack").forEach(object -> targeted.addAll(texts(object.get("targets"))));
                for (String card : ids(others.get(i).get("payload").get("view").get("hand"))) {
                    if (known.contains(card) || targeted.contains(card)) continue;
                    // Timetwister shows which cards leave the graveyard, but not that one of them was drawn again.
                    String leftGraveyard = events == null ? null : StreamSupport.stream(events.spliterator(), false)
                            .filter(event -> event.get("from").asString("").equals("GRAVEYARD") && event.get("to").asString("").equals("LIBRARY")
                                    && event.get("cardId").asString().equals(card))
                            .map(JsonNode::toString).findFirst().orElse(null);
                    if (leftGraveyard != null) {
                        assertFalse(message.replace(leftGraveyard, "").contains(card), "A redrawn card was revealed to " + player);
                        continue;
                    }
                    assertFalse(message.contains(card), () -> "A hidden card was sent to " + player + ": " + message.substring(Math.max(0, message.indexOf(card) - 300), Math.min(message.length(), message.indexOf(card) + 200)));
                }
            }
        }
    }

    private void follow(Map<String, Set<String>> hands, Set<String> types) {
        hands.forEach((player, hand) -> {
            String you = view(player).get("you").asString();
            for (JsonNode message : received.get(player)) {
                JsonNode events = message.get("payload").get("events");
                if (events == null) continue;
                for (JsonNode event : events) {
                    types.add(event.get("type").asString());
                    // Shahrazad changes the whole table, so the client starts again from the view that came with it.
                    if (Set.of("SUBGAME_BEGAN", "SUBGAME_ENDED").contains(event.get("type").asString())) {
                        hand.clear();
                        hand.addAll(ids(message.get("payload").get("view").get("hand")));
                    }
                    if (!event.get("type").asString().equals("CARD_MOVED") || !event.get("playerId").asString().equals(you)) continue;
                    String card = event.get("cardId").asString();
                    if (event.get("from").asString().equals("HAND")) assertTrue(hand.remove(card), "Moved from hand twice");
                    if (event.get("to").asString().equals("HAND")) assertTrue(hand.add(card), "Moved to hand twice");
                }
            }
            assertEquals(new HashSet<>(ids(view(player).get("hand"))), hand);
        });
    }

    private static Optional<JsonNode> action(JsonNode decision, String kind) {
        return StreamSupport.stream(decision.get("actions").spliterator(), false)
                .filter(action -> action.get("kind").asString().equals(kind)).findFirst();
    }

    private static Map<String, ?> act(JsonNode decision, Random random) {
        List<JsonNode> actions = new ArrayList<>();
        decision.get("actions").forEach(actions::add);
        // An ability that costs nothing could be used forever.
        actions.removeIf(action -> action.path("text").asString("").startsWith("{0}") && random.nextInt(10) > 0);
        if (actions.isEmpty() || random.nextInt(6) == 0) return Map.of("action", "PASS");
        // Prefer using cards to filling the mana pool, so that games make progress.
        List<JsonNode> cards = actions.stream().filter(a -> !a.get("kind").asString().equals("ADD_MANA")).toList();
        JsonNode chosen = pick(cards.isEmpty() ? actions : cards, random);
        Map<String, Object> answer = new HashMap<>();
        answer.put("action", chosen.get("kind").asString());
        answer.put("cardId", chosen.get("cardId").asString());
        if (!chosen.get("targets").isEmpty()) answer.put("targetId", pick(texts(chosen.get("targets")), random));
        if (!chosen.get("maximumX").isNull()) answer.put("x", random.nextInt(chosen.get("maximumX").asInt() + 1));
        if (!chosen.get("ability").isNull()) answer.put("ability", chosen.get("ability").asString());
        List<String> several = new ArrayList<>(texts(chosen.get("targets")));
        int least = chosen.get("minimumTargets").asInt(), most = Math.min(several.size(), chosen.get("maximumTargets").asInt());
        int targets = most <= least ? least : random.nextInt(least, most + 1);
        if (targets > 1) {
            Collections.shuffle(several, random);
            answer.put("targetId", several.getFirst());
            answer.put("moreTargets", several.subList(1, targets));
            if (!chosen.get("maximumX").isNull()) answer.put("x", random.nextInt(Math.max(0, chosen.get("maximumX").asInt() - targets + 1) + 1));
        }
        if (!chosen.get("mana").isNull()) answer.put("mana", chosen.get("mana").asString());
        return answer;
    }

    private static Map<String, ?> simpleAnswer(JsonNode decision, Random random) {
        List<String> options = new ArrayList<>(texts(decision.get("options")));
        Collections.shuffle(options, random);
        int minimum = decision.get("minimum").asInt(), maximum = decision.get("maximum").asInt();
        switch (decision.get("kind").asString()) {
            case "DECLARE_ATTACKERS" -> {
                List<String> required = texts(decision.get("required")), attackers = new ArrayList<>(required.subList(0, Math.min(maximum, required.size())));
                for (String each : options) if (attackers.size() < maximum && !attackers.contains(each) && random.nextBoolean()) attackers.add(each);
                return Map.of("action", "CHOOSE", "cards", attackers);
            }
            case "PLAY_OR_DRAW" -> { return Map.of("action", random.nextBoolean() ? "PLAY_FIRST" : "DRAW_FIRST"); }
            case "KEEP_OR_MULLIGAN" -> { return Map.of("action", random.nextInt(3) == 0 ? "MULLIGAN" : "KEEP"); }
            case "PUT_ON_BOTTOM" -> { return Map.of("action", "PUT_ON_BOTTOM", "cards", options.subList(0, minimum)); }
            case "DECLARE_BLOCKERS" -> {
                Map<String, String> blocks = new HashMap<>();
                Map<String, List<String>> several = new HashMap<>();
                List<String> required = texts(decision.get("required"));
                for (Map.Entry<String, JsonNode> entry : decision.get("blocks").properties()) {
                    JsonNode each = decision.get("blocksEach").get(entry.getKey());
                    if (required.contains(entry.getKey()) && each != null) several.put(entry.getKey(), texts(entry.getValue()));
                    else if (required.contains(entry.getKey()) || random.nextInt(3) > 0 && required.size() + blocks.size() < maximum) blocks.put(entry.getKey(), pick(texts(entry.getValue()), random));
                }
                return Map.of("action", "BLOCK", "blocks", blocks, "moreBlocks", several);
            }
            case "ASSIGN_COMBAT_DAMAGE" -> {
                Map<String, Map<String, Integer>> damage = new HashMap<>();
                for (JsonNode division : decision.get("divisions")) damage.put(division.get("attackerId").asString(), divide(division));
                return Map.of("action", "ASSIGN_DAMAGE", "damage", damage);
            }
            default -> { return Map.of("action", "CHOOSE", "cards", options.subList(0, random.nextInt(minimum, maximum + 1))); }
        }
    }

    /** Lethal damage to each blocker in turn; what is left goes to the player with trample, or else to the last blocker. */
    private static Map<String, Integer> divide(JsonNode division) {
        Map<String, Integer> damage = new HashMap<>();
        int left = division.get("power").asInt();
        String last = null;
        for (Map.Entry<String, JsonNode> blocker : division.get("lethal").properties()) {
            last = blocker.getKey();
            int amount = Math.min(left, blocker.getValue().asInt());
            damage.put(last, amount);
            left -= amount;
        }
        damage.merge(division.get("tramplesOver").isNull() ? last : division.get("tramplesOver").asString(), left, Integer::sum);
        return damage;
    }

    private static <T> T pick(List<T> values, Random random) { return values.get(random.nextInt(values.size())); }

    /** One each of 36 random playable cards in the colors. Cards that return permanents to a hand would make a hand card public. */
    private Map<String, Integer> deck(Set<String> colors, String land, String otherLand) {
        List<String> names = CardCatalog.load().all().stream()
                .filter(card -> SpellEngine.isSupported(card) && ruleset.pool().contains(card.name()) && colors.containsAll(card.colors()))
                .filter(card -> card.abilities().stream().noneMatch(key -> key.contains("return_to_hand")))
                .map(card -> card.name()).collect(Collectors.toCollection(ArrayList::new));
        Collections.shuffle(names);
        Map<String, Integer> deck = names.stream().limit(36).collect(Collectors.toMap(name -> name, name -> 1));
        deck.put(land, 13);
        deck.put(otherLand, 13);
        return deck;
    }

    private JsonNode send(String player, String type, Object payload, Long revision, UUID game) {
        String previous = gameId;
        gameId = game.toString();
        try {
            return send(player, type, payload, revision);
        } finally {
            gameId = previous;
        }
    }
}
