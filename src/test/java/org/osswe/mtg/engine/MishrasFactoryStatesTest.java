package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every state of Mishra's Factory that changes what its controller may do, in every step where that player gets
 * priority, compared with a table of what the rules allow.
 *
 * <p>The card: "{T}: Add {C}. {1}: Mishra's Factory becomes a 2/2 Assembly-Worker artifact creature until end of
 * turn. It's still a land. {T}: Target Assembly-Worker creature gets +1/+1 until end of turn." The rules used:
 * 302.6 (a creature's {T} abilities need it to have been controlled since the controller's turn began),
 * 508.1a (an attacker must be untapped and not have summoning sickness) and 509.1a (a blocker must be untapped).
 *
 * <p>One choice of this game, not of the rules: becoming a creature is only offered when something else can pay
 * for it. Paying with the Factory itself is legal, but it would then be tapped and could neither attack nor block.
 */
class MishrasFactoryStatesTest extends CardRulesTest {
    private static final List<GameStep> STEPS = List.of(GameStep.UPKEEP, GameStep.DRAW, GameStep.PRECOMBAT_MAIN, GameStep.BEGIN_COMBAT,
            GameStep.DECLARE_ATTACKERS, GameStep.DECLARE_BLOCKERS, GameStep.COMBAT_DAMAGE, GameStep.END_COMBAT,
            GameStep.POSTCOMBAT_MAIN, GameStep.END_STEP);
    private static final String ANIMATE = "activated:1::become_creature:2/2 Assembly-Worker Artifact Creature:";

    /** Where the Factory is, and the first state in which its controller has priority in that step. */
    private record Table(MishrasFactoryTest cards, PlayerId controller, UUID factory, UUID forest, GameState state) {}

    @Test
    void everyChoiceInEveryStateIsTheOneTheRulesAllow() {
        List<String> wrong = new ArrayList<>();
        int states = 0;
        for (boolean ownTurn : List.of(true, false)) {
            for (GameStep step : STEPS) {
                // A land can only be played in a main phase of its owner's own turn.
                boolean canBeNew = ownTurn && step.compareTo(GameStep.PRECOMBAT_MAIN) >= 0;
                for (boolean fresh : canBeNew ? List.of(false, true) : List.of(false)) {
                    for (boolean creature : List.of(false, true)) {
                        for (boolean tapped : List.of(false, true)) {
                            for (boolean otherMana : List.of(false, true)) {
                                Table table = table(ownTurn, step, fresh);
                                GameState state = variant(table, creature, tapped, otherMana);
                                String name = (ownTurn ? "own turn" : "opponent's turn") + ", " + step + (fresh ? ", came this turn" : "")
                                        + (creature ? ", creature" : ", land") + (tapped ? ", tapped" : ", untapped") + (otherMana ? ", other mana" : ", no other mana");
                                compare(table, state, new Expected(ownTurn, step, fresh, creature, tapped, otherMana), name, wrong);
                                states++;
                            }
                        }
                    }
                }
            }
        }
        assertEquals(2 * 10 * 8 + 8 * 8, states);
        assertEquals(List.of(), wrong, wrong.size() + " of " + states + " states differ from the rules");
    }

    /** What the rules allow in one state. */
    private record Expected(boolean ownTurn, GameStep step, boolean fresh, boolean creature, boolean tapped, boolean otherMana) {
        /** 302.6: only a creature has summoning sickness, and only one that came this turn. */
        boolean sick() { return creature && fresh; }

        boolean canTap() { return !tapped && !sick(); }

        boolean mana() { return canTap(); }

        boolean animate() { return otherMana; }

        /** The only Assembly-Worker creature on the table is the Factory itself. */
        boolean pump() { return canTap() && creature; }

        /** 508.1a, before the attack is declared. */
        boolean attacksNext() {
            return ownTurn && (step == GameStep.PRECOMBAT_MAIN || step == GameStep.BEGIN_COMBAT) && creature && !tapped && !fresh;
        }

        /** 509.1a: summoning sickness does not matter for blocking. */
        boolean blocks() { return creature && !tapped; }
    }

