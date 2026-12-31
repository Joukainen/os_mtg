package org.osswe.mtg.draft;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.CardPool;
import org.osswe.mtg.card.Deck;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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

    private static String planned(List<String> picks, String... pack) { return DraftRobot.choose(cards(List.of(pack)), cards(picks), true).name(); }

    @Test
    void theOwnersRobotLooksForMana() {
        assertEquals("Fellwar Stone", planned(List.of(), "Gray Ogre", "Fellwar Stone"));
    }

    @Test
    void theOwnersRobotWantsAWayToCheatAndTwoFinishers() {
        assertTrue(DraftPlan.extra(card("Animate Dead"), cards(List.of("Lord of the Pit")), 5) > DraftPlan.extra(card("Animate Dead"), cards(List.of("Hill Giant")), 5));
        assertTrue(DraftPlan.isFinisher(card("Fireball")) && DraftPlan.isFinisher(card("Serra Angel")) && !DraftPlan.isFinisher(card("Wall of Swords")));
        assertTrue(DraftPlan.extra(card("Fireball"), cards(List.of("Serra Angel")), 20) > DraftPlan.extra(card("Fireball"), cards(List.of("Serra Angel", "Shivan Dragon")), 20));
    }

    @Test
    void theOwnersRobotSeesWhatMakesItsCardsBetter() {
        assertTrue(DraftPlan.together(card("Howling Mine"), cards(List.of("Underworld Dreams"))) > 0);
        assertEquals(DraftPlan.together(card("Underworld Dreams"), cards(List.of("Howling Mine"))), DraftPlan.together(card("Howling Mine"), cards(List.of("Underworld Dreams"))));
        assertTrue(DraftPlan.together(card("Triskelion"), cards(List.of("Tawnos's Coffin", "Hell's Caretaker"))) > DraftPlan.together(card("Triskelion"), cards(List.of("Tawnos's Coffin"))));
        assertEquals(0, DraftPlan.together(card("Hill Giant"), cards(List.of("Howling Mine"))));
        assertEquals(0, DraftPlan.together(card("Howling Mine"), cards(List.of("Stasis"))), "It cannot play Stasis yet");
    }

    private static CardDefinition card(String name) { return CATALOG.find(name).orElseThrow(); }

    @Test
    void theLandsOfTheDeckMakeItsColors() {
        Map<String, Integer> deck = deck(Stream.of("Taiga", "Tundra", "Badlands", "City of Brass", "Mishra's Factory", "Strip Mine", "Library of Alexandria", "Maze of Ith",
                "Mishra's Workshop", "Lightning Bolt", "Serra Angel"));
        assertTrue(deck.keySet().containsAll(List.of("Taiga", "City of Brass", "Lightning Bolt", "Mountain", "Forest")), deck::toString);
        assertTrue(Collections.disjoint(deck.keySet(), List.of("Tundra", "Badlands", "Maze of Ith", "Mishra's Workshop", "Serra Angel", "Island", "Swamp", "Plains")), deck::toString);
        assertEquals(2, Stream.of("Mishra's Factory", "Strip Mine", "Library of Alexandria").filter(deck::containsKey).count());
    }

    @Test
    void atTheGridItGoesByWhatRobotsHaveWonWith() {
        assertTrue(Strengths.cards().keySet().stream().allMatch(name -> CATALOG.find(name).isPresent()));
        assertEquals(List.of(), CATALOG.all().stream().filter(card -> CardPool.OLD_SCHOOL.contains(card.name()) && !Cube.isBasicLand(card) && !Strengths.cards().containsKey(card.name()))
                .filter(card -> !card.abilities().contains(Deck.ONLY_FOR_ANTE)).map(CardDefinition::name).toList());
        assertEquals(0, DraftRobot.chooseLine(List.of(cards(List.of("Serra Angel", "Clay Statue", "Juggernaut")), cards(List.of("Flight", "Psychic Venom", "Circle of Protection: Artifacts"))),
                List.of(), null, DraftRobot.Style.LEARNED));
        assertEquals(1, DraftRobot.chooseLine(List.of(cards(List.of("Flight", "Psychic Venom", "Serra Angel")), cards(List.of("Black Lotus", "Flight", "Psychic Venom"))),
                List.of(), null, DraftRobot.Style.LEARNED), "A person would do more with the Lotus");
    }

    @Test
    void atTheGridTheBestColorsAreChosenAndNotTheMostCards() {
        List<String> weak = List.of("Flight", "Psychic Venom", "Boomerang", "Power Sink", "Jump", "Lifetap", "Feedback", "Volcanic Eruption", "Mana Short", "Drain Power", "Twiddle", "Phantasmal Terrain",
                "Sleight of Mind", "Magical Hack");
        Map<String, Integer> deck = DraftRobot.complete(CATALOG, cards(Stream.concat(RED_AND_GREEN.stream(), weak.stream()).toList()), Map.of(), DraftRobot.Style.LEARNED);
        assertEquals(40, deck.values().stream().mapToInt(Integer::intValue).sum());
        assertTrue(deck.containsKey("Mountain") && deck.containsKey("Forest") && !deck.containsKey("Island"), deck::toString);
    }

    @Test
    void whatThePlayerHasChosenIsKept() {
        Map<String, Integer> begun = Map.of("Craw Wurm", 1, "Forest", 9);
        Map<String, Integer> deck = DraftRobot.complete(CATALOG, cards(RED_AND_GREEN), begun);
        assertEquals(1, deck.get("Craw Wurm"));
        assertTrue(deck.get("Forest") >= 9);
        assertEquals(40, deck.values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void aCardOfAThirdColorGetsLandsToo() {
        List<String> drafted = Stream.concat(RED_AND_GREEN.stream(), Stream.of("Swords to Plowshares")).toList();
        Map<String, Integer> begun = drafted.stream().collect(Collectors.toMap(name -> name, name -> 1));
        assertEquals(3, DraftRobot.complete(CATALOG, cards(drafted), begun).get("Plains"));
    }

    @Test
    void aDeckWithTooManyCardsGetsLandsWhenTheTimeRunsOut() {
        List<String> drafted = Stream.concat(RED_AND_GREEN.stream(), Stream.of("Serra Angel", "Mesa Pegasus", "White Knight", "Savannah Lions", "Disenchant", "Benalish Hero",
                "Pearled Unicorn", "Prodigal Sorcerer", "Air Elemental", "Bog Wraith", "Terror", "Craw Wurm", "Hill Giant", "Lightning Bolt", "Kird Ape", "Fireball", "Erhnam Djinn",
                "Shivan Dragon", "Giant Growth", "Thicket Basilisk", "Stone Giant", "Earthbind", "Shatter")).toList();
        // They did not want the Bolt.
        Map<String, Integer> kept = new HashMap<>();
        drafted.stream().filter(name -> !name.equals("Lightning Bolt")).forEach(name -> kept.merge(name, 1, Integer::sum));
        assertTrue(kept.values().stream().mapToInt(Integer::intValue).sum() > 27, kept::toString);
        Map<String, Integer> deck = DraftRobot.finish(CATALOG, cards(drafted), kept);
        assertEquals(40, deck.values().stream().mapToInt(Integer::intValue).sum());
        int lands = deck.entrySet().stream().filter(card -> card(card.getKey()).isLand()).mapToInt(Map.Entry::getValue).sum();
        assertTrue(lands >= 15 && lands <= 18, deck::toString);
        assertTrue(!deck.containsKey("Lightning Bolt"), deck::toString);
        // With lands in it, the deck is what the player has built.
        Map<String, Integer> built = new HashMap<>(kept);
        built.put("Forest", 12);
        assertEquals(built, DraftRobot.finish(CATALOG, cards(drafted), built));
    }
}
