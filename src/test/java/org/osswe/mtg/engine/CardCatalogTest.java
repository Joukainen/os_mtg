package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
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
        return CATALOG.all().stream().filter(card -> !card.isLand() && !card.abilities().contains(Deck.ONLY_FOR_ANTE)).map(CardDefinition::name);
    }

    @Test
    void cardsCombineDataAndAbilities() {
        assertEquals(883 + 102, CATALOG.all().size());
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

    /** The same for Golgothian Sylex and Antiquities. */
    @Test
    void cardsFromAntiquitiesAreMarked() throws Exception {
        String names = new String(getClass().getResourceAsStream("/antiquities-names.json").readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        for (CardDefinition card : CATALOG.all()) {
            assertEquals(names.contains("\"" + card.name() + "\""), card.abilities().contains("originally_antiquities"), card.name());
        }
    }

    /** A misspelled key would otherwise leave a card without its ability and nothing would report it. */
    @Test
    void everyAbilityKeyIsKnownToTheEngine() {
        for (CardDefinition card : CardCatalog.load(true).all()) {
            for (String key : card.abilities()) {
                assertTrue(isKnown(key), card.name() + ": " + key);
            }
        }
    }

    private static final Set<String> MORE_KEYS_WITHOUT_ARGUMENTS = Set.of("shadow", "flash", "no_maximum_hand_size_for_anyone", "stays_tapped", "may_stay_tapped", "no_maximum_hand_size", "enters_tapped",
            "cannot_attack", "cannot_block", "must_attack", "no_attack_tap", "attacks_with_haste", "no_wall_targets", "cannot_be_stolen", "control_enchanted",
            "indestructible", "always_regenerates", "shroud", "no_spell_targets", "no_aura_targets", "no_other_auras", "cannot_be_enchanted",
            "no_combat_damage_to", "no_combat_damage_by", "damage_removes_counters", "damage_leaves_one_life", "draws_instead_of_life", "no_loss_without_life",
            "any_number_of_lands", Deck.ONLY_FOR_ANTE, "lingers", "enters_as_copy_of_creature", "banding", "blocks_all", "attack_needs_activity", "land_equilibrium",
            "no_lands", "draws_are_discards", "may_skip_draw", "discards_to_library", "hands_revealed", "tops_revealed", "ignores_targeting_spells",
            "band_ignores_deserts", "locked_in_hand", "returns_to_hand_if_dies", "originally_antiquities", "menace", "cast_only_without_namesake", "nobody_gains_life");
    private static final String FILTER = "[a-zA-Z_=<>0-9 |'+-]+", MANA = "[WUBRGC]+";

    static boolean isKnown(String key) {
        String size = "[+-]\\d+/[+-]\\d+";
        String word = key.split("[:=]")[0], rest = key.substring(Math.min(key.length(), word.length() + 1));
        int last = rest.lastIndexOf(':');
        return switch (word) {
            case "static" -> Stream.of(rest.substring(rest.indexOf(':') + 1, last).split(";")).allMatch(CardCatalogTest::isKnownChange)
                    && (Set.of("@this", "@enchanted").contains(rest.substring(last + 1)) || rest.substring(last + 1).matches(FILTER));
            case "enchanted_ability" -> isKnown(rest);
            case "all_ability", "all_lose" -> isKnown(rest.substring(0, last)) && rest.substring(last + 1).matches(FILTER);
            case "all_pt", "pt_while" -> rest.matches(size + ":" + FILTER);
            case "count_pt" -> rest.matches("(\\d+\\+)?[n0-9]/(\\d+\\+)?n:" + FILTER);
            case "upkeep" -> rest.matches("(you|opponent|each|enchanted):(damage|gain):(\\d+|(above|below)\\d+|count=" + FILTER + ")");
            case "sacrifice_with", "sacrifice_without", "attack_needs", "cannot_attack", "cannot_block", "blocked_only_by", "not_blocked_by",
                 "no_damage_from", "lure", "no_combat_damage_from", "redirect_to_this", "redirect_combat_to_this", "caps_damage_from",
                 "no_ability_targets_from", "no_targets_from", "attack_barred_by", "untap_limit", "untap_forbidden", "others_enter_tapped" -> KEYS_WITHOUT_ARGUMENTS.contains(key)
                         || MORE_KEYS_WITHOUT_ARGUMENTS.contains(key) || rest.matches(FILTER);
            case "attack_limit", "block_limit", "opponents_hand_size" -> rest.matches("\\d");
            case "enters_with" -> rest.matches("(\\d+|X) [a-z_/+0-9-]+");
            case "spell_cost", "ability_cost" -> rest.matches("(-?\\d|(\\{[WUBRG]})+):" + FILTER);
            case "cast_only" -> Stream.of(rest.split(",")).allMatch(condition -> unmetCanRead(condition));
            case "cast_cost" -> ActivatedAbility.parse("activated:" + rest + "::draw:0:") != null;
            case "half" -> isKnown("spell:" + key.split(":", 4)[3]) && isKnown("madness:" + key.split(":")[2]);
            case "alternative", "buyback", "flashback", "kicker", "madness" -> ActivatedAbility.parse("activated:" + rest + "::draw:0:") != null;
            case "costs_less" -> rest.matches("\\d:[a-z]+=" + FILTER + "\\d+");
            case "cycling", "landcycling" -> ActivatedAbility.inHand(Set.of(key)).size() == 1;
            case "x_only" -> rest.matches("[WUBRG]");
            case "mana_tap_hurts" -> rest.matches(MANA + "(\\|" + MANA + ")*:\\d");
            case "mana_tap_only" -> rest.matches(MANA + ":" + FILTER);
            case "mana_tap_counters" -> rest.matches(MANA + ":[a-z]+");
            case "mana_instead" -> rest.matches(".+:" + MANA);
            case "mana_bonus" -> rest.matches(FILTER + ":(same|" + MANA + ")");
            case "mana_type" -> rest.matches("[WUBRGC]>[WUBRGC]");
            case "mana_as" -> rest.matches("[a-z]+>[a-z]+");
            case "sanctuary" -> rest.matches("plains|island|swamp|mountain|forest");
            case "bands_with" -> rest.matches(FILTER);
            case "blocks_more" -> rest.matches("\\d+");
            case "as_enters", "attack_cost", "before_turn", "before_draw_step" -> !SpellAbility.steps(rest).isEmpty();
            case "spell" -> !SpellAbility.steps(rest).isEmpty();
            default -> key.matches("rampage_\\d|protection_[WUBRG]|landwalk_(can_be_blocked_)?(plains|island|swamp|mountain|forest|desert|legendary)")
                        || KEYS_WITHOUT_ARGUMENTS.contains(key) || MORE_KEYS_WITHOUT_ARGUMENTS.contains(key)
                        || key.matches("mana_tap(_sacrifice)?:[WUBRGC]+(\\|[WUBRGC]+)*")
                        || ActivatedAbility.isKey(key) && ActivatedAbility.parse(key) != null
                        || TriggeredAbilities.isKey(key)
                        || key.matches("enchanted_pt:" + size);
        };
    }

    private static boolean isKnownChange(String change) {
        return change.matches("switch|lose_all|type[+-][A-Z][a-z]+|subtype[+][A-Z][a-z]+|land=(chosen_land|[A-Z][a-z]+)|color=(chosen_color|[WUBRG]+)|(size)?=[^/]+/[^/]+|[+-][^/]+/[+-][^/]+")
                || isKnown(change.startsWith("-") ? change.substring(1) : change);
    }

    private static boolean unmetCanRead(String condition) {
        TestTable t = new TestTable();
        ActivatedAbility.unmet(condition, t.state(1, GameStep.UPKEEP), t.one);
        return true;
    }

    @ParameterizedTest
    @MethodSource("spells")
    void everySpellCanBeCastAndResolves(String name) {
        CardDefinition card = CATALOG.find(name).orElseThrow();
        assertTrue(SpellEngine.isSupported(card));
        if (NEEDS_ITS_OWN_TEST.contains(name)) return;
        boolean instant = card.typeLine().startsWith("Instant");
        boolean onOpponentsTurn = card.abilities().stream().anyMatch(key -> key.startsWith("cast_only=opponents"));
        int cast = 0;
        if (!instant) {
            cast = castInEveryWay(card, null, GameStep.PRECOMBAT_MAIN, false);
        } else {
            for (GameStep step : List.of(GameStep.DECLARE_BLOCKERS, GameStep.DECLARE_ATTACKERS, GameStep.PRECOMBAT_MAIN, GameStep.UPKEEP)) {
                if (cast == 0) cast = castInEveryWay(card, null, step, onOpponentsTurn);
            }
            // Some spells need a certain spell on the stack.
            for (String other : List.of("Hill Giant", "Air Elemental", "Terror", "Giant Growth", "Mox Pearl")) {
                if (cast == 0) cast = castInEveryWay(card, other, GameStep.PRECOMBAT_MAIN, false);
            }
        }
        assertTrue(cast > 0, "No legal way to cast " + name);
    }

    /** Spells with a target or a cost that this table does not have, and the one that plays a whole game first. Other tests cast them. */
    static final Set<String> NEEDS_ITS_OWN_TEST = Set.of("Glyph of Destruction", "Rust", "Glyph of Delusion", "Glyph of Reincarnation", "Reverberation", "Enchantment Alteration", "Shahrazad", "Goblin Grenade");

    /**
     * Casts the spell with every effect it has and at every target, and lets it resolve.
     *
     * @param other a spell to cast first; null for a Lightning Bolt in combat, or an empty stack for a sorcery
     * @param second whether the player whose turn it is not casts it
     */
    private int castInEveryWay(CardDefinition card, String other, GameStep step, boolean second) {
        String name = card.name();
        TestTable t = new TestTable();
        PlayerId caster = second ? t.two : t.one;
        for (String permanent : List.of("Wall of Swords", "Drudge Skeletons", "Prodigal Sorcerer", "Bad Moon", "Island", "Mountain", "Sol Ring", "Savannah Lions")) {
            t.card(t.two, Zone.BATTLEFIELD, CATALOG.find(permanent).orElseThrow());
        }
        for (String dead : List.of("Mox Pearl", "Hill Giant")) t.card(t.one, Zone.GRAVEYARD, CATALOG.find(dead).orElseThrow());
        UUID first = other == null ? null : t.card(t.one, Zone.HAND, CATALOG.find(other).orElseThrow());
        UUID attacker = t.card(t.one, Zone.BATTLEFIELD, CATALOG.find("Grizzly Bears").orElseThrow());
        UUID blocker = t.card(t.two, Zone.BATTLEFIELD, CATALOG.find("Hill Giant").orElseThrow());
        t.card(t.one, Zone.BATTLEFIELD, CATALOG.find("Swamp").orElseThrow());
        t.card(t.two, Zone.BATTLEFIELD, CATALOG.find("Winter Orb").orElseThrow());
        t.card(t.two, Zone.BATTLEFIELD, CATALOG.find("Forest").orElseThrow());
        t.card(t.one, Zone.GRAVEYARD, CATALOG.find("Terror").orElseThrow());
        UUID bolt = t.card(t.one, Zone.HAND, CATALOG.find("Lightning Bolt").orElseThrow());
        UUID spell = t.card(caster, Zone.HAND, card);
        t.library(t.one, 10);
        t.library(t.two, 10);
        GameState state = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        while (state.step() != step) {
            if (state.priority().isOpen()) state = pass(state);
            else if (state.step() == GameStep.DECLARE_ATTACKERS) state = sequencer.choose(state, t.one, List.of(attacker)).state();
        }
        if (first != null) {
            state = withMana(state, t.one);
            var definition = CATALOG.find(other).orElseThrow();
            ManaPool cost = state.players().get(t.one).manaPool().suggestPayment(definition.manaCost(), 0).orElseThrow();
            UUID target = definition.typeLine().startsWith("Instant") ? attacker : null;
            state = sequencer.castSpell(state, t.one, new CastRequest(first, target, 0, cost)).state();
        } else if (step == GameStep.DECLARE_ATTACKERS) {
            state = sequencer.choose(state, t.one, List.of(attacker)).state();
        } else if (step == GameStep.DECLARE_BLOCKERS) {
            // During combat every kind of target exists: attacking, blocking, and a spell on the stack.
            state = withMana(sequencer.declareBlockers(state, t.two, Map.of(blocker, attacker)).state(), t.one);
            state = sequencer.castSpell(state, t.one, new CastRequest(bolt, t.two.value(), 0, ManaPool.of("R"))).state();
        }
        if (second) state = pass(state);
        state = withMana(state, caster);
        int cast = 0;
        for (LegalChoices.LegalAction way : new LegalChoices(sequencer).actions(state, caster)) {
            if (way.kind() != LegalChoices.ActionKind.CAST || !way.cardId().equals(spell)) continue;
            for (int i = 0; i < Math.max(1, way.targets().size()); i++) {
                List<UUID> targets = new ArrayList<>(way.targets());
                Collections.rotate(targets, -i);
                targets = targets.subList(0, way.minimumTargets());
                var implied = sequencer.impliedX(state, spell, way.ability(), targets);
                int x = implied.isPresent() ? implied.getAsInt() : way.maximumX() == null ? 0 : Math.min(2, way.maximumX());
                ManaPool payment = sequencer.suggestPayment(state, caster, spell, way.ability(), targets.size(), x).orElseThrow();
                EngineResult result;
                try {
                    result = sequencer.castSpell(state, caster, new CastRequest(spell, targets.isEmpty() ? null : targets.getFirst(), x, payment,
                            targets.isEmpty() ? List.of() : targets.subList(1, targets.size()), way.ability()));
                } catch (GameRuleViolation illegal) {
                    // Not all targets go together with this one.
                    continue;
                }
                cast++;
                assertResolves(result, spell, name);
            }
        }
        return cast;
    }

    /** Passes and answers every question until the spell has left the stack. */
    private void assertResolves(EngineResult cast, UUID spell, String name) {
        EngineResult result = cast;
        for (int i = 0; i < 100; i++) {
            if (result.events().stream().anyMatch(event -> event.type() == EventType.SPELL_RESOLVED && spell.equals(event.cardInstanceId()))) return;
            GameState state = result.state();
            var choice = sequencer.pendingChoice(state);
            result = choice.isPresent() ? sequencer.choose(state, choice.get().playerId(),
                    choice.get().options().subList(0, Math.max(choice.get().minimum(), Math.min(1, choice.get().maximum()))))
                    : sequencer.pass(state, state.priority().playerWithPriority().orElseThrow());
        }
        fail(name + " never resolved");
    }

    @Test
    void relicBarrierWithoutATargetIsRejected() {
        TestTable t = new TestTable();
        UUID barrier = t.card(t.one, Zone.BATTLEFIELD, CATALOG.find("Relic Barrier").orElseThrow());
        GameState state = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        assertThrows(GameRuleViolation.class, () -> sequencer.activateRelicBarrier(state, t.one, barrier, null));
    }

    /**
     * Whole games between random two-color decks built only from the card files. More games can be played with
     * {@code -Dosswe.games=<count> -Dosswe.firstSeed=<seed>}.
     */
    @Test
    void randomGamesWithRealCardsReachALegalEnd() {
        Set<String> resolved = new TreeSet<>();
        int first = Integer.getInteger("osswe.firstSeed", 0);
        for (int seed = first; seed < first + Integer.getInteger("osswe.games", 12); seed++) {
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
                EngineResult result;
                try {
                    result = player.act(state);
                } catch (RuntimeException broken) {
                    throw new AssertionError("Seed " + seed + ", command " + commands + ", stack " + state.stack().stream().map(StackObject::abilityKey).toList(), broken);
                }
                assertTrue(result.state().revision() > state.revision(), "Every change needs a new revision, seed " + seed);
                state = result.state();
                // Shahrazad: the cards that are not in the subgame are in the game that waits.
                GameState outermost = state;
                while (outermost.scheduled().outer() != null) outermost = outermost.scheduled().outer();
                Set<UUID> without = new HashSet<>(outermost.cardInstances().keySet());
                without.removeAll(outermost.cardInstances().values().stream().filter(CardInstance::token).map(CardInstance::instanceId).toList());
                assertEquals(cards, without);
                for (EngineEvent event : result.events()) {
                    if (event.type() == EventType.SPELL_RESOLVED) {
                        // A copy of a spell ceases to exist when it has resolved.
                        CardInstance card = state.cardInstances().get(event.cardInstanceId());
                        if (card != null) resolved.add(state.cardDefinitions().get(card.cardDefinitionId()).name());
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
                .filter(card -> SpellEngine.isSupported(card) && colors.containsAll(card.colors())).toList();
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
