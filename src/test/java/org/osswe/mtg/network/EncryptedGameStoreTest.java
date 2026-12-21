package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the real database in memory. */
@SpringBootTest
class EncryptedGameStoreTest {
    private static final byte[] GAME = "a hand with Black Lotus".getBytes(StandardCharsets.UTF_8);

    @Autowired private JdbcClient database;
    @Autowired private GameStore store;
    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void setUp() { database.sql("DELETE FROM saved_game").update(); }

    private byte[] stored(UUID game) {
        return database.sql("SELECT data FROM saved_game WHERE game_id = ?").param(game.toString()).query((row, number) -> row.getBytes(1)).single();
    }

    @Test
    void aGameIsReadableOnlyWithTheKey() {
        store.save(id, GAME);
        assertArrayEquals(GAME, store.load().get(id));
        assertFalse(new String(stored(id), StandardCharsets.ISO_8859_1).contains("Lotus"));
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;
        assertEquals(Map.of(), new EncryptedGameStore(database, otherKey).load());
        assertEquals(1, store.load().size(), "It is still there for the right key");
    }

    @Test
    void savingAgainReplacesTheGameWithANewNonce() {
        store.save(id, GAME);
        byte[] first = stored(id);
        store.save(id, GAME);
        assertFalse(java.util.Arrays.equals(first, 0, 12, stored(id), 0, 12));
        assertEquals(1, store.load().size());
        store.delete(id);
        assertEquals(Map.of(), store.load());
    }

    @Test
    void changedOrSwappedGamesAreRefused() {
        store.save(id, GAME);
        UUID other = UUID.randomUUID();
        database.sql("INSERT INTO saved_game (game_id, data) VALUES (?, ?)").params(other.toString(), stored(id)).update();
        assertEquals(java.util.Set.of(id), store.load().keySet());
        byte[] changed = stored(id);
        changed[changed.length - 1] ^= 1;
        database.sql("UPDATE saved_game SET data = ? WHERE game_id = ?").params(changed, id.toString()).update();
        assertEquals(Map.of(), store.load());
    }

    @Test
    void theKeyFileIsCreatedOnceAndThenUsedAgain(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("data/games.key");
        byte[] key = EncryptedGameStore.keyFrom(file);
        assertEquals(32, key.length);
        assertArrayEquals(key, EncryptedGameStore.keyFrom(file));
        assertFalse(java.util.Arrays.equals(key, EncryptedGameStore.keyFrom(directory.resolve("other.key"))));
    }
}
