package org.osswe.mtg.card;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Repeats the counts in {@code docs/PREMODERN.md} without network. Premodern is only a plan, so nothing here is about the game itself.
 * {@code scripts/premodern_inventory.py} writes {@code cards.json} from Scryfall's data, where a field that is left out is empty or false.
 */
class PremodernInventoryTest {
    private record Card(String name, String sets, Boolean banned, String group, List<String> mechanics) {
        boolean isBanned() { return Boolean.TRUE.equals(banned); }

        List<String> needs() { return mechanics == null ? List.of() : mechanics; }
    }

    private record ExampleDeck(String name, Map<String, Integer> main, Map<String, Integer> sideboard) {}

    private static final List<Card> CARDS = read("cards.json", Card[].class);
    private static final List<ExampleDeck> DECKS = read("decks.json", ExampleDeck[].class);
    private static final Map<String, Card> BY_NAME = CARDS.stream().collect(Collectors.toMap(Card::name, Function.identity()));
    private static final CardCatalog CATALOG = CardCatalog.load();

    /** https://premodernmagic.com/rules, read 2026-12-27. The latest change was on 2026-01-18, when Parallax Tide was banned. */
    private static final Set<String> BANNED = Set.of("Amulet of Quoz", "Balance", "Brainstorm", "Bronze Tablet", "Channel", "Demonic Consultation", "Earthcraft",
            "Entomb", "Flash", "Force of Will", "Goblin Recruiter", "Grim Monolith", "Jeweled Bird", "Land Tax", "Mana Vault", "Memory Jar", "Mind Twist", "Mind's Desire",
            "Mystical Tutor", "Necropotence", "Parallax Tide", "Rebirth", "Strip Mine", "Tempest Efreet", "Tendrils of Agony", "Time Spiral", "Timmerian Fiends",
            "Tolarian Academy", "Vampiric Tutor", "Windfall", "Worldgorger Dragon", "Yawgmoth's Bargain", "Yawgmoth's Will");

    @Test
    void thePoolAndTheBannedListAreThoseOfTheOfficialPage() {
        assertEquals(5408, CARDS.size());
        assertEquals(29, CARDS.stream().flatMap(card -> Arrays.stream(card.sets().split(" "))).distinct().count());
        assertEquals(BANNED, CARDS.stream().filter(Card::isBanned).map(Card::name).collect(Collectors.toSet()));
    }

    @Test
    void everyCardIsSortedOnce() {
        assertEquals(Map.of("ready", 499L, "familiar", 538L, "sentence", 3507L, "mechanic", 864L), CARDS.stream().collect(Collectors.groupingBy(Card::group, Collectors.counting())));
        for (Card card : CARDS) {
            assertEquals(card.group().equals("mechanic"), !card.needs().isEmpty(), card.name());
            // Cards may be added to the game after the count, but one that was ready must not disappear.
            if (card.group().equals("ready")) assertTrue(CATALOG.find(card.name()).isPresent(), card.name());
        }
    }

    @Test
    void theTableOfMechanicsInThePlanIsTheSameAsTheCount() throws IOException {
        Map<String, Integer> all = new TreeMap<>(), alone = new TreeMap<>();
        for (Card card : CARDS) {
            card.needs().forEach(mechanic -> all.merge(mechanic, 1, Integer::sum));
            if (card.needs().size() == 1) alone.merge(card.needs().getFirst(), 1, Integer::sum);
        }
        String plan = Files.readString(Path.of("docs/PREMODERN.md"));
        all.forEach((mechanic, count) -> assertTrue(plan.contains("| " + mechanic + " | " + count + " | " + alone.getOrDefault(mechanic, 0) + " |"), mechanic + " " + count + " " + alone.get(mechanic)));
    }

    @Test
    void theExampleDecksAreLegalAndTheirCardsAreCounted() {
        assertEquals(17, DECKS.size());
        Set<String> different = new TreeSet<>();
        for (ExampleDeck deck : DECKS) {
            assertEquals(Deck.MINIMUM_SIZE, deck.main().values().stream().mapToInt(Integer::intValue).sum(), deck.name());
            assertEquals(Deck.MAXIMUM_SIDEBOARD_SIZE, deck.sideboard().values().stream().mapToInt(Integer::intValue).sum(), deck.name());
            Map<String, Integer> copies = new TreeMap<>(deck.main());
            deck.sideboard().forEach((name, count) -> copies.merge(name, count, Integer::sum));
            different.addAll(copies.keySet());
            copies.forEach((name, count) -> {
                assertTrue(BY_NAME.containsKey(name) && !BY_NAME.get(name).isBanned(), deck.name() + ": " + name);
                assertTrue(count <= Deck.MAXIMUM_COPIES || Set.of("Plains", "Island", "Swamp", "Mountain", "Forest").contains(name), deck.name() + ": " + name);
            });
        }
        assertEquals(248, different.size());
        assertEquals(27, different.stream().filter(name -> BY_NAME.get(name).group().equals("ready")).count());
    }

    /** The order of building in the plan: how many new cards each step needs, and how many cards need no other mechanics than those built so far. */
    @Test
    void theStepsOfThePlanOpenWhatItSays() {
        List<Set<String>> steps = List.of(Set.of("Sligh", "Goblins"), Set.of("UW Standstill", "Deadguy Ale"), Set.of("The Rock", "Elves", "Reanimator"),
                Set.of("Counter Rebels", "4-Colour Control", "Zombie Spark", "Lands"),
                Set.of("Mono Brown", "Tinker Prison", "Recurring Survival", "Trix", "Frantic Storm", "Dementia Drake"));
        Set<String> built = new TreeSet<>(), mechanics = new TreeSet<>();
        List<Integer> cards = new ArrayList<>(), opened = new ArrayList<>();
        for (Set<String> step : steps) {
            int before = built.size();
            DECKS.stream().filter(deck -> step.contains(deck.name())).flatMap(deck -> java.util.stream.Stream.concat(deck.main().keySet().stream(), deck.sideboard().keySet().stream()))
                    .filter(name -> !BY_NAME.get(name).group().equals("ready")).forEach(built::add);
            built.forEach(name -> mechanics.addAll(BY_NAME.get(name).needs()));
            cards.add(built.size() - before);
            opened.add((int) CARDS.stream().filter(card -> !card.needs().isEmpty() && mechanics.containsAll(card.needs())).count());
        }
        assertEquals(List.of(28, 36, 49, 44, 64), cards);
        assertEquals(List.of(363, 467, 506, 595, 677), opened);
    }

    private static <T> List<T> read(String file, Class<T[]> type) {
        try (InputStream input = PremodernInventoryTest.class.getResourceAsStream("/premodern/" + file)) {
            return List.of(JsonMapper.builder().build().readValue(input, type));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
