package org.osswe.mtg.draft;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** The ghosts, who draft at a table where fewer than eight play. */
class DraftTableTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final List<String> ROBOTS = IntStream.rangeClosed(1, 8).mapToObj(number -> "Robot " + number).toList();

    private static DraftTable table(int seats, String... players) {
        DraftTable table = new DraftTable(CATALOG, new DraftTable.Options(seats, true, true, 1), Draft.Settings.STANDARD, players[0], new Random(7), () -> Instant.EPOCH);
        for (int i = 1; i < players.length; i++) table.sit(players[i]);
        table.start(players[0], ROBOTS);
        return table;
    }

    private static List<String> names(List<CardDefinition> cards) { return cards.stream().map(CardDefinition::name).toList(); }

    private static void pickFirst(DraftTable table, String player) { table.pick(player, table.draftView(player).pack().getFirst().name()); }

    @Test
    void twoPlayersSitOppositeEachOtherWithGhostsBetween() {
        DraftTable table = table(2, "anna", "Bo");
        List<Draft.Other> others = table.draftView("anna").others();
        assertEquals(7, others.size());
        assertEquals("Bo", others.get(3).name());
        for (Draft.Other other : others) assertEquals(!other.name().equals("Bo"), table.isGhost(other.name()));
        assertEquals(List.of(), table.robots());
        assertEquals(1, table.roundsToPlay());
    }

    @Test
    void aPackComesBackWhenEightCardsAreGone() {
        DraftTable table = table(2, "anna", "Bo");
        List<String> first = names(table.draftView("anna").pack());
        for (int pick = 1; pick <= 8; pick++) {
            List<String> pack = names(table.draftView("anna").pack());
            assertEquals(16 - pick, pack.size());
            assertEquals(pick == 1, first.containsAll(pack));
            pickFirst(table, "anna");
            pickFirst(table, "Bo");
        }
        List<String> back = names(table.draftView("anna").pack());
        assertEquals(7, back.size());
        assertTrue(first.containsAll(back));
    }

    @Test
    void ghostsNeverPlay() {
        DraftTable table = table(2, "anna", "Bo");
        while (table.phase() == DraftTable.Phase.DRAFTING) {
            for (String player : List.of("anna", "Bo")) if (table.phase() == DraftTable.Phase.DRAFTING && !table.draftView(player).pack().isEmpty()) pickFirst(table, player);
        }
        for (String player : List.of("anna", "Bo")) {
            assertEquals(45, table.draftView(player).picks().size());
            table.build(player, DraftRobot.complete(CATALOG, table.draftView(player).picks(), Map.of()), true);
        }
        DraftTable.Match match = table.currentRound().getFirst();
        assertEquals(1, table.currentRound().size());
        assertTrue(match.has("anna") && match.has("Bo"));
        table.started(match);
        table.ended(table.currentRound().getFirst(), "Bo", new DraftTable.Score(0, 1, 0));
        assertEquals(DraftTable.Phase.OVER, table.phase());
        assertEquals(List.of("Bo", "anna"), table.standings().stream().map(DraftTable.Standing::player).toList());
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4, 5, 6, 7, 8})
    void thereAreAlwaysEightAtTheTable(int seats) {
        DraftTable table = table(seats, "anna");
        List<String> others = table.draftView("anna").others().stream().map(Draft.Other::name).toList();
        assertEquals(7, others.size());
        assertEquals(seats - 1, table.robots().size());
        assertEquals(8 - seats, others.stream().filter(table::isGhost).count());
        assertTrue(others.containsAll(table.robots()));
        // It is the same table after a restart.
        DraftTable restored = new DraftTable(CATALOG, table.saved(), match -> false, new Random(1), () -> Instant.EPOCH);
        assertEquals(others, restored.draftView("anna").others().stream().map(Draft.Other::name).toList());
        assertEquals(table.robots(), restored.robots());
    }
}
