package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.draft.Draft;
import org.osswe.mtg.network.Rating.Kind;
import org.osswe.mtg.network.Rating.Rank;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Ratings, and players who look for anybody to play with. The players know nothing but the JSON messages. */
class RatingTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final Map<String, Object> RED = Map.of("deck", Map.of("Mountain", 60));
    private static final List<String> PLAYERS = List.of("anna", "Bo", "cilla");

    private final Map<UUID, byte[]> saved = new HashMap<>();
    private final GameStore store = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { saved.put(gameId, game); }
        @Override public void delete(UUID gameId) { saved.remove(gameId); }
        @Override public Map<UUID, byte[]> load() { return Map.copyOf(saved); }
    };
    private final JsonMapper json = JsonMapper.builder().build();
    private Instant now = Instant.EPOCH;
    private final Ratings ratings = Ratings.inMemory();
    private GameLobby lobby;
    private GameCommandDispatcher dispatcher;
    private final Map<String, Map<String, JsonNode>> latest = new HashMap<>();

    @BeforeEach
    void startServer() {
        GameClock.Limits limits = new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10));
        latest.clear();
        lobby = new GameLobby(CATALOG, store, new MemoryProfiles(), () -> now, limits, Draft.Settings.STANDARD, TrainingGames.NONE, ratings);
        dispatcher = new GameCommandDispatcher(lobby, json);
        for (String player : PLAYERS) connect(player, true);
    }

    private void connect(String player, boolean connected) { dispatcher.connectionChanged(player, () -> connected, this::push); }

    private void push(String player, ServerMessage message) {
        latest.computeIfAbsent(player, any -> new HashMap<>()).put(message.type(), json.readTree(json.writeValueAsString(message)));
    }

    private Optional<ServerMessage> send(String player, String type, Object payload) {
        UUID game = Optional.ofNullable(latest.get(player).get("GAME_UPDATE")).map(update -> UUID.fromString(update.get("gameId").asString())).orElse(null);
        return dispatcher.dispatch(player, new ClientCommand(type, UUID.randomUUID(), game, null, payload == null ? null : json.valueToTree(payload)), this::push);
    }

    private void accepted(String player, String type, Object payload) { assertEquals(Optional.empty(), send(player, type, payload)); }

    private JsonNode view(String player) { return latest.get(player).get("LOBBY").get("payload"); }

    private JsonNode rating(String player, String kind) { return view(player).get("ratings").get(kind); }

    private boolean isPlaying(String player) { return lobby.roomOf(player).map(room -> !room.isOver()).orElse(false); }

    private static Map<String, Object> search(String kind) {
        Map<String, Object> search = new HashMap<>(RED);
        search.put("kind", kind);
        return search;
    }

    private void look(String player, String kind) { accepted(player, "FIND_MATCH", search(kind)); }

    private void later(int seconds) {
        now = now.plusSeconds(seconds);
        dispatcher.tellNews(this::push);
    }

    private void rate(String player, Kind kind, int rating, int matches) { ratings.save(kind, player, new Rating(rating, matches, 0, 0), "nobody", Rating.NEW); }

    private void playOneGame(String winner, String loser) {
        accepted(winner, "CHALLENGE", Map.of("player", loser));
        accepted(loser, "ACCEPT_CHALLENGE", Map.of("player", winner));
        accepted(winner, "CHOOSE_DECK", RED);
        accepted(loser, "CHOOSE_DECK", RED);
        accepted(loser, "CONCEDE", null);
    }

    @Test
    void theRatingFollowsElo() {
        Rating even = Rating.NEW.after(1, Rating.NEW);
        assertEquals(new Rating(1520, 1, 0, 0), even);
        assertEquals(new Rating(1480, 0, 1, 0), Rating.NEW.after(0, Rating.NEW));
        assertEquals(new Rating(1500, 0, 0, 1), Rating.NEW.after(0.5, Rating.NEW));
        Rating settled = new Rating(1600, 10, 0, 0), stronger = new Rating(2000, 10, 0, 0);
        assertEquals(1612, settled.after(1, settled).rating(), "It moves more slowly after ten matches");
        assertEquals(1622, settled.after(1, stronger).rating(), "The better the opponent, the more a win is worth");
        assertEquals(2002, stronger.after(1, settled).rating());
        assertEquals(0, new Rating(3, 0, 10, 0).after(0, new Rating(3, 0, 10, 0)).rating());
    }

    @Test
    void theExplanationUsesTheNumbersOfTheRatings() {
        RatingController.Rules rules = new RatingController().rules();
        assertEquals(List.of(1500, 10, 40, 24, 9), List.of(rules.start(), rules.placement(), rules.fast(), rules.normal(), rules.moxen()));
        assertEquals(new RatingController.Example(200, 24, 18, -6), rules.examples().getFirst());
        assertEquals(new RatingController.Example(100, 36, 15, -9), rules.examples().get(1));
        assertEquals(new RatingController.Example(0, 50, 12, -12), rules.examples().get(2));
        for (RatingController.Step step : rules.ranks()) assertEquals(step.rank(), new Rating(step.from(), 5, 5, 0).rank(step.rank() == Rank.THE_NINE_MOXEN));
    }

    @Test
    void thePlayersSeeWhatTheMatchIsWorthUntilItIsOver() {
        rate("Bo", Kind.CASUAL, 1600, 10);
        startServer();
        assertTrue(view("anna").get("stake").isNull());
        look("anna", "CASUAL");
        look("Bo", "CASUAL");
        JsonNode anna = view("anna").get("stake"), bo = view("Bo").get("stake");
        assertEquals("CASUAL", anna.get("kind").asString());
        assertEquals(List.of(26, 6, -14), List.of(anna.get("win").asInt(), anna.get("draw").asInt(), anna.get("loss").asInt()), "Anna plays placement matches");
        assertEquals(List.of(9, -3, -15), List.of(bo.get("win").asInt(), bo.get("draw").asInt(), bo.get("loss").asInt()));
        accepted("Bo", "CONCEDE", null);
        assertTrue(view("anna").get("stake").isNull());
        assertEquals(26, view("anna").get("result").get("change").asInt());
        assertEquals(-15, view("Bo").get("result").get("change").asInt());
    }

    @Test
    void theRanksBeginAfterTenMatches() {
        assertNull(new Rating(1900, 9, 0, 0).rank(true));
        assertEquals(List.of(Rank.BRONZE_APPRENTICE, Rank.SILVER_DUELIST, Rank.SILVER_DUELIST, Rank.GOLD_VETERAN, Rank.SAPPHIRE_ARCHMAGE, Rank.RUBY_LEGEND),
                List.of(1449, 1450, 1549, 1550, 1650, 1750).stream().map(rating -> new Rating(rating, 5, 5, 0).rank(false)).toList());
        assertEquals(Rank.THE_NINE_MOXEN, new Rating(1750, 5, 5, 0).rank(true));
    }

    @Test
    void onlyTheNineBestHaveTheNineMoxen() {
        for (int player = 0; player < 12; player++) rate("player" + player, Kind.RANKED, 1745 + 5 * player, 10);
        rate("newcomer", Kind.RANKED, 2000, 9);
        rate("casual", Kind.CASUAL, 2000, 20);
        assertEquals(List.of("player11", "player10", "player9", "player8", "player7", "player6", "player5", "player4", "player3"), ratings.best());
    }

    @Test
    void aGameBetweenTwoPlayersCountsOnce() {
        playOneGame("anna", "Bo");
        assertEquals(1520, rating("anna", "casual").get("rating").asInt());
        assertEquals(1480, rating("Bo", "casual").get("rating").asInt());
        assertEquals(1500, rating("anna", "ranked").get("rating").asInt());
        assertEquals(9, rating("anna", "casual").get("placement").asInt());
        JsonNode result = view("Bo").get("result");
        assertEquals(-20, result.get("change").asInt());
        assertEquals(latest.get("Bo").get("GAME_UPDATE").get("gameId"), result.get("gameId"));
        later(60);
        assertEquals(1520, rating("anna", "casual").get("rating").asInt());
        startServer();
        assertEquals(1520, rating("anna", "casual").get("rating").asInt());
        look("anna", "CASUAL");
        look("cilla", "CASUAL");
        assertTrue(view("anna").get("result").isNull(), "It belongs to the match before");
    }

    @Test
    void nobodySeesTheNumbersOfOthers() {
        rate("Bo", Kind.RANKED, 1660, 10);
        startServer();
        JsonNode bo = view("anna").get("players").get(0);
        assertEquals("SAPPHIRE_ARCHMAGE", bo.get("rank").asString());
        assertFalse(view("anna").toString().contains("1660"));
    }

    @Test
    void rankedIsBestOfThreeAndCountsAsOneMatch() {
        look("anna", "RANKED");
        assertEquals("RANKED", view("anna").get("search").get("kind").asString());
        assertEquals(3, view("anna").get("search").get("bestOf").asInt());
        assertEquals(1, view("Bo").get("looking").get("ranked").asInt());
        assertEquals(0, view("anna").get("looking").get("ranked").asInt());
        look("cilla", "CASUAL");
        assertFalse(isPlaying("anna"), "They do not look for the same");
        look("Bo", "RANKED");
        assertTrue(isPlaying("anna") && isPlaying("Bo"));
        assertTrue(view("anna").get("search").isNull());
        accepted("Bo", "CONCEDE", null);
        assertEquals(1500, rating("anna", "ranked").get("rating").asInt(), "The match goes on");
        startServer();
        later(200);
        assertTrue(isPlaying("anna"));
        accepted("anna", "SYNC", null, true);
        accepted("Bo", "SYNC", null, true);
        accepted("Bo", "CONCEDE", null);
        assertEquals(1520, rating("anna", "ranked").get("rating").asInt());
        assertEquals(1480, rating("Bo", "ranked").get("rating").asInt());
        assertEquals(1, rating("Bo", "ranked").get("losses").asInt());
        assertEquals(1500, rating("anna", "casual").get("rating").asInt());
    }

    /** The answer to SYNC is not empty, and it has the id of the game. */
    private void accepted(String player, String type, Object payload, boolean snapshot) {
        ServerMessage answer = send(player, type, payload).orElseThrow();
        assertEquals("GAME_SNAPSHOT", answer.type());
        latest.get(player).put("GAME_UPDATE", json.valueToTree(answer));
    }

    @Test
    void onlyRankedMatchesCountInTheSeason() {
        var source = new org.springframework.jdbc.datasource.SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(new org.springframework.core.io.ClassPathResource("schema.sql")).execute(source);
        Seasons seasons = new Seasons(org.springframework.jdbc.core.simple.JdbcClient.create(source), new Season(1, Instant.EPOCH, Instant.EPOCH.plus(Duration.ofDays(90)), 100));
        lobby.seasons(seasons);
        playOneGame("anna", "Bo");
        assertEquals(0, seasons.view("anna", now).orElseThrow().you().matches());
        look("anna", "RANKED");
        look("Bo", "RANKED");
        accepted("anna", "CONCEDE", null);
        assertEquals(0, seasons.view("anna", now).orElseThrow().you().matches(), "The match goes on");
        accepted("anna", "LEAVE_MATCH", null);
        assertEquals(new Seasons.You(1, 1), seasons.view("anna", now).orElseThrow().you());
        assertEquals(new Seasons.You(1, 1), seasons.view("Bo", now).orElseThrow().you());
        assertEquals(List.of(), json.convertValue(view("cilla").get("champions"), List.class).stream().filter(Objects::nonNull).toList());
        source.destroy();
    }

    @Test
    void leavingARankedMatchLosesIt() {
        look("anna", "RANKED");
        look("Bo", "RANKED");
        accepted("anna", "CONCEDE", null);
        accepted("anna", "LEAVE_MATCH", null);
        assertEquals(1480, rating("anna", "ranked").get("rating").asInt());
        assertEquals(1520, rating("Bo", "ranked").get("rating").asInt());
    }

    @Test
    void rankedCannotBePlayedByOtherRules() {
        for (Map<String, Object> other : List.<Map<String, Object>>of(Map.of("bestOf", 1), Map.of("ruleset", "ATLANTIC"))) {
            Map<String, Object> search = search("RANKED");
            search.putAll(other);
            assertEquals("INVALID_PAYLOAD", send("anna", "FIND_MATCH", search).orElseThrow().code());
        }
        assertTrue(view("anna").get("search").isNull());
    }

    @Test
    void somebodyMuchBetterIsOnlyFoundAfterAWhile() {
        rate("Bo", Kind.CASUAL, 1701, 10);
        startServer();
        look("anna", "CASUAL");
        look("Bo", "CASUAL");
        assertFalse(isPlaying("anna"));
        later(29);
        assertFalse(isPlaying("anna"));
        look("cilla", "CASUAL");
        assertTrue(isPlaying("cilla") && isPlaying("anna"), "Cilla is as good as Anna");
        accepted("anna", "CONCEDE", null);
        look("anna", "CASUAL");
        later(1);
        assertTrue(isPlaying("Bo") && isPlaying("anna"), "Bo has waited for 30 seconds");
    }

    @Test
    void theSearchEndsWhenThePlayerDoesSomethingElse() {
        look("anna", "CASUAL");
        accepted("anna", "STOP_SEARCH", null);
        look("Bo", "CASUAL");
        assertFalse(isPlaying("Bo"));
        connect("Bo", false);
        connect("Bo", true);
        look("anna", "CASUAL");
        assertFalse(isPlaying("anna"), "Bo has been away");
        accepted("cilla", "CHALLENGE", Map.of("player", "anna"));
        accepted("anna", "ACCEPT_CHALLENGE", Map.of("player", "cilla"));
        look("Bo", "CASUAL");
        assertFalse(isPlaying("Bo"));
        assertEquals("ILLEGAL_ACTION", send("anna", "FIND_MATCH", search("CASUAL")).orElseThrow().code());
    }

    @Test
    void gamesAgainstRobotsAndDraftsDoNotCount() {
        String robot = Robots.NAME + "1";
        lobby.addRobot(robot);
        connect(robot, true);
        latest.computeIfAbsent(robot, any -> new HashMap<>());
        playOneGame("anna", robot);
        assertFalse(isPlaying("anna"));
        assertEquals(1500, rating("anna", "casual").get("rating").asInt());
        assertEquals(10, rating("anna", "casual").get("placement").asInt());
        assertTrue(view("anna").get("result").isNull());
    }

    @Test
    void aNewRankIsTold() {
        rate("anna", Kind.RANKED, 1540, 9);
        startServer();
        look("anna", "RANKED");
        look("Bo", "RANKED");
        accepted("Bo", "CONCEDE", null);
        accepted("Bo", "LEAVE_MATCH", null);
        JsonNode result = view("anna").get("result");
        assertEquals("GOLD_VETERAN", result.get("rank").asString());
        assertTrue(result.get("newRank").asBoolean());
        assertEquals("GOLD_VETERAN", view("anna").get("you").get("rank").asString());
        assertTrue(view("Bo").get("result").get("rank").isNull());
    }
}
