package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

/** Two players who know nothing but the JSON messages. No server or network is started. */
class NetworkGameTest {
    private static final Map<String, Integer> DECK = Map.of("Mountain", 20, "Forest", 20, "Grizzly Bears", 4,
            "Hill Giant", 4, "Lightning Bolt", 4, "Giant Growth", 4, "Winter Orb", 4);

    private static final Set<String> KINDS = Set.of("KEEP_OR_MULLIGAN", "PUT_ON_BOTTOM", "PRIORITY", "DECLARE_ATTACKERS",
            "DECLARE_BLOCKERS", "ASSIGN_COMBAT_DAMAGE");
    private static final Set<String> ACTIONS = Set.of("PASS", "PLAY_LAND", "CAST", "ADD_MANA", "USE_ABILITY", "CHOOSE",
            "BLOCK", "ASSIGN_DAMAGE");

    private final JsonMapper json = JsonMapper.builder().build();
    private final GameCommandDispatcher dispatcher = new GameCommandDispatcher(new GameLobby(), json);
    private final Map<String, JsonNode> latest = new HashMap<>();
    private String gameId;

    /** Sends a command as JSON text, and returns the direct answer or null. */
    private JsonNode send(String player, String type, Object payload, Long revision) {
        Map<String, Object> command = new HashMap<>();
        command.put("type", type);
        command.put("commandId", UUID.randomUUID());
        command.put("gameId", gameId);
        command.put("expectedRevision", revision);
        command.put("payload", payload);
        ClientCommand parsed = json.readValue(json.writeValueAsString(command), ClientCommand.class);
        return dispatcher.dispatch(player, parsed, (to, message) -> latest.put(to, tree(message))).map(this::tree).orElse(null);
    }

    private JsonNode tree(ServerMessage message) { return json.readTree(json.writeValueAsString(message)); }

    private JsonNode view(String player) { return latest.get(player).get("payload").get("view"); }

    private JsonNode decide(String player, Map<String, ?> decision) {
        return send(player, "DECIDE", decision, view(player).get("revision").asLong());
    }

    private static void assertError(String code, JsonNode answer) {
        assertNotNull(answer, "Expected " + code);
        assertEquals("ERROR", answer.get("type").asString());
        assertEquals(code, answer.get("code").asString(), answer.toString());
    }

    private void start(Map<String, Integer> anna, Map<String, Integer> bo) {
        JsonNode created = send("anna", "CREATE_GAME", Map.of("deck", anna), null);
        assertEquals("GAME_CREATED", created.get("type").asString(), created.toString());
        gameId = created.get("gameId").asString();
        assertNull(send("bo", "JOIN_GAME", Map.of("deck", bo), null));
    }

    private String decider() { return view("anna").get("decision").isNull() ? "bo" : "anna"; }

    private static String other(String player) { return player.equals("anna") ? "bo" : "anna"; }

    private static List<String> ids(JsonNode cards) {
        return StreamSupport.stream(cards.spliterator(), false).map(card -> card.get("id").asString()).toList();
    }

    private static List<String> texts(JsonNode values) {
        return StreamSupport.stream(values.spliterator(), false).map(JsonNode::asString).toList();
    }

    @Test
    void joiningDealsBothHandsAndShowsEachPlayerOnlyTheirOwn() {
        start(DECK, DECK);
        for (String player : List.of("anna", "bo")) {
            JsonNode view = view(player);
            assertEquals("OPENING_HANDS", view.get("phase").asString());
            assertEquals(7, view.get("hand").size());
            assertEquals(player, view.get("players").get(0).get("name").asString());
            assertEquals(7, view.get("players").get(1).get("handSize").asInt());
        }
        assertHandsAreSecret();
        assertNotEquals(view("anna").get("decision").isNull(), view("bo").get("decision").isNull());
    }

