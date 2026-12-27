package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardPool;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.*;

import java.util.*;

/** A table with Premodern cards, and short words for the ways to cast them. */
abstract class PremodernRulesTest extends CardRulesTest {
    static final CardCatalog PREMODERN = CardCatalog.load(true);

    @Override
    CardCatalog catalog() { return PREMODERN; }

    /** In a game that was set up with Premodern decks. */
    @Override
    GameState main() {
        GameState main = super.main();
        return main.withScheduled(main.scheduled().with(edit -> edit.facts.add(new Scheduled.Fact(GameSetup.POOL, t.one, null, null, CardPool.PREMODERN.ordinal()))));
    }

    List<LegalAction> ways(GameState state, UUID card) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return new LegalChoices(sequencer).actions(state, player).stream().filter(action -> action.cardId().equals(card)).toList();
    }

    LegalAction way(GameState state, UUID card, String begins) {
        return ways(state, card).stream().filter(action -> action.ability() != null && action.ability().startsWith(begins)).findFirst().orElseThrow();
    }

    /** Casts with the mana in the pool. */
    GameState castAs(GameState state, UUID card, String begins, UUID... targets) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return sequencer.castSpell(state, player, card, begins == null ? null : way(state, card, begins).ability(), List.of(targets), 0, List.of()).state();
    }

    GameState useIn(GameState state, UUID card, UUID... targets) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return sequencer.activateAbility(state, player, card, null, List.of(targets), 0).state();
    }

    boolean asks(GameState state) { return sequencer.pendingChoice(state).isPresent(); }

    GameState withPool(GameState state, String mana) { return pools(state, ManaPool.of(mana), t.one); }

    GameState cast(GameState state, PlayerId player, UUID card) { return sequencer.castSpell(state, player, card, null, List.of(), 0, List.of()).state(); }
}
