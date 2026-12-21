package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class SpellCastingTest {
    private static final ManaPool NONE = ManaPool.empty();
    private final RulesSequencer sequencer = new RulesSequencer();
    private final TestTable t = new TestTable();

    @Test
    void landManaPaysForABoltThatUsesTheStack() {
        UUID mountain = t.permanent(t.one, "Mountain", "Basic Land — Mountain", null, false);
        UUID bolt = bolt(t.one, Zone.HAND);
        GameState state = main();
        ManaAbility red = sequencer.manaAbilities(state, mountain).getFirst();
        state = sequencer.activateManaAbility(state, t.one, mountain, red).state();
        assertEquals(ManaPool.of("R"), state.players().get(t.one).manaPool());
        assertTrue(state.stack().isEmpty());
        GameState tapped = state;
        assertThrows(GameRuleViolation.class, () -> sequencer.activateManaAbility(tapped, t.one, mountain, red));

        state = cast(state, t.one, bolt, t.two.value(), 0, "R");
        assertEquals(NONE, state.players().get(t.one).manaPool());
        assertEquals(Zone.STACK, state.cardInstances().get(bolt).zone());
        assertEquals(20, state.players().get(t.two).lifeTotal());
        assertEquals(t.one, holder(state));
        state = passBoth(state);
        assertEquals(17, state.players().get(t.two).lifeTotal());
        assertEquals(List.of(bolt), state.players().get(t.one).graveyard());
    }

    @Test
    void lethalDamageDestroysACreature() {
        UUID bear = bear(t.two, Zone.BATTLEFIELD);
        UUID bolt = bolt(t.one, Zone.HAND);
        t.mana(t.one, ManaPool.of("R"));
        GameState state = passBoth(cast(firstUpkeep(), t.one, bolt, bear, 0, "R"));
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(bear).zone());
    }

    @Test
    void counterspellStopsASpellAndBothCardsGoToTheirOwners() {
        UUID bolt = bolt(t.one, Zone.HAND);
        UUID counter = t.card(t.two, Zone.HAND, "Counterspell", "{U}{U}", "Instant", "Counter target spell.", "U", null, null,
                "spell:counter::spell");
        t.mana(t.one, ManaPool.of("R"));
        t.mana(t.two, ManaPool.of("UU"));
        GameState state = cast(firstUpkeep(), t.one, bolt, t.two.value(), 0, "R");
        UUID boltOnStack = state.stack().getFirst().objectId();
        state = sequencer.pass(state, t.one).state();
        state = cast(state, t.two, counter, boltOnStack, 0, "UU");
        state = passBoth(state);
        assertTrue(state.stack().isEmpty());
        assertEquals(20, state.players().get(t.two).lifeTotal());
        assertEquals(List.of(bolt), state.players().get(t.one).graveyard());
        assertEquals(List.of(counter), state.players().get(t.two).graveyard());
        assertEquals(t.one, holder(state));
    }

    @Test
    void spellDoesNotResolveWhenItsTargetIsGone() {
        UUID bear = bear(t.two, Zone.BATTLEFIELD);
        UUID bolt = bolt(t.one, Zone.HAND);
        UUID unsummon = t.card(t.two, Zone.HAND, "Unsummon", "{U}", "Instant", "Return target creature to its owner's hand.",
                "U", null, null, "spell:return_to_hand::creature");
        t.mana(t.one, ManaPool.of("R"));
        t.mana(t.two, ManaPool.of("U"));
        GameState state = cast(firstUpkeep(), t.one, bolt, bear, 0, "R");
        state = cast(sequencer.pass(state, t.one).state(), t.two, unsummon, bear, 0, "U");
        state = passBoth(state);
        assertEquals(List.of(bear), state.players().get(t.two).hand());
        state = sequencer.pass(state, t.one).state();
        EngineResult last = sequencer.pass(state, t.two);
        assertTrue(last.events().stream().anyMatch(e -> e.type() == EventType.SPELL_DID_NOT_RESOLVE));
        assertEquals(List.of(bolt), last.state().players().get(t.one).graveyard());
        assertEquals(0, last.state().cardInstances().get(bear).markedDamage());
    }

    @Test
    void creaturesAreCastOnlyAtSorcerySpeedAndEnterOnResolution() {
        UUID mine = bear(t.one, Zone.HAND);
        UUID theirs = bear(t.two, Zone.HAND);
        t.mana(t.one, ManaPool.of("GG"));
        GameState upkeep = firstUpkeep();
        assertThrows(GameRuleViolation.class, () -> cast(upkeep, t.one, mine, null, 0, "GG"));

        t.mana(t.two, ManaPool.of("GG"));
        t.permanent(t.one, "Forest", "Basic Land — Forest", null, false);
        t.permanent(t.one, "Forest", "Basic Land — Forest", null, false);
        GameState state = tapAllLands(main(), t.one);
        state = cast(state, t.one, mine, null, 0, "GG");
        assertEquals(Zone.STACK, state.cardInstances().get(mine).zone());
        GameState responding = sequencer.pass(state, t.one).state();
        assertThrows(GameRuleViolation.class, () -> cast(responding, t.two, theirs, null, 0, "GG"));
        state = passBoth(state);
        assertTrue(state.players().get(t.one).battlefield().contains(mine));
        assertEquals(t.one, holder(state));
    }

    @Test
    void creatureManaAbilityWaitsForItsControllersNextTurn() {
        t.library(t.one, 3);
        t.library(t.two, 3);
        UUID birds = t.card(t.one, Zone.HAND, "Birds of Paradise", "{G}", "Creature — Bird",
                "Flying\n{T}: Add one mana of any color.", "G", 0, 1, "flying", "mana_tap:W|U|B|R|G");
        t.permanent(t.one, "Forest", "Basic Land — Forest", null, false);
        GameState state = tapAllLands(main(), t.one);
        state = passBoth(cast(state, t.one, birds, null, 0, "G"));
        ManaAbility blue = new ManaAbility("U", false);
        assertTrue(sequencer.manaAbilities(state, birds).contains(blue));
        GameState sick = state;
        assertThrows(GameRuleViolation.class, () -> sequencer.activateManaAbility(sick, t.one, birds, blue));
        do state = passBoth(state); while (state.turnNumber() < 2);
        GameState opponentsTurn = state;
        assertThrows(GameRuleViolation.class, () -> sequencer.activateManaAbility(opponentsTurn, t.one, birds, blue));
        do state = passBoth(state); while (state.turnNumber() < 3);
        assertEquals(ManaPool.of("U"), sequencer.activateManaAbility(state, t.one, birds, blue).state()
                .players().get(t.one).manaPool());
    }

    @Test
    void lotusIsSacrificedForThreeManaOfOneColor() {
        UUID lotus = t.card(t.one, Zone.BATTLEFIELD, "Black Lotus", "{0}", "Artifact",
                "{T}, Sacrifice this artifact: Add three mana of any one color.", "", null, null,
                "mana_tap_sacrifice:WWW|UUU|BBB|RRR|GGG");
        GameState state = main();
        assertThrows(GameRuleViolation.class,
                () -> sequencer.activateManaAbility(state, t.one, lotus, new ManaAbility("WUB", true)));
        GameState after = sequencer.activateManaAbility(state, t.one, lotus, new ManaAbility("BBB", true)).state();
        assertEquals(ManaPool.of("BBB"), after.players().get(t.one).manaPool());
        assertEquals(List.of(lotus), after.players().get(t.one).graveyard());
    }

    @Test
    void manaFromARitualIsLostWhenTheStepEnds() {
        UUID ritual = t.card(t.one, Zone.HAND, "Dark Ritual", "{B}", "Instant", "Add {B}{B}{B}.", "B", null, null,
                "spell:add_mana:BBB:");
        t.mana(t.one, ManaPool.of("B"));
        GameState state = passBoth(cast(firstUpkeep(), t.one, ritual, null, 0, "B"));
        assertEquals(ManaPool.of("BBB"), state.players().get(t.one).manaPool());
        assertEquals(NONE, passBoth(state).players().get(t.one).manaPool());
        assertEquals(20, passBoth(state).players().get(t.one).lifeTotal());
    }

    @Test
    void chosenXIsPaidAndUsedOnResolution() {
        UUID drain = t.card(t.one, Zone.HAND, "X Bolt", "{X}{R}", "Instant", "X Bolt deals X damage to any target.", "R",
                null, null, "spell:damage:X:any");
        t.mana(t.one, ManaPool.of("RGGCC"));
        GameState state = firstUpkeep();
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, drain, t.two.value(), 5, "RGGCC"));
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, drain, t.two.value(), -1, "R"));
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, drain, t.two.value(), Integer.MAX_VALUE, "RGGCC"));
        GameState after = passBoth(cast(state, t.one, drain, t.two.value(), 4, "RGGCC"));
        assertEquals(16, after.players().get(t.two).lifeTotal());
    }

    @Test
    void paymentMustMatchTheCostAndTheAvailableMana() {
        UUID terror = t.card(t.one, Zone.HAND, "Terror", "{1}{B}", "Instant", "Destroy target nonartifact, nonblack creature.",
                "B", null, null, "spell:destroy::creature nonartifact nonblack");
        UUID bear = bear(t.two, Zone.BATTLEFIELD);
        UUID knight = t.card(t.two, Zone.BATTLEFIELD, "Black Knight", "{B}{B}", "Creature — Human Knight", "", "B", 2, 2);
        UUID golem = t.card(t.two, Zone.BATTLEFIELD, "Golem", "{3}", "Artifact Creature — Golem", "", "", 2, 2);
        t.mana(t.one, ManaPool.of("BGG"));
        GameState state = firstUpkeep();
        for (String wrong : List.of("B", "GG", "BGG", "BB", "")) {
            assertThrows(GameRuleViolation.class, () -> cast(state, t.one, terror, bear, 0, wrong), wrong);
        }
        for (UUID illegal : Arrays.asList(knight, golem, t.two.value(), UUID.randomUUID(), null)) {
            assertThrows(GameRuleViolation.class, () -> cast(state, t.one, terror, illegal, 0, "BG"));
        }
        GameState after = passBoth(cast(state, t.one, terror, bear, 0, "BG"));
        assertEquals(ManaPool.of("G"), after.players().get(t.one).manaPool());
        assertEquals(Zone.GRAVEYARD, after.cardInstances().get(bear).zone());
    }

    @Test
    void suggestedPaymentKeepsScarceColors() {
        ManaCost cost = ManaCost.parse("{2}{U}");
        assertEquals(Optional.of(ManaPool.of("UCG")), ManaPool.of("UUCGGG").suggestPayment(cost, 0));
        assertEquals(Optional.empty(), ManaPool.of("GGGG").suggestPayment(cost, 0));
        assertEquals(Optional.empty(), ManaPool.of("UG").suggestPayment(cost, 0));
    }

    @Test
    void destroyingHowlingMineInResponseStillDrawsFromLastKnownInformation() {
        UUID mine = t.permanent(t.two, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, false);
        UUID disenchant = t.card(t.one, Zone.HAND, "Disenchant", "{1}{W}", "Instant",
                "Destroy target artifact or enchantment.", "W", null, null, "spell:destroy::artifact|enchantment");
        t.permanent(t.one, "Plains", "Basic Land — Plains", null, false);
        t.permanent(t.one, "Plains", "Basic Land — Plains", null, false);
        t.library(t.one, 5);
        GameState state = passBoth(sequencer.start(t.state(2, GameStep.UNTAP)).state());
        assertEquals(GameStep.DRAW, state.step());
        state = passBoth(cast(tapAllLands(state, t.one), t.one, disenchant, mine, 0, "WW"));
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(mine).zone());
        assertEquals(1, state.players().get(t.one).hand().size());
        state = passBoth(state);
        assertEquals(2, state.players().get(t.one).hand().size());
    }

    @Test
    void auraEntersAttachedAndChangesItsCreature() {
        UUID bear = bear(t.two, Zone.BATTLEFIELD);
        UUID weakness = t.card(t.one, Zone.HAND, "Weakness", "{B}", "Enchantment — Aura",
                "Enchant creature\nEnchanted creature gets -2/-1.", "B", null, null, "enchanted_pt:-2/-1");
        UUID second = t.card(t.one, Zone.HAND, "Weakness", "{B}", "Enchantment — Aura",
                "Enchant creature\nEnchanted creature gets -2/-1.", "B", null, null, "enchanted_pt:-2/-1");
        UUID swamp = t.permanent(t.one, "Swamp", "Basic Land — Swamp", null, false);
        t.permanent(t.one, "Swamp", "Basic Land — Swamp", null, false);
        GameState state = tapAllLands(main(), t.one);
        GameState noLand = state;
        assertThrows(GameRuleViolation.class, () -> cast(noLand, t.one, weakness, swamp, 0, "B"));
        state = passBoth(cast(state, t.one, weakness, bear, 0, "B"));
        assertEquals(state.cardInstances().get(bear).objectReference(), state.cardInstances().get(weakness).attachedTo());
        assertEquals(Zone.BATTLEFIELD, state.cardInstances().get(bear).zone());
        // The second one makes toughness 0: the creature dies, and then both Auras do.
        state = passBoth(cast(state, t.one, second, bear, 0, "B"));
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(bear).zone());
        assertEquals(Set.of(weakness, second), Set.copyOf(state.players().get(t.one).graveyard()));
    }

    @Test
    void swordsGivesLifeEqualToTheCreaturesPower() {
        UUID bear = bear(t.two, Zone.BATTLEFIELD);
        UUID swords = t.card(t.one, Zone.HAND, "Swords to Plowshares", "{W}", "Instant",
                "Exile target creature. Its controller gains life equal to its power.", "W", null, null,
                "spell:exile_controller_gains_power::creature");
        t.mana(t.one, ManaPool.of("W"));
        GameState state = passBoth(cast(firstUpkeep(), t.one, swords, bear, 0, "W"));
        assertEquals(List.of(bear), state.players().get(t.two).exile());
        assertEquals(22, state.players().get(t.two).lifeTotal());
    }

    @Test
    void drawingFromAnEmptyLibraryWithASpellLosesTheGame() {
        UUID recall = t.card(t.one, Zone.HAND, "Ancestral Recall", "{U}", "Instant", "Target player draws three cards.", "U",
                null, null, "spell:draw:3:player");
        t.library(t.two, 2);
        t.mana(t.one, ManaPool.of("U"));
        GameState state = passBoth(cast(firstUpkeep(), t.one, recall, t.two.value(), 0, "U"));
        assertEquals(GameStatus.COMPLETED, state.status());
        assertEquals(2, state.players().get(t.two).hand().size());
    }

    @Test
    void cardsWithoutImplementedRulesCannotBeCast() {
        UUID unknown = t.card(t.one, Zone.HAND, "Unknown", "{0}", "Artifact", "{T}: Do something.", "", null, null);
        UUID land = t.hand(t.one, "Island", "Basic Land — Island");
        GameState state = main();
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, unknown, null, 0, ""));
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, land, null, 0, ""));
    }

    @Test
    void manaAbilityBreaksTheSequenceOfPasses() {
        UUID island = t.permanent(t.two, "Island", "Basic Land — Island", null, false);
        GameState state = sequencer.pass(main(), t.one).state();
        state = sequencer.activateManaAbility(state, t.two, island, new ManaAbility("U", false)).state();
        state = sequencer.pass(state, t.two).state();
        assertEquals(GameStep.PRECOMBAT_MAIN, state.step());
        assertEquals(t.one, holder(state));
    }

    /** Plays whole games with random mana, spells and responses, checking invariants after every command. */
    @Test
    void randomGamesWithSpellsAlwaysReachALegalEnd() {
        Map<EventType, Integer> seen = new EnumMap<>(EventType.class);
        Set<String> effectTurns = new HashSet<>();
        for (int seed = 0; seed < 12; seed++) {
            Random random = new Random(seed);
            TestTable table = new TestTable();
            for (PlayerId p : List.of(table.one, table.two)) fillDeck(table, p, random);
            GameState state = sequencer.start(table.state(1, GameStep.UNTAP)).state();
            Set<UUID> cards = state.cardInstances().keySet();
            for (int commands = 0; state.status() == GameStatus.ACTIVE; commands++) {
                assertTrue(commands < 20_000, "Game did not end, seed " + seed);
                assertNotEquals(state.priority().isOpen(), sequencer.pendingChoice(state).isPresent(), "seed " + seed);
                EngineResult result = randomCommand(state, random);
                result.events().forEach(e -> seen.merge(e.type(), 1, Integer::sum));
                state = result.state();
                assertEquals(cards, state.cardInstances().keySet());
                if (!state.untilEndOfTurn().isEmpty()) effectTurns.add(seed + ":" + state.turnNumber());
                if (state.step() == GameStep.UPKEEP && state.stack().isEmpty() && result.events().stream()
                        .anyMatch(e -> e.type() == EventType.STEP_BEGAN)) assertTrue(state.untilEndOfTurn().isEmpty());
            }
        }
        for (EventType type : List.of(EventType.SPELL_CAST, EventType.SPELL_RESOLVED, EventType.SPELL_COUNTERED,
                EventType.ATTACKER_DECLARED, EventType.BLOCKER_DECLARED, EventType.COMBAT_DAMAGE_DEALT, EventType.PLAYER_LOST)) {
            assertTrue(seen.getOrDefault(type, 0) > 0, "Never exercised: " + type);
        }
        assertFalse(effectTurns.isEmpty());
    }

    private static void fillDeck(TestTable table, PlayerId p, Random random) {
        for (int i = 0; i < 40; i++) {
            Zone zone = i < 7 ? Zone.HAND : Zone.LIBRARY;
            switch (random.nextInt(11)) {
                case 0 -> bolt(table, p, zone);
                case 1 -> table.card(p, zone, "Counterspell", "{U}", "Instant", "Counter target spell.", "U", null, null, "spell:counter::spell");
                case 2 -> {
                    List<String> keywords = List.of("flying", "reach", "first_strike", "trample", "vigilance", "haste", "defender");
                    table.card(p, zone, "Bear", "{1}{G}", "Creature - Bear", "", "G", 2, 2,
                            keywords.get(random.nextInt(keywords.size())), keywords.get(random.nextInt(6)));
                }
                case 3 -> table.card(p, zone, "Unsummon", "{U}", "Instant", "Return target creature to its owner's hand.", "U", null, null, "spell:return_to_hand::creature");
                case 4 -> table.card(p, zone, "Weakness", "{B}", "Enchantment — Aura", "Enchant creature\nEnchanted creature gets -2/-1.", "B", null, null, "enchanted_pt:-2/-1");
                case 5 -> table.card(p, zone, "Legend", "{1}", "Legendary Creature — Human", "", "", 1, 1);
                case 6 -> table.card(p, zone, "Giant Growth", "{G}", "Instant", "Target creature gets +3/+3 until end of turn.", "G", null, null, "spell:until_end_of_turn:+3/+3:creature");
                case 7 -> table.card(p, zone, "Hell Swarm", "{B}", "Instant", "All creatures get -1/-0 until end of turn.", "B", null, null, "spell:until_end_of_turn_all:-1/-0:creature");
                default -> table.card(p, zone, "Rainbow Land", "", "Land", "{T}: Add one mana of any color.", "", null, null, "mana_tap:W|U|B|R|G");
            }
        }
    }

    private EngineResult randomCommand(GameState state, Random random) {
        var choice = sequencer.pendingChoice(state);
        if (choice.isPresent()) {
            PlayerId chooser = choice.get().playerId();
            List<UUID> options = new ArrayList<>(choice.get().options());
            Collections.shuffle(options, random);
            return switch (choice.get().kind()) {
                case DECLARE_BLOCKERS -> randomBlocks(state, chooser, options, random);
                case ASSIGN_COMBAT_DAMAGE -> sequencer.assignCombatDamage(state, chooser, randomDivisions(state, options, random));
                default -> sequencer.choose(state, chooser, options.subList(0,
                        random.nextInt(choice.get().minimum(), choice.get().maximum() + 1)));
            };
        }
        PlayerId actor = holder(state);
        PlayerState player = state.players().get(actor);
        for (int attempt = 0; attempt < 6; attempt++) {
            try {
                if (random.nextInt(4) == 0 && !player.battlefield().isEmpty()) {
                    UUID source = player.battlefield().get(random.nextInt(player.battlefield().size()));
                    List<ManaAbility> abilities = sequencer.manaAbilities(state, source);
                    if (!abilities.isEmpty()) {
                        return sequencer.activateManaAbility(state, actor, source, abilities.get(random.nextInt(abilities.size())));
                    }
                } else if (!player.hand().isEmpty()) {
                    UUID card = player.hand().get(random.nextInt(player.hand().size()));
                    var definition = state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId());
                    if (definition.isLand()) return sequencer.playLand(state, actor, card);
                    var payment = player.manaPool().suggestPayment(definition.manaCost(), 0);
                    if (payment.isPresent()) {
                        return sequencer.castSpell(state, actor, new CastRequest(card, randomTarget(state, definition.name(), random), 0, payment.get()));
                    }
                }
            } catch (GameRuleViolation illegal) {
                // Try something else.
            }
        }
        return sequencer.pass(state, actor);
    }

    private EngineResult randomBlocks(GameState state, PlayerId chooser, List<UUID> blockers, Random random) {
        List<CardObjectReference> attackers = state.combat().attackers();
        Map<UUID, UUID> blocks = new HashMap<>();
        for (UUID blocker : blockers) {
            if (random.nextBoolean()) blocks.put(blocker, attackers.get(random.nextInt(attackers.size())).instanceId());
        }
        try {
            return sequencer.declareBlockers(state, chooser, blocks);
        } catch (GameRuleViolation illegal) {
            return sequencer.declareBlockers(state, chooser, Map.of());
        }
    }

    /** Puts all damage on one blocker, which is always a legal division. */
    private Map<UUID, Map<UUID, Integer>> randomDivisions(GameState state, List<UUID> attackers, Random random) {
        DerivedGameState derived = sequencer.project(state);
        Map<UUID, Map<UUID, Integer>> divisions = new HashMap<>();
        for (UUID attacker : attackers) {
            List<CardObjectReference> blockers = state.combat().blockersOf(state.cardInstances().get(attacker).objectReference());
            divisions.put(attacker, Map.of(blockers.get(random.nextInt(blockers.size())).instanceId(),
                    derived.characteristics(attacker).power()));
        }
        return divisions;
    }

    private static UUID randomTarget(GameState state, String name, Random random) {
        List<UUID> targets = new ArrayList<>();
        if (name.equals("Bear") || name.equals("Legend") || name.equals("Hell Swarm")) return null;
        if (name.equals("Counterspell")) state.stack().forEach(o -> targets.add(o.objectId()));
        else state.players().values().forEach(p -> { targets.addAll(p.battlefield()); targets.add(p.id().value()); });
        return targets.isEmpty() ? null : targets.get(random.nextInt(targets.size()));
    }

    private UUID bolt(PlayerId p, Zone zone) { return bolt(t, p, zone); }

    private static UUID bolt(TestTable table, PlayerId p, Zone zone) {
        return table.card(p, zone, "Lightning Bolt", "{R}", "Instant", "Lightning Bolt deals 3 damage to any target.", "R",
                null, null, "spell:damage:3:any");
    }

    private UUID bear(PlayerId p, Zone zone) {
        return t.card(p, zone, "Grizzly Bears", "{1}{G}", "Creature — Bear", "", "G", 2, 2);
    }

    private GameState cast(GameState state, PlayerId actor, UUID card, UUID target, int x, String payment) {
        return sequencer.castSpell(state, actor, new CastRequest(card, target, x, ManaPool.of(payment))).state();
    }

    /** First upkeep; mana given to the table is still in the pools there. */
    private GameState firstUpkeep() {
        return sequencer.start(t.state(1, GameStep.UNTAP)).state();
    }

    private GameState main() {
        GameState state = passBoth(firstUpkeep());
        assertEquals(GameStep.PRECOMBAT_MAIN, state.step());
        return state;
    }

    private GameState tapAllLands(GameState state, PlayerId player) {
        for (UUID id : state.players().get(player).battlefield()) {
            List<ManaAbility> abilities = sequencer.manaAbilities(state, id);
            if (!abilities.isEmpty()) state = sequencer.activateManaAbility(state, player, id, abilities.getFirst()).state();
        }
        return state;
    }

    private GameState passBoth(GameState state) {
        GameState first = sequencer.pass(state, holder(state)).state();
        return TestTable.declineToAttack(sequencer, sequencer.pass(first, holder(first)).state());
    }

    private static PlayerId holder(GameState state) {
        return state.priority().playerWithPriority().orElseThrow();
    }
}