    private void compare(Table table, GameState state, Expected expected, String name, List<String> wrong) {
        LegalChoices choices = new LegalChoices(table.cards().sequencer);
        List<LegalAction> actions = choices.actionsWithAutoTap(state, table.controller()).stream()
                .filter(action -> action.cardId().equals(table.factory())).toList();
        boolean mana = actions.stream().anyMatch(action -> action.kind() == ActionKind.ADD_MANA);
        boolean animate = actions.stream().anyMatch(action -> action.kind() == ActionKind.USE_ABILITY && action.ability() != null && action.ability().contains("become_creature"));
        Optional<LegalAction> pump = actions.stream().filter(action -> action.kind() == ActionKind.USE_ABILITY && action.ability() != null && action.ability().contains("+1/+1")).findFirst();
        boolean attacks = choices.attackersNext(state, table.controller()).contains(table.factory());
        check(wrong, name, "tap for {C}", expected.mana(), mana);
        check(wrong, name, "become a creature", expected.animate(), animate);
        check(wrong, name, "+1/+1", expected.pump(), pump.isPresent());
        pump.ifPresent(found -> check(wrong, name, "+1/+1 only on itself", true, found.targets().equals(List.of(table.factory()))));
        check(wrong, name, "can attack next", expected.attacksNext(), attacks);
        if (!expected.ownTurn() && expected.step() == GameStep.DECLARE_ATTACKERS) {
            GameState blocking = state;
            // Without any possible blocker, the game does not ask.
            while (blocking.step().compareTo(GameStep.DECLARE_BLOCKERS) <= 0 && blocking.priority().isOpen()) blocking = table.cards().pass(blocking);
            boolean asked = table.cards().sequencer.pendingChoice(blocking).map(choice -> choice.kind() == ChoiceKind.DECLARE_BLOCKERS).orElse(false);
            check(wrong, name, "can block", expected.blocks(), asked && choices.blocks(blocking).containsKey(table.factory()));
        }
    }

    private static void check(List<String> wrong, String state, String what, boolean expected, boolean actual) {
        if (expected != actual) wrong.add(state + ": " + what + " should be " + (expected ? "offered" : "refused"));
    }

    /**
     * A new table: the Factory and a Forest belong to the player whose state is tested, and the first player attacks
     * with Grizzly Bears so that every step of combat is reached. Both players have had a turn before.
     */
    private Table table(boolean ownTurn, GameStep step, boolean fresh) {
        MishrasFactoryTest cards = new MishrasFactoryTest();
        PlayerId controller = ownTurn ? cards.t.one : cards.t.two;
        UUID factory = fresh ? cards.hand(controller, "Mishra's Factory") : cards.add(controller, Zone.BATTLEFIELD, "Mishra's Factory");
        UUID forest = cards.add(controller, Zone.BATTLEFIELD, "Forest");
        UUID bears = cards.mine("Grizzly Bears");
        GameState state = cards.nextTurn(cards.nextTurn(cards.main()));
        if (fresh) state = cards.sequencer.playLand(cards.passUntil(state, GameStep.PRECOMBAT_MAIN), controller, factory).state();
        for (int i = 0; !(state.step() == step && state.priority().playerWithPriority().filter(controller::equals).isPresent()); i++) {
            assertTrue(i < 100, "Never had priority in " + step);
            boolean attack = state.step() == GameStep.DECLARE_ATTACKERS && !state.priority().isOpen()
                    && cards.sequencer.pendingChoice(state).map(choice -> choice.kind() == ChoiceKind.DECLARE_ATTACKERS).orElse(false);
            state = attack ? cards.sequencer.choose(state, cards.t.one, List.of(bears)).state() : cards.onwards(state);
        }
        return new Table(cards, controller, factory, forest, state);
    }

    private GameState variant(Table table, boolean creature, boolean tapped, boolean otherMana) {
        MishrasFactoryTest cards = table.cards();
        GameState state = table.state();
        if (creature) {
            state = cards.resolve(cards.sequencer.activateAbility(rich(state), table.controller(), table.factory(), ANIMATE, List.of(), 0, List.of()).state());
            // After the ability resolves, the active player has priority first.
            if (!state.priority().playerWithPriority().orElseThrow().equals(table.controller())) state = cards.pass(state);
        }
        if (tapped) state = Zones.withCard(state, state.cardInstances().get(table.factory()).withTapped(true));
        if (!otherMana) state = Zones.withCard(state, state.cardInstances().get(table.forest()).withTapped(true));
        state = pools(state, ManaPool.empty(), null);
        assertEquals(table.state().step(), state.step());
        assertEquals(table.controller(), state.priority().playerWithPriority().orElseThrow());
        assertEquals(creature, cards.sequencer.project(state).characteristics(table.factory()).isCreature());
        return state;
    }
}
