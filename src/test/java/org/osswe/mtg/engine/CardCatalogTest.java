package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Checks that the card files and the engine fit together. */
class CardCatalogTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final List<String> BASIC_LANDS = List.of("Plains", "Island", "Swamp", "Mountain", "Forest");
    private static final Set<String> KEYS_WITHOUT_ARGUMENTS = Set.of(CombatEngine.FLYING, CombatEngine.REACH,
            CombatEngine.FIRST_STRIKE, CombatEngine.TRAMPLE, CombatEngine.VIGILANCE, CombatEngine.DEFENDER, CombatEngine.HASTE,
            ArtifactRulesEngine.WINTER_ORB, ArtifactRulesEngine.HOWLING_MINE, ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT,
            TriggeredAbilities.DAMAGE_WHEN_OPPONENT_DRAWS);

    private final RulesSequencer sequencer = new RulesSequencer();

    static Stream<String> spells() {
        return CATALOG.all().stream().filter(card -> !card.isLand()).map(CardDefinition::name);
    }

    @Test
    void cardsCombineDataAndAbilities() {
        assertEquals(98, CATALOG.all().size());
        CardDefinition wall = CATALOG.find("Wall of Swords").orElseThrow();
        assertEquals(4, wall.manaCost().manaValue());
        assertEquals("Creature — Wall", wall.typeLine());
        assertEquals("3/5", wall.power() + "/" + wall.toughness());
        assertEquals(Set.of("W"), wall.colors());
        assertEquals(Set.of("defender", "flying"), wall.abilities());
        assertTrue(CATALOG.find("Not A Card").isEmpty());
    }

    /** A misspelled key would otherwise leave a card without its ability and nothing would report it. */
    @Test
    void everyAbilityKeyIsKnownToTheEngine() {
        for (CardDefinition card : CATALOG.all()) {
            for (String key : card.abilities()) {
                assertTrue(KEYS_WITHOUT_ARGUMENTS.contains(key) || key.startsWith("spell:")
                        || key.matches("mana_tap(_sacrifice)?:[WUBRGC]+(\\|[WUBRGC]+)*")
                        || ActivatedAbility.isKey(key) && ActivatedAbility.parse(key) != null
                        || key.matches("enchanted_pt:[+-]\\d+/[+-]\\d+"), card.name() + ": " + key);
            }
        }
    }

    @ParameterizedTest
    @MethodSource("spells")
    void everySpellCanBeCastAndResolves(String name) {
        CardDefinition card = CATALOG.find(name).orElseThrow();
        assertTrue(SpellEngine.isSupported(card));
        TestTable t = new TestTable();
        UUID attacker = t.card(t.one, Zone.BATTLEFIELD, CATALOG.find("Grizzly Bears").orElseThrow());
        UUID blocker = t.card(t.two, Zone.BATTLEFIELD, CATALOG.find("Hill Giant").orElseThrow());
        t.card(t.two, Zone.BATTLEFIELD, CATALOG.find("Winter Orb").orElseThrow());
        t.card(t.two, Zone.BATTLEFIELD, CATALOG.find("Forest").orElseThrow());
        t.card(t.one, Zone.GRAVEYARD, CATALOG.find("Terror").orElseThrow());
        UUID bolt = t.card(t.one, Zone.HAND, CATALOG.find("Lightning Bolt").orElseThrow());
        UUID spell = t.card(t.one, Zone.HAND, card);
        t.library(t.one, 10);
        t.library(t.two, 10);
        GameState state = pass(pass(sequencer.start(t.state(1, GameStep.UNTAP)).state()));
        if (card.typeLine().startsWith("Instant")) {
            // During combat every kind of target exists: attacking, blocking, and a spell on the stack.
            state = pass(pass(pass(pass(state))));
            state = pass(pass(sequencer.choose(state, t.one, List.of(attacker)).state()));
            state = withMana(sequencer.declareBlockers(state, t.two, Map.of(blocker, attacker)).state(), t.one);
            state = sequencer.castSpell(state, t.one, new CastRequest(bolt, t.two.value(), 0, ManaPool.of("R"))).state();
        }
        state = withMana(state, t.one);
        int x = card.manaCost().xSymbols() > 0 ? 2 : 0;
        ManaPool payment = state.players().get(t.one).manaPool().suggestPayment(card.manaCost(), x).orElseThrow();
        int cast = 0;
        for (UUID target : RandomPlayer.possibleTargets(state)) {
            GameState onStack;
            try {
                onStack = sequencer.castSpell(state, t.one, new CastRequest(spell, target, x, payment)).state();
            } catch (GameRuleViolation illegalTarget) {
                continue;
            }
            cast++;
            EngineResult resolved = sequencer.pass(pass(onStack), t.two);
            var search = sequencer.pendingChoice(resolved.state());
            if (search.isPresent()) resolved = sequencer.choose(resolved.state(), t.one, search.get().options().subList(0, 1));
            assertTrue(resolved.events().stream().anyMatch(e -> e.type() == EventType.SPELL_RESOLVED), name);
        }
        assertTrue(cast > 0, "No legal way to cast " + name);
    }

    @Test
    void relicBarrierWithoutATargetIsRejected() {
        TestTable t = new TestTable();
        UUID barrier = t.card(t.one, Zone.BATTLEFIELD, CATALOG.find("Relic Barrier").orElseThrow());
        GameState state = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        assertThrows(GameRuleViolation.class, () -> sequencer.activateRelicBarrier(state, t.one, barrier, null));
    }

    /** Whole games between random two-color decks built only from the card files. */
    @Test
    void randomGamesWithRealCardsReachALegalEnd() {
        Set<String> resolved = new TreeSet<>();
        for (int seed = 0; seed < 8; seed++) {
            Random random = new Random(seed);
            TestTable table = new TestTable();
            fillDeck(table, table.one, random);
            fillDeck(table, table.two, random);
            GameState state = sequencer.start(table.state(1, GameStep.UNTAP)).state();
            Set<UUID> cards = state.cardInstances().keySet();
            RandomPlayer player = new RandomPlayer(sequencer, random);
            for (int commands = 0; state.status() == GameStatus.ACTIVE; commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                assertNotEquals(state.priority().isOpen(), sequencer.pendingChoice(state).isPresent(), "seed " + seed);
                EngineResult result = player.act(state);
                state = result.state();
                assertEquals(cards, state.cardInstances().keySet());
                for (EngineEvent event : result.events()) {
                    if (event.type() == EventType.SPELL_RESOLVED) {
                        UUID definition = state.cardInstances().get(event.cardInstanceId()).cardDefinitionId();
                        resolved.add(state.cardDefinitions().get(definition).name());
                    }
                }
            }
        }
        assertTrue(resolved.size() >= 40, "Too few different cards were played: " + resolved);
    }

    private static void fillDeck(TestTable table, PlayerId player, Random random) {
        List<CardDefinition> lands = new ArrayList<>(BASIC_LANDS.stream().map(name -> CATALOG.find(name).orElseThrow()).toList());
        Collections.shuffle(lands, random);
        lands = lands.subList(0, 2);
        Set<String> colors = new HashSet<>();
        for (CardDefinition land : lands) colors.add(List.of("W", "U", "B", "R", "G").get(BASIC_LANDS.indexOf(land.name())));
        List<CardDefinition> pool = CATALOG.all().stream()
                .filter(card -> !card.isLand() && colors.containsAll(card.colors())).toList();
        List<CardDefinition> deck = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            deck.add(i < 15 ? lands.get(i % 2) : i < 17 ? CATALOG.find(i == 15 ? "Strip Mine" : "Library of Alexandria").orElseThrow() : pool.get(random.nextInt(pool.size())));
        }
        Collections.shuffle(deck, random);
        for (int i = 0; i < deck.size(); i++) table.card(player, i < 7 ? Zone.HAND : Zone.LIBRARY, deck.get(i));
    }

    private static GameState withMana(GameState state, PlayerId player) {
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(player, players.get(player).withManaPool(new ManaPool(9, 9, 9, 9, 9, 9)));
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }

    private GameState pass(GameState state) {
        return sequencer.pass(state, state.priority().playerWithPriority().orElseThrow()).state();
    }
}
