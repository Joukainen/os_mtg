package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.AutoTap.Tap;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UndoableManaTest extends CardRulesTest {
    private GameState now;
    private UndoableMana undoable = UndoableMana.NONE;

    private void begin() { now = pools(main(), ManaPool.empty(), null); }

    private void tap(UUID card, String mana) {
        List<Tap> taps = List.of(new Tap(card, mana));
        GameState after = sequencer.tapForMana(now, t.one, taps).state();
        undoable = sequencer.tapped(undoable, t.one, now, taps, after);
        now = after;
    }

    private void go(EngineResult result) {
        now = result.state();
        undoable = sequencer.goOn(undoable, now);
    }

    private void cast(UUID card, String mana, UUID target) { go(sequencer.castSpell(now, t.one, new CastRequest(card, target, 0, ManaPool.of(mana)))); }

    private void bothPass() {
        go(sequencer.pass(now, t.one));
        go(sequencer.pass(now, t.two));
    }

    private void undo(UUID card) {
        long revision = now.revision();
        UndoableMana.Undone undone = sequencer.undoMana(undoable, now, t.one, card);
        now = undone.result().state();
        undoable = undone.left();
        assertTrue(now.revision() > revision);
    }

    private List<UUID> possible() { return undoable.permanents(now, t.one); }
    private boolean tapped(UUID card) { return now.cardInstances().get(card).tapped(); }
    private ManaPool pool() { return now.players().get(t.one).manaPool(); }

    @Test
    void whatASpellDidNotUseCanBeTakenBackAlsoAfterItHasResolved() {
        UUID first = mine("Mountain"), second = mine("Mountain"), third = mine("Mountain"), bolt = hand(t.one, "Lightning Bolt");
        begin();
        for (UUID land : List.of(first, second, third)) tap(land, "R");
        cast(bolt, "R", t.two.value());
        assertEquals(List.of(first, second, third), possible());
        bothPass();
        assertEquals(17, life(now, t.two));
        undo(third);
        undo(first);
        assertEquals(ManaPool.empty(), pool());
        assertFalse(tapped(first) || tapped(third));
        assertTrue(tapped(second));
        assertEquals(List.of(), possible());
        assertThrows(GameRuleViolation.class, () -> undo(second));
    }

    @Test
    void takingEverythingBackLeavesWhatHasBeenSpent() {
        UUID mountain = mine("Mountain"), ring = mine("Sol Ring"), island = mine("Island"), bolt = hand(t.one, "Lightning Bolt");
        begin();
        tap(mountain, "R");
        tap(ring, "CC");
        cast(bolt, "R", t.two.value());
        tap(island, "U");
        assertEquals(List.of(ring, island), possible());
        undo(null);
        assertTrue(tapped(mountain));
        assertFalse(tapped(ring) || tapped(island));
        assertEquals(ManaPool.empty(), pool());
    }

    @Test
    void halfOfTheManaIsNotEnough() {
        UUID ring = mine("Sol Ring"), other = hand(t.one, "Sol Ring");
        begin();
        tap(ring, "CC");
        cast(other, "C", null);
        assertEquals(List.of(), possible());
    }

    @Test
    void otherManaDoesNotGiveBackWhatWasSpent() {
        UUID swamp = mine("Swamp"), ritual = hand(t.one, "Dark Ritual");
        begin();
        tap(swamp, "B");
        cast(ritual, "B", null);
        bothPass();
        assertEquals(ManaPool.of("BBB"), pool());
        assertEquals(List.of(), possible());
    }

    @Test
    void lotusAndCityComeBackUntilSomethingElseIsDone() {
        UUID mountain = mine("Mountain"), lotus = mine("Black Lotus"), city = mine("City of Brass"), bolt = hand(t.one, "Lightning Bolt");
        begin();
        GameState before = now;
        tap(mountain, "R");
        tap(lotus, sequencer.manaAbilities(now, lotus).getFirst().mana());
        tap(city, "U");
        assertEquals(List.of(mountain, lotus, city), possible());
        undo(city);
        assertTrue(now.stack().isEmpty());
        undo(lotus);
        assertTrue(now.players().get(t.one).battlefield().contains(lotus));
        assertEquals(ManaPool.of("R"), pool());
        tap(lotus, sequencer.manaAbilities(now, lotus).getFirst().mana());
        undo(null);
        assertEquals(before.players(), now.players());
        assertEquals(before.cardInstances(), now.cardInstances());

        tap(lotus, sequencer.manaAbilities(now, lotus).getFirst().mana());
        tap(mountain, "R");
        cast(bolt, "R", t.two.value());
        assertFalse(possible().contains(lotus));
    }

    @Test
    void restrictedManaIsTakenBackWithItsRestriction() {
        UUID workshop = mine("Mishra's Workshop"), mountain = mine("Mountain"), bolt = hand(t.one, "Lightning Bolt");
        begin();
        tap(workshop, sequencer.manaAbilities(now, workshop).getFirst().mana());
        tap(mountain, "R");
        cast(bolt, "R", t.two.value());
        assertEquals(List.of(workshop), possible());
        undo(workshop);
        assertFalse(tapped(workshop));
        assertEquals(ManaPool.empty(), pool());
        assertTrue(now.scheduled().facts().stream().noneMatch(fact -> fact.key().startsWith("restricted:")));
    }

    @Test
    void restrictedManaThatIsPartlySpentStays() {
        UUID workshop = mine("Mishra's Workshop"), ring = hand(t.one, "Sol Ring");
        begin();
        tap(workshop, sequencer.manaAbilities(now, workshop).getFirst().mana());
        assertEquals(List.of(new RulesSequencer.LimitedMana("CCC", "artifact")), RulesSequencer.limitedMana(now, t.one));
        cast(ring, "C", null);
        assertEquals(List.of(new RulesSequencer.LimitedMana("CC", "artifact")), RulesSequencer.limitedMana(now, t.one));
        assertEquals(List.of(), possible());
    }

    @Test
    void nothingCanBeTakenBackInTheNextStep() {
        UUID mountain = mine("Mountain"), bolt = hand(t.one, "Lightning Bolt"), second = mine("Mountain");
        begin();
        tap(mountain, "R");
        tap(second, "R");
        cast(bolt, "R", t.two.value());
        bothPass();
        assertEquals(2, possible().size());
        GameStep step = now.step();
        bothPass();
        assertNotEquals(step, now.step());
        assertEquals(List.of(), possible());
    }

    @Test
    void theOpponentCannotTakeItBack() {
        UUID mountain = mine("Mountain");
        begin();
        tap(mountain, "R");
        assertEquals(List.of(), undoable.permanents(now, t.two));
        assertThrows(GameRuleViolation.class, () -> sequencer.undoMana(undoable, now, t.two, null));
    }
}
