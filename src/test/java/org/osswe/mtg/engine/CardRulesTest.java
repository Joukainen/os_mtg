package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** A table with real cards, and short words for playing with them. */
abstract class CardRulesTest {
    static final CardCatalog CATALOG = CardCatalog.load();
    final RulesSequencer sequencer = new RulesSequencer(new Random(5));
    final TestTable t = new TestTable();

    /** The cards that the table can have. */
    CardCatalog catalog() { return CATALOG; }

    UUID mine(String name) { return add(t.one, Zone.BATTLEFIELD, name); }
    UUID theirs(String name) { return add(t.two, Zone.BATTLEFIELD, name); }
    UUID hand(PlayerId player, String name) { return add(player, Zone.HAND, name); }
    UUID add(PlayerId player, Zone zone, String name) { return t.card(player, zone, catalog().find(name).orElseThrow(() -> new AssertionError(name))); }

    /** The first main phase of the first player's third turn, with everything on the table since before. */
    GameState main() {
        t.library(t.one, 6);
        t.library(t.two, 6);
        return rich(passUntil(sequencer.start(t.state(1, GameStep.UNTAP)).state(), GameStep.PRECOMBAT_MAIN));
    }

    static GameState rich(GameState state) { return pools(state, new ManaPool(9, 9, 9, 9, 9, 9), null); }

    static GameState empty(GameState state, PlayerId player) { return pools(state, ManaPool.empty(), player); }

    static GameState pools(GameState state, ManaPool pool, PlayerId only) {
        Map<PlayerId, PlayerState> players = new HashMap<>();
        state.players().forEach((id, player) -> players.put(id, only == null || id.equals(only) ? player.withManaPool(pool) : player));
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }

    GameState cast(GameState state, PlayerId player, UUID card, UUID target) { return castX(state, player, card, target, 0); }

    GameState castX(GameState state, PlayerId player, UUID card, UUID target, int x) { return castIn(rich(state), player, card, target, x); }

    /** Without filling the mana pool of the other player. */
    GameState castOnly(GameState state, PlayerId player, UUID card, UUID target) {
        return castIn(pools(state, new ManaPool(9, 9, 9, 9, 9, 9), player), player, card, target, 0);
    }

    GameState castIn(GameState paid, PlayerId player, UUID card, UUID target, int x) {
        var cost = paid.cardDefinitions().get(paid.cardInstances().get(card).cardDefinitionId()).manaCost();
        return sequencer.castSpell(paid, player, new CastRequest(card, target, x,
                paid.players().get(player).manaPool().suggestPayment(cost, x).orElseThrow())).state();
    }

    /** Uses the first ability that accepts the target. */
    GameState use(GameState state, PlayerId player, UUID permanent, UUID target) {
        return sequencer.activateAbility(rich(state), player, permanent, target).state();
    }

    GameState choose(GameState state, UUID... chosen) { return answerWith(state, List.of(chosen)); }

    GameState answerWith(GameState state, List<UUID> chosen) {
        return sequencer.choose(state, sequencer.pendingChoice(state).orElseThrow().playerId(), chosen).state();
    }

    /** Chooses the first options. */
    GameState answer(GameState state, int count) {
        return answerWith(state, sequencer.pendingChoice(state).orElseThrow().options().subList(0, count));
    }

    /** Both players pass until the stack is empty or somebody has to choose. */
    GameState resolve(GameState state) {
        GameState next = state;
        while (!next.stack().isEmpty() && sequencer.pendingChoice(next).isEmpty() && next.status() == GameStatus.ACTIVE) next = pass(next);
        return next;
    }

    GameState resolveTop(GameState state) {
        int size = state.stack().size();
        GameState next = state;
        while (next.stack().size() == size && sequencer.pendingChoice(next).isEmpty()) next = pass(next);
        return next;
    }

    GameState pass(GameState state) { return sequencer.pass(state, state.priority().playerWithPriority().orElseThrow()).state(); }

    GameState passUntil(GameState state, GameStep step) {
        GameState next = state;
        for (int i = 0; next.step() != step; i++) {
            assertTrue(i < 100, "Never reached " + step);
            next = onwards(next);
        }
        return next;
    }

    GameState nextTurn(GameState state) {
        GameState next = state;
        for (int i = 0; next.turnNumber() == state.turnNumber(); i++) {
            assertTrue(i < 200, "The turn never ended");
            next = onwards(next);
        }
        return next;
    }

    GameState nextTurnUntilChoice(GameState state) {
        GameState next = state;
        for (int i = 0; i < 200; i++) {
            if (sequencer.pendingChoice(next).filter(choice -> choice.kind() == ChoiceKind.KEEP_TAPPED).isPresent()) return next;
            next = onwards(next);
        }
        throw new AssertionError("Nothing was asked");
    }

    /** Passes, or answers with as little as possible. */
    GameState onwards(GameState state) {
        if (state.priority().isOpen()) return pass(state);
        PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
        if (choice.kind() == ChoiceKind.DECLARE_BLOCKERS) return blocks(state, Map.of());
        if (choice.kind() == ChoiceKind.ASSIGN_COMBAT_DAMAGE) {
            // All of it goes to the first blocker.
            Map<UUID, Map<UUID, Integer>> divisions = new HashMap<>();
            for (var division : new LegalChoices(sequencer).divisions(state)) {
                divisions.put(division.attackerId(), Map.of(division.lethal().keySet().stream().sorted().findFirst().orElseThrow(), division.power()));
            }
            return sequencer.assignCombatDamage(state, choice.playerId(), divisions).state();
        }
        return sequencer.choose(state, choice.playerId(), choice.options().subList(0, choice.minimum())).state();
    }

    GameState attack(UUID... attackers) { return attackFrom(main(), attackers); }

    GameState attackFrom(GameState main, UUID... attackers) {
        GameState state = main;
        while (state.step() != GameStep.DECLARE_ATTACKERS) state = onwards(state);
        if (state.priority().isOpen()) throw new GameRuleViolation("Nothing can attack");
        state = resolve(sequencer.choose(state, state.activePlayerId(), List.of(attackers)).state());
        while (state.step() == GameStep.DECLARE_ATTACKERS) state = pass(state);
        return state;
    }

    GameState blocks(GameState state, Map<UUID, UUID> blocks) {
        return sequencer.declareBlockers(state, sequencer.pendingChoice(state).orElseThrow().playerId(), blocks).state();
    }

    void assertSize(GameState state, UUID creature, int power, int toughness) {
        DerivedCharacteristics c = sequencer.project(state).characteristics(creature);
        assertEquals(power + "/" + toughness, c.power() + "/" + c.toughness(), c.name());
    }

    static List<UUID> tokens(GameState state) {
        return state.cardInstances().values().stream().filter(card -> card.token() && card.zone() == Zone.BATTLEFIELD).map(CardInstance::instanceId).toList();
    }

    static Zone zone(GameState state, UUID card) { return state.cardInstances().get(card).zone(); }
    static int life(GameState state, PlayerId player) { return state.players().get(player).lifeTotal(); }
}
