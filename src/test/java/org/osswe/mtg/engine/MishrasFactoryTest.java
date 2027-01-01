package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.AutoTap.Doubt;
import org.osswe.mtg.engine.AutoTap.Plan;
import org.osswe.mtg.engine.AutoTap.Tap;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** A land, an artifact creature and a source of mana: what it can do at each moment, and what is tapped for it. */
class MishrasFactoryTest extends CardRulesTest {
    private static final String ANIMATE = "activated:1::become_creature:2/2 Assembly-Worker Artifact Creature:";
    private static final String PUMP = "activated:tap::until_end_of_turn:+1/+1:creature assembly-worker";

    /** Without mana in the pools, so that something must be tapped. */
    private GameState dry() { return dry(main()); }

    private static GameState dry(GameState state) { return pools(state, ManaPool.empty(), null); }

    private Plan plan(GameState state, PlayerId player, UUID factory) { return sequencer.planPayment(state, player, factory, ANIMATE, List.of(), 0); }

    /** Makes it a creature with what the server suggests. */
    private GameState animate(GameState state, PlayerId player, UUID factory) {
        return resolve(sequencer.activateAbility(state, player, factory, ANIMATE, List.of(), 0, plan(state, player, factory).taps()).state());
    }

    private GameState pump(GameState state, PlayerId player, UUID factory, UUID target) {
        return resolve(sequencer.activateAbility(state, player, factory, PUMP, List.of(target), 0, List.of()).state());
    }

    private static Set<UUID> tapped(Plan plan) { return plan.taps().stream().map(Tap::cardId).collect(Collectors.toSet()); }

    private boolean isCreature(GameState state, UUID card) { return sequencer.project(state).characteristics(card).isCreature(); }

    private boolean isAsked(GameState state, PlayerId player) { return !new AutoPass(new LegalChoices(sequencer)).passes(state, player, PlayerStopPreferences.none(), StopMode.EVERY_PHASE, false); }

    /** The second player has priority after the attack, and can still make blockers. */
    private GameState attacked(GameState main, UUID... attackers) {
        GameState state = main;
        while (state.priority().isOpen()) state = pass(state);
        state = dry(sequencer.choose(state, t.one, List.of(attackers)).state());
        while (!state.priority().playerWithPriority().orElseThrow().equals(t.two)) state = pass(state);
        assertEquals(GameStep.DECLARE_ATTACKERS, state.step());
        return state;
    }

    private GameState untilBlocks(GameState state) {
        GameState next = state;
        while (next.step() != GameStep.DECLARE_BLOCKERS) next = pass(next);
        return next;
    }

    @Test
    void itAttacksForTwoWhenAnotherLandPays() {
        UUID factory = mine("Mishra's Factory"), forest = mine("Forest");
        GameState state = animate(dry(), t.one, factory);
        assertTrue(state.cardInstances().get(forest).tapped());
        assertFalse(state.cardInstances().get(factory).tapped());
        state = passUntil(attackFrom(state, factory), GameStep.POSTCOMBAT_MAIN);
        assertEquals(18, life(state, t.two));
        assertTrue(state.cardInstances().get(factory).tapped());
        assertFalse(isCreature(nextTurn(state), factory));
    }

    @Test
    void anAnimatedFactoryIsTheLastToBeTapped() {
        UUID attacker = mine("Mishra's Factory"), second = mine("Mishra's Factory"), third = mine("Mishra's Factory"), ring = hand(t.one, "Sol Ring");
        GameState state = dry();
        assertEquals(1, plan(state, t.one, attacker).taps().size());
        GameState animated = sequencer.activateAbility(state, t.one, attacker, ANIMATE, List.of(), 0, List.of(new Tap(second, "C"))).state();
        animated = resolve(animated);
        assertEquals(Set.of(third), tapped(sequencer.planPayment(animated, t.one, ring, null, List.of(), 0)));
        // When nothing else is left, the player sees it before it happens.
        GameState last = Zones.withCard(animated, animated.cardInstances().get(third).withTapped(true));
        Plan plan = sequencer.planPayment(last, t.one, ring, null, List.of(), 0);
        assertEquals(Set.of(attacker), tapped(plan));
        assertEquals(Set.of(Doubt.OTHER_USE), plan.doubts());
    }

