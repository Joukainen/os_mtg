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
    void aDeckHasALimit() {
        assertEquals(250, Deck.of(CATALOG, Map.of("Mountain", 250)).cards().size());
        assertTrue(rejected(Map.of("Mountain", 251)).contains("at most 250"));
        assertThrows(IllegalArgumentException.class, () -> Deck.of(CATALOG, java.util.stream.IntStream.range(0, 251).boxed().collect(java.util.stream.Collectors.toMap(number -> "Card " + number, number -> 1))));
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
                Deck.problems(CATALOG, Ruleset.SWEDISH, Map.of("Channel", 1, "Forest", 59), Map.of("Channel", 1)));
        assertEquals(java.util.List.of(), Deck.problems(CATALOG, Ruleset.SWEDISH, Map.of("Forest", 60), Map.of("Channel", 1, "Lightning Bolt", 4)));
    }

    /** A misspelt name in the list would silently allow four copies. */
    @Test
    void everyRestrictedNameIsACard() {
        // Hymn to Tourach is from Fallen Empires, which this game does not have yet.
        for (Ruleset ruleset : Ruleset.values()) {
            java.util.Set<String> names = new java.util.TreeSet<>(ruleset.restricted());
            names.addAll(ruleset.points().keySet());
            for (String name : names) {
                assertEquals(!name.equals("Hymn to Tourach"), CATALOG.find(name).filter(card -> card.name().equals(name)).isPresent(), name);
            }
        }
        assertEquals(java.util.List.of(22, 21, 22, 21, 21), java.util.Arrays.stream(Ruleset.values()).map(ruleset -> ruleset.restricted().size()).toList());
    }

    @Test
    void theRulesetsRestrictDifferentCards() {
        assertEquals("SWEDISH ATLANTIC", playable("Strip Mine", 1, "Mishra's Workshop", 1, "Recall", 4, "Time Vault", 4));
        assertEquals("ATLANTIC", playable("Strip Mine", 1, "Mishra's Workshop", 4, "Recall", 4, "Time Vault", 4));
        assertEquals("ETERNAL_CENTRAL PACIFIC", playable("Strip Mine", 4, "Mishra's Workshop", 4, "Recall", 1, "Time Vault", 1));
        assertEquals("PACIFIC", playable("Strip Mine", 4, "Mishra's Workshop", 4, "Recall", 4, "Time Vault", 1));
        assertEquals("PACIFIC", playable("Plague Rats", 30, "Swamp", 26, "Lightning Bolt", 1, "Fireball", 1, "Shatter", 1, "Disenchant", 1));
        assertEquals("", playable("Lightning Bolt", 5, "Swamp", 49, "Fireball", 1, "Shatter", 1));
        assertEquals("", playable("Jeweled Bird", 1, "Swamp", 49, "Fireball", 1, "Shatter", 1));
    }

    @Test
    void pointsAreCountedForEveryCopyInTheDeckAndTheSideboard() {
        assertEquals(java.util.List.of(), Deck.problems(CATALOG, Ruleset.X_POINTS, Map.of("Island", 57, "Ancestral Recall", 1, "Mishra's Factory", 2), Map.of("Time Walk", 1)));
        assertEquals(java.util.List.of("The deck and sideboard cost 11 points; at most 10 are allowed"),
                Deck.problems(CATALOG, Ruleset.X_POINTS, Map.of("Island", 56, "Ancestral Recall", 1, "Mishra's Factory", 3), Map.of("Time Walk", 1)));
        assertEquals(java.util.List.of(), Deck.problems(CATALOG, Ruleset.ATLANTIC, Map.of("Island", 56, "Ancestral Recall", 1, "Mishra's Factory", 3), Map.of("Time Walk", 1)));
        Map<Integer, Long> cards = Ruleset.X_POINTS.points().values().stream().collect(java.util.stream.Collectors.groupingBy(points -> points, java.util.stream.Collectors.counting()));
        assertEquals(Map.of(6, 1L, 4, 1L, 3, 3L, 2, 13L, 1, 9L), cards, "As on the picture of the organizers");
    }

    /** The rules that a deck of these cards and lands can be played by. X-points is left out, since most of these cost too much. */
    private static String playable(Object... cards) {
        Map<String, Integer> deck = new java.util.TreeMap<>(Map.of("Mountain", 60));
        for (int i = 0; i < cards.length; i += 2) deck.put((String) cards[i], (Integer) cards[i + 1]);
        return java.util.Arrays.stream(Ruleset.values()).filter(ruleset -> ruleset != Ruleset.X_POINTS && Deck.problems(CATALOG, ruleset, deck, Map.of()).isEmpty())
                .map(Enum::name).collect(java.util.stream.Collectors.joining(" "));
    }

    private static String rejected(Map<String, Integer> cards) {
        return assertThrows(IllegalArgumentException.class, () -> Deck.of(CATALOG, cards)).getMessage();
    }
}
