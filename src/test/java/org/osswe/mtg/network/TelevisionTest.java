package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The channel where robots play each other. */
class TelevisionTest {
    private static final SharedDeck RED = deck("Red", Map.of("Mountain", 20, "Lightning Bolt", 4, "Mons's Goblin Raiders", 36));
    private static final SharedDeck GREEN = deck("Green", Map.of("Forest", 24, "Grizzly Bears", 36));

    private final JsonMapper json = JsonMapper.builder().build();
    private Instant now = Instant.EPOCH.plusSeconds(1_000);

    /** A deck that no tournament would allow, but the rules of the game do not mind. */
    private static SharedDeck deck(String name, Map<String, Integer> main) {
        Map<String, Integer> cards = new HashMap<>();
        main.forEach((card, count) -> cards.put(card, Set.of("Mountain", "Forest").contains(card) ? 60 - 4 * (main.size() - 1) : 4));
        return new SharedDeck(UUID.randomUUID(), name, "", cards, Map.of(), List.of(Ruleset.SWEDISH));
    }

    private Television television(Path file) { return new Television(true, List.of(RED, GREEN), json, file, () -> now, new Random(3)); }

    private List<JsonNode> ask(Television television, Long after) {
        List<JsonNode> frames = new ArrayList<>();
        json.readTree(television.frames(after).getBody()).get("frames").forEach(frames::add);
        return frames;
    }

    @Test
    void itShowsWholeGamesAndThenTheResults() {
        Television television = television(null);
        ask(television, null);
        List<JsonNode> seen = new ArrayList<>();
        for (int second = 0; second < 6_000 && seen.stream().noneMatch(frame -> frame.has("results") && frame.get("results").get("games").asInt() > 0); second++) {
            television.play();
            seen.addAll(ask(television, seen.isEmpty() ? null : seen.getLast().get("number").asLong()));
            now = now.plusSeconds(1);
        }
        television.stop();
        for (int each = 1; each < seen.size(); each++) assertEquals(seen.get(each - 1).get("number").asLong() + 1, seen.get(each).get("number").asLong());
        JsonNode results = seen.getLast().get("results"), last = seen.get(seen.size() - 2);
        assertEquals("FINISHED", last.get("view").get("phase").asString());
        assertEquals(1, results.get("games").asInt());
        for (JsonNode frame : seen.subList(0, seen.size() - 1)) {
            if (frame.has("results")) continue;
            JsonNode view = frame.get("view");
            assertFalse(view.has("decision"));
            assertTrue(frame.get("millis").asLong() > 0);
            for (int side = 0; side < 2; side++) assertEquals(view.get("players").get(side).get("handSize").asInt(), frame.get("hands").get(side).size());
        }
        assertEquals(Set.of("Red", "Green"), Set.of(last.get("decks").get(0).asString(), last.get("decks").get(1).asString()));
    }

    @Test
    void theGameWaitsWhenNobodyWatches() {
        Television television = television(null);
        television.play();
        assertTrue(ask(television, null).isEmpty(), "Nobody had asked");
        television.play();
        long latest = ask(television, null).getLast().get("number").asLong();
        now = now.plusSeconds(600);
        television.play();
        assertEquals(latest, ask(television, null).getLast().get("number").asLong());
        television.stop();
    }

    @Test
    void whatIsPlayedWithoutAPictureCountsAndIsKept(@TempDir Path folder) throws Exception {
        Path file = folder.resolve("results.json");
        Television television = television(file);
        while (television.results().games() < 3) television.playUnseen();
        RobotResults.Table table = television.results();
        assertTrue(table.wins().stream().flatMap(List::stream).mapToInt(Integer::intValue).sum() <= table.games());
        assertEquals(table, television(file).results());
        Files.writeString(file, "{");
        assertEquals(0, television(file).results().games());
    }

    @Test
    void theDecksThatHaveMetTheLeastMeetNext() {
        RobotResults results = new RobotResults(List.of("a", "b", "c"), 1, json, null);
        results.add("a", "b", "a");
        results.add("c", "a", null);
        assertEquals(Set.of("b", "c"), Set.copyOf(results.nextPair(new Random(1))));
        assertEquals(List.of(0, 1, 0), results.table().wins().getFirst());
        assertEquals(2, results.table().games());
    }

    @Test
    void aNewDeckDoesNotChangeTheOthers(@TempDir Path folder) {
        Path file = folder.resolve("results.json");
        new RobotResults(List.of("a", "b"), 1, json, file).add("a", "b", "b");
        RobotResults.Table more = new RobotResults(List.of("new", "b", "a"), 1, json, file).table();
        assertEquals(List.of(List.of(0, 0, 0), List.of(0, 0, 1), List.of(0, 0, 0)), more.wins());
        assertEquals(1, more.games());
        assertEquals(0, new RobotResults(List.of("a", "b"), 2, json, file).table().games());
    }

    @Test
    void aDeckWithAdviceIsCountedApartFromTheSameDeckWithout() {
        SharedDeck advised = new SharedDeck(RED.id(), "Grixis Tempo Flying", "", RED.main(), RED.sideboard(), RED.rulesets());
        Television television = new Television(true, List.of(advised, GREEN), json, null, () -> now, new Random(3));
        assertEquals(List.of("Grixis Tempo Flying", "Green", "Spellslingerx13: Grixis Tempo Flying"), television.results().decks());
        while (television.results().games() < 3) television.playUnseen();
        television.stop();
    }

    @Test
    void itIsOffUnlessTheOwnerTurnsItOn() {
        Television television = new Television(false, List.of(RED, GREEN), json, null, () -> now, new Random(3));
        assertEquals(404, television.frames(null).getStatusCode().value());
    }
}
