package org.osswe.mtg.draft;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.draft.Draft.Player;
import org.osswe.mtg.engine.GameRuleViolation;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Two players who take rows and columns of nine open cards. */
class GridDraftTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final Cube CUBE = Cube.ofAll(CATALOG, true);

    private Instant now = Instant.EPOCH;

    private GridDraft draft(String one, String two) {
        return new GridDraft(List.of(new Player(one, one.startsWith("robot")), new Player(two, two.startsWith("robot"))), CUBE, true, Draft.Settings.STANDARD, new Random(5), () -> now);
    }

    private static String other(String player) { return player.equals("anna") ? "bo" : "anna"; }

    private static int left(GridDraft draft) { return (int) draft.view().cards().stream().filter(Objects::nonNull).count(); }

    @Test
    void aRowLeavesTwoCardsInEveryColumn() {
        GridDraft draft = draft("anna", "bo");
        String first = draft.view().turn();
        List<CardDefinition> cards = draft.view().cards();
        assertEquals(9, cards.size());
        assertThrows(IllegalArgumentException.class, () -> draft.take(other(first), 1, 0));
        draft.take(first, 1, 0);
        assertEquals(cards.subList(0, 3), draft.picks(first));
        assertEquals(6, left(draft));
        assertEquals(other(first), draft.view().turn());
        assertThrows(IllegalArgumentException.class, () -> draft.take(other(first), 1, 0));
        draft.take(other(first), 1, 4);
        assertEquals(List.of(cards.get(4), cards.get(7)), draft.picks(other(first)));
        assertEquals(new GridDraft.Taken(1, other(first), 4, List.of(cards.get(4), cards.get(7))), draft.view().last());
        assertEquals(List.of(draft.picks(first)), draft.recent(first, 3));
        // The one who chose last is the first one now.
        assertEquals(2, draft.view().grid());
        assertEquals(9, left(draft));
        assertEquals(other(first), draft.view().turn());
    }

    @Test
    void bothChooseFirstNineTimesAndNoCardIsTakenTwice() {
        GridDraft draft = draft("anna", "bo");
        Map<String, Integer> first = new HashMap<>();
        Random random = new Random(3);
        while (!draft.isOver()) {
            GridDraft.View view = draft.view();
            if (left(draft) == 9) first.merge(view.turn(), 1, Integer::sum);
            int line = random.nextInt(GridDraft.LINES);
            if (GridDraft.places(line).stream().allMatch(place -> view.cards().get(place) == null)) continue;
            draft.take(view.turn(), view.grid(), line);
        }
        assertEquals(Map.of("anna", 9, "bo", 9), first);
        Set<CardDefinition> all = new HashSet<>();
        for (String player : List.of("anna", "bo")) {
            int taken = draft.picks(player).size();
            assertTrue(taken >= 45 && taken <= 54, () -> player + " has " + taken);
            draft.picks(player).forEach(card -> assertTrue(all.add(card)));
        }
        assertEquals(GridDraft.GRIDS, draft.view().grid());
        List<CardDefinition> anna = draft.picks("anna");
        List<List<CardDefinition>> recent = draft.recent("anna", 3);
        assertEquals(3, recent.size());
        assertEquals(anna.getLast(), recent.getFirst().getLast());
        assertEquals(anna.subList(anna.size() - recent.stream().mapToInt(List::size).sum(), anna.size()), recent.reversed().stream().flatMap(List::stream).toList());
        assertNull(draft.view().turn());
        assertFalse(draft.timePasses());
    }

    @Test
    void aLateChoiceDoesNotCountForTheNextGrid() {
        GridDraft draft = draft("anna", "bo");
        String first = draft.view().turn(), second = other(first);
        draft.take(first, 1, 0);
        now = now.plus(draft.view().full());
        assertTrue(draft.timePasses());
        assertEquals(second, draft.view().turn());
        assertThrows(IllegalArgumentException.class, () -> draft.take(second, 1, 1));
        draft.take(second, 2, 1);
    }

    @Test
    void somebodyWhoIsAwayGetsLessTime() {
        GridDraft draft = draft("anna", "bo");
        assertEquals(Duration.ofSeconds(55), draft.view().full());
        for (int late = 0; late < 4; late++) {
            assertFalse(draft.view().hurried());
            now = now.plus(draft.view().left());
            assertTrue(draft.timePasses());
        }
        assertTrue(draft.view().hurried());
        assertEquals(Draft.HURRIED, draft.view().left());
        draft.take(draft.view().turn(), draft.view().grid(), 2);
        assertTrue(draft.view().hurried());
    }

    @Test
    void aRobotLetsThePlayerSeeWhatItTakes() {
        GridDraft draft = draft("anna", "robot");
        while (!draft.isOver()) {
            if (draft.view().turn().equals("anna")) {
                int line = 0;
                while (GridDraft.places(line).stream().allMatch(taken(draft))) line++;
                draft.take("anna", draft.view().grid(), line);
                continue;
            }
            Duration wait = left(draft) == 9 ? GridDraft.READING : GridDraft.THINKING;
            now = now.plus(wait.minusMillis(1));
            assertFalse(draft.timePasses());
            now = now.plusMillis(1);
            assertTrue(draft.timePasses());
        }
        assertTrue(draft.picks("robot").size() >= 45);
    }

    private static java.util.function.Predicate<Integer> taken(GridDraft draft) { return place -> draft.view().cards().get(place) == null; }

    @Test
    void theRobotTakesPowerAndSeesWhatTheOpponentWants() {
        CardDefinition lotus = CATALOG.find("Black Lotus").orElseThrow(), weak = CATALOG.find("Wall of Wood").orElseThrow();
        assertEquals(1, DraftRobot.chooseLine(List.of(List.of(weak, weak, weak), List.of(weak, lotus), List.of()), List.of(), null));
        assertEquals(2, DraftRobot.chooseLine(List.of(List.of(), List.of(), List.of(weak)), List.of(), null));
    }

    @Test
    void itGoesOnAfterARestart() {
        DraftTable table = new DraftTable(CATALOG, new DraftTable.Options(2, true, true, 1).asGrid(), Draft.Settings.STANDARD, "anna", new Random(7), () -> now);
        table.start("anna", List.of("Robot 1"));
        assertEquals(List.of("Robot 1"), table.robots());
        assertThrows(GameRuleViolation.class, () -> table.pick("anna", "Black Lotus"));
        for (int step = 0; step < 5; step++) next(table);
        DraftTable restored = new DraftTable(CATALOG, table.saved(), match -> false, new Random(1), () -> now);
        assertEquals(table.gridView().cards(), restored.gridView().cards());
        assertEquals(table.gridView().turn(), restored.gridView().turn());
        assertEquals(table.picks("anna"), restored.picks("anna"));
        assertEquals(table.recent("anna", 3), restored.recent("anna", 3));
        while (restored.phase() == DraftTable.Phase.DRAFTING) next(restored);
        assertEquals(DraftTable.Phase.BUILDING, restored.phase());
        restored.build("anna", DraftRobot.complete(CATALOG, restored.picks("anna"), Map.of()), true);
        assertEquals(1, restored.currentRound().size());
        assertEquals(1, restored.roundsToPlay());
        assertTrue(restored.deck("Robot 1").main().values().stream().mapToInt(Integer::intValue).sum() >= 40);
        assertEquals(restored.picks("anna").size(), restored.learning("anna").choices().size());
    }

    private void next(DraftTable table) {
        GridDraft.View view = table.gridView();
        if (view.turn().equals("anna")) {
            int line = 0;
            while (GridDraft.places(line).stream().allMatch(place -> view.cards().get(place) == null)) line++;
            table.takeLine("anna", view.grid(), line);
        } else {
            now = now.plus(GridDraft.READING);
            table.timePasses(player -> false);
        }
    }

    @Test
    void itIsOnlyForTwo() {
        DraftTable.Options three = new DraftTable.Options(3, true, true, 1);
        assertThrows(IllegalArgumentException.class, three::asGrid);
    }
}
