package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The shared decks play against each other. The players choose at random, so the results say nothing about how good a deck is. */
class SharedDecksGamesTest {
    private final RulesSequencer sequencer = new RulesSequencer();

    /** Each pair plays once. More games can be played with {@code -Dosswe.games=<count> -Dosswe.firstSeed=<seed>}. */
    @Test
    void everyPairOfSharedDecksReachesALegalEnd() throws IOException { playAll(decks("/decks/shared-decks.json", CardCatalog.load(), Ruleset.SWEDISH), 1); }

    /** There are few of these decks, so each pair plays several games. */
    @Test
    void thePremodernDecksReachALegalEnd() throws IOException { playAll(decks("/decks/premodern-decks.json", CardCatalog.load(true), Ruleset.PREMODERN), 20); }

    /** Five decks that have every card of Fallen Empires between them. */
    @Test
    void theDecksOfFallenEmpiresReachALegalEnd() throws IOException { playAll(decks("/fallen-empires-decks.json", CardCatalog.load(), Ruleset.ATLANTIC), 1); }

    private void playAll(Map<String, List<CardDefinition>> decks, int each) {
        List<String> names = List.copyOf(decks.keySet());
        List<List<String>> pairs = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) for (int j = i + 1; j < names.size(); j++) pairs.add(List.of(names.get(i), names.get(j)));
        int first = Integer.getInteger("osswe.firstSeed", 0), games = Integer.getInteger("osswe.games", each * pairs.size());
        Map<String, Integer> results = new TreeMap<>();
        for (int seed = first; seed < first + games; seed++) {
            List<String> pair = pairs.get(seed % pairs.size());
            // Each deck of a pair begins every second time.
            if (seed / pairs.size() % 2 == 1) pair = pair.reversed();
            Set<PlayerId> losers = new HashSet<>();
            TestTable table = new TestTable();
            Random random = new Random(seed);
            deal(table, table.one, decks.get(pair.get(0)), random);
            deal(table, table.two, decks.get(pair.get(1)), random);
            int turns = play(table, random, seed + " " + pair, losers);
            String winner = losers.size() != 1 ? "draw" : losers.contains(table.one) ? pair.get(1) : pair.get(0);
            results.merge("RESULT|" + String.join("|", pair.stream().sorted().toList()) + "|" + winner, 1, Integer::sum);
            results.merge("TURNS", turns, Integer::sum);
        }
        results.forEach((result, count) -> System.out.println(result + "|" + count));
    }

    private int play(TestTable table, Random random, String game, Set<PlayerId> losers) {
        GameState state = sequencer.start(table.state(1, GameStep.UNTAP)).state();
        Set<UUID> cards = state.cardInstances().keySet();
        RandomPlayer player = new RandomPlayer(sequencer, random);
        for (int commands = 0; state.status() == GameStatus.ACTIVE; commands++) {
            assertTrue(commands < 20_000, "Game did not end: " + game);
            assertNotEquals(state.priority().isOpen(), sequencer.pendingChoice(state).isPresent(), game);
            EngineResult result;
            try {
                result = player.act(state);
            } catch (RuntimeException broken) {
                throw new AssertionError("Game " + game + ", command " + commands + ", stack " + state.stack().stream().map(StackObject::abilityKey).toList(), broken);
            }
            assertTrue(result.state().revision() > state.revision(), "Every change needs a new revision: " + game);
            state = result.state();
            Set<UUID> without = new HashSet<>(state.cardInstances().keySet());
            state.cardInstances().values().stream().filter(CardInstance::token).map(CardInstance::instanceId).forEach(without::remove);
            assertEquals(cards, without, game);
            result.events().stream().filter(event -> event.type() == EventType.PLAYER_LOST).forEach(event -> losers.add(new PlayerId(event.playerId())));
        }
        assertFalse(losers.isEmpty(), "The game ended without a loser: " + game);
        return state.turnNumber();
    }

    private static void deal(TestTable table, PlayerId player, List<CardDefinition> cards, Random random) {
        List<CardDefinition> deck = new ArrayList<>(cards);
        Collections.shuffle(deck, random);
        for (int i = 0; i < deck.size(); i++) table.card(player, i < 7 ? Zone.HAND : Zone.LIBRARY, deck.get(i));
    }

    private static Map<String, List<CardDefinition>> decks(String file, CardCatalog catalog, Ruleset ruleset) throws IOException {
        Map<String, List<CardDefinition>> decks = new LinkedHashMap<>();
        try (InputStream input = SharedDecksGamesTest.class.getResourceAsStream(file)) {
            for (JsonNode deck : JsonMapper.shared().readTree(input)) {
                Map<String, Integer> counts = new TreeMap<>();
                deck.get("main").properties().forEach(card -> counts.put(card.getKey(), card.getValue().asInt()));
                decks.put(deck.get("name").asString(), DeckList.of(catalog, ruleset, counts, Map.of()).deck(catalog).cards());
            }
        }
        return decks;
    }
}
