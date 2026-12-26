package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterOutputStream;

/**
 * The records of the games, one file each, see {@link MatchLog}. The owner of the server reads them with {@code deploy/osswe.sh}.
 *
 * <p>Each line of a file is a block with the entries of one command: compressed, encrypted with the same key as the saved games, and in Base64.
 * The game and the number of the block are authenticated too, so that no block can be moved.
 */
@Component
class MatchLogs {
    static final Duration KEPT = Duration.ofDays(90);
    /** So that the records can never fill the disk of the server. */
    static final long MOST_BYTES = 2_000_000_000L;
    static final String ENDED = "ENDED";
    private static final Logger LOG = LoggerFactory.getLogger(MatchLogs.class);
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);
    private static final int NONCE_BYTES = 12, TAG_BITS = 128;

    private final Path folder;
    private final SecretKeySpec key;
    private final Clock clock;
    private final long mostBytes;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    MatchLogs(@Value("${os-swe.match-logs.folder}") String folder, @Value("${os-swe.games.key:}") String givenKey, @Value("${os-swe.games.key-file}") String keyFile) throws IOException {
        this(Path.of(folder), givenKey.isBlank() ? EncryptedGameStore.keyFrom(Path.of(keyFile)) : EncryptedGameStore.decode(givenKey), Clock.systemUTC(), MOST_BYTES);
    }

    MatchLogs(Path folder, byte[] key, Clock clock, long mostBytes) {
        this.folder = folder;
        this.key = new SecretKeySpec(key, "AES");
        this.clock = clock;
        this.mostBytes = mostBytes;
    }

    /** Goes on with the record of the game if there is one. */
    MatchLog of(UUID gameId) {
        return files().stream().filter(file -> gameOf(file).equals(gameId)).findFirst()
                .map(file -> new MatchLog(this, gameId, clock, file)).orElseGet(() -> new MatchLog(this, gameId, clock));
    }

    Path create(UUID gameId) throws IOException {
        Files.createDirectories(folder);
        return Files.createFile(folder.resolve(NAME.format(clock.instant()) + "-" + gameId + ".log"));
    }

    /** Returns how many bytes were written. */
    int append(Path file, UUID gameId, int block, String text) throws IOException {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(packed)) { out.write(text.getBytes(StandardCharsets.UTF_8)); }
        byte[] nonce = new byte[NONCE_BYTES];
        // A nonce must never be used twice with the same key.
        random.nextBytes(nonce);
        byte[] sealed = apply(Cipher.ENCRYPT_MODE, gameId, block, nonce, packed.toByteArray()), line = Arrays.copyOf(nonce, NONCE_BYTES + sealed.length);
        System.arraycopy(sealed, 0, line, NONCE_BYTES, sealed.length);
        String written = Base64.getEncoder().encodeToString(line) + "\n";
        Files.writeString(file, written, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        return written.length();
    }

    /** Takes away the end of a block that was being written when the server stopped. */
    void cut(Path file, long length) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) { channel.truncate(length); }
    }

    /**
     * @param entries    the text of each entry, up to the first fault
     * @param fault      what is wrong, or null when every entry fits the one before it
     * @param unfinished whether the server stopped while it wrote the last block, which is then left out
     * @param length     of the blocks that are whole, in bytes
     */
    record Read(List<String> entries, int blocks, String fault, boolean unfinished, long length) {
        String fingerprint() { return entries.isEmpty() ? MatchLog.FIRST : FairShuffle.sha256(entries.getLast()); }

        boolean isClosed() { return !entries.isEmpty() && ENDED.equals(SavedGame.JSON.readTree(entries.getLast()).path("what").asString("")); }
    }

    /** Reads a record and checks that every entry fits the one before it. */
    Read read(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.US_ASCII);
        int whole = text.lastIndexOf('\n') + 1, block = 0;
        boolean unfinished = whole < text.length();
        List<String> entries = new ArrayList<>();
        String last = MatchLog.FIRST;
        for (String line : text.substring(0, whole).lines().toList()) {
            String opened;
            try {
                byte[] sealed = Base64.getDecoder().decode(line);
                byte[] packed = apply(Cipher.DECRYPT_MODE, gameOf(file), block, Arrays.copyOf(sealed, NONCE_BYTES), Arrays.copyOfRange(sealed, NONCE_BYTES, sealed.length));
                ByteArrayOutputStream plain = new ByteArrayOutputStream();
                try (InflaterOutputStream out = new InflaterOutputStream(plain)) { out.write(packed); }
                opened = plain.toString(StandardCharsets.UTF_8);
            } catch (IOException | RuntimeException unreadable) {
                return new Read(entries, block, "Block " + (block + 1) + " has been changed, or the key is another one", unfinished, whole);
            }
            for (String entry : opened.split("\n")) {
                JsonNode json = SavedGame.JSON.readTree(entry);
                if (json.path("entry").asInt() != entries.size() + 1 || !json.path("before").asString("").equals(last)) {
                    return new Read(entries, block, "Entry " + (entries.size() + 1) + " does not fit the one before it", unfinished, whole);
                }
                entries.add(entry);
                last = FairShuffle.sha256(entry);
            }
            block++;
        }
        return new Read(entries, block, null, unfinished, whole);
    }

    private byte[] apply(int mode, UUID gameId, int block, byte[] nonce, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(("match-log:" + gameId + ":" + block).getBytes(StandardCharsets.US_ASCII));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("AES-GCM failed", failure);
        }
    }

    /**
     * Deletes what is older than {@link #KEPT}, and the largest ones if all of them together are too large. If it were the oldest, a player could
     * get rid of the records of others by filling new ones with nonsense.
     */
    @Scheduled(fixedDelay = 3_600_000)
    void removeOld() {
        String oldest = NAME.format(clock.instant().minus(KEPT));
        long bytes = 0;
        Map<Path, Long> sizes = new LinkedHashMap<>();
        for (Path file : files()) {
            if (file.getFileName().toString().compareTo(oldest) < 0) {
                delete(file);
                continue;
            }
            try {
                sizes.put(file, Files.size(file));
                bytes += sizes.get(file);
            } catch (IOException failure) {
                LOG.error("The record {} could not be measured", file.getFileName(), failure);
            }
        }
        // Of equally large ones, the oldest goes first.
        for (Map.Entry<Path, Long> largest : sizes.entrySet().stream().sorted(Map.Entry.<Path, Long>comparingByValue().reversed()).toList()) {
            if (bytes <= mostBytes) return;
            LOG.warn("The records of the games take too much space, so {} is deleted early", largest.getKey().getFileName());
            delete(largest.getKey());
            bytes -= largest.getValue();
        }
    }

    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException failure) {
            LOG.error("The record {} could not be deleted", file.getFileName(), failure);
        }
    }

    /** The oldest first. */
    List<Path> files() {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> all = Files.list(folder)) {
            return all.filter(file -> file.getFileName().toString().matches("\\d{8}-\\d{6}-[0-9a-f-]{36}\\.log")).sorted().toList();
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    static UUID gameOf(Path file) {
        String name = file.getFileName().toString();
        return UUID.fromString(name.substring(name.length() - 40, name.length() - 4));
    }
}
