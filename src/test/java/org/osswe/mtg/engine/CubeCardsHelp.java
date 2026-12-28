package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardPool;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** What the tests of the cards for cubes have in common. */
abstract class CubeCardsHelp extends CardRulesTest {
    static final CardCatalog ALL = CardCatalog.load(true);

    @Override
    CardCatalog catalog() { return ALL; }

    /** In a game that was set up with the newer cards. */
    @Override
    GameState main() { return withPool(super.main()); }

    GameState withPool(GameState state) {
        return state.withScheduled(state.scheduled().with(edit -> edit.facts.add(new Scheduled.Fact(GameSetup.POOL, t.one, null, null, CardPool.PREMODERN.ordinal()))));
    }

    /** Goes on until nothing waits, with these answers in order and then with as little as possible. */
    @SafeVarargs
    final GameState run(GameState state, List<UUID>... answers) {
        GameState next = state;
        for (int asked = 0; (!next.stack().isEmpty() || sequencer.pendingChoice(next).isPresent()) && next.status() == GameStatus.ACTIVE; ) {
            var choice = sequencer.pendingChoice(next).orElse(null);
            if (choice == null) next = pass(next);
            else next = sequencer.choose(rich(next), choice.playerId(), asked < answers.length ? answers[asked++] : choice.options().subList(0, choice.minimum())).state();
        }
        return next;
    }

    /** From the untap step to the main phase of the first player, with these answers in order. */
    @SafeVarargs
    final GameState upkeep(List<UUID>... answers) {
        t.library(t.one, 6);
        t.library(t.two, 6);
        GameState next = withPool(sequencer.start(t.state(1, GameStep.UNTAP)).state());
        for (int asked = 0; next.step() != GameStep.PRECOMBAT_MAIN; ) {
            var choice = sequencer.pendingChoice(next).orElse(null);
            if (choice == null) next = pass(next);
            else next = sequencer.choose(rich(next), choice.playerId(), asked < answers.length ? answers[asked++] : choice.options().subList(0, choice.minimum())).state();
        }
        return rich(next);
    }

    LegalAction way(GameState state, UUID card, String part) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return new LegalChoices(sequencer).actions(state, player).stream().filter(action -> action.cardId().equals(card) && action.ability() != null && action.ability().contains(part))
                .findFirst().orElseThrow(() -> new AssertionError("Cannot be used: " + part));
    }

    boolean can(GameState state, UUID card, String part) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return new LegalChoices(sequencer).actions(state, player).stream().anyMatch(action -> action.cardId().equals(card) && action.ability() != null && action.ability().contains(part));
    }

    /** Uses the ability with this in its key. */
    GameState act(GameState state, UUID card, String part, UUID... targets) { return actX(state, card, part, 0, targets); }

    GameState actX(GameState state, UUID card, String part, int x, UUID... targets) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        String key = state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).abilities().stream().filter(one -> one.contains(part)
                && (one.startsWith("activated:") || one.startsWith("cycling:"))).findFirst().orElseThrow();
        String ability = key.startsWith("cycling:") ? way(state, card, "draw").ability() : key;
        return sequencer.activateAbility(rich(state), player, card, ability, List.of(targets), x).state();
    }

    GameState spell(UUID card, UUID target) { return cast(main(), t.one, card, target); }

    GameState flashback(UUID card, UUID... targets) {
        GameState main = main();
        return sequencer.castSpell(main, t.one, card, way(main, card, "flashback:").ability(), List.of(targets), 0, List.of()).state();
    }

    static List<UUID> pick(UUID... cards) { return List.of(cards); }
    UUID grave(String name) { return add(t.one, Zone.GRAVEYARD, name); }
    UUID deck(String name) { return add(t.one, Zone.LIBRARY, name); }
    void graveyard(int count) { for (int i = 0; i < count; i++) grave("Mountain"); }
    static int hand(GameState state, PlayerId player) { return state.players().get(player).hand().size(); }
    static ManaPool pool(GameState state, PlayerId player) { return state.players().get(player).manaPool(); }
    boolean has(GameState state, UUID card, String ability) { return sequencer.project(state).characteristics(card).abilities().contains(ability); }
    static UUID option(String label) { return Effects.optionId(label); }
    static void on(GameState state, UUID... cards) { for (UUID card : cards) assertEquals(Zone.BATTLEFIELD, zone(state, card)); }
    static void dead(GameState state, UUID... cards) { for (UUID card : cards) assertEquals(Zone.GRAVEYARD, zone(state, card)); }
    static void held(GameState state, UUID... cards) { for (UUID card : cards) assertEquals(Zone.HAND, zone(state, card)); }

    List<String> tokenNames(GameState state) {
        return tokens(state).stream().map(id -> sequencer.project(state).characteristics(id)).map(c -> c.name() + " " + c.power() + "/" + c.toughness()).sorted().toList();
    }

    /** What the ability adds to an empty pool; it does not use the stack. */
    @SafeVarargs
    final ManaPool made(GameState state, UUID card, List<UUID>... answers) {
        String key = state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).abilities().stream().filter(one -> one.contains("add_mana")).findFirst().orElseThrow();
        GameState used = sequencer.activateAbility(state, t.one, card, key, List.of(), 0).state();
        for (List<UUID> answer : answers) used = choose(used, answer.toArray(UUID[]::new));
        assertTrue(used.stack().isEmpty());
        return pool(used, t.one);
    }

    int price(GameState state, PlayerId player, UUID card) { return SpellEngine.spellCosts(state, sequencer.project(state), player, card, null, 0, 0).getFirst().manaValue(); }

    /** Casts the card in the way with this in its key. */
    GameState castAs(GameState state, PlayerId player, UUID card, String part, UUID... targets) {
        String mode = Casting.all(state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId())).stream().map(Casting::mode).filter(one -> one != null && one.contains(part)).findFirst().orElseThrow();
        return sequencer.castSpell(state, player, card, mode, List.of(targets), 0, List.of()).state();
    }
}
