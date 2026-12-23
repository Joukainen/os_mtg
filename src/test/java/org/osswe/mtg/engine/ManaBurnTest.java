package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.AutoTap.Doubt;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ManaBurnTest extends CardRulesTest {
    private static GameState burning(GameState state) {
        return state.withScheduled(state.scheduled().with(edit -> edit.facts.add(new Scheduled.Fact(ManaBurn.KEY, state.activePlayerId(), null, null, 1))));
    }

    /** The first main phase with this mana for the first player only. */
    private GameState withMana(String mana) { return pools(pools(main(), ManaPool.empty(), null), ManaPool.of(mana), t.one); }

    @Test
    void unspentManaCostsLifeOnlyByRulesWithManaBurn() {
        GameState plain = withMana("RRG");
        GameState after = pass(pass(plain));
        assertEquals(List.of(20, 0), List.of(life(after, t.one), after.players().get(t.one).manaPool().total()));

        GameState first = pass(burning(plain));
        EngineResult ended = sequencer.pass(first, t.two);
        assertEquals(List.of(17, 20), List.of(life(ended.state(), t.one), life(ended.state(), t.two)));
        assertEquals(0, ended.state().players().get(t.one).manaPool().total());
        List<EngineEvent> burned = ended.events().stream().filter(event -> event.type() == EventType.MANA_BURNED).toList();
        assertEquals(1, burned.size());
        assertEquals(t.one.value(), burned.getFirst().playerId());
        assertEquals(3, burned.getFirst().amount());
        assertTrue(ended.events().stream().noneMatch(event -> event.type() == EventType.DAMAGE_DEALT));
    }

    @Test
    void manaBurnIsStillThereInTheNextTurns() {
        GameState later = nextTurn(burning(withMana("")));
        assertEquals(20, life(later, t.one));
        while (!later.priority().isOpen()) later = onwards(later);
        GameState after = pass(pass(pools(later, ManaPool.of("UU"), t.one)));
        assertEquals(18, life(after, t.one));
    }

    @Test
    void aPlayerCanLoseToManaBurnAndBothCanAtOnce() {
        GameState state = burning(withMana("RR"));
        state = Zones.withPlayer(state, state.players().get(t.one).withLifeTotal(2));
        EngineResult lost = sequencer.pass(pass(state), t.two);
        assertEquals(List.of(t.one.value()), lost.events().stream().filter(event -> event.type() == EventType.PLAYER_LOST).map(EngineEvent::playerId).toList());
        assertNotEquals(GameStatus.ACTIVE, lost.state().status());

        state = Zones.withPlayer(state, state.players().get(t.two).withLifeTotal(1).withManaPool(ManaPool.of("G")));
        assertEquals(2, sequencer.pass(pass(state), t.two).events().stream().filter(event -> event.type() == EventType.PLAYER_LOST).count());
    }

    @Test
    void theGameInsideShahrazadHasItToo() {
        UUID shahrazad = hand(t.one, "Shahrazad");
        for (PlayerId player : List.of(t.one, t.two)) for (int i = 0; i < 12; i++) t.card(player, Zone.LIBRARY, CATALOG.find("Plains").orElseThrow());
        assertTrue(ManaBurn.applies(resolveTop(cast(burning(main()), t.one, shahrazad, null))));
    }

    @Test
    void thePlayerIsAskedBeforeAPaymentLeavesManaOver() {
        mine("Sol Ring");
        UUID statue = hand(t.one, "Jade Statue"), vise = hand(t.one, "Black Vise");
        GameState state = withMana("");
        assertEquals(Set.of(), sequencer.planPayment(state, t.one, vise, null, List.of(), 0).doubts());
        assertEquals(Set.of(Doubt.MANA_BURN), sequencer.planPayment(burning(state), t.one, vise, null, List.of(), 0).doubts());
        for (int i = 0; i < 2; i++) mine("Mountain");
        t.library(t.one, 1);
        GameState more = withMana("");
        assertEquals(Set.of(), sequencer.planPayment(burning(more), t.one, vise, null, List.of(), 0).doubts(), "A Mountain pays exactly");
        assertEquals(Set.of(), sequencer.planPayment(burning(more), t.one, statue, null, List.of(), 0).doubts());
    }
}