    @Test
    void aBoltShowsWhereTheDamageGoesAndHowMuch() {
        start(Map.of("Mountain", 56, "Lightning Bolt", 4), Map.of("Mountain", 56, "Lightning Bolt", 4));
        for (int commands = 0; commands < 5_000 && view("anna").get("phase").asString().equals("PLAYING")
                || view("anna").get("phase").asString().equals("OPENING_HANDS"); commands++) {
            String player = decider();
            JsonNode view = view(player), decision = view.get("decision");
            if (decision.get("kind").asString().equals("PRIORITY")) {
                String opponent = view.get("players").get(1).get("id").asString();
                Optional<JsonNode> bolt = action(decision, "CAST");
                if (bolt.isPresent()) {
                    assertTrue(texts(bolt.get().get("targets")).contains(opponent));
                    accept(player, Map.of("action", "CAST", "cardId", bolt.get().get("cardId").asString(), "targetId", opponent));
                    assertEquals(List.of(opponent), texts(view(player).get("stack").get(0).get("targets")));
                    accept(player, Map.of("action", "PASS"));
                    accept(other(player), Map.of("action", "PASS"));
                    List<String> events = StreamSupport.stream(latest.get("anna").get("payload").get("events").spliterator(), false)
                            .map(e -> e.get("type").asString() + " " + e.get("targetId").asString("") + " " + e.get("amount").asInt()).toList();
                    assertTrue(events.contains("DAMAGE_DEALT " + opponent + " 3"), events.toString());
                    assertTrue(events.contains("LIFE_CHANGED  -3"), events.toString());
                    return;
                }
                boolean hasBolt = view.get("hand").toString().contains("Lightning Bolt");
                Optional<JsonNode> land = action(decision, "PLAY_LAND"), mana = action(decision, "ADD_MANA");
                if (land.isPresent()) accept(player, Map.of("action", "PLAY_LAND", "cardId", land.get().get("cardId").asString()));
                else if (hasBolt && mana.isPresent()) accept(player, Map.of("action", "ADD_MANA",
                        "cardId", mana.get().get("cardId").asString(), "mana", "R"));
                else accept(player, Map.of("action", "PASS"));
            } else {
                accept(player, simpleAnswer(decision, new Random(commands)));
            }
        }
        fail("No Lightning Bolt was cast");
    }

    @Test
    void wrongCommandsAreRejectedAndChangeNothing() {
        assertError("ILLEGAL_ACTION", send("anna", "JOIN_GAME", Map.of("deck", DECK), null, UUID.randomUUID()));
        assertError("INVALID_PAYLOAD", send("anna", "CREATE_GAME", Map.of("deck", Map.of("Mountain", 10)), null));
        assertError("INVALID_PAYLOAD", send("anna", "CREATE_GAME", null, null));
        assertEquals("NO_GAME", send("anna", "SYNC", null, null).get("type").asString());
        start(DECK, DECK);
        JsonNode before = send("anna", "SYNC", null, null).get("payload");
        String player = decider(), opponent = other(player);
        long revision = view(player).get("revision").asLong();

        assertError("ILLEGAL_ACTION", decide(opponent, Map.of("action", "KEEP")));
        assertError("ILLEGAL_ACTION", decide(player, Map.of("action", "PASS")));
        assertError("STALE_REVISION", send(player, "DECIDE", Map.of("action", "KEEP"), revision - 1));
        assertError("INVALID_PAYLOAD", send(player, "DECIDE", Map.of("action", "KEEP"), null));
        assertError("INVALID_PAYLOAD", decide(player, Map.of("action", "CHEAT")));
        assertError("INVALID_PAYLOAD", decide(player, Map.of("action", "PLAY_LAND")));
        assertError("INVALID_PAYLOAD", decide(player, Map.of("action", "CHOOSE", "cards", Arrays.asList((Object) null))));
        assertError("ILLEGAL_ACTION", send("eve", "DECIDE", Map.of("action", "KEEP"), revision));
        assertError("ILLEGAL_ACTION", send("eve", "CONCEDE", null, null));
        assertError("ILLEGAL_ACTION", send(player, "CREATE_GAME", Map.of("deck", DECK), null));
        assertError("UNKNOWN_COMMAND", send(player, "WIN", null, null));
        assertEquals(before, send("anna", "SYNC", null, null).get("payload"));
    }

    @Test
    void triesToUseTheOpponentsCardsRevealNothing() {
        start(DECK, DECK);
        accept(decider(), Map.of("action", "KEEP"));
        accept(decider(), Map.of("action", "KEEP"));
        String player = decider();
        Set<String> messages = new HashSet<>();
        for (String card : ids(view(other(player)).get("hand"))) {
            JsonNode answer = decide(player, Map.of("action", "CAST", "cardId", card));
            assertError("ILLEGAL_ACTION", answer);
            messages.add(answer.get("message").asString());
        }
        messages.add(decide(player, Map.of("action", "CAST", "cardId", UUID.randomUUID())).get("message").asString());
        assertEquals(1, messages.size(), messages.toString());
    }

