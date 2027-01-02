package org.osswe.mtg.network;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.deck.CardAccess;
import org.osswe.mtg.draft.Draft;
import org.osswe.mtg.engine.GameRuleViolation;
import org.osswe.mtg.network.Leagues.Stage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the real database in memory. Player0 is the best, and wins every match. */
@SpringBootTest
class LeaguesTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final League FEBRUARY = new League(YearMonth.of(2027, 2));
    private static final Instant JANUARY = Instant.parse("2027-01-10T12:00:00Z"), DURING = FEBRUARY.start().plus(Duration.ofDays(3));

    @Autowired private JdbcClient database;
    @Autowired private AccountService accounts;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private LeagueController controller;
    private final Ratings ratings = Ratings.inMemory();
    private final List<String> made = new ArrayList<>();
    private Leagues leagues;

    @AfterEach
    void clean() {
        made.forEach(accounts::delete);
        for (String table : List.of("league_player", "league_deck", "league_match", "league_state")) database.sql("DELETE FROM " + table).update();
    }

    private Leagues leagues(String first) { return new Leagues(database, ratings, transactions, CardAccess.forAll(CATALOG), json, first); }

    /** Each player has a deck of their own. */
    private static Leagues.Registered deck(int player) { return new Leagues.Registered("Deck " + player, Map.of("Mountain", 50, "Forest", 10 + player), Map.of("Plains", 15)); }

    private void players(int count) {
        leagues = leagues("2027-02");
        for (int i = 0; i < count; i++) {
            String name = "Player" + i;
            accounts.register(name, "correct horse battery staple");
            made.add(name);
            ratings.save(Rating.Kind.RANKED, name, new Rating(1900 - 10 * i, 20, 0, 0), "nobody", Rating.NEW);
            leagues.signUp(name, "Evenings " + i, deck(i), JANUARY);
        }
    }

    private Leagues.View view(String player, Instant when) { return leagues.view(player, when).orElseThrow(); }

    private Leagues.Current current(Instant when) { return view("Player0", when).current(); }

    private void play(String winner, String loser, Instant when) {
        assertTrue(leagues.canPlay(winner, loser, when), winner + " and " + loser);
        leagues.begins(loser, winner, true);
        leagues.played(loser, winner, winner, 1, 2, 0, when);
    }

    private static int number(String player) { return Integer.parseInt(player.substring("Player".length())); }

    /** The lowest number wins all matches that can be played. */
    private void playAll(Instant when) {
        for (String player : made) for (Leagues.Yours yours : view(player, when).current().yours()) {
            if (number(player) < number(yours.opponent())) play(player, yours.opponent(), when);
        }
    }

    private static String refusal(org.junit.jupiter.api.function.Executable does) { return assertThrows(GameRuleViolation.class, does).getMessage(); }

    @Test
    void thereIsNothingBeforeTheOwnerHasChosenAMonth() {
        leagues = leagues("");
        assertEquals(Optional.empty(), leagues.view("Player0", DURING));
        assertFalse(leagues.canPlay("Player0", "Player1", DURING));
        assertEquals("There is no league here", refusal(() -> leagues.signUp("Player0", "", deck(0), DURING)));
        leagues.begins("Player0", "Player1", true);
        leagues.played("Player0", "Player1", null, 1, 1, 1, DURING);
        assertEquals(204, new LeagueController(leagues).league(() -> "Player0").getStatusCode().value());
    }

    @Test
    void theFirstLeagueIsInFebruary2027UnlessTheServerSaysSomethingElse() {
        assertEquals(200, controller.league(() -> "Player0").getStatusCode().value());
        assertFalse(leagues("2027-02").view("Player0", JANUARY).orElseThrow().current() != null);
    }

    @Test
    void playersSignUpForTheNextMonth() {
        players(3);
        Leagues.View view = view("player1", JANUARY);
        assertEquals(new Leagues.Next("2027-02", FEBRUARY.start(), true, List.of("Player0", "Player1", "Player2"), 4, deck(1)), view.next());
        assertEquals("Evenings 1", view.note());
        assertNull(view.current());
        assertFalse(view("Stranger", JANUARY).next().signedUp());
        leagues.note("Player1", "  Sunday\n after 20 ");
        assertEquals("Sunday after 20", view("Player1", JANUARY).note());
        assertEquals("Write at most 120 signs", refusal(() -> leagues.note("Player1", "x".repeat(121))));
        leagues.withdraw("Player1", JANUARY);
        assertEquals(List.of("Player0", "Player2"), view("Player1", JANUARY).next().waiting());
    }

    @Test
    void withTooFewPlayersTheyAreInTheNextLeague() {
        players(3);
        assertEquals(List.of("Player0", "Player1", "Player2"), view("Player0", DURING).next().waiting());
        assertEquals("2027-03", view("Player0", DURING).next().month());
        assertNull(current(DURING));
        players(0);
        accounts.register("Player3", "correct horse battery staple");
        made.add("Player3");
        leagues.signUp("Player3", "", deck(3), DURING);
        assertEquals("2027-03", current(FEBRUARY.end()).month());
        assertEquals("2027-04", view("Player0", FEBRUARY.end()).next().month());
        assertEquals(List.of(), view("Player0", FEBRUARY.end()).next().waiting());
    }

    @Test
    void aServerThatWasAwayDoesNotBeginALeagueInTheMiddleOfAMonth() {
        players(4);
        assertNull(current(FEBRUARY.start().plus(Duration.ofDays(5))));
        assertEquals("2027-03", current(FEBRUARY.end()).month());
    }

    @Test
    void everybodyMeetsTheirGroupOnceAndThenTheBestPlayACup() {
        players(10);
        Leagues.Current start = current(DURING);
        assertEquals(Stage.GROUPS, start.stage());
        assertEquals(List.of(5, 5), start.groups().stream().map(group -> group.rows().size()).toList());
        assertEquals(List.of(10, 10), start.groups().stream().map(group -> group.matches().size()).toList());
        assertEquals(1, start.group());
        // Snakes: 0 3 4 7 8 and 1 2 5 6 9.
        assertEquals(Set.of("Player3", "Player4", "Player7", "Player8"), new HashSet<>(start.yours().stream().map(Leagues.Yours::opponent).toList()));
        assertEquals("Evenings 3", start.yours().stream().filter(yours -> yours.opponent().equals("Player3")).findFirst().orElseThrow().note());
        assertFalse(leagues.canPlay("Player0", "Player1", DURING), "another group");
        assertFalse(leagues.canPlay("Player0", "Player0", DURING));

        play("Player0", "Player3", DURING);
        assertFalse(leagues.canPlay("Player3", "player0", DURING), "only once");
        leagues.played("Player0", "Player3", "Player3", 0, 2, 0, DURING);
        leagues.begins("Player0", "Player4", false);
        leagues.played("Player0", "Player4", "Player4", 0, 2, 0, DURING);
        Leagues.Row first = current(DURING).groups().getFirst().rows().getFirst();
        assertEquals(List.of("Player0", 3, 1, 0, 0), List.of(first.name(), first.points(), first.wins(), first.draws(), first.losses()), "another ranked match between the two is not in the league");
        leagues.begins("Player3", "Player4", true);
        leagues.played("Player3", "Player4", null, 1, 1, 1, DURING);
        assertEquals(1, current(DURING).groups().getFirst().rows().stream().filter(row -> row.name().equals("Player4")).findFirst().orElseThrow().draws());

        leagues = leagues("2027-02");
        playAll(DURING);
        Leagues.Current cup = current(DURING);
        assertEquals(Stage.CUP, cup.stage(), "nobody has to wait when all matches are over");
        assertEquals(1, cup.rounds().size() - 1);
        assertEquals(Set.of("Player0", "Player1"), new HashSet<>(cup.rounds().getFirst().matches().stream().map(Leagues.Match::one).toList()));
        assertEquals(List.of(), cup.rounds().getLast().matches());
        assertEquals(FEBRUARY.end(), cup.rounds().getLast().ends());
        assertEquals("Player2", cup.rounds().getFirst().matches().stream().filter(match -> match.one().equals("Player0")).findFirst().orElseThrow().two(), "the second one in another group");

        String opponent = cup.yours().getFirst().opponent();
        leagues.begins("Player0", opponent, true);
        assertTrue(current(DURING).yours().getFirst().playing());
        leagues.played("Player0", opponent, null, 1, 1, 1, DURING);
        assertFalse(current(DURING).yours().getFirst().playing(), "a draw is played again in the cup");
        playAll(DURING);
        assertEquals("Player1", current(DURING).yours().getFirst().opponent());
        playAll(DURING);
        Leagues.View over = view("Player5", DURING);
        assertEquals(Stage.OVER, over.current().stage());
        assertEquals("Player0", over.current().winner());
        assertEquals(List.of(new Leagues.Champion("2027-02", "Player0")), over.champions());
        assertEquals(List.of(), over.current().yours());
    }

    @Test
    void theLeagueGoesOnWithoutThoseWhoDoNotPlay() {
        players(8);
        // 0 3 4 7 and 1 2 5 6, but only three of them play.
        play("Player0", "Player3", DURING);
        play("Player3", "Player4", DURING);
        play("Player1", "Player2", DURING);
        leagues.begins("Player5", "Player6", true);
        assertEquals(Stage.GROUPS, current(FEBRUARY.groupsEnd()).stage(), "a match goes on");
        assertFalse(leagues.canPlay("Player0", "Player7", FEBRUARY.groupsEnd()), "but no new one begins");
        leagues.played("Player5", "Player6", "Player6", 0, 2, 0, FEBRUARY.groupsEnd().plusSeconds(60));
        Leagues.Current cup = current(FEBRUARY.groupsEnd().plusSeconds(60));
        assertEquals(Stage.CUP, cup.stage());
        assertEquals(List.of(), cup.yours().stream().filter(Leagues.Yours::playing).toList());
        Set<String> inCup = new HashSet<>();
        cup.rounds().getFirst().matches().forEach(match -> inCup.addAll(List.of(match.one(), match.two())));
        assertEquals(Set.of("Player0", "Player3", "Player1", "Player6"), inCup);

        // Nobody plays in the cup either, so the best places go on, and the cup still ends.
        Leagues.Current end = current(FEBRUARY.end());
        assertEquals(Stage.OVER, end.stage());
        assertEquals(end.rounds().getFirst().matches().getFirst().one(), end.winner());
        assertTrue(end.rounds().getLast().matches().getFirst().unplayed());
    }

    @Test
    void aMatchThatIsNeverFinishedStopsNobody() {
        players(4);
        play("Player0", "Player1", DURING);
        leagues.canPlay("Player2", "Player3", DURING);
        leagues.begins("Player2", "Player3", true);
        assertEquals(Stage.GROUPS, current(FEBRUARY.groupsEnd().plus(Duration.ofHours(5))).stage());
        assertEquals(Stage.CUP, current(FEBRUARY.groupsEnd().plus(Duration.ofHours(6))).stage());
        leagues.played("Player2", "Player3", "Player2", 2, 0, 0, FEBRUARY.groupsEnd().plus(Duration.ofHours(7)));
        assertEquals(0, current(FEBRUARY.groupsEnd().plus(Duration.ofHours(8))).groups().getFirst().rows().stream().filter(row -> row.name().equals("Player2")).findFirst().orElseThrow().points());
    }

    @Test
    void whoeverDeletesTheAccountIsForgottenAndTheOthersKeepTheirPoints() {
        players(5);
        play("Player0", "Player1", DURING);
        play("Player2", "Player1", DURING);
        accounts.delete("Player1");
        made.remove("Player1");
        Leagues.Current current = current(DURING);
        assertFalse(current.toString().contains("Player1"));
        assertFalse(current.toString().contains("#"));
        assertEquals(5, current.groups().getFirst().rows().size());
        assertEquals(3, current.groups().getFirst().rows().getFirst().points());
        assertEquals(3, current.yours().size());
        playAll(DURING);
        assertEquals(Stage.CUP, current(DURING).stage(), "nobody waits for somebody who is gone");
        accounts.delete("Player0");
        made.remove("Player0");
        assertEquals("Player2", view("Player2", DURING).current().winner());
    }

    @Test
    void theDeckIsLockedWhenTheLeagueBegins() {
        players(4);
        assertEquals("Choose the deck you want to play with in the league", refusal(() -> leagues.signUp("Player4", "", null, JANUARY)));
        assertTrue(refusal(() -> leagues.signUp("Player4", "", new Leagues.Registered("Too small", Map.of("Mountain", 59), null), JANUARY)).contains("60"));
        assertTrue(refusal(() -> leagues.signUp("Player4", "", new Leagues.Registered("Two", Map.of("Mountain", 58, "Ancestral Recall", 2), null), JANUARY)).contains("Ancestral Recall"));
        assertTrue(refusal(() -> leagues.signUp("Player4", "", new Leagues.Registered(" ", Map.of("Mountain", 60), null), JANUARY)).contains("name"));
        assertFalse(view("Player4", JANUARY).next().signedUp());

        leagues.changeDeck("Player0", "2027-02", deck(20), JANUARY);
        leagues.changeDeck("Player0", "2027-02", deck(21), FEBRUARY.start().minusSeconds(1));
        assertEquals(deck(21), view("Player0", JANUARY).next().deck());
        assertEquals("The league has begun, so your deck can no longer be changed", refusal(() -> leagues.changeDeck("Player0", "2027-02", deck(22), FEBRUARY.start())));
        assertEquals(deck(21), current(DURING).deck());
        assertEquals(deck(21).main(), leagues.deck("Player0", "Player1").main());
        assertNull(view("Player0", DURING).next().deck());

        // The next league has its own deck, and this one stays as it was, also in the cup.
        leagues.signUp("Player0", "", deck(23), DURING);
        leagues.changeDeck("Player0", "2027-03", deck(24), DURING);
        playAll(DURING);
        assertEquals(Stage.CUP, current(DURING).stage());
        assertEquals(deck(21).main(), leagues.deck("Player0", current(DURING).yours().getFirst().opponent()).main());
        assertEquals(deck(24), view("Player0", DURING).next().deck());

        // Nobody else gets it.
        assertFalse(json.writeValueAsString(view("Player1", DURING)).contains("Deck 2"));
        assertNull(view("Stranger", DURING).current().deck());
        leagues.withdraw("Player0", DURING);
        assertNull(view("Player0", DURING).next().deck());
        assertEquals(deck(21), current(DURING).deck());
    }

    @Test
    void theDeckFollowsToTheNextLeagueWhenThereAreTooFew() {
        players(3);
        assertEquals(new Leagues.Next("2027-03", FEBRUARY.next().start(), true, List.of("Player0", "Player1", "Player2"), 4, deck(2)), view("Player2", DURING).next());
        leagues.changeDeck("Player2", "2027-03", deck(5), DURING);
        assertEquals(deck(5), view("Player2", DURING).next().deck());
        accounts.delete("Player2");
        made.remove("Player2");
        assertEquals(0, database.sql("SELECT COUNT(*) FROM league_deck WHERE owner_key = 'player2'").query(Integer.class).single());
    }

    @Test
    void somebodyWithoutADeckCanStillChooseOneOnce() {
        players(4);
        database.sql("DELETE FROM league_deck WHERE owner_key = 'player1'").update();
        current(DURING);
        leagues.signUp("Player1", "", deck(9), DURING);
        assertNull(view("Player1", DURING).current().deck());
        assertEquals("Player1 has to choose a deck on the league page first", refusal(() -> leagues.deck("Player1", "Player0")));
        leagues.changeDeck("Player1", "2027-02", deck(1), DURING);
        assertEquals(deck(1), view("Player1", DURING).current().deck());
        assertEquals(deck(9), view("Player1", DURING).next().deck(), "the next league has its own");
        assertEquals("You have not signed up for this league", refusal(() -> leagues.changeDeck("Player1", "2027-05", deck(1), DURING)));
        assertTrue(refusal(() -> leagues.changeDeck("Player1", "2027-02", deck(2), DURING)).contains("has begun"));
    }

    private Leagues.Yours yours(String player, String opponent, Instant when) { return view(player, when).current().yours().stream().filter(yours -> yours.opponent().equals(opponent)).findFirst().orElseThrow(); }

    @Test
    void twoPlayersAgreeOnATime() {
        players(8);
        Instant evening = DURING.plus(Duration.ofDays(1)), later = evening.plus(Duration.ofHours(2));
        current(DURING);
        assertNull(yours("Player0", "Player3", DURING).time());
        leagues.suggest("Player0", "player3", evening.plusSeconds(20), DURING);
        assertEquals(List.of(evening, true, false), List.of(yours("Player0", "Player3", DURING).time(), yours("Player0", "Player3", DURING).suggestedByYou(), yours("Player0", "Player3", DURING).agreed()));
        assertFalse(yours("Player3", "Player0", DURING).suggestedByYou());
        leagues.suggest("Player0", "Player3", evening, DURING);
        assertFalse(yours("Player3", "Player0", DURING).agreed(), "nobody says yes to themselves");
        leagues.suggest("Player3", "Player0", later, DURING);
        assertEquals(later, yours("Player0", "Player3", DURING).time());
        leagues.suggest("Player0", "Player3", later, DURING);
        assertTrue(yours("Player3", "Player0", DURING).agreed());
        assertFalse(yours("Player0", "Player3", DURING).suggestedByYou());

        assertEquals("You have no match to play against Player1 in the league now", refusal(() -> leagues.suggest("Player0", "Player1", evening, DURING)));
        assertEquals("Choose a time that has not been", refusal(() -> leagues.suggest("Player0", "Player4", DURING, DURING)));
        assertEquals("The match must be played before the deadline", refusal(() -> leagues.suggest("Player0", "Player4", FEBRUARY.groupsEnd(), DURING)));
    }

    @Test
    void whoeverNeverAnswersLosesTheMatch() {
        players(4);
        current(DURING);
        Instant evening = FEBRUARY.groupsEnd().minusSeconds(3600), inTime = FEBRUARY.groupsEnd().minus(Duration.ofDays(3)), late = inTime.plusSeconds(1);
        leagues.suggest("Player3", "Player0", evening, inTime);
        leagues.suggest("Player2", "Player0", evening, late);
        leagues.suggest("Player3", "Player1", evening, DURING);
        leagues.suggest("Player1", "Player3", evening, late);
        Leagues.Current cup = current(FEBRUARY.groupsEnd());
        List<Leagues.Match> over = cup.groups().getFirst().matches().stream().filter(Leagues.Match::over).toList();
        assertEquals(1, over.size());
        assertEquals("Player3", over.getFirst().winner());
        assertTrue(over.getFirst().unplayed());
        assertEquals(List.of("Player3", 3), List.of(cup.groups().getFirst().rows().getFirst().name(), cup.groups().getFirst().rows().getFirst().points()));
        assertEquals(1938 - 38, ratings.of("Player0", Rating.Kind.RANKED).rating(), "nobody's rating changes without a match");

        // The same in the cup, where the best place only decides when both are silent.
        String one = cup.rounds().getFirst().matches().getFirst().one(), two = cup.rounds().getFirst().matches().getFirst().two();
        Instant ends = cup.rounds().getFirst().ends();
        leagues.suggest(two, one, ends.minusSeconds(60), ends.minus(Duration.ofDays(1)));
        assertEquals(two, current(ends).winner());
    }

    /* ---- In the lobby ---- */

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Map<String, JsonNode>> latest = new HashMap<>();
    private Instant now = DURING;
    private GameCommandDispatcher dispatcher;

    private void push(String player, ServerMessage message) { latest.computeIfAbsent(player, any -> new HashMap<>()).put(message.type(), json.readTree(json.writeValueAsString(message))); }

    private Optional<ServerMessage> send(String player, String type, Object payload) {
        UUID game = Optional.ofNullable(latest.get(player).get("GAME_UPDATE")).map(update -> UUID.fromString(update.get("gameId").asString())).orElse(null);
        return dispatcher.dispatch(player, new ClientCommand(type, UUID.randomUUID(), game, null, payload == null ? null : json.valueToTree(payload)), this::push);
    }

    private void accepted(String player, String type, Object payload) { assertEquals(Optional.empty(), send(player, type, payload)); }

    @Test
    void aMatchInTheLeagueIsPlayedLikeAChallengeAndCountsForTheRank() {
        players(8);
        GameLobby lobby = new GameLobby(CATALOG, new GameStore() {
            @Override public void save(UUID gameId, byte[] game) { }
            @Override public void delete(UUID gameId) { }
            @Override public Map<UUID, byte[]> load() { return Map.of(); }
        }, new MemoryProfiles(), () -> now, new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10)),
                Draft.Settings.STANDARD, TrainingGames.NONE, ratings);
        lobby.leagues(leagues);
        dispatcher = new GameCommandDispatcher(lobby, json);
        made.forEach(player -> dispatcher.connectionChanged(player, () -> true, this::push));
        Map<String, Object> challenge = Map.of("player", "Player3");

        assertTrue(send("Player0", "CHALLENGE_IN_LEAGUE", Map.of("player", "Player1")).orElseThrow().toString().contains("You have no match to play against Player1 in the league now"));
        accepted("Player0", "CHALLENGE_IN_LEAGUE", challenge);
        JsonNode incoming = latest.get("Player3").get("LOBBY").get("payload").get("incoming").get(0);
        assertEquals(List.of("LEAGUE", 3, "SWEDISH"), List.of(incoming.get("format").asString(), incoming.get("bestOf").asInt(), incoming.get("ruleset").asString()));
        accepted("Player3", "ACCEPT_CHALLENGE", Map.of("player", "Player0"));
        assertEquals(List.of("Player3"), current(now).yours().stream().filter(Leagues.Yours::playing).map(Leagues.Yours::opponent).toList());
        assertTrue(send("Player0", "CHOOSE_DECK", Map.of("deck", Map.of("Mountain", 60))).orElseThrow().toString().contains("You have not agreed to play with anyone"));
        accepted("Player3", "CONCEDE", null);
        assertEquals(0, current(now).groups().getFirst().rows().getFirst().points(), "one game is not the match");
        for (int second = 0; second < 2 * 200 && !lobby.roomOf("Player0").orElseThrow().isOver(); second += 200) {
            now = now.plusSeconds(200);
            dispatcher.tellNews(this::push);
        }
        if (!lobby.roomOf("Player0").orElseThrow().isOver()) accepted("Player3", "CONCEDE", null);
        now = now.plusSeconds(1);
        dispatcher.tellNews(this::push);
        Leagues.Row first = current(now).groups().getFirst().rows().getFirst();
        assertEquals("Player0", first.name());
        assertEquals(3, first.points());
        assertEquals(21, ratings.of("Player0", Rating.Kind.RANKED).wins());

        // The time runs out before the opponent answers.
        accepted("Player0", "CHALLENGE_IN_LEAGUE", Map.of("player", "Player4"));
        database.sql("UPDATE league_match SET winner = 1 WHERE one_key = 'player0' AND two_key = 'player4'").update();
        assertTrue(send("Player4", "ACCEPT_CHALLENGE", Map.of("player", "Player0")).orElseThrow().toString().contains("in the league now"));
        assertFalse(lobby.isChoosingDeck("Player4"));

        // When both ask, it starts at once.
        accepted("Player0", "CHALLENGE_IN_LEAGUE", Map.of("player", "Player7"));
        accepted("Player7", "CHALLENGE_IN_LEAGUE", Map.of("player", "Player0"));
        assertFalse(lobby.roomOf("Player7").orElseThrow().isOver());
        assertEquals(List.of("Player7"), current(now).yours().stream().filter(Leagues.Yours::playing).map(Leagues.Yours::opponent).toList());
    }
}
