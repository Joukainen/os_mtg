package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The cards of the project owner's decks that needed new rules, or combine existing ones, taken from the card files. */
class DeckCardsTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private final RulesSequencer sequencer = new RulesSequencer(new Random(1));
    private final TestTable t = new TestTable();

    @Test
    void demonicTutorFindsTheChosenCardAndShuffles() {
        UUID tutor = card(t.one, Zone.HAND, "Demonic Tutor"), bolt = card(t.one, Zone.LIBRARY, "Lightning Bolt");
        t.library(t.one, 30);
        t.mana(t.one, ManaPool.of("BB"));
        GameState state = passBoth(cast(main(), t.one, tutor, null, "BB"));
        var choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.SEARCH_LIBRARY, choice.kind());
        assertEquals(t.one, choice.playerId());
        assertEquals(state.players().get(t.one).library(), choice.options(), "The library is looked through as it lies, and shuffled afterwards");
        GameState searching = state;
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(searching, t.one, List.of()));
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(searching, t.two, List.of(bolt)));

        List<UUID> before = new ArrayList<>(state.players().get(t.one).library());
        EngineResult found = sequencer.choose(state, t.one, List.of(bolt));
        state = found.state();
        before.remove(bolt);
        assertEquals(List.of(bolt), state.players().get(t.one).hand());
        assertEquals(List.of(tutor), state.players().get(t.one).graveyard());
        assertNotEquals(before, state.players().get(t.one).library());
        assertEquals(new HashSet<>(before), new HashSet<>(state.players().get(t.one).library()));
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertEquals(t.one, holder(state));
        assertTrue(found.events().stream().anyMatch(e -> e.type() == EventType.SPELL_RESOLVED));
    }

    @Test
    void demonicTutorWithAnEmptyLibraryDoesNothing() {
        UUID tutor = card(t.one, Zone.HAND, "Demonic Tutor");
        t.mana(t.one, ManaPool.of("BB"));
        GameState state = passBoth(cast(main(), t.one, tutor, null, "BB"));
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertEquals(List.of(tutor), state.players().get(t.one).graveyard());
        assertEquals(GameStatus.ACTIVE, state.status());
    }

    @Test
    void timeWalkGivesOneExtraTurnAndThenTheOpponentIsNext() {
        UUID walk = card(t.one, Zone.HAND, "Time Walk");
        t.library(t.one, 10);
        t.library(t.two, 10);
        t.mana(t.one, ManaPool.of("UU"));
        GameState state = passBoth(cast(main(), t.one, walk, null, "UU"));
        state = nextTurn(state);
        assertEquals(t.one, state.activePlayerId());
        assertEquals(3, state.turnNumber());
        assertEquals(0, state.players().get(t.one).landPlaysThisTurn());
        int hand = state.players().get(t.one).hand().size();
        state = nextTurn(state);
        assertEquals(hand + 1, state.players().get(t.one).hand().size(), "The extra turn has a draw step");
        assertEquals(t.two, state.activePlayerId());
        assertEquals(t.one, nextTurn(state).activePlayerId());
    }

    @Test
    void timetwisterReplacesBothHandsAndGraveyards() {
        UUID twister = card(t.one, Zone.HAND, "Timetwister");
        UUID mine = card(t.one, Zone.GRAVEYARD, "Lightning Bolt"), theirs = card(t.two, Zone.GRAVEYARD, "Terror");
        card(t.two, Zone.HAND, "Hill Giant");
        UUID ring = card(t.two, Zone.BATTLEFIELD, "Sol Ring");
        t.library(t.one, 10);
        t.library(t.two, 10);
        t.mana(t.one, ManaPool.of("UUU"));
        EngineResult result = sequencer.pass(pass(cast(main(), t.one, twister, null, "UUU")), t.two);
        GameState state = result.state();
        PlayerState one = state.players().get(t.one), two = state.players().get(t.two);
        assertEquals(7, one.hand().size());
        assertEquals(7, two.hand().size());
        assertEquals(4, one.library().size());
        assertEquals(5, two.library().size());
        assertEquals(List.of(twister), one.graveyard(), "Timetwister itself is not shuffled away");
        assertTrue(two.graveyard().isEmpty());
        assertTrue(Set.of(Zone.HAND, Zone.LIBRARY).contains(state.cardInstances().get(mine).zone()));
        assertTrue(Set.of(Zone.HAND, Zone.LIBRARY).contains(state.cardInstances().get(theirs).zone()));
        assertEquals(List.of(ring), two.battlefield());
        List<UUID> drawers = result.events().stream().filter(e -> e.type() == EventType.CARD_DRAWN).map(EngineEvent::playerId).toList();
        assertEquals(Collections.nCopies(7, t.one.value()), drawers.subList(0, 7), "The active player draws first");
    }

    @Test
    void timetwisterEndsTheGameForAPlayerWithTooFewCards() {
        UUID twister = card(t.one, Zone.HAND, "Timetwister");
        t.library(t.one, 10);
        t.library(t.two, 6);
        t.mana(t.one, ManaPool.of("UUU"));
        EngineResult result = sequencer.pass(pass(cast(main(), t.one, twister, null, "UUU")), t.two);
        assertEquals(GameStatus.COMPLETED, result.state().status());
        assertEquals(List.of(t.two.value()), result.events().stream().filter(e -> e.type() == EventType.PLAYER_LOST)
                .map(EngineEvent::playerId).toList());
    }

    @Test
    void underworldDreamsTriggersOnceForEachCardTheOpponentDraws() {
        card(t.one, Zone.BATTLEFIELD, "Underworld Dreams");
        card(t.one, Zone.BATTLEFIELD, "Underworld Dreams");
        UUID recall = card(t.one, Zone.HAND, "Ancestral Recall");
        t.library(t.one, 10);
        t.library(t.two, 10);
        t.mana(t.one, ManaPool.of("U"));
        GameState state = passBoth(cast(main(), t.one, recall, t.two.value(), "U"));
        assertEquals(6, state.stack().size());
        assertEquals(20, state.players().get(t.two).lifeTotal());
        while (!state.stack().isEmpty()) state = passBoth(state);
        assertEquals(14, state.players().get(t.two).lifeTotal());
        assertEquals(20, state.players().get(t.one).lifeTotal());
    }

    @Test
    void underworldDreamsHurtsOnlyInTheOpponentsDrawStep() {
        card(t.one, Zone.BATTLEFIELD, "Underworld Dreams");
        t.library(t.one, 10);
        t.library(t.two, 10);
        GameState state = nextTurn(sequencer.start(t.state(2, GameStep.UNTAP)).state());
        assertEquals(20, state.players().get(t.one).lifeTotal());
        state = nextTurn(state);
        assertEquals(19, state.players().get(t.two).lifeTotal());
        assertEquals(20, state.players().get(t.one).lifeTotal());
    }

    @Test
    void underworldDreamsAndHowlingMineBothWorkInTheSameDrawStep() {
        card(t.one, Zone.BATTLEFIELD, "Underworld Dreams");
        card(t.one, Zone.BATTLEFIELD, "Howling Mine");
        t.library(t.one, 10);
        t.library(t.two, 10);
        GameState state = nextTurn(nextTurn(sequencer.start(t.state(2, GameStep.UNTAP)).state()));
        assertEquals(18, state.players().get(t.two).lifeTotal());
        assertEquals(20, state.players().get(t.one).lifeTotal());
    }

    @Test
    void manaDrainInTheOpponentsTurnGivesManaInYourNextPrecombatMain() {
        UUID giant = card(t.one, Zone.HAND, "Hill Giant"), drain = card(t.two, Zone.HAND, "Mana Drain");
        t.library(t.one, 10);
        t.library(t.two, 10);
        t.mana(t.one, ManaPool.of("RRRR"));
        GameState state = pass(cast(mainWithMana(t.two, "UU"), t.one, giant, null, "RRRR"));
        state = passBoth(cast(state, t.two, drain, state.stack().getLast().objectId(), "UU"));
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(giant).zone());
        while (state.activePlayerId().equals(t.one)) {
            assertEquals(0, state.players().get(t.two).manaPool().total());
            state = step(state);
        }
        while (state.step() != GameStep.PRECOMBAT_MAIN) state = step(state);
        assertEquals(1, state.stack().size(), "The delayed ability uses the stack");
        state = passBoth(state);
        assertEquals(ManaPool.of("CCCC"), state.players().get(t.two).manaPool());
        while (state.step() != GameStep.POSTCOMBAT_MAIN) state = step(state);
        assertTrue(state.stack().isEmpty(), "The mana only comes once");
        assertEquals(0, state.players().get(t.two).manaPool().total());
    }

    @Test
    void manaDrainInYourOwnMainPhaseCountsXAndWaitsForThePostcombatMain() {
        UUID geyser = card(t.one, Zone.HAND, "Braingeyser"), drain = card(t.one, Zone.HAND, "Mana Drain");
        t.library(t.one, 10);
        t.mana(t.one, ManaPool.of("UUUUUUU"));
        GameState state = main();
        state = sequencer.castSpell(state, t.one, new CastRequest(geyser, t.one.value(), 3, ManaPool.of("UUUUU"))).state();
        state = passBoth(cast(state, t.one, drain, state.stack().getLast().objectId(), "UU"));
        while (state.step() != GameStep.POSTCOMBAT_MAIN) state = step(state);
        assertEquals(ManaPool.of("CCCCC"), passBoth(state).players().get(t.one).manaPool());
    }

    @Test
    void manaDrainWithoutItsTargetGivesNothing() {
        UUID bolt = card(t.one, Zone.HAND, "Lightning Bolt");
        UUID first = card(t.two, Zone.HAND, "Mana Drain"), second = card(t.two, Zone.HAND, "Counterspell");
        t.mana(t.one, ManaPool.of("R"));
        GameState state = pass(cast(mainWithMana(t.two, "UUUU"), t.one, bolt, t.two.value(), "R"));
        UUID target = state.stack().getLast().objectId();
        state = cast(state, t.two, first, target, "UU");
        state = passBoth(passBoth(cast(state, t.two, second, target, "UU")));
        assertTrue(state.stack().isEmpty());
        assertTrue(state.scheduled().delayedMana().isEmpty());
    }

    @Test
    void regrowthReturnsOnlyACardFromYourOwnGraveyard() {
        UUID regrowth = card(t.one, Zone.HAND, "Regrowth"), lotus = card(t.one, Zone.GRAVEYARD, "Black Lotus");
        UUID theirs = card(t.two, Zone.GRAVEYARD, "Black Lotus"), forest = card(t.one, Zone.BATTLEFIELD, "Forest");
        t.mana(t.one, ManaPool.of("GG"));
        GameState state = main();
        for (UUID illegal : Arrays.asList(theirs, forest, regrowth, t.one.value(), null)) {
            assertThrows(GameRuleViolation.class, () -> cast(state, t.one, regrowth, illegal, "GG"));
        }
        assertEquals(List.of(List.of(lotus)), new LegalChoices(sequencer).actions(state, t.one).stream()
                .filter(a -> a.kind() == LegalChoices.ActionKind.CAST).map(LegalChoices.LegalAction::targets).toList());
        GameState after = passBoth(cast(state, t.one, regrowth, lotus, "GG"));
        assertEquals(List.of(lotus), after.players().get(t.one).hand());
        assertEquals(List.of(regrowth), after.players().get(t.one).graveyard());
    }

    @Test
    void stripMineIsSacrificedAsACostAndDestroysALand() {
        UUID strip = card(t.one, Zone.BATTLEFIELD, "Strip Mine");
        UUID forest = card(t.two, Zone.BATTLEFIELD, "Forest"), ring = card(t.two, Zone.BATTLEFIELD, "Sol Ring");
        GameState state = main();
        assertEquals("C", sequencer.manaAbilities(state, strip).getFirst().mana());
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(state, t.one, strip, ring));
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(state, t.one, strip, null));
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(state, t.two, strip, forest));
        GameState used = sequencer.activateAbility(state, t.one, strip, forest).state();
        assertEquals(Zone.GRAVEYARD, used.cardInstances().get(strip).zone());
        assertEquals(Zone.BATTLEFIELD, used.cardInstances().get(forest).zone());
        assertEquals(Zone.GRAVEYARD, passBoth(used).cardInstances().get(forest).zone());

        GameState itself = passBoth(sequencer.activateAbility(state, t.one, strip, strip).state());
        assertEquals(Zone.BATTLEFIELD, itself.cardInstances().get(forest).zone());
        GameState tapped = sequencer.activateManaAbility(state, t.one, strip, new ManaAbility("C", false)).state();
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(tapped, t.one, strip, forest));
    }

    @Test
    void libraryOfAlexandriaNeedsExactlySevenCards() {
        for (int cards = 6; cards <= 8; cards++) {
            TestTable table = new TestTable();
            UUID library = table.card(table.one, Zone.BATTLEFIELD, CATALOG.find("Library of Alexandria").orElseThrow());
            for (int i = 0; i < cards; i++) table.hand(table.one, "Island", "Basic Land — Island");
            table.library(table.one, 10);
            GameState state = pass(pass(sequencer.start(table.state(1, GameStep.UNTAP)).state()));
            boolean offered = new LegalChoices(sequencer).actions(state, table.one).stream()
                    .anyMatch(a -> a.kind() == LegalChoices.ActionKind.USE_ABILITY);
            assertEquals(cards == 7, offered);
            if (cards == 7) {
                GameState drawn = passBoth(sequencer.activateAbility(state, table.one, library, null).state());
                assertEquals(8, drawn.players().get(table.one).hand().size());
                assertTrue(drawn.cardInstances().get(library).tapped());
            } else {
                assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(state, table.one, library, null));
            }
        }
    }

    @Test
    void serraAngelFliesAndStaysUntappedWhenAttacking() {
        UUID angel = card(t.one, Zone.BATTLEFIELD, "Serra Angel");
        card(t.two, Zone.BATTLEFIELD, "Hill Giant");
        GameState state = main();
        while (sequencer.pendingChoice(state).isEmpty()) state = pass(state);
        state = sequencer.choose(state, t.one, List.of(angel)).state();
        assertFalse(state.cardInstances().get(angel).tapped());
        while (state.step() != GameStep.POSTCOMBAT_MAIN) state = pass(state);
        assertEquals(16, state.players().get(t.two).lifeTotal(), "A creature without flying cannot block it");
    }

    @Test
    void dualLandsMakeBothColors() {
        Map<String, String> lands = Map.of("Badlands", "BR", "Bayou", "BG", "Taiga", "RG", "Tundra", "WU", "Underground Sea", "UB");
        Map<UUID, String> expected = new HashMap<>();
        lands.forEach((name, mana) -> expected.put(card(t.one, Zone.BATTLEFIELD, name), mana));
        GameState state = main();
        expected.forEach((land, mana) -> assertEquals(new HashSet<>(List.of(mana.split(""))),
                sequencer.manaAbilities(state, land).stream().map(ManaAbility::mana).collect(java.util.stream.Collectors.toSet())));
    }

    @Test
    void blackViseCountsTheOpponentsHandWhenItResolves() {
        card(t.two, Zone.BATTLEFIELD, "Black Vise");
        for (int i = 0; i < 6; i++) t.hand(t.one, "Island", "Basic Land — Island");
        GameState state = upkeep();
        assertEquals(1, state.stack().size());
        assertEquals(18, passBoth(state).players().get(t.one).lifeTotal());
    }

    @Test
    void blackViseDoesNothingToSmallHandsOrInItsControllersUpkeep() {
        card(t.two, Zone.BATTLEFIELD, "Black Vise");
        for (int i = 0; i < 3; i++) t.hand(t.one, "Island", "Basic Land — Island");
        assertEquals(20, passBoth(upkeep()).players().get(t.one).lifeTotal());
        TestTable own = new TestTable();
        own.card(own.one, Zone.BATTLEFIELD, CATALOG.find("Black Vise").orElseThrow());
        assertTrue(sequencer.start(own.state(2, GameStep.UNTAP)).state().stack().isEmpty());
    }

    @Test
    void cityOfBrassGivesTheManaAtOnceAndThenHurts() {
        UUID city = card(t.one, Zone.BATTLEFIELD, "City of Brass");
        GameState state = main();
        assertEquals(5, sequencer.manaAbilities(state, city).size());
        state = sequencer.activateManaAbility(state, t.one, city, new ManaAbility("G", false)).state();
        assertEquals(ManaPool.of("G"), state.players().get(t.one).manaPool());
        assertEquals(1, state.stack().size());
        state = passBoth(state);
        assertEquals(19, state.players().get(t.one).lifeTotal());
        assertEquals(ManaPool.of("G"), state.players().get(t.one).manaPool());
    }

    @Test
    void fellwarStoneFollowsTheOpponentsLands() {
        UUID stone = card(t.one, Zone.BATTLEFIELD, "Fellwar Stone");
        card(t.one, Zone.BATTLEFIELD, "Forest");
        assertTrue(sequencer.manaAbilities(main(), stone).isEmpty());
        card(t.two, Zone.BATTLEFIELD, "Tundra");
        card(t.two, Zone.BATTLEFIELD, "Strip Mine");
        assertEquals(List.of("W", "U"), sequencer.manaAbilities(main(), stone).stream().map(ManaAbility::mana).toList());
    }

    @Test
    void jayemdaeTomeCostsFourMana() {
        UUID tome = card(t.one, Zone.BATTLEFIELD, "Jayemdae Tome");
        t.library(t.one, 5);
        GameState poor = main();
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(poor, t.one, tome, null));
        t.mana(t.one, ManaPool.of("UUUUU"));
        GameState state = sequencer.activateAbility(main(), t.one, tome, null).state();
        assertEquals(1, state.players().get(t.one).manaPool().total());
        assertTrue(state.cardInstances().get(tome).tapped());
        assertEquals(1, passBoth(state).players().get(t.one).hand().size());
    }

    @Test
    void mazeOfIthUntapsAnAttackerAndPreventsItsDamage() {
        UUID maze = card(t.two, Zone.BATTLEFIELD, "Maze of Ith");
        UUID giant = card(t.one, Zone.BATTLEFIELD, "Hill Giant"), bears = card(t.one, Zone.BATTLEFIELD, "Grizzly Bears");
        GameState state = main();
        while (sequencer.pendingChoice(state).isEmpty()) state = pass(state);
        state = pass(sequencer.choose(state, t.one, List.of(giant, bears)).state());
        state = passBoth(sequencer.activateAbility(state, t.two, maze, giant).state());
        assertFalse(state.cardInstances().get(giant).tapped());
        while (state.step() != GameStep.POSTCOMBAT_MAIN) state = step(state);
        assertEquals(18, state.players().get(t.two).lifeTotal(), "Only the bears deal damage");
        assertTrue(nextTurn(state).scheduled().noCombatDamage().isEmpty());
    }

    @Test
    void mazeOfIthAlsoPreventsDamageDealtToTheAttacker() {
        UUID maze = card(t.two, Zone.BATTLEFIELD, "Maze of Ith");
        UUID bears = card(t.one, Zone.BATTLEFIELD, "Grizzly Bears"), giant = card(t.two, Zone.BATTLEFIELD, "Hill Giant");
        GameState state = main();
        while (sequencer.pendingChoice(state).isEmpty()) state = pass(state);
        state = passBoth(sequencer.choose(state, t.one, List.of(bears)).state());
        state = pass(sequencer.declareBlockers(state, t.two, Map.of(giant, bears)).state());
        state = passBoth(sequencer.activateAbility(state, t.two, maze, bears).state());
        while (state.step() != GameStep.POSTCOMBAT_MAIN) state = step(state);
        assertEquals(Zone.BATTLEFIELD, state.cardInstances().get(bears).zone());
        assertEquals(0, state.cardInstances().get(giant).markedDamage());
    }

    @Test
    void mishrasFactoryAttacksAsACreatureAndIsALandAgainAfterwards() {
        UUID factory = card(t.one, Zone.BATTLEFIELD, "Mishra's Factory"), other = card(t.one, Zone.BATTLEFIELD, "Mishra's Factory");
        t.library(t.one, 5);
        t.library(t.two, 5);
        t.mana(t.one, ManaPool.of("C"));
        GameState start = main();
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(start, t.one, factory, null), "It must say which ability");
        String animate = key(start, factory, "{1}: "), pump = "activated:tap::until_end_of_turn:+1/+1:creature assembly-worker";
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(start, t.one, other, pump, factory), "It is not a creature yet");
        GameState state = passBoth(sequencer.activateAbility(start, t.one, factory, animate, null).state());
        DerivedCharacteristics now = sequencer.project(state).characteristics(factory);
        assertTrue(now.isCreature() && now.isLand() && now.cardTypes().contains("Artifact"));
        assertEquals("2/2", now.power() + "/" + now.toughness());
        state = passBoth(sequencer.activateAbility(state, t.one, other, pump, factory).state());
        while (sequencer.pendingChoice(state).isEmpty()) state = pass(state);
        state = sequencer.choose(state, t.one, List.of(factory)).state();
        while (state.step() != GameStep.POSTCOMBAT_MAIN) state = step(state);
        assertEquals(17, state.players().get(t.two).lifeTotal());
        assertFalse(sequencer.project(nextTurn(state)).characteristics(factory).isCreature());
    }

    @Test
    void stasisStopsUntappingAndIsPaidForWithAnIsland() {
        UUID stasis = card(t.one, Zone.BATTLEFIELD, "Stasis"), island = card(t.one, Zone.BATTLEFIELD, "Island");
        card(t.one, Zone.BATTLEFIELD, "Forest");
        UUID tapped = t.permanent(t.one, "Swamp", "Basic Land — Swamp", null, true);
        GameState state = passBoth(upkeep());
        assertTrue(state.cardInstances().get(tapped).tapped());
        var choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.PAY_COST, choice.kind());
        assertEquals(List.of(island), choice.options());
        GameState paid = sequencer.choose(state, t.one, List.of(island)).state();
        assertEquals(Zone.BATTLEFIELD, paid.cardInstances().get(stasis).zone());
        assertTrue(paid.cardInstances().get(island).tapped());
        assertTrue(paid.stack().isEmpty());
        assertEquals(0, paid.players().get(t.one).manaPool().total());
        GameState refused = sequencer.choose(state, t.one, List.of()).state();
        assertEquals(Zone.GRAVEYARD, refused.cardInstances().get(stasis).zone());
        assertFalse(refused.cardInstances().get(island).tapped());
    }

    @Test
    void stasisIsSacrificedWithoutAskingWhenNothingCanPay() {
        UUID stasis = card(t.one, Zone.BATTLEFIELD, "Stasis");
        card(t.one, Zone.BATTLEFIELD, "Forest");
        GameState state = passBoth(upkeep());
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(stasis).zone());
    }

    @Test
    void stasisPaidWithCityOfBrassStillHurts() {
        UUID stasis = card(t.one, Zone.BATTLEFIELD, "Stasis"), city = card(t.one, Zone.BATTLEFIELD, "City of Brass");
        GameState state = passBoth(sequencer.choose(passBoth(upkeep()), t.one, List.of(city)).state());
        assertEquals(19, state.players().get(t.one).lifeTotal());
        assertEquals(Zone.BATTLEFIELD, state.cardInstances().get(stasis).zone());
    }

    @Test
    void theAbyssLetsTheActivePlayerChooseANonartifactCreature() {
        card(t.two, Zone.BATTLEFIELD, "The Abyss");
        UUID giant = card(t.one, Zone.BATTLEFIELD, "Hill Giant"), bears = card(t.one, Zone.BATTLEFIELD, "Grizzly Bears");
        UUID golem = t.permanent(t.one, "Golem", "Artifact Creature — Golem", null, false);
        UUID theirs = card(t.two, Zone.BATTLEFIELD, "Hill Giant");
        GameState state = upkeep();
        var choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.CHOOSE_UPKEEP_TARGET, choice.kind());
        assertEquals(t.one, choice.playerId());
        assertEquals(Set.of(giant, bears), Set.copyOf(choice.options()));
        assertFalse(choice.options().contains(golem));
        state = passBoth(sequencer.choose(state, t.one, List.of(bears)).state());
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(bears).zone());
        assertEquals(Zone.BATTLEFIELD, state.cardInstances().get(giant).zone());
        assertEquals(Zone.BATTLEFIELD, state.cardInstances().get(theirs).zone());
    }

    @Test
    void theAbyssAsksNothingWithOneCreatureOrNone() {
        card(t.one, Zone.BATTLEFIELD, "The Abyss");
        assertTrue(upkeep().stack().isEmpty());
        UUID giant = card(t.one, Zone.BATTLEFIELD, "Hill Giant");
        assertEquals(Zone.GRAVEYARD, passBoth(upkeep()).cardInstances().get(giant).zone());
    }

    @Test
    void wheelOfFortuneReplacesBothHands() {
        UUID wheel = card(t.one, Zone.HAND, "Wheel of Fortune");
        UUID mine = t.hand(t.one, "Island", "Basic Land — Island"), theirs = t.hand(t.two, "Island", "Basic Land — Island");
        t.library(t.one, 10);
        t.library(t.two, 10);
        t.mana(t.one, ManaPool.of("RRR"));
        GameState state = passBoth(cast(main(), t.one, wheel, null, "RRR"));
        for (PlayerId player : List.of(t.one, t.two)) {
            assertEquals(7, state.players().get(player).hand().size());
            assertEquals(3, state.players().get(player).library().size());
        }
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(mine).zone());
        assertEquals(List.of(theirs), state.players().get(t.two).graveyard());
    }

    @Test
    void fireballDividesItsDamageRoundedDown() {
        UUID fireball = card(t.one, Zone.HAND, "Fireball");
        UUID bears = card(t.two, Zone.BATTLEFIELD, "Grizzly Bears"), giant = card(t.two, Zone.BATTLEFIELD, "Hill Giant");
        t.mana(t.one, ManaPool.of("RRRRRRRRRR"));
        GameState state = main();
        LegalChoices.LegalAction action = new LegalChoices(sequencer).actions(state, t.one).getFirst();
        assertEquals(9, action.maximumX());
        assertEquals(4, action.maximumTargets());
        List<UUID> more = List.of(giant, t.two.value());
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(state, t.one,
                new CastRequest(fireball, bears, 7, ManaPool.of("RRRRRRRR"), more)), "Two more targets cost two more mana");
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(state, t.one,
                new CastRequest(fireball, bears, 7, ManaPool.of("RRRRRRRRR"), List.of(bears))));
        GameState after = passBoth(sequencer.castSpell(state, t.one, new CastRequest(fireball, bears, 7, ManaPool.of("RRRRRRRRRR"), more)).state());
        assertEquals(18, after.players().get(t.two).lifeTotal());
        assertEquals(Zone.GRAVEYARD, after.cardInstances().get(bears).zone());
        assertEquals(2, after.cardInstances().get(giant).markedDamage());
    }

    @Test
    void cityInABottleRemovesArabianNightsCardsAndForbidsNewOnes() {
        UUID bottle = card(t.one, Zone.HAND, "City in a Bottle"), library = card(t.one, Zone.HAND, "Library of Alexandria");
        UUID mine = card(t.one, Zone.BATTLEFIELD, "City of Brass"), theirs = card(t.two, Zone.BATTLEFIELD, "City of Brass");
        UUID mountain = card(t.two, Zone.BATTLEFIELD, "Mountain");
        t.mana(t.one, ManaPool.of("CC"));
        GameState state = passBoth(cast(main(), t.one, bottle, null, "CC"));
        assertEquals(1, state.stack().size());
        state = passBoth(state);
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(mine).zone());
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(theirs).zone());
        assertEquals(Zone.BATTLEFIELD, state.cardInstances().get(mountain).zone());
        assertEquals(Zone.BATTLEFIELD, state.cardInstances().get(bottle).zone());
        assertTrue(state.stack().isEmpty());
        GameState after = state;
        assertThrows(GameRuleViolation.class, () -> sequencer.playLand(after, t.one, library));
    }

    @Test
    void copyArtifactBecomesTheArtifactUntilItLeaves() {
        UUID copy = card(t.one, Zone.HAND, "Copy Artifact"), ring = card(t.two, Zone.BATTLEFIELD, "Sol Ring");
        UUID boomerang = card(t.one, Zone.HAND, "Boomerang");
        t.mana(t.one, ManaPool.of("UUUU"));
        GameState state = passBoth(cast(main(), t.one, copy, null, "UU"));
        assertEquals(List.of(ring), sequencer.pendingChoice(state).orElseThrow().options());
        GameState plain = sequencer.choose(state, t.one, List.of()).state();
        assertEquals("Copy Artifact", name(plain, copy));
        state = sequencer.choose(state, t.one, List.of(ring)).state();
        assertEquals("Sol Ring", name(state, copy));
        assertEquals(Set.of("Artifact", "Enchantment"), sequencer.project(state).characteristics(copy).cardTypes());
        assertEquals("CC", sequencer.manaAbilities(state, copy).getFirst().mana());
        state = passBoth(cast(state, t.one, boomerang, copy, "UU"));
        assertEquals("Copy Artifact", name(state, copy));
        assertEquals("Sol Ring", name(state, ring));
    }

    @Test
    void paralyzeKeepsACreatureTappedUntilItsControllerPays() {
        UUID paralyze = card(t.one, Zone.HAND, "Paralyze"), giant = card(t.two, Zone.BATTLEFIELD, "Hill Giant");
        for (int i = 0; i < 4; i++) card(t.two, Zone.BATTLEFIELD, "Forest");
        t.library(t.two, 5);
        t.mana(t.one, ManaPool.of("B"));
        GameState state = passBoth(passBoth(cast(main(), t.one, paralyze, giant, "B")));
        assertTrue(state.cardInstances().get(giant).tapped());
        while (sequencer.pendingChoice(state).filter(c -> c.kind() == ChoiceKind.PAY_COST).isEmpty()) state = step(state);
        assertEquals(t.two, state.activePlayerId());
        assertTrue(state.cardInstances().get(giant).tapped(), "It did not untap");
        GameState refused = sequencer.choose(state, t.two, List.of()).state();
        assertTrue(refused.cardInstances().get(giant).tapped());
        assertEquals(Zone.BATTLEFIELD, refused.cardInstances().get(paralyze).zone());
        for (int left = 4; left > 0; left--) {
            var choice = sequencer.pendingChoice(state).orElseThrow();
            assertEquals(left, choice.options().size());
            state = sequencer.choose(state, t.two, choice.options().subList(0, 1)).state();
        }
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertFalse(state.cardInstances().get(giant).tapped());
        assertEquals(0, state.players().get(t.two).manaPool().total());
    }

    /** Paying to untap something that is untapped does nothing, so the player is not asked. The trigger is still there to respond to. */
    @Test
    void manaVaultAsksForPaymentOnlyWhenItIsTapped() {
        for (boolean tapped : List.of(false, true)) {
            TestTable table = new TestTable();
            UUID vault = table.card(table.two, Zone.BATTLEFIELD, CATALOG.find("Mana Vault").orElseThrow());
            for (int i = 0; i < 4; i++) table.card(table.two, Zone.BATTLEFIELD, CATALOG.find("Forest").orElseThrow());
            table.library(table.one, 5);
            table.library(table.two, 5);
            GameState state = sequencer.start(table.state(1, GameStep.UNTAP)).state();
            if (tapped) state = Zones.withCard(state, state.cardInstances().get(vault).withTapped(true));
            boolean triggered = false, asked = false;
            while (state.activePlayerId().equals(table.one) || state.step() == GameStep.UNTAP || state.step() == GameStep.UPKEEP) {
                triggered |= state.activePlayerId().equals(table.two) && !state.stack().isEmpty();
                if (sequencer.pendingChoice(state).filter(choice -> choice.kind() == ChoiceKind.PAY_COST).isPresent()) {
                    asked = true;
                    state = sequencer.choose(state, table.two, List.of()).state();
                } else state = step(state);
            }
            assertTrue(triggered);
            assertEquals(tapped, asked);
            assertEquals(tapped, state.cardInstances().get(vault).tapped());
        }
    }

    @Test
    void balanceMakesThePlayerWithMoreChooseWhatToLose() {
        UUID balance = card(t.one, Zone.HAND, "Balance");
        card(t.one, Zone.BATTLEFIELD, "Plains");
        UUID kept = card(t.two, Zone.BATTLEFIELD, "Forest"), lost = card(t.two, Zone.BATTLEFIELD, "Swamp");
        UUID hand = t.hand(t.two, "Island", "Basic Land — Island"), giant = card(t.two, Zone.BATTLEFIELD, "Hill Giant");
        t.mana(t.one, ManaPool.of("WW"));
        GameState state = passBoth(cast(main(), t.one, balance, null, "WW"));
        var choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.SACRIFICE_LANDS, choice.kind());
        assertEquals(t.two, choice.playerId());
        assertEquals(1, choice.minimum());
        state = sequencer.choose(state, t.two, List.of(lost)).state();
        assertTrue(sequencer.pendingChoice(state).isEmpty(), "The only card and creature are lost without asking");
        assertEquals(Zone.BATTLEFIELD, state.cardInstances().get(kept).zone());
        assertEquals(Set.of(lost, hand, giant), Set.copyOf(state.players().get(t.two).graveyard()));
        assertEquals(List.of(balance), state.players().get(t.one).graveyard());
    }

    @Test
    void recallReturnsAsManyCardsAsWereDiscarded() {
        UUID recall = card(t.one, Zone.HAND, "Recall"), lotus = card(t.one, Zone.GRAVEYARD, "Black Lotus");
        UUID bolt = card(t.one, Zone.GRAVEYARD, "Lightning Bolt");
        List<UUID> discards = List.of(t.hand(t.one, "Island", "Basic Land — Island"), t.hand(t.one, "Island", "Basic Land — Island"));
        UUID kept = t.hand(t.one, "Island", "Basic Land — Island");
        t.mana(t.one, ManaPool.of("UUUUU"));
        GameState state = passBoth(sequencer.castSpell(main(), t.one, new CastRequest(recall, null, 2, ManaPool.of("UUUUU"))).state());
        assertEquals(ChoiceKind.DISCARD_CARDS, sequencer.pendingChoice(state).orElseThrow().kind());
        state = sequencer.choose(state, t.one, discards).state();
        var choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.RETURN_TO_HAND, choice.kind());
        assertEquals(2, choice.minimum());
        assertEquals(4, choice.options().size());
        state = sequencer.choose(state, t.one, List.of(lotus, bolt)).state();
        assertEquals(Set.of(kept, lotus, bolt), Set.copyOf(state.players().get(t.one).hand()));
        assertEquals(List.of(recall), state.players().get(t.one).exile());
    }

    /** The house rule for Chaos Orb, played with many shuffles. */
    @Test
    void chaosOrbIsDecidedByBlackjack() {
        Set<String> seen = new HashSet<>();
        for (int seed = 0; seed < 60; seed++) {
            RulesSequencer game = new RulesSequencer(new Random(seed));
            TestTable table = new TestTable();
            UUID orb = table.card(table.one, Zone.BATTLEFIELD, CATALOG.find("Chaos Orb").orElseThrow());
            UUID giant = table.card(table.two, Zone.BATTLEFIELD, CATALOG.find("Hill Giant").orElseThrow());
            table.mana(table.one, ManaPool.of("C"));
            GameState state = table.state(2, GameStep.PRECOMBAT_MAIN).recordTurnStart();
            state = state.next(state.players(), state.cardInstances(), state.stack(), state.step(), PriorityState.forPlayer(table.one));
            state = game.activateAbility(state, table.one, orb, null).state();
            state = game.pass(game.pass(state, table.one).state(), table.two).state();
            boolean gentleman = seed % 2 == 1;
            assertEquals(ChoiceKind.ORB_AIM, game.pendingChoice(state).orElseThrow().kind());
            assertEquals(table.one, game.pendingChoice(state).orElseThrow().playerId());
            assertEquals(List.of(giant), game.pendingChoice(state).orElseThrow().options());
            state = game.choose(state, table.one, List.of(giant)).state();
            assertEquals(List.of(giant), state.scheduled().blackjack().aims(), "Both players know what is at stake before they choose how to play");
            assertEquals(ChoiceKind.ORB_GENTLEMAN, game.pendingChoice(state).orElseThrow().kind());
            state = game.choose(state, table.one, gentleman ? List.of(orb) : List.of()).state();
            assertEquals(gentleman, state.scheduled().blackjack().gentleman(), "The player who flips decides");
            var choice = game.pendingChoice(state);
            assertTrue(choice.stream().allMatch(next -> next.kind() == ChoiceKind.ORB_DRAW), "The opponent is not asked");
            while (choice.isPresent() && choice.get().kind() == ChoiceKind.ORB_DRAW) {
                boolean draws = state.scheduled().blackjack().total(choice.get().playerId()) < 15;
                state = game.choose(state, choice.get().playerId(), draws ? List.of(orb) : List.of()).state();
                choice = game.pendingChoice(state);
            }
            Blackjack round = state.scheduled().blackjack();
            int own = round.total(table.one), other = round.total(table.two);
            boolean hit = own <= 21 && (gentleman ? other > 21 || own >= other : own >= 15);
            assertEquals(hit ? Blackjack.Result.HIT : Blackjack.Result.MISS, round.result());
            assertTrue(choice.isEmpty(), "Nothing is chosen after the cards");
            assertEquals(hit ? Zone.GRAVEYARD : Zone.BATTLEFIELD, state.cardInstances().get(giant).zone());
            assertEquals(Zone.GRAVEYARD, state.cardInstances().get(orb).zone());
            assertTrue(state.stack().isEmpty());
            assertEquals(table.one, holder(state));
            seen.add(gentleman + " " + round.result());
        }
        assertEquals(4, seen.size(), seen.toString());
    }

    /** Both players must agree to a real card. Then the one who flips says whether it hit, and no playing cards are drawn. */
    @Test
    void aRealCardIsFlippedWhenBothAgree() {
        for (boolean hit : List.of(true, false)) {
            UUID[] ids = new UUID[2];
            GameState state = realFlip(ids);
            assertEquals(ChoiceKind.ORB_REAL, sequencer.pendingChoice(state).orElseThrow().kind());
            GameState asked = state;
            assertThrows(GameRuleViolation.class, () -> sequencer.choose(asked, asked.scheduled().blackjack().flipper(), List.of(ids[0])), "Nobody can say yes to themselves");
            PlayerId flipper = state.scheduled().blackjack().flipper(), other = sequencer.pendingChoice(state).orElseThrow().playerId();
            assertNotEquals(flipper, other);
            state = sequencer.choose(state, other, List.of(ids[0])).state();
            PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
            assertEquals(List.of(ChoiceKind.ORB_HIT, flipper), List.of(choice.kind(), choice.playerId()));
            state = sequencer.choose(state, flipper, hit ? List.of(ids[0]) : List.of()).state();
            Blackjack round = state.scheduled().blackjack();
            assertEquals(hit ? Blackjack.Result.HIT : Blackjack.Result.MISS, round.result());
            assertTrue(round.wasReal() && round.hands().isEmpty());
            assertEquals(hit ? Zone.GRAVEYARD : Zone.BATTLEFIELD, state.cardInstances().get(ids[1]).zone());
            assertEquals(Zone.GRAVEYARD, state.cardInstances().get(ids[0]).zone());
            assertTrue(state.stack().isEmpty() && sequencer.pendingChoice(state).isEmpty());
        }
    }

    /** After a no, the flipper chooses between the two kinds of blackjack, and cannot ask again. */
    @Test
    void theOpponentCanSayNoToARealCard() {
        UUID[] ids = new UUID[2];
        GameState state = realFlip(ids);
        PlayerId flipper = state.scheduled().blackjack().flipper();
        state = sequencer.choose(state, sequencer.pendingChoice(state).orElseThrow().playerId(), List.of()).state();
        PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(List.of(ChoiceKind.ORB_GENTLEMAN, flipper, List.of(ids[0])), List.of(choice.kind(), choice.playerId(), choice.options()));
        GameState refused = state;
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(refused, flipper, List.of(flipper.value())));
        state = sequencer.choose(state, flipper, List.of()).state();
        assertEquals(2, state.scheduled().blackjack().hands().get(flipper).size(), "The blackjack is played as always");
    }

    /** Aims Chaos Orb at a Hill Giant and asks for a real card. Puts the ids of the two in the list. */
    private GameState realFlip(UUID[] ids) {
        TestTable table = new TestTable();
        ids[0] = table.card(table.one, Zone.BATTLEFIELD, CATALOG.find("Chaos Orb").orElseThrow());
        ids[1] = table.card(table.two, Zone.BATTLEFIELD, CATALOG.find("Hill Giant").orElseThrow());
        table.mana(table.one, ManaPool.of("C"));
        GameState state = table.state(2, GameStep.PRECOMBAT_MAIN).recordTurnStart();
        state = state.next(state.players(), state.cardInstances(), state.stack(), state.step(), PriorityState.forPlayer(table.one));
        state = sequencer.activateAbility(state, table.one, ids[0], null).state();
        state = sequencer.pass(sequencer.pass(state, table.one).state(), table.two).state();
        state = sequencer.choose(state, table.one, List.of(ids[1])).state();
        assertEquals(List.of(ids[0], table.one.value()), sequencer.pendingChoice(state).orElseThrow().options());
        return sequencer.choose(state, table.one, List.of(table.one.value())).state();
    }

    @Test
    void chaosOrbIsOnlyDestroyedWhenThereIsNothingToHit() {
        UUID orb = card(t.one, Zone.BATTLEFIELD, "Chaos Orb");
        t.mana(t.one, ManaPool.of("C"));
        GameState state = passBoth(sequencer.activateAbility(main(), t.one, orb, null).state());
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertNull(state.scheduled().blackjack());
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(orb).zone());
        assertTrue(state.stack().isEmpty());
    }

    @Test
    void chaosOrbDoesNothingWhenItIsGone() {
        UUID orb = card(t.one, Zone.BATTLEFIELD, "Chaos Orb"), disenchant = card(t.one, Zone.HAND, "Disenchant");
        t.mana(t.one, ManaPool.of("CWW"));
        GameState state = sequencer.activateAbility(main(), t.one, orb, null).state();
        state = passBoth(passBoth(cast(state, t.one, disenchant, orb, state.players().get(t.one).manaPool().colorless() > 0 ? "CW" : "WW")));
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertTrue(state.stack().isEmpty());
        assertNull(state.scheduled().blackjack());
    }

    /** Asked at a real table on 2026-12-29 and answered by a judge: the ability has no target, so it is flipped at something else. */
    @Test
    void chaosOrbIsStillFlippedWhenAPermanentIsReturnedInResponse() {
        UUID orb = card(t.one, Zone.BATTLEFIELD, "Chaos Orb"), winterOrb = card(t.two, Zone.BATTLEFIELD, "Winter Orb");
        UUID giant = card(t.two, Zone.BATTLEFIELD, "Hill Giant"), boomerang = card(t.two, Zone.HAND, "Boomerang"), late = card(t.two, Zone.HAND, "Boomerang");
        t.mana(t.one, ManaPool.of("C"));
        t.mana(t.two, ManaPool.of("UUUU"));
        GameState state = sequencer.activateAbility(main(), t.one, orb, null).state();
        assertTrue(sequencer.pendingChoice(state).isEmpty(), "Nothing is chosen before the ability resolves");
        state = cast(sequencer.pass(state, t.one).state(), t.two, boomerang, winterOrb, "UU");
        state = passBoth(state);
        assertEquals(Zone.HAND, state.cardInstances().get(winterOrb).zone());
        assertEquals(1, state.stack().size(), "Chaos Orb is still waiting to resolve");
        state = passBoth(state);
        var choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.ORB_AIM, choice.kind());
        assertEquals(t.one, choice.playerId());
        assertEquals(List.of(giant), choice.options());
        GameState flipping = sequencer.choose(state, t.one, List.of(giant)).state();
        assertThrows(GameRuleViolation.class, () -> cast(flipping, t.two, late, giant, "UU"), "It is too late to respond once the flip has begun");
    }

    @Test
    void blackjackCountsAcesAndNeverRepeatsACard() {
        PlayerId player = t.one;
        for (var hand : Map.of(List.of("A♠", "K♥"), 21, List.of("A♠", "A♥", "9♣"), 21, List.of("A♠", "K♥", "5♦"), 16,
                List.of("10♠", "J♥", "2♦"), 22).entrySet()) {
            assertEquals(hand.getValue(), new Blackjack("Chaos Orb", player, List.of(), false, Map.of(player, hand.getKey()), Blackjack.Result.PLAYING).total(player));
        }
        Blackjack round = Blackjack.start("Chaos Orb", player, List.of()).withGentleman(true);
        for (int i = 0; i < 52; i++) round = round.draw(i % 2 == 0 ? player : t.two, new Random(i));
        Set<String> all = new HashSet<>(round.hands().get(player));
        all.addAll(round.hands().get(t.two));
        assertEquals(52, all.size());
        assertEquals(Blackjack.Result.HIT, alone("8♠", "7♥"));
        assertEquals(Blackjack.Result.MISS, alone("7♠", "7♥"));
        assertEquals(Blackjack.Result.MISS, alone("10♠", "7♥", "5♥"));
    }

    @Test
    void theFlipperWinsATieAndCannotBeStoppedWith21() {
        assertEquals(Blackjack.Result.HIT, against(List.of("10♠", "8♥"), List.of("9♠", "9♥")), "The same total is enough");
        assertEquals(Blackjack.Result.HIT, against(List.of("4♠", "8♥"), List.of("10♣", "6♦", "9♥")), "The opponent has too much");
        assertEquals(Blackjack.Result.MISS, against(List.of("10♠", "8♥"), List.of("10♥", "9♥")));
        assertEquals(Blackjack.Result.MISS, against(List.of("10♠", "8♥", "4♥"), List.of()));
        assertTrue(gentleman(List.of("10♠", "K♥"), List.of()).canBeStopped());
        assertFalse(gentleman(List.of("10♠", "A♥"), List.of()).canBeStopped());
        assertEquals(Blackjack.Result.HIT, against(List.of("10♠", "A♥"), List.of()));
    }

    private Blackjack gentleman(List<String> own, List<String> other) {
        return new Blackjack("Chaos Orb", t.one, List.of(), true, other.isEmpty() ? Map.of(t.one, own) : Map.of(t.one, own, t.two, other), Blackjack.Result.PLAYING);
    }

    private Blackjack.Result against(List<String> own, List<String> other) { return gentleman(own, other).finish().result(); }

    private Blackjack.Result alone(String... cards) {
        return new Blackjack("Chaos Orb", t.one, List.of(), false, Map.of(t.one, List.of(cards)), Blackjack.Result.PLAYING).finish().result();
    }

    /** The server asks this question after every step, so it must stay quick with many ways to make mana. */
    @Test
    void manyAnyColorSourcesDoNotMakeTheServerSlow() {
        for (int i = 0; i < 4; i++) card(t.one, Zone.BATTLEFIELD, "City of Brass");
        for (int i = 0; i < 4; i++) card(t.one, Zone.BATTLEFIELD, "Fellwar Stone");
        for (int i = 0; i < 4; i++) card(t.one, Zone.BATTLEFIELD, "Underground Sea");
        for (String land : List.of("Plains", "Island", "Swamp", "Mountain", "Forest")) card(t.two, Zone.BATTLEFIELD, land);
        for (int i = 0; i < 7; i++) card(t.one, Zone.HAND, "Counterspell");
        GameState state = main();
        LegalChoices choices = new LegalChoices(sequencer);
        long milliseconds = AutoTapTest.quickest(() -> assertFalse(choices.canAct(state, t.one)));
        System.out.println("canAct took " + milliseconds + " ms");
        assertTrue(milliseconds < 1_000, milliseconds + " ms");
    }

    private GameState upkeep() { return sequencer.start(t.state(2, GameStep.UNTAP)).state(); }

    private String key(GameState state, UUID permanent, String text) {
        return new LegalChoices(sequencer).actions(state, t.one).stream()
                .filter(a -> a.cardId().equals(permanent) && a.text() != null && a.text().startsWith(text)).findFirst().orElseThrow().ability();
    }

    private static String name(GameState state, UUID card) {
        return state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).name();
    }

    private UUID card(PlayerId player, Zone zone, String name) {
        return t.card(player, zone, CATALOG.find(name).orElseThrow());
    }

    /** The first main phase of turn 2 without its draw, so tests know which cards are where. */
    private GameState main() { return mainWithMana(t.two, ""); }

    private GameState mainWithMana(PlayerId other, String mana) {
        if (!mana.isEmpty()) t.mana(other, ManaPool.of(mana));
        GameState table = t.state(2, GameStep.PRECOMBAT_MAIN).recordTurnStart();
        return table.next(table.players(), table.cardInstances(), table.stack(), table.step(), PriorityState.forPlayer(t.one));
    }

    private GameState cast(GameState state, PlayerId player, UUID card, UUID target, String mana) {
        return sequencer.castSpell(state, player, new CastRequest(card, target, 0, ManaPool.of(mana))).state();
    }

    private static PlayerId holder(GameState state) { return state.priority().playerWithPriority().orElseThrow(); }

    private GameState pass(GameState state) { return sequencer.pass(state, holder(state)).state(); }

    private GameState passBoth(GameState state) { return pass(pass(state)); }

    /** Passes once, or answers a required choice as simply as possible. */
    private GameState step(GameState state) {
        return sequencer.pendingChoice(state).map(choice -> choice.kind() == ChoiceKind.DECLARE_BLOCKERS
                ? sequencer.declareBlockers(state, choice.playerId(), Map.of()).state()
                : sequencer.choose(state, choice.playerId(), choice.options().subList(0, choice.minimum())).state())
                .orElseGet(() -> pass(state));
    }

    private GameState nextTurn(GameState state) {
        GameState next = state;
        while (next.turnNumber() == state.turnNumber()) next = step(next);
        return next;
    }
}
