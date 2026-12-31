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
        reports.add("Åse", "  My Winter Orb did nothing ", "Firefox", true, () -> SavedGame.JSON.createObjectNode().put("turn", 7));
        assertEquals(1, files().size());
        JsonNode report = SavedGame.JSON.readTree(Files.readAllBytes(files().getFirst()));
        assertEquals("Åse", report.get("player").asString());
        assertEquals("My Winter Orb did nothing", report.get("text").asString());
        assertEquals(7, report.get("game").get("turn").asInt());
        assertTrue(files().getFirst().getFileName().toString().matches("20261223-120000-[0-9a-f]{16}-[0-9a-f]{8}\\.json"), "The name of the player is not in the name of the file");
    }

    @Test
    void emptyLongAndTooManyReportsAreRefused() throws IOException {
        assertThrows(GameRuleViolation.class, () -> reports.add("anna", " ", null, true, () -> null));
        assertThrows(GameRuleViolation.class, () -> reports.add("anna", "x".repeat(ProblemReports.LONGEST + 1), null, true, () -> null));
        for (int i = 0; i < ProblemReports.EACH_HOUR; i++) reports.add("anna", "Again", null, true, () -> null);
        assertThrows(GameRuleViolation.class, () -> reports.add("anna", "Again", null, true, () -> null));
        reports.add("bo", "Me too", null, true, () -> null);
        assertEquals(ProblemReports.EACH_HOUR + 1, files().size());
    }

    @Test
    void reportsDisappearWithTheAccountAndWithTime() throws IOException {
        Files.createDirectories(folder.resolve("reports"));
        Path other = Files.writeString(folder.resolve("reports").resolve("notes.txt"), "Not a report");
        reports.add("Anna", "One", null, true, () -> null);
        reports.add("bo", "Two", null, true, () -> null);
        reports.deleteFrom("anna");
        assertEquals(2, files().size());
        now = now.plus(ProblemReports.KEPT).minus(Duration.ofMinutes(1));
        reports.removeOld();
        assertEquals(2, files().size());
        now = now.plus(Duration.ofMinutes(2));
        reports.removeOld();
        assertEquals(List.of(other), files(), "Only reports are deleted");
    }

    @Test
    void theWordsAreReadNewestFirstWithoutTheGame() throws IOException {
        reports.add("Åse", "My Winter Orb\ndid nothing", "Firefox", true, () -> SavedGame.JSON.createObjectNode().put("text", "Secret card").put("player", "bo"));
        now = now.plusSeconds(60);
        reports.add("bo", "Too slow", null, false, () -> null);
        Files.writeString(folder.resolve("reports").resolve("20261223-120200-0123456789abcdef-01234567.json"), "{\"at\": \"broken");
        assertEquals(List.of(new ProblemReports.Words("2026-12-23T12:01:00Z", "bo", "Too slow", "", false, false),
                new ProblemReports.Words("2026-12-23T12:00:00Z", "Åse", "My Winter Orb\ndid nothing", "Firefox", true, true)), reports.latest());
    }

    /** Reports from before players were told that Claude reads them have no such mark. */
    @Test
    void anOldReportIsNotTakenForOneThatClaudeMayRead() throws IOException {
        Files.createDirectories(folder.resolve("reports"));
        Files.writeString(folder.resolve("reports").resolve("20261220-120000-0123456789abcdef-01234567.json"),
                "{\"at\": \"2026-12-20T12:00:00Z\", \"player\": \"bo\", \"text\": \"Hi\", \"client\": \"\", \"game\": {\"toldOfClaude\": true}}");
        assertEquals(List.of(new ProblemReports.Words("2026-12-20T12:00:00Z", "bo", "Hi", "", true, false)), reports.latest());
    }

    @Test
    void onlyTheOwnerOfTheServerCanReadThem() {
        reports.add("bo", "Too slow", null, true, () -> null);
        ProblemController problems = new ProblemController(null, reports, " Joukainen ");
        for (String owner : List.of("Joukainen", "joukainen")) assertEquals(1, problems.read(() -> owner).getBody().problems().size(), owner);
        for (String other : List.of("bo", "Joukaine", "Joukainen2", "")) {
            assertEquals(404, problems.read(() -> other).getStatusCode().value(), other);
            assertNull(problems.read(() -> other).getBody(), other);
        }
        for (String nobody : List.of("", " ")) for (String player : List.of("Joukainen", "", " ")) {
            assertEquals(404, new ProblemController(null, reports, nobody).read(() -> player).getStatusCode().value(), "Without an owner, nobody can");
        }
    }

    @Test
    void noMoreThanTheLatestAreRead() throws IOException {
        for (int i = 0; i < ProblemReports.MOST_READ + 5; i++) {
            now = now.plusSeconds(1);
            reports.add("player" + i, "Report " + i, null, true, () -> null);
        }
        List<ProblemReports.Words> latest = reports.latest();
        assertEquals(ProblemReports.MOST_READ, latest.size());
        assertEquals("Report " + (ProblemReports.MOST_READ + 4), latest.getFirst().text());
    }
}
