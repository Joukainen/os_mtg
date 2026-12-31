package org.osswe.mtg.network;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.engine.LibraryShuffler;
import org.osswe.mtg.game.PlayerId;
import org.osswe.mtg.game.PlayerState;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** Shuffles that the players can check. The clients here know nothing but the messages, and do what docs/PROTOCOL.md says. */
class FairShuffleTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final Map<String, Integer> RED = Map.of("Mountain", 50, "Lightning Bolt", 4, "Shatter", 3, "Hill Giant", 3), GREEN = Map.of("Forest", 53, "Grizzly Bears", 4, "Crumble", 3);
    private static final String ONE = "1".repeat(64), TWO = "2".repeat(64), THREE = "3".repeat(64);

    private final Map<UUID, byte[]> saved = new HashMap<>();
    private final GameStore store = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { saved.put(gameId, game); }
        @Override public void delete(UUID gameId) { saved.remove(gameId); }
        @Override public Map<UUID, byte[]> load() { return Map.copyOf(saved); }
    };
    private final JsonMapper json = JsonMapper.builder().build();
    private Instant now = Instant.EPOCH;
    private GameCommandDispatcher dispatcher;
    private final Map<String, JsonNode> views = new HashMap<>(), asked = new HashMap<>();
    private final StringBuilder sent = new StringBuilder();

    @BeforeEach
    void startServer() {
        views.clear();
        asked.clear();
        GameClock.Limits limits = new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10));
        dispatcher = new GameCommandDispatcher(new GameLobby(CATALOG, store, new MemoryProfiles(), () -> now, limits), json);
        for (String player : List.of("anna", "Bo")) dispatcher.connectionChanged(player, () -> true, this::push);
    }

    private void push(String player, ServerMessage message) {
        JsonNode read = json.readTree(json.writeValueAsString(message));
        sent.append(read);
        if (message.type().equals("ADD_NUMBER")) asked.put(player, read);
        if (message.type().startsWith("GAME_") && read.get("payload").has("view")) views.put(player, read.get("payload").get("view"));
    }

    private JsonNode send(String player, String type, String gameId, Object payload) {
        Long revision = type.equals("DECIDE") ? views.get(player).get("revision").asLong() : null;
        return dispatcher.dispatch(player, new ClientCommand(type, UUID.randomUUID(), gameId == null ? null : UUID.fromString(gameId), revision, payload == null ? null : json.valueToTree(payload)), this::push)
                .map(answer -> json.<JsonNode>valueToTree(answer)).orElse(null);
    }

    private void agree(int bestOf, String... adding) {
        for (String player : adding) assertNull(send(player, "ADDS_NUMBERS", null, null));
        assertNull(send("anna", "CHALLENGE", null, Map.of("player", "Bo", "bestOf", bestOf)));
        assertNull(send("Bo", "ACCEPT_CHALLENGE", null, Map.of("player", "anna")));
        assertNull(send("anna", "CHOOSE_DECK", null, Map.of("deck", RED, "sideboard", Map.of())));
        assertNull(send("Bo", "CHOOSE_DECK", null, Map.of("deck", GREEN, "sideboard", Map.of())));
    }

    private String step(String player) { return asked.get(player).get("payload").get("step").asString(); }

    private String askedGame() { return asked.values().iterator().next().get("gameId").asString(); }

    private JsonNode lock(String player, String number) {
        return send(player, "LOCK_NUMBER", askedGame(), Map.of("lock", FairShuffle.sha256("ost-number:" + askedGame() + ":" + player + ":" + number)));
    }

    private JsonNode show(String player, String number) { return send(player, "SHOW_NUMBER", askedGame(), Map.of("number", number)); }

    private void bothAdd() {
        assertNull(lock("anna", ONE));
        assertNull(lock("Bo", TWO));
        assertNull(show("Bo", TWO));
        assertNull(show("anna", ONE));
        playFirst();
    }

    private String chooser() { return views.get("anna").get("decision").isNull() ? "Bo" : "anna"; }

    /** Whoever has won the dice begins, if there were dice. */
    private void playFirst() {
        if (views.get(chooser()).get("decision").get("kind").asString().equals("PLAY_OR_DRAW")) assertNull(send(chooser(), "DECIDE", views.get("anna").get("gameId").asString(), Map.of("action", "PLAY_FIRST")));
    }

    private List<String> hand(String player) { return views.get(player).get("hand").valueStream().map(card -> card.get("name").asString()).sorted().toList(); }

    /** What the hand must be, from the proof alone. */
    private static List<String> dealt(JsonNode proof, int game, int player, int pile) {
        JsonNode played = proof.get("games").get(game);
        List<JsonNode> own = played.get("piles").valueStream().filter(each -> each.get("player").asInt() == player).toList();
        return order(proof.get("secret").asString(), played, player, pile, own.get(pile).get("cards")).subList(0, 7).stream().sorted().toList();
    }

    private static List<String> order(String secret, JsonNode game, int player, int number, JsonNode cards) {
        FairShuffle.Game played = new FairShuffle.Game(UUID.fromString(game.get("gameId").asString()), textsOf(game.get("locks")), textsOf(game.get("numbers")), List.of(), List.of());
        Map<Integer, String> names = new HashMap<>();
        cards.properties().forEach(card -> { for (int copy = 0; copy < card.getValue().asInt(); copy++) names.put(names.size(), card.getKey()); });
        return new FairShuffle(new FairShuffle.Saved(secret, List.of("one", "two"), List.of(played))).order(player, number, names, Comparator.naturalOrder()).stream().map(names::get).toList();
    }

    private static List<String> textsOf(JsonNode values) { return new ArrayList<>(values.valueStream().map(value -> value.isNull() ? null : value.asString()).toList()); }

    /** The answers come from a program in another language that was written from the description in docs/PROTOCOL.md. */
    @Test
    void theOrderIsWhatTheDescriptionSays() {
        UUID game = new UUID(0, 1);
        FairShuffle shuffle = new FairShuffle(new FairShuffle.Saved("11".repeat(32), List.of("anna", "Bo"), List.of(new FairShuffle.Game(game, Arrays.asList("", null), Arrays.asList("22".repeat(32), null), List.of(), List.of()))));
        assertEquals("790b796c15363cde4ba69a45c4e8b3e7e965efef6f7255575b72172e37844a06", shuffle.lock());
        assertEquals("dd00ed01f57a9a34e89b5ce53e3b26a99120e2ef43399f4c75464fbf7e0b87e0", FairShuffle.numberLock(game, "anna", "22".repeat(32)));
        Map<Integer, String> names = new HashMap<>();
        Map.of("Mountain", 3, "Lightning Bolt", 4, "Ball Lightning", 2, "Mishra's Factory", 1).forEach((name, copies) -> { for (int copy = 0; copy < copies; copy++) names.put(names.size(), name); });
        assertEquals(List.of("Lightning Bolt", "Mountain", "Lightning Bolt", "Lightning Bolt", "Mountain", "Mishra's Factory", "Ball Lightning", "Mountain", "Lightning Bolt", "Ball Lightning"),
                shuffle.order(0, 0, names, Comparator.naturalOrder()).stream().map(names::get).toList());
        assertEquals(List.of("Lightning Bolt", "Mountain", "Mountain", "Lightning Bolt", "Ball Lightning", "Mishra's Factory", "Mountain", "Lightning Bolt", "Lightning Bolt", "Ball Lightning"),
                shuffle.order(1, 2, names, Comparator.naturalOrder()).stream().map(names::get).toList());
    }

    /** These answers come from another language too. */
    @Test
    void theDiceAreWhatTheDescriptionSays() {
        Map<Integer, List<List<Integer>>> known = Map.of(1, List.of(List.of(2, 2, 6, 1)), 16, List.of(List.of(3, 6, 5, 4), List.of(2, 1, 6, 1)));
        known.forEach((game, dice) -> {
            FairShuffle shuffle = new FairShuffle(new FairShuffle.Saved("11".repeat(32), List.of("anna", "Bo"),
                    List.of(new FairShuffle.Game(new UUID(0, game), Arrays.asList("", null), Arrays.asList("22".repeat(32), null), List.of(), List.of()))));
            shuffle.throwDice();
            assertEquals(dice, shuffle.dice());
        });
    }

    @Test
    void everyCardIsEquallyOftenInEveryPlace() {
        FairShuffle shuffle = new FairShuffle(new SecureRandom(), List.of("anna", "Bo"));
        shuffle.begin(UUID.randomUUID());
        Map<Integer, String> names = new HashMap<>();
        for (int card = 0; card < 10; card++) names.put(card, "Card " + card);
        int rounds = 20_000;
        int[][] counts = new int[10][10];
        for (int round = 0; round < rounds; round++) {
            List<Integer> order = shuffle.order(0, round, names, Comparator.naturalOrder());
            for (int place = 0; place < 10; place++) counts[order.get(place)][place]++;
        }
        double chi = 0;
        for (int[] card : counts) for (int count : card) chi += Math.pow(count - rounds / 10.0, 2) / (rounds / 10.0);
        // 81 degrees of freedom: a fair shuffle gets above 160 about once in a million times.
        assertTrue(chi < 160, "Chi-squared " + chi);
    }

    @Test
    void bothPlayersAddANumberAndCanCheckTheirHandsAfterwards() {
        agree(1, "anna", "Bo");
        assertTrue(views.isEmpty(), "Nobody sees a hand before the numbers are there");
        assertEquals("LOCK_NUMBER", step("anna"));
        assertEquals(json.valueToTree(List.of("anna", "Bo")), asked.get("Bo").get("payload").get("players"));
        assertEquals(1, asked.get("Bo").get("payload").get("you").asInt());
        String lock = asked.get("anna").get("payload").get("lock").asString(), game = askedGame();
        assertNull(lock("anna", ONE));
        assertEquals("LOCK_NUMBER", step("anna"), "Anna must not show her number before Bo has locked his");
        assertNull(show("anna", ONE));
        assertNull(lock("Bo", TWO));
        assertEquals("SHOW_NUMBER", step("anna"));
        assertEquals("SHOW_NUMBER", step("Bo"));
        assertNull(show("anna", ONE));
        assertTrue(views.isEmpty());
        assertNull(show("Bo", TWO));
        playFirst();
        assertEquals(7, hand("anna").size());
        assertEquals(lock, views.get("Bo").get("shuffleLock").asString());

        List<String> annas = hand("anna"), bos = hand("Bo");
        assertEquals("ILLEGAL_ACTION", send("anna", "SHUFFLE_PROOF", game, null).get("code").asString());
        String before = sent.toString();
        assertNull(send("Bo", "CONCEDE", game, null));
        JsonNode proof = send("anna", "SHUFFLE_PROOF", game, null).get("payload");
        String secret = proof.get("secret").asString();
        assertFalse(before.contains(secret), "The secret was sent before the match was over");
        assertFalse(before.contains(ONE) || before.contains(TWO), "A number was sent to the other player before the match was over");
        assertEquals(lock, FairShuffle.sha256("ost-secret:" + secret));
        assertEquals(json.valueToTree(List.of(ONE, TWO)), proof.get("games").get(0).get("numbers"));
        assertEquals(annas, dealt(proof, 0, 0, 0));
        assertEquals(bos, dealt(proof, 0, 1, 0));
        assertEquals(proof, send("Bo", "SHUFFLE_PROOF", game, null).get("payload"));
    }

    @Test
    void anotherNumberThanTheLockedOneIsRefusedAndTheFirstLockCounts() {
        agree(1, "anna", "Bo");
        assertEquals("INVALID_PAYLOAD", send("anna", "LOCK_NUMBER", askedGame(), Map.of("lock", "short")).get("code").asString());
        assertNull(lock("anna", ONE));
        assertNull(lock("anna", THREE));
        assertNull(lock("Bo", TWO));
        assertEquals("INVALID_PAYLOAD", show("anna", THREE).get("code").asString());
        assertNull(show("anna", ONE));
        assertNull(show("Bo", TWO));
        playFirst();
        assertEquals(7, hand("anna").size());
    }

    @Test
    void aGameBeginsWithoutAPlayerWhoDoesNotAnswer() {
        agree(1, "anna", "Bo");
        lock("anna", ONE);
        now = now.plus(GameRoom.ADDING);
        dispatcher.tellNews(this::push);
        assertEquals("SHOW_NUMBER", step("anna"));
        assertEquals("LOCK_NUMBER", step("Bo"));
        assertTrue(views.isEmpty());
        show("anna", ONE);
        playFirst();
        assertEquals(7, hand("Bo").size());
        String game = views.get("anna").get("gameId").asString();
        send("Bo", "CONCEDE", game, null);
        JsonNode numbers = send("Bo", "SHUFFLE_PROOF", game, null).get("payload").get("games").get(0).get("numbers");
        assertEquals(ONE, numbers.get(0).asString());
        assertTrue(numbers.get(1).isNull());
    }

    @Test
    void aPlayerWhoDoesNotShowTheNumberCannotStopTheGame() {
        agree(1, "anna", "Bo");
        lock("anna", ONE);
        lock("Bo", TWO);
        show("anna", ONE);
        now = now.plus(GameRoom.ADDING);
        dispatcher.tellNews(this::push);
        playFirst();
        assertEquals(7, hand("anna").size());
    }

    @Test
    void aClientThatCannotAddNumbersIsNotWaitedFor() {
        agree(1);
        assertTrue(asked.isEmpty());
        playFirst();
        assertEquals(7, hand("anna").size());
        assertEquals(64, views.get("anna").get("shuffleLock").asString().length());
    }

    @Test
    void nothingCanBeDoneWhileTheCardsAreShuffledAndAReloadedPageIsAskedAgain() {
        agree(1, "anna", "Bo");
        String game = askedGame();
        assertEquals("ILLEGAL_ACTION", send("anna", "CONCEDE", game, null).get("code").asString());
        assertEquals("ILLEGAL_ACTION", send("anna", "CLAIM_WIN", game, null).get("code").asString());
        assertEquals("ILLEGAL_ACTION", send("anna", "SHUFFLE_PROOF", game, null).get("code").asString());
        asked.remove("anna");
        assertEquals("NO_GAME", send("anna", "SYNC", null, null).get("type").asString());
        assertEquals("LOCK_NUMBER", step("anna"));
        dispatcher.connectionChanged("Bo", () -> false, this::push);
        dispatcher.connectionChanged("Bo", () -> true, this::push);
        bothAdd();
        assertEquals(7, hand("Bo").size());
    }

    @Test
    void aMatchHasOneSecretThatIsShownWhenAllOfItIsOver() {
        agree(3, "anna", "Bo");
        bothAdd();
        String first = views.get("anna").get("gameId").asString(), lock = views.get("anna").get("shuffleLock").asString();
        List<String> firstHand = hand("anna");
        send("Bo", "CONCEDE", first, null);
        assertEquals("ILLEGAL_ACTION", send("anna", "SHUFFLE_PROOF", first, null).get("code").asString(), "It would show the decks before the next game");
        // The server is started again between the games.
        startServer();
        for (String player : List.of("anna", "Bo")) {
            send(player, "ADDS_NUMBERS", null, null);
            views.put(player, send(player, "SYNC", first, null).get("payload").get("view"));
        }
        for (String player : List.of("anna", "Bo")) assertNull(send(player, "SIDEBOARD", first, Map.of("deck", player.equals("anna") ? RED : GREEN, "sideboard", Map.of())));
        assertNotEquals(first, askedGame());
        assertEquals(lock, asked.get("anna").get("payload").get("lock").asString());
        bothAdd();
        String second = views.get("anna").get("gameId").asString();
        List<String> secondHand = hand("anna");
        assertNotEquals(first, second);
        send("Bo", "CONCEDE", second, null);
        JsonNode proof = send("anna", "SHUFFLE_PROOF", second, null).get("payload");
        assertEquals(2, proof.get("games").size());
        assertEquals(firstHand, dealt(proof, 0, 0, 0));
        assertEquals(secondHand, dealt(proof, 1, 0, 0));
    }

    @Test
    void aGameFromBeforeTheShufflesCouldBeCheckedGoesOn() {
        agree(1);
        playFirst();
        UUID game = saved.keySet().iterator().next();
        String old = new String(saved.get(game), java.nio.charset.StandardCharsets.UTF_8).replaceFirst("\"format\":9", "\"format\":7").replaceFirst(",\"shuffle\":\\{.*}\\}$", "}");
        assertFalse(old.contains("\"shuffle\""));
        saved.put(game, old.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        startServer();
        JsonNode view = send("anna", "SYNC", null, null).get("payload").get("view");
        assertEquals(7, view.get("hand").size());
        assertTrue(view.get("shuffleLock").isNull());
        send("anna", "CONCEDE", game.toString(), null);
        assertEquals("ILLEGAL_ACTION", send("anna", "SHUFFLE_PROOF", game.toString(), null).get("code").asString());
    }

    @Test
    void theDiceDecideWhoChoosesBeforeAnybodyHasSeenACard() {
        for (String action : List.of("PLAY_FIRST", "DRAW_FIRST")) {
            saved.clear();
            startServer();
            agree(3, "anna", "Bo");
            assertNull(lock("anna", ONE));
            assertNull(lock("Bo", TWO));
            assertNull(show("Bo", TWO));
            assertNull(show("anna", ONE));
            String winner = chooser(), loser = winner.equals("anna") ? "Bo" : "anna", game = askedGame();
            for (String player : List.of("anna", "Bo")) {
                JsonNode view = views.get(player), last = view.get("dice").get("rolls").valueStream().toList().getLast();
                assertEquals(0, view.get("hand").size());
                assertEquals(60, view.get("players").get(0).get("librarySize").asInt());
                assertEquals(views.get(winner).get("you"), view.get("dice").get("winner"));
                assertTrue(sum(last, views.get(winner).get("you").asString()) > sum(last, views.get(loser).get("you").asString()));
            }
            assertEquals("PLAY_OR_DRAW", views.get(winner).get("decision").get("kind").asString());
            assertTrue(views.get(loser).get("decision").isNull());
            assertEquals("ILLEGAL_ACTION", send(loser, "DECIDE", game, Map.of("action", action)).get("code").asString());
            assertEquals("ILLEGAL_ACTION", send(winner, "DECIDE", game, Map.of("action", "KEEP")).get("code").asString());
            // The choice waits for the winner also when the server is started again.
            JsonNode thrown = views.get(winner).get("dice");
            startServer();
            for (String player : List.of("anna", "Bo")) views.put(player, send(player, "SYNC", null, null).get("payload").get("view"));
            assertEquals(thrown, views.get(winner).get("dice"));
            assertNull(send(winner, "DECIDE", game, Map.of("action", action)));
            assertEquals(views.get(action.equals("PLAY_FIRST") ? winner : loser).get("you"), views.get("anna").get("activePlayer"));
            assertEquals(7, hand(winner).size());
            assertEquals("ILLEGAL_ACTION", send(chooser(), "DECIDE", game, Map.of("action", action)).get("code").asString());

            // The loser of a game chooses who begins the next one, so there are no more dice.
            send("Bo", "CONCEDE", game, null);
            for (String player : List.of("anna", "Bo")) {
                send(player, "ADDS_NUMBERS", null, null);
                assertNull(send(player, "SIDEBOARD", game, Map.of("deck", player.equals("anna") ? RED : GREEN, "sideboard", Map.of())));
            }
            bothAdd();
            assertTrue(views.get("anna").get("dice").isNull());
            assertEquals(views.get("Bo").get("you"), views.get("anna").get("activePlayer"));
            send("Bo", "CONCEDE", views.get("anna").get("gameId").asString(), null);

            JsonNode proof = send("anna", "SHUFFLE_PROOF", views.get("anna").get("gameId").asString(), null).get("payload"), first = proof.get("games").get(0);
            assertEquals(0, proof.get("games").get(1).get("dice").size());
            assertEquals(described(proof.get("secret").asString(), first), json.treeToValue(first.get("dice"), List.class));
            assertEquals(first.get("dice").size(), thrown.get("rolls").size());
        }
    }

    private static int sum(JsonNode roll, String player) { return roll.get(player).valueStream().mapToInt(JsonNode::asInt).sum(); }

    /** The dice as docs/PROTOCOL.md describes them. */
    private static List<List<Integer>> described(String secret, JsonNode game) {
        String seed = FairShuffle.sha256("ost-seed:" + game.get("gameId").asString() + ":" + secret + ":" + ONE + ":" + TWO);
        List<Integer> dice = new ArrayList<>();
        for (int block = 0; dice.size() < 200; block++) {
            String hash = FairShuffle.sha256(seed + ":dice:" + block);
            for (int place = 0; place < 64; place += 8) {
                long value = Long.parseLong(hash.substring(place, place + 8), 16);
                if (value < 4_294_967_292L) dice.add((int) (value % 6) + 1);
            }
        }
        List<List<Integer>> thrown = new ArrayList<>();
        for (int from = 0; ; from += 4) {
            List<Integer> four = dice.subList(from, from + 4);
            thrown.add(List.copyOf(four));
            if (four.get(0) + four.get(1) != four.get(2) + four.get(3)) return thrown;
        }
    }

    @Test
    void theHigherSumWinsAndEqualDiceAreThrownAgain() {
        FairShuffle shuffle = new FairShuffle(new SecureRandom(), List.of("anna", "Bo"));
        int games = 6_000, again = 0, first = 0;
        int[] faces = new int[7];
        for (int game = 0; game < games; game++) {
            shuffle.begin(UUID.randomUUID());
            int winner = shuffle.throwDice();
            List<List<Integer>> thrown = shuffle.dice();
            for (int i = 0; i < thrown.size(); i++) {
                List<Integer> four = thrown.get(i);
                four.forEach(face -> faces[face]++);
                int difference = four.get(0) + four.get(1) - four.get(2) - four.get(3);
                assertEquals(i == thrown.size() - 1 ? winner == 0 ? 1 : -1 : 0, Integer.signum(difference));
            }
            if (thrown.size() > 1) again++;
            if (winner == 0) first++;
        }
        // Two sums are equal in 146 of 1296 cases. The limits are more than five standard deviations away.
        assertEquals(games * 146 / 1296.0, again, 130);
        assertEquals(games / 2.0, first, 200);
        double all = Arrays.stream(faces).sum();
        for (int face = 1; face <= 6; face++) assertEquals(all / 6, faces[face], 350);
        assertEquals(0, faces[0]);
    }

    @Test
    void aGameFromBeforeTheDiceGoesOn() {
        agree(1);
        playFirst();
        UUID game = saved.keySet().iterator().next();
        String old = new String(saved.get(game), java.nio.charset.StandardCharsets.UTF_8).replaceFirst("\"format\":9", "\"format\":8").replaceFirst(",\"dice\":\\[\\[.*?]]", "");
        assertFalse(old.contains("\"dice\""));
        saved.put(game, old.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        startServer();
        JsonNode view = send("anna", "SYNC", null, null).get("payload").get("view");
        assertEquals(7, view.get("hand").size());
        assertTrue(view.get("dice").isNull());
    }

    /** Cards that shuffle libraries in the middle of a game, also inside Shahrazad. Every library on the table must be the rest of an order that can be calculated. */
    @Test
    void everyShuffleInAGameCanBeCalculatedAgain() {
        DeckList deck = DeckList.of(CATALOG, Ruleset.SWEDISH, new TreeMap<>(Map.of("Plains", 14, "Swamp", 12, "Island", 14, "Shahrazad", 4, "Feldon's Cane", 4, "Demonic Tutor", 1, "Timetwister", 1, "Sol Ring", 1, "Untamed Wilds", 4, "Forest", 5)), Map.of());
        Random random = new Random(3);
        int later = 0, inSubgames = 0;
        for (int round = 0; round < 12; round++) {
            FairShuffle shuffle = new FairShuffle(new SecureRandom(), List.of("Robot a", "Robot b"));
            GameRoom room = new GameRoom(UUID.randomUUID(), "Robot a", deck, "Robot b", deck, CATALOG, shuffle, random, new GameClock(new GameClock.Limits(Duration.ofDays(9), Duration.ofDays(9), Duration.ofDays(9), Duration.ofDays(9), Duration.ZERO, Duration.ofDays(9)), () -> now), store);
            room.prepare(Set.of(), now, (player, ask) -> { }, (player, update) -> { });
            int known = 0;
            int[] checked = new int[2];
            List<PlayerDecision> refused = new ArrayList<>();
            for (int moves = 0; moves < 700 && !room.isFinished(); moves++) {
                List<FairShuffle.Pile> piles = shuffle.saved().games().getFirst().piles();
                if (piles.size() > known) {
                    SavedGame game = SavedGame.JSON.treeToValue(room.record().get("now"), SavedGame.class);
                    for (int player = 0; player < 2; player++) {
                        int seat = player;
                        PlayerId id = game.seats().get(player).id();
                        List<Map<String, Integer>> own = piles.stream().filter(pile -> pile.player() == seat).map(FairShuffle.Pile::cards).toList();
                        assertEquals(own.size(), LibraryShuffler.count(game.state(), id));
                        // The other library can have changed since it was shuffled.
                        if (own.size() == checked[player]) continue;
                        checked[player] = own.size();
                        PlayerState table = game.state().players().get(id);
                        Function<UUID, String> name = card -> game.state().cardDefinitions().get(game.state().cardInstances().get(card).cardDefinitionId()).name();
                        List<String> library = table.library().stream().map(name).toList();
                        Map<Integer, String> names = new HashMap<>();
                        own.getLast().forEach((card, copies) -> { for (int copy = 0; copy < copies; copy++) names.put(names.size(), card); });
                        List<String> order = shuffle.order(player, own.size() - 1, names, Comparator.naturalOrder()).stream().map(names::get).toList();
                        assertEquals(order.subList(order.size() - library.size(), order.size()), library);
                    }
                    if (known > 0) later += piles.size() - known;
                    if (game.state().scheduled().outer() != null) inSubgames++;
                    known = piles.size();
                }
                String player = room.waitsFor("Robot a") ? "Robot a" : "Robot b";
                GameView view = room.view(player);
                PlayerDecision decision = new RobotPlayer(view, random).decide(refused, List.of());
                try {
                    try {
                        room.decide(player, view.revision(), decision, (to, update) -> { });
                    } catch (GameRoom.ConfirmPayment ask) {
                        room.decide(player, view.revision(), decision.paidWith(ask.payment().taps()), (to, update) -> { });
                    }
                    refused.clear();
                } catch (RuntimeException refusal) {
                    refused.add(decision);
                    if (refused.size() > 12) break;
                }
            }
        }
        assertTrue(later > 5, "Only " + later + " shuffles after the first hands");
        assertTrue(inSubgames > 0, "No subgame was played");
    }
}
