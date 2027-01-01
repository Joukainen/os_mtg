package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class LeagueTest {
    private static final League FEBRUARY = new League(YearMonth.of(2027, 2));

    @Test
    void aLeagueLastsForAMonthInSwedishTime() {
        assertEquals(Instant.parse("2027-01-31T23:00:00Z"), FEBRUARY.start());
        assertEquals(Instant.parse("2027-02-21T23:00:00Z"), FEBRUARY.groupsEnd());
        assertEquals(Instant.parse("2027-02-28T23:00:00Z"), FEBRUARY.end());
        assertEquals(FEBRUARY, League.at(FEBRUARY.start()));
        assertEquals(FEBRUARY, League.at(FEBRUARY.end().minusSeconds(1)));
        // Summer time begins in the middle of this one.
        assertEquals(Instant.parse("2027-03-31T22:00:00Z"), FEBRUARY.next().end());
        assertEquals(FEBRUARY.end(), FEBRUARY.roundEnds(3, 3));
        assertEquals(Instant.parse("2027-02-25T11:00:00Z"), FEBRUARY.roundEnds(1, 2));
    }

    @Test
    void theGroupsHaveFromFourToSevenPlayers() {
        for (int players = League.FEWEST; players <= 300; players++) {
            List<String> all = IntStream.range(0, players).mapToObj(Integer::toString).toList();
            List<List<String>> groups = League.groups(all);
            Set<String> placed = new HashSet<>();
            for (List<String> group : groups) {
                assertTrue(group.size() >= 4 && group.size() <= 7, players + " players gave a group of " + group.size());
                placed.addAll(group);
            }
            assertEquals(Set.copyOf(all), placed);
            assertEquals(players, groups.stream().mapToInt(List::size).sum());
            assertTrue(groups.stream().mapToInt(List::size).max().orElseThrow() - groups.stream().mapToInt(List::size).min().orElseThrow() <= 1);
        }
        assertEquals(List.of(List.of("1", "4", "5", "8"), List.of("2", "3", "6", "7")), League.groups(List.of("1", "2", "3", "4", "5", "6", "7", "8")));
    }

    @Test
    void theBestTwoCanOnlyMeetInTheFinal() {
        assertArrayEquals(new int[][]{{1, 2}}, League.firstRound(2).toArray());
        assertArrayEquals(new int[][]{{1, 4}, {2, 3}}, League.firstRound(4).toArray());
        assertArrayEquals(new int[][]{{1, 8}, {4, 5}, {2, 7}, {3, 6}}, League.firstRound(8).toArray());
        assertEquals(List.of(2, 4, 4, 8, 8, 4, 2, 0, 0), List.of(League.inCup(1, 5), League.inCup(2, 10), League.inCup(3, 15), League.inCup(4, 20), League.inCup(60, 300), League.inCup(4, 7), League.inCup(4, 3), League.inCup(4, 1), League.inCup(1, 0)));
    }
}
