package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** The robots that anyone can play against. Anna sees and sends only what a client does. */
class RobotsTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final List<SharedDeck> DECKS = sharedDecks("/decks/shared-decks.json", CATALOG);
    private static final String ROBOT = "Robot 1";

    private CardCatalog catalog = CATALOG;
    private List<SharedDeck> decks = DECKS;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<UUID, byte[]> saved = new LinkedHashMap<>();
    private final Map<String, Map<String, JsonNode>> latest = new HashMap<>();
    private final Random random = new Random(7);
    private Instant now = Instant.EPOCH;
    @TempDir private Path lessons;
    private GameLobby lobby;
    private GameCommandDispatcher dispatcher;
    private Robots robots;
    /** Anna's. */
    private final List<org.osswe.mtg.deck.DeckLibrary.SavedDeck> savedDecks = new ArrayList<>();

    private final GameStore store = new GameStore() {
        @Override public void save(UUID gameId, byte[] game) { saved.put(gameId, game); }
        @Override public void delete(UUID gameId) { saved.remove(gameId); }
        @Override public Map<UUID, byte[]> load() { return new LinkedHashMap<>(saved); }
    };

    private static List<SharedDeck> sharedDecks(String file, CardCatalog catalog) {
        try (InputStream input = RobotsTest.class.getResourceAsStream(file)) {
            List<SharedDeck> decks = new ArrayList<>();
            for (JsonNode deck : JsonMapper.builder().build().readTree(input)) {
                Map<String, Integer> main = cards(deck.get("main")), sideboard = cards(deck.get("sideboard"));
                List<Ruleset> rulesets = catalog.rulesets().stream().filter(ruleset -> isLegal(catalog, ruleset, main, sideboard)).toList();
                decks.add(new SharedDeck(UUID.randomUUID(), deck.get("name").asString(), "", main, sideboard, rulesets));
            }
            return decks;
        } catch (IOException impossible) {
            throw new java.io.UncheckedIOException(impossible);
        }
    }

    private static Map<String, Integer> cards(JsonNode list) {
        Map<String, Integer> cards = new HashMap<>();
        if (list != null) list.properties().forEach(card -> cards.put(card.getKey(), card.getValue().asInt()));
        return cards;
    }

    private static boolean isLegal(CardCatalog catalog, Ruleset ruleset, Map<String, Integer> main, Map<String, Integer> sideboard) {
        try {
            DeckList.of(catalog, ruleset, main, sideboard);
            return true;
        } catch (RuntimeException illegal) {
            return false;
        }
    }

    private void startServer(int count) {
        latest.clear();
        lobby = new GameLobby(catalog, store, new MemoryProfiles(), () -> now,
                new GameClock.Limits(Duration.ofMinutes(3), Duration.ofSeconds(30), Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10)));
        RobotSchool school = new RobotSchool(lessons, () -> now, player -> player.equals("Anna") ? savedDecks : List.of());
        // The players here are much quicker than people.
        dispatcher = new GameCommandDispatcher(lobby, json, TrainingGames.NONE, school, player -> true);
        robots = new Robots(count, lobby, dispatcher, this::push, decks, json, () -> now, random, school);
        robots.enter();
        connect("anna", true);
    }

    private void push(String player, ServerMessage message) { latest.computeIfAbsent(player, any -> new HashMap<>()).put(message.type(), json.valueToTree(message)); }

    private void connect(String player, boolean connected) { dispatcher.connectionChanged(player, () -> connected, this::push); }

    private Optional<ServerMessage> send(String type, UUID game, Long revision, Object payload) {
        return dispatcher.dispatch("anna", new ClientCommand(type, UUID.randomUUID(), game, revision, payload == null ? null : json.valueToTree(payload)), this::push);
    }

    private void robotActs() {
        now = now.plus(Robots.PAUSE);
        robots.act();
    }

    private JsonNode online() { return latest.get("anna").get("LOBBY").get("payload").get("players"); }

    private GameRoom start(int bestOf, Ruleset ruleset, SharedDeck deck) {
        assertEquals(Optional.empty(), send("CHALLENGE", null, null, Map.of("player", ROBOT, "bestOf", bestOf, "ruleset", ruleset)));
        robotActs();
        assertEquals(Optional.empty(), send("CHOOSE_DECK", null, null, Map.of("deck", deck.main(), "sideboard", deck.sideboard())));
        robotActs();
        return lobby.roomOf("anna").orElseThrow();
    }

    private int annasTurn;
    private final List<PlayerDecision> annaDid = new ArrayList<>();

    /** Anna decides like a robot, too, and like them she does not go on forever in one turn. */
    private void annaActs(GameRoom room, List<PlayerDecision> refused) {
        GameView view = room.view("anna");
        if (view.turn() != annasTurn) annaDid.clear();
        annasTurn = view.turn();
        PlayerDecision decision = new RobotPlayer(view, random).decide(refused, List.copyOf(annaDid));
        Optional<ServerMessage> answer = send("DECIDE", view.gameId(), view.revision(), decision);
        if (answer.isPresent() && answer.get().type().equals("CONFIRM_PAYMENT")) {
            answer = send("DECIDE", view.gameId(), view.revision(), decision.paidWith(json.treeToValue(answer.get().payload(), GameView.PaymentView.class).taps()));
        }
        if (answer.isEmpty()) {
            if (decision.action() != PlayerDecision.Action.PASS) annaDid.add(decision);
            refused.clear();
            return;
        }
        assertEquals("ILLEGAL_ACTION", answer.get().code(), () -> decision + " for " + view.decision());
        refused.add(decision);
        assertTrue(refused.size() < 30, () -> "No answer to " + view.decision());
    }

    private void playOn(GameRoom room) {
        List<PlayerDecision> refused = new ArrayList<>();
        for (int steps = 0; !room.isFinished(); steps++) {
            assertTrue(steps < 20_000, "The game never ends");
            if (room.waitsFor("anna")) annaActs(room, refused);
            else robotActs();
        }
    }

    @Test
    void robotsAreShownLastAndNoAccountCanHaveTheirName() {
        startServer(2);
        connect("Zeb", true);
        assertEquals(List.of("Zeb", "Robot 1", "Robot 2"), online().valueStream().map(player -> player.get("name").asString()).toList());
        assertEquals(List.of(false, true, true), online().valueStream().map(player -> player.get("robot").asBoolean()).toList());
        assertFalse(java.util.regex.Pattern.compile("[\\p{IsLatin}0-9_-]{2,20}").matcher(ROBOT).matches());
    }

    /** The list is short on a small screen, so the robot with a name and a face must not be below the edge. */
    @Test
    void aRobotThatBelongsToSomebodyComesBeforeTheNumberedOnes() {
        startServer(2);
        String own = Robots.NAME + "Spellslingerx13";
        lobby.addOwner(own, "Zeb", null, () -> false);
        lobby.addRobot(own);
        dispatcher.connectionChanged(own, () -> true, this::push);
        connect("Zeb", true);
        assertEquals(List.of("Zeb", own, "Robot 1", "Robot 2"), online().valueStream().map(player -> player.get("name").asString()).toList());
    }

    @Test
    void robotsAreNotCountedAsPlayers() {
        startServer(3);
        assertEquals(new Usage.Activity(Set.of("anna"), 1, 0, 0, 0), lobby.activity());
        start(1, Ruleset.SWEDISH, DECKS.getFirst());
        assertEquals(new Usage.Activity(Set.of("anna"), 1, 1, 0, 1), lobby.activity());
        connect("anna", false);
        lobby.activity();
        assertEquals(new Usage.Activity(Set.of(), 0, 0, 0, 0), lobby.activity());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void aRobotPlaysWholeGamesByEveryRulesetThatHasADeckForIt(int number) {
        startServer(1);
        SharedDeck deck = DECKS.get(number);
        for (Ruleset ruleset : deck.rulesets()) {
            GameRoom room = start(1, ruleset, deck);
            playOn(room);
            assertTrue(room.view("anna").turn() > 2);
        }
    }

    /** Sligh against Goblins, and each against itself, with every new way to cast a card. */
    @Test
    void robotsPlayPremodernWhenItIsOpen() {
        catalog = CardCatalog.load(true);
        decks = sharedDecks("/decks/premodern-decks.json", catalog);
        assertEquals(List.of("Goblins", "Sligh", "Stiflenought"), decks.stream().map(SharedDeck::name).toList());
        startServer(1);
        Set<String> seen = new TreeSet<>();
        // At least nine games, and more if the three cards have not been drawn yet.
        for (int game = 0; game < 9 || game < 20 && !seen.containsAll(List.of("Goblin Lackey", "Jackal Pup", "Portent")); game++) {
            assertEquals(List.of(Ruleset.PREMODERN), decks.get(game % 3).rulesets());
            GameRoom room = start(1, Ruleset.PREMODERN, decks.get(game % 3));
            playOn(room);
            for (GameView.PlayerInfo player : room.view("anna").players()) {
                Stream.of(player.battlefield(), player.graveyard(), player.exile()).flatMap(List::stream).forEach(card -> seen.add(card.name()));
            }
        }
        assertTrue(seen.containsAll(List.of("Goblin Lackey", "Jackal Pup", "Portent")), seen::toString);
    }

    /** A robot never throws Phyrexian Dreadnought away: it waits for Stifle or Vision Charm, and uses them in time. */
    @Test
    void robotsKnowHowToKeepPhyrexianDreadnought() {
        catalog = CardCatalog.load(true);
        decks = sharedDecks("/decks/premodern-decks.json", catalog).stream().filter(deck -> deck.name().equals("Stiflenought")).toList();
        startServer(1);
        Set<UUID> tried = new HashSet<>(), kept = new HashSet<>();
        for (int game = 0; game < 8; game++) {
            GameRoom room = start(1, Ruleset.PREMODERN, decks.getFirst());
            List<PlayerDecision> refused = new ArrayList<>();
            for (int steps = 0; !room.isFinished(); steps++) {
                assertTrue(steps < 20_000, "The game never ends");
                if (room.waitsFor("anna")) annaActs(room, refused);
                else robotActs();
                GameView view = room.view("anna");
                boolean settled = view.stack().isEmpty();
                view.players().stream().flatMap(player -> player.battlefield().stream()).filter(card -> card.name().equals("Phyrexian Dreadnought")).forEach(card -> {
                    tried.add(card.id());
                    if (settled) kept.add(card.id());
                });
            }
        }
        assertTrue(kept.size() >= 4, () -> kept.size() + " of " + tried.size());
        assertTrue(kept.size() * 2 >= tried.size(), () -> kept.size() + " of " + tried.size());
    }

    /** Every card of Fallen Empires is in one of these decks. */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void robotsPlayWithFallenEmpires(int number) {
        decks = sharedDecks("/fallen-empires-decks.json", catalog);
        assertFalse(decks.get(number).rulesets().contains(Ruleset.SWEDISH));
        startServer(1);
        for (int game = 0; game < 2; game++) {
            GameRoom room = start(1, Ruleset.ATLANTIC, decks.get(number));
            playOn(room);
            assertTrue(room.view("anna").turn() > 2);
        }
    }

    @Test
    void nobodyCanChallengeToPremodernWhileItIsClosed() {
        startServer(1);
        assertTrue(send("CHALLENGE", null, null, Map.of("player", ROBOT, "bestOf", 1, "ruleset", Ruleset.PREMODERN)).isPresent());
    }

    @Test
    void aRobotPlaysAMatchAndIsThenFreeForAnother() {
        startServer(1);
        start(3, Ruleset.SWEDISH, DECKS.get(1));
        for (int games = 0; games < 20; games++) {
            GameRoom room = lobby.roomOf("anna").orElseThrow();
            playOn(room);
            if (room.isOver()) break;
            GameView.SideboardingView cards = room.view("anna").match().sideboarding();
            send("SIDEBOARD", room.gameId(), null, Map.of("deck", cards.main(), "sideboard", cards.sideboard()));
            robotActs();
            dispatcher.tellNews(this::push);
        }
        assertTrue(lobby.roomOf("anna").orElseThrow().isOver());
        robotActs();
        dispatcher.tellNews(this::push);
        assertEquals("FREE", online().get(0).get("status").asString());
        assertFalse(start(1, Ruleset.SWEDISH, DECKS.getFirst()).isFinished());
    }

    private JsonNode lobbyOf(String player) { return latest.get(player).get("LOBBY").get("payload"); }

    private Optional<ServerMessage> bo(String type, Object payload) {
        return dispatcher.dispatch("Bo", new ClientCommand(type, UUID.randomUUID(), null, null, payload == null ? null : json.valueToTree(payload)), this::push);
    }

    private String annasStatus() {
        return lobbyOf("Bo").get("players").valueStream().filter(player -> player.get("name").asString().equals("anna")).findFirst().orElseThrow().get("status").asString();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void somebodyWhoPlaysARobotIsAskedToPlayAPersonAndLosesNothing(int bestOf) {
        startServer(1);
        connect("Bo", true);
        GameRoom withRobot = start(bestOf, Ruleset.SWEDISH, DECKS.getFirst());
        dispatcher.tellNews(this::push);
        assertEquals("WITH_ROBOT", annasStatus());
        assertEquals(Optional.empty(), bo("CHALLENGE", Map.of("player", "anna")));
        assertEquals("Bo", lobbyOf("anna").get("incoming").get(0).get("name").asString());
        assertFalse(withRobot.isFinished(), "The game goes on while she thinks about it");
        assertSame(withRobot, lobby.roomOf("anna").orElseThrow());
        assertTrue(saved.containsKey(withRobot.gameId()));

        assertEquals(Optional.empty(), send("ACCEPT_CHALLENGE", null, null, Map.of("player", "Bo")));
        assertTrue(withRobot.isOver());
        assertEquals(Optional.empty(), withRobot.winner());
        assertEquals(Optional.empty(), lobby.roomOf("anna"));
        assertEquals("Bo", lobbyOf("anna").get("match").get("opponent").get("name").asString());
        // A decision that was on its way changes nothing, and a restart does not bring the game back.
        assertThrows(org.osswe.mtg.engine.GameRuleViolation.class, () -> withRobot.decide(ROBOT, 0, null, (player, update) -> fail("Nobody sees it")));
        assertFalse(saved.containsKey(withRobot.gameId()));

        Object deck = Map.of("deck", DECKS.getFirst().main(), "sideboard", DECKS.getFirst().sideboard());
        assertEquals(Optional.empty(), send("CHOOSE_DECK", null, null, deck));
        assertEquals(Optional.empty(), bo("CHOOSE_DECK", deck));
        assertEquals(Set.of("anna", "Bo"), lobby.roomOf("anna").orElseThrow().players());
        assertEquals("PLAYING", annasStatus());
        assertEquals("FREE", online().valueStream().filter(player -> player.get("robot").asBoolean()).findFirst().orElseThrow().get("status").asString());
    }

    @Test
    void theGameAgainstTheRobotGoesOnForSomebodyWhoDeclines() {
        startServer(1);
        connect("Bo", true);
        GameRoom withRobot = start(1, Ruleset.SWEDISH, DECKS.getFirst());
        assertEquals(Optional.empty(), bo("CHALLENGE", Map.of("player", "anna")));
        assertEquals(Optional.empty(), send("DECLINE_CHALLENGE", null, null, Map.of("player", "Bo")));
        assertEquals("ILLEGAL_ACTION", send("ACCEPT_CHALLENGE", null, null, Map.of("player", "Bo")).orElseThrow().code());
        assertSame(withRobot, lobby.roomOf("anna").orElseThrow());
        playOn(withRobot);
        // The robot itself cannot be drawn away from her.
        start(1, Ruleset.SWEDISH, DECKS.getFirst());
        assertEquals("ILLEGAL_ACTION", bo("CHALLENGE", Map.of("player", ROBOT)).orElseThrow().code());
    }

    @Test
    void nobodyIsDrawnAwayFromAMatchInADraft() {
        startServer(1);
        connect("Bo", true);
        draftAlone(2, 1);
        assertEquals(Optional.empty(), send("READY_FOR_MATCH", null, null, null));
        dispatcher.tellNews(this::push);
        assertEquals("DRAFTING", annasStatus());
        assertEquals("ILLEGAL_ACTION", bo("CHALLENGE", Map.of("player", "anna")).orElseThrow().code());
    }

    @Test
    void aRobotGoesOnAfterARestartAndDoesNotWaitForeverForSomebodyWhoLeaves() {
        startServer(1);
        UUID game = start(1, Ruleset.SWEDISH, DECKS.getFirst()).gameId();
        startServer(1);
        GameRoom room = lobby.roomOf("anna").orElseThrow();
        assertEquals(game, room.gameId());
        List<PlayerDecision> refused = new ArrayList<>();
        for (int steps = 0; room.view("anna").turn() < 4; steps++) {
            assertTrue(steps < 5_000 && !room.isFinished());
            if (room.waitsFor("anna")) annaActs(room, refused);
            else robotActs();
        }
        connect("anna", false);
        for (int minutes = 0; !room.isFinished(); minutes++) {
            assertTrue(minutes < 60);
            for (int i = 0; i < 100 && room.waitsFor(ROBOT); i++) robotActs();
            now = now.plusSeconds(60);
            robots.act();
        }
        assertEquals(Optional.of(ROBOT), room.winner());
    }

    private static final String LIST = """
            4 Relic Barrier
            4 Winter Orb
            2 Howling Mine
            4 Underworld Dreams
            4 Sinkhole
            4 Boomerang
            4 Counterspell
            1 Mox Jet
            1 Sol Ring
            4 Underground Sea
            14 Swamp
            14 Island

            SIDEBOARD:
            2 Gloom
            """;

    private GameRoom startOwn(OwnRobot robot) {
        assertEquals(Optional.empty(), send("CHALLENGE", null, null, Map.of("player", robot.name(), "bestOf", 1, "ruleset", Ruleset.SWEDISH)));
        robotActs();
        assertEquals(Optional.empty(), send("CHOOSE_DECK", null, null, Map.of("deck", DECKS.getFirst().main(), "sideboard", DECKS.getFirst().sideboard())));
        robotActs();
        return lobby.roomOf("anna").orElseThrow();
    }

    /** Only games that somebody won are among the results of a robot, and once in a while both lose at the same time. */
    private static boolean isDrawn(GameRoom room, OwnRobot robot) { return room.view(robot.name()).winner() == null; }

    /** What the robot played in the newest of its results, which has to be from this game. */
    private String lastDeckOf(OwnRobot robot, GameRoom room) {
        JsonNode last = school("MY_ROBOT", Map.of("looking", false)).get("results").get(0);
        assertEquals(room.gameId().toString(), last.get("game").asString(), () -> "The result is missing after turn " + room.view(robot.name()).turn());
        return last.get("deck").asString();
    }

    /** Which deck it is, by one of its cards that no other deck it has contains. */
    private static boolean plays(GameRoom room, String robot, OwnRobot.Known known) {
        GameView view = room.view(robot);
        return Stream.of(view.hand(), view.players().getFirst().battlefield(), view.players().getFirst().graveyard()).flatMap(List::stream)
                .allMatch(card -> known.deck().main().containsKey(card.name()));
    }

    @Test
    void joukainensRobotTakesItsDecksInTurnAndGoesOnWithTheSameAdviceAfterARestart(@TempDir Path folder) throws IOException {
        Path list = Files.writeString(folder.resolve("dimir.txt"), LIST);
        OwnRobot robot = OwnRobot.proxy13(list, DECKS);
        assertEquals(List.of("Dimir Parfait", "Grixis Tempo Flying"), robot.decks().stream().map(known -> known.deck().name()).toList());
        startServer(1);
        robots.add(robot);
        robots.enter();
        dispatcher.tellNews(this::push);
        for (OwnRobot.Known known : robot.decks()) {
            GameRoom room = startOwn(robot);
            robotActs();
            assertTrue(plays(room, robot.name(), known));
            playOn(room);
            assertEquals(known.advice().stops(), room.view(robot.name()).automation().stops());
            robotActs();
            dispatcher.tellNews(this::push);
        }
        UUID game = startOwn(robot).gameId();
        startServer(1);
        robots.add(robot);
        robots.enter();
        GameRoom room = lobby.roomOf("anna").orElseThrow();
        assertEquals(game, room.gameId());
        playOn(room);
        assertEquals(robot.decks().getFirst().advice().stops(), room.view(robot.name()).automation().stops());
    }

    /** Anna owns this one. It is taught about Swamps, and has so many that it does not lose a match before it draws one. */
    private OwnRobot annasRobot(Path folder) throws IOException {
        String list = LIST.replace("14 Swamp", "26 Swamp").replace("14 Island", "2 Island");
        OwnRobot robot = OwnRobot.proxy13(Files.writeString(folder.resolve("dimir.txt"), list), DECKS);
        return new OwnRobot(robot.key(), robot.name(), "Anna", robot.decks());
    }

    private void startServerWith(OwnRobot robot) {
        startServer(1);
        robots.add(robot);
        robots.enter();
        dispatcher.tellNews(this::push);
    }

    private JsonNode school(String type, Object payload) {
        ServerMessage answer = send(type, null, null, payload).orElseThrow();
        assertEquals("MY_ROBOT", answer.type(), answer::toString);
        return answer.payload();
    }

    private ServerMessage refused(String player, String type, Object payload) {
        return dispatcher.dispatch(player, new ClientCommand(type, UUID.randomUUID(), null, null, json.valueToTree(payload)), this::push).orElseThrow();
    }

    /** Plays until the robot could do this, or has done it, and returns that moment and deed. */
    private Map.Entry<JsonNode, JsonNode> playUntilItCould(GameRoom room, String act, String card) {
        List<PlayerDecision> refused = new ArrayList<>();
        for (int steps = 0; !room.isFinished(); steps++) {
            assertTrue(steps < 20_000);
            if (room.waitsFor("anna")) annaActs(room, refused);
            else robotActs();
            for (JsonNode moment : school("MY_ROBOT", Map.of("looking", true)).get("moments")) {
                for (String which : List.of("did", "could")) for (JsonNode deed : moment.get(which)) {
                    if (deed.get("act").asString().equals(act) && card.equals(deed.get("card").asString(""))) {
                        school("MY_ROBOT", Map.of("looking", false));
                        return Map.entry(moment, deed);
                    }
                }
            }
            school("MY_ROBOT", Map.of("looking", false));
        }
        throw new AssertionError("It never could " + act + " " + card);
    }

    @Test
    void theOwnerTeachesTheRobotAndItRemembersAfterARestart(@TempDir Path folder) throws IOException {
        OwnRobot robot = annasRobot(folder);
        startServerWith(robot);
        school("ROBOT_DECK", Map.of("deck", "Dimir Parfait"));
        GameRoom room = startOwn(robot);
        Map.Entry<JsonNode, JsonNode> swamp = playUntilItCould(room, "PLAY_LAND", "Swamp");
        school("TEACH_ROBOT", Map.of("moment", swamp.getKey().get("id"), "verdict", "DONT", "deed", swamp.getValue(), "when", List.of(Map.of("what", "LIFE", "compare", "AT_LEAST", "number", -999))));
        long before = swamps(room, robot);
        playOn(room);
        robotActs();
        dispatcher.tellNews(this::push);
        assertTrue(room.view("anna").turn() > 2);
        assertTrue(swamps(room, robot) <= before, "It has played no more of them");
        JsonNode result = school("MY_ROBOT", Map.of("looking", false)).get("results");
        assertEquals(1, result.size());
        assertEquals("Dimir Parfait", result.get(0).get("deck").asString());

        startServerWith(robot);
        room = startOwn(robot);
        assertTrue(plays(room, robot.name(), robot.decks().getFirst()), "It plays the chosen deck once more");
        playOn(room);
        assertEquals(0, swamps(room, robot));
        robotActs();
        dispatcher.tellNews(this::push);
        JsonNode lesson = school("MY_ROBOT", Map.of("looking", false)).get("lessons").get(0);
        assertFalse(school("CHANGE_LESSON", Map.of("lesson", lesson.get("id"), "on", false)).get("lessons").get(0).get("on").asBoolean());
        // It may draw no Swamp in one game, or lose them all.
        long played = 0;
        for (int game = 0; game < 5 && played == 0; game++) {
            room = startOwn(robot);
            playOn(room);
            played = swamps(room, robot);
        }
        assertTrue(played > 0, "The lesson is turned off");
        assertEquals(0, school("CHANGE_LESSON", Map.of("lesson", lesson.get("id"))).get("lessons").size());
    }

    /** Those in the graveyard can have been discarded from a full hand. */
    private static long swamps(GameRoom room, OwnRobot robot) {
        return room.view(robot.name()).players().getFirst().battlefield().stream().filter(card -> card.name().equals("Swamp")).count();
    }

    @Test
    void nobodyElseCanSeeOrTeachTheRobotAndItWaitsOnlyWhileTheOwnerLooks(@TempDir Path folder) throws IOException {
        OwnRobot robot = annasRobot(folder);
        startServerWith(robot);
        connect("Bo", true);
        assertEquals("ILLEGAL_ACTION", refused("Bo", "MY_ROBOT", Map.of("looking", true)).code());
        assertEquals(robot.name(), lobby.newsFor("Anna").views().get("Anna").ownRobot());
        assertNull(lobby.newsFor("Bo").views().get("Bo").ownRobot());
        GameRoom room = startOwn(robot);
        Map.Entry<JsonNode, JsonNode> swamp = playUntilItCould(room, "PLAY_LAND", "Swamp");
        Map<String, Object> lesson = Map.of("moment", swamp.getKey().get("id"), "verdict", "DO", "deed", swamp.getValue());
        assertEquals("ILLEGAL_ACTION", refused("Bo", "TEACH_ROBOT", lesson).code());
        assertEquals("ILLEGAL_ACTION", refused("Bo", "NOTE_ROBOT", Map.of("text", "Hello")).code());
        assertEquals("ILLEGAL_ACTION", refused("Bo", "ROBOT_DECK", Map.of()).code());
        JsonNode closed = school("MY_ROBOT", Map.of("looking", false));
        assertTrue(closed.get("moments").isEmpty(), "Its cards are only shown to somebody who asks to look");
        // Only what the robot could do then can be taught.
        assertEquals("ILLEGAL_ACTION", send("TEACH_ROBOT", null, null, Map.of("moment", swamp.getKey().get("id"), "verdict", "DO", "deed", Map.of("act", "CAST", "card", "Black Lotus"))).orElseThrow().code());
        assertEquals("INVALID_PAYLOAD", send("TEACH_ROBOT", null, null, Map.of("moment", swamp.getKey().get("id"), "verdict", "DO", "deed", swamp.getValue(), "when", List.of(Map.of("what", "LANDS")))).orElseThrow().code());

        List<PlayerDecision> refused = new ArrayList<>();
        while (!room.waitsFor(robot.name())) annaActs(room, refused);
        assertFalse(school("MY_ROBOT", Map.of("looking", true)).get("moments").isEmpty());
        long revision = room.view("anna").revision();
        for (int i = 0; i < 5; i++) robotActs();
        assertEquals(revision, room.view("anna").revision(), "It waits while its owner looks");
        school("NOTE_ROBOT", Map.of("moment", swamp.getKey().get("id"), "text", "Hold this one back"));
        assertTrue(Files.readString(lessons.resolve("Robot-Proxy13-notes.jsonl")).contains("Hold this one back"));
        JsonNode about = school("MY_ROBOT", Map.of("looking", true)).get("notes").get(0);
        assertEquals("Dimir Parfait", about.get("deck").asString());
        assertTrue(about.get("turn").asInt() > 0);
        now = now.plus(RobotSchool.WAITS);
        for (int i = 0; i < 5; i++) robotActs();
        assertNotEquals(revision, room.view("anna").revision(), "But not forever");
    }

    @Test
    void theOwnerCanGiveAdviceWithoutAGame(@TempDir Path folder) throws IOException {
        startServerWith(annasRobot(folder));
        assertEquals("Tap your own Howling Mine", school("NOTE_ROBOT", Map.of("text", "Tap your own Howling Mine")).get("notes").get(0).get("text").asString());
        assertTrue(Files.readString(lessons.resolve("Robot-Proxy13-notes.jsonl")).contains("Tap your own Howling Mine"));
    }

    @Test
    void theOwnerCanReadChangeAndTakeAwayTheirAdvice(@TempDir Path folder) throws IOException {
        Files.createDirectories(lessons);
        // The files as they were before concepts could be turned off.
        Files.writeString(lessons.resolve("Robot-Proxy13.json"), "{\"deck\":\"Dimir Parfait\",\"lessons\":[],\"results\":[],\"notes\":1}");
        Files.writeString(lessons.resolve("Robot-Proxy13-notes.jsonl"), "{\"at\":\"2026-12-26T20:01:00Z\",\"text\":\"The first one\"}\n");
        startServerWith(annasRobot(folder));
        JsonNode notes = school("NOTE_ROBOT", Map.of("text", "The second one")).get("notes");
        assertEquals(List.of("The second one", "The first one"), notes.valueStream().map(note -> note.get("text").asString()).toList());
        String first = notes.get(1).get("id").asString(), second = notes.get(0).get("id").asString();
        assertEquals("ILLEGAL_ACTION", refused("Bo", "CHANGE_NOTE", Map.of("note", first, "text", "Mine")).code());
        assertEquals("ILLEGAL_ACTION", refused("anna", "CHANGE_NOTE", Map.of("note", UUID.randomUUID(), "text", "None")).code());
        assertEquals("ILLEGAL_ACTION", refused("anna", "CHANGE_NOTE", Map.of("note", first, "text", " ")).code());
        school("CHANGE_NOTE", Map.of("note", first, "text", "Better words"));
        school("CHANGE_NOTE", Map.of("note", second));
        startServerWith(annasRobot(folder));
        notes = school("MY_ROBOT", Map.of("looking", false)).get("notes");
        assertEquals(1, notes.size());
        assertEquals(List.of(first, "Better words"), List.of(notes.get(0).get("id").asString(), notes.get(0).get("text").asString()));
        assertTrue(notes.get(0).get("deck").isNull() && notes.get(0).get("turn").isNull());
        assertFalse(notes.get(0).get("changed").isNull());
    }

    @Test
    void theOwnerSeesEverythingThatIsBuiltInAndCanTurnItOff(@TempDir Path folder) throws IOException {
        OwnRobot robot = annasRobot(folder);
        startServerWith(robot);
        JsonNode concepts = school("MY_ROBOT", Map.of("looking", false)).get("concepts");
        assertEquals(Set.of("Dimir Parfait", "Grixis Tempo Flying"), concepts.valueStream().map(concept -> concept.get("deck").asString()).collect(java.util.stream.Collectors.toSet()));
        assertTrue(concepts.valueStream().allMatch(concept -> concept.get("on").asBoolean() && !concept.get("text").isEmpty()));
        assertEquals("ILLEGAL_ACTION", refused("Bo", "TURN_CONCEPT", Map.of("concept", "dimir-lock", "on", false)).code());
        assertEquals("ILLEGAL_ACTION", refused("anna", "TURN_CONCEPT", Map.of("concept", "nonsense", "on", false)).code());
        for (JsonNode concept : concepts) school("TURN_CONCEPT", Map.of("concept", concept.get("id").asString(), "on", false));
        startServerWith(robot);
        assertTrue(school("MY_ROBOT", Map.of("looking", false)).get("concepts").valueStream().noneMatch(concept -> concept.get("on").asBoolean()));
        GameRoom room = startOwn(robot);
        playOn(room);
        assertTrue(room.isFinished(), "It can still play");
        assertTrue(school("TURN_CONCEPT", Map.of("concept", "dimir-lock", "on", true)).get("concepts").get(0).get("on").asBoolean());
    }

    @Test
    void theOwnerCanTurnOffHowItDrafts(@TempDir Path folder) throws IOException {
        OwnRobot robot = annasRobot(folder), proxy = OwnRobot.proxy13(folder.resolve("dimir.txt"), List.of());
        RobotSchool own = new RobotSchool(folder.resolve("own"), java.time.InstantSource.system());
        own.enrol(robot);
        assertFalse(own.draftsByPlan(robot.name()), "It has no plan");
        own.enrol(proxy);
        assertTrue(own.draftsByPlan(proxy.name()));
        own.turn("Joukainen", OwnRobot.DRAFT_PLAN, false);
        assertFalse(own.draftsByPlan(proxy.name()));
        assertFalse(own.draftsByPlan("Robot 1"));
    }

    @Test
    void theOwnerSetsHowEachDeckIsPlayed(@TempDir Path folder) throws IOException {
        OwnRobot robot = annasRobot(folder);
        startServerWith(robot);
        assertEquals(Habit.values().length, school("MY_ROBOT", Map.of("looking", false)).get("habits").size());
        assertEquals("ILLEGAL_ACTION", refused("Bo", "SET_HABIT", Map.of("deck", "Dimir Parfait", "habit", "ATTACKS", "way", "MORE")).code());
        assertEquals("ILLEGAL_ACTION", refused("anna", "SET_HABIT", Map.of("deck", "Another", "habit", "ATTACKS", "way", "MORE")).code());
        assertEquals("ILLEGAL_ACTION", refused("anna", "SET_HABIT", Map.of("deck", "Dimir Parfait", "habit", "COUNTERS", "way", "MORE")).code());
        school("SET_HABIT", Map.of("deck", "Dimir Parfait", "habit", "ATTACKS", "way", "MORE"));
        school("SET_HABIT", Map.of("deck", "Dimir Parfait", "habit", "PACE", "way", "MORE"));
        startServerWith(robot);
        assertEquals("{\"Dimir Parfait\":{\"ATTACKS\":\"MORE\",\"PACE\":\"MORE\"}}", school("MY_ROBOT", Map.of("looking", false)).get("ways").toString());
        GameRoom room = startOwn(robot);
        playOn(room);
        assertTrue(room.isFinished());
        assertEquals("{\"Dimir Parfait\":{\"ATTACKS\":\"MORE\"}}", school("SET_HABIT", Map.of("deck", "Dimir Parfait", "habit", "PACE", "way", "USUAL")).get("ways").toString());
    }

    @Test
    void theOwnRobotCanPlayTheDecksItsOwnerHasSaved(@TempDir Path folder) throws IOException {
        SharedDeck red = DECKS.stream().filter(deck -> !deck.name().equals("Grixis Tempo Flying") && deck.rulesets().contains(Ruleset.SWEDISH)).findFirst().orElseThrow();
        savedDecks.add(new org.osswe.mtg.deck.DeckLibrary.SavedDeck(UUID.randomUUID(), "My own", red.main(), red.sideboard(), red.rulesets(), null, List.of()));
        savedDecks.add(new org.osswe.mtg.deck.DeckLibrary.SavedDeck(UUID.randomUUID(), "Not ready", Map.of("Forest", 3), Map.of(), List.of(), "Too few cards", List.of()));
        OwnRobot robot = annasRobot(folder);
        startServerWith(robot);
        assertEquals("[\"My own\"]", school("MY_ROBOT", Map.of("looking", false)).get("savedDecks").toString());
        assertEquals("ILLEGAL_ACTION", refused("anna", "ROBOT_DECK", Map.of("deck", "Not ready")).code());
        assertEquals("My own", school("ROBOT_DECK", Map.of("deck", "My own")).get("deck").asString());
        GameRoom room;
        do {
            room = startOwn(robot);
            assertTrue(plays(room, robot.name(), new OwnRobot.Known(red, DeckAdvice.NONE)));
            startServerWith(robot);
            room = lobby.roomOf("anna").orElseThrow();
            playOn(room);
            robotActs();
        } while (isDrawn(room, robot));
        assertEquals("My own", lastDeckOf(robot, room));
        Map<String, Integer> winter = new HashMap<>(robot.decks().getFirst().deck().main());
        winter.put("Badlands", 1);
        savedDecks.add(new org.osswe.mtg.deck.DeckLibrary.SavedDeck(UUID.randomUUID(), "Winter", winter, Map.of(), List.of(Ruleset.SWEDISH), null, List.of()));
        assertEquals("Winter", school("ROBOT_DECK", Map.of("deck", "Winter")).get("deck").asString());
        dispatcher.tellNews(this::push);
        do {
            room = startOwn(robot);
            playOn(room);
            robotActs();
        } while (isDrawn(room, robot));
        assertNotEquals(robot.decks().getFirst().advice().stops(), room.view(robot.name()).automation().stops(), "Every deck has concepts of its own");
        assertEquals("Winter", lastDeckOf(robot, room));
        savedDecks.clear();
        dispatcher.tellNews(this::push);
        assertTrue(school("MY_ROBOT", Map.of("looking", false)).get("deck").isNull(), "It is gone, so it goes on with its own");
        assertTrue(plays(startOwn(robot), robot.name(), robot.decks().getFirst()));
    }

    @Test
    void theOwnRobotSitsAtTheDraftTableAndPlaysItsOwnerFirst(@TempDir Path folder) throws IOException {
        OwnRobot robot = annasRobot(folder);
        startServerWith(robot);
        draftAlone(4, 1);
        assertTrue(draft().get("players").valueStream().anyMatch(seat -> seat.get("name").asString().equals(robot.name())));
        assertTrue(lobby.robotsAtDrafts().contains(robot.name()));
        assertEquals("ILLEGAL_ACTION", refused("Bo", "CHALLENGE", Map.of("player", robot.name(), "bestOf", 1, "ruleset", Ruleset.SWEDISH)).code());
        assertEquals(Optional.empty(), send("READY_FOR_MATCH", null, null, null));
        GameRoom room = lobby.roomOf("anna").orElseThrow();
        assertEquals(Set.of("anna", robot.name()), Set.copyOf(room.players()));
        playOn(room);
        dispatcher.tellNews(this::push);
        robotsFinishTheRound(1);
        assertEquals(2, playing().get("round").asInt());
        assertTrue(playing().get("matches").valueStream().noneMatch(match -> match.toString().contains("anna") && match.toString().contains(robot.name())), "Then it is somebody else's turn");
        assertEquals("A deck from a draft", school("MY_ROBOT", Map.of("looking", false)).get("results").get(0).get("deck").asString());
        assertEquals(Optional.empty(), send("LEAVE_DRAFT", null, null, null));
        dispatcher.tellNews(this::push);
        assertEquals(List.of(), lobby.robotsAtDrafts());
        assertFalse(startOwn(robot).isFinished(), "It is free for other games again");
    }

    @Test
    void theOwnRobotStaysWhereItIsWhenItPlaysAlready(@TempDir Path folder) throws IOException {
        OwnRobot robot = OwnRobot.proxy13(Files.writeString(folder.resolve("dimir.txt"), LIST), DECKS);
        startServerWith(new OwnRobot(robot.key(), robot.name(), "Bo", robot.decks()));
        startOwn(robot);
        connect("Bo", true);
        lobby.openDraft("Bo", new org.osswe.mtg.draft.DraftTable.Options(4, true, false, 1));
        lobby.startDraft("Bo");
        dispatcher.tellNews(this::push);
        assertTrue(latest.get("Bo").get("DRAFT").get("payload").get("players").valueStream().noneMatch(seat -> seat.get("name").asString().equals(robot.name())));
        assertFalse(lobby.robotsAtDrafts().contains(robot.name()));
    }

    @Test
    void onlyTheOwnerOfARobotCanUseItsPicture(@TempDir Path folder) throws IOException {
        startServerWith(annasRobot(folder));
        connect("Bo", true);
        Map<String, Object> profile = Map.of("hidden", false, "avatar", Profiles.SPELLSLINGER);
        assertEquals("INVALID_PAYLOAD", refused("Bo", "SET_PROFILE", profile).code());
        assertEquals("INVALID_PAYLOAD", refused("anna", "SET_PROFILE", Map.of("hidden", false, "avatar", Profiles.GRID_KEEPER)).code(), "That robot is not hers");
        assertEquals(Optional.empty(), send("SET_PROFILE", null, null, profile));
        dispatcher.tellNews(this::push);
        JsonNode seen = latest.get("Bo").get("LOBBY").get("payload").get("players");
        for (String name : List.of("anna", "Robot Spellslingerx13")) {
            assertTrue(seen.valueStream().anyMatch(player -> player.get("name").asString().equals(name) && player.get("avatar").asString("").equals(Profiles.SPELLSLINGER)), name);
        }
        assertTrue(seen.valueStream().anyMatch(player -> player.get("avatar").asString("").equals("brassjaw")), "The others look as before");
    }

    @Test
    void theRobotNeverClaimsAWinFromAnOwnerWhoIsThere(@TempDir Path folder) throws IOException {
        OwnRobot robot = annasRobot(folder);
        startServerWith(robot);
        GameRoom room = startOwn(robot);
        List<PlayerDecision> refused = new ArrayList<>();
        while (!room.waitsFor("anna") || room.view("anna").turn() < 3) if (room.waitsFor("anna")) annaActs(room, refused); else robotActs();
        for (int i = 0; i < 60; i++) { now = now.plusSeconds(60); robots.act(); }
        assertFalse(room.isFinished());
        connect("anna", false);
        for (int i = 0; i < 30; i++) { now = now.plusSeconds(60); robots.act(); }
        assertTrue(room.isFinished(), "But it does not wait for somebody who has left");
    }

    @Test
    void aMistakeInTheListIsToldAtOnce(@TempDir Path folder) throws IOException {
        Path nonsense = Files.writeString(folder.resolve("nonsense.txt"), LIST + "Relic Barrier four\n"), illegal = Files.writeString(folder.resolve("illegal.txt"), LIST + "4 Ancestral Recall\n");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> OwnRobot.proxy13(nonsense, DECKS)).getMessage().contains("Relic Barrier four"));
        assertThrows(RuntimeException.class, () -> OwnRobot.proxy13(illegal, DECKS));
        assertThrows(IllegalArgumentException.class, () -> OwnRobot.proxy13(folder.resolve("missing.txt"), DECKS));
    }

    private JsonNode draft() { return latest.get("anna").get("DRAFT").get("payload"); }

    private JsonNode playing() { return draft().get("playing"); }

    /** Anna takes the first card of every pack, and lets the server build her deck. */
    private void draftAlone(int seats, int bestOf) {
        assertEquals(Optional.empty(), send("OPEN_DRAFT", null, null, Map.of("seats", seats, "withPower", true, "strong", true, "bestOf", bestOf)));
        assertEquals(Optional.empty(), send("START_DRAFT", null, null, null));
        while (draft().get("phase").asString().equals("DRAFTING")) {
            assertEquals(Optional.empty(), send("PICK", null, null, Map.of("card", draft().get("picking").get("cards").get(0).asString())));
        }
        assertEquals("BUILDING", draft().get("phase").asString());
        now = now.plus(org.osswe.mtg.draft.DraftTable.BUILDING);
        dispatcher.tellNews(this::push);
        assertEquals("PLAYING", draft().get("phase").asString());
    }

    private void playDraftRound() {
        assertEquals(Optional.empty(), send("READY_FOR_MATCH", null, null, null));
        GameRoom room = lobby.roomOf("anna").orElseThrow();
        assertFalse(room.isFinished(), "Nobody waits for a robot");
        while (true) {
            playOn(room);
            if (room.isOver()) break;
            GameView.SideboardingView cards = room.view("anna").match().sideboarding();
            send("SIDEBOARD", room.gameId(), null, Map.of("deck", cards.main(), "sideboard", cards.sideboard()));
            robotActs();
            dispatcher.tellNews(this::push);
            room = lobby.roomOf("anna").orElseThrow();
        }
        dispatcher.tellNews(this::push);
    }

    private void robotsFinishTheRound(int round) {
        for (int i = 0; draft().get("phase").asString().equals("PLAYING") && playing().get("round").asInt() == round; i++) {
            assertTrue(i < 2_000, () -> "The round never ends: " + playing());
            robotActs();
            dispatcher.tellNews(this::push);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 8})
    void somebodyCanPlayAWholeDraftAgainstRobots(int seats) {
        startServer(2);
        draftAlone(seats, seats == 8 ? 1 : 3);
        int rounds = playing().get("rounds").asInt();
        assertEquals(seats == 2 ? 1 : 3, rounds);
        for (int round = 1; round <= rounds; round++) {
            assertEquals(round, playing().get("round").asInt());
            assertEquals((seats + 1) / 2, playing().get("matches").size());
            boolean plays = playing().get("matches").valueStream().noneMatch(match -> match.get("one").asString().equals("anna") && match.get("two").isNull());
            if (plays) playDraftRound();
            robotsFinishTheRound(round);
        }
        assertEquals("OVER", draft().get("phase").asString());
        JsonNode standings = playing().get("standings");
        assertEquals(seats, standings.size());
        for (JsonNode one : standings) assertEquals(rounds, one.get("wins").asInt() + one.get("draws").asInt() + one.get("losses").asInt());
        assertEquals(List.of(), lobby.robotsAtDrafts());
        assertEquals(List.of("FREE", "FREE"), online().valueStream().map(player -> player.get("status").asString()).toList(), "Only the robots of the lobby are shown there");
    }

    /** The robots at a table are not those that everybody can challenge, and not those at another table. */
    @Test
    void everyRobotSitsInOnePlace() {
        startServer(2);
        connect("Bo", true);
        draftAlone(4, 1);
        Set<String> names = new HashSet<>(List.of("Robot 1", "Robot 2"));
        draft().get("players").valueStream().filter(seat -> seat.get("robot").asBoolean() && !seat.get("ghost").asBoolean()).forEach(seat -> {
            assertTrue(names.add(seat.get("name").asString()));
            assertTrue(seat.get("ready").asBoolean() && seat.get("connected").asBoolean());
        });
        lobby.openDraft("Bo", new org.osswe.mtg.draft.DraftTable.Options(4, true, false, 1));
        lobby.startDraft("Bo");
        dispatcher.tellNews(this::push);
        latest.get("Bo").get("DRAFT").get("payload").get("players").valueStream().filter(seat -> seat.get("robot").asBoolean() && !seat.get("ghost").asBoolean())
                .forEach(seat -> assertTrue(names.add(seat.get("name").asString())));
        assertEquals(8, names.size());
        assertEquals(0, lobby.activity().started(), "A game between robots is not counted");
    }

    @Test
    void aDraftAgainstRobotsGoesOnAfterARestartAndEndsWhenEverybodyLeaves() {
        startServer(2);
        draftAlone(4, 1);
        assertEquals(Optional.empty(), send("READY_FOR_MATCH", null, null, null));
        assertEquals(2, lobby.robotsAtDrafts().size() - 1, "One plays Anna, and two play each other");
        assertEquals(3, saved.size());
        GameRoom between = lobby.robotsAtDrafts().stream().map(robot -> lobby.roomOf(robot).orElseThrow()).filter(room -> !room.players().contains("anna")).findFirst().orElseThrow();
        byte[] beginning = saved.get(between.gameId());
        Map<UUID, byte[]> before = new HashMap<>(saved);
        robots.act();
        assertTrue(between.isFinished() ? !saved.containsKey(between.gameId()) : saved.get(between.gameId()) == beginning, "Only the beginning and the end are saved");
        saved.putAll(before);
        startServer(2);
        dispatcher.tellNews(this::push);
        assertEquals(3, lobby.robotsAtDrafts().size());
        GameRoom room = lobby.roomOf("anna").orElseThrow();
        String opponent = room.players().stream().filter(name -> !name.equals("anna")).findFirst().orElseThrow();
        assertEquals(opponent, room.view("anna").players().getLast().name());
        assertEquals("brassjaw", room.view("anna").players().getLast().avatar());
        assertEquals(Optional.empty(), send("CONCEDE", room.gameId(), null, null));
        assertEquals(Optional.empty(), send("LEAVE_DRAFT", null, null, null));
        dispatcher.tellNews(this::push);
        assertEquals(List.of(), lobby.robotsAtDrafts());
        assertTrue(saved.isEmpty(), "Nothing is kept of a table that nobody sits at");
    }

    @Test
    void aRobotGivesTheOpponentTimeToSeeWhatItDoes() {
        startServer(1);
        GameRoom room = start(1, Ruleset.SWEDISH, DECKS.get(1));
        List<PlayerDecision> refused = new ArrayList<>();
        while (room.view("anna").players().getLast().battlefield().isEmpty()) {
            if (room.waitsFor("anna")) annaActs(room, refused);
            else robotActs();
        }
        long revision = room.view("anna").revision();
        for (int i = 0; i < 10; i++) robots.act();
        assertEquals(revision, room.view("anna").revision());
    }

    private static final String GUEST = "Guest 1234";

    private Optional<ServerMessage> guestSends(String type, UUID game, Object payload) {
        return dispatcher.dispatch(GUEST, new ClientCommand(type, UUID.randomUUID(), game, null, payload == null ? null : json.valueToTree(payload)), this::push);
    }

    private GameRoom guestPlays() {
        dispatcher.decks(decks);
        connect(GUEST, true);
        assertEquals(Optional.empty(), guestSends("TRY_ROBOT", null, Map.of()));
        return lobby.roomOf(GUEST).orElseThrow();
    }

    @Test
    void aGuestPlaysARobotOfTheirOwn() {
        startServer(1);
        GameRoom room = guestPlays();
        String robot = room.players().stream().filter(name -> !name.equals(GUEST)).findFirst().orElseThrow();
        assertEquals("Robot 2", robot);
        // Robot 1 is still free for Anna, and the robot of the guest is not in her list.
        assertEquals(1, online().size());
        assertEquals("FREE", online().get(0).get("status").asString());
        for (int time = 0; time < 40 && !(room.waitsFor(GUEST) && room.view(GUEST).phase().toString().equals("OPENING_HANDS")); time++) robotActs();
        assertTrue(room.isDealt());
        assertEquals("ILLEGAL_ACTION", guestSends("TRY_ROBOT", null, Map.of()).orElseThrow().code());
        assertEquals(Optional.empty(), guestSends("CONCEDE", room.gameId(), null));
        assertEquals(robot, room.winner().orElseThrow());
        // And once more, with a deck they choose.
        SharedDeck wanted = decks.getLast();
        assertEquals(Optional.empty(), guestSends("TRY_ROBOT", null, Map.of("deck", wanted.id())));
        assertNotEquals(room.gameId(), lobby.roomOf(GUEST).orElseThrow().gameId());
    }

    @Test
    void aGuestCanOnlyPlayTheRobotAndSeesNobody() {
        startServer(1);
        dispatcher.decks(decks);
        connect(GUEST, true);
        JsonNode seen = latest.get(GUEST).get("LOBBY").get("payload");
        assertTrue(seen.get("guest").asBoolean());
        assertEquals(0, seen.get("players").size());
        assertFalse(json.writeValueAsString(latest.get(GUEST)).contains("anna"));
        for (String command : List.of("CHALLENGE", "ACCEPT_CHALLENGE", "CREATE_GAME", "JOIN_GAME", "FIND_MATCH", "OPEN_DRAFT", "JOIN_DRAFT", "SET_PROFILE", "UNLOCK_SLEEVE", "MY_ROBOT", "NOTE_ROBOT", "CHOOSE_DECK", "INVITE_TO_DRAFT")) {
            assertEquals("NEEDS_ACCOUNT", guestSends(command, null, Map.of("player", "anna")).orElseThrow().code(), command);
        }
        assertFalse(json.writeValueAsString(latest.get("anna")).contains(GUEST));
        assertEquals("ILLEGAL_ACTION", send("CHALLENGE", null, null, Map.of("player", GUEST)).orElseThrow().code());
        assertEquals("ILLEGAL_ACTION", send("TRY_ROBOT", null, null, Map.of()).orElseThrow().code());
    }

    @Test
    void onlySoManyGuestsPlayAtTheSameTime() {
        startServer(0);
        lobby.guests(1);
        GameRoom room = guestPlays();
        connect("Guest 2", true);
        ClientCommand asks = new ClientCommand("TRY_ROBOT", UUID.randomUUID(), null, null, json.valueToTree(Map.of()));
        assertFalse(lobby.hasRoomForGuest());
        assertEquals(GameLobby.NO_ROOM_FOR_GUEST, dispatcher.dispatch("Guest 2", asks, this::push).orElseThrow().message());
        assertEquals(Optional.empty(), guestSends("CONCEDE", room.gameId(), null));
        assertEquals(Optional.empty(), dispatcher.dispatch("Guest 2", asks, this::push));
    }

    /** The robot claims the win when the guest has been gone too long, and then the game is not kept. */
    @Test
    void nothingIsLeftOfAGuestWhoGoesAway() {
        startServer(0);
        GameRoom room = guestPlays();
        for (int time = 0; time < 10; time++) robotActs();
        assertTrue(saved.containsKey(room.gameId()));
        connect(GUEST, false);
        assertEquals(new Usage.Activity(Set.of("anna"), 1, 0, 0, 1), lobby.activity());
        for (int minute = 0; minute < 20 && lobby.roomOf(GUEST).isPresent(); minute++) {
            now = now.plus(Duration.ofMinutes(1));
            robotActs();
            dispatcher.tellNews(this::push);
        }
        assertTrue(room.isOver());
        assertTrue(lobby.roomOf(GUEST).isEmpty());
        assertTrue(saved.isEmpty());
    }
}
