package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the real database in memory. The server of the test counts too, but not in the year 2030. */
@SpringBootTest
class UsageTest {
    private static final GameStore NO_STORE = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { }
        @Override public void delete(UUID gameId) { }
        @Override public Map<UUID, byte[]> load() { return Map.of(); }
    };

    @Autowired private JdbcClient database;
    private Instant now = Instant.parse("2030-01-01T23:58:00Z");
    private final GameLobby lobby = new GameLobby(CardCatalog.load(), NO_STORE, new MemoryProfiles(), () -> now,
            new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10)));

    @BeforeEach
    void setUp() { database.sql("DELETE FROM usage_day WHERE day LIKE '2030%'").update(); }

    private List<String> days() {
        return database.sql("SELECT day, players, most_online, games FROM usage_day WHERE day LIKE '2030%' ORDER BY day")
                .query((row, number) -> row.getString(1) + " " + row.getInt(2) + " " + row.getInt(3) + " " + row.getInt(4)).list();
    }

    private void online(String player, boolean connected) { lobby.connectionChanged(player, () -> connected); }

    private GameRoom game(String one, String two) {
        UUID game = lobby.create(one, Map.of("Forest", 60), Map.of(), new Terms(1, org.osswe.mtg.card.Ruleset.SWEDISH));
        GameRoom room = lobby.join(two, game, Map.of("Forest", 60), Map.of(), org.osswe.mtg.card.Ruleset.SWEDISH);
        room.prepare(java.util.Set.of(), now, (player, ask) -> { }, (player, update) -> { });
        return room;
    }

    @Test
    void playersAndGamesAreCountedForEachDay() {
        Usage usage = new Usage(lobby, database, () -> now);
        usage.count();
        assertEquals(List.of(), days(), "A day without players is not stored");
        online("Anna", true);
        online("Bo", true);
        // Somebody who only looks in between two counts.
        online("Cilla", true);
        online("Cilla", false);
        GameRoom game = game("Anna", "Bo");
        usage.count();
        usage.count();
        assertEquals(List.of("2030-01-01 3 2 1"), days());
        game.concede("Anna", (player, update) -> { });
        game("Anna", "Bo");
        usage.count();
        assertEquals(List.of("2030-01-01 3 2 2"), days());
        now = now.plus(Duration.ofMinutes(5));
        online("Bo", false);
        usage.count();
        assertEquals(List.of("2030-01-01 3 2 2", "2030-01-02 2 1 0"), days(), "Bo was still there after the last count");
        // A new server does not know who has been here, but it never makes the numbers smaller.
        new Usage(lobby, database, () -> now).count();
        assertEquals("2030-01-02 2 1 0", days().getLast());
    }

    @Test
    void onlyThoseWhoBuildTheGameSeeTheNumbers() {
        new Usage(lobby, database, () -> now);
        lobby.developers(List.of("Anna"));
        int accounts = database.sql("SELECT count(*) FROM account").query(Integer.class).single();
        online("Anna", true);
        online("Bo", true);
        assertEquals(new LobbyView.Counts(2, 0, accounts), lobby.news().views().get("Anna").counts());
        lobby.changeProfile("Bo", null, null, null, true);
        game("Anna", "Bo");
        LobbyView annas = lobby.news().views().get("Anna");
        assertEquals(new LobbyView.Counts(2, 1, accounts), annas.counts(), "Those who are hidden are counted too");
        assertNull(lobby.newsFor("Bo").views().get("Bo").counts());
        online("Bo", false);
        assertEquals(1, lobby.news().views().get("Anna").counts().online(), "It is told at once");
    }

    @Test
    void onlyDraftsWithSomebodyThereAreCounted() {
        online("Anna", true);
        lobby.openDraft("Anna", new org.osswe.mtg.draft.DraftTable.Options(2, false, false, 1));
        assertEquals(0, lobby.activity().drafts(), "Nobody has begun");
        lobby.startDraft("Anna");
        assertEquals(1, lobby.activity().drafts());
        online("Anna", false);
        assertEquals(0, lobby.activity().drafts());
    }

    @Test
    void onlyGamesWithSomebodyThereArePlayed() {
        online("Anna", true);
        online("Bo", true);
        GameRoom game = game("Anna", "Bo");
        assertEquals(1, lobby.activity().games());
        online("Anna", false);
        assertEquals(1, lobby.activity().games());
        online("Bo", false);
        assertEquals(0, lobby.activity().games());
        online("Bo", true);
        game.concede("Bo", (player, update) -> { });
        assertEquals(new Usage.Activity(java.util.Set.of("Bo"), 1, 0, 0, 0), lobby.activity());
    }
}
