package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.stream.IntStream;

/**
 * How often each deck has won against each of the others when robots play them. It is kept in a file, and begins again when the robots have
 * been taught something new, since the old games then say nothing about them. A new deck does not change what the others have done.
 */
final class RobotResults {
    private static final Logger LOG = LoggerFactory.getLogger(RobotResults.class);

    /**
     * @param decks the names
     * @param wins  {@code wins[a][b]} is how often deck a has beaten deck b
     * @param games how many games there have been, also those without a winner
     */
    record Table(List<String> decks, List<List<Integer>> wins, int games) {}

    private record Kept(int robots, List<String> decks, List<List<Integer>> wins, List<List<Integer>> played) {}

    private final List<String> decks;
    private final int robots;
    private final JsonMapper json;
    /** Null to keep nothing. */
    private final Path file;
    private final int[][] wins;
    /** Both ways, so it is the same on each side of the diagonal. */
    private final int[][] played;

    /** @param robots changes when the robots play differently */
    RobotResults(List<String> decks, int robots, JsonMapper json, Path file) {
        this.decks = List.copyOf(decks);
        this.robots = robots;
        this.json = json;
        this.file = file;
        wins = new int[decks.size()][decks.size()];
        played = new int[decks.size()][decks.size()];
        read();
    }

    private void read() {
        if (file == null || !Files.exists(file)) return;
        try {
            JsonNode tree = json.readTree(Files.readAllBytes(file));
            Kept kept = json.treeToValue(tree, Kept.class);
            if (kept.robots() != robots) return;
            fill(wins, kept.decks(), kept.wins());
            fill(played, kept.decks(), kept.played());
        } catch (IOException | RuntimeException unreadable) {
            LOG.warn("The results of the robots could not be read, so they begin again", unreadable);
        }
    }

    private void fill(int[][] numbers, List<String> names, List<List<Integer>> kept) {
        for (int row = 0; row < names.size(); row++) {
            for (int column = 0; column < names.size(); column++) {
                int one = decks.indexOf(names.get(row)), other = decks.indexOf(names.get(column));
                if (one >= 0 && other >= 0) numbers[one][other] = kept.get(row).get(column);
            }
        }
    }

    /** Two decks that have met as seldom as any others, in any order. */
    synchronized List<String> nextPair(Random random) {
        List<int[]> pairs = new ArrayList<>();
        for (int one = 0; one < decks.size(); one++) for (int two = 0; two < one; two++) pairs.add(new int[] {one, two});
        Collections.shuffle(pairs, random);
        int[] pair = pairs.stream().min(Comparator.comparingInt(each -> played[each[0]][each[1]])).orElseThrow();
        List<String> names = new ArrayList<>(List.of(decks.get(pair[0]), decks.get(pair[1])));
        Collections.shuffle(names, random);
        return names;
    }

    /** @param winner null if nobody won */
    synchronized void add(String one, String two, String winner) {
        int first = decks.indexOf(one), second = decks.indexOf(two);
        played[first][second]++;
        played[second][first]++;
        if (winner != null) wins[decks.indexOf(winner)][winner.equals(one) ? second : first]++;
        write();
    }

    private void write() {
        if (file == null) return;
        try {
            Path fresh = file.resolveSibling(file.getFileName() + ".new");
            Files.write(fresh, json.writeValueAsBytes(new Kept(robots, decks, listOf(wins), listOf(played))));
            Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            LOG.warn("The results of the robots could not be kept", failure);
        }
    }

    synchronized Table table() {
        int both = Arrays.stream(played).flatMapToInt(Arrays::stream).sum();
        return new Table(decks, listOf(wins), both / 2);
    }

    private static List<List<Integer>> listOf(int[][] numbers) {
        return IntStream.range(0, numbers.length).mapToObj(row -> Arrays.stream(numbers[row]).boxed().toList()).toList();
    }
}
