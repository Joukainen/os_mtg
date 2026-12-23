package org.osswe.mtg.draft;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** What a robot takes from a pack, and what it plays of it. */
class DraftRobotTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final List<String> RED_AND_GREEN = List.of("Hill Giant", "Gray Ogre", "Hurloon Minotaur", "Goblin Hero", "Mons's Goblin Raiders", "Fire Elemental",
            "Grizzly Bears", "War Mammoth", "Craw Wurm", "Giant Spider", "Ironroot Treefolk", "Scryb Sprites", "Shanodin Dryads");

    private static List<CardDefinition> cards(List<String> names) { return names.stream().map(name -> CATALOG.find(name).orElseThrow()).toList(); }

    private static String choose(List<String> picks, String... pack) { return DraftRobot.choose(cards(List.of(pack)), cards(picks)).name(); }

    private static Map<String, Integer> deck(Stream<String> more) {
        List<String> drafted = Stream.concat(RED_AND_GREEN.stream(), more).toList();
        Map<String, Integer> deck = DraftRobot.complete(CATALOG, cards(drafted), Map.of());
        assertEquals(40, deck.values().stream().mapToInt(Integer::intValue).sum());
        return deck;
    }

    @Test
    void powerIsTakenAtOnceAndByEverybody() {
        for (String power : Cube.POWER) {
            assertEquals(power, choose(List.of(), "Shivan Dragon", "Serra Angel", power, "Swords to Plowshares", "Hill Giant"));
            assertEquals(power, choose(RED_AND_GREEN, "Hill Giant", power, "Grizzly Bears"));
        }
    }

    @Test
    void strongCardsComeBeforeOtherCards() {
        assertEquals("Serra Angel", choose(List.of(), "Mesa Pegasus", "Serra Angel", "Craw Wurm", "Holy Strength"));
        assertEquals("Lightning Bolt", choose(List.of(), "Hill Giant", "Artifact Blast", "Lightning Bolt", "Goblin Shrine"));
        assertEquals("Taiga", choose(RED_AND_GREEN, "Taiga", "Tundra", "Artifact Blast"));
        // Late in the draft, a card has to fit the deck.
        List<String> many = new ArrayList<>(RED_AND_GREEN);
        many.addAll(List.of("Lightning Bolt", "Kird Ape", "Fireball", "Erhnam Djinn", "Shivan Dragon", "Giant Growth", "Llanowar Elves"));
        assertEquals("Hill Giant", choose(many, "Prodigal Sorcerer", "Hill Giant"));
    }

    @Test
    void cardsThatNeedAPlanAreLeftToThePlayers() {
        assertEquals("Hill Giant", choose(List.of(), "Stasis", "Hill Giant", "Winter Orb", "Red Elemental Blast"));
        assertEquals("Grizzly Bears", choose(List.of(), "Channel", "Grizzly Bears", "Kobolds of Kher Keep", "Wall of Wood"));
    }

    @Test
    void theLandsOfTheDeckMakeItsColors() {
        Map<String, Integer> deck = deck(Stream.of("Taiga", "Tundra", "Badlands", "City of Brass", "Mishra's Factory", "Strip Mine", "Library of Alexandria", "Maze of Ith",
                "Mishra's Workshop", "Lightning Bolt", "Serra Angel"));
        assertTrue(deck.keySet().containsAll(List.of("Taiga", "City of Brass", "Lightning Bolt", "Mountain", "Forest")), deck::toString);
        assertTrue(Collections.disjoint(deck.keySet(), List.of("Tundra", "Badlands", "Maze of Ith", "Mishra's Workshop", "Serra Angel", "Island", "Swamp", "Plains")), deck::toString);
        assertEquals(2, Stream.of("Mishra's Factory", "Strip Mine", "Library of Alexandria").filter(deck::containsKey).count());
    }

    @Test
    void whatThePlayerHasChosenIsKept() {
        Map<String, Integer> begun = Map.of("Craw Wurm", 1, "Forest", 9);
        Map<String, Integer> deck = DraftRobot.complete(CATALOG, cards(RED_AND_GREEN), begun);
        assertEquals(1, deck.get("Craw Wurm"));
        assertTrue(deck.get("Forest") >= 9);
        assertEquals(40, deck.values().stream().mapToInt(Integer::intValue).sum());
    }
}
