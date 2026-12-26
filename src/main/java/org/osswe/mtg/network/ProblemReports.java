package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.account.AttemptLimiter;
import org.osswe.mtg.engine.GameRuleViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Problems that players have reported, one file each, for the owner of the server to read with {@code deploy/osswe.sh}. A report has the
 * game with both hands and libraries, so it must never be sent to a player.
 */
@Component
class ProblemReports {
    static final Duration KEPT = Duration.ofDays(90);
    static final int MOST = 500, MOST_EACH = 40, LONGEST = 2_000, EACH_HOUR = 5, MOST_LETTERS = 4_000_000;
    private static final Logger LOG = LoggerFactory.getLogger(ProblemReports.class);
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final Path folder;
    private final Clock clock;
    private final AttemptLimiter limiter;

    @Autowired
    ProblemReports(@Value("${os-swe.reports-folder}") String folder) { this(Path.of(folder), Clock.systemUTC()); }

    ProblemReports(Path folder, Clock clock) {
        this.folder = folder;
        this.clock = clock;
        limiter = new AttemptLimiter(EACH_HOUR, Duration.ofHours(1), clock);
    }

    /** @param game what {@link GameRoom#record} tells, or null outside a game */
    synchronized void add(String player, String text, String client, java.util.function.Supplier<ObjectNode> game) {
        if (text == null || text.isBlank()) throw new GameRuleViolation("Write what happened");
        if (text.length() > LONGEST) throw new GameRuleViolation("Use at most " + LONGEST + " characters");
        removeOld();
        if (files().size() >= MOST) throw new GameRuleViolation("There are too many reports already. Please tell the owner of the server");
        if (files().stream().filter(file -> isFrom(file, player)).count() >= MOST_EACH) throw new GameRuleViolation("You have sent very many reports already. Please tell the owner of the server");
        if (!limiter.allow(player)) throw new GameRuleViolation("You have sent many reports. Wait an hour before the next one");
        Instant now = clock.instant();
        ObjectNode report = SavedGame.JSON.createObjectNode();
        report.put("at", now.toString()).put("player", player).put("text", text.strip()).put("client", client == null ? "" : client.substring(0, Math.min(200, client.length())));
        ObjectNode told = game.get();
        // The record of the game has everything too.
        if (told != null && told.toString().length() > MOST_LETTERS) told.remove("history");
        report.set("game", told);
        String name = NAME.format(now) + "-" + mark(player) + "-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            Files.createDirectories(folder);
            Path unfinished = folder.resolve(name + ".part");
            Files.write(unfinished, SavedGame.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(report));
            Files.move(unfinished, folder.resolve(name + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        LOG.info("A player has reported a problem: {}", name);
    }

    /** Deletes what the player has reported. */
    synchronized void deleteFrom(String player) { delete(name -> name.contains("-" + mark(player) + "-")); }

    private static boolean isFrom(Path file, String player) { return file.getFileName().toString().contains("-" + mark(player) + "-"); }

    @Scheduled(fixedDelay = 3_600_000)
    synchronized void removeOld() {
        String oldest = NAME.format(clock.instant().minus(KEPT));
        delete(name -> name.compareTo(oldest) < 0);
    }

    private void delete(Predicate<String> old) {
        for (Path file : files()) {
            if (!old.test(file.getFileName().toString())) continue;
            try {
                Files.deleteIfExists(file);
            } catch (IOException failure) {
                LOG.error("The report {} could not be deleted", file.getFileName(), failure);
            }
        }
    }

    private List<Path> files() {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> all = Files.list(folder)) {
            return all.filter(file -> file.getFileName().toString().matches("\\d{8}-\\d{6}-.*\\.(json|part)")).toList();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** Says who a file is from, for all names on all file systems. */
    static String mark(String player) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(AccountService.key(player).getBytes(StandardCharsets.UTF_8)), 0, 8);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
