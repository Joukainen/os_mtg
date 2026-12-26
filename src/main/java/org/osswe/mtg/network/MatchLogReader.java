package org.osswe.mtg.network;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Lets the owner of the server read the record of a game, for example when somebody is accused of cheating. {@code deploy/osswe.sh} starts it. */
public final class MatchLogReader {
    private static final Pattern ID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final MatchLogs logs;
    private final PrintStream out;

    MatchLogReader(MatchLogs logs, PrintStream out) {
        this.logs = logs;
        this.out = out;
    }

    /** @param arguments {@code list}, {@code show} with the beginning of a game id, or {@code raw} with the same */
    public static int run(List<String> arguments, Map<String, String> environment, PrintStream out) throws IOException {
        Path data = Path.of(environment.getOrDefault("OS_SWE_DATA_DIR", "./data/local")), keyFile = data.resolve("games.key");
        String given = environment.getOrDefault("OS_SWE_GAME_KEY", "");
        if (given.isBlank() && !Files.exists(keyFile)) {
            out.println("There is no key for the records in " + data);
            return 1;
        }
        byte[] key = given.isBlank() ? EncryptedGameStore.keyFrom(keyFile) : EncryptedGameStore.decode(given);
        return new MatchLogReader(new MatchLogs(data.resolve("match-logs"), key, Clock.systemUTC(), MatchLogs.MOST_BYTES), out).run(arguments);
    }

    int run(List<String> arguments) throws IOException {
        if (arguments.equals(List.of("list"))) return list();
        if (arguments.size() == 2 && List.of("show", "raw").contains(arguments.getFirst())) {
            List<Path> found = logs.files().stream().filter(file -> MatchLogs.gameOf(file).toString().startsWith(arguments.getLast())).toList();
            if (found.size() == 1) return show(found.getFirst(), arguments.getFirst().equals("raw"));
            out.println(found.isEmpty() ? "There is no record of this game." : "There are several games that begin like this. Write more of it.");
            return 1;
        }
        out.println("Use: list | show <game> | raw <game>");
        return 2;
    }

    private int list() throws IOException {
        if (logs.files().isEmpty()) out.println("No games are recorded yet.");
        for (Path file : logs.files()) {
            MatchLogs.Read read = logs.read(file);
            JsonNode first = read.entries().isEmpty() ? SavedGame.JSON.createObjectNode() : SavedGame.JSON.readTree(read.entries().getFirst());
            List<String> players = first.path("players").values().stream().map(player -> player.asString()).toList();
            out.println(MatchLogs.gameOf(file) + "  " + first.path("at").asString("?") + "  " + printable(String.join(" - ", players)) + "  "
                    + (read.fault() != null ? "DOES NOT FIT: " + read.fault() : read.isClosed() ? "over" : "not over"));
        }
        return 0;
    }

    /** @param raw exactly the text that the hashes are made from, one entry on each line */
    private int show(Path file, boolean raw) throws IOException {
        MatchLogs.Read read = logs.read(file);
        if (raw) {
            read.entries().forEach(out::println);
            return read.fault() == null ? 0 : 1;
        }
        Map<String, String> names = new HashMap<>();
        for (String text : read.entries()) {
            ObjectNode entry = (ObjectNode) SavedGame.JSON.readTree(text);
            entry.path("players").properties().forEach(player -> names.put(player.getKey(), player.getValue().asString()));
            entry.path("cards").properties().forEach(card -> names.put(card.getKey(), card.getValue().asString()));
            String at = entry.path("at").asString(), turn = entry.path("turn").asString("-"), step = entry.path("step").asString("");
            entry.remove(List.of("entry", "at", "before", "turn", "step", "revision", "cards", "players"));
            String rest = ID.matcher(entry.toString()).replaceAll(id -> java.util.regex.Matcher.quoteReplacement(names.getOrDefault(id.group(), id.group())));
            out.println(at + "  turn " + turn + "  " + step + "  " + printable(rest.substring(1, rest.length() - 1).replace("\"", "")));
        }
        out.println();
        if (read.unfinished()) out.println("The server stopped while it wrote the last entry, which is left out.");
        out.println(read.fault() != null ? "DOES NOT FIT: " + read.fault() : "Every entry fits the one before it.");
        out.println("Entries: " + read.entries().size() + "   Receipt: " + (read.isClosed() ? read.fingerprint() : "none, because the game is not over"));
        out.println("Compare it with the receipts of the players. Times are UTC. The record has hidden cards from both hands.");
        return read.fault() == null ? 0 : 1;
    }

    /** Without control characters, so that a name cannot change what the terminal shows. */
    private static String printable(String text) { return text.replaceAll("\\p{Cntrl}", ""); }
}
