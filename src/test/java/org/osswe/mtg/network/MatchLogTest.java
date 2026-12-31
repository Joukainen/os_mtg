package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.engine.GameRuleViolation;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The record of every game, and the receipts that both players get. */
class MatchLogTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final Map<String, Integer> RED = Map.of("Mountain", 50, "Lightning Bolt", 4, "Shatter", 3, "Hill Giant", 3), GREEN = Map.of("Forest", 53, "Grizzly Bears", 4, "Crumble", 3);
    private static final GameClock.Limits SLOW = new GameClock.Limits(Duration.ofDays(9), Duration.ofDays(9), Duration.ofDays(9), Duration.ofDays(9), Duration.ofDays(9), Duration.ofDays(9));

    @TempDir Path folder;
    private final byte[] key = new byte[32];
    private final Map<UUID, byte[]> saved = new HashMap<>();
    private final GameStore store = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { saved.put(gameId, game); }
        @Override public void delete(UUID gameId) { saved.remove(gameId); }
        @Override public Map<UUID, byte[]> load() { return Map.copyOf(saved); }
    };
    private final JsonMapper json = JsonMapper.builder().build();
    private Instant now = Instant.parse("2026-12-26T12:00:00Z");
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    private GameCommandDispatcher dispatcher;
    private MatchLogs logs;
    private final Map<String, JsonNode> views = new HashMap<>();

    @BeforeEach
    void startServer() {
        logs = logs(key);
        GameLobby lobby = new GameLobby(CATALOG, store, new MemoryProfiles(), () -> now, SLOW);
        lobby.keepRecords(logs);
        dispatcher = new GameCommandDispatcher(lobby, json);
        for (String player : List.of("anna", "Bo")) dispatcher.connectionChanged(player, () -> true, this::push);
    }

    private MatchLogs logs(byte[] withKey) { return new MatchLogs(folder, withKey, clock, 1_000_000); }

    private void push(String player, ServerMessage message) {
        JsonNode read = json.readTree(json.writeValueAsString(message));
        if (message.type().startsWith("GAME_") && read.get("payload").has("view")) views.put(player, read.get("payload").get("view"));
    }

    private JsonNode send(String player, String type, Object payload) {
        JsonNode view = views.get(player);
        ClientCommand command = new ClientCommand(type, UUID.randomUUID(), view == null ? null : UUID.fromString(view.get("gameId").asString()),
                type.equals("DECIDE") ? view.get("revision").asLong() : null, payload == null ? null : json.valueToTree(payload));
        return dispatcher.dispatch(player, command, this::push).map(answer -> json.<JsonNode>valueToTree(answer)).orElse(null);
    }

    private void play() {
        assertNull(send("anna", "CHALLENGE", Map.of("player", "Bo", "bestOf", 1)));
        assertNull(send("Bo", "ACCEPT_CHALLENGE", Map.of("player", "anna")));
        assertNull(send("anna", "CHOOSE_DECK", Map.of("deck", RED, "sideboard", Map.of())));
        assertNull(send("Bo", "CHOOSE_DECK", Map.of("deck", GREEN, "sideboard", Map.of())));
        assertNull(send(waitingFor(), "DECIDE", Map.of("action", "PLAY_FIRST")));
        String first = waitingFor();
        assertNull(send(first, "DECIDE", Map.of("action", "KEEP")));
        assertNull(send(first.equals("anna") ? "Bo" : "anna", "DECIDE", Map.of("action", "KEEP")));
    }

    private String waitingFor() { return views.get("anna").get("waitingFor").equals(views.get("anna").get("you")) ? "anna" : "Bo"; }

    private Path onlyFile() {
        assertEquals(1, logs.files().size());
        return logs.files().getFirst();
    }

    private List<JsonNode> entries() throws IOException {
        MatchLogs.Read read = logs.read(onlyFile());
        assertNull(read.fault());
        return read.entries().stream().map(json::readTree).toList();
    }

    private static String sha256(String text) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }

    @Test
    void bothPlayersGetTheFingerprintOfEverythingThatHappened() throws Exception {
        play();
        assertTrue(views.get("anna").get("receipt").isNull());
        now = now.plusSeconds(5);
        String player = waitingFor(), card = views.get(player).get("hand").get(0).get("id").asString();
        assertEquals("ILLEGAL_ACTION", send(player, "DECIDE", Map.of("action", "ADD_MANA", "cardId", card, "mana", "R")).get("code").asString());
        dispatcher.connectionChanged("Bo", () -> false, this::push);
        now = now.plusSeconds(5);
        assertNull(send("anna", "CONCEDE", null));
        JsonNode receipt = views.get("anna").get("receipt");
        assertEquals(receipt, views.get("Bo").get("receipt"));
        assertEquals(receipt, send("anna", "SYNC", null).get("payload").get("view").get("receipt"));

        // As somebody would check it who only has the text and the receipt.
        List<String> lines = List.of(reader("raw", views.get("anna").get("gameId").asString()).split("\n"));
        assertEquals(lines.size(), receipt.get("entries").asInt());
        String before = "0".repeat(64);
        for (String line : lines) {
            assertEquals(before, json.readTree(line).get("before").asString());
            before = sha256(line);
        }
        assertEquals(before, receipt.get("fingerprint").asString());

        List<String> what = entries().stream().map(entry -> entry.get("what").asString()).toList();
        assertEquals("BEGAN", what.getFirst());
        assertEquals("ENDED", what.getLast());
        assertTrue(what.containsAll(List.of("DECIDED", "HAPPENED", "REFUSED", "DISCONNECTED", "CONCEDED")), what.toString());
        JsonNode refused = entries().get(what.indexOf("REFUSED")), ended = entries().getLast();
        assertEquals("2026-12-26T12:00:05Z", refused.get("at").asString());
        assertEquals(player, refused.get("player").asString());
        assertEquals("anna", ended.get("lost").get(0).asString());
        assertEquals(sha256("ost-secret:" + ended.get("shuffle").get("secret").asString()), views.get("Bo").get("shuffleLock").asString());
    }

    @Test
    void nobodyCanReadOrChangeIt() throws Exception {
        play();
        assertNull(send("anna", "CONCEDE", null));
        Path file = onlyFile();
        List<String> blocks = Files.readAllLines(file);
        assertFalse(String.join("", blocks).contains("anna"));
        assertNotNull(logs(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16}).read(file).fault());

        List<String> missing = new ArrayList<>(blocks), moved = new ArrayList<>(blocks);
        missing.remove(1);
        Collections.swap(moved, 1, 2);
        for (List<String> changed : List.of(missing, moved)) {
            Files.write(file, changed);
            assertNotNull(logs.read(file).fault());
            assertTrue(reader("list").contains("DOES NOT FIT"));
        }
        // Somebody with the key can write a new record, but not one with the same receipt.
        Files.write(file, blocks);
        String text = String.join("\n", logs.read(file).entries().subList(0, 1));
        Files.delete(file);
        logs.append(Files.createFile(file), MatchLogs.gameOf(file), 0, text.replace("\"anna\"", "\"Anna\""));
        assertNull(logs.read(file).fault());
        assertNotEquals(views.get("anna").get("receipt").get("fingerprint").asString(), logs.read(file).fingerprint());
    }

    @Test
    void itGoesOnAfterARestart() throws Exception {
        play();
        Files.writeString(onlyFile(), "half a bl", StandardOpenOption.APPEND);
        startServer();
        assertTrue(entries().stream().anyMatch(entry -> entry.get("what").asString().equals("GOES_ON_AFTER_RESTART")));
        assertNull(send("Bo", "CONCEDE", null));
        MatchLogs.Read read = logs.read(onlyFile());
        assertTrue(read.isClosed());
        assertFalse(read.unfinished());
        assertEquals(read.fingerprint(), views.get("Bo").get("receipt").get("fingerprint").asString());
    }

    @Test
    void aGameWithoutAWholeRecordGoesOnWithoutAReceipt() throws Exception {
        play();
        Files.writeString(onlyFile(), "nothing\n", StandardOpenOption.APPEND);
        startServer();
        assertNull(send("Bo", "CONCEDE", null));
        assertEquals("FINISHED", views.get("Bo").get("phase").asString());
        assertTrue(views.get("Bo").get("receipt").isNull());
    }

    /** From the first entry and the cards that moved, one can tell where every card was at the end. */
    @Test
    void theRecordTellsWhereEveryCardWent() throws Exception {
        DeckList deck = DeckList.of(CATALOG, Ruleset.SWEDISH, new TreeMap<>(Map.of("Mountain", 32, "Lightning Bolt", 4, "Hill Giant", 4, "Wheel of Fortune", 1, "Black Lotus", 1, "Ironclaw Orcs", 4, "Mons's Goblin Raiders", 4, "Ball Lightning", 4, "Chain Lightning", 4, "Mishra's Factory", 2)), Map.of());
        Random random = new Random(5);
        long bytes = 0;
        for (int round = 0; round < 3; round++) {
            FairShuffle shuffle = new FairShuffle(new SecureRandom(), List.of("Robot a", "Robot b"));
            UUID id = UUID.randomUUID();
            GameRoom room = new GameRoom(id, "Robot a", deck, "Robot b", deck, CATALOG, shuffle, random, new GameClock(SLOW, () -> now), store);
            room.record(logs.of(id));
            room.prepare(Set.of(), now, (player, ask) -> { }, (player, update) -> { });
            List<PlayerDecision> refused = new ArrayList<>();
            for (int moves = 0; moves < 3_000 && !room.isFinished(); moves++) {
                String player = room.waitsFor("Robot a") ? "Robot a" : "Robot b";
                GameView view = room.view(player);
                PlayerDecision decision = new RobotPlayer(view, random, DeckAdvice.NONE).decide(refused, List.of());
                try {
                    room.decide(player, view.revision(), decision, (name, update) -> { });
                    refused.clear();
                } catch (GameRoom.ConfirmPayment ask) {
                    room.decide(player, view.revision(), decision.paidWith(ask.payment().taps()), (name, update) -> { });
                } catch (GameRuleViolation | IllegalArgumentException refusal) {
                    refused.add(decision);
                }
            }
            assertTrue(room.isFinished());
            Path file = logs.files().stream().filter(each -> MatchLogs.gameOf(each).equals(id)).findFirst().orElseThrow();
            MatchLogs.Read read = logs.read(file);
            assertNull(read.fault());
            assertEquals(read.fingerprint(), room.view("Robot a").receipt().fingerprint());
            bytes = Math.max(bytes, Files.size(file));
            Map<String, String> zones = new HashMap<>();
            for (String line : read.entries()) {
                JsonNode entry = json.readTree(line);
                for (String player : List.of("Robot a", "Robot b")) {
                    for (String zone : List.of("library", "hand")) entry.path(player).path(zone).forEach(card -> zones.put(card.asString(), zone.toUpperCase(Locale.ROOT)));
                }
                entry.path("others").properties().forEach(card -> zones.put(card.getKey(), card.getValue().asString()));
                entry.path("moved").properties().forEach(card -> zones.put(card.getKey(), card.getValue().asString().replaceFirst(".* to ", "")));
            }
            JsonNode cards = room.record().get("now").get("state").get("cardInstances");
            cards.properties().forEach(card -> assertEquals(card.getValue().get("zone").asString(), zones.get(card.getKey())));
            assertFalse(cards.isEmpty());
        }
        System.out.println("A record of a whole game takes up to " + bytes + " bytes");
        assertTrue(bytes < 400_000, "A record takes " + bytes + " bytes");
    }

    @Test
    void theOwnerReadsItWithNames() throws Exception {
        assertEquals("No games are recorded yet.\n", reader("list"));
        play();
        assertTrue(reader("list").contains("anna - Bo  not over"));
        String game = views.get("anna").get("gameId").asString();
        assertTrue(reader("show", game.substring(0, 8)).contains("none, because the game is not over"));
        assertNull(send("Bo", "CONCEDE", null));
        String shown = reader("show", game);
        assertTrue(shown.contains("Lightning Bolt"));
        assertTrue(shown.contains("Every entry fits the one before it."));
        assertTrue(shown.contains("Receipt: " + views.get("anna").get("receipt").get("fingerprint").asString()));
        assertEquals("There is no record of this game.\n", reader("show", "x"));
        assertTrue(reader("delete", game).startsWith("Use:"));
    }

    @Test
    void theOldestOnesAreDeleted() throws IOException {
        play();
        Path file = onlyFile();
        now = now.plus(Duration.ofDays(89));
        logs.removeOld();
        assertTrue(Files.exists(file));
        new MatchLogs(folder, key, clock, 10).removeOld();
        assertFalse(Files.exists(file));
        Files.writeString(file, "");
        now = now.plus(Duration.ofDays(2));
        logs.removeOld();
        assertFalse(Files.exists(file));
    }

    /** Whoever fills the records of their own games with nonsense must not get rid of the records of others. */
    @Test
    void theLargestOnesGoFirstWhenThereIsTooLittleSpace() throws IOException {
        play();
        Path small = onlyFile(), large = small.resolveSibling(small.getFileName().toString().substring(0, 16) + java.util.UUID.randomUUID() + ".log");
        assertNotEquals(small, large);
        Files.write(large, new byte[(int) Files.size(small) + 1_000]);
        new MatchLogs(folder, key, clock, Files.size(small) + 500).removeOld();
        assertTrue(Files.exists(small));
        assertFalse(Files.exists(large));
    }

    private String reader(String... arguments) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new MatchLogReader(logs, new PrintStream(out, true, StandardCharsets.UTF_8)).run(List.of(arguments));
        return out.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
