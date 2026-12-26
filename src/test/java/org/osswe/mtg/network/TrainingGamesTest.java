package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osswe.mtg.card.CardCatalog;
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
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** What is kept of the games of a player who trains the robot. */
class TrainingGamesTest {
    private static final GameStore NO_STORE = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { }
        @Override public void delete(UUID gameId) { }
        @Override public Map<UUID, byte[]> load() { return Map.of(); }
    };

    @TempDir private Path folder;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, JsonNode> views = new HashMap<>();
    private UUID gameId;

    private GameCommandDispatcher server(TrainingGames training) {
        GameClock.Limits limits = new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10));
        return new GameCommandDispatcher(new GameLobby(CardCatalog.load(), NO_STORE, new MemoryProfiles(), () -> Instant.EPOCH, limits), json, training);
    }

    private ServerMessage send(GameCommandDispatcher server, String player, String type, Object payload) {
        Long revision = type.equals("DECIDE") ? views.get(player).get("revision").asLong() : null;
        return server.dispatch(player, new ClientCommand(type, UUID.randomUUID(), gameId, revision, payload == null ? null : json.valueToTree(payload)), (to, message) -> {
            JsonNode view = json.<JsonNode>valueToTree(message).path("payload").path("view");
            if (view.isObject()) views.put(to, view);
        }).orElse(null);
    }

    /** Both keep, and then the first of them passes and concedes. */
    private void play(GameCommandDispatcher server) {
        gameId = null;
        gameId = send(server, "Anna Berg", "CREATE_GAME", Map.of("deck", Map.of("Mountain", 60))).gameId();
        assertNull(send(server, "Secret Bo", "JOIN_GAME", Map.of("deck", Map.of("Forest", 60))));
        for (int i = 0; i < 3; i++) {
            String player = views.get("Anna Berg").get("decision").isNull() ? "Secret Bo" : "Anna Berg";
            assertNull(send(server, player, "DECIDE", Map.of("action", i == 0 ? "PLAY_FIRST" : "KEEP")));
        }
        assertNull(send(server, "Secret Bo", "CONCEDE", null));
    }

    private List<Path> files() throws IOException {
        if (!Files.exists(folder.resolve("training"))) return List.of();
        try (Stream<Path> files = Files.list(folder.resolve("training"))) { return files.toList(); }
    }

    @Test
    void whatThePlayerSawAndDecidedIsKept() throws IOException {
        TrainingGames training = new TrainingGames(List.of("anna berg"), folder.resolve("training"));
        play(server(training));
        assertEquals(1, files().size());
        String text;
        try (GZIPInputStream in = new GZIPInputStream(Files.newInputStream(files().getFirst()))) { text = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        List<JsonNode> lines = text.lines().map(json::readTree).toList();
        // Whoever has the higher dice has also chosen who begins.
        boolean chose = lines.getFirst().get("decision").get("action").asString().equals("PLAY_FIRST");
        assertEquals(chose ? 3 : 2, lines.size());
        JsonNode kept = lines.get(lines.size() - 2);
        assertEquals("KEEP", kept.get("decision").get("action").asString());
        assertEquals(7, kept.get("view").get("hand").size());
        assertEquals("OPENING_HANDS", lines.getFirst().get("view").get("phase").asString());
        JsonNode end = lines.getLast().get("view");
        assertEquals("FINISHED", end.get("phase").asString());
        assertEquals(end.get("you"), end.get("winner"));
        assertFalse(lines.getLast().has("decision"));
        // Nothing about who they are, and none of the opponent's cards.
        assertFalse(text.contains("Secret") || text.contains("Berg") || text.contains("Forest"));
        assertEquals("Opponent", end.get("players").get(1).get("name").asString());
        assertFalse(files().getFirst().getFileName().toString().contains("nna"));

        training.deleteFrom("Secret Bo");
        assertEquals(1, files().size());
        training.deleteFrom("Anna Berg");
        assertEquals(List.of(), files());
    }

    @Test
    void nothingIsKeptOfOthers() throws IOException {
        play(server(new TrainingGames(List.of("Carl", ""), folder.resolve("training"))));
        play(server(new TrainingGames(List.of(), folder.resolve("training"))));
        assertEquals(List.of(), files());
    }

    @Test
    void theGameGoesOnWhenItCannotBeKept() throws IOException {
        Files.writeString(folder.resolve("training"), "A file is in the way");
        play(server(new TrainingGames(List.of("Anna Berg"), folder.resolve("training"))));
        assertEquals("FINISHED", views.get("Anna Berg").get("phase").asString());
    }
}
