package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class StaticPicturesTest {
    /** ffmpeg can write a JPEG with the narrow range of video and say so only in a comment. Browsers do not read it, so black turns grey and the painting looks pale. */
    @Test
    void noPictureHasTheNarrowRangeOfVideo() throws IOException {
        List<Path> pictures;
        try (Stream<Path> files = Files.walk(Path.of("src/main/resources/static/img"))) {
            pictures = files.filter(file -> file.toString().endsWith(".jpg")).toList();
        }
        assertFalse(pictures.isEmpty());
        List<Path> pale = pictures.stream().filter(StaticPicturesTest::isPale).toList();
        assertEquals(List.of(), pale);
    }

    private static boolean isPale(Path picture) {
        try {
            return new String(Files.readAllBytes(picture), StandardCharsets.ISO_8859_1).contains("CS=ITU601");
        } catch (IOException broken) {
            throw new java.io.UncheckedIOException(broken);
        }
    }
}
