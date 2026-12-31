package org.osswe.mtg.deck;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Ruleset;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The decks when a server is opened for Premodern. */
@SpringBootTest(properties = "os-swe.premodern=true")
class PremodernDecksTest {
    @Autowired private DeckLibrary library;
    @Autowired private CardCatalog catalog;

    @Test
    void theSharedDecksOfPremodernAreOnlyForPremodern() {
        assertTrue(catalog.find("Goblin Lackey").isPresent());
        List<DeckLibrary.SharedDeck> premodern = library.sharedDecks().stream().filter(deck -> deck.rulesets().contains(Ruleset.PREMODERN)).toList();
        assertEquals(List.of("Goblins", "Sligh", "Stiflenought"), premodern.stream().map(DeckLibrary.SharedDeck::name).sorted().toList());
        premodern.forEach(deck -> assertEquals(List.of(Ruleset.PREMODERN), deck.rulesets(), deck.name()));
        assertEquals(library.sharedDecks(), library.sharedDecks("Anybody"));
    }

    @Test
    void aSavedDeckSaysWhichRulesItCanBePlayedBy() {
        assertEquals(List.of(Ruleset.PREMODERN), library.save("Anna", "New", Map.of("Mountain", 56, "Jackal Pup", 4), Map.of()).rulesets());
        List<Ruleset> old = library.save("Anna", "Old", Map.of("Mountain", 59, "Black Lotus", 1), Map.of()).rulesets();
        assertTrue(old.contains(Ruleset.SWEDISH) && !old.contains(Ruleset.PREMODERN), old::toString);
        assertTrue(library.save("Anna", "Both", Map.of("Mountain", 56, "Lightning Bolt", 4), Map.of()).rulesets().containsAll(List.of(Ruleset.SWEDISH, Ruleset.PREMODERN)));
    }
}
