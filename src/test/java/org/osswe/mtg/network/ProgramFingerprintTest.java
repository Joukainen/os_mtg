package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ProgramFingerprintTest {
    private static final Map<String, String> FILES = Map.of("META-INF/MANIFEST.MF", "Main\n", "BOOT-INF/classes/A.class", "a", "BOOT-INF/classpath.idx", "- one\n- two\n");
    /** From .github/scripts/check_program.py, which must count in the same way. */
    private static final String FINGERPRINT = "2f89feaeaa558ee459bac96911628934f5e9a82dcbdb0f59bab7f8e196b5c68a";

    @TempDir Path folder;

    private ProgramFingerprint.Program program(Map<String, String> changed) throws IOException {
        Map<String, String> files = new TreeMap<>(FILES);
        files.putAll(changed);
        Path jar = Files.createTempFile(folder, "server", ".jar");
        try (OutputStream file = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(file)) {
            zip.putNextEntry(new ZipEntry("BOOT-INF/"));
            for (Map.Entry<String, String> entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        return new ProgramFingerprint(jar.toFile()).program();
    }

    @Test
    void theSameFilesGiveTheSameFingerprint() throws IOException {
        assertEquals(new ProgramFingerprint.Program(FINGERPRINT, 3, 0), program(Map.of()));
        assertEquals(FINGERPRINT, program(Map.of("BOOT-INF/classpath.idx", "- two\n- one\n")).fingerprint(), "The order of the libraries does not count");
    }

    @Test
    void everyOtherChangeIsSeen() throws IOException {
        assertNotEquals(FINGERPRINT, program(Map.of("BOOT-INF/classes/A.class", "b")).fingerprint());
        assertNotEquals(FINGERPRINT, program(Map.of("BOOT-INF/classes/B.class", "")).fingerprint());
        assertNotEquals(FINGERPRINT, program(Map.of("BOOT-INF/classpath.idx", "- one\n- three\n")).fingerprint());
        assertNotEquals(FINGERPRINT, program(Map.of("BOOT-INF/classes/private/other.txt", "x")).fingerprint());
    }

    @Test
    void thePrivatePicturesAreOnlyCounted() throws IOException {
        assertEquals(new ProgramFingerprint.Program(FINGERPRINT, 3, 1), program(Map.of("BOOT-INF/classes/private/playmat/playmat.jpg", "x")));
    }

    @Test
    void aServerThatIsNotPackedHasNoFingerprint() {
        assertNull(new ProgramFingerprint(folder.toFile()).program().fingerprint());
        assertNull(new ProgramFingerprint(null).program().fingerprint());
    }
}
