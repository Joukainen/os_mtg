package org.osswe.mtg.network;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * The plan of a league, which lasts for a month in Swedish time. First everybody meets everybody in their group, when it suits the two of them.
 * Then the best play a cup. All of this is our own choice, and no official rule.
 */
record League(YearMonth month) {
    static final ZoneId SWEDEN = ZoneId.of("Europe/Stockholm");
    /** With fewer there is no league this month, and those who have signed up are in the next one. */
    static final int FEWEST = 4;
    /** The groups have about this many players. */
    private static final int GROUP = 5;
    /** The last day of the groups. The cup has the rest of the month. */
    static final int LAST_GROUP_DAY = 21;
    private static final int MOST_IN_CUP = 8;

    static League at(Instant now) { return new League(YearMonth.from(now.atZone(SWEDEN))); }

    League next() { return new League(month.plusMonths(1)); }

    Instant start() { return month.atDay(1).atStartOfDay(SWEDEN).toInstant(); }

    Instant groupsEnd() { return month.atDay(LAST_GROUP_DAY + 1).atStartOfDay(SWEDEN).toInstant(); }

    Instant end() { return next().start(); }

    /** @param round from 1
     *  @param rounds how many there are in the cup */
    Instant roundEnds(int round, int rounds) { return groupsEnd().plus(Duration.between(groupsEnd(), end()).multipliedBy(round).dividedBy(rounds)); }

    /** Groups of four to seven that differ by one player at the most, and where the best are spread.
     *  @param bestFirst at least {@link #FEWEST} */
    static List<List<String>> groups(List<String> bestFirst) {
        int count = Math.max(1, (int) Math.round(bestFirst.size() / (double) GROUP));
        List<List<String>> groups = IntStream.range(0, count).<List<String>>mapToObj(any -> new ArrayList<>()).toList();
        for (int i = 0; i < bestFirst.size(); i++) {
            int place = i % count;
            // Back and forth, so that the first group does not get the best one every time.
            groups.get(i / count % 2 == 0 ? place : count - 1 - place).add(bestFirst.get(i));
        }
        return groups;
    }

    /** How many play in the cup: 2, 4 or 8, or 0 when there are not enough.
     *  @param ready those who have played at least one match in their group */
    static int inCup(int groups, int ready) {
        int most = Math.min(Math.min(MOST_IN_CUP, groups * 2), ready);
        return most < 2 ? 0 : Integer.highestOneBit(most);
    }

    /** The places that meet in the first round, from 1 for the best, so that the two best can only meet in the final. The best of the two is first. */
    static List<int[]> firstRound(int players) {
        List<Integer> order = List.of(1);
        while (order.size() < players) {
            int sum = order.size() * 2 + 1;
            order = order.stream().flatMap(place -> java.util.stream.Stream.of(place, sum - place)).toList();
        }
        List<Integer> places = order;
        return IntStream.range(0, players / 2).mapToObj(match -> new int[]{places.get(match * 2), places.get(match * 2 + 1)}).toList();
    }
}
