package org.osswe.mtg.draft;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.draft.Draft.Player;
import org.osswe.mtg.draft.Draft.Settings;
import org.osswe.mtg.draft.Draft.View;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class DraftTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final Cube CUBE = Cube.ofAll(CATALOG, true);
    private static final Settings SMALL = new Settings(3, 4, Duration.ofSeconds(10), Duration.ofSeconds(3));

    private Instant now = Instant.EPOCH;

    private Draft draft(Settings settings, String... players) {
        return new Draft(Arrays.stream(players).map(name -> new Player(name, name.startsWith("robot"))).toList(), CUBE, false, settings, new Random(1), () -> now);
    }

    private static List<String> names(List<CardDefinition> cards) { return cards.stream().map(CardDefinition::name).toList(); }

    private static String pickFirst(Draft draft, String player) {
        String card = draft.view(player).pack().getFirst().name();
        draft.pick(player, card);
        return card;
    }

    @Test
    void thePacksGoToTheLeftAndThenToTheRight() {
        Draft draft = draft(SMALL, "anna", "bo", "cilla");
        for (int round = 1; round <= 3; round++) {
            Map<String, List<String>> opened = new HashMap<>();
            for (String player : List.of("anna", "bo", "cilla")) {
                View view = draft.view(player);
                assertEquals(round, view.round());
                assertEquals(round == 2, view.toRight());
                assertEquals(4, view.pack().size());
                opened.put(player, new ArrayList<>(names(view.pack())));
            }
            for (String player : List.of("anna", "bo", "cilla")) opened.get(player).remove(pickFirst(draft, player));
            assertEquals(opened.get(round == 2 ? "cilla" : "anna"), names(draft.view("bo").pack()));
            assertEquals(opened.get(round == 2 ? "anna" : "cilla"), names(draft.view(round == 2 ? "cilla" : "anna").pack()));
            for (int pick = 0; pick < 2; pick++) for (String player : List.of("anna", "bo", "cilla")) pickFirst(draft, player);
        }
        assertTrue(draft.isOver());
        assertEquals(12, draft.view("anna").picks().size());
        assertThrows(IllegalArgumentException.class, () -> draft.pick("anna", "Black Lotus"));
    }

    @Test
    void everyCardIsTakenOnceAndRobotsFillTheTable() {
        Draft draft = draft(Settings.STANDARD, "anna", "robot 1", "robot 2", "bo", "robot 3", "robot 4", "robot 5", "robot 6");
        while (!draft.isOver()) {
            for (String player : List.of("anna", "bo")) if (!draft.view(player).pack().isEmpty()) pickFirst(draft, player);
        }
        Set<String> taken = new HashSet<>();
        for (String player : List.of("anna", "robot 1", "robot 2", "bo", "robot 3", "robot 4", "robot 5", "robot 6")) {
            assertEquals(45, draft.view(player).picks().size());
            taken.addAll(names(draft.view(player).picks()));
        }
        assertEquals(360, taken.size());
        // The robots end up with cards for a deck of two colors.
        Map<String, Integer> colors = new HashMap<>();
        draft.view("robot 1").picks().forEach(card -> card.colors().forEach(color -> colors.merge(color, 1, Integer::sum)));
        List<Integer> most = colors.values().stream().sorted(Comparator.reverseOrder()).toList();
        assertTrue(most.get(0) + most.get(1) >= 20, colors::toString);
    }

    @Test
    void aQuickPlayerDoesNotWaitForTheWholeTable() {
        Draft draft = draft(SMALL, "anna", "bo", "cilla");
        pickFirst(draft, "anna");
        assertTrue(draft.view("anna").pack().isEmpty());
        assertNull(draft.view("anna").left());
        assertEquals(new Draft.Other("bo", false, 2, 0), draft.view("anna").others().getFirst());
        pickFirst(draft, "cilla");
        assertEquals(3, draft.view("anna").pack().size());
        pickFirst(draft, "bo");
        assertEquals(3, draft.view("bo").pack().size(), "Bo goes on with the pack from Anna");
    }

    /** What a player is shown must not give away anything about the others. */
    @Test
    void nobodySeesTheCardsOfTheOthers() {
        Draft draft = draft(SMALL, "anna", "bo", "robot");
        Set<String> seen = new HashSet<>(names(draft.view("anna").pack()));
        Set<String> hidden = new HashSet<>(names(draft.view("bo").pack()));
        String text = draft.view("anna").toString();
        for (String card : hidden) assertFalse(text.contains("name=" + card + ","), card);
        assertTrue(Collections.disjoint(seen, hidden));
        String taken = pickFirst(draft, "bo");
        assertFalse(draft.view("anna").toString().contains("name=" + taken + ","));
        assertThrows(IllegalArgumentException.class, () -> draft.pick("anna", taken));
        assertThrows(IllegalArgumentException.class, () -> draft.view("cilla"));
        assertThrows(IllegalArgumentException.class, () -> draft.pick("anna", "No such card"));
        assertEquals(1 + 0, draft.view("bo").picks().size());
    }

    @Test
    void aCardIsTakenForAPlayerWithoutTimeLeft() {
        Draft draft = draft(SMALL, "anna", "bo");
        assertEquals(Duration.ofSeconds(22), draft.view("anna").left());
        now = now.plusSeconds(21);
        assertFalse(draft.timePasses());
        pickFirst(draft, "bo");
        assertEquals(Duration.ofSeconds(1), draft.view("anna").left());
        now = now.plusSeconds(1);
        assertTrue(draft.timePasses());
        assertEquals(1, draft.view("anna").picks().size());
        assertEquals(Duration.ofSeconds(19), draft.view("anna").left(), "The full time for the next pack, which has three cards");
        // A table where everybody has left comes to an end.
        for (int i = 0; i < 40 && !draft.isOver(); i++) {
            now = now.plusSeconds(22);
            draft.timePasses();
        }
        assertTrue(draft.isOver());
        assertFalse(draft.timePasses());
    }

    @Test
    void theOthersDoNotWaitLongForSomebodyWhoIsAway() {
        Draft draft = draft(new Settings(1, 8, Duration.ofSeconds(10), Duration.ofSeconds(3)), "anna", "robot");
        for (int missed = 0; missed < Draft.MISSED; missed++) {
            assertFalse(draft.view("anna").hurried());
            assertEquals(draft.view("anna").full(), draft.view("anna").left());
            now = now.plus(draft.view("anna").left());
            assertTrue(draft.timePasses());
        }
        assertTrue(draft.view("anna").hurried());
        assertEquals(Draft.HURRIED, draft.view("anna").left());

        draft.pick("anna", draft.view("anna").pack().getFirst().name());
        assertFalse(draft.view("anna").hurried());
        assertEquals(draft.settings().timeFor(draft.view("anna").pack().size()), draft.view("anna").left());
    }

    @Test
    void impossibleDraftsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> draft(SMALL, "anna"));
        assertThrows(IllegalArgumentException.class, () -> draft(SMALL, "anna", "anna"));
        assertThrows(IllegalArgumentException.class, () -> draft(SMALL, IntStream.range(0, 9).mapToObj(i -> "player " + i).toArray(String[]::new)));
        assertThrows(IllegalArgumentException.class, () -> new Draft(List.of(new Player("anna", false), new Player("bo", false)),
                Cube.of(CATALOG, List.of("Black Lotus", "Shivan Dragon")), false, SMALL, new Random(1), () -> now));
        for (List<String> names : List.of(List.of("Black Lotus", "Black Lotus"), List.of("Mountain"), List.of("Contract from Below"), List.of("No such card"))) {
            assertThrows(IllegalArgumentException.class, () -> Cube.of(CATALOG, names), names.toString());
        }
    }

    @Test
    void aPackIsLikeOneFromAShop() {
        List<List<CardDefinition>> packs = CUBE.packs(24, 15, false, new Random(1));
        Set<String> opened = new HashSet<>();
        for (List<CardDefinition> pack : packs) {
            assertEquals(15, pack.size());
            opened.addAll(names(pack));
            for (int place = 0; place < 15; place++) {
                CardDefinition card = pack.get(place);
                assertEquals(place == 14, card.isLand(), card.name());
                if (place < 14) assertEquals(place < 2 ? Rarity.RARE : place < 6 ? Rarity.UNCOMMON : Rarity.COMMON, Rarity.of(card), card.name());
            }
        }
        assertEquals(360, opened.size(), "No card is there twice");
        assertNotEquals(packs, CUBE.packs(24, 15, false, new Random(2)));
        // Without enough rares and lands, the places are filled with other cards.
        List<CardDefinition> commons = CUBE.cards().stream().filter(card -> !card.isLand() && Rarity.of(card) == Rarity.COMMON).limit(30).toList();
        assertEquals(Set.copyOf(commons), Set.copyOf(new Cube(commons).packs(2, 15, false, new Random(1)).stream().flatMap(List::stream).toList()));
    }

    @Test
    void strongPacksBeginWithStrongCards() {
        assertTrue(names(CUBE.cards()).containsAll(Cube.STRONG));
        List<List<CardDefinition>> packs = CUBE.packs(24, 15, true, new Random(1));
        assertEquals(360, packs.stream().flatMap(List::stream).distinct().count(), "No card is there twice");
        for (List<CardDefinition> pack : packs) {
            for (int place = 0; place < 14; place++) {
                assertEquals(place < 4, Cube.STRONG.contains(pack.get(place).name()), pack.get(place).name());
                assertFalse(pack.get(place).isLand());
            }
            assertTrue(pack.get(14).isLand());
        }
        // Without power there are a few strong cards too few for a full table.
        assertEquals(360, Cube.ofAll(CATALOG, false).packs(24, 15, true, new Random(1)).stream().flatMap(List::stream).distinct().count());
    }

    @Test
    void everyCardHasARarity() {
        assertEquals(Rarity.RARE, Rarity.of(CATALOG.find("Black Lotus").orElseThrow()));
        assertEquals(Rarity.UNCOMMON, Rarity.of(CATALOG.find("Sol Ring").orElseThrow()));
        assertEquals(Rarity.COMMON, Rarity.of(CATALOG.find("Lightning Bolt").orElseThrow()));
        CUBE.cards().forEach(Rarity::of);
    }

    @Test
    void theCardsOfACubeThatSomebodyHasMadeAreOnlyShuffled() {
        List<String> chosen = CUBE.cards().stream().map(CardDefinition::name).limit(400).toList();
        List<String> dealt = names(Cube.chosen(CATALOG, chosen).packs(24, 15, false, new Random(1)).stream().flatMap(List::stream).toList());
        assertEquals(360, Set.copyOf(dealt).size());
        assertTrue(chosen.containsAll(dealt));
        // No place in a pack is for a land.
        assertNotEquals(24, Cube.chosen(CATALOG, chosen).packs(24, 15, false, new Random(1)).stream().filter(pack -> pack.getLast().isLand()).count());
    }

    @Test
    void theCubeCanBeWithoutPower() {
        assertTrue(CUBE.cards().size() >= 8 * 3 * 15);
        assertEquals(CUBE.cards().size() - 9, Cube.ofAll(CATALOG, false).cards().size());
        assertFalse(names(Cube.ofAll(CATALOG, false).cards()).contains("Black Lotus"));
    }

    @Test
    void aDraftedDeckHasFortyCardsAndOnlyWhatWasDrafted() {
        List<CardDefinition> drafted = Cube.of(CATALOG, List.of("Black Lotus", "Shivan Dragon", "Lightning Bolt")).cards();
        Deck deck = Deck.limited(CATALOG, drafted, Map.of("Mountain", 38, "Shivan Dragon", 1, "Lightning Bolt", 1));
        assertEquals(40, deck.cards().size());
        for (Map<String, Integer> wrong : List.of(Map.of("Mountain", 39), Map.of("Mountain", 38, "Lightning Bolt", 2), Map.of("Mountain", 39, "Mox Ruby", 1))) {
            assertThrows(IllegalArgumentException.class, () -> Deck.limited(CATALOG, drafted, wrong), wrong.toString());
        }
        assertThrows(IllegalArgumentException.class, () -> new Deck(deck.cards()), "Forty cards are too few outside a draft");
    }
}
