package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.draft.Cube;
import org.osswe.mtg.draft.Draft;
import org.osswe.mtg.draft.DraftTable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** A draft from an open table to the last match. The players know nothing but the JSON messages. */
class DraftLobbyTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    /** Fewer cards than usual, so that the tests are quick. */
    private static final Draft.Settings SETTINGS = new Draft.Settings(3, 5, Duration.ofSeconds(10), Duration.ofSeconds(3));
    private static final List<String> EVERYBODY = List.of("anna", "Bo", "cilla", "dag");

    private final Map<UUID, byte[]> saved = new HashMap<>();
    private final GameStore store = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { saved.put(gameId, game); }
        @Override public void delete(UUID gameId) { saved.remove(gameId); }
        @Override public Map<UUID, byte[]> load() { return Map.copyOf(saved); }
    };
    private final JsonMapper json = JsonMapper.builder().build();
    private Instant now = Instant.EPOCH;
    @TempDir private Path folder;
    private GameLobby lobby;
    private TrainingGames training;
    private GameCommandDispatcher dispatcher;
    private final Map<String, JsonNode> drafts = new HashMap<>(), lobbies = new HashMap<>(), games = new HashMap<>();
    private final Map<String, StringBuilder> sent = new HashMap<>();
    private static final UUID OWN_CUBE = UUID.randomUUID(), KEPT = UUID.randomUUID();
    /** The deck from a draft that each player has kept. */
    private final Map<String, org.osswe.mtg.card.DeckList> kept = new HashMap<>();
    /** 150 cards, when a draft needs 120, and no power. */
    private List<String> ownCube = Cube.ofAll(CATALOG, false).cards().stream().map(CardDefinition::name).limit(150).toList();

    @BeforeEach
    void startServer() {
        GameClock.Limits limits = new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5),
                Duration.ofSeconds(30), Duration.ofMinutes(10));
        training = new TrainingGames(List.of(), folder.resolve("training"));
        lobby = new GameLobby(CATALOG, store, new MemoryProfiles(), () -> now, limits, SETTINGS, training);
        dispatcher = new GameCommandDispatcher(lobby, json, training, RobotSchool.NONE, player -> true,
                (player, id) -> player.equals("anna") && id.equals(OWN_CUBE) ? Optional.of(new DraftTable.OwnCube("Anna's cube", ownCube)) : Optional.empty(),
                (player, id) -> Optional.ofNullable(kept.get(player)).filter(deck -> id.equals(KEPT)));
        for (String player : EVERYBODY) connect(player, true);
    }

    private void connect(String player, boolean connected) { dispatcher.connectionChanged(player, () -> connected, this::push); }

    private void push(String player, ServerMessage message) {
        String text = json.writeValueAsString(message);
        sent.computeIfAbsent(player, any -> new StringBuilder()).append(text).append('\n');
        JsonNode payload = json.readTree(text).get("payload");
        switch (message.type()) {
            case "GAME_UPDATE" -> games.put(player, payload.get("view"));
            case "DRAFT" -> drafts.put(player, payload);
            case "LOBBY" -> lobbies.put(player, payload);
            default -> { }
        }
    }

    private JsonNode send(String player, String type, Object payload) {
        JsonNode game = games.get(player);
        UUID gameId = game == null ? null : UUID.fromString(game.get("gameId").asString());
        return dispatcher.dispatch(player, new ClientCommand(type, UUID.randomUUID(), gameId, null, payload == null ? null : json.valueToTree(payload)), this::push)
                .map(answer -> json.<JsonNode>valueToTree(answer)).orElse(null);
    }

    private void accepted(String player, String type, Object payload) {
        JsonNode answer = send(player, type, payload);
        assertNull(answer, () -> type + ": " + answer);
    }

    /** Whoever won the roll plays first, and the hands are dealt. */
    private void playFirst(String... players) {
        for (String player : players) {
            JsonNode view = games.get(player);
            if (view.get("decision").isNull()) continue;
            assertEquals("PLAY_OR_DRAW", view.get("decision").get("kind").asString());
            assertNull(dispatcher.dispatch(player, new ClientCommand("DECIDE", UUID.randomUUID(), UUID.fromString(view.get("gameId").asString()), view.get("revision").asLong(),
                    json.valueToTree(Map.of("action", "PLAY_FIRST"))), this::push).orElse(null));
            return;
        }
        fail("Nobody was asked");
    }

    private void refused(String code, String player, String type, Object payload) {
        JsonNode answer = send(player, type, payload);
        assertNotNull(answer, type + " was accepted");
        assertEquals(code, answer.get("code").asString());
    }

    private void waitFor(Duration duration) {
        now = now.plus(duration);
        dispatcher.tellNews(this::push);
    }

    private static List<String> texts(JsonNode list) { return StreamSupport.stream(list.spliterator(), false).map(JsonNode::asString).toList(); }

    private String phase(String player) { return drafts.get(player).get("phase").asString(); }

    private List<String> pack(String player) { return texts(drafts.get(player).get("picking").get("cards")); }

    private void open(int seats, int bestOf, String... players) {
        accepted(players[0], "OPEN_DRAFT", Map.of("seats", seats, "withPower", true, "bestOf", bestOf));
        for (int i = 1; i < players.length; i++) accepted(players[i], "JOIN_DRAFT", Map.of("draft", lobbies.get(players[i]).get("drafts").get(0).get("id").asString()));
    }

    private void draftAll(String... players) {
        for (int turn = 0; turn < 100 && phase(players[0]).equals("DRAFTING"); turn++) {
            for (String player : players) if (phase(player).equals("DRAFTING") && !pack(player).isEmpty()) accepted(player, "PICK", Map.of("card", pack(player).getFirst()));
        }
        for (String player : players) assertEquals("BUILDING", phase(player));
    }

    /** Fifteen drafted cards and 25 lands of the kind that is the player's own, so that a message with the wrong deck is easy to find. */
    private Map<String, Object> deck(String player, String land) {
        Map<String, Integer> deck = new HashMap<>(Map.of(land, 25));
        texts(drafts.get(player).get("building").get("drafted")).forEach(card -> deck.put(card, 1));
        return Map.of("deck", deck, "ready", true);
    }

    private void buildAll(String... players) {
        List<String> lands = List.of("Plains", "Island", "Swamp", "Mountain");
        for (String player : players) accepted(player, "BUILD_DECK", deck(player, lands.get(EVERYBODY.indexOf(player))));
        for (String player : players) assertNotEquals("BUILDING", phase(player));
    }

    private JsonNode playing(String player) { return drafts.get(player).get("playing"); }

    private String opponent(String player) {
        for (JsonNode match : playing(player).get("matches")) {
            if (match.get("one").asString().equals(player)) return match.get("two").isNull() ? null : match.get("two").asString();
            if (match.get("two").asString("").equals(player)) return match.get("one").asString();
        }
        throw new AssertionError(player + " is not in this round");
    }

    private void readyAll(String... players) { for (String player : players) accepted(player, "READY_FOR_MATCH", null); }

    private boolean isInGame(String player) { return games.containsKey(player) && !games.get(player).get("phase").asString().equals("FINISHED"); }

    @Test
    void theTableIsInTheLobbyUntilTheDraftStarts() {
        open(4, 3, "anna", "Bo");
        JsonNode table = lobbies.get("cilla").get("drafts").get(0);
        assertEquals(List.of(4, 3, true), List.of(table.get("seats").asInt(), table.get("bestOf").asInt(), table.get("withPower").asBoolean()));
        assertEquals(List.of("anna", "Bo"), StreamSupport.stream(table.get("players").spliterator(), false).map(player -> player.get("name").asString()).toList());
        assertTrue(lobbies.get("cilla").get("draft").isNull());
        assertEquals(table.get("id"), lobbies.get("Bo").get("draft"));
        assertEquals("DRAFTING", lobbies.get("cilla").get("players").get(0).get("status").asString());
        assertEquals("anna", drafts.get("Bo").get("host").asString());
        refused("ILLEGAL_ACTION", "Bo", "START_DRAFT", null);
        refused("ILLEGAL_ACTION", "Bo", "JOIN_DRAFT", Map.of("draft", table.get("id").asString()));
        refused("ILLEGAL_ACTION", "cilla", "CHALLENGE", Map.of("player", "Bo"));
        refused("ILLEGAL_ACTION", "Bo", "CREATE_GAME", Map.of("deck", Map.of("Mountain", 60)));
        refused("ILLEGAL_ACTION", "cilla", "PICK", Map.of("card", "Black Lotus"));
        assertFalse(table.get("strong").asBoolean());
        refused("INVALID_PAYLOAD", "cilla", "OPEN_DRAFT", Map.of("seats", 9, "withPower", true));
        refused("INVALID_PAYLOAD", "cilla", "OPEN_DRAFT", Map.of("seats", 8, "withPower", true, "bestOf", 2));

        accepted("anna", "LEAVE_DRAFT", null);
        assertEquals("Bo", drafts.get("Bo").get("host").asString());
        accepted("Bo", "START_DRAFT", null);
        assertEquals(0, lobbies.get("cilla").get("drafts").size());
        refused("ILLEGAL_ACTION", "cilla", "JOIN_DRAFT", Map.of("draft", table.get("id").asString()));
        List<JsonNode> robots = StreamSupport.stream(drafts.get("Bo").get("players").spliterator(), false).filter(seat -> seat.get("robot").asBoolean()).toList();
        assertEquals(7, robots.size());
        assertEquals(4, robots.stream().filter(seat -> seat.get("ghost").asBoolean()).count(), "Four play, and there are eight at the table");
    }

    private List<String> invitations(String player) {
        return StreamSupport.stream(lobbies.get(player).get("draftInvitations").spliterator(), false).map(invitation -> invitation.get("from").get("name").asString()).toList();
    }

    private void sitDown(String player) { accepted(player, "JOIN_DRAFT", Map.of("draft", lobbies.get(player).get("draftInvitations").get(0).get("draft").asString())); }

    @Test
    void aPlayerAtTheTableInvitesSomebodyWhoSitsDown() {
        open(3, 1, "anna", "Bo");
        accepted("Bo", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        assertEquals(List.of("Bo"), invitations("cilla"));
        assertEquals(lobbies.get("anna").get("draft"), lobbies.get("cilla").get("draftInvitations").get(0).get("draft"));
        assertEquals(List.of("cilla"), texts(lobbies.get("anna").get("invitedToDraft")), "The others at the table see who is asked");
        assertEquals(List.of(), invitations("dag"));
        assertEquals(List.of(), texts(lobbies.get("dag").get("invitedToDraft")), "Nobody else is told");

        accepted("anna", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        assertEquals(List.of("Bo"), invitations("cilla"), "One question for each table is enough");
        accepted("anna", "INVITE_TO_DRAFT", Map.of("player", "dag"));
        sitDown("cilla");
        assertEquals("OPEN", phase("cilla"));
        assertEquals(List.of(), invitations("cilla"));
        assertEquals(List.of(), invitations("dag"), "The table is full");
        refused("ILLEGAL_ACTION", "anna", "INVITE_TO_DRAFT", Map.of("player", "dag"));
    }

    @Test
    void whoSaysNoToADraftIsLeftAloneForAWhile() {
        open(8, 1, "anna", "Bo");
        accepted("anna", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        String table = lobbies.get("anna").get("draft").asString();
        accepted("cilla", "DECLINE_DRAFT", Map.of("draft", table));
        assertEquals(List.of(), invitations("cilla"));
        assertEquals(List.of(), texts(lobbies.get("anna").get("invitedToDraft")));
        refused("ILLEGAL_ACTION", "anna", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        accepted("anna", "LEAVE_DRAFT", null);
        open(8, 1, "anna");
        refused("ILLEGAL_ACTION", "anna", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        accepted("Bo", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        assertEquals(List.of("Bo"), invitations("cilla"), "Somebody else can still ask");
        accepted("cilla", "JOIN_DRAFT", Map.of("draft", table));
        accepted("cilla", "LEAVE_DRAFT", null);
        waitFor(DraftInvitations.QUIET);
        accepted("anna", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        assertEquals(List.of("anna"), invitations("cilla"));
    }

    @Test
    void anInvitationToADraftEndsWithTheTable() {
        open(4, 1, "anna", "Bo");
        accepted("anna", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        accepted("Bo", "INVITE_TO_DRAFT", Map.of("player", "dag"));
        accepted("anna", "LEAVE_DRAFT", null);
        assertEquals(List.of(), invitations("cilla"), "The one who asked is gone");
        assertEquals(List.of("Bo"), invitations("dag"));
        accepted("Bo", "START_DRAFT", null);
        assertEquals(List.of(), invitations("dag"));
        refused("ILLEGAL_ACTION", "Bo", "INVITE_TO_DRAFT", Map.of("player", "dag"));
        refused("ILLEGAL_ACTION", "anna", "INVITE_TO_DRAFT", Map.of("player", "dag"));
    }

    @Test
    void anInvitationToADraftWaitsForSomebodyWhoReloadsThePage() {
        open(4, 1, "anna");
        accepted("anna", "INVITE_TO_DRAFT", Map.of("player", "cilla"));
        connect("cilla", false);
        lobbies.remove("cilla");
        connect("cilla", true);
        assertEquals(List.of("anna"), invitations("cilla"));
    }

    @Test
    void nobodyFindsOutWhetherAHiddenPlayerIsOnline() {
        open(4, 1, "anna", "Bo");
        accepted("cilla", "SET_PROFILE", Map.of("hidden", true));
        connect("dag", false);
        String hidden = send("anna", "INVITE_TO_DRAFT", Map.of("player", "cilla")).get("message").asString();
        assertEquals(hidden, send("anna", "INVITE_TO_DRAFT", Map.of("player", "dag")).get("message").asString());
        assertEquals(hidden, send("anna", "INVITE_TO_DRAFT", Map.of("player", "Nobody")).get("message").asString());
        assertEquals(List.of(), invitations("cilla"));
        refused("ILLEGAL_ACTION", "anna", "INVITE_TO_DRAFT", Map.of("player", "Bo"));
        refused("ILLEGAL_ACTION", "anna", "INVITE_TO_DRAFT", Map.of("player", "anna"));
    }

    @Test
    void aWholeDraftWithThreeRounds() {
        open(4, 1, "anna", "Bo", "cilla", "dag");
        accepted("anna", "START_DRAFT", null);
        assertEquals("Bo", drafts.get("Bo").get("players").get(0).get("name").asString());
        assertEquals(5, pack("Bo").size());
        draftAll("anna", "Bo", "cilla", "dag");
        Set<String> all = new HashSet<>();
        for (String player : EVERYBODY) all.addAll(texts(drafts.get(player).get("building").get("drafted")));
        assertEquals(60, all.size());
        buildAll("anna", "Bo", "cilla", "dag");
        for (int round = 1; round <= 3; round++) {
            assertEquals("PLAYING", phase("anna"));
            assertEquals(round, playing("anna").get("round").asInt());
            assertFalse(isInGame("anna"));
            String opponent = opponent("anna");
            accepted("anna", "READY_FOR_MATCH", null);
            assertFalse(isInGame("anna"), "The opponent is not ready");
            accepted(opponent, "READY_FOR_MATCH", null);
            assertTrue(isInGame("anna") && isInGame(opponent));
            playFirst("anna", opponent);
            assertEquals(33, games.get("anna").get("players").get(0).get("librarySize").asInt());
            refused("ILLEGAL_ACTION", "anna", "LEAVE_DRAFT", null);
            refused("ILLEGAL_ACTION", "anna", "READY_FOR_MATCH", null);
            for (String other : EVERYBODY) if (!isInGame(other)) accepted(other, "READY_FOR_MATCH", null);
            accepted(opponent, "CONCEDE", null);
            for (String other : EVERYBODY) if (isInGame(other)) accepted(other, "CONCEDE", null);
        }
        assertEquals("OVER", phase("anna"));
        JsonNode best = playing("Bo").get("standings").get(0);
        assertEquals(List.of("anna", 9, 3), List.of(best.get("player").asString(), best.get("points").asInt(), best.get("wins").asInt()));
        assertTrue(saved.isEmpty());
        assertEquals("FREE", lobbies.get("Bo").get("players").get(0).get("status").asString());
        games.clear();
        assertEquals("NO_GAME", send("anna", "SYNC", null).get("type").asString());

        accepted("anna", "OPEN_DRAFT", Map.of("seats", 2, "withPower", false));
        assertEquals("OPEN", phase("anna"));
        accepted("Bo", "LEAVE_DRAFT", null);
        assertTrue(lobbies.get("Bo").get("draft").isNull());
    }

    /** The other packs, picks and decks must never reach a player. */
    @Test
    void nobodyIsToldAboutTheCardsOfTheOthers() {
        open(2, 1, "anna", "Bo");
        accepted("anna", "START_DRAFT", null);
        Set<String> seenByAnna = new HashSet<>(), seenByBo = new HashSet<>();
        while (phase("anna").equals("DRAFTING")) {
            for (String player : List.of("anna", "Bo")) {
                Set<String> seen = player.equals("anna") ? seenByAnna : seenByBo;
                if (!phase(player).equals("DRAFTING") || pack(player).isEmpty()) continue;
                seen.addAll(pack(player));
                // The last card of a pack is taken for the player, who may not have seen it before.
                seen.addAll(texts(drafts.get(player).get("picking").get("picks")));
                for (String card : texts(json.valueToTree(CATALOG.all().stream().map(definition -> definition.name()).toList()))) {
                    if (!seen.contains(card)) assertFalse(sent.get(player).indexOf("\"" + card + "\"") >= 0, () -> player + " was told about " + card);
                }
                refused("ILLEGAL_ACTION", player, "PICK", Map.of("card", player.equals("anna") ? "No such card" : "Mountain"));
                accepted(player, "PICK", Map.of("card", pack(player).getLast()));
            }
        }
        assertEquals(2, drafts.get("Bo").get("players").size(), "The ghosts are gone");
        String own = texts(drafts.get("Bo").get("building").get("drafted")).getFirst();
        assertFalse(texts(drafts.get("anna").get("building").get("drafted")).contains(own));
        sent.clear();
        buildAll("anna", "Bo");
        assertEquals(25, playing("anna").get("deck").get("Plains").asInt());
        assertEquals(25, playing("Bo").get("deck").get("Island").asInt());
        readyAll("anna", "Bo");
        send("anna", "SYNC", null);
        accepted("Bo", "CONCEDE", null);
        send("anna", "SYNC", null);
        assertFalse(sent.get("anna").toString().contains("\"Island\""), "Bo plays with Islands");
        assertFalse(sent.get("Bo").toString().contains("\"Plains\""), "Anna plays with Plains");
        assertFalse(sent.get("anna").toString().contains("\"" + own + "\""));
    }

    @Test
    void onlyDraftedCardsAndBasicLandsCanBePlayed() {
        open(2, 1, "anna", "Bo");
        accepted("anna", "START_DRAFT", null);
        draftAll("anna", "Bo");
        List<String> own = texts(drafts.get("anna").get("building").get("drafted")), others = texts(drafts.get("Bo").get("building").get("drafted"));
        for (Map<String, Integer> wrong : List.of(Map.of("Plains", 39), Map.of("Plains", 39, others.getFirst(), 1), Map.of("Plains", 38, own.getFirst(), 2))) {
            refused("INVALID_PAYLOAD", "anna", "BUILD_DECK", Map.of("deck", wrong, "ready", true));
        }
        refused("INVALID_PAYLOAD", "anna", "BUILD_DECK", Map.of("deck", Map.of(others.getFirst(), 1), "ready", false));
        accepted("anna", "BUILD_DECK", Map.of("deck", Map.of(own.getFirst(), 1), "ready", false));
        assertEquals(1, drafts.get("anna").get("building").get("deck").size());
        assertFalse(drafts.get("Bo").get("players").get(1).get("ready").asBoolean());
        accepted("anna", "BUILD_DECK", deck("anna", "Plains"));
        assertTrue(drafts.get("Bo").get("players").get(1).get("ready").asBoolean());
        accepted("anna", "BUILD_DECK", Map.of("deck", Map.of(), "ready", false));
        assertEquals("BUILDING", phase("Bo"));
    }

    @Test
    void theTimeRunsOutForEverybody() {
        open(2, 3, "anna", "Bo");
        accepted("anna", "START_DRAFT", null);
        assertEquals(25_000, drafts.get("anna").get("picking").get("millisLeft").asLong());
        waitFor(Duration.ofSeconds(24));
        assertEquals(0, drafts.get("anna").get("picking").get("picks").size());
        waitFor(Duration.ofSeconds(1));
        assertEquals(1, drafts.get("anna").get("picking").get("picks").size());
        assertFalse(drafts.get("anna").get("picking").get("hurried").asBoolean());
        waitFor(Duration.ofSeconds(22));
        assertTrue(drafts.get("anna").get("picking").get("hurried").asBoolean());
        assertEquals(5_000, drafts.get("anna").get("picking").get("millisFull").asLong());
        for (int i = 0; i < 40 && phase("anna").equals("DRAFTING"); i++) waitFor(Duration.ofSeconds(25));
        assertEquals("BUILDING", phase("anna"));
        assertEquals(600, drafts.get("anna").get("building").get("secondsLeft").asInt());
        accepted("Bo", "BUILD_DECK", Map.of("deck", Map.of("Island", 3), "ready", false));
        waitFor(DraftTable.BUILDING);
        assertEquals("PLAYING", phase("anna"));
        assertFalse(isInGame("anna"));
        waitFor(DraftTable.BREAK);
        assertTrue(isInGame("anna") && isInGame("Bo"));
        playFirst("anna", "Bo");
        for (String player : List.of("anna", "Bo")) assertEquals(33, games.get(player).get("players").get(0).get("librarySize").asInt());
    }

    @Test
    void theOthersDoNotWaitForTheDeckOfSomebodyWhoIsGone() {
        open(2, 1, "anna", "Bo");
        accepted("anna", "START_DRAFT", null);
        draftAll("anna", "Bo");
        accepted("Bo", "BUILD_DECK", Map.of("deck", Map.of("Island", 3), "ready", false));
        connect("Bo", false);
        waitFor(Drafts.ABSENT.plusSeconds(1));
        assertEquals("BUILDING", phase("anna"), "Nobody waits yet");
        connect("Bo", true);
        accepted("anna", "BUILD_DECK", deck("anna", "Plains"));
        waitFor(Duration.ofSeconds(5));
        assertEquals("BUILDING", phase("anna"), "Bo is back");
        connect("Bo", false);
        waitFor(Drafts.ABSENT.minusSeconds(1));
        assertEquals("BUILDING", phase("anna"));
        waitFor(Duration.ofSeconds(1));
        assertEquals("PLAYING", phase("anna"));
        connect("Bo", true);
        send("Bo", "SYNC", null);
        assertEquals(40, StreamSupport.stream(playing("Bo").get("deck").spliterator(), false).mapToInt(JsonNode::asInt).sum());
        readyAll("anna", "Bo");
        assertTrue(isInGame("anna") && isInGame("Bo"));
    }

    /** What the robots may learn from, by the number of the file. */
    private List<JsonNode> lessons() throws IOException {
        Path kept = folder.resolve("training");
        if (!Files.exists(kept)) return List.of();
        List<JsonNode> lessons = new ArrayList<>();
        try (Stream<Path> files = Files.list(kept)) {
            for (Path file : files.toList()) {
                try (GZIPInputStream in = new GZIPInputStream(Files.newInputStream(file))) { lessons.add(json.readTree(in.readAllBytes()).get("draft")); }
            }
        }
        return lessons;
    }

    @Test
    void aCubeThatAPlayerHasMadeIsDrafted() throws IOException {
        accepted("anna", "OPEN_DRAFT", Map.of("seats", 2, "cube", OWN_CUBE));
        assertEquals("Anna's cube", lobbies.get("Bo").get("drafts").get(0).get("cube").asString());
        assertFalse(lobbies.get("Bo").get("drafts").get(0).get("withPower").asBoolean());
        accepted("Bo", "JOIN_DRAFT", Map.of("draft", lobbies.get("Bo").get("drafts").get(0).get("id").asString()));
        // Both know what is in it before they begin.
        assertEquals(ownCube, texts(drafts.get("Bo").get("cube").get("cards")));
        accepted("Bo", "TRAIN_ROBOTS", Map.of("allowed", true));
        accepted("anna", "START_DRAFT", null);
        assertTrue(drafts.get("Bo").get("cube").get("cards").isNull());
        assertEquals(150, drafts.get("Bo").get("cube").get("size").asInt());
        accepted("anna", "PICK", Map.of("card", pack("anna").getFirst()));
        waitFor(Duration.ofSeconds(1));

        // The owner of the cube can change it, but not in this draft, which also goes on after a restart.
        ownCube = List.of("Black Lotus");
        startServer();
        send("anna", "SYNC", null);
        send("Bo", "SYNC", null);
        assertEquals("Anna's cube", drafts.get("Bo").get("cube").get("name").asString());
        draftAll("anna", "Bo");
        List<String> all = Cube.ofAll(CATALOG, false).cards().stream().map(CardDefinition::name).limit(150).toList();
        assertTrue(all.containsAll(texts(drafts.get("anna").get("building").get("drafted"))));
        buildAll("anna", "Bo");
        accepted("Bo", "LEAVE_DRAFT", null);
        assertEquals("own", lessons().getFirst().get("options").get("cube").asString());
    }

    @Test
    void aCubeThatCannotBeDraftedIsRefused() {
        refused("ILLEGAL_ACTION", "Bo", "OPEN_DRAFT", Map.of("seats", 2, "cube", OWN_CUBE));
        refused("ILLEGAL_ACTION", "anna", "OPEN_DRAFT", Map.of("seats", 2, "cube", UUID.randomUUID()));
        refused("INVALID_PAYLOAD", "anna", "OPEN_DRAFT", Map.of("seats", 2));
        ownCube = ownCube.subList(0, 119);
        refused("ILLEGAL_ACTION", "anna", "OPEN_DRAFT", Map.of("seats", 2, "cube", OWN_CUBE));
        assertTrue(lobbies.get("anna").get("draft").isNull());
        ownCube = Cube.ofAll(CATALOG, true).cards().stream().map(CardDefinition::name).limit(400).toList();
        accepted("anna", "OPEN_DRAFT", Map.of("seats", 2, "cube", OWN_CUBE));
        assertTrue(drafts.get("anna").get("withPower").asBoolean());
    }

    @Test
    void theRobotsLearnOnlyFromThoseWhoAllowIt() throws IOException {
        refused("ILLEGAL_ACTION", "anna", "TRAIN_ROBOTS", Map.of("allowed", true));
        open(3, 1, "anna", "Bo", "cilla");
        assertFalse(drafts.get("anna").get("learning").asBoolean());
        refused("INVALID_PAYLOAD", "anna", "TRAIN_ROBOTS", Map.of());
        accepted("Bo", "TRAIN_ROBOTS", Map.of("allowed", true));
        accepted("anna", "START_DRAFT", null);
        List<String> first = pack("anna");
        accepted("anna", "PICK", Map.of("card", first.get(2)));
        accepted("anna", "TRAIN_ROBOTS", Map.of("allowed", true));
        assertTrue(drafts.get("anna").get("learning").asBoolean());
        assertFalse(drafts.get("cilla").get("learning").asBoolean());
        startServer();
        draftAll("anna", "Bo", "cilla");
        accepted("Bo", "TRAIN_ROBOTS", Map.of("allowed", false));
        List<String> drafted = texts(drafts.get("anna").get("building").get("drafted"));
        buildAll("anna", "Bo", "cilla");
        assertEquals(List.of(), lessons());
        accepted("cilla", "LEAVE_DRAFT", null);
        accepted("Bo", "LEAVE_DRAFT", null);
        assertEquals("OVER", phase("anna"));
        refused("ILLEGAL_ACTION", "anna", "TRAIN_ROBOTS", Map.of("allowed", false));

        assertEquals(1, lessons().size());
        JsonNode lesson = lessons().getFirst();
        assertEquals(first, texts(lesson.get("choices").get(0).get("cards")));
        // Nobody chooses the last card of a pack.
        List<String> taken = lesson.get("choices").valueStream().map(choice -> choice.get("taken").asString()).toList();
        assertEquals(drafted.stream().filter(taken::contains).toList(), taken);
        assertEquals(12, taken.size());
        lesson.get("choices").forEach(choice -> assertTrue(texts(choice.get("cards")).contains(choice.get("taken").asString())));
        assertEquals(List.of(1, 3), List.of(lesson.get("choices").get(0).get("pack").asInt(), lesson.get("choices").get(11).get("pack").asInt()));
        assertEquals(25, lesson.get("deck").get("Plains").asInt());
        assertTrue(lesson.get("wins").asInt() >= 1);
        for (String player : EVERYBODY) assertFalse(lesson.toString().contains("\"" + player + "\""), player);

        assertEquals(List.of(1, 0), List.of(training.draftsOf("Anna"), training.draftsOf("Bo")));

        lobby.forget("anna", () -> training.deleteFrom("anna"));
        assertEquals(List.of(), lessons());
    }

    /** Those are named by the owner of the server, see TrainingGames. */
    @Test
    void whoeverHasTheirGamesKeptGivesTheirDraftsTooUnlessTheySayNo() {
        training = new TrainingGames(List.of("Anna"), folder.resolve("training"));
        lobby = new GameLobby(CATALOG, store, new MemoryProfiles(), () -> now, new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10)), SETTINGS, training);
        lobby.openDraft("anna", new org.osswe.mtg.draft.DraftTable.Options(2, true, false, 1));
        java.util.function.Function<String, Boolean> learning = player -> json.valueToTree(lobby.newsFor(player).drafts().get(player)).get("learning").asBoolean();
        UUID table = lobby.newsFor("Bo").views().get("Bo").drafts().getFirst().id();
        lobby.joinDraft("Bo", table);
        assertTrue(learning.apply("anna"));
        assertFalse(learning.apply("Bo"));
        lobby.allowLearning("anna", false);
        assertFalse(learning.apply("anna"));
    }

    @Test
    void aDraftThatIsLeftIsALessonToo() throws IOException {
        open(2, 1, "anna", "Bo");
        accepted("anna", "TRAIN_ROBOTS", Map.of("allowed", true));
        accepted("anna", "START_DRAFT", null);
        accepted("anna", "PICK", Map.of("card", pack("anna").getFirst()));
        accepted("anna", "LEAVE_DRAFT", null);
        assertEquals(1, lessons().size());
        assertEquals(1, lessons().getFirst().get("choices").size());
        accepted("Bo", "LEAVE_DRAFT", null);
        assertEquals(1, lessons().size());
    }

    @Test
    void twoPlayersDraftOpenCards() {
        accepted("anna", "OPEN_DRAFT", Map.of("seats", 2, "withPower", true, "open", true));
        JsonNode table = lobbies.get("Bo").get("drafts").get(0);
        assertTrue(table.get("open").asBoolean());
        accepted("Bo", "JOIN_DRAFT", Map.of("draft", table.get("id").asString()));
        accepted("anna", "START_DRAFT", null);
        refused("INVALID_PAYLOAD", "cilla", "OPEN_DRAFT", Map.of("seats", 3, "withPower", true, "open", true));
        refused("ILLEGAL_ACTION", "anna", "PICK", Map.of("card", "Black Lotus"));
        for (int choice = 0; choice < 36; choice++) {
            JsonNode grid = drafts.get("anna").get("grid");
            assertEquals(choice / 2 + 1, grid.get("number").asInt());
            assertEquals(grid.get("cards"), drafts.get("Bo").get("grid").get("cards"));
            // Each sees what the other took the last three times, and nothing about the rest.
            JsonNode seen = drafts.get("Bo").get("grid");
            assertEquals(grid.get("recent"), seen.get("theirRecent"));
            assertTrue(seen.get("theirRecent").size() <= 3);
            assertEquals(Set.of("number", "of", "cards", "turn", "picks", "recent", "theirRecent", "last", "millisLeft", "millisFull", "hurried"), Set.copyOf(seen.propertyNames()));
            String turn = grid.get("turn").asString(), other = turn.equals("anna") ? "Bo" : "anna";
            // The first one takes the middle column, and the other one the lowest row.
            Map<String, Integer> chosen = Map.of("grid", choice / 2 + 1, "line", choice % 2 == 0 ? 4 : 2);
            refused("ILLEGAL_ACTION", other, "TAKE_LINE", chosen);
            refused("INVALID_PAYLOAD", turn, "TAKE_LINE", Map.of("line", 1));
            accepted(turn, "TAKE_LINE", chosen);
            if (choice < 35) assertEquals(choice % 2 == 0 ? 3 : 2, drafts.get(turn).get("grid").get("recent").get(0).size());
            if (choice == 6) {
                // The version before did not know how many cards were taken each time.
                saved.replaceAll((id, blob) -> new String(blob, StandardCharsets.UTF_8).replaceAll(",\"sizes\":\\[[\\d,]*]", "").replace("\"draftFormat\":7", "\"draftFormat\":5").getBytes(StandardCharsets.UTF_8));
                startServer();
                assertEquals(0, drafts.get("anna").get("grid").get("recent").size());
                assertEquals(other, drafts.get("anna").get("grid").get("turn").asString());
            }
        }
        Set<String> all = new HashSet<>();
        for (String player : List.of("anna", "Bo")) {
            assertTrue(drafts.get(player).get("grid").isNull());
            all.addAll(texts(drafts.get(player).get("building").get("drafted")));
        }
        assertEquals(18 * 5, all.size());
        buildAll("anna", "Bo");
        readyAll("anna", "Bo");
        assertTrue(isInGame("anna") && isInGame("Bo"));
        accepted("Bo", "CONCEDE", null);
        assertEquals("OVER", phase("anna"));
        assertEquals("anna", playing("Bo").get("standings").get(0).get("player").asString());
    }

    private void draftForTwo(int bestOf) {
        open(2, bestOf, "anna", "Bo");
        accepted("anna", "START_DRAFT", null);
        draftAll("anna", "Bo");
        assertThrows(org.osswe.mtg.engine.GameRuleViolation.class, () -> lobby.drafted("anna"));
        buildAll("anna", "Bo");
        readyAll("anna", "Bo");
        for (int game = 0; game < 3 && !phase("anna").equals("OVER"); game++) {
            accepted("Bo", "CONCEDE", null);
            waitFor(Duration.ofMinutes(4));
        }
        assertEquals("OVER", phase("anna"));
    }

    private Set<String> cardsOf(String player) { return lobby.drafted(player).deck().main().keySet(); }

    private void playsWithTheDraftedDeck(String player) {
        playFirst("anna", "Bo");
        Set<String> own = cardsOf(player);
        for (JsonNode card : games.get(player).get("hand")) assertTrue(own.contains(card.get("name").asString()));
        assertEquals(33, games.get(player).get("players").get(0).get("librarySize").asInt());
    }

    @Test
    void twoPlayersPlayAgainWithTheDecksFromTheirDraft() {
        draftForTwo(1);
        String first = games.get("anna").get("gameId").asString();
        refused("ILLEGAL_ACTION", "anna", "PLAY_DRAFT_AGAIN", Map.of("player", "cilla"));
        refused("ILLEGAL_ACTION", "anna", "PLAY_DRAFT_AGAIN", Map.of("player", "anna"));
        accepted("anna", "PLAY_DRAFT_AGAIN", Map.of("player", "Bo"));
        assertFalse(isInGame("Bo"));
        assertEquals("SAME_DRAFT", lobbies.get("Bo").get("incoming").get(0).get("format").asString());
        accepted("Bo", "ACCEPT_CHALLENGE", Map.of("player", "anna"));
        assertTrue(isInGame("anna") && isInGame("Bo"));
        assertNotEquals(first, games.get("anna").get("gameId").asString());
        playsWithTheDraftedDeck("anna");
        refused("ILLEGAL_ACTION", "anna", "PLAY_DRAFT_AGAIN", Map.of("player", "Bo"));
        // The table stays for as long as they play, and for a while after it. The result of the draft is the same.
        for (int i = 0; i < 20; i++) waitFor(Duration.ofMinutes(4));
        accepted("anna", "CONCEDE", null);
        assertEquals("OVER", phase("anna"));
        assertEquals("anna", playing("Bo").get("standings").get(0).get("player").asString());
        // The one who asks second accepts by asking.
        accepted("Bo", "PLAY_DRAFT_AGAIN", Map.of("player", "anna"));
        accepted("anna", "PLAY_DRAFT_AGAIN", Map.of("player", "Bo"));
        assertTrue(isInGame("anna") && isInGame("Bo"));
        playsWithTheDraftedDeck("Bo");
    }

    @Test
    void whoeverLeavesTheTableIsNotPlayedAgain() {
        draftForTwo(1);
        accepted("anna", "PLAY_DRAFT_AGAIN", Map.of("player", "Bo"));
        accepted("anna", "LEAVE_DRAFT", null);
        refused("ILLEGAL_ACTION", "Bo", "ACCEPT_CHALLENGE", Map.of("player", "anna"));
        refused("ILLEGAL_ACTION", "Bo", "PLAY_DRAFT_AGAIN", Map.of("player", "anna"));
        waitFor(Duration.ofSeconds(1));
        assertEquals(0, lobbies.get("Bo").get("incoming").size());
        assertFalse(isInGame("anna") || isInGame("Bo"));
    }

    @Test
    void aMatchOfThreeIsPlayedAgainAsAMatchOfThree() {
        draftForTwo(3);
        JsonNode score = playing("Bo").get("matches").get(0).get("score");
        assertEquals(2, score.get("one").asInt() + score.get("two").asInt());
        assertEquals(0, score.get("drawn").asInt());
        assertEquals(List.of(1.0, .33), List.of(playing("Bo").get("standings").get(0).get("games").asDouble(), playing("Bo").get("standings").get(1).get("games").asDouble()));
        accepted("anna", "PLAY_DRAFT_AGAIN", Map.of("player", "Bo"));
        accepted("Bo", "ACCEPT_CHALLENGE", Map.of("player", "anna"));
        accepted("Bo", "CONCEDE", null);
        assertFalse(lobby.roomOf("anna").orElseThrow().isOver());
    }

    @Test
    void aRobotFromTheDraftIsAlwaysReadyToPlayAgain() {
        lobby.addRobot("Robot 1");
        connect("Robot 1", true);
        refused("ILLEGAL_ACTION", "anna", "CHALLENGE", Map.of("player", "Robot 1", "limited", true));
        open(2, 1, "anna");
        accepted("anna", "START_DRAFT", null);
        draftAll("anna");
        buildAll("anna");
        for (int i = 0; i < 20 && !isInGame("anna"); i++) { if (phase("anna").equals("PLAYING") && !drafts.get("anna").get("players").get(0).get("ready").asBoolean()) accepted("anna", "READY_FOR_MATCH", null); waitFor(Duration.ofSeconds(20)); }
        accepted("anna", "CONCEDE", null);
        assertEquals("OVER", phase("anna"));
        String robot = opponent("anna"), before = games.get("anna").get("gameId").asString();
        accepted("anna", "PLAY_DRAFT_AGAIN", Map.of("player", robot));
        assertTrue(isInGame("anna"));
        assertNotEquals(before, games.get("anna").get("gameId").asString());
    }

    private String statusOf(String player, String seenBy) {
        return StreamSupport.stream(lobbies.get(seenBy).get("players").spliterator(), false).filter(other -> other.get("name").asString().equals(player)).findFirst().orElseThrow().get("status").asString();
    }

    /** They agree to one game, with sixty lands each, and it begins. */
    private void meet(String player, String challenger) {
        accepted(challenger, "CHALLENGE", Map.of("player", player));
        accepted(player, "ACCEPT_CHALLENGE", Map.of("player", challenger));
        for (String each : List.of(player, challenger)) accepted(each, "CHOOSE_DECK", Map.of("deck", Map.of("Plains", 60), "sideboard", Map.of()));
        assertTrue(isInGame(player));
    }

    @Test
    void aDraftWithRobotsWaitsWhileThePlayerMeetsAPerson() {
        open(4, 1, "anna");
        refused("ILLEGAL_ACTION", "Bo", "CHALLENGE", Map.of("player", "nobody"));
        accepted("anna", "START_DRAFT", null);
        accepted("anna", "PICK", Map.of("card", pack("anna").getFirst()));
        waitFor(Duration.ofSeconds(1));
        assertEquals("DRAFTING_WITH_ROBOTS", statusOf("anna", "Bo"));
        List<String> cards = pack("anna"), picks = texts(drafts.get("anna").get("picking").get("picks"));
        long left = drafts.get("anna").get("picking").get("millisLeft").asLong();
        assertFalse(cards.isEmpty());
        meet("anna", "Bo");
        assertEquals("PLAYING", statusOf("anna", "Bo"));
        assertTrue(drafts.get("anna").get("waits").asBoolean());
        // Longer than every time limit of the draft.
        for (int i = 0; i < 20; i++) waitFor(Duration.ofSeconds(8));
        assertEquals(cards, pack("anna"));
        assertEquals(picks, texts(drafts.get("anna").get("picking").get("picks")));
        accepted("Bo", "CONCEDE", null);
        waitFor(Duration.ofSeconds(9));
        assertTrue(drafts.get("anna").get("waits").asBoolean(), "She has a moment to find her way back");
        waitFor(Duration.ofSeconds(1));
        assertFalse(drafts.get("anna").get("waits").asBoolean());
        assertEquals(cards, pack("anna"));
        assertTrue(Math.abs(left - drafts.get("anna").get("picking").get("millisLeft").asLong()) <= 1000, "She has as much time as when she left");
        draftAll("anna");
        buildAll("anna");
    }

    @Test
    void noMatchInTheDraftBeginsWhileThePlayerMeetsAPerson() {
        open(2, 1, "anna");
        accepted("anna", "START_DRAFT", null);
        draftAll("anna");
        // She builds her deck, and the ten minutes for it stand still.
        meet("anna", "Bo");
        String game = games.get("anna").get("gameId").asString();
        for (int i = 0; i < 10; i++) waitFor(Duration.ofMinutes(2));
        assertEquals("BUILDING", phase("anna"));
        accepted("anna", "BUILD_DECK", Map.of("deck", deck("anna", "Plains").get("deck"), "ready", true));
        for (int i = 0; i < 10; i++) waitFor(Duration.ofMinutes(2));
        assertEquals(game, lobby.roomOf("anna").orElseThrow().gameId().toString());
        for (int i = 0; i < 20 && !lobby.roomOf("anna").orElseThrow().isOver(); i++) waitFor(Duration.ofMinutes(2));
        if (!lobby.roomOf("anna").orElseThrow().isOver()) accepted("anna", "CONCEDE", null);
        for (int i = 0; i < 4; i++) waitFor(Duration.ofSeconds(40));
        assertTrue(isInGame("anna"), "Now the match in the draft begins");
        assertTrue(opponent("anna").startsWith("Robot"));
        assertEquals("DRAFTING", statusOf("anna", "Bo"));
        refused("ILLEGAL_ACTION", "Bo", "CHALLENGE", Map.of("player", "anna"));
    }

    @Test
    void nobodyIsDrawnAwayFromADraftWithOtherPeople() {
        open(3, 1, "anna", "Bo");
        assertEquals("DRAFTING", statusOf("anna", "cilla"));
        refused("ILLEGAL_ACTION", "cilla", "CHALLENGE", Map.of("player", "anna"));
        accepted("anna", "START_DRAFT", null);
        assertEquals("DRAFTING", statusOf("anna", "cilla"));
        refused("ILLEGAL_ACTION", "cilla", "CHALLENGE", Map.of("player", "anna"));
        // The one who is left sits there with robots.
        accepted("Bo", "LEAVE_DRAFT", null);
        assertEquals("DRAFTING_WITH_ROBOTS", statusOf("anna", "cilla"));
        accepted("cilla", "CHALLENGE", Map.of("player", "anna"));
        accepted("anna", "ACCEPT_CHALLENGE", Map.of("player", "cilla"));
        // They change their minds, and the draft goes on.
        accepted("cilla", "LEAVE_MATCH", null);
        waitFor(Duration.ofSeconds(11));
        assertEquals("DRAFTING_WITH_ROBOTS", statusOf("anna", "cilla"));
        draftAll("anna");
    }

    /** Drafts open cards alone until the match has begun, and returns the name of the robot. */
    private String meetTheRobot(String player) {
        accepted(player, "OPEN_DRAFT", Map.of("seats", 2, "withPower", true, "open", true));
        accepted(player, "START_DRAFT", null);
        for (int i = 0; i < 200 && phase(player).equals("DRAFTING"); i++) {
            JsonNode grid = drafts.get(player).get("grid");
            if (!grid.get("turn").asString().equals(player)) waitFor(Duration.ofSeconds(5));
            else if (send(player, "TAKE_LINE", Map.of("grid", grid.get("number").asInt(), "line", 0)) != null) accepted(player, "TAKE_LINE", Map.of("grid", grid.get("number").asInt(), "line", 1));
        }
        buildAll(player);
        accepted(player, "READY_FOR_MATCH", null);
        assertTrue(isInGame(player));
        return opponent(player);
    }

    private void concede(String robot, String player) {
        games.put(robot, games.get(player));
        accepted(robot, "CONCEDE", null);
        waitFor(Duration.ofSeconds(1));
    }

    private int gridWins(String player) { return lobbies.get(player).get("gridWins").get("won").asInt(); }

    @Test
    void winsAgainstTheRobotAtTheGridAreCounted() {
        assertEquals(Set.of("won", "needed", "robot"), Set.copyOf(lobbies.get("anna").get("gridWins").propertyNames()));
        assertEquals("Robot Thegridprotector", meetTheRobot("anna"));
        assertTrue(games.get("anna").toString().contains("\"avatar\":\"thegridprotector\""), "It has a face of its own");
        assertTrue(drafts.get("anna").get("players").valueStream().anyMatch(seat -> seat.get("avatar").asString("").equals("thegridprotector")), "At the draft too");
        assertEquals("Robot Thegridprotector 2", meetTheRobot("Bo"), "Nobody waits until it is free");
        concede("Robot Thegridprotector", "anna");
        accepted("Bo", "CONCEDE", null);
        waitFor(Duration.ofSeconds(1));
        assertEquals(1, gridWins("anna"));
        assertEquals(0, gridWins("Bo"));
        // The same decks once more are not another draft.
        accepted("anna", "PLAY_DRAFT_AGAIN", Map.of("player", "Robot Thegridprotector"));
        assertTrue(isInGame("anna"));
        concede("Robot Thegridprotector", "anna");
        assertEquals(1, gridWins("anna"));
        for (int wins = 2; wins <= 3; wins++) {
            concede(meetTheRobot("anna"), "anna");
            assertEquals(wins, gridWins("anna"));
        }
        assertEquals(3, lobbies.get("anna").get("gridWins").get("needed").asInt());
    }

    @Test
    void winsAgainstPlayersAndInOtherDraftsAreNotCounted() {
        accepted("anna", "OPEN_DRAFT", Map.of("seats", 2, "withPower", true, "open", true));
        accepted("Bo", "JOIN_DRAFT", Map.of("draft", lobbies.get("Bo").get("drafts").get(0).get("id").asString()));
        accepted("anna", "START_DRAFT", null);
        while (phase("anna").equals("DRAFTING")) {
            JsonNode grid = drafts.get("anna").get("grid");
            String turn = grid.get("turn").asString();
            if (send(turn, "TAKE_LINE", Map.of("grid", grid.get("number").asInt(), "line", 0)) != null) accepted(turn, "TAKE_LINE", Map.of("grid", grid.get("number").asInt(), "line", 1));
        }
        buildAll("anna", "Bo");
        readyAll("anna", "Bo");
        accepted("Bo", "CONCEDE", null);
        assertEquals("OVER", phase("anna"));
        assertEquals(0, gridWins("anna"));
        open(2, 1, "anna");
        accepted("anna", "START_DRAFT", null);
        draftAll("anna");
        buildAll("anna");
        accepted("anna", "READY_FOR_MATCH", null);
        assertEquals("Robot 1", opponent("anna"));
        concede("Robot 1", "anna");
        assertEquals("OVER", phase("anna"));
        assertEquals(0, gridWins("anna"));
    }

    @Test
    void decksFromDraftsOnlyMeetOtherDecksFromDrafts() {
        draftForTwo(1);
        for (String player : List.of("anna", "Bo")) kept.put(player, lobby.drafted(player).deck());
        for (String player : List.of("anna", "Bo")) accepted(player, "LEAVE_DRAFT", null);
        Map<String, Integer> forests = Map.of("Forest", 60), drafted = kept.get("anna").main();

        accepted("anna", "CHALLENGE", Map.of("player", "Bo", "limited", true));
        assertEquals("LIMITED", lobbies.get("Bo").get("incoming").get(0).get("format").asString());
        accepted("Bo", "ACCEPT_CHALLENGE", Map.of("player", "anna"));
        assertEquals("LIMITED", lobbies.get("anna").get("match").get("format").asString());
        refused("ILLEGAL_ACTION", "Bo", "CHOOSE_DECK", Map.of("deck", forests));
        refused("ILLEGAL_ACTION", "Bo", "CHOOSE_DECK", Map.of("deck", forests, "limited", UUID.randomUUID()));
        // A card that was never drafted, and a deck that is too small.
        Map<String, Integer> more = new HashMap<>(drafted);
        more.merge(kept.get("anna").main().keySet().stream().filter(name -> !Cube.BASIC_LANDS.contains(name)).findFirst().orElseThrow(), 1, Integer::sum);
        refused("INVALID_PAYLOAD", "anna", "CHOOSE_DECK", Map.of("deck", more, "limited", KEPT));
        refused("INVALID_PAYLOAD", "anna", "CHOOSE_DECK", Map.of("deck", Map.of("Forest", 39), "limited", KEPT));
        accepted("anna", "CHOOSE_DECK", Map.of("deck", drafted, "limited", KEPT));
        // What is left out of the deck of the draft can be changed before every match.
        accepted("Bo", "CHOOSE_DECK", Map.of("deck", Map.of("Forest", 40), "limited", KEPT));
        assertTrue(isInGame("anna") && isInGame("Bo"));
        waitFor(Duration.ofSeconds(1));
        assertTrue(lobbies.get("anna").get("stake").isNull(), "It does not count for the rating");
        accepted("Bo", "CONCEDE", null);

        accepted("anna", "CHALLENGE", Map.of("player", "Bo"));
        accepted("Bo", "ACCEPT_CHALLENGE", Map.of("player", "anna"));
        refused("ILLEGAL_ACTION", "anna", "CHOOSE_DECK", Map.of("deck", drafted, "limited", KEPT));
        accepted("anna", "CHOOSE_DECK", Map.of("deck", forests));
        accepted("Bo", "CHOOSE_DECK", Map.of("deck", forests));
        waitFor(Duration.ofSeconds(1));
        assertFalse(lobbies.get("anna").get("stake").isNull());
    }

    @Test
    void theDraftGoesOnAfterARestart() {
        open(3, 1, "anna", "Bo", "cilla");
        accepted("anna", "START_DRAFT", null);
        accepted("anna", "PICK", Map.of("card", pack("anna").getFirst()));
        Map<String, List<String>> packs = new HashMap<>();
        for (String player : List.of("anna", "Bo", "cilla")) packs.put(player, pack(player));
        // The former version did not know strong packs, or ask whether the robots may learn.
        saved.replaceAll((id, blob) -> new String(blob, StandardCharsets.UTF_8).replaceFirst(",\"learning\":.*", "}}").replace(",\"robot\":false}", "}").replace("\"draftFormat\":7", "\"draftFormat\":1").replace(",\"grid\":false}", "}").replace("\"strong\":false,", "")
                .getBytes(StandardCharsets.UTF_8));
        startServer();
        for (String player : List.of("anna", "Bo", "cilla")) assertEquals(packs.get(player), pack(player));
        assertEquals(1, drafts.get("anna").get("picking").get("picks").size());
        draftAll("anna", "Bo", "cilla");
        startServer();
        buildAll("anna", "Bo", "cilla");
        String without = List.of("anna", "Bo", "cilla").stream().filter(player -> opponent(player) == null).findFirst().orElseThrow();
        List<String> two = List.of("anna", "Bo", "cilla").stream().filter(player -> !player.equals(without)).toList();
        refused("ILLEGAL_ACTION", without, "READY_FOR_MATCH", null);
        readyAll(two.toArray(String[]::new));
        assertEquals(2, saved.size(), "The draft and the match");
        startServer();
        assertEquals("GAME_SNAPSHOT", send(two.getFirst(), "SYNC", null).get("type").asString());
        accepted(two.getFirst(), "CONCEDE", null);
        assertEquals(2, playing("anna").get("round").asInt());
        // The winner, the one without an opponent, and the loser, who has none in the second round.
        for (int place = 0; place < 3; place++) assertEquals(3, playing("anna").get("standings").get(place).get("points").asInt());
        String standings = playing("anna").get("standings").toString();
        assertTrue(standings.contains("\"games\":1.0"));
        // The version before did not keep how many games they won.
        saved.replaceAll((id, blob) -> new String(blob, StandardCharsets.UTF_8).replaceAll(",\"score\":(null|\\{[^}]*})", "").replace("\"draftFormat\":7", "\"draftFormat\":6").getBytes(StandardCharsets.UTF_8));
        startServer();
        assertEquals(standings, playing("anna").get("standings").toString());

        // The server stopped after a match was over, but before the draft knew.
        startServer();
        String one = opponent("anna") == null ? "Bo" : "anna", other = opponent(one);
        readyAll(one, other);
        saved.values().removeIf(blob -> !Drafts.isDraft(blob));
        startServer();
        for (JsonNode match : playing(one).get("matches")) assertFalse(match.get("started").asBoolean() && !match.get("over").asBoolean());
        readyAll(one, other);
        assertEquals(2, saved.size());
    }

    @Test
    void aTableCanHaveStrongPacks() {
        accepted("anna", "OPEN_DRAFT", Map.of("seats", 2, "withPower", true, "strong", true));
        assertTrue(lobbies.get("Bo").get("drafts").get(0).get("strong").asBoolean());
        accepted("anna", "START_DRAFT", null);
        assertTrue(drafts.get("anna").get("strong").asBoolean());
        assertTrue(Cube.STRONG.contains(pack("anna").getFirst()));
    }

    @Test
    void aPlayerCanLeaveAtAnyTimeExceptInAMatch() {
        open(3, 1, "anna", "Bo", "cilla");
        accepted("anna", "START_DRAFT", null);
        accepted("cilla", "LEAVE_DRAFT", null);
        assertTrue(lobbies.get("cilla").get("draft").isNull());
        refused("ILLEGAL_ACTION", "cilla", "PICK", Map.of("card", "Black Lotus"));
        draftAll("anna", "Bo");
        buildAll("anna", "Bo");
        accepted("Bo", "LEAVE_DRAFT", null);
        assertEquals("OVER", phase("anna"));
        assertEquals("anna", playing("anna").get("standings").get(0).get("player").asString());
        assertEquals(3, playing("anna").get("standings").get(0).get("points").asInt());
        accepted("anna", "LEAVE_DRAFT", null);
        refused("ILLEGAL_ACTION", "anna", "LEAVE_DRAFT", null);
        assertTrue(saved.isEmpty());
    }

    @Test
    void aTableEverybodyHasLeftIsGone() {
        open(4, 1, "anna", "Bo");
        connect("Bo", false);
        waitFor(Drafts.AWAY.minusSeconds(1));
        assertEquals(2, lobbies.get("cilla").get("drafts").get(0).get("players").size());
        waitFor(Duration.ofSeconds(1));
        assertEquals(1, lobbies.get("cilla").get("drafts").get(0).get("players").size());
        accepted("anna", "START_DRAFT", null);
        assertEquals(1, saved.size());
        accepted("anna", "LEAVE_DRAFT", null);
        assertTrue(saved.isEmpty());
    }

    /** Between the games of a match, basic lands can be added, and everything else must have been drafted. */
    @Test
    void sideboardingWithDraftedCards() {
        open(2, 3, "anna", "Bo");
        accepted("anna", "START_DRAFT", null);
        draftAll("anna", "Bo");
        List<String> own = texts(drafts.get("anna").get("building").get("drafted")), others = texts(drafts.get("Bo").get("building").get("drafted"));
        Map<String, Integer> main = new HashMap<>(Map.of("Plains", 39, own.getFirst(), 1));
        accepted("anna", "BUILD_DECK", Map.of("deck", main, "ready", true));
        Map<String, Object> green = deck("Bo", "Forest");
        accepted("Bo", "BUILD_DECK", green);
        readyAll("anna", "Bo");
        accepted("anna", "CONCEDE", null);
        send("anna", "SYNC", null);
        JsonNode sideboarding = games.get("anna").get("match").get("sideboarding");
        assertTrue(sideboarding.get("limited").asBoolean());
        assertEquals(14, sideboarding.get("sideboard").size());
        refused("INVALID_PAYLOAD", "anna", "SIDEBOARD", Map.of("deck", Map.of("Plains", 39)));
        refused("INVALID_PAYLOAD", "anna", "SIDEBOARD", Map.of("deck", Map.of("Plains", 39, others.getFirst(), 1)));
        accepted("anna", "SIDEBOARD", Map.of("deck", Map.of("Swamp", 40, own.get(1), 1)));
        assertEquals("PLAYING", phase("anna"));
        accepted("Bo", "SIDEBOARD", Map.of("deck", green.get("deck")));
        assertTrue(isInGame("anna"));
        assertEquals(34, games.get("anna").get("players").get(0).get("librarySize").asInt());
        accepted("anna", "CONCEDE", null);
        assertEquals("OVER", phase("anna"));
        assertEquals("Bo", playing("anna").get("standings").get(0).get("player").asString());
    }

    /** Four players who write their own messages: whatever they send in whatever order, the server answers and goes on, and it never takes long. */
    @Test
    void nonsenseToTheLobbyIsAnsweredAndNothingStumbles() {
        List<String> types = List.of("PING", "CREATE_GAME", "JOIN_GAME", "SYNC", "ADDS_NUMBERS", "LOCK_NUMBER", "SHOW_NUMBER", "SHUFFLE_PROOF", "CHALLENGE", "WITHDRAW_CHALLENGE", "ACCEPT_CHALLENGE",
                "DECLINE_CHALLENGE", "FIND_MATCH", "STOP_SEARCH", "CHOOSE_DECK", "LEAVE_MATCH", "SIDEBOARD", "OPEN_DRAFT", "JOIN_DRAFT", "LEAVE_DRAFT", "START_DRAFT", "PICK", "BUILD_DECK", "TRAIN_ROBOTS",
                "READY_FOR_MATCH", "INVITE_TO_DRAFT", "DECLINE_DRAFT", "SET_PROFILE", "UNLOCK_SLEEVE", "DECIDE", "SET_AUTOMATION", "CONCEDE", "CLAIM_WIN", "MY_ROBOT", "TEACH_ROBOT", "CHANGE_LESSON", "ROBOT_DECK", "NOTE_ROBOT", "DROP TABLE", "");
        List<String> fields = List.of("deck", "sideboard", "bestOf", "ruleset", "player", "seats", "withPower", "strong", "draft", "card", "ready", "lock", "number", "allowed", "affiliation", "avatar", "hidden",
                "kind", "begin", "action", "cardId", "looking", "moment", "verdict", "deed", "when", "lesson", "on", "text", "fullControl", "stops");
        Map<String, Integer> wrong = new java.util.TreeMap<>();
        int answered = 0, drafted = 0, played = 0;
        for (int seed = 0; seed < Integer.getInteger("nonsense.seeds", 6); seed++) {
            java.util.Random random = new java.util.Random(seed);
            startServer();
            drafts.clear();
            games.clear();
            for (int i = 0; i < 1_500; i++) {
                String player = EVERYBODY.get(random.nextInt(4)), type = types.get(random.nextInt(types.size()));
                Map<String, Object> payload = new HashMap<>();
                for (String field : fields) if (random.nextInt(3) == 0) payload.put(field, nonsense(random, player));
                // Often one that is almost right, so that they get into drafts and games.
                switch (random.nextInt(3) == 0 ? "" : type) {
                    case "OPEN_DRAFT" -> { payload.put("seats", 2 + random.nextInt(4)); payload.put("withPower", true); payload.put("strong", false); payload.put("bestOf", 1); }
                    case "CREATE_GAME", "JOIN_GAME", "CHOOSE_DECK", "FIND_MATCH", "BUILD_DECK", "SIDEBOARD" -> {
                        payload.put("deck", Map.of("Mountain", 60));
                        payload.put("sideboard", Map.of());
                        payload.put("bestOf", random.nextBoolean() ? 1 : 3);
                        payload.put("ruleset", "SWEDISH");
                        payload.put("kind", random.nextBoolean() ? "RANKED" : "CASUAL");
                        payload.put("ready", true);
                    }
                    case "CHALLENGE", "ACCEPT_CHALLENGE", "DECLINE_CHALLENGE" -> { payload.put("player", EVERYBODY.get(random.nextInt(4))); payload.put("bestOf", 1); payload.put("ruleset", "SWEDISH"); }
                    case "JOIN_DRAFT" -> { JsonNode open = lobbies.get(player); if (open != null && open.path("drafts").size() > 0) payload.put("draft", open.get("drafts").get(0).get("id").asString()); }
                    case "PICK" -> { if (drafts.containsKey(player) && drafts.get(player).hasNonNull("picking") && !pack(player).isEmpty()) payload.put("card", pack(player).getFirst()); }
                    default -> { }
                }
                long start = System.nanoTime();
                try {
                    JsonNode answer = send(player, type, random.nextInt(12) == 0 ? nonsense(random, player) : payload);
                    if (answer != null) answered++;
                    if (answer != null && answer.path("code").asString("").equals("INTERNAL_ERROR")) wrong.merge("Stumbled over " + type, 1, Integer::sum);
                    if (random.nextInt(20) == 0) waitFor(Duration.ofSeconds(random.nextInt(40)));
                    if (random.nextInt(40) == 0) connect(player, random.nextBoolean());
                } catch (RuntimeException escaped) {
                    wrong.merge(type + " threw " + escaped, 1, Integer::sum);
                }
                long millis = (System.nanoTime() - start) / 1_000_000;
                if (millis > 3_000) wrong.merge(type + " took " + millis + " ms", 1, Integer::sum);
            }
            if (drafts.values().stream().anyMatch(draft -> draft.hasNonNull("picking") || draft.hasNonNull("building"))) drafted++;
            if (!games.isEmpty()) played++;
        }
        assertEquals(Map.of(), wrong);
        assertTrue(answered > 1_000 && drafted > 0 && played > 0, answered + " answers, drafts in " + drafted + " and games in " + played);
    }

    private Object nonsense(java.util.Random random, String player) {
        return switch (random.nextInt(14)) {
            case 0 -> -1;
            case 1 -> Integer.MAX_VALUE;
            case 2 -> "";
            case 3 -> "\u0000\u202e<script>";
            case 4 -> "x".repeat(5_000);
            case 5 -> List.of();
            case 6 -> List.of(Map.of("a", 1), "b");
            case 7 -> Map.of("Mountain", -5);
            case 8 -> Map.of("Mountain", Integer.MAX_VALUE, "Forest", Integer.MAX_VALUE);
            case 9 -> Map.of("No such card", 4);
            case 10 -> true;
            case 11 -> UUID.randomUUID().toString();
            case 12 -> player;
            default -> 1.5e300;
        };
    }
}