    @Test
    void itBlocksAndMakesItselfBigger() {
        UUID bears = mine("Grizzly Bears"), factory = theirs("Mishra's Factory"), island = theirs("Island");
        // The second player must have had a turn, or the Factory could not use {T} as a creature.
        GameState state = attacked(passUntil(nextTurn(nextTurn(main())), GameStep.PRECOMBAT_MAIN), bears);
        assertTrue(isAsked(state, t.two));
        state = animate(state, t.two, factory);
        assertTrue(state.cardInstances().get(island).tapped());
        state = blocks(untilBlocks(state), Map.of(factory, bears));
        while (!state.priority().playerWithPriority().orElseThrow().equals(t.two)) state = pass(state);
        assertTrue(isAsked(state, t.two), "It can still make itself bigger");
        state = pump(state, t.two, factory, factory);
        assertSize(state, factory, 3, 3);
        state = passUntil(state, GameStep.POSTCOMBAT_MAIN);
        assertEquals(Zone.BATTLEFIELD, zone(state, factory));
        assertEquals(Zone.GRAVEYARD, zone(state, bears));
        assertEquals(20, life(state, t.two));
        assertEquals("null/null", sequencer.project(nextTurn(state)).characteristics(factory).power() + "/" + sequencer.project(nextTurn(state)).characteristics(factory).toughness());
    }

