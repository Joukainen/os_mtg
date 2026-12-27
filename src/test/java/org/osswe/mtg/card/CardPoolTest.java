package org.osswe.mtg.card;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** No card for Premodern may reach an Old School game, and the other way round. */
class CardPoolTest {
    private static final CardCatalog OLD = CardCatalog.load(), BOTH = CardCatalog.load(true);
    private static final Set<String> NEW = CardCatalog.namesOnlyInPremodern(), FALLEN = CardCatalog.namesInFallenEmpires();

    @Test
    void theOldCatalogKnowsNothingAboutPremodern() {
        assertEquals(883 + 102, OLD.all().size());
        assertEquals(883 + 102 + NEW.size(), BOTH.all().size());
        NEW.forEach(name -> assertTrue(OLD.find(name).isEmpty(), name));
        for (CardDefinition card : OLD.all()) assertEquals(card, BOTH.find(card.name()).orElseThrow());
        assertFalse(OLD.rulesets().contains(Ruleset.PREMODERN));
        assertTrue(BOTH.rulesets().contains(Ruleset.PREMODERN));
        assertEquals(OLD.all().stream().map(CardDefinition::name).toList(), CardPool.WITH_FALLEN_EMPIRES.names());
        assertEquals(OLD.all().stream().map(CardDefinition::name).filter(name -> !FALLEN.contains(name)).toList(), CardPool.OLD_SCHOOL.names());
    }

    @Test
    void theSwedishRulesRefuseFallenEmpires() {
        assertEquals(102, FALLEN.size());
        for (String name : FALLEN) {
            Map<String, Integer> deck = Map.of("Mountain", 59, name, 1);
            for (Ruleset ruleset : OLD.rulesets()) {
                String problems = problems(OLD, ruleset, deck, Map.of()) + problems(OLD, ruleset, Map.of("Mountain", 60), Map.of(name, 1));
                assertEquals(ruleset == Ruleset.SWEDISH, problems.contains(name + " is not in the card pool"), ruleset + ": " + problems);
            }
            assertTrue(problems(BOTH, Ruleset.PREMODERN, deck, Map.of()).contains(name + " is not in the card pool") || CardPool.PREMODERN.contains(name));
        }
        assertEquals(List.of(Ruleset.SWEDISH), OLD.rulesets().stream().filter(ruleset -> ruleset.pool() == CardPool.OLD_SCHOOL).toList());
    }

    @ParameterizedTest
    @EnumSource(value = Ruleset.class, names = "PREMODERN", mode = EnumSource.Mode.EXCLUDE)
    void theOldRulesRefuseEveryNewCard(Ruleset ruleset) {
        for (String name : NEW) {
            Map<String, Integer> deck = Map.of("Mountain", 59, name, 1), lands = Map.of("Mountain", 60);
            assertTrue(problems(BOTH, ruleset, deck, Map.of()).contains(name + " is not in the card pool"), name);
            assertTrue(problems(BOTH, ruleset, lands, Map.of(name, 1)).contains(name + " is not in the card pool"), name);
            assertTrue(problems(OLD, ruleset, deck, Map.of()).contains("Unknown card"), name);
            assertThrows(RuntimeException.class, () -> DeckList.of(BOTH, ruleset, deck, Map.of()));
        }
    }

    @Test
    void premodernRefusesBannedAndOlderCards() {
        for (String name : List.of("Black Lotus", "Serra Angel")) {
            boolean inBoth = CardPool.PREMODERN.contains(name);
            assertEquals(!inBoth, problems(BOTH, Ruleset.PREMODERN, Map.of("Mountain", 59, name, 1), Map.of()).contains("card pool"), name);
        }
        for (String name : Ruleset.PREMODERN.banned()) {
            // The ante cards are refused by all rules.
            if (BOTH.find(name).isEmpty() || BOTH.find(name).orElseThrow().abilities().contains(Deck.ONLY_FOR_ANTE)) continue;
            assertTrue(problems(BOTH, Ruleset.PREMODERN, Map.of("Mountain", 59, name, 1), Map.of()).contains(name + " is banned"), name);
            assertTrue(problems(BOTH, Ruleset.PREMODERN, Map.of("Mountain", 60), Map.of(name, 1)).contains(name + " is banned"), name);
        }
    }

    @Test
    void nobodyCanPlayPremodernBeforeItIsOpen() {
        assertThrows(RuntimeException.class, () -> DeckList.requireOpen(OLD, Ruleset.PREMODERN));
        assertDoesNotThrow(() -> DeckList.requireOpen(BOTH, Ruleset.PREMODERN));
        assertThrows(RuntimeException.class, () -> DeckList.of(OLD, Ruleset.PREMODERN, Map.of("Mountain", 60), Map.of()));
    }

    /** The files of the engine against the list that was made from Scryfall and the official page. */
    @Test
    void theFilesAgreeWithTheInventory() throws IOException {
        Set<String> inventory = names("/premodern/cards.json");
        assertTrue(inventory.containsAll(CardPool.PREMODERN.names()));
        Set<String> inBoth = OLD.all().stream().map(CardDefinition::name).filter(inventory::contains).collect(Collectors.toSet());
        assertEquals(inBoth, CardCatalog.namesInBoth());
        assertEquals(PremodernInventoryTest.BANNED, Set.copyOf(Ruleset.PREMODERN.banned()));
    }

    private static Set<String> names(String file) throws IOException {
        Set<String> names = new HashSet<>();
        try (InputStream input = CardPoolTest.class.getResourceAsStream(file)) {
            for (JsonNode card : JsonMapper.shared().readTree(input)) names.add(card.get("name").asString());
        }
        return names;
    }

    /** The page shows the cards from a file of its own, which must say the same as the engine's. */
    @Test
    void theBrowserHasTheSameCards() throws IOException {
        assertBrowserHas("/static/data/premodern-cards.json", NEW);
        assertBrowserHas("/static/data/fallen-empires-cards.json", FALLEN);
    }

    private static void assertBrowserHas(String file, Set<String> names) throws IOException {
        try (InputStream input = CardPoolTest.class.getResourceAsStream(file)) {
            JsonNode cards = JsonMapper.shared().readTree(input).get("cards");
            assertEquals(names.size(), cards.size());
            for (JsonNode card : cards) {
                CardDefinition own = BOTH.find(card.get("name").asString()).orElseThrow();
                assertEquals(own.oracleText(), card.get("oracleText").asString());
                assertEquals(own.oracleId().toString(), card.get("oracleId").asString());
                assertEquals(own.manaCost(), ManaCost.parse(card.get("manaCost").asString()));
                assertEquals(own.typeLine(), card.get("typeLine").asString());
                assertEquals(own.abilities().size(), card.get("abilities").size());
            }
        }
    }

    private static String problems(CardCatalog catalog, Ruleset ruleset, Map<String, Integer> main, Map<String, Integer> sideboard) {
        return String.join("; ", Deck.problems(catalog, ruleset, main, sideboard));
    }
}
