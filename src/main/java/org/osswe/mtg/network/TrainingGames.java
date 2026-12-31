package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.draft.DraftTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Keeps the games of the players that the owner of the server has named, usually only the owner, so that a training robot can be
 * given better choices. A file has what one player saw before each decision, and what they decided. It never has the hidden cards or the name of
 * the opponent. Nobody is named unless the owner does it, and the page "Safety and your data" tells about it.
 *
 * <p>There is one compressed file for each game and player, with one JSON object on each line. The last one has the finished game.
 * A draft is one line in a file of its own, and is only kept for a player who has allowed it for that draft.
 */
@Component
class TrainingGames {
    static final int MOST = 1_000;
    /** How the line of a draft begins. */
    private static final String DRAFT = "{\"draft\":";
    private static final Logger LOG = LoggerFactory.getLogger(TrainingGames.class);
    /** For servers and tests that keep nothing. */
    static final TrainingGames NONE = new TrainingGames(List.of(), Path.of(""));

    private final Set<String> players;
    private final Path folder;

    @Autowired
    TrainingGames(@Value("${os-swe.training.players}") List<String> players, @Value("${os-swe.training.folder}") String folder) { this(players, Path.of(folder)); }

    TrainingGames(List<String> players, Path folder) {
        this.players = players.stream().filter(player -> !player.isBlank()).map(AccountService::key).collect(Collectors.toUnmodifiableSet());
        this.folder = folder;
    }

    boolean keeps(String player) { return !players.isEmpty() && players.contains(AccountService.key(player)); }

    /** @param view what the player saw when they decided, as it is sent to them */
    synchronized void decided(String player, UUID gameId, JsonNode view, JsonNode decision) {
        ObjectNode line = line(view);
        line.set("decision", decision);
        write(player, gameId, line, true);
    }

    /** Adds how the game ended, if the player has decided anything in it. */
    synchronized void finished(String player, UUID gameId, JsonNode view) { write(player, gameId, line(view), false); }

    /**
     * Keeps a draft that the player has left or finished, if they let the robots learn from it: their picks, deck and result, and nothing about
     * the others. It can be called again for the same draft.
     */
    synchronized void drafted(DraftTable table, String player) {
        DraftTable.Learning learning = table.learning(player);
        if (this == NONE || !learning.allowed() || learning.choices().isEmpty()) return;
        DraftTable.Standing result = table.standings().stream().filter(standing -> standing.player().equals(player)).findFirst().orElseThrow();
        Path file = file(player, table.id());
        ObjectNode draft = SavedGame.JSON.createObjectNode();
        ObjectNode options = SavedGame.JSON.valueToTree(table.options());
        // A player has written the name of a cube, so it is not kept.
        if (table.options().cube() != null) options.put("cube", "own"); else options.remove("cube");
        draft.set("options", options);
        draft.set("choices", SavedGame.JSON.valueToTree(learning.choices()));
        draft.set("deck", SavedGame.JSON.valueToTree(table.entrant(player).deck()));
        draft.put("wins", result.wins()).put("draws", result.draws()).put("losses", result.losses());
        ObjectNode line = SavedGame.JSON.createObjectNode();
        line.set("draft", draft);
        try {
            Files.deleteIfExists(file);
            write(player, table.id(), line, true);
        } catch (IOException failure) {
            LOG.error("Draft {} could not be kept for the robots", table.id(), failure);
        }
    }

    /** How many drafts the player has let the robots learn from. */
    synchronized int draftsOf(String player) {
        if (this == NONE) return 0;
        return (int) files().stream().filter(file -> file.getFileName().toString().startsWith(ProblemReports.mark(player) + "-")).filter(TrainingGames::isDraft).count();
    }

    /** The games are large, so only the beginning is read. */
    private static boolean isDraft(Path file) {
        try (GZIPInputStream in = new GZIPInputStream(Files.newInputStream(file))) {
            return DRAFT.equals(new String(in.readNBytes(DRAFT.length()), StandardCharsets.UTF_8));
        } catch (IOException failure) {
            LOG.error("{} could not be read", file.getFileName(), failure);
            return false;
        }
    }

    private Path file(String player, UUID id) { return folder.resolve(ProblemReports.mark(player) + "-" + id + ".jsonl.gz"); }

    /** Deletes the games of a player whose account is deleted. */
    synchronized void deleteFrom(String player) {
        for (Path file : files()) {
            if (!file.getFileName().toString().startsWith(ProblemReports.mark(player) + "-")) continue;
            try {
                Files.deleteIfExists(file);
            } catch (IOException failure) {
                LOG.error("The game {} could not be deleted", file.getFileName(), failure);
            }
        }
    }

    /** The view without what tells who the players are. The player who decides comes first. */
    private static ObjectNode line(JsonNode view) {
        ObjectNode copy = (ObjectNode) view.deepCopy();
        List<String> called = List.of("You", "Opponent");
        String own = copy.path("players").path(0).path("name").asString("");
        for (int i = 0; i < copy.path("players").size(); i++) {
            ObjectNode seat = (ObjectNode) copy.get("players").get(i);
            seat.put("name", called.get(i)).putNull("affiliation").putNull("avatar").putNull("sleeve").putNull("ownCards");
        }
        if (copy.path("match") instanceof ObjectNode match && match.path("winner").isString()) match.put("winner", called.get(match.get("winner").asString().equals(own) ? 0 : 1));
        ObjectNode line = SavedGame.JSON.createObjectNode();
        line.set("view", copy);
        return line;
    }

    /** Each line is compressed by itself, so that nothing is lost when the server stops. The game goes on if it fails. */
    private void write(String player, UUID gameId, ObjectNode line, boolean begin) {
        Path file = file(player, gameId);
        try {
            if (!Files.exists(file)) {
                if (!begin) return;
                if (files().size() >= MOST) {
                    LOG.warn("There are {} games for the training robot already, so no more are kept", MOST);
                    return;
                }
                Files.createDirectories(folder);
            }
            try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND))) {
                out.write((SavedGame.JSON.writeValueAsString(line) + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException failure) {
            LOG.error("Game {} could not be kept for the training robot", gameId, failure);
        }
    }

    private List<Path> files() {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> all = Files.list(folder)) {
            return all.filter(file -> file.getFileName().toString().endsWith(".jsonl.gz")).toList();
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }
}
