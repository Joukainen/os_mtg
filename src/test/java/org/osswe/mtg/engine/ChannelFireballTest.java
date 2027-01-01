package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The oldest way to win on the first turn, with real mana all the way. */
class ChannelFireballTest extends CardRulesTest {
    private GameState begin() {
        t.library(t.one, 6);
        t.library(t.two, 6);
        return passUntil(sequencer.start(t.state(1, GameStep.UNTAP)).state(), GameStep.PRECOMBAT_MAIN);
    }

    private GameState tap(GameState state, UUID permanent, String mana) {
        ManaAbility ability = sequencer.manaAbilities(state, permanent).stream().filter(one -> one.mana().startsWith(mana)).findFirst().orElseThrow();
        return sequencer.activateManaAbility(state, t.one, permanent, ability).state();
    }

    private GameState payLife(GameState state, UUID channel, int life) {
        GameState next = state;
        for (int i = 0; i < life; i++) {
            var action = new LegalChoices(sequencer).actions(next, t.one).stream().filter(one -> one.cardId().equals(channel)).findFirst().orElseThrow();
            next = sequencer.activateAbility(next, t.one, channel, action.ability(), action.targets(), 0).state();
        }
        return next;
    }

    private static int lifeOf(GameState state, PlayerId player) { return state.players().get(player).lifeTotal(); }

    @Test
    void mountainLotusChannelAndFireballWinOnTheFirstTurn() {
        UUID mountain = hand(t.one, "Mountain"), lotus = hand(t.one, "Black Lotus"), channel = hand(t.one, "Channel"), fireball = hand(t.one, "Fireball");
        GameState state = sequencer.playLand(begin(), t.one, mountain).state();
        state = resolve(castIn(state, t.one, lotus, null, 0));
        state = resolve(castIn(tap(state, lotus, "G"), t.one, channel, null, 0));
        assertEquals(1, state.players().get(t.one).manaPool().green(), "One green of the Lotus is left");
        state = tap(payLife(state, channel, 19), mountain, "R");
        assertEquals(1, lifeOf(state, t.one));
        state = resolve(castIn(state, t.one, fireball, t.two.value(), 20));
        assertEquals(0, lifeOf(state, t.two));
        assertEquals(1, lifeOf(state, t.one));
        assertEquals(GameStatus.COMPLETED, state.status());
    }

    /** Channel needs two green and Fireball one red, and what Channel makes has no color. */
    @Test
    void oneForestAndOneMoxAreNotEnough() {
        for (String mox : List.of("Mox Emerald", "Mox Ruby")) {
            TestTable fresh = new TestTable();
            UUID forest = fresh.card(fresh.one, Zone.HAND, CATALOG.find("Forest").orElseThrow()), jewel = fresh.card(fresh.one, Zone.HAND, CATALOG.find(mox).orElseThrow()),
                    channel = fresh.card(fresh.one, Zone.HAND, CATALOG.find("Channel").orElseThrow()), fireball = fresh.card(fresh.one, Zone.HAND, CATALOG.find("Fireball").orElseThrow());
            fresh.library(fresh.one, 6);
            fresh.library(fresh.two, 6);
            GameState state = passUntil(sequencer.start(fresh.state(1, GameStep.UNTAP)).state(), GameStep.PRECOMBAT_MAIN);
            state = sequencer.playLand(state, fresh.one, forest).state();
            state = resolve(castIn(state, fresh.one, jewel, null, 0));
            for (UUID source : List.of(forest, jewel)) state = sequencer.activateManaAbility(state, fresh.one, source, sequencer.manaAbilities(state, source).getFirst()).state();
            ManaPool pool = state.players().get(fresh.one).manaPool();
            if (mox.equals("Mox Ruby")) { assertTrue(pool.suggestPayment(new ManaCostOf(state, channel).cost(), 0).isEmpty()); continue; }
            state = resolve(castIn(state, fresh.one, channel, null, 0));
            assertTrue(state.players().get(fresh.one).manaPool().suggestPayment(new ManaCostOf(state, fireball).cost(), 0).isEmpty(), "There is no red");
        }
    }

    private record ManaCostOf(GameState state, UUID card) {
        ManaCost cost() { return state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).manaCost(); }
    }
}
