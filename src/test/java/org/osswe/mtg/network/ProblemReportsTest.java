package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osswe.mtg.engine.GameRuleViolation;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ProblemReportsTest {
    @TempDir private Path folder;
    private Instant now = Instant.parse("2026-12-23T12:00:00Z");
    private ProblemReports reports;

    @BeforeEach
    void setUp() {
        reports = new ProblemReports(folder.resolve("reports"), new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now; }
        });
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> files = Files.list(folder.resolve("reports"))) { return files.sorted().toList(); }
    }

    @Test
    void aReportIsKeptWithTheGame() throws IOException {
        reports.add("Åse", "  My Winter Orb did nothing ", "Firefox", () -> SavedGame.JSON.createObjectNode().put("turn", 7));
        assertEquals(1, files().size());
        JsonNode report = SavedGame.JSON.readTree(Files.readAllBytes(files().getFirst()));
        assertEquals("Åse", report.get("player").asString());
        assertEquals("My Winter Orb did nothing", report.get("text").asString());
        assertEquals(7, report.get("game").get("turn").asInt());
        assertTrue(files().getFirst().getFileName().toString().matches("20261223-120000-[0-9a-f]{16}-[0-9a-f]{8}\\.json"), "The name of the player is not in the name of the file");
    }

    @Test
    void emptyLongAndTooManyReportsAreRefused() throws IOException {
        assertThrows(GameRuleViolation.class, () -> reports.add("anna", " ", null, () -> null));
        assertThrows(GameRuleViolation.class, () -> reports.add("anna", "x".repeat(ProblemReports.LONGEST + 1), null, () -> null));
        for (int i = 0; i < ProblemReports.EACH_HOUR; i++) reports.add("anna", "Again", null, () -> null);
        assertThrows(GameRuleViolation.class, () -> reports.add("anna", "Again", null, () -> null));
        reports.add("bo", "Me too", null, () -> null);
        assertEquals(ProblemReports.EACH_HOUR + 1, files().size());
    }

    @Test
    void reportsDisappearWithTheAccountAndWithTime() throws IOException {
        Files.createDirectories(folder.resolve("reports"));
        Path other = Files.writeString(folder.resolve("reports").resolve("notes.txt"), "Not a report");
        reports.add("Anna", "One", null, () -> null);
        reports.add("bo", "Two", null, () -> null);
        reports.deleteFrom("anna");
        assertEquals(2, files().size());
        now = now.plus(ProblemReports.KEPT).minus(Duration.ofMinutes(1));
        reports.removeOld();
        assertEquals(2, files().size());
        now = now.plus(Duration.ofMinutes(2));
        reports.removeOld();
        assertEquals(List.of(other), files(), "Only reports are deleted");
    }
}
