package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Everything that happens in one game, with times. Every entry contains the hash of the one before it, so the hash of the last one, which both
 * players get when the game is over, fits only these entries. Not even the owner of the server can change one afterwards without it being seen.
 *
 * <p>The entries have the hidden cards, so they must never be sent to a player.
 */
final class MatchLog {
    /**
     * What both players get when the game is over.
     *
     * @param entries     how many entries there are
     * @param fingerprint the SHA-256 hash of the last one
     */
    record Receipt(int entries, String fingerprint) {}

    private static final Logger LOG = LoggerFactory.getLogger(MatchLog.class);
    static final String FIRST = "0".repeat(64);
    /** Many times a long game. Without a limit, two players could fill the space of all the others. */
    static final long MOST_BYTES = 6_000_000;

    private final MatchLogs logs;
    private final UUID gameId;
    private final Clock clock;
    private final List<String> waiting = new ArrayList<>();
    private Path file;
    private int blocks, entries;
    private String last = FIRST;
    /** After a failure, nothing more is written, and there is no receipt. */
    private boolean broken;
    private boolean closed;
    private long bytes;
    /** Nothing more is written until the game is over. */
    private boolean full;

    /** A new one. The file is made with the first entry. */
    MatchLog(MatchLogs logs, UUID gameId, Clock clock) {
        this.logs = logs;
        this.gameId = gameId;
        this.clock = clock;
    }

    /** Goes on with one from before the server was restarted. */
    MatchLog(MatchLogs logs, UUID gameId, Clock clock, Path file) {
        this(logs, gameId, clock);
        this.file = file;
        try {
            MatchLogs.Read read = logs.read(file);
            if (read.fault() != null) throw new IOException(read.fault());
            if (read.unfinished()) logs.cut(file, read.length());
            blocks = read.blocks();
            entries = read.entries().size();
            last = read.fingerprint();
            closed = read.isClosed();
            bytes = read.length();
        } catch (IOException | RuntimeException failure) {
            failed(failure);
        }
    }

    boolean isEmpty() { return entries == 0 && !broken; }

    /** Adds an entry, which is written by {@link #write}. */
    void add(ObjectNode what) {
        if (broken || closed || full) return;
        if (bytes > MOST_BYTES && !what.path("what").asString("").equals(MatchLogs.ENDED)) {
            full = true;
            what = SavedGame.JSON.createObjectNode().put("what", "TOO_LONG");
        }
        ObjectNode entry = SavedGame.JSON.createObjectNode();
        entry.put("entry", entries + 1).put("at", clock.instant().truncatedTo(ChronoUnit.MILLIS).toString()).put("before", last);
        entry.setAll(what);
        String line = SavedGame.JSON.writeValueAsString(entry);
        waiting.add(line);
        entries++;
        last = FairShuffle.sha256(line);
    }

    /** The game goes on even if it fails. */
    void write() {
        if (broken || waiting.isEmpty()) return;
        try {
            if (file == null) file = logs.create(gameId);
            bytes += logs.append(file, gameId, blocks, String.join("\n", waiting));
            blocks++;
            waiting.clear();
        } catch (IOException | RuntimeException failure) {
            failed(failure);
        }
    }

    /** Adds the last entry. After this, nothing can be added. */
    void close(ObjectNode end) {
        end.put("what", MatchLogs.ENDED);
        full = false;
        add(end);
        write();
        closed = true;
    }

    /** Null until the game is over, and if anything is missing. */
    Receipt receipt() { return closed && !broken ? new Receipt(entries, last) : null; }

    private void failed(Exception failure) {
        broken = true;
        LOG.error("The record of game {} could not be kept", gameId, failure);
    }
}
