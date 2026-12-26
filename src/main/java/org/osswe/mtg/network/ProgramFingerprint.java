package org.osswe.mtg.network;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.system.ApplicationHome;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;

/**
 * Tells everybody the fingerprint of the program that this server was started from. Whoever builds the open code gets the same one, so a
 * server that runs something else by mistake is found out. It is no proof against somebody who controls the server: a changed program can
 * tell any fingerprint it likes.
 */
@RestController
class ProgramFingerprint {
    /** The pictures of the owner, which are not in the open code. They are counted, but not a part of the fingerprint. */
    private static final String PRIVATE = "BOOT-INF/classes/private/playmat/";
    /** The order of the lines in this list of libraries depends on the computer that built the program. */
    private static final String LIBRARIES = "BOOT-INF/classpath.idx";

    /**
     * @param fingerprint the SHA-256 of one line for each file, sorted by path: the SHA-256 of the file, two spaces, and the path. It is
     *                    null when the server was not started from a packed program
     * @param privateFiles how many files are not in the open code
     */
    record Program(String fingerprint, int files, int privateFiles) {}

    private final Program program;

    /** Reads the program at the start, since the file can be replaced by a newer one while the server runs. */
    @Autowired
    ProgramFingerprint() { this(new ApplicationHome(ProgramFingerprint.class).getSource()); }

    ProgramFingerprint(File source) { program = source != null && source.isFile() ? read(source) : new Program(null, 0, 0); }

    @GetMapping("/api/program")
    Program program() { return program; }

    private static Program read(File source) {
        try (JarFile jar = new JarFile(source)) {
            List<ZipEntry> all = jar.stream().filter(entry -> !entry.isDirectory()).map(ZipEntry.class::cast).toList();
            List<String> open = all.stream().map(ZipEntry::getName).filter(path -> !path.startsWith(PRIVATE)).sorted().toList();
            MessageDigest sum = sha256();
            for (String path : open) {
                sum.update((HexFormat.of().formatHex(hash(jar, path)) + "  " + path + "\n").getBytes(StandardCharsets.UTF_8));
            }
            return new Program(HexFormat.of().formatHex(sum.digest()), open.size(), all.size() - open.size());
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private static byte[] hash(JarFile jar, String path) throws IOException {
        MessageDigest hash = sha256();
        try (InputStream content = jar.getInputStream(jar.getEntry(path))) {
            if (path.equals(LIBRARIES)) {
                String lines = new String(content.readAllBytes(), StandardCharsets.UTF_8);
                return hash.digest(lines.lines().sorted().collect(Collectors.joining("\n")).getBytes(StandardCharsets.UTF_8));
            }
            byte[] part = new byte[65_536];
            for (int length = content.read(part); length >= 0; length = content.read(part)) hash.update(part, 0, length);
        }
        return hash.digest();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