    @Test
    void theWaitingPlayerCanConcedeAndStartAgain() {
        start(DECK, DECK);
        String loser = other(decider());
        assertNull(send(loser, "CONCEDE", null, null));
        for (String player : List.of("anna", "bo")) {
            assertEquals("FINISHED", view(player).get("phase").asString());
            assertTrue(view(player).get("decision").isNull());
            int winner = player.equals(loser) ? 1 : 0;
            assertEquals(view(player).get("players").get(winner).get("id"), view(player).get("winner"));
        }
        assertError("ILLEGAL_ACTION", send(loser, "CONCEDE", null, null));
        start(DECK, DECK);
        assertEquals("OPENING_HANDS", view("anna").get("phase").asString());
    }

    /**
     * Whole games with many different cards. Every offered choice must be accepted, hands must stay secret, and
     * a client that only follows the CARD_MOVED events must end up with the same cards as the view.
     */
    @Test
    void everyOfferedChoiceIsAcceptedInWholeGames() {
        Set<String> kinds = new TreeSet<>(), events = new TreeSet<>(), actions = new TreeSet<>();
        // Shuffles differ from run to run, so play until every kind of choice has been seen.
        for (int seed = 0; seed < 2 || seed < 25 && !(kinds.containsAll(KINDS) && actions.containsAll(ACTIONS)); seed++) {
            Random random = new Random(seed);
            latest.clear();
            gameId = null;
            start(deck(Set.of("R", "G"), "Mountain", "Forest"), deck(Set.of("W", "B"), "Plains", "Swamp"));
            Map<String, Set<String>> hands = new HashMap<>();
            for (String player : List.of("anna", "bo")) hands.put(player, new HashSet<>());
            follow(hands, events);
            for (int commands = 0; !view("anna").get("phase").asString().equals("FINISHED"); commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                String player = decider();
                JsonNode decision = view(player).get("decision");
                kinds.add(decision.get("kind").asString());
                Map<String, ?> answer = decision.get("kind").asString().equals("PRIORITY")
                        ? act(decision, random) : simpleAnswer(decision, random);
                actions.add(answer.get("action").toString());
                accept(player, answer);
                assertHandsAreSecret();
                follow(hands, events);
            }
        }
        assertTrue(kinds.containsAll(KINDS), kinds.toString());
        assertTrue(actions.containsAll(ACTIONS), actions.toString());
        assertTrue(events.containsAll(Set.of("CARD_MOVED", "DAMAGE_DEALT", "LIFE_CHANGED", "TAPPED", "UNTAPPED",
                "SPELL_CAST", "STEP_BEGAN", "PLAYER_LOST")), events.toString());
    }

    private void accept(String player, Map<String, ?> decision) {
        long revision = view(player).get("revision").asLong();
        JsonNode offered = view(player).get("decision");
        JsonNode answer = decide(player, decision);
        assertNull(answer, () -> decision + " was rejected: " + answer + " for " + offered);
        assertTrue(view(player).get("revision").asLong() > revision);
        assertEquals(view("anna").get("revision"), view("bo").get("revision"));
        assertFalse(latest.get(player).get("commandId").isNull());
        assertTrue(latest.get(other(player)).get("commandId").isNull());
    }

    private void assertHandsAreSecret() {
        for (String player : List.of("anna", "bo")) {
            String message = latest.get(player).toString();
            for (String card : ids(view(other(player)).get("hand"))) {
                assertFalse(message.contains(card), "A hidden card was sent to " + player);
            }
        }
    }

    private void follow(Map<String, Set<String>> hands, Set<String> types) {
        hands.forEach((player, hand) -> {
            String you = view(player).get("you").asString();
            for (JsonNode event : latest.get(player).get("payload").get("events")) {
                types.add(event.get("type").asString());
                if (!event.get("type").asString().equals("CARD_MOVED") || !event.get("playerId").asString().equals(you)) continue;
                String card = event.get("cardId").asString();
                if (event.get("from").asString().equals("HAND")) assertTrue(hand.remove(card), "Moved from hand twice");
                if (event.get("to").asString().equals("HAND")) assertTrue(hand.add(card), "Moved to hand twice");
            }
            assertEquals(new HashSet<>(ids(view(player).get("hand"))), hand);
        });
    }

