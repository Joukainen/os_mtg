package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The nine cards that needed new rules, or combine existing ones, taken from the card files. */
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
        assertEquals(new HashSet<>(state.players().get(t.one).library()), new HashSet<>(choice.options()));
        assertNotEquals(state.players().get(t.one).library(), choice.options(), "The order of the library must stay unknown");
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
