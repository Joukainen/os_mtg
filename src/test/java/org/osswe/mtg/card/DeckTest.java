package org.osswe.mtg.card;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DeckTest {
    private static final CardCatalog CATALOG = CardCatalog.load();

    @Test
    void basicLandsHaveNoCopyLimit() {
        assertEquals(60, Deck.of(CATALOG, Map.of("Mountain", 56, "Lightning Bolt", 4)).cards().size());
    }

    @Test
    void tooSmallDecksAndTooManyCopiesAreReportedTogether() {
        String message = rejected(Map.of("Mountain", 40, "Lightning Bolt", 5));
        assertTrue(message.contains("45 cards"), message);
        assertTrue(message.contains("5 copies of Lightning Bolt"), message);
    }

    @Test
    void unknownCardsAndInvalidCountsAreReportedTogether() {
        String message = rejected(Map.of("Mountain", 60, "Not A Card", 1, "Another Unknown", 2, "Forest", 0));
        assertTrue(message.contains("Unknown card: Not A Card"), message);
        assertTrue(message.contains("Unknown card: Another Unknown"), message);
        assertTrue(message.contains("Invalid number of Forest: 0"), message);
    }

    private static String rejected(Map<String, Integer> cards) {
        return assertThrows(IllegalArgumentException.class, () -> Deck.of(CATALOG, cards)).getMessage();
    }
}
