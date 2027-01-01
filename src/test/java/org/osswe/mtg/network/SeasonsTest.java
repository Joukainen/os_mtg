package org.osswe.mtg.network;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.account.AccountService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the real database in memory. Twelve players who all meet each other, with Player0 as the best. */
@SpringBootTest
class SeasonsTest {
    private static final Instant START = Instant.parse("2027-01-31T23:00:00Z"), END = Instant.parse("2027-05-02T18:00:00Z"), DURING = START.plus(Duration.ofDays(5));
    private static final int PLAYERS = 12;

    @Autowired private JdbcClient database;
    @Autowired private AccountService accounts;
    @Autowired private Ratings ratings;
    private final List<String> made = new ArrayList<>();
    private Seasons seasons;

    @BeforeEach
    void players() {
        for (int i = 0; i < PLAYERS; i++) account("Player" + i, 1900 - 10 * i);
        seasons = season(PLAYERS);
    }

    @AfterEach
    void clean() {
        made.forEach(accounts::delete);
        for (String table : List.of("season_match", "season_end", "season_place")) database.sql("DELETE FROM " + table).update();
    }

    private Seasons season(int players) { return new Seasons(database, new Season(1, START, END, players)); }

    private void account(String name, int rating) {
        accounts.register(name, "correct horse battery staple");
        made.add(name);
        ratings.save(Rating.Kind.RANKED, name, new Rating(rating, 20, 0, 0), "nobody", Rating.NEW);
    }

    /** Everybody meets everybody this many times. */
    private void everybodyPlays(int times, Instant when) {
        for (int time = 0; time < times; time++) for (int i = 0; i < PLAYERS; i++) for (int j = i + 1; j < PLAYERS; j++) seasons.played("Player" + i, "Player" + j, "Player" + i, when);
    }

    private Seasons.View view(Instant when) { return seasons.view("player0", when).orElseThrow(); }

    private List<String> top(Instant when) { return view(when).top().stream().map(Seasons.Place::name).toList(); }

    @Test
    void theTenBestAreWrittenDownAtTheEndAndStayThere() {
        everybodyPlays(2, DURING);
        assertEquals(new Seasons.You(22, 11), view(DURING).you());
        assertEquals(PLAYERS, view(DURING).players());
        assertEquals(Arrays.asList(null, null, null), seasons.champions());
        ratings.save(Rating.Kind.RANKED, "Player7", new Rating(2000, 20, 0, 0), "nobody", Rating.NEW);
        assertEquals("Player7", top(END.minusSeconds(1)).getFirst());
        assertNull(view(END.minusSeconds(1)).ended());

        assertEquals(END, view(END).ended());
        List<String> atTheEnd = List.of("Player7", "Player0", "Player1", "Player2", "Player3", "Player4", "Player5", "Player6", "Player8", "Player9");
        assertEquals(atTheEnd, top(END));
        ratings.save(Rating.Kind.RANKED, "Player11", new Rating(2500, 20, 0, 0), "nobody", Rating.NEW);
        seasons.played("Player11", "Player7", "Player11", END.plusSeconds(60));
        assertEquals(atTheEnd, top(END.plusSeconds(60)));
        assertEquals(22, view(END.plusSeconds(60)).you().matches());
        assertEquals(List.of("Player7", "Player0", "Player1"), seasons.champions());
        assertEquals(List.of("Player7", "Player0", "Player1"), season(PLAYERS).champions(), "also after a restart");
    }

    @Test
    void theSeasonGoesOnUntilEnoughHavePlayed() {
        seasons = season(PLAYERS + 1);
        everybodyPlays(2, DURING);
        assertNull(view(END.plusSeconds(9)).ended());
        account("Late", 1400);
        for (int i = 0; i < 9; i++) seasons.played("Late", "Player" + i, "Player" + i, END.plusSeconds(10));
        assertNull(view(END.plusSeconds(11)).ended(), "nine matches are not enough to count");
        seasons.played("Late", "Player9", null, END.plusSeconds(12));
        assertEquals(END.plusSeconds(12), view(END.plusSeconds(99)).ended());
    }

    @Test
    void aPlaceTakesEnoughMatchesAgainstEnoughOthers() {
        everybodyPlays(1, DURING);
        assertEquals(List.of(), top(DURING), "eleven matches are too few");
        account("Cheat", 2400);
        account("Extra", 1000);
        for (int i = 0; i < 50; i++) seasons.played("Cheat", "Extra", "Cheat", DURING);
        for (int i = 0; i < 6; i++) seasons.played("Cheat", "Player" + i, "Cheat", DURING);
        assertEquals(List.of(), top(DURING), "seven opponents are too few");
        seasons.played("Cheat", "Player6", "Cheat", DURING);
        assertEquals(List.of("Cheat"), top(DURING));
    }

    @Test
    void matchesBeforeTheStartDoNotCount() {
        everybodyPlays(2, START.minusSeconds(1));
        assertEquals(new Seasons.You(0, 0), view(DURING).you());
        assertEquals(0, view(DURING).players());
    }

    @Test
    void somebodyWhoDeletesTheAccountIsGoneButTheMatchesCountForTheOthers() {
        everybodyPlays(2, DURING);
        view(END);
        accounts.delete("Player1");
        made.remove("Player1");
        seasons.forget();
        assertEquals(Arrays.asList("Player0", null, "Player2"), seasons.champions());
        assertFalse(top(END).contains("Player1"));
        assertEquals(new Seasons.You(22, 11), view(END).you());
        assertEquals(PLAYERS - 1, view(END).players());
        assertEquals(0, database.sql("SELECT COUNT(*) FROM season_match WHERE one_key = 'player1' OR two_key = 'player1'").query(Integer.class).single());
    }

    @Test
    void withoutDatesThereIsNoSeason() {
        Seasons none = new Seasons(database, 1, "", "", 100);
        none.played("Player0", "Player1", null, DURING);
        none.endIfOver(END);
        assertTrue(none.view("Player0", END).isEmpty());
        assertEquals(0, database.sql("SELECT COUNT(*) FROM season_match").query(Integer.class).single());
        assertEquals(START, new Seasons(database, 1, "2027-02-01T00:00", "2027-05-02T20:00", 100).view("Player0", DURING).orElseThrow().start());
        assertEquals(END, new Seasons(database, 1, "2027-02-01T00:00", "2027-05-02T20:00", 100).view("Player0", DURING).orElseThrow().end());
    }
}
