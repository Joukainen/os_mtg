package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** One test for each kind of rule that many cards share, played with cards from the card files. */
class AllCardsRulesTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private final RulesSequencer sequencer = new RulesSequencer(new Random(1));
    private final TestTable t = new TestTable();

    // Regeneration

    @Test
    void aRegenerationShieldSavesACreatureFromLethalDamageOnce() {
        UUID skeletons = mine("Drudge Skeletons");
        UUID first = hand(t.two, "Lightning Bolt"), second = hand(t.two, "Lightning Bolt");
        GameState state = resolve(use(main(), t.one, skeletons, null));
        state = resolve(cast(pass(state), t.two, first, skeletons));
        assertEquals(Zone.BATTLEFIELD, zone(state, skeletons));
        assertTrue(state.cardInstances().get(skeletons).tapped());
        assertEquals(0, state.cardInstances().get(skeletons).markedDamage());
        state = resolve(cast(pass(state), t.two, second, skeletons));
        assertEquals(Zone.GRAVEYARD, zone(state, skeletons), "One shield is used up");
    }

    @Test
    void regenerationReplacesDestructionButNotBurying() {
        UUID mine = mine("Drudge Skeletons"), theirs = theirs("Uthden Troll");
        UUID cleanse = hand(t.one, "Cleanse"), wrath = hand(t.one, "Wrath of God");
        GameState state = resolve(cast(resolve(use(main(), t.one, mine, null)), t.one, cleanse, null));
        assertEquals(Zone.BATTLEFIELD, zone(state, mine));
        state = resolve(cast(resolve(use(state, t.one, mine, null)), t.one, wrath, null));
        assertEquals(Zone.GRAVEYARD, zone(state, mine));
        assertEquals(Zone.GRAVEYARD, zone(state, theirs));
    }

    @Test
    void hurrJackalStopsRegeneration() {
        UUID jackal = mine("Hurr Jackal"), troll = theirs("Uthden Troll"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = pass(use(main(), t.one, jackal, troll));
        state = resolve(use(state, t.two, troll, null));
        state = resolve(cast(state, t.one, bolt, troll));
        assertEquals(Zone.GRAVEYARD, zone(state, troll));
    }

    @Test
    void aRegeneratedBlockerLeavesCombatAndTheAttackerStaysBlocked() {
        UUID attacker = mine("Hill Giant"), wall = theirs("Wall of Bone"), terror = hand(t.one, "Lightning Bolt");
        UUID second = hand(t.one, "Lightning Bolt");
        GameState state = blocks(attack(attacker), Map.of(wall, attacker));
        state = resolve(use(pass(state), t.two, wall, null));
        state = resolve(cast(state, t.one, terror, wall));
        state = resolve(cast(state, t.one, second, wall));
        assertEquals(Zone.BATTLEFIELD, zone(state, wall));
        assertTrue(state.combat().blocks().isEmpty());
        state = passUntil(state, GameStep.POSTCOMBAT_MAIN);
        assertEquals(20, life(state, t.two));
    }

    // Protection, evasion and restrictions

    @Test
    void protectionStopsTargetsDamageBlocksAndAuras() {
        UUID knight = mine("White Knight"), rats = theirs("Drudge Skeletons");
        UUID terror = hand(t.two, "Terror"), bolt = hand(t.two, "Lightning Bolt");
        GameState state = pass(main());
        assertThrows(GameRuleViolation.class, () -> cast(state, t.two, terror, knight));
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.two, bolt, knight)), knight));
        GameState fight = attackFrom(state, knight);
        assertFalse(new LegalChoices(sequencer).blocks(fight).containsKey(rats));
    }

    @Test
    void aWardRemovesOtherAurasOfThatColorButNotItself() {
        UUID giant = mine("Hill Giant"), paralyze = hand(t.one, "Paralyze"), black = hand(t.one, "Black Ward"), white = hand(t.one, "White Ward");
        GameState state = resolve(cast(main(), t.one, paralyze, giant));
        state = resolve(state);
        assertEquals(Zone.BATTLEFIELD, zone(state, paralyze));
        state = resolve(cast(state, t.one, black, giant));
        assertEquals(Zone.GRAVEYARD, zone(state, paralyze));
        assertEquals(Zone.BATTLEFIELD, zone(state, black));
        state = resolve(cast(state, t.one, white, giant));
        assertEquals(Zone.BATTLEFIELD, zone(state, white));
        assertEquals(Zone.GRAVEYARD, zone(state, black), "Black Ward is white itself");
    }

    @Test
    void landwalkDependsOnTheDefendersLands() {
        UUID wraith = mine("Bog Wraith"), giant = theirs("Hill Giant");
        assertTrue(canBlock(attack(wraith), giant, wraith));
        theirs("Swamp");
        assertFalse(canBlock(attack(wraith), giant, wraith));
        theirs("Quagmire");
        assertTrue(canBlock(attack(wraith), giant, wraith));
    }

    @Test
    void someCreaturesCanOnlyBeBlockedByCertainOnes() {
        UUID kithkin = mine("Amrou Kithkin"), rats = mine("Bog Rats"), riders = mine("Elven Riders"), eye = mine("Evil Eye of Orms-by-Gore");
        UUID giant = theirs("Hill Giant"), bears = theirs("Grizzly Bears"), wall = theirs("Wall of Earth"), orcs = theirs("Ironclaw Orcs");
        GameState state = attack(eye);
        assertFalse(canBlock(state, giant, eye));
        assertTrue(canBlock(state, wall, eye));
        assertThrows(GameRuleViolation.class, () -> attack(kithkin), "Evil Eye keeps other creatures at home");
        TestTable other = new TestTable();
        GameState free = attackWithout(other, eye, kithkin, rats, riders);
        assertFalse(canBlock(free, giant, kithkin));
        assertTrue(canBlock(free, bears, kithkin));
        assertTrue(canBlock(free, bears, rats));
        assertFalse(canBlock(free, wall, rats));
        assertFalse(canBlock(free, giant, riders));
        assertTrue(canBlock(free, wall, riders));
        assertFalse(canBlock(free, orcs, riders));
        assertTrue(canBlock(free, orcs, rats));
    }

    @Test
    void fearIsBlockedByBlackAndArtifactCreatures() {
        UUID giant = mine("Hill Giant"), fear = hand(t.one, "Fear");
        UUID bears = theirs("Grizzly Bears"), skeletons = theirs("Drudge Skeletons"), golem = theirs("Obsianus Golem");
        GameState state = attackFrom(resolve(cast(main(), t.one, fear, giant)), giant);
        assertFalse(canBlock(state, bears, giant));
        assertTrue(canBlock(state, skeletons, giant));
        assertTrue(canBlock(state, golem, giant));
    }

    @Test
    void seaCreaturesNeedIslands() {
        UUID serpent = mine("Sea Serpent"), island = mine("Island"), sinkhole = hand(t.one, "Sinkhole");
        assertThrows(GameRuleViolation.class, () -> attack(serpent));
        theirs("Island");
        assertTrue(attack(serpent).combat().attackDeclared());
        GameState state = pass(pass(cast(main(), t.one, sinkhole, island)));
        assertEquals(Zone.BATTLEFIELD, zone(state, serpent));
        state = resolve(state);
        assertEquals(Zone.GRAVEYARD, zone(state, serpent));
    }

    @Test
    void moatAndGravitySphereKeepCreaturesOnTheGround() {
        UUID bird = mine("Bird Maiden"), giant = mine("Hill Giant"), sphere = hand(t.one, "Gravity Sphere");
        theirs("Moat");
        assertThrows(GameRuleViolation.class, () -> attack(giant));
        assertTrue(attack(bird).combat().attackDeclared());
        GameState state = resolve(cast(main(), t.one, sphere, null));
        assertThrows(GameRuleViolation.class, () -> attackFrom(state, bird));
    }

    // Size

    @Test
    void countedAndConditionalSizesFollowTheTable() {
        UUID nightmare = mine("Nightmare"), ape = mine("Kird Ape"), rats = mine("Plague Rats"), warlord = mine("Keldon Warlord");
        UUID avenger = mine("Gaea's Avenger"), tortoise = mine("Giant Tortoise");
        mine("Swamp"); mine("Swamp"); mine("Forest"); mine("Wall of Earth"); theirs("Swamp"); theirs("Plague Rats"); theirs("Sol Ring");
        GameState state = main();
        assertSize(state, nightmare, 2, 2);
        assertSize(state, ape, 2, 3);
        assertSize(state, rats, 2, 2);
        assertSize(state, warlord, 6, 6);
        assertSize(state, avenger, 2, 2);
        assertSize(state, tortoise, 1, 4);
    }

    @Test
    void lordsHelpTheOthersOnly() {
        UUID king = mine("Goblin King"), goblins = mine("Scarwood Goblins"), theirs = theirs("Goblin Balloon Brigade");
        UUID master = mine("Zombie Master"), skeletons = mine("Headless Horseman"), bolt = hand(t.two, "Lightning Bolt");
        GameState state = main();
        assertSize(state, king, 2, 2);
        assertSize(state, goblins, 3, 3);
        assertSize(state, theirs, 2, 2);
        assertTrue(sequencer.project(state).characteristics(goblins).abilities().contains("landwalk_mountain"));
        assertFalse(sequencer.project(state).characteristics(master).abilities().contains("landwalk_swamp"));
        state = resolve(use(state, t.one, skeletons, null));
        state = resolve(cast(pass(state), t.two, bolt, skeletons));
        assertEquals(Zone.BATTLEFIELD, zone(state, skeletons), "Zombie Master gives regeneration");
    }

    @Test
    void crusadeCountsForBothPlayersAndArcadesOnlyForItsController() {
        UUID white = mine("Tundra Wolves"), knight = theirs("White Knight"), arcades = hand(t.one, "Arcades Sabboth");
        mine("Crusade");
        GameState state = resolve(cast(main(), t.one, arcades, null));
        assertSize(state, white, 2, 4);
        assertSize(state, knight, 3, 3);
        assertSize(state, arcades, 8, 10);
        assertSize(attackFrom(state, white), white, 2, 2);
    }

    @Test
    void rampageCountsBlockersBeyondTheFirst() {
        UUID berserker = mine("Aerathi Berserker"), one = theirs("Grizzly Bears"), two = theirs("Hill Giant"), three = theirs("Wall of Earth");
        GameState state = blocks(attack(berserker), Map.of(one, berserker, two, berserker, three, berserker));
        assertEquals(1, state.stack().size());
        state = resolve(state);
        assertSize(state, berserker, 8, 10);
        assertTrue(blocks(attack(berserker), Map.of(one, berserker)).stack().size() == 1);
        assertSize(resolve(blocks(attack(berserker), Map.of(one, berserker))), berserker, 2, 4);
    }

    // Activated abilities

    @Test
    void coloredCostsLifeAndTimingAreChecked() {
        UUID greed = mine("Greed"), ring = mine("Gwendlyn Di Corci");
        t.library(t.one, 5);
        UUID card = hand(t.two, "Hill Giant");
        GameState state = resolve(use(main(), t.one, greed, null));
        assertEquals(18, life(state, t.one));
        assertEquals(1, state.players().get(t.one).hand().size());
        state = resolve(use(state, t.one, ring, t.two.value()));
        assertEquals(Zone.GRAVEYARD, zone(state, card));
        GameState theirTurn = nextTurn(state);
        assertThrows(GameRuleViolation.class, () -> use(pass(theirTurn), t.one, ring, t.two.value()));
    }

    @Test
    void anAuraCanPumpItsCreature() {
        UUID giant = mine("Hill Giant"), breathing = hand(t.one, "Firebreathing");
        GameState state = resolve(cast(main(), t.one, breathing, giant));
        state = resolve(use(state, t.one, breathing, null));
        state = resolve(use(state, t.one, breathing, null));
        assertSize(state, giant, 5, 3);
        assertSize(nextTurn(state), giant, 3, 3);
    }

    @Test
    void royalAssassinOnlyKillsTappedCreatures() {
        UUID assassin = mine("Royal Assassin"), giant = theirs("Hill Giant"), icy = mine("Icy Manipulator");
        GameState state = main();
        assertThrows(GameRuleViolation.class, () -> use(state, t.one, assassin, giant));
        GameState tapped = resolve(use(state, t.one, icy, giant));
        assertEquals(Zone.GRAVEYARD, zone(resolve(use(tapped, t.one, assassin, giant)), giant));
    }

    @Test
    void sorceressQueenSetsTheSizeAndRadjanSpiritTakesFlying() {
        UUID queen = mine("Sorceress Queen"), spirit = mine("Radjan Spirit"), djinn = theirs("Mahamoti Djinn");
        assertThrows(GameRuleViolation.class, () -> use(main(), t.one, queen, queen));
        GameState state = resolve(use(resolve(use(main(), t.one, queen, djinn)), t.one, spirit, djinn));
        assertSize(state, djinn, 0, 2);
        assertFalse(sequencer.project(state).characteristics(djinn).abilities().contains("flying"));
        assertSize(nextTurn(state), djinn, 5, 6);
    }

    // Spells

    @Test
    void elementalBlastsCounterOrDestroy() {
        UUID blast = hand(t.two, "Blue Elemental Blast"), bolt = hand(t.one, "Lightning Bolt"), giant = mine("Hill Giant"), djinn = mine("Mahamoti Djinn");
        GameState state = main();
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(pass(state), t.two, blast, giant)), giant));
        assertThrows(GameRuleViolation.class, () -> cast(pass(state), t.two, blast, djinn));
        GameState onStack = pass(cast(state, t.one, bolt, t.two.value()));
        GameState countered = resolve(cast(onStack, t.two, blast, onStack.stack().getLast().objectId()));
        assertTrue(countered.stack().isEmpty());
        assertEquals(20, life(countered, t.two));
    }

    @Test
    void sweepersHitOnlyWhatTheySay() {
        UUID mine = mine("Hill Giant"), bird = mine("Mahamoti Djinn"), theirs = theirs("Grizzly Bears"), quake = hand(t.one, "Earthquake");
        UUID hurricane = hand(t.one, "Hurricane");
        GameState state = resolve(castX(main(), t.one, quake, null, 3));
        assertEquals(Zone.GRAVEYARD, zone(state, mine));
        assertEquals(Zone.GRAVEYARD, zone(state, theirs));
        assertEquals(0, state.cardInstances().get(bird).markedDamage());
        assertEquals(17, life(state, t.one));
        assertEquals(17, life(state, t.two));
        state = resolve(castX(state, t.one, hurricane, null, 6));
        assertEquals(Zone.GRAVEYARD, zone(state, bird));
        assertEquals(11, life(state, t.two));
    }

    @Test
    void artifactRemovalGivesLifeToTheRightPlayer() {
        UUID crumble = hand(t.one, "Crumble"), offering = hand(t.one, "Divine Offering"), golem = theirs("Obsianus Golem"), ring = theirs("Sol Ring");
        GameState state = resolve(cast(main(), t.one, crumble, golem));
        assertEquals(26, life(state, t.two));
        state = resolve(cast(state, t.one, offering, ring));
        assertEquals(21, life(state, t.one));
        assertEquals(26, life(state, t.two));
    }

    @Test
    void graveyardSpellsAskForTheRightKindOfCard() {
        UUID giant = grave(t.one, "Hill Giant"), ring = grave(t.one, "Sol Ring"), other = grave(t.two, "Grizzly Bears");
        UUID raise = hand(t.one, "Raise Dead"), resurrection = hand(t.one, "Resurrection"), reconstruction = hand(t.one, "Reconstruction");
        GameState state = main();
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, raise, ring));
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, raise, other));
        assertEquals(Zone.HAND, zone(resolve(cast(state, t.one, raise, giant)), giant));
        GameState back = resolve(cast(state, t.one, resurrection, giant));
        assertEquals(Zone.BATTLEFIELD, zone(back, giant));
        assertThrows(GameRuleViolation.class, () -> attackFrom(back, giant), "It has just entered");
        assertEquals(Zone.HAND, zone(resolve(cast(state, t.one, reconstruction, ring)), ring));
    }

    @Test
    void fogPreventsCombatDamageForTheWholeTurn() {
        UUID giant = mine("Hill Giant"), bears = theirs("Grizzly Bears"), fog = hand(t.two, "Fog");
        GameState state = blocks(attack(giant, mine("Craw Wurm")), Map.of(bears, giant));
        state = resolve(cast(pass(state), t.two, fog, null));
        state = passUntil(state, GameStep.POSTCOMBAT_MAIN);
        assertEquals(20, life(state, t.two));
        assertEquals(0, state.cardInstances().get(giant).markedDamage());
        assertEquals(Zone.BATTLEFIELD, zone(state, bears));
        assertFalse(nextTurn(state).scheduled().noCombat());
    }

    @Test
    void mindTwistDiscardsAtRandomButNotMoreThanTheHand() {
        for (int i = 0; i < 3; i++) hand(t.two, "Hill Giant");
        UUID twist = hand(t.one, "Mind Twist");
        assertEquals(1, resolve(castX(main(), t.one, twist, t.two.value(), 2)).players().get(t.two).hand().size());
        assertEquals(0, resolve(castX(main(), t.one, twist, t.two.value(), 7)).players().get(t.two).hand().size());
    }

    // Upkeep

    @Test
    void upkeepAbilitiesFindTheRightPlayerAndAmount() {
        theirs("Karma"); theirs("The Rack"); mine("Juzám Djinn"); mine("Copper Tablet"); mine("Swamp"); mine("Swamp"); theirs("Swamp");
        t.library(t.one, 5);
        GameState state = sequencer.start(t.state(3, GameStep.UNTAP)).state();
        // Both players have two triggers to put in order, the active player first.
        for (PlayerId player : List.of(t.one, t.two)) state = sequencer.choose(state, player, sequencer.pendingChoice(state).orElseThrow().options()).state();
        assertEquals(4, state.stack().size());
        while (!state.stack().isEmpty()) state = resolveTop(state);
        assertEquals(20 - 2 - 3 - 1 - 1, life(state, t.one));
        assertEquals(20, life(state, t.two));
    }

    @Test
    void anUpkeepAuraHurtsTheControllerOfWhatItEnchants() {
        UUID giant = theirs("Hill Giant"), lust = hand(t.one, "Wanderlust");
        t.library(t.one, 5);
        t.library(t.two, 5);
        GameState state = resolve(cast(main(), t.one, lust, giant));
        state = passUntil(nextTurn(state), GameStep.UPKEEP);
        assertEquals(1, state.stack().size());
        assertEquals(19, life(resolveTop(state), t.two));
    }

    // Helpers

    private UUID mine(String name) { return add(t.one, Zone.BATTLEFIELD, name); }
    private UUID theirs(String name) { return add(t.two, Zone.BATTLEFIELD, name); }
    private UUID hand(PlayerId player, String name) { return add(player, Zone.HAND, name); }
    private UUID grave(PlayerId player, String name) { return add(player, Zone.GRAVEYARD, name); }
    private UUID add(PlayerId player, Zone zone, String name) { return t.card(player, zone, CATALOG.find(name).orElseThrow(() -> new AssertionError(name))); }

    /** The first main phase of the first player's third turn, with everything on the table since before. */
    private GameState main() {
        t.library(t.one, 3);
        t.library(t.two, 3);
        return rich(passUntil(sequencer.start(t.state(1, GameStep.UNTAP)).state(), GameStep.PRECOMBAT_MAIN));
    }

    private static GameState rich(GameState state) {
        Map<PlayerId, PlayerState> players = new HashMap<>();
        state.players().forEach((id, player) -> players.put(id, player.withManaPool(new ManaPool(9, 9, 9, 9, 9, 9))));
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }

    private GameState cast(GameState state, PlayerId player, UUID card, UUID target) { return castX(state, player, card, target, 0); }

    private GameState castX(GameState state, PlayerId player, UUID card, UUID target, int x) {
        GameState paid = rich(state);
        var cost = paid.cardDefinitions().get(paid.cardInstances().get(card).cardDefinitionId()).manaCost();
        return sequencer.castSpell(paid, player, new CastRequest(card, target, x,
                paid.players().get(player).manaPool().suggestPayment(cost, x).orElseThrow())).state();
    }

    /** Uses the first ability that accepts the target. */
    private GameState use(GameState state, PlayerId player, UUID permanent, UUID target) {
        return sequencer.activateAbility(rich(state), player, permanent, target).state();
    }

    /** Both players pass until the stack is empty. */
    private GameState resolve(GameState state) {
        GameState next = state;
        while (!next.stack().isEmpty() && sequencer.pendingChoice(next).isEmpty()) next = pass(next);
        return next;
    }

    private GameState resolveTop(GameState state) {
        int size = state.stack().size();
        GameState next = state;
        while (next.stack().size() == size) next = pass(next);
        return next;
    }

    private GameState pass(GameState state) {
        return sequencer.pass(state, state.priority().playerWithPriority().orElseThrow()).state();
    }

    private GameState passUntil(GameState state, GameStep step) {
        GameState next = state;
        for (int i = 0; next.step() != step; i++) {
            assertTrue(i < 100, "Never reached " + step);
            next = next.priority().isOpen() ? pass(next) : TestTable.declineToAttack(sequencer, next);
        }
        return next;
    }

    private GameState nextTurn(GameState state) {
        GameState next = state;
        while (next.turnNumber() == state.turnNumber()) {
            next = next.priority().isOpen() ? pass(next) : TestTable.declineToAttack(sequencer, next);
            var choice = sequencer.pendingChoice(next);
            if (choice.isPresent() && choice.get().kind() == RulesSequencer.ChoiceKind.DISCARD_TO_HAND_SIZE) {
                next = sequencer.choose(next, choice.get().playerId(), choice.get().options().subList(0, choice.get().minimum())).state();
            }
        }
        return next;
    }

    private GameState attack(UUID... attackers) { return attackFrom(main(), attackers); }

    private GameState attackWithout(TestTable ignored, UUID removed, UUID... attackers) {
        GameState state = main();
        return attackFrom(Zones.move(state, removed, Zone.EXILE, null, state.stack()), attackers);
    }

    private GameState attackFrom(GameState main, UUID... attackers) {
        GameState state = main;
        while (state.step() != GameStep.DECLARE_ATTACKERS) state = pass(state);
        if (state.priority().isOpen()) throw new GameRuleViolation("Nothing can attack");
        state = sequencer.choose(state, t.one, List.of(attackers)).state();
        while (state.step() == GameStep.DECLARE_ATTACKERS) state = pass(state);
        return state;
    }

    private GameState blocks(GameState state, Map<UUID, UUID> blocks) { return sequencer.declareBlockers(state, t.two, blocks).state(); }

    private boolean canBlock(GameState state, UUID blocker, UUID attacker) {
        return state.step() == GameStep.DECLARE_BLOCKERS && !state.priority().isOpen()
                && new LegalChoices(sequencer).blocks(state).getOrDefault(blocker, List.of()).contains(attacker);
    }

    private void assertSize(GameState state, UUID creature, int power, int toughness) {
        DerivedCharacteristics c = sequencer.project(state).characteristics(creature);
        assertEquals(power + "/" + toughness, c.power() + "/" + c.toughness(), c.name());
    }

    private static Zone zone(GameState state, UUID card) { return state.cardInstances().get(card).zone(); }
    private static int life(GameState state, PlayerId player) { return state.players().get(player).lifeTotal(); }
}
