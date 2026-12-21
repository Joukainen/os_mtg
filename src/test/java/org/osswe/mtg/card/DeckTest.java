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

    /** The cards say themselves that they must be removed when nobody plays for ante. */
    @Test
    void anteCardsAreRefused() {
        String message = rejected(Map.of("Swamp", 58, "Contract from Below", 1, "Jeweled Bird", 1));
        assertTrue(message.contains("Contract from Below can only be played for ante"), message);
        assertTrue(message.contains("Jeweled Bird can only be played for ante"), message);
        for (CardDefinition card : CATALOG.all()) {
            assertEquals(card.oracleText().contains("if you're not playing for ante"), card.abilities().contains(Deck.ONLY_FOR_ANTE), card.name());
        }
    }

    @Test
    void restrictedCardsMayAppearOnce() {
        assertEquals(60, Deck.of(CATALOG, Map.of("Mountain", 58, "Black Lotus", 1, "Sol Ring", 1)).cards().size());
        String message = rejected(Map.of("Mountain", 57, "Black Lotus", 2, "Lightning Bolt", 1));
        assertTrue(message.contains("2 copies of Black Lotus; it is restricted, so only one is allowed"), message);
        assertFalse(message.contains("Lightning Bolt"), message);
    }

    @Test
    void aRestrictedCardCountsTheSideboardToo() {
        assertEquals(java.util.List.of("2 copies of Channel in the deck and sideboard together; at most 1 is allowed"),
                Deck.sideboardProblems(CATALOG, Map.of("Channel", 1, "Forest", 59), Map.of("Channel", 1)));
        assertEquals(java.util.List.of(), Deck.sideboardProblems(CATALOG, Map.of("Forest", 60), Map.of("Channel", 1, "Lightning Bolt", 4)));
    }

    /** A misspelt name in the list would silently allow four copies. */
    @Test
    void everyRestrictedNameIsACard() {
        for (String name : Deck.RESTRICTED) assertTrue(CATALOG.find(name).filter(card -> card.name().equals(name)).isPresent(), name);
        assertEquals(22, Deck.RESTRICTED.size());
    }

    private static String rejected(Map<String, Integer> cards) {
        return assertThrows(IllegalArgumentException.class, () -> Deck.of(CATALOG, cards)).getMessage();
    }
}
