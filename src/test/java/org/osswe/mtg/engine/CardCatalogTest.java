package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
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
            "fear", "unblockable", "attacks_despite_defender",
            ArtifactRulesEngine.WINTER_ORB, ArtifactRulesEngine.HOWLING_MINE, ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT,
            TriggeredAbilities.DAMAGE_WHEN_OPPONENT_DRAWS, TriggeredAbilities.DAMAGE_WHEN_TAPPED,
            TriggeredAbilities.UPKEEP_DAMAGE_ABOVE_FOUR_CARDS, TriggeredAbilities.UPKEEP_DESTROY_CHOSEN_CREATURE,
            TriggeredAbilities.ENTERS_TAP_ENCHANTED, TriggeredAbilities.AGAINST_ARABIAN_NIGHTS, TriggeredAbilities.ARABIAN_NIGHTS,
            ArtifactRulesEngine.ENCHANTED_STAYS_TAPPED, ManaAbility.LIKE_OPPONENTS_LANDS,
            SpellEngine.ENTERS_AS_COPY_OF_ARTIFACT, RulesSequencer.SKIP_UNTAP_STEPS);

    private final RulesSequencer sequencer = new RulesSequencer();

    static Stream<String> spells() {
        return CATALOG.all().stream().filter(card -> !card.isLand()).map(CardDefinition::name);
    }

    @Test
    void cardsCombineDataAndAbilities() {
        assertEquals(380, CATALOG.all().size());
        CardDefinition wall = CATALOG.find("Wall of Swords").orElseThrow();
        assertEquals(4, wall.manaCost().manaValue());
        assertEquals("Creature — Wall", wall.typeLine());
        assertEquals("3/5", wall.power() + "/" + wall.toughness());
        assertEquals(Set.of("W"), wall.colors());
        assertEquals(Set.of("defender", "flying"), wall.abilities());
        assertTrue(CATALOG.find("Not A Card").isEmpty());
    }

    /** City in a Bottle needs to know these names. The list comes from the oldest printing of each card in the Scryfall data. */
    @Test
    void cardsFromArabianNightsAreMarked() throws Exception {
        String names = new String(getClass().getResourceAsStream("/arabian-nights-names.json").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        for (CardDefinition card : CATALOG.all()) {
            assertEquals(names.contains("\"" + card.name() + "\""), card.abilities().contains(TriggeredAbilities.ARABIAN_NIGHTS), card.name());
        }
    }

    /** A misspelled key would otherwise leave a card without its ability and nothing would report it. */
    @Test
    void everyAbilityKeyIsKnownToTheEngine() {
        for (CardDefinition card : CATALOG.all()) {
            for (String key : card.abilities()) {
                assertTrue(isKnown(key), card.name() + ": " + key);
            }
        }
    }

    private static boolean isKnown(String key) {
        String filter = "[a-zA-Z_=<>0-9 |]+", size = "[+-]\\d+/[+-]\\d+";
        String word = key.split("[:=]")[0], rest = key.substring(Math.min(key.length(), word.length() + 1));
        return switch (word) {
            case "enchanted_ability" -> isKnown(rest);
            case "all_ability", "all_lose" -> isKnown(rest.substring(0, rest.lastIndexOf(':'))) && rest.substring(rest.lastIndexOf(':') + 1).matches(filter);
            case "all_pt", "pt_while" -> rest.matches(size + ":" + filter);
            case "count_pt" -> rest.matches("(\\d+\\+)?[n0-9]/(\\d+\\+)?n:" + filter);
            case "upkeep" -> rest.matches("(you|opponent|each|enchanted):(damage|gain):(\\d+|(above|below)\\d+|count=" + filter + ")");
            case "sacrifice_with", "sacrifice_without", "attack_needs", "cannot_attack", "cannot_block", "blocked_only_by", "not_blocked_by",
                 "no_damage_from" -> rest.matches(filter);
            default -> key.matches("rampage_\\d|protection_[WUBRG]|landwalk_(can_be_blocked_)?(plains|island|swamp|mountain|forest|desert|legendary)")
                        || KEYS_WITHOUT_ARGUMENTS.contains(key) || SpellAbility.of(Set.of(key)).isPresent()
                        || key.matches("mana_tap(_sacrifice)?:[WUBRGC]+(\\|[WUBRGC]+)*")
                        || ActivatedAbility.isKey(key) && ActivatedAbility.parse(key) != null
                        || TriggeredAbilities.asksForPayment(key) && !ManaCost.parse(key.split(":")[1]).equals(ManaCost.zero())
                        || key.matches("enchanted_pt:" + size);
        };
    }

    @ParameterizedTest
    @MethodSource("spells")
    void everySpellCanBeCastAndResolves(String name) {
        CardDefinition card = CATALOG.find(name).orElseThrow();
        assertTrue(SpellEngine.isSupported(card));
        int cast = castAtEveryTarget(card, null);
        // Some spells need a certain spell on the stack.
        for (String other : List.of("Hill Giant", "Air Elemental", "Terror", "Giant Growth", "Mox Pearl")) {
            if (cast == 0 && card.typeLine().startsWith("Instant")) cast = castAtEveryTarget(card, other);
        }
        assertTrue(cast > 0, "No legal way to cast " + name);
    }

    /** @param other a spell to cast first in the main phase; null for the declare blockers step, or an empty stack for a sorcery */
    private int castAtEveryTarget(CardDefinition card, String other) {
        String name = card.name();
        TestTable t = new TestTable();
        for (String permanent : List.of("Wall of Swords", "Drudge Skeletons", "Prodigal Sorcerer", "Bad Moon", "Island")) {
            t.card(t.two, Zone.BATTLEFIELD, CATALOG.find(permanent).orElseThrow());
        }
        for (String dead : List.of("Mox Pearl", "Hill Giant")) t.card(t.one, Zone.GRAVEYARD, CATALOG.find(dead).orElseThrow());
        UUID first = other == null ? null : t.card(t.one, Zone.HAND, CATALOG.find(other).orElseThrow());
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
        if (first != null) {
            state = withMana(state, t.one);
            var definition = CATALOG.find(other).orElseThrow();
            ManaPool cost = state.players().get(t.one).manaPool().suggestPayment(definition.manaCost(), 0).orElseThrow();
            UUID target = definition.typeLine().startsWith("Instant") ? attacker : null;
            state = sequencer.castSpell(state, t.one, new CastRequest(first, target, 0, cost)).state();
        } else if (card.typeLine().startsWith("Instant")) {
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
            for (var choice = sequencer.pendingChoice(resolved.state()); choice.isPresent(); choice = sequencer.pendingChoice(resolved.state())) {
                resolved = sequencer.choose(resolved.state(), choice.get().playerId(),
                        choice.get().options().subList(0, Math.max(1, choice.get().minimum())));
            }
            assertTrue(resolved.events().stream().anyMatch(e -> e.type() == EventType.SPELL_RESOLVED), name);
        }
        return cast;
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
        for (int seed = 0; seed < 12; seed++) {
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
                if (commands % 25 == 0 && state.priority().isOpen()) assertCanActAgreesWithTryingEveryPool(state);
                EngineResult result = player.act(state);
                assertTrue(result.state().revision() > state.revision(), "Every change needs a new revision, seed " + seed);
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

    /** The quick answer must be the same as the slow one that tries all actions with every possible mana pool. */
    private void assertCanActAgreesWithTryingEveryPool(GameState state) {
        LegalChoices choices = new LegalChoices(sequencer);
        PlayerId actor = state.priority().playerWithPriority().orElseThrow();
        Set<ManaPool> pools = choices.possiblePools(state, actor);
        // The slow way takes seconds on a table with many any-color sources.
        if (pools.size() > 40) return;
        boolean slow = pools.stream().anyMatch(pool -> {
            Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
            players.put(actor, players.get(actor).withManaPool(pool));
            return choices.actions(state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority()), actor)
                    .stream().anyMatch(action -> action.kind() != LegalChoices.ActionKind.ADD_MANA);
        });
        assertEquals(slow, choices.canAct(state, actor));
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
            deck.add(i < 12 ? lands.get(i % 2) : i < 17 ? CATALOG.find(List.of("Strip Mine", "Library of Alexandria", "City of Brass",
                    "Mishra's Factory", "Maze of Ith").get(i - 12)).orElseThrow() : pool.get(random.nextInt(pool.size())));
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