    /** It came this turn: it makes mana as a land, but not once it is a creature, and it cannot attack. */
    @Test
    void aNewFactoryHasSummoningSicknessOnlyAsACreature() {
        UUID forest = mine("Forest"), factory = hand(t.one, "Mishra's Factory");
        GameState state = dry(sequencer.playLand(main(), t.one, factory).state());
        assertFalse(new AutoTap(new SpellEngine(), sequencer::project, state, sequencer.project(state), t.one).taps(List.of(org.osswe.mtg.card.ManaCost.parse("{2}")), null, null, List.of()).isEmpty());
        assertFalse(new LegalChoices(sequencer).canActUsefully(state, t.one), "It could not attack");
        GameState animated = animate(state, t.one, factory);
        assertTrue(isCreature(animated, factory));
        assertTrue(animated.cardInstances().get(forest).tapped());
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(animated, t.one, factory, PUMP, List.of(factory), 0, List.of()));
        assertTrue(new AutoTap(new SpellEngine(), sequencer::project, animated, sequencer.project(animated), t.one).taps(List.of(org.osswe.mtg.card.ManaCost.parse("{1}")), null, null, List.of()).isEmpty());
        assertThrows(GameRuleViolation.class, () -> attackFrom(animated, factory));
    }

    @Test
    void thePlayerIsAskedOnlyWhenItCouldAttackOrBlock() {
        UUID bears = mine("Grizzly Bears"), factory = theirs("Mishra's Factory"), own = mine("Mishra's Factory");
        theirs("Island");
        mine("Forest");
        GameState main = dry();
        assertTrue(isAsked(main, t.one));
        GameState animated = animate(main, t.one, own);
        GameState attacking = passUntil(attackFrom(animated, own), GameStep.POSTCOMBAT_MAIN);
        // The second main phase is always a stop, but not because of the Factory.
        assertFalse(new LegalChoices(sequencer).canActUsefully(dry(attacking), t.one));
        GameState attacked = attacked(main, bears);
        assertTrue(isAsked(attacked, t.two));
        GameState state = passUntil(attacked, GameStep.END_STEP);
        while (!state.priority().playerWithPriority().orElseThrow().equals(t.two)) state = pass(state);
        assertTrue(new LegalChoices(sequencer).canAct(state, t.two), "It is still possible, with a stop or full control");
        assertFalse(isAsked(state, t.two));
        assertFalse(sequencer.project(state).characteristics(factory).isCreature());
    }

    /** Otherwise the attack would be skipped, because nothing can attack yet. */
    @Test
    void thePlayerIsAskedInTheBeginningOfTheirCombatWhileItCouldStillAttack() {
        UUID factory = mine("Mishra's Factory");
        mine("Forest");
        GameState combat = dry(passUntil(main(), GameStep.BEGIN_COMBAT));
        for (StopMode mode : StopMode.values()) assertFalse(passes(combat, t.one, mode));
        GameState animated = animate(combat, t.one, factory);
        assertEquals(GameStep.BEGIN_COMBAT, animated.step());
        for (StopMode mode : StopMode.values()) assertTrue(passes(animated, t.one, mode), "It is ready, and the attack is next");
        assertTrue(passes(Zones.withCard(combat, combat.cardInstances().get(factory).withTapped(true)), t.one, StopMode.ARENA_STYLE));
    }

    @Test
    void theBeginningOfCombatIsPassedWhenNothingElsePaysForIt() {
        mine("Mishra's Factory");
        assertTrue(passes(dry(passUntil(main(), GameStep.BEGIN_COMBAT)), t.one, StopMode.ARENA_STYLE));
    }

    private boolean passes(GameState state, PlayerId player, StopMode mode) { return new AutoPass(new LegalChoices(sequencer)).passes(state, player, PlayerStopPreferences.none(), mode, false); }

    /** It would have to tap itself. */
    @Test
    void aLoneFactoryDoesNotStopTheGame() {
        UUID bears = mine("Grizzly Bears"), factory = theirs("Mishra's Factory");
        GameState state = attacked(main(), bears);
        assertFalse(isAsked(state, t.two));
        assertTrue(plan(state, t.two, factory).taps().isEmpty());
    }

    @Test
    void severalFactoriesAttackTogetherAndTheLastOneHelps() {
        UUID one = mine("Mishra's Factory"), two = mine("Mishra's Factory"), helper = mine("Mishra's Factory");
        mine("Forest");
        mine("Mountain");
        GameState state = animate(animate(dry(), t.one, one), t.one, two);
        assertFalse(state.cardInstances().get(helper).tapped());
        state = pump(attackFrom(state, one, two), t.one, helper, one);
        assertSize(state, one, 3, 3);
        assertSize(state, two, 2, 2);
        assertEquals(15, life(passUntil(state, GameStep.POSTCOMBAT_MAIN), t.two));
    }

    /** They attack the player. Whether and what a creature blocks is only for the defending player to say. */
    @Test
    void twoFactoriesDoNotFightAFactoryThatWasNotChosenToBlock() {
        UUID one = mine("Mishra's Factory"), two = mine("Mishra's Factory"), blocker = theirs("Mishra's Factory");
        mine("Forest");
        mine("Mountain");
        theirs("Island");
        GameState declaring = untilBlocks(animate(attacked(animate(animate(dry(), t.one, one), t.one, two), one, two), t.two, blocker));
        assertEquals(RulesSequencer.ChoiceKind.DECLARE_BLOCKERS, sequencer.pendingChoice(declaring).orElseThrow().kind());
        assertTrue(declaring.combat().blocks().isEmpty());
        assertEquals(Map.of(blocker, Set.of(one, two)), new LegalChoices(sequencer).blocks(declaring).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> Set.copyOf(entry.getValue()))));
        assertEquals(List.of(), new LegalChoices(sequencer).mustBlock(declaring));

        GameState open = passUntil(blocks(declaring, Map.of()), GameStep.POSTCOMBAT_MAIN);
        assertEquals(16, life(open, t.two));
        for (UUID factory : List.of(one, two, blocker)) assertEquals(Zone.BATTLEFIELD, zone(open, factory));

        GameState blocked = passUntil(blocks(declaring, Map.of(blocker, one)), GameStep.POSTCOMBAT_MAIN);
        assertEquals(18, life(blocked, t.two));
        assertEquals(List.of(Zone.GRAVEYARD, Zone.BATTLEFIELD, Zone.GRAVEYARD), List.of(zone(blocked, one), zone(blocked, two), zone(blocked, blocker)));
    }

    /** Of several that look the same, the one that could not attack pays. */
    @Test
    void aFactoryThatCameThisTurnIsTappedBeforeOneThatCanAttack() {
        for (int i = 0; i < 5; i++) {
            MishrasFactoryTest table = new MishrasFactoryTest();
            UUID old = table.mine("Mishra's Factory"), other = table.mine("Mishra's Factory"), fresh = table.hand(table.t.one, "Mishra's Factory");
            GameState state = dry(table.sequencer.playLand(table.main(), table.t.one, fresh).state());
            assertEquals(Set.of(fresh), tapped(table.plan(state, table.t.one, old)));
            assertEquals(Set.of(fresh), tapped(table.plan(state, table.t.one, other)));
        }
    }

    @Test
    void thePlayerSeesWhatCanAttackIfTheyGoOn() {
        UUID factory = mine("Mishra's Factory"), fresh = hand(t.one, "Mishra's Factory");
        mine("Forest");
        mine("Forest");
        LegalChoices choices = new LegalChoices(sequencer);
        GameState state = dry(sequencer.playLand(main(), t.one, fresh).state());
        assertEquals(List.of(), choices.attackersNext(state, t.one));
        state = resolve(sequencer.activateAbility(state, t.one, factory, ANIMATE, List.of(), 0, List.of(new Tap(fresh, "C"))).state());
        assertEquals(List.of(factory), choices.attackersNext(state, t.one));
        assertEquals(List.of(), choices.attackersNext(state, t.two));
        GameState attack = state;
        while (attack.priority().isOpen()) attack = pass(attack);
        assertEquals(List.of(factory), sequencer.pendingChoice(attack).orElseThrow().options());
        assertEquals(List.of(), choices.attackersNext(passUntil(attack, GameStep.POSTCOMBAT_MAIN), t.one));
        GameState both = animate(animate(dry(state), t.one, factory), t.one, factory);
        assertEquals(List.of(factory), choices.attackersNext(both, t.one));
    }

    @Test
    void itDiesToABoltOnlyWhileItIsACreature() {
        UUID factory = mine("Mishra's Factory"), bolt = hand(t.one, "Lightning Bolt");
        mine("Forest");
        GameState land = dry();
        assertThrows(GameRuleViolation.class, () -> cast(land, t.one, bolt, factory));
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(animate(land, t.one, factory), t.one, bolt, factory)), factory));
    }

    /**
     * A turn from a real match, 1 January 2027. The mana made in response to Strip Mine and Disenchant wakes both Factories,
     * and the one that Swords to Plowshares takes makes the other one bigger first.
     */
    @Test
    void theFactoryThatIsExiledHelpsTheOtherOneFirst() {
        UUID suchi = mine("Su-Chi"), strip = mine("Strip Mine"), disenchant = hand(t.one, "Disenchant"), swords = hand(t.one, "Swords to Plowshares");
        UUID doomed = theirs("Mishra's Factory"), last = theirs("Mishra's Factory"), badlands = theirs("Badlands"), ruby = theirs("Mox Ruby");
        GameState state = dry(passUntil(nextTurn(nextTurn(main())), GameStep.PRECOMBAT_MAIN));

        state = pass(sequencer.activateAbility(state, t.one, strip, "activated:tap_sacrifice::destroy::land", List.of(badlands), 0, List.of()).state());
        state = resolve(sequencer.tapForMana(state, t.two, List.of(new Tap(badlands, "R"))).state());
        state = pass(castIn(pools(state, ManaPool.of("WC"), t.one), t.one, disenchant, ruby, 0));
        state = resolve(sequencer.tapForMana(state, t.two, List.of(new Tap(ruby, "R"))).state());
        assertEquals(List.of(Zone.GRAVEYARD, Zone.GRAVEYARD), List.of(zone(state, badlands), zone(state, ruby)));
        assertEquals(ManaPool.of("RR"), state.players().get(t.two).manaPool(), "The mana is still there in the same main phase");

        state = resolve(sequencer.activateAbility(pass(state), t.two, doomed, ANIMATE, List.of(), 0, List.of()).state());
        state = pass(castIn(pools(state, ManaPool.of("W"), t.one), t.one, swords, doomed, 0));
        state = resolveTop(sequencer.activateAbility(state, t.two, last, ANIMATE, List.of(), 0, List.of()).state());
        while (!state.priority().playerWithPriority().orElseThrow().equals(t.two)) state = pass(state);
        state = resolveTop(sequencer.activateAbility(state, t.two, doomed, PUMP, List.of(last), 0, List.of()).state());
        assertSize(state, last, 3, 3);
        state = resolve(state);
        assertEquals(Zone.EXILE, zone(state, doomed));
        assertSize(state, last, 3, 3);
        assertEquals(22, life(state, t.two), "Two life for its power");

        // First the block, then {T}: a tapped creature cannot block, but one that already blocks still deals its damage.
        GameState attack = attacked(state, suchi);
        GameState traded = blocks(untilBlocks(attack), Map.of(last, suchi));
        while (!traded.priority().playerWithPriority().orElseThrow().equals(t.two)) traded = pass(traded);
        traded = passUntil(pump(traded, t.two, last, last), GameStep.POSTCOMBAT_MAIN);
        assertEquals(List.of(Zone.GRAVEYARD, Zone.GRAVEYARD, 22), List.of(zone(traded, suchi), zone(traded, last), life(traded, t.two)));

        GameState tooEarly = untilBlocksOrMain(pump(attack, t.two, last, last));
        assertSize(tooEarly, last, 4, 4);
        tooEarly = passUntil(tooEarly, GameStep.POSTCOMBAT_MAIN);
        assertEquals(List.of(Zone.BATTLEFIELD, Zone.BATTLEFIELD, 18), List.of(zone(tooEarly, suchi), zone(tooEarly, last), life(tooEarly, t.two)));
    }

    /** Nobody is asked about blockers when no creature could block. */
    private GameState untilBlocksOrMain(GameState state) {
        GameState next = state;
        while (next.step() == GameStep.DECLARE_ATTACKERS) next = pass(next);
        return next;
    }
}