    private static Optional<JsonNode> action(JsonNode decision, String kind) {
        return StreamSupport.stream(decision.get("actions").spliterator(), false)
                .filter(action -> action.get("kind").asString().equals(kind)).findFirst();
    }

    private static Map<String, ?> act(JsonNode decision, Random random) {
        List<JsonNode> actions = new ArrayList<>();
        decision.get("actions").forEach(actions::add);
        if (actions.isEmpty() || random.nextInt(6) == 0) return Map.of("action", "PASS");
        // Prefer using cards to filling the mana pool, so that games make progress.
        List<JsonNode> cards = actions.stream().filter(a -> !a.get("kind").asString().equals("ADD_MANA")).toList();
        JsonNode chosen = pick(cards.isEmpty() ? actions : cards, random);
        Map<String, Object> answer = new HashMap<>();
        answer.put("action", chosen.get("kind").asString());
        answer.put("cardId", chosen.get("cardId").asString());
        if (!chosen.get("targets").isEmpty()) answer.put("targetId", pick(texts(chosen.get("targets")), random));
        if (!chosen.get("maximumX").isNull()) answer.put("x", random.nextInt(chosen.get("maximumX").asInt() + 1));
        if (!chosen.get("mana").isNull()) answer.put("mana", chosen.get("mana").asString());
        return answer;
    }

    private static Map<String, ?> simpleAnswer(JsonNode decision, Random random) {
        List<String> options = new ArrayList<>(texts(decision.get("options")));
        Collections.shuffle(options, random);
        int minimum = decision.get("minimum").asInt(), maximum = decision.get("maximum").asInt();
        switch (decision.get("kind").asString()) {
            case "KEEP_OR_MULLIGAN" -> { return Map.of("action", random.nextInt(3) == 0 ? "MULLIGAN" : "KEEP"); }
            case "PUT_ON_BOTTOM" -> { return Map.of("action", "PUT_ON_BOTTOM", "cards", options.subList(0, minimum)); }
            case "DECLARE_BLOCKERS" -> {
                Map<String, String> blocks = new HashMap<>();
                for (Map.Entry<String, JsonNode> entry : decision.get("blocks").properties()) {
                    if (random.nextInt(3) > 0) blocks.put(entry.getKey(), pick(texts(entry.getValue()), random));
                }
                return Map.of("action", "BLOCK", "blocks", blocks);
            }
            case "ASSIGN_COMBAT_DAMAGE" -> {
                Map<String, Map<String, Integer>> damage = new HashMap<>();
                for (JsonNode division : decision.get("divisions")) damage.put(division.get("attackerId").asString(), divide(division));
                return Map.of("action", "ASSIGN_DAMAGE", "damage", damage);
            }
            default -> { return Map.of("action", "CHOOSE", "cards", options.subList(0, random.nextInt(minimum, maximum + 1))); }
        }
    }

    /** Lethal damage to each blocker in turn; what is left goes to the player with trample, or else to the last blocker. */
    private static Map<String, Integer> divide(JsonNode division) {
        Map<String, Integer> damage = new HashMap<>();
        int left = division.get("power").asInt();
        String last = null;
        for (Map.Entry<String, JsonNode> blocker : division.get("lethal").properties()) {
            last = blocker.getKey();
            int amount = Math.min(left, blocker.getValue().asInt());
            damage.put(last, amount);
            left -= amount;
        }
        damage.merge(division.get("tramplesOver").isNull() ? last : division.get("tramplesOver").asString(), left, Integer::sum);
        return damage;
    }

    private static <T> T pick(List<T> values, Random random) { return values.get(random.nextInt(values.size())); }

    /** One of every playable card in the colors. Cards that return permanents to a hand would make a hand card public. */
    private static Map<String, Integer> deck(Set<String> colors, String land, String otherLand) {
        Map<String, Integer> deck = CardCatalog.load().all().stream()
                .filter(card -> !card.isLand() && colors.containsAll(card.colors()))
                .filter(card -> card.abilities().stream().noneMatch(key -> key.contains("return_to_hand")))
                .collect(Collectors.toMap(card -> card.name(), card -> 1));
        int lands = Math.max(12, (60 - deck.size() + 1) / 2);
        deck.put(land, lands);
        deck.put(otherLand, lands);
        return deck;
    }

    private JsonNode send(String player, String type, Object payload, Long revision, UUID game) {
        String previous = gameId;
        gameId = game.toString();
        try {
            return send(player, type, payload, revision);
        } finally {
            gameId = previous;
        }
    }
}
