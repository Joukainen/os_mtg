package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps the games in the database, encrypted with AES-256-GCM. A copy of the database does not show anyone's hand unless
 * the key is copied too. It cannot protect against someone who controls the server, since the server must be able to read the games.
 */
@Component
class EncryptedGameStore implements GameStore {
    private static final Logger LOG = LoggerFactory.getLogger(EncryptedGameStore.class);
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int KEY_BYTES = 32, NONCE_BYTES = 12, TAG_BITS = 128;

    private final JdbcClient database;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    /**
     * @param givenKey the key in Base64; if it is empty, the key is read from the file
     * @param keyFile  is created with a new key if it does not exist
     */
    @Autowired
    EncryptedGameStore(JdbcClient database, @Value("${os-swe.games.key:}") String givenKey, @Value("${os-swe.games.key-file}") String keyFile)
            throws IOException {
        this(database, givenKey.isBlank() ? keyFrom(Path.of(keyFile)) : decode(givenKey));
    }

    EncryptedGameStore(JdbcClient database, byte[] key) {
        this.database = database;
        this.key = new SecretKeySpec(key, "AES");
    }

    @Override
    public void save(UUID gameId, byte[] game) {
        byte[] nonce = new byte[NONCE_BYTES];
        // A nonce must never be used twice with the same key.
        random.nextBytes(nonce);
        byte[] encrypted = apply(Cipher.ENCRYPT_MODE, gameId, nonce, ByteBuffer.wrap(game));
        database.sql("INSERT INTO saved_game (game_id, data) VALUES (?, ?) ON CONFLICT (game_id) DO UPDATE SET data = excluded.data, saved_at = CURRENT_TIMESTAMP")
                .params(gameId.toString(), ByteBuffer.allocate(NONCE_BYTES + encrypted.length).put(nonce).put(encrypted).array()).update();
    }

    @Override
    public void delete(UUID gameId) { database.sql("DELETE FROM saved_game WHERE game_id = ?").param(gameId.toString()).update(); }

    @Override
    public Map<UUID, byte[]> load() {
        Map<UUID, byte[]> games = new HashMap<>();
        database.sql("SELECT game_id, data FROM saved_game").query(row -> {
            UUID gameId = UUID.fromString(row.getString("game_id"));
            try {
                ByteBuffer data = ByteBuffer.wrap(row.getBytes("data"));
                byte[] nonce = new byte[NONCE_BYTES];
                data.get(nonce);
                games.put(gameId, apply(Cipher.DECRYPT_MODE, gameId, nonce, data));
            } catch (RuntimeException unreadable) {
                // It is kept, in case only the key is wrong.
                LOG.error("Saved game {} cannot be decrypted. Is it the right key?", gameId, unreadable);
            }
        });
        return games;
    }

    /** The game id is authenticated too, so that one saved game cannot be put in the place of another. */
    private byte[] apply(int mode, UUID gameId, byte[] nonce, ByteBuffer input) {
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(ByteBuffer.allocate(16).putLong(gameId.getMostSignificantBits()).putLong(gameId.getLeastSignificantBits()).flip());
            byte[] rest = new byte[input.remaining()];
            input.get(rest);
            return cipher.doFinal(rest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM failed", e);
        }
    }

    static byte[] keyFrom(Path file) throws IOException {
        if (!Files.exists(file)) {
            Path directory = file.toAbsolutePath().getParent();
            Files.createDirectories(directory);
            byte[] key = new byte[KEY_BYTES];
            new SecureRandom().nextBytes(key);
            try {
                // On Windows, the file gets the permissions of its directory.
                if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
                    Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
                } else {
                    Files.createFile(file);
                }
                Files.writeString(file, Base64.getEncoder().encodeToString(key), StandardOpenOption.WRITE);
            } catch (FileAlreadyExistsException another) {
                LOG.info("Another server created the key at the same time");
            }
        }
        return decode(Files.readString(file));
    }

    private static byte[] decode(String text) {
        byte[] key = Base64.getDecoder().decode(text.strip());
        if (key.length != KEY_BYTES) throw new IllegalArgumentException("The key for saved games must be " + KEY_BYTES + " bytes in Base64");
        return key;
    }
}
