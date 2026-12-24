package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CombatTest {
    private final RulesSequencer sequencer = new RulesSequencer();
    private final TestTable t = new TestTable();

    @Test
    void unblockedAttackerTapsAndDamagesThePlayer() {
        UUID bear = creature(t.one, 2, 2);
        GameState state = attack(bear);
        assertTrue(state.cardInstances().get(bear).tapped());
        assertEquals(GameStep.DECLARE_ATTACKERS, state.step());
        assertEquals(t.one, holder(state));
        state = passBoth(state);
        // The opponent has no creatures, so the empty block is automatic but players still get priority.
        assertEquals(GameStep.DECLARE_BLOCKERS, state.step());
        state = passBoth(state);
        assertEquals(GameStep.COMBAT_DAMAGE, state.step());
        assertEquals(18, life(state, t.two));
        state = passBoth(state);
        assertEquals(GameStep.END_COMBAT, state.step());
        state = passBoth(state);
        assertEquals(GameStep.POSTCOMBAT_MAIN, state.step());
        assertNull(state.combat());
    }

    @Test
    void onlyUntappedUnsickNonDefendersMayAttack() {
        UUID bear = creature(t.one, 2, 2);
        UUID wall = creature(t.one, 0, 5, "defender");
        UUID theirs = creature(t.two, 2, 2);
        UUID forest = t.permanent(t.one, "Forest", "Basic Land — Forest", null, false);
        UUID second = t.permanent(t.one, "Forest", "Basic Land — Forest", null, false);
        UUID fresh = t.card(t.one, Zone.HAND, "Fresh", "{G}", "Creature — Bear", "", "G", 1, 1);
        UUID hasty = t.card(t.one, Zone.HAND, "Hasty", "{G}", "Creature — Bear", "Haste", "G", 1, 1, "haste");
        GameState state = main();
        for (UUID[] cast : new UUID[][]{{forest, fresh}, {second, hasty}}) {
            state = sequencer.activateManaAbility(state, t.one, cast[0], new ManaAbility("G", false)).state();
            state = passBoth(sequencer.castSpell(state, t.one, new CastRequest(cast[1], null, 0, ManaPool.of("G"))).state());
        }
        GameState declaring = passBoth(passBoth(state));
        var choice = sequencer.pendingChoice(declaring).orElseThrow();
        assertEquals(ChoiceKind.DECLARE_ATTACKERS, choice.kind());
        assertEquals(Set.of(bear, hasty), Set.copyOf(choice.options()));
        for (UUID illegal : List.of(wall, theirs, fresh, forest)) {
            assertThrows(GameRuleViolation.class, () -> sequencer.choose(declaring, t.one, List.of(illegal)));
        }
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(declaring, t.two, List.of(bear)));
        assertThrows(GameRuleViolation.class, () -> sequencer.pass(declaring, t.one));
    }

    @Test
    void decliningToAttackSkipsBlockersAndDamage() {
        UUID bear = creature(t.one, 2, 2);
        GameState state = attack();
        assertFalse(state.cardInstances().get(bear).tapped());
        assertEquals(GameStep.END_COMBAT, passBoth(state).step());
    }

    @Test
    void vigilanceDoesNotTap() {
        UUID angel = creature(t.one, 4, 4, "flying", "vigilance");
        assertFalse(attack(angel).cardInstances().get(angel).tapped());
    }

    @Test
    void blockedCreaturesDamageEachOtherSimultaneously() {
        UUID attacker = creature(t.one, 2, 2);
        UUID blocker = creature(t.two, 2, 2);
        GameState state = passBoth(block(attack(attacker), Map.of(blocker, attacker)));
        assertEquals(20, life(state, t.two));
        assertEquals(Zone.GRAVEYARD, zone(state, attacker));
        assertEquals(Zone.GRAVEYARD, zone(state, blocker));
    }

    @Test
    void flyersAreBlockedOnlyByFlyingOrReach() {
        UUID flyer = creature(t.one, 1, 1, "flying");
        UUID bear = creature(t.two, 2, 2);
        UUID spider = creature(t.two, 2, 4, "reach");
        UUID bird = creature(t.two, 0, 1, "flying");
        GameState state = passBoth(attack(flyer));
        var choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.DECLARE_BLOCKERS, choice.kind());
        assertEquals(t.two, choice.playerId());
        assertEquals(Set.of(spider, bird), Set.copyOf(choice.options()));
        assertThrows(GameRuleViolation.class, () -> sequencer.declareBlockers(state, t.two, Map.of(bear, flyer)));
        assertThrows(GameRuleViolation.class, () -> sequencer.declareBlockers(state, t.two, Map.of(spider, bear)));
        assertThrows(GameRuleViolation.class, () -> sequencer.declareBlockers(state, t.one, Map.of(spider, flyer)));
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(state, t.two, List.of(spider)));
        assertEquals(t.one, holder(sequencer.declareBlockers(state, t.two, Map.of(spider, flyer, bird, flyer)).state()));
    }

    @Test
    void tappedCreaturesCannotBlock() {
        UUID attacker = creature(t.one, 2, 2);
        t.permanent(t.two, "Tapped", "Creature — Bear", null, true);
        GameState state = passBoth(attack(attacker));
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertEquals(18, life(passBoth(state), t.two));
    }

    @Test
    void attackerDividesDamageAmongSeveralBlockers() {
        UUID giant = creature(t.one, 3, 3);
        UUID a = creature(t.two, 1, 2);
        UUID b = creature(t.two, 1, 2);
        GameState state = passBoth(block(attack(giant), Map.of(a, giant, b, giant)));
        var choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.ASSIGN_COMBAT_DAMAGE, choice.kind());
        assertEquals(List.of(giant), choice.options());
        UUID player = t.two.value();
        for (Map<UUID, Integer> illegal : List.<Map<UUID, Integer>>of(Map.of(a, 2), Map.of(a, 4), Map.of(a, 4, b, -1),
                Map.of(a, 2, player, 1), Map.of(giant, 3))) {
            assertThrows(GameRuleViolation.class, () -> sequencer.assignCombatDamage(state, t.one, Map.of(giant, illegal)));
        }
        assertThrows(GameRuleViolation.class, () -> sequencer.assignCombatDamage(state, t.one, Map.of()));
        GameState after = sequencer.assignCombatDamage(state, t.one, Map.of(giant, Map.of(a, 1, b, 2))).state();
        assertEquals(Zone.BATTLEFIELD, zone(after, a));
        assertEquals(1, after.cardInstances().get(a).markedDamage());
        assertEquals(Zone.GRAVEYARD, zone(after, b));
        assertEquals(2, after.cardInstances().get(giant).markedDamage());
        assertEquals(20, life(after, t.two));
    }

    @Test
    void trampleNeedsLethalDamageToBlockersIncludingDamageAlreadyMarked() {
        UUID mammoth = creature(t.one, 3, 3, "trample");
        UUID damaged = t.creature(t.two, 1, "3");
        GameState state = passBoth(block(attack(mammoth), Map.of(damaged, mammoth)));
        UUID player = t.two.value();
        assertThrows(GameRuleViolation.class,
                () -> sequencer.assignCombatDamage(state, t.one, Map.of(mammoth, Map.of(damaged, 1, player, 2))));
        GameState after = sequencer.assignCombatDamage(state, t.one, Map.of(mammoth, Map.of(damaged, 2, player, 1))).state();
        assertEquals(19, life(after, t.two));
        assertEquals(Zone.GRAVEYARD, zone(after, damaged));
        assertEquals(20, life(sequencer.assignCombatDamage(state, t.one, Map.of(mammoth, Map.of(damaged, 3))).state(), t.two));
    }

    /** Suggested in the review of PR 9. */
    @Test
    void trampleNeedsLethalDamageToEveryBlocker() {
        UUID attacker = creature(t.one, 5, 5, "trample");
        UUID a = creature(t.two, 2, 2);
        UUID b = creature(t.two, 1, 1);
        GameState state = passBoth(block(attack(attacker), Map.of(a, attacker, b, attacker)));
        UUID player = t.two.value();
        assertThrows(GameRuleViolation.class,
                () -> sequencer.assignCombatDamage(state, t.one, Map.of(attacker, Map.of(a, 2, player, 3))));
        GameState after = sequencer.assignCombatDamage(state, t.one, Map.of(attacker, Map.of(a, 2, b, 1, player, 2))).state();
        assertEquals(18, life(after, t.two));
        assertEquals(Zone.GRAVEYARD, zone(after, a));
        assertEquals(Zone.GRAVEYARD, zone(after, b));
        assertEquals(Zone.BATTLEFIELD, zone(after, attacker));
    }

    @Test
    void firstStrikeKillsBeforeTheOtherCreatureDealsDamage() {
        UUID knight = creature(t.one, 2, 2, "first_strike");
        UUID bear = creature(t.one, 2, 2);
        UUID blocker = creature(t.two, 2, 2);
        GameState state = passBoth(block(attack(knight, bear), Map.of(blocker, knight)));
        assertEquals(GameStep.COMBAT_DAMAGE, state.step());
        assertEquals(Zone.GRAVEYARD, zone(state, blocker));
        assertEquals(20, life(state, t.two));
        assertEquals(t.one, holder(state));
        state = passBoth(state);
        assertEquals(GameStep.COMBAT_DAMAGE, state.step());
        assertEquals(Zone.BATTLEFIELD, zone(state, knight));
        // Only the bear deals damage now; the knight stays blocked and has already dealt its damage.
        assertEquals(18, life(state, t.two));
        assertEquals(GameStep.END_COMBAT, passBoth(state).step());
    }

    @Test
    void removedBlockerLeavesTheAttackerBlockedUnlessItTramples() {
        for (boolean trample : new boolean[]{false, true}) {
            TestTable table = new TestTable();
            UUID attacker = table.card(table.one, Zone.BATTLEFIELD, "Attacker", "", "Creature — Bear", "", "", 3, 3,
                    trample ? new String[]{"trample"} : new String[0]);
            UUID blocker = table.card(table.two, Zone.BATTLEFIELD, "Blocker", "", "Creature — Bear", "", "", 2, 2);
            UUID mountain = table.permanent(table.one, "Mountain", "Basic Land — Mountain", null, false);
            UUID bolt = table.card(table.one, Zone.HAND, "Lightning Bolt", "{R}", "Instant",
                    "Lightning Bolt deals 3 damage to any target.", "R", null, null, "spell:damage:3:any");
            GameState state = passBoth(passBoth(sequencer.start(table.state(1, GameStep.UNTAP)).state()));
            state = passBoth(sequencer.choose(passBoth(state), table.one, List.of(attacker)).state());
            state = sequencer.declareBlockers(state, table.two, Map.of(blocker, attacker)).state();
            state = sequencer.activateManaAbility(state, table.one, mountain, new ManaAbility("R", false)).state();
            state = passBoth(sequencer.castSpell(state, table.one, new CastRequest(bolt, blocker, 0, ManaPool.of("R"))).state());
            assertEquals(Zone.GRAVEYARD, zone(state, blocker));
            state = passBoth(state);
            assertEquals(GameStep.COMBAT_DAMAGE, state.step());
            assertEquals(trample ? 17 : 20, life(state, table.two));
            assertEquals(0, state.cardInstances().get(attacker).markedDamage());
        }
    }

    @Test
    void lethalCombatDamageEndsTheGame() {
        UUID huge = creature(t.one, 20, 20);
        GameState state = passBoth(passBoth(attack(huge)));
        assertEquals(GameStatus.COMPLETED, state.status());
        assertFalse(state.priority().isOpen());
    }

    /** Raised in the review of PR 6: the untap choice must not make a legend-rule choice disappear. */
    @Test
    void legendRuleChoiceFollowsAnUntapChoice() {
        t.permanent(t.two, "Winter Orb", "Artifact", ArtifactRulesEngine.WINTER_ORB, false);
        UUID a = t.permanent(t.one, "Karakas", "Legendary Land", null, true);
        UUID b = t.permanent(t.one, "Karakas", "Legendary Land", null, true);
        GameState state = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        assertEquals(ChoiceKind.UNTAP_ONE_LAND, sequencer.pendingChoice(state).orElseThrow().kind());
        state = sequencer.choose(state, t.one, List.of(a)).state();
        assertEquals(ChoiceKind.LEGEND_RULE, sequencer.pendingChoice(state).orElseThrow().kind());
        state = sequencer.choose(state, t.one, List.of(a)).state();
        assertEquals(Zone.GRAVEYARD, zone(state, b));
        assertEquals(t.one, holder(state));
    }

    /** Raised in the review of PR 6. Winter Orb limits untapping to one land; it does not make it optional. */
    @Test
    void winterOrbDoesNotAllowUntappingZeroLands() {
        t.permanent(t.two, "Winter Orb", "Artifact", ArtifactRulesEngine.WINTER_ORB, false);
        UUID first = t.permanent(t.one, "Forest", "Basic Land", null, true);
        GameState single = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        assertEquals(GameStep.UPKEEP, single.step());
        assertFalse(single.cardInstances().get(first).tapped());

        t.permanent(t.one, "Island", "Basic Land", null, true);
        GameState waiting = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(waiting, t.one, List.of()));
    }

    /** Raised in the review of PR 6: a source may be tapped and leave within a single transition. */
    @Test
    void lastKnownInformationIsTakenWhenTheSourceLeaves() {
        UUID mine = t.permanent(t.two, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, false);
        t.library(t.one, 5);
        GameState state = passBoth(sequencer.start(t.state(2, GameStep.UNTAP)).state());
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(mine, cards.get(mine).withTapped(true));
        state = state.next(state.players(), cards, state.stack(), state.step(), state.priority());
        state = Zones.move(state, mine, Zone.GRAVEYARD, null, state.stack());
        state = passBoth(state);
        assertTrue(state.stack().isEmpty());
        assertEquals(1, state.players().get(t.one).hand().size());
    }

    private UUID creature(PlayerId player, int power, int toughness, String... abilities) {
        return t.card(player, Zone.BATTLEFIELD, "Creature " + power + "/" + toughness, "", "Creature — Test", "", "",
                power, toughness, abilities);
    }

    private GameState main() {
        return passBoth(sequencer.start(t.state(1, GameStep.UNTAP)).state());
    }

    private GameState attack(UUID... attackers) {
        return sequencer.choose(passBoth(passBoth(main())), t.one, List.of(attackers)).state();
    }

    /** Passes to the declare blockers step and declares these blocks. */
    private GameState block(GameState state, Map<UUID, UUID> blocks) {
        return sequencer.declareBlockers(passBoth(state), t.two, blocks).state();
    }

    private GameState passBoth(GameState state) {
        GameState first = sequencer.pass(state, holder(state)).state();
        return sequencer.pass(first, holder(first)).state();
    }

    private static int life(GameState state, PlayerId player) { return state.players().get(player).lifeTotal(); }

    private static Zone zone(GameState state, UUID card) { return state.cardInstances().get(card).zone(); }

    private static PlayerId holder(GameState state) { return state.priority().playerWithPriority().orElseThrow(); }
}
