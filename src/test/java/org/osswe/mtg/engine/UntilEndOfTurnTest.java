package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class UntilEndOfTurnTest {
    private final RulesSequencer sequencer = new RulesSequencer();
    private final TestTable t = new TestTable();

    @Test
    void effectAndDamageEndAtTheSameTimeInCleanup() {
        UUID bear = creature(t.one, 2, 2);
        UUID growth = growth(t.one);
        UUID bolt = instant(t.one, "Lightning Bolt", "{R}", "spell:damage:3:any");
        GameState state = resolve(resolve(main(), growth, bear, 0), bolt, bear, 0);
        assertEquals("5/5", size(state, bear));
        assertEquals(3, state.cardInstances().get(bear).markedDamage());
        state = passToTurn(state, 2);
        assertEquals(Zone.BATTLEFIELD, zone(state, bear));
        assertEquals("2/2", size(state, bear));
        assertEquals(0, state.cardInstances().get(bear).markedDamage());
        assertTrue(state.untilEndOfTurn().isEmpty());
    }

    @Test
    void creatureThatDiesWhenTheEffectEndsGivesPriorityInCleanup() {
        UUID small = creature(t.one, 1, 1);
        UUID growth = growth(t.one);
        UUID weakness = t.card(t.one, Zone.HAND, "Weakness", "{B}", "Enchantment — Aura",
                "Enchant creature\nEnchanted creature gets -2/-1.", "B", null, null, "enchanted_pt:-2/-1");
        GameState state = resolve(resolve(main(), growth, small, 0), weakness, small, 0);
        assertEquals("2/3", size(state, small));
        while (state.step() != GameStep.CLEANUP) state = passBoth(state);
        assertEquals(Zone.GRAVEYARD, zone(state, small));
        assertEquals(Zone.GRAVEYARD, zone(state, weakness));
        assertEquals(t.one, holder(state));
        assertEquals(2, passBoth(state).turnNumber());
    }

    @Test
    void effectDoesNotFollowACreatureThatLeavesAndReturns() {
        UUID bear = creature(t.one, 2, 2);
        UUID growth = growth(t.one);
        GameState state = resolve(main(), growth, bear, 0);
        state = Zones.move(state, bear, Zone.HAND, null, state.stack());
        state = Zones.move(state, bear, Zone.BATTLEFIELD, t.one, state.stack());
        assertEquals("2/2", size(state, bear));
    }

    @Test
    void growthAfterBlocksDecidesTheCombat() {
        UUID attacker = creature(t.one, 2, 2);
        UUID blocker = creature(t.two, 3, 3);
        UUID growth = growth(t.one);
        GameState state = sequencer.declareBlockers(passBoth(attack(main(), attacker)), t.two, Map.of(blocker, attacker)).state();
        state = passBoth(resolve(state, growth, attacker, 0));
        assertEquals(GameStep.COMBAT_DAMAGE, state.step());
        assertEquals(Zone.BATTLEFIELD, zone(state, attacker));
        assertEquals(Zone.GRAVEYARD, zone(state, blocker));
    }

    @Test
    void gainedFlyingPreventsAGroundBlock() {
        UUID attacker = creature(t.one, 2, 2);
        creature(t.two, 3, 3);
        UUID jump = instant(t.one, "Jump", "{U}", "spell:until_end_of_turn:flying:creature");
        GameState state = passBoth(resolve(attack(main(), attacker), jump, attacker, 0));
        assertEquals(GameStep.DECLARE_BLOCKERS, state.step());
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        state = passToTurn(state, 2);
        assertFalse(sequencer.project(state).characteristics(attacker).abilities().contains("flying"));
    }

    @Test
    void onlyAttackingCreaturesGetTheBonus() {
        UUID attacker = creature(t.one, 2, 2);
        UUID home = creature(t.one, 2, 2);
        UUID army = instant(t.one, "Army of Allah", "{1}{W}{W}", "spell:until_end_of_turn_all:+2/+0:creature attacking");
        GameState state = resolve(attack(main(), attacker), army, null, 0);
        assertEquals("4/2", size(state, attacker));
        assertEquals("2/2", size(state, home));
        state = passBoth(passBoth(state));
        assertEquals(16, state.players().get(t.two).lifeTotal());
        // The affected set stays fixed after combat ends.
        assertEquals("4/2", size(passBoth(passBoth(state)), attacker));
    }

    @Test
    void onlyABlockingCreatureIsALegalTarget() {
        UUID attacker = creature(t.one, 2, 2);
        UUID blocker = creature(t.two, 1, 1);
        UUID idle = creature(t.two, 1, 1);
        UUID spell = instant(t.two, "Righteousness", "{W}", "spell:until_end_of_turn:+7/+7:creature blocking");
        GameState blocked = sequencer.declareBlockers(passBoth(attack(main(), attacker)), t.two, Map.of(blocker, attacker)).state();
        GameState state = sequencer.pass(blocked, t.one).state();
        for (UUID illegal : List.of(attacker, idle)) {
            assertThrows(GameRuleViolation.class, () -> resolve(state, spell, illegal, 0));
        }
        assertEquals("8/8", size(resolve(state, spell, blocker, 0), blocker));
    }

    @Test
    void theAffectedSetIsFixedOnResolution() {
        UUID bear = creature(t.two, 1, 1);
        UUID swarm = instant(t.one, "Hell Swarm", "{B}", "spell:until_end_of_turn_all:-1/-0:creature");
        UUID late = t.card(t.one, Zone.HAND, "Late", "{G}", "Creature — Bear", "", "G", 2, 2);
        GameState state = resolve(resolve(main(), swarm, null, 0), late, null, 0);
        assertEquals("0/1", size(state, bear));
        assertEquals("2/2", size(state, late));
    }

    @Test
    void filtersByColorAndController() {
        UUID mine = creature(t.one, 1, 1);
        UUID white = t.card(t.two, Zone.BATTLEFIELD, "White", "{W}", "Creature — Human", "", "W", 2, 2);
        UUID other = creature(t.two, 2, 2);
        UUID wall = instant(t.one, "Shield Wall", "{1}{W}", "spell:until_end_of_turn_all:+0/+2:creature you_control");
        UUID light = instant(t.one, "Holy Light", "{2}{W}", "spell:until_end_of_turn_all:-1/-1:creature nonwhite");
        GameState state = resolve(resolve(main(), wall, null, 0), light, null, 0);
        assertEquals("0/2", size(state, mine));
        assertEquals("2/2", size(state, white));
        assertEquals("1/1", size(state, other));
    }

    @Test
    void chosenXIsUsed() {
        UUID bear = creature(t.one, 2, 2);
        UUID howl = instant(t.one, "Howl from Beyond", "{X}{B}", "spell:until_end_of_turn:+X/+0:creature");
        assertEquals("6/2", size(resolve(main(), howl, bear, 4), bear));
    }

    @Test
    void switchingAppliesAfterEveryOtherChange() {
        UUID wall = creature(t.one, 1, 4);
        UUID transmutation = instant(t.one, "Transmutation", "{1}{B}", "spell:until_end_of_turn:switch:creature");
        UUID growth = growth(t.one);
        GameState state = resolve(main(), transmutation, wall, 0);
        assertEquals("4/1", size(state, wall));
        // Layer 7c comes before 7d, although this effect is newer (CR 613.4).
        assertEquals("7/4", size(resolve(state, growth, wall, 0), wall));
    }

    private UUID growth(PlayerId player) {
        return instant(player, "Giant Growth", "{G}", "spell:until_end_of_turn:+3/+3:creature");
    }

    private UUID instant(PlayerId player, String name, String cost, String ability) {
        return t.card(player, Zone.HAND, name, cost, "Instant", "", "", null, null, ability);
    }

    private UUID creature(PlayerId player, int power, int toughness) {
        return t.card(player, Zone.BATTLEFIELD, "Creature", "", "Creature — Test", "", "", power, toughness);
    }

    private GameState main() {
        t.library(t.one, 5);
        t.library(t.two, 5);
        return passBoth(sequencer.start(t.state(1, GameStep.UNTAP)).state());
    }

    private GameState attack(GameState state, UUID attacker) {
        GameState combat = pass(pass(pass(pass(state))));
        return sequencer.choose(combat, t.one, List.of(attacker)).state();
    }

    /** Gives the player with priority exactly the mana for the spell, casts it and lets it resolve. */
    private GameState resolve(GameState state, UUID card, UUID target, int x) {
        PlayerId actor = holder(state);
        var cost = state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).manaCost();
        ManaPool plenty = new ManaPool(9, 9, 9, 9, 9, 9);
        ManaPool payment = plenty.suggestPayment(cost, x).orElseThrow();
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(actor, players.get(actor).withManaPool(payment));
        GameState ready = state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
        return pass(pass(sequencer.castSpell(ready, actor, new CastRequest(card, target, x, payment)).state()));
    }

    private GameState passToTurn(GameState state, int turn) {
        while (state.turnNumber() < turn) state = passBoth(state);
        return state;
    }

    private GameState pass(GameState state) { return sequencer.pass(state, holder(state)).state(); }

    private GameState passBoth(GameState state) { return TestTable.declineToAttack(sequencer, pass(pass(state))); }

    private String size(GameState state, UUID card) {
        DerivedCharacteristics c = sequencer.project(state).characteristics(card);
        return c.power() + "/" + c.toughness();
    }

    private static Zone zone(GameState state, UUID card) { return state.cardInstances().get(card).zone(); }

    private static PlayerId holder(GameState state) { return state.priority().playerWithPriority().orElseThrow(); }
}
