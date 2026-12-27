package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The cards that needed rules of their own: banding, copies, replaced draws, exile with a memory and single oddities. */
class LastCardsRulesTest extends CardRulesTest {
    // Banding

    @Test
    void aBandIsBlockedTogetherAndItsControllerDividesTheDamage() {
        UUID hero = mine("Benalish Hero"), giant = mine("Hill Giant"), blocker = theirs("Hill Giant");
        GameState state = blocks(attackInBand(main(), hero, giant), Map.of(blocker, hero));
        assertEquals(2, state.combat().attackersBlockedBy(ref(state, blocker)).size());
        state = passUntil(state, GameStep.COMBAT_DAMAGE);
        PendingChoice division = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(t.one, division.playerId());
        state = sequencer.assignCombatDamage(state, t.one, Map.of(blocker, Map.of(hero, 3))).state();
        assertEquals(Zone.GRAVEYARD, zone(state, hero));
        assertEquals(Zone.BATTLEFIELD, zone(state, giant));
        assertEquals(Zone.GRAVEYARD, zone(state, blocker));
    }

    @Test
    void onlyOneCreatureWithoutBandingCanJoinABand() {
        UUID hero = mine("Benalish Hero"), giant = mine("Hill Giant"), bears = mine("Grizzly Bears");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> attackInBand(main, giant, bears));
        assertThrows(GameRuleViolation.class, () -> attackInBand(main, hero, giant, bears));
    }

    @Test
    void aBlockingBandLetsTheDefenderDivideTheDamage() {
        UUID giant = mine("Hill Giant"), hero = theirs("Benalish Hero"), bears = theirs("Grizzly Bears");
        GameState state = passUntil(blocks(attack(giant), Map.of(hero, giant, bears, giant)), GameStep.COMBAT_DAMAGE);
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        state = sequencer.assignCombatDamage(state, t.two, Map.of(giant, Map.of(hero, 3))).state();
        assertEquals(Zone.BATTLEFIELD, zone(state, bears));
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
    }

    @Test
    void legendsBandWithOtherLegendsBecauseOfALand() {
        UUID green = mine("Jasmine Boreal"), other = mine("Tobias Andrion");
        GameState without = main();
        assertThrows(GameRuleViolation.class, () -> attackInBand(without, green, other));
        mine("Adventurers' Guildhouse");
        assertEquals(2, attackInBand(main(), green, other).combat().attackers().size());
    }

    @Test
    void wolvesOfTheHuntBandWithEachOther() {
        UUID master = mine("Master of the Hunt");
        GameState state = main();
        for (int i = 0; i < 2; i++) state = resolve(use(state, t.one, master, null));
        List<UUID> wolves = tokens(state);
        assertEquals(2, wolves.size());
        state = nextTurn(nextTurn(state));
        state = attackInBand(state, wolves.get(0), wolves.get(1));
        assertEquals(2, state.combat().attackers().size());
    }

    @Test
    void batteringRamGetsBandingAndDestroysTheWall() {
        UUID ram = mine("Battering Ram"), wall = theirs("Wall of Stone");
        GameState state = attack(ram);
        assertTrue(has(state, ram, "banding"));
        state = blocks(state, Map.of(wall, ram));
        assertEquals(Zone.BATTLEFIELD, zone(state, wall));
        assertEquals(Zone.GRAVEYARD, zone(passUntil(state, GameStep.POSTCOMBAT_MAIN), wall));
    }

    @Test
    void wallOfCaltropsGetsBandingOnlyTogetherWithWalls() {
        UUID giant = mine("Hill Giant"), caltrops = theirs("Wall of Caltrops"), stone = theirs("Wall of Stone"), bears = theirs("Grizzly Bears");
        GameState attacked = attack(giant);
        assertTrue(has(resolve(blocks(attacked, Map.of(caltrops, giant, stone, giant))), caltrops, "banding"));
        assertFalse(has(resolve(blocks(attacked, Map.of(caltrops, giant))), caltrops, "banding"));
        assertFalse(has(resolve(blocks(attacked, Map.of(caltrops, giant, stone, giant, bears, giant))), caltrops, "banding"));
    }

    @Test
    void urzasAvengerChoosesAnAbility() {
        UUID avenger = mine("Urza's Avenger");
        GameState asked = resolve(use(main(), t.one, avenger, null));
        GameState state = resolve(choose(asked, option(asked, "first strike")));
        assertSize(state, avenger, 3, 3);
        assertTrue(has(state, avenger, "first_strike"));
        assertFalse(has(state, avenger, "flying"));
    }

    @Test
    void fortifiedAreaAndHelmOfChatzukGiveBanding() {
        UUID wall = mine("Wall of Stone"), bears = mine("Grizzly Bears"), helm = mine("Helm of Chatzuk");
        mine("Fortified Area");
        GameState state = resolve(use(main(), t.one, helm, bears));
        assertSize(state, wall, 1, 8);
        assertTrue(has(state, wall, "banding"));
        assertTrue(has(state, bears, "banding"));
        assertFalse(has(nextTurn(state), bears, "banding"));
    }

    @Test
    void mishrasWarMachineHurtsUnlessACardIsDiscarded() {
        UUID machine = mine("Mishra's War Machine");
        hand(t.one, "Hill Giant");
        GameState asked = resolve(upkeep());
        assertEquals(1, sequencer.pendingChoice(asked).orElseThrow().options().size());
        GameState refused = resolve(answer(asked, 0)), paid = resolve(answer(asked, 1));
        assertEquals(17, life(refused, t.one));
        assertTrue(refused.cardInstances().get(machine).tapped());
        assertEquals(20, life(paid, t.one));
        assertFalse(paid.cardInstances().get(machine).tapped());
    }

    @Test
    void ayeshaTanakaCountersAnArtifactAbility() {
        UUID ayesha = mine("Ayesha Tanaka"), rod = theirs("Rod of Ruin");
        GameState state = pass(use(pass(main()), t.two, rod, t.one.value()));
        state = resolve(use(state, t.one, ayesha, state.stack().getLast().objectId()));
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        assertEquals(20, life(resolve(answer(state, 0)), t.one));
        assertEquals(19, life(resolve(answer(state, 1)), t.one));
    }

    // Attacking and blocking

    @Test
    void brainwashAsksForManaBeforeTheAttack() {
        UUID giant = mine("Hill Giant"), brainwash = hand(t.two, "Brainwash");
        mine("Grizzly Bears");
        GameState state = nextTurn(main());
        state = resolve(cast(passUntil(state, GameStep.PRECOMBAT_MAIN), t.two, brainwash, giant));
        state = untilChoice(nextTurn(state), ChoiceKind.DECLARE_ATTACKERS);
        assertFalse(sequencer.pendingChoice(state).orElseThrow().options().contains(giant));
        for (int i = 0; i < 3; i++) mine("Mountain");
        state = resolve(cast(passUntil(nextTurn(main()), GameStep.PRECOMBAT_MAIN), t.two, brainwash, giant));
        state = untilChoice(nextTurn(state), ChoiceKind.PAY_COST);
        while (sequencer.pendingChoice(state).orElseThrow().kind() == ChoiceKind.PAY_COST) state = answer(state, 1);
        assertTrue(sequencer.pendingChoice(state).orElseThrow().options().contains(giant));
        assertEquals(3, tappedLands(state));
    }

    private long tappedLands(GameState state) {
        return state.players().get(t.one).battlefield().stream().filter(id -> state.cardInstances().get(id).tapped() && sequencer.project(state).characteristics(id).isLand()).count();
    }

    @Test
    void leviathanCostsIslandsToUntapAndToAttack() {
        UUID leviathan = hand(t.one, "Leviathan");
        for (int i = 0; i < 4; i++) mine("Island");
        GameState state = resolve(cast(main(), t.one, leviathan, null));
        assertTrue(state.cardInstances().get(leviathan).tapped());
        state = untilChoice(nextTurn(nextTurn(state)), ChoiceKind.MAY);
        state = resolve(answer(resolve(answer(state, 1)), 2));
        assertFalse(state.cardInstances().get(leviathan).tapped());
        state = untilChoice(state, ChoiceKind.MAY);
        GameState refused = answer(state, 0);
        assertTrue(sequencer.pendingChoice(refused).filter(choice -> choice.kind() == ChoiceKind.DECLARE_ATTACKERS).isEmpty());
        // There are only two Islands left, so there is nothing to choose.
        state = answer(state, 1);
        assertEquals(List.of(leviathan), sequencer.pendingChoice(state).orElseThrow().options());
        assertEquals(0, lands(state, t.one));
    }

    @Test
    void theTwoHeadedGiantBlocksTwo() {
        UUID bears = mine("Grizzly Bears"), hero = mine("Benalish Hero"), third = mine("Gray Ogre"), giant = theirs("Two-Headed Giant of Foriys");
        GameState state = attack(bears, hero, third);
        assertEquals(Map.of(giant, 2), new LegalChoices(sequencer).blocksEach(state));
        assertThrows(GameRuleViolation.class, () -> sequencer.declareBlocks(state, t.two, Map.of(giant, List.of(bears, hero, third))));
        GameState blocked = sequencer.declareBlocks(state, t.two, Map.of(giant, List.of(bears, hero))).state();
        blocked = passUntil(blocked, GameStep.POSTCOMBAT_MAIN);
        assertEquals(18, life(blocked, t.two));
    }

    @Test
    void blazeOfGloryForcesABlockOfEverything() {
        UUID bears = mine("Grizzly Bears"), hero = mine("Benalish Hero"), blaze = hand(t.one, "Blaze of Glory"), wall = theirs("Wall of Stone");
        GameState state = attackers(main(), bears, hero);
        state = passUntil(resolve(cast(state, t.one, blaze, wall)), GameStep.DECLARE_BLOCKERS);
        GameState waiting = state;
        assertThrows(GameRuleViolation.class, () -> blocks(waiting, Map.of(wall, bears)));
        state = sequencer.declareBlocks(state, t.two, Map.of(wall, List.of(bears, hero))).state();
        assertEquals(20, life(passUntil(state, GameStep.POSTCOMBAT_MAIN), t.two));
    }

    @Test
    void falseOrdersMovesABlocker() {
        UUID bears = mine("Grizzly Bears"), ogre = mine("Gray Ogre"), orders = hand(t.one, "False Orders"), wall = theirs("Wall of Stone");
        GameState state = blocks(attack(bears, ogre), Map.of(wall, bears));
        GameState asked = resolve(cast(state, t.one, orders, wall));
        GameState moved = resolve(choose(asked, ogre));
        assertTrue(moved.combat().isBlocking(wall, ogre));
        assertFalse(moved.combat().isBlocking(wall, bears));
        assertEquals(18, life(passUntil(moved, GameStep.POSTCOMBAT_MAIN), t.two));
        assertEquals(16, life(passUntil(resolve(choose(asked)), GameStep.POSTCOMBAT_MAIN), t.two));
    }

    @Test
    void sorrowsPathSwapsBlockersAndHurts() {
        UUID bears = mine("Grizzly Bears"), ogre = mine("Hill Giant"), path = mine("Sorrow's Path"), stone = theirs("Wall of Stone"), wood = theirs("Wall of Wood");
        GameState state = blocks(attack(bears, ogre), Map.of(stone, bears, wood, ogre));
        state = resolve(useAt(state, t.one, path, 0, stone, wood));
        assertTrue(state.combat().isBlocking(stone, ogre) && state.combat().isBlocking(wood, bears));
        assertEquals(18, life(state, t.one));
        assertEquals(Zone.GRAVEYARD, zone(state, bears));
    }

    @Test
    void arboriaProtectsAPlayerWhoDidNothing() {
        UUID bears = mine("Grizzly Bears"), giant = hand(t.two, "Hill Giant");
        mine("Arboria");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> attackFrom(main, bears));
        GameState busy = resolve(cast(passUntil(nextTurn(main), GameStep.PRECOMBAT_MAIN), t.two, giant, null));
        assertEquals(1, attackFrom(nextTurn(busy), bears).combat().attackers().size());
    }

    @Test
    void camouflageGivesThePilesToRandomAttackers() {
        UUID bears = mine("Grizzly Bears"), ogre = mine("Gray Ogre"), camouflage = hand(t.one, "Camouflage"), wall = theirs("Wall of Stone");
        GameState state = resolve(cast(attackers(main(), bears, ogre), t.one, camouflage, null));
        state = passUntil(state, GameStep.DECLARE_BLOCKERS);
        Set<UUID> blocked = new HashSet<>();
        for (int i = 0; i < 40; i++) blocked.add(blocks(state, Map.of(wall, bears)).combat().attackersBlockedBy(ref(state, wall)).getFirst().instanceId());
        assertEquals(Set.of(bears, ogre), blocked);
    }

    @Test
    void ragingRiverSplitsTheBlockers() {
        UUID bears = mine("Grizzly Bears"), ogre = mine("Gray Ogre"), stone = theirs("Wall of Stone"), wood = theirs("Wall of Wood"), air = theirs("Air Elemental");
        mine("Raging River");
        GameState state = resolve(attackers(main(), bears, ogre));
        PendingChoice piles = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(t.two, piles.playerId());
        assertEquals(Set.of(stone, wood), Set.copyOf(piles.options()));
        state = choose(state, stone);
        assertEquals(t.one, sequencer.pendingChoice(state).orElseThrow().playerId());
        state = passUntil(resolve(choose(state, bears)), GameStep.DECLARE_BLOCKERS);
        Map<UUID, List<UUID>> possible = new LegalChoices(sequencer).blocks(state);
        assertEquals(List.of(bears), possible.get(stone));
        assertEquals(List.of(ogre), possible.get(wood));
        assertEquals(2, possible.get(air).size());
    }

    // Waiting for something this turn

    @Test
    void glyphOfLifeGainsWhatTheWallTakes() {
        UUID giant = mine("Hill Giant"), wall = theirs("Wall of Stone"), glyph = hand(t.two, "Glyph of Life");
        GameState state = pass(blocks(attack(giant), Map.of(wall, giant)));
        state = resolve(cast(state, t.two, glyph, wall));
        assertEquals(23, life(passUntil(state, GameStep.POSTCOMBAT_MAIN), t.two));
    }

    @Test
    void glyphOfDelusionKeepsTheAttackerTapped() {
        UUID giant = mine("Hill Giant"), wall = theirs("Wall of Stone"), glyph = hand(t.two, "Glyph of Delusion");
        GameState state = pass(blocks(attack(giant), Map.of(wall, giant)));
        state = resolve(castAt(state, t.two, glyph, 0, giant, wall));
        assertEquals(3, state.cardInstances().get(giant).counters("glyph"));
        state = passUntil(nextTurn(nextTurn(state)), GameStep.PRECOMBAT_MAIN);
        assertTrue(state.cardInstances().get(giant).tapped());
        assertEquals(2, state.cardInstances().get(giant).counters("glyph"));
        for (int i = 0; i < 6; i++) state = nextTurn(state);
        assertFalse(state.cardInstances().get(giant).tapped());
    }

    @Test
    void glyphOfReincarnationDestroysAndReturns() {
        UUID giant = mine("Hill Giant"), dead = add(t.one, Zone.GRAVEYARD, "Air Elemental"), wall = theirs("Wall of Stone"), glyph = hand(t.two, "Glyph of Reincarnation");
        GameState state = pass(passUntil(blocks(attack(giant), Map.of(wall, giant)), GameStep.POSTCOMBAT_MAIN));
        state = resolve(cast(state, t.two, glyph, wall));
        assertEquals(Set.of(giant, dead), Set.copyOf(sequencer.pendingChoice(state).orElseThrow().options()));
        state = resolve(choose(state, dead));
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
        assertTrue(state.players().get(t.one).battlefield().contains(dead));
    }

    @Test
    void reincarnationReturnsACreatureWhenTheOtherDies() {
        UUID bears = mine("Grizzly Bears"), dead = add(t.one, Zone.GRAVEYARD, "Air Elemental"), spell = hand(t.one, "Reincarnation"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, spell, bears));
        state = resolve(cast(state, t.one, bolt, bears));
        state = resolve(choose(state, dead));
        assertEquals(Zone.BATTLEFIELD, zone(state, dead));
        assertEquals(Zone.GRAVEYARD, zone(state, bears));
    }

    @Test
    void sandalsAreDestroyedWithTheCreature() {
        UUID bears = mine("Grizzly Bears"), sandals = mine("Sandals of Abdallah"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(use(main(), t.one, sandals, bears));
        assertTrue(has(state, bears, "landwalk_island"));
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.one, bolt, bears)), sandals));
    }

    @Test
    void warBargeTakesTheCreatureDown() {
        UUID bears = mine("Grizzly Bears"), barge = mine("War Barge"), shatter = hand(t.one, "Shatter");
        GameState state = resolve(use(main(), t.one, barge, bears));
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.one, shatter, barge)), bears));
    }

    @Test
    void runeswordExilesWhatItsBearerKills() {
        UUID bears = mine("Grizzly Bears"), sword = mine("Runesword"), giant = theirs("Hill Giant");
        GameState state = blocks(attack(bears), Map.of(giant, bears));
        state = resolve(use(state, t.one, sword, bears));
        assertSize(state, bears, 4, 2);
        state = passUntil(state, GameStep.POSTCOMBAT_MAIN);
        assertEquals(Zone.EXILE, zone(state, giant));
        assertEquals(Zone.GRAVEYARD, zone(state, bears));
        assertEquals(Zone.GRAVEYARD, zone(state, sword));
    }

    @Test
    void silhouetteStopsSpellsThatTargetTheCreature() {
        UUID bears = mine("Grizzly Bears"), silhouette = hand(t.one, "Silhouette"), bolt = hand(t.one, "Lightning Bolt"), quake = hand(t.one, "Earthquake");
        GameState state = resolve(cast(main(), t.one, silhouette, bears));
        state = resolve(cast(state, t.one, bolt, bears));
        assertEquals(Zone.BATTLEFIELD, zone(state, bears));
        assertEquals(Zone.GRAVEYARD, zone(resolve(castX(state, t.one, quake, null, 2)), bears));
    }

    @Test
    void guardianAngelCanBeUsedAgainForMana() {
        UUID angel = hand(t.one, "Guardian Angel"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(castX(main(), t.one, angel, t.one.value(), 1));
        state = resolve(granted(state, t.one, angel));
        assertEquals(19, life(resolve(cast(state, t.one, bolt, t.one.value())), t.one));
    }

    // Copies

    @Test
    void forkCopiesASpellAndLeavesNothingBehind() {
        UUID bolt = hand(t.one, "Lightning Bolt"), fork = hand(t.one, "Fork"), bears = theirs("Grizzly Bears");
        GameState before = main(), state = cast(before, t.one, bolt, t.two.value());
        state = resolveTop(cast(state, t.one, fork, state.stack().getLast().objectId()));
        assertEquals(ChoiceKind.NEW_TARGETS, sequencer.pendingChoice(state).orElseThrow().kind());
        state = resolve(choose(state, bears));
        assertEquals(17, life(state, t.two));
        assertEquals(Zone.GRAVEYARD, zone(state, bears));
        assertEquals(before.cardInstances().keySet(), state.cardInstances().keySet());
    }

    @Test
    void chainLightningCanBeSentBack() {
        UUID chain = hand(t.one, "Chain Lightning");
        GameState state = resolve(cast(main(), t.one, chain, t.two.value()));
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        state = answer(state, 1);
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        state = resolve(choose(state, t.one.value()));
        assertEquals(t.one, sequencer.pendingChoice(state).orElseThrow().playerId());
        state = resolve(answer(state, 0));
        assertEquals(17, life(state, t.one));
        assertEquals(17, life(state, t.two));
    }

    @Test
    void danceOfManyAndItsTokenLeaveTogether() {
        UUID giant = theirs("Hill Giant"), dance = hand(t.one, "Dance of Many"), disenchant = hand(t.one, "Disenchant"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, dance, null));
        if (sequencer.pendingChoice(state).isPresent()) state = resolve(choose(state, giant));
        UUID token = tokens(state).getFirst();
        assertSize(state, token, 3, 3);
        assertTrue(state.players().get(t.one).battlefield().contains(token));
        assertEquals(List.of(), tokens(resolve(cast(state, t.one, disenchant, dance))));
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.one, bolt, token)), dance));
    }

    @Test
    void stanggAndHisTwinLeaveTogether() {
        UUID stangg = hand(t.one, "Stangg"), terror = hand(t.one, "Terror"), swords = hand(t.one, "Swords to Plowshares");
        GameState state = resolve(cast(main(), t.one, stangg, null));
        UUID twin = tokens(state).getFirst();
        assertSize(state, twin, 3, 4);
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.one, terror, twin)), stangg));
        assertEquals(List.of(), tokens(resolve(cast(state, t.one, swords, stangg))));
    }

    @Test
    void tetravusTurnsCountersIntoTokensAndBack() {
        UUID tetravus = hand(t.one, "Tetravus");
        GameState state = resolve(cast(main(), t.one, tetravus, null));
        assertSize(state, tetravus, 4, 4);
        state = tetravusUpkeep(nextTurn(nextTurn(state)), 3, 0);
        assertSize(state, tetravus, 1, 1);
        assertEquals(3, tokens(state).size());
        assertTrue(has(state, tokens(state).getFirst(), "flying"));
        state = tetravusUpkeep(nextTurn(nextTurn(state)), 0, 2);
        assertSize(state, tetravus, 3, 3);
        assertEquals(1, tokens(state).size());
    }

    private GameState tetravusUpkeep(GameState given, int counters, int tokens) {
        GameState state = resolve(given);
        while (sequencer.pendingChoice(state).isPresent()) {
            PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
            state = resolve(choice.kind() == ChoiceKind.ORDER_TRIGGERS ? answer(state, 2) : choice.kind() == ChoiceKind.CHOOSE_OPTION ? choose(state, choice.options().get(counters)) : answer(state, tokens));
        }
        return state;
    }

    // Exile with a memory

    @Test
    void safeHavenReturnsWhatItHid() {
        UUID giant = mine("Hill Giant"), haven = mine("Safe Haven");
        GameState state = resolve(use(main(), t.one, haven, giant));
        assertEquals(Zone.EXILE, zone(state, giant));
        state = resolve(nextTurn(nextTurn(state)));
        assertEquals(Zone.EXILE, zone(resolve(answer(state, 0)), giant));
        state = resolve(answer(state, 1));
        assertEquals(Zone.BATTLEFIELD, zone(state, giant));
        assertEquals(Zone.GRAVEYARD, zone(state, haven));
    }

    @Test
    void knowledgeVaultGivesOrLosesTheCards() {
        UUID vault = mine("Knowledge Vault"), giant = hand(t.one, "Hill Giant"), shatter = hand(t.one, "Shatter");
        GameState main = main();
        UUID top = main.players().get(t.one).library().getFirst();
        GameState state = resolve(useKey(main, t.one, vault, "activated:2_tap", null));
        assertEquals(Zone.EXILE, zone(state, top));
        GameState opened = resolve(useKey(state, t.one, vault, "activated:0", null));
        assertEquals(List.of(top), opened.players().get(t.one).hand());
        assertEquals(Zone.GRAVEYARD, zone(opened, giant));
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.one, shatter, vault)), top));
    }

    @Test
    void tawnossCoffinRemembersCountersAndAuras() {
        UUID giant = theirs("Hill Giant"), coffin = mine("Tawnos's Coffin"), strength = hand(t.one, "Holy Strength"), mutation = hand(t.one, "Dwarven Weaponsmith");
        GameState state = resolve(cast(main(), t.one, strength, giant));
        state = Zones.withCard(state, state.cardInstances().get(giant).withCounters("+1/+1", 2));
        assertSize(state, giant, 6, 7);
        state = resolve(use(state, t.one, coffin, giant));
        assertEquals(Zone.EXILE, zone(state, giant));
        assertEquals(Zone.EXILE, zone(state, strength));
        state = nextTurn(nextTurn(state));
        assertEquals(ChoiceKind.KEEP_TAPPED, sequencer.pendingChoice(state).orElseThrow().kind());
        state = resolve(answer(state, 0));
        assertSize(state, giant, 6, 7);
        assertTrue(state.cardInstances().get(giant).tapped());
        assertTrue(state.players().get(t.two).battlefield().contains(giant));
        assertEquals(Zone.HAND, zone(state, mutation));
    }

    /** Scryfall ruling 2007-09-16: a Coffin that leaves before its ability resolves exiles the creature forever. */
    @Test
    void tawnossCoffinDestroyedInResponseExilesForever() {
        UUID triskelion = theirs("Triskelion"), coffin = mine("Tawnos's Coffin"), disenchant = hand(t.one, "Disenchant");
        GameState state = Zones.withCard(main(), main().cardInstances().get(triskelion).withCounters("+1/+1", 3));
        state = resolve(cast(use(state, t.one, coffin, triskelion), t.one, disenchant, coffin));
        assertEquals(Zone.GRAVEYARD, zone(state, coffin));
        assertEquals(Zone.EXILE, zone(state, triskelion));
        state = nextTurn(nextTurn(nextTurn(state)));
        assertEquals(Zone.EXILE, zone(state, triskelion));
    }

    /** The noted counters come in addition to the three that Triskelion always enters with. */
    @Test
    void tawnossCoffinDestroyedLaterGivesTheCreatureBack() {
        UUID triskelion = theirs("Triskelion"), coffin = mine("Tawnos's Coffin"), disenchant = hand(t.one, "Disenchant");
        GameState state = Zones.withCard(main(), main().cardInstances().get(triskelion).withCounters("+1/+1", 2));
        state = resolve(use(state, t.one, coffin, triskelion));
        assertEquals(Zone.EXILE, zone(state, triskelion));
        state = resolve(cast(state, t.one, disenchant, coffin));
        assertTrue(state.players().get(t.two).battlefield().contains(triskelion));
        assertTrue(state.cardInstances().get(triskelion).tapped());
        assertEquals(5, state.cardInstances().get(triskelion).counters("+1/+1"));
    }

    @Test
    void oublietteLetsTheCreatureBackTapped() {
        UUID giant = theirs("Hill Giant"), strength = hand(t.one, "Holy Strength"), oubliette = hand(t.one, "Oubliette"), disenchant = hand(t.one, "Disenchant");
        GameState state = resolve(cast(main(), t.one, strength, giant));
        state = resolve(cast(state, t.one, oubliette, null));
        if (sequencer.pendingChoice(state).isPresent()) state = resolve(choose(state, giant));
        assertNotEquals(Zone.BATTLEFIELD, zone(state, giant));
        long changes = state.cardInstances().get(giant).zoneChangeCount();
        state = resolve(cast(state, t.one, disenchant, oubliette));
        assertEquals(Zone.BATTLEFIELD, zone(state, giant));
        assertTrue(state.cardInstances().get(giant).tapped());
        assertEquals(changes, state.cardInstances().get(giant).zoneChangeCount());
        assertSize(state, giant, 4, 5);
    }

    @Test
    void allHallowsEveComesAfterTwoUpkeeps() {
        UUID eve = hand(t.one, "All Hallow's Eve"), mine = add(t.one, Zone.GRAVEYARD, "Hill Giant"), theirs = add(t.two, Zone.GRAVEYARD, "Grizzly Bears");
        GameState state = resolve(cast(main(), t.one, eve, null));
        assertEquals(2, state.cardInstances().get(eve).counters("scream"));
        state = resolve(nextTurn(nextTurn(state)));
        assertEquals(1, state.cardInstances().get(eve).counters("scream"));
        assertEquals(Zone.GRAVEYARD, zone(state, mine));
        state = resolve(nextTurn(nextTurn(state)));
        assertEquals(Zone.GRAVEYARD, zone(state, eve));
        assertTrue(state.players().get(t.one).battlefield().contains(mine));
        assertTrue(state.players().get(t.two).battlefield().contains(theirs));
    }

    // Draws and discards

    @Test
    void islandSanctuaryTradesADrawForSafety() {
        mine("Island Sanctuary");
        UUID bears = theirs("Grizzly Bears"), air = theirs("Air Elemental");
        GameState upkeep = nextTurn(nextTurn(main()));
        GameState state = answer(untilChoice(upkeep, ChoiceKind.MAY), 1);
        assertEquals(upkeep.players().get(t.one).library().size(), state.players().get(t.one).library().size());
        state = untilChoice(nextTurn(state), ChoiceKind.DECLARE_ATTACKERS);
        assertEquals(List.of(air), sequencer.pendingChoice(state).orElseThrow().options());
        GameState drawn = answer(untilChoice(upkeep, ChoiceKind.MAY), 0);
        assertEquals(upkeep.players().get(t.one).library().size() - 1, drawn.players().get(t.one).library().size());
        assertTrue(sequencer.pendingChoice(untilChoice(nextTurn(drawn), ChoiceKind.DECLARE_ATTACKERS)).orElseThrow().options().contains(bears));
    }

    @Test
    void chainsOfMephistophelesTurnsDrawsIntoDiscards() {
        UUID recall = hand(t.one, "Ancestral Recall");
        mine("Chains of Mephistopheles");
        GameState main = main();
        GameState state = finish(cast(main, t.one, recall, t.one.value()));
        assertEquals(0, state.players().get(t.one).hand().size());
        assertEquals(4, state.players().get(t.one).graveyard().size());
        UUID giant = hand(t.one, "Hill Giant");
        state = finish(cast(main(), t.one, recall, t.one.value()));
        assertEquals(1, state.players().get(t.one).hand().size());
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
        // The normal draw of the turn is not replaced.
        state = passUntil(nextTurn(main()), GameStep.PRECOMBAT_MAIN);
        assertEquals(1, state.players().get(t.two).hand().size());
    }

    @Test
    void libraryOfLengSavesADiscardedCard() {
        theirs("Library of Leng");
        UUID twist = hand(t.one, "Mind Twist"), giant = hand(t.two, "Hill Giant");
        GameState state = resolve(castX(main(), t.one, twist, t.two.value(), 1));
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        assertEquals(giant, resolve(answer(state, 1)).players().get(t.two).library().getFirst());
        assertEquals(Zone.GRAVEYARD, zone(resolve(answer(state, 0)), giant));
    }

    @Test
    void fastingSkipsTheDrawStepOrEnds() {
        UUID fasting = mine("Fasting");
        GameState upkeep = upkeep(), asked = untilChoice(upkeep, ChoiceKind.MAY);
        assertEquals(1, asked.cardInstances().get(fasting).counters("hunger"));
        int library = upkeep.players().get(t.one).library().size();
        GameState fasted = passUntil(answer(asked, 1), GameStep.PRECOMBAT_MAIN), ate = passUntil(answer(asked, 0), GameStep.PRECOMBAT_MAIN);
        assertEquals(22, life(fasted, t.one));
        assertEquals(library, fasted.players().get(t.one).library().size());
        assertEquals(Zone.BATTLEFIELD, zone(fasted, fasting));
        assertEquals(library - 1, ate.players().get(t.one).library().size());
        assertEquals(Zone.GRAVEYARD, zone(ate, fasting));
    }

    @Test
    void sylvanLibraryCostsLifeOrCards() {
        mine("Sylvan Library");
        GameState upkeep = nextTurn(nextTurn(main()));
        int hand = upkeep.players().get(t.one).hand().size();
        GameState asked = answer(untilChoice(upkeep, ChoiceKind.MAY), 1);
        assertEquals(hand + 3, asked.players().get(t.one).hand().size());
        PendingChoice two = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(3, two.options().size());
        assertEquals(2, two.minimum());
        GameState split = answer(asked, 2);
        UUID back = sequencer.pendingChoice(split).orElseThrow().options().getFirst();
        GameState state = finish(choose(split, back));
        assertEquals(16, life(state, t.one));
        assertEquals(back, state.players().get(t.one).library().getFirst());
        assertEquals(hand + 2, state.players().get(t.one).hand().size());
        GameState both = finish(answer(split, 2));
        assertEquals(20, life(both, t.one));
        assertEquals(hand + 1, both.players().get(t.one).hand().size());
    }

    @Test
    void aladdinsLampLooksDeeper() {
        UUID lamp = mine("Aladdin's Lamp"), recall = hand(t.one, "Ancestral Recall");
        GameState main = main();
        List<UUID> library = main.players().get(t.one).library();
        GameState state = resolve(useAt(main, t.one, lamp, 3));
        state = resolve(cast(state, t.one, recall, t.one.value()));
        assertEquals(Set.copyOf(library.subList(0, 3)), Set.copyOf(sequencer.pendingChoice(state).orElseThrow().options()));
        state = resolve(choose(state, library.get(2)));
        assertEquals(Set.of(library.get(2), library.get(3), library.get(4)), Set.copyOf(state.players().get(t.one).hand()));
        assertEquals(Set.of(library.get(0), library.get(1)), Set.copyOf(state.players().get(t.one).library().subList(1, 3)));
    }

    @Test
    void ringOfMarufReplacesADrawWithNothingWithoutASideboard() {
        UUID ring = mine("Ring of Ma'rûf"), recall = hand(t.one, "Ancestral Recall");
        GameState state = resolve(use(main(), t.one, ring, null));
        assertEquals(Zone.EXILE, zone(state, ring));
        assertEquals(2, resolve(cast(state, t.one, recall, t.one.value())).players().get(t.one).hand().size());
    }

    /** Cards outside the game, as {@link GameSetup} puts them there. The table knows them from the bottom of the library. */
    private void sideboard(PlayerId player, String... names) {
        t.library(player, 6);
        for (String name : names) add(player, Zone.LIBRARY, name);
    }

    private GameState outside(GameState state, PlayerId player, String... names) {
        return state.withScheduled(state.scheduled().with(edit -> {
            for (String name : names) edit.facts.add(new Scheduled.Fact(GameSetup.OUTSIDE, player, null, CATALOG.find(name).orElseThrow().oracleId(), 1));
        }));
    }

    @Test
    void ringOfMarufFetchesACardFromTheOwnersSideboard() {
        UUID ring = mine("Ring of Ma'rûf"), recall = hand(t.one, "Ancestral Recall");
        String[] cards = {"Circle of Protection: Red", "Tranquility", "Tranquility"};
        sideboard(t.one, cards);
        sideboard(t.two, "Chaos Orb");
        GameState state = outside(outside(main(), t.one, cards), t.two, "Chaos Orb");
        state = resolve(cast(resolve(use(state, t.one, ring, null)), t.one, recall, t.one.value()));
        PendingChoice asked = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(t.one, asked.playerId());
        assertEquals(Set.of("Circle of Protection: Red", "Tranquility"), Set.copyOf(asked.labels().values()));
        state = resolve(choose(state, option(state, "Tranquility")));
        // One card from outside, and the other two from the library.
        List<UUID> hand = state.players().get(t.one).hand();
        assertEquals(3, hand.size());
        GameState now = state;
        UUID fetched = hand.stream().filter(id -> Effects.definition(now, id).name().equals("Tranquility")).findFirst().orElseThrow();
        assertEquals(t.one, state.cardInstances().get(fetched).ownerId());
        assertEquals(2, state.scheduled().facts(GameSetup.OUTSIDE).stream().filter(fact -> fact.player().equals(t.one)).count());
        assertEquals(2, nextTurn(state).scheduled().facts(GameSetup.OUTSIDE).stream().filter(fact -> fact.player().equals(t.one)).count());
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.one, fetched, null)), fetched));
    }

    // The order of triggers

    @Test
    void aPlayerChoosesTheOrderOfTheirOwnTriggers() {
        UUID djinn = mine("Juzám Djinn"), tablet = mine("Copper Tablet"), rack = theirs("The Rack");
        t.library(t.one, 5);
        GameState asked = sequencer.start(t.state(3, GameStep.UNTAP)).state();
        PendingChoice choice = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(ChoiceKind.ORDER_TRIGGERS, choice.kind());
        assertEquals(t.one, choice.playerId());
        assertEquals(2, choice.options().size());
        for (String first : List.of("Juzám Djinn", "Copper Tablet")) {
            UUID top = choice.options().stream().filter(id -> choice.labels().get(id).startsWith(first + ": At the beginning")).findFirst().orElseThrow();
            UUID other = choice.options().stream().filter(id -> !id.equals(top)).findFirst().orElseThrow();
            GameState state = answerWith(asked, List.of(top, other));
            assertTrue(state.priority().isOpen());
            // The opponent's trigger still goes on the stack last. The first of the others resolves before the second one.
            assertEquals(List.of(rack, first.startsWith("J") ? djinn : tablet, first.startsWith("J") ? tablet : djinn),
                    state.stack().reversed().stream().map(StackObject::sourceCardInstanceId).toList());
        }
        assertThrows(GameRuleViolation.class, () -> answer(asked, 1));
    }

    @Test
    void theSameTriggersAreNotOrdered() {
        mine("Juzám Djinn"); mine("Juzám Djinn"); theirs("The Rack"); theirs("The Rack");
        t.library(t.one, 5);
        GameState state = sequencer.start(t.state(3, GameStep.UNTAP)).state();
        assertTrue(state.priority().isOpen());
        assertEquals(4, state.stack().size());
    }

    @Test
    void twoTriggersOfOneCardCanBeToldApart() {
        UUID tetravus = hand(t.one, "Tetravus");
        GameState state = nextTurn(nextTurn(resolve(cast(main(), t.one, tetravus, null))));
        PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.ORDER_TRIGGERS, choice.kind());
        assertEquals(1, choice.labels().values().stream().filter(label -> label.contains("you may remove any number") && !label.contains("you may exile")).count());
        assertEquals(1, choice.labels().values().stream().filter(label -> label.contains("you may exile any number") && !label.contains("you may remove")).count());
    }

    // Damage

    @Test
    void forcefieldOnlyStopsCombatDamage() {
        UUID wurm = mine("Craw Wurm"), field = theirs("Forcefield");
        GameState state = attack(wurm);
        assertEquals(GameStep.DECLARE_BLOCKERS, state.step());
        state = resolve(use(pass(state), t.two, field, null));
        if (sequencer.pendingChoice(state).isPresent()) state = choose(state, wurm);
        assertEquals(1, state.scheduled().shields().size());
        // Other damage goes through, and leaves the shield.
        GameState burned = Damage.deal(state, sequencer.project(state), wurm, t.one, t.two.value(), 2, false, new ArrayList<>());
        assertEquals(18, life(burned, t.two));
        assertEquals(1, burned.scheduled().shields().size());
        assertEquals(17, life(passUntil(burned, GameStep.POSTCOMBAT_MAIN), t.two));
    }

    @Test
    void pyrotechnicsIsDividedAsThePlayerChooses() {
        UUID pyrotechnics = hand(t.one, "Pyrotechnics"), giant = theirs("Hill Giant"), bears = theirs("Grizzly Bears");
        GameState main = rich(main());
        LegalChoices.LegalAction offered = new LegalChoices(sequencer).actions(main, t.one).stream().filter(action -> action.cardId().equals(pyrotechnics)).findFirst().orElseThrow();
        assertEquals(4, offered.divided());
        ManaPool payment = sequencer.suggestPayment(main, t.one, pyrotechnics, null, 4, 0).orElseThrow();
        GameState state = resolve(sequencer.castSpell(main, t.one, new CastRequest(pyrotechnics, giant, 0, payment, List.of(giant, giant, bears))).state());
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
        assertEquals(1, state.cardInstances().get(bears).markedDamage());
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(main, t.one, new CastRequest(pyrotechnics, giant, 0, payment, List.of(giant, giant, giant, bears))));
    }

    /** CR 107.1c: when damage is divided, "any number" is at least one if possible. */
    @Test
    void fireballNeedsATarget() {
        UUID fireball = hand(t.one, "Fireball");
        assertThrows(GameRuleViolation.class, () -> castX(main(), t.one, fireball, null, 2));
    }

    // Auras that move or bring something back

    @Test
    void animateDeadReturnsTheCreatureAndTakesItAgain() {
        UUID giant = add(t.two, Zone.GRAVEYARD, "Hill Giant"), animate = hand(t.one, "Animate Dead"), disenchant = hand(t.one, "Disenchant");
        GameState state = resolve(cast(main(), t.one, animate, giant));
        assertTrue(state.players().get(t.one).battlefield().contains(giant));
        assertSize(state, giant, 2, 3);
        assertEquals(giant, state.cardInstances().get(animate).attachedTo().instanceId());
        state = resolve(cast(state, t.one, disenchant, animate));
        assertTrue(state.players().get(t.two).graveyard().contains(giant));
    }

    @Test
    void kudzuMovesToANewLand() {
        UUID forest = theirs("Forest"), island = theirs("Island"), kudzu = hand(t.one, "Kudzu");
        GameState state = pass(resolve(cast(main(), t.one, kudzu, forest)));
        state = resolve(sequencer.activateManaAbility(state, t.two, forest, sequencer.manaAbilities(state, forest).getFirst()).state());
        assertEquals(Zone.GRAVEYARD, zone(state, forest));
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        assertEquals(island, resolve(choose(state, island)).cardInstances().get(kudzu).attachedTo().instanceId());
        assertEquals(Zone.GRAVEYARD, zone(resolve(choose(state)), kudzu));
    }

    @Test
    void takklemaggotFindsANewCreatureOrThePlayer() {
        UUID bears = theirs("Grizzly Bears"), giant = theirs("Hill Giant"), maggot = hand(t.one, "Takklemaggot"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, maggot, bears));
        assertSize(resolve(nextTurn(state)), bears, 2, 1);
        state = resolve(cast(state, t.one, bolt, bears));
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        assertEquals(giant, resolve(choose(state, giant)).cardInstances().get(maggot).attachedTo().instanceId());
        GameState alone = resolve(choose(state));
        assertTrue(alone.players().get(t.one).battlefield().contains(maggot));
        alone = resolve(nextTurn(alone));
        assertEquals(19, life(alone, t.two));
        alone = resolve(nextTurn(alone));
        assertEquals(20, life(alone, t.one));
        assertEquals(19, life(alone, t.two));
    }

    @Test
    void relicBindHurtsOrHeals() {
        UUID ring = theirs("Sol Ring"), bind = hand(t.one, "Relic Bind");
        GameState state = pass(resolve(cast(main(), t.one, bind, ring)));
        state = sequencer.activateManaAbility(state, t.two, ring, sequencer.manaAbilities(state, ring).getFirst()).state();
        state = resolve(state);
        assertEquals(t.one, sequencer.pendingChoice(state).orElseThrow().playerId());
        state = resolve(choose(state, t.two.value()));
        assertEquals(19, life(resolve(choose(state, option(state, "Deal 1 damage"))), t.two));
        assertEquals(21, life(resolve(choose(state, option(state, "Gain 1 life"))), t.two));
    }

    @Test
    void equinoxSavesALand() {
        UUID forest = mine("Forest"), island = mine("Island"), equinox = hand(t.one, "Equinox"), rain = hand(t.two, "Stone Rain"), bolt = hand(t.two, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, equinox, forest));
        state = passUntil(nextTurn(state), GameStep.PRECOMBAT_MAIN);
        GameState raining = pass(cast(state, t.two, rain, island));
        raining = resolve(use(raining, t.one, forest, raining.stack().getLast().objectId()));
        assertEquals(Zone.BATTLEFIELD, zone(raining, island));
        GameState bolted = pass(cast(state, t.two, bolt, t.one.value()));
        assertEquals(17, life(resolve(use(bolted, t.one, forest, bolted.stack().getLast().objectId())), t.one));
    }

    @Test
    void imprisonStopsAbilitiesAndAttacks() {
        UUID tim = theirs("Prodigal Sorcerer"), imprison = hand(t.one, "Imprison");
        GameState main = passUntil(nextTurn(resolve(cast(main(), t.one, imprison, tim))), GameStep.PRECOMBAT_MAIN);
        GameState state = resolve(use(main, t.two, tim, t.one.value()));
        assertEquals(t.one, sequencer.pendingChoice(state).orElseThrow().playerId());
        assertEquals(20, life(resolve(answer(state, 1)), t.one));
        GameState refused = resolve(answer(state, 0));
        assertEquals(19, life(refused, t.one));
        assertEquals(Zone.GRAVEYARD, zone(refused, imprison));
        state = resolve(rich(attackers(main, tim)));
        assertEquals(t.one, sequencer.pendingChoice(state).orElseThrow().playerId());
        assertEquals(20, life(passUntil(resolve(answer(state, 1)), GameStep.POSTCOMBAT_MAIN), t.one));
        assertEquals(19, life(passUntil(resolve(answer(state, 0)), GameStep.POSTCOMBAT_MAIN), t.one));
    }

    @Test
    void enchantmentAlterationMovesAnAura() {
        UUID bears = mine("Grizzly Bears"), giant = mine("Hill Giant"), forest = mine("Forest"), strength = hand(t.one, "Holy Strength"), alteration = hand(t.one, "Enchantment Alteration");
        theirs("Air Elemental");
        GameState state = resolve(cast(main(), t.one, strength, bears));
        state = resolve(cast(state, t.one, alteration, strength));
        assertFalse(sequencer.pendingChoice(state).orElseThrow().options().contains(forest));
        state = resolve(choose(state, giant));
        assertSize(state, giant, 4, 5);
        assertSize(state, bears, 2, 2);
    }

    @Test
    void removeEnchantmentsReturnsYoursAndDestroysOthers() {
        UUID bears = mine("Grizzly Bears"), moon = mine("Bad Moon"), theirMoon = theirs("Bad Moon"), strength = hand(t.one, "Holy Strength"),
                weakness = hand(t.two, "Weakness"), remove = hand(t.one, "Remove Enchantments");
        GameState state = resolve(cast(main(), t.one, strength, bears));
        state = resolve(cast(passUntil(nextTurn(state), GameStep.PRECOMBAT_MAIN), t.two, weakness, bears));
        state = resolve(cast(pass(state), t.one, remove, null));
        assertEquals(Zone.HAND, zone(state, moon));
        assertEquals(Zone.HAND, zone(state, strength));
        assertEquals(Zone.GRAVEYARD, zone(state, weakness));
        assertEquals(Zone.BATTLEFIELD, zone(state, theirMoon));
    }

    // Other spells

    @Test
    void pyrotechnicsCanBeDividedBackdraftedAndReverberated() {
        UUID pyro = hand(t.one, "Pyrotechnics"), giant = theirs("Hill Giant"), backdraft = hand(t.two, "Backdraft"), reverberation = hand(t.two, "Reverberation");
        GameState cast = pass(castAt(main(), t.one, pyro, 0, t.two.value(), giant));
        GameState state = resolve(cast);
        assertEquals(18, life(state, t.two));
        assertEquals(2, state.cardInstances().get(giant).markedDamage());
        GameState drafted = finishWith(cast(pass(state), t.two, backdraft, null), 1);
        assertEquals(18, life(drafted, t.one));
        GameState returned = resolve(cast(cast, t.two, reverberation, cast.stack().getLast().objectId()));
        assertEquals(16, life(returned, t.one));
        assertEquals(20, life(returned, t.two));
    }

    @Test
    void bloodOfTheMartyrMovesTheDamage() {
        UUID blood = hand(t.one, "Blood of the Martyr"), bears = mine("Grizzly Bears"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, blood, null));
        state = finishWith(cast(state, t.one, bolt, bears), 1);
        assertEquals(17, life(state, t.one));
        assertEquals(Zone.BATTLEFIELD, zone(state, bears));
    }

    @Test
    void channelTurnsLifeIntoManaForOneTurn() {
        UUID channel = hand(t.one, "Channel");
        GameState state = empty(resolve(cast(main(), t.one, channel, null)), t.one);
        for (int i = 0; i < 3; i++) state = grantedFor(state, t.one, channel);
        assertEquals(17, life(state, t.one));
        assertEquals(3, state.players().get(t.one).manaPool().colorless());
        GameState later = nextTurn(state);
        assertTrue(new LegalChoices(sequencer).actions(later, later.priority().playerWithPriority().orElseThrow()).stream().noneMatch(action -> action.cardId().equals(channel)));
    }

    @Test
    void cleansingAsksBothPlayersToPay() {
        UUID cleansing = hand(t.one, "Cleansing"), forest = mine("Forest"), island = mine("Island"), swamp = theirs("Swamp"), mountain = theirs("Mountain");
        GameState state = resolve(cast(main(), t.one, cleansing, null));
        assertEquals(t.one, sequencer.pendingChoice(state).orElseThrow().playerId());
        state = choose(state, forest);
        assertEquals(Set.of(island, swamp, mountain), Set.copyOf(sequencer.pendingChoice(state).orElseThrow().options()));
        state = resolve(choose(state, swamp));
        assertEquals(List.of(Zone.BATTLEFIELD, Zone.GRAVEYARD, Zone.BATTLEFIELD, Zone.GRAVEYARD),
                java.util.stream.Stream.of(forest, island, swamp, mountain).map(state.cardInstances()::get).map(CardInstance::zone).toList());
        assertEquals(19, life(state, t.one));
        assertEquals(19, life(state, t.two));
    }

    @Test
    void drafnasRestorationPutsArtifactsOnTop() {
        UUID ring = add(t.two, Zone.GRAVEYARD, "Sol Ring"), mox = add(t.two, Zone.GRAVEYARD, "Mox Pearl"), other = add(t.one, Zone.GRAVEYARD, "Mox Jet"), drafna = hand(t.one, "Drafna's Restoration");
        GameState main = main();
        GameState state = finish(castAt(main, t.one, drafna, 0, ring, mox));
        assertEquals(Set.of(ring, mox), Set.copyOf(state.players().get(t.two).library().subList(0, 2)));
        assertThrows(GameRuleViolation.class, () -> castAt(main, t.one, drafna, 0, ring, other));
    }

    @Test
    void drainPowerTakesTheMana() {
        UUID drain = hand(t.one, "Drain Power"), forest = theirs("Forest"), island = theirs("Island");
        GameState state = finish(castOnly(empty(main(), t.two), t.one, drain, t.two.value()));
        assertTrue(state.cardInstances().get(forest).tapped() && state.cardInstances().get(island).tapped());
        assertEquals(10, state.players().get(t.one).manaPool().green());
        assertEquals(0, state.players().get(t.two).manaPool().total());
    }

    @Test
    void eurekaGoesOnUntilBothStop() {
        UUID eureka = hand(t.one, "Eureka"), giant = hand(t.one, "Hill Giant"), strength = hand(t.one, "Holy Strength"), bears = hand(t.two, "Grizzly Bears"), bolt = hand(t.two, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, eureka, null));
        state = choose(state, giant);
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        assertEquals(List.of(bears), sequencer.pendingChoice(state).orElseThrow().options());
        state = choose(state, bears);
        state = choose(state, strength);
        state = finish(choose(state, giant));
        assertSize(state, giant, 4, 5);
        assertEquals(Zone.BATTLEFIELD, zone(state, bears));
        assertEquals(Zone.HAND, zone(state, bolt));
        assertEquals(Zone.GRAVEYARD, zone(state, eureka));
    }

    @Test
    void juxtaposeSwapsTheGreatest() {
        UUID giant = mine("Hill Giant"), bears = mine("Grizzly Bears"), air = theirs("Air Elemental"), ring = mine("Sol Ring"), juxtapose = hand(t.one, "Juxtapose");
        GameState state = finish(cast(main(), t.one, juxtapose, t.two.value()));
        assertEquals(t.one, controller(state, air));
        assertEquals(t.two, controller(state, giant));
        assertEquals(t.one, controller(state, bears));
        assertEquals(t.one, controller(state, ring));
    }

    @Test
    void psychicPurgePunishesTheOneWhoMadeYouDiscard() {
        UUID twist = hand(t.one, "Mind Twist");
        hand(t.two, "Psychic Purge");
        GameState state = resolve(castX(main(), t.one, twist, t.two.value(), 1));
        assertEquals(15, life(state, t.one));
        assertEquals(20, life(state, t.two));
    }

    @Test
    void transmuteArtifactAsksForTheDifference() {
        UUID ring = mine("Sol Ring"), icy = add(t.one, Zone.LIBRARY, "Icy Manipulator"), transmute = hand(t.one, "Transmute Artifact");
        GameState state = resolve(cast(main(), t.one, transmute, null));
        assertEquals(List.of(icy), sequencer.pendingChoice(state).orElseThrow().options());
        state = choose(state, icy);
        assertEquals(ChoiceKind.PAY_COST, sequencer.pendingChoice(state).orElseThrow().kind());
        assertEquals(Zone.BATTLEFIELD, zone(finishWith(answer(state, 1), 1), icy));
        assertEquals(Zone.GRAVEYARD, zone(finish(answer(state, 0)), icy));
        assertEquals(Zone.GRAVEYARD, zone(state, ring));
    }

    // Other permanents

    @Test
    void landEquilibriumMakesTheOpponentSacrifice() {
        mine("Land Equilibrium");
        UUID forest = hand(t.two, "Forest"), island = theirs("Island");
        GameState state = sequencer.playLand(passUntil(nextTurn(main()), GameStep.PRECOMBAT_MAIN), t.two, forest).state();
        assertEquals(Set.of(forest, island), Set.copyOf(sequencer.pendingChoice(state).orElseThrow().options()));
        state = choose(state, island);
        assertEquals(Zone.BATTLEFIELD, zone(state, forest));
        assertEquals(Zone.GRAVEYARD, zone(state, island));
    }

    @Test
    void seasonOfTheWitchKillsTheLazy() {
        UUID season = mine("Season of the Witch"), bears = mine("Grizzly Bears"), giant = mine("Hill Giant"), wall = mine("Wall of Stone"), other = theirs("Grizzly Bears");
        GameState upkeep = resolve(upkeep());
        assertEquals(18, life(resolve(answer(upkeep, 1)), t.one));
        assertEquals(Zone.GRAVEYARD, zone(resolve(answer(upkeep, 0)), season));
        GameState state = resolve(passUntil(attackFrom(resolve(answer(upkeep, 1)), giant), GameStep.END_STEP));
        assertEquals(List.of(Zone.GRAVEYARD, Zone.BATTLEFIELD, Zone.BATTLEFIELD, Zone.BATTLEFIELD),
                java.util.stream.Stream.of(bears, giant, wall, other).map(state.cardInstances()::get).map(CardInstance::zone).toList());
    }

    @Test
    void wormsOfTheEarthStopLandsUntilSomebodyPays() {
        UUID worms = mine("Worms of the Earth"), forest = hand(t.one, "Forest");
        theirs("Island"); theirs("Swamp");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> sequencer.playLand(main, t.one, forest));
        GameState state = resolve(nextTurn(main));
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        GameState kept = finish(state);
        assertEquals(Zone.BATTLEFIELD, zone(kept, worms));
        GameState hurt = finish(choose(state, option(state, "Take 5 damage")));
        assertEquals(15, life(hurt, t.two));
        assertEquals(Zone.GRAVEYARD, zone(hurt, worms));
        GameState poor = finish(choose(state, option(state, "Sacrifice two lands")));
        assertEquals(0, lands(poor, t.two));
        assertEquals(Zone.GRAVEYARD, zone(poor, worms));
    }

    @Test
    void cyclopeanTombMiresLandsAndLetsThemGoLater() {
        UUID tomb = mine("Cyclopean Tomb"), forest = theirs("Forest"), shatter = hand(t.one, "Shatter");
        GameState state = resolve(use(nextTurn(nextTurn(main())), t.one, tomb, forest));
        assertEquals(Set.of("Swamp"), sequencer.project(state).characteristics(forest).subtypes());
        state = resolve(cast(state, t.one, shatter, tomb));
        assertEquals(Set.of("Swamp"), sequencer.project(state).characteristics(forest).subtypes());
        state = finishWith(nextTurn(nextTurn(state)), 1);
        assertEquals(Set.of("Forest"), sequencer.project(state).characteristics(forest).subtypes());
    }

    @Test
    void gauntletsOfChaosExchangeAndDestroyAuras() {
        UUID gauntlets = mine("Gauntlets of Chaos"), bears = mine("Grizzly Bears"), air = theirs("Air Elemental"), forest = theirs("Forest"), strength = hand(t.one, "Holy Strength");
        GameState state = resolve(cast(main(), t.one, strength, bears));
        GameState ready = state;
        assertThrows(GameRuleViolation.class, () -> useAt(ready, t.one, gauntlets, 0, bears, forest));
        state = resolve(useAt(state, t.one, gauntlets, 0, bears, air));
        assertEquals(t.one, controller(state, air));
        assertEquals(t.two, controller(state, bears));
        assertEquals(Zone.GRAVEYARD, zone(state, strength));
    }

    @Test
    void golgothianSylexFindsAntiquities() {
        UUID sylex = mine("Golgothian Sylex"), factory = theirs("Mishra's Factory"), ring = theirs("Sol Ring");
        GameState state = resolve(use(main(), t.one, sylex, null));
        assertEquals(List.of(Zone.GRAVEYARD, Zone.GRAVEYARD, Zone.BATTLEFIELD), List.of(zone(state, sylex), zone(state, factory), zone(state, ring)));
    }

    @Test
    void novaPentacleSendsTheDamageToACreatureTheOpponentChooses() {
        UUID pentacle = mine("Nova Pentacle"), bears = theirs("Grizzly Bears"), giant = theirs("Hill Giant"), bolt = hand(t.two, "Lightning Bolt");
        GameState state = pass(cast(pass(main()), t.two, bolt, t.one.value()));
        state = choose(resolveTop(use(state, t.one, pentacle, null)), bolt);
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        assertEquals(Set.of(bears, giant), Set.copyOf(sequencer.pendingChoice(state).orElseThrow().options()));
        state = resolve(choose(state, bears));
        assertEquals(20, life(state, t.one));
        assertEquals(Zone.GRAVEYARD, zone(state, bears));
    }

    @Test
    void reflectingMirrorTurnsASpellAround() {
        UUID mirror = mine("Reflecting Mirror"), bolt = hand(t.two, "Lightning Bolt");
        GameState state = pass(cast(pass(main()), t.two, bolt, t.one.value()));
        UUID spell = state.stack().getLast().objectId();
        state = resolve(useAt(state, t.one, mirror, 2, spell));
        assertEquals(20, life(state, t.one));
        assertEquals(17, life(state, t.two));
    }

    @Test
    void swordOfTheAgesThrowsTheCreatures() {
        UUID sword = mine("Sword of the Ages"), bears = mine("Grizzly Bears"), giant = mine("Hill Giant"), stays = mine("Gray Ogre");
        GameState state = use(main(), t.one, sword, t.two.value());
        assertEquals(ChoiceKind.CHOOSE_COST, sequencer.pendingChoice(state).orElseThrow().kind());
        state = resolve(choose(state, bears, giant));
        assertEquals(15, life(state, t.two));
        assertEquals(List.of(Zone.EXILE, Zone.EXILE, Zone.EXILE, Zone.BATTLEFIELD), List.of(zone(state, sword), zone(state, bears), zone(state, giant), zone(state, stays)));
    }

    @Test
    void timeVaultTradesTurns() {
        UUID vault = mine("Time Vault");
        GameState state = nextTurn(resolve(use(main(), t.one, vault, null)));
        assertEquals(t.one, state.activePlayerId());
        assertTrue(state.cardInstances().get(vault).tapped());
        state = nextTurn(state);
        assertEquals(t.two, state.activePlayerId());
        state = untilChoice(state, ChoiceKind.MAY);
        GameState kept = answer(state, 0), skipped = answer(state, 1);
        assertEquals(t.one, kept.activePlayerId());
        assertTrue(kept.cardInstances().get(vault).tapped());
        assertEquals(t.two, skipped.activePlayerId());
        assertFalse(skipped.cardInstances().get(vault).tapped());
    }

    @Test
    void timeVaultInTheTurnOfTheOpponentGivesTwoTurnsInARow() {
        UUID vault = mine("Time Vault");
        GameState state = nextTurn(main());
        assertEquals(t.two, state.activePlayerId());
        state = passUntil(state, GameStep.UPKEEP);
        while (!state.priority().playerWithPriority().orElseThrow().equals(t.one)) state = pass(state);
        state = untilChoice(resolve(use(state, t.one, vault, null)), ChoiceKind.MAY);
        assertEquals(t.two, state.activePlayerId());
        // Whoever skips the extra turn still has the regular one, and then it is the opponent's turn again.
        GameState onlyRegular = answer(state, 1);
        assertEquals(List.of(t.one, t.two), List.of(onlyRegular.activePlayerId(), nextTurn(onlyRegular).activePlayerId()));
        // The extra turn, and then the regular turn, which can be skipped as well.
        state = answer(state, 0);
        assertEquals(t.one, state.activePlayerId());
        int extra = state.turnNumber();
        state = untilChoice(state, ChoiceKind.MAY);
        GameState kept = answer(state, 0), skipped = answer(state, 1);
        assertEquals(List.of(t.one, t.two), List.of(kept.activePlayerId(), skipped.activePlayerId()));
        assertEquals(List.of(extra + 1, extra + 1), List.of(kept.turnNumber(), skipped.turnNumber()));
        assertEquals(t.two, nextTurn(kept).activePlayerId());
    }

    @Test
    void voodooDollNeedsItsPins() {
        UUID doll = mine("Voodoo Doll");
        GameState state = resolve(upkeep());
        assertEquals(1, state.cardInstances().get(doll).counters("pin"));
        assertEquals(19, life(resolve(use(state, t.one, doll, t.two.value())), t.two));
        state = passUntil(state, GameStep.END_STEP);
        state = resolve(state);
        assertEquals(19, life(state, t.one));
        assertEquals(Zone.GRAVEYARD, zone(state, doll));
    }

    @Test
    void wandOfIthAsksForLife() {
        UUID wand = mine("Wand of Ith"), giant = hand(t.two, "Hill Giant");
        GameState state = resolve(use(main(), t.one, wand, t.two.value()));
        assertEquals(t.two, sequencer.pendingChoice(state).orElseThrow().playerId());
        GameState paid = resolve(answer(state, 1)), lost = resolve(answer(state, 0));
        assertEquals(16, life(paid, t.two));
        assertEquals(Zone.HAND, zone(paid, giant));
        assertEquals(20, life(lost, t.two));
        assertEquals(Zone.GRAVEYARD, zone(lost, giant));
    }

    @Test
    void bronzeHorseIgnoresSpellsWhileItHasCompany() {
        UUID horse = mine("Bronze Horse"), bolt = hand(t.one, "Lightning Bolt");
        assertEquals(3, resolve(cast(main(), t.one, bolt, horse)).cardInstances().get(horse).markedDamage());
        mine("Grizzly Bears");
        assertEquals(0, resolve(cast(main(), t.one, bolt, horse)).cardInstances().get(horse).markedDamage());
    }

    @Test
    void firestormPhoenixComesBackButHasToWait() {
        UUID phoenix = mine("Firestorm Phoenix"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, bolt, phoenix));
        assertEquals(Zone.HAND, zone(state, phoenix));
        GameState now = state;
        assertThrows(GameRuleViolation.class, () -> cast(now, t.one, phoenix, null));
        state = passUntil(nextTurn(nextTurn(state)), GameStep.PRECOMBAT_MAIN);
        assertEquals(Zone.BATTLEFIELD, zone(resolve(cast(state, t.one, phoenix, null)), phoenix));
    }

    @Test
    void frankensteinsMonsterIsBuiltFromTheGraveyard() {
        UUID monster = hand(t.one, "Frankenstein's Monster"), giant = add(t.one, Zone.GRAVEYARD, "Hill Giant"), bears = add(t.one, Zone.GRAVEYARD, "Grizzly Bears");
        assertEquals(Zone.GRAVEYARD, zone(finish(castX(main(), t.one, monster, null, 3)), monster));
        GameState state = resolve(castX(main(), t.one, monster, null, 2));
        if (sequencer.pendingChoice(state).orElseThrow().kind() == ChoiceKind.CHOOSE_CARDS) state = answer(state, 2);
        assertEquals(List.of(Zone.EXILE, Zone.EXILE), List.of(zone(state, giant), zone(state, bears)));
        // One counter of +2/+0, no +1/+1, and the rest is +0/+2.
        state = choose(state, sequencer.pendingChoice(state).orElseThrow().options().get(1));
        state = finish(choose(state, sequencer.pendingChoice(state).orElseThrow().options().getFirst()));
        assertSize(state, monster, 2, 3);
    }

    @Test
    void namelessRaceIsAsBigAsTheLifePaid() {
        UUID race = hand(t.one, "Nameless Race");
        theirs("Savannah Lions"); theirs("Serra Angel"); add(t.two, Zone.GRAVEYARD, "Disenchant");
        GameState state = resolve(cast(main(), t.one, race, null));
        List<UUID> numbers = sequencer.pendingChoice(state).orElseThrow().options();
        assertEquals(4, numbers.size());
        state = resolve(choose(state, numbers.get(3)));
        assertSize(state, race, 3, 3);
        assertEquals(17, life(state, t.one));
    }

    @Test
    void nebuchadnezzarAndPetraSphinxNameCards() {
        UUID king = mine("Nebuchadnezzar"), sphinx = mine("Petra Sphinx"), giant = hand(t.two, "Hill Giant"), second = hand(t.two, "Hill Giant");
        GameState main = main();
        GameState state = resolve(useAt(main, t.one, king, 2, t.two.value()));
        state = resolve(choose(state, option(state, "Hill Giant")));
        assertEquals(List.of(Zone.GRAVEYARD, Zone.GRAVEYARD), List.of(zone(state, giant), zone(state, second)));
        UUID top = main.players().get(t.one).library().getFirst();
        state = resolve(use(main, t.one, sphinx, t.one.value()));
        GameState wrong = resolve(choose(state, option(state, "Hill Giant")));
        assertEquals(Zone.GRAVEYARD, zone(wrong, top));
    }

    @Test
    void netherShadowRisesUnderThreeCreatures() {
        UUID shadow = add(t.one, Zone.GRAVEYARD, "Nether Shadow");
        for (int i = 0; i < 2; i++) add(t.one, Zone.GRAVEYARD, "Hill Giant");
        assertTrue(sequencer.pendingChoice(resolve(nextTurn(nextTurn(main())))).isEmpty());
        add(t.one, Zone.GRAVEYARD, "Grizzly Bears");
        GameState state = resolve(nextTurn(nextTurn(main())));
        assertEquals(Zone.BATTLEFIELD, zone(resolve(answer(state, 1)), shadow));
    }

    @Test
    void personalIncarnationSharesDamageAndGrief() {
        UUID avatar = mine("Personal Incarnation"), bolt = hand(t.one, "Lightning Bolt"), wrath = hand(t.one, "Wrath of God");
        GameState state = resolve(use(resolve(use(main(), t.one, avatar, null)), t.one, avatar, null));
        state = resolve(cast(state, t.one, bolt, avatar));
        assertEquals(1, state.cardInstances().get(avatar).markedDamage());
        assertEquals(18, life(state, t.one));
        assertEquals(9, life(resolve(cast(state, t.one, wrath, null)), t.one));
    }

    @Test
    void goblinArtisansDrawOrCounter() {
        UUID artisans = mine("Goblin Artisans"), ring = hand(t.one, "Sol Ring");
        GameState cast = cast(main(), t.one, ring, null);
        Set<String> results = new TreeSet<>();
        for (int i = 0; i < 40; i++) {
            GameState state = resolve(use(cast, t.one, artisans, cast.stack().getLast().objectId()));
            results.add(state.players().get(t.one).hand().size() + " " + zone(state, ring));
        }
        assertEquals(Set.of("0 GRAVEYARD", "1 BATTLEFIELD"), results);
    }

    // Helpers

    private GameState attackInBand(GameState main, UUID... band) {
        GameState state = untilChoice(main, ChoiceKind.DECLARE_ATTACKERS);
        state = sequencer.declareAttackers(state, t.one, List.of(band), List.of(List.of(band))).state();
        while (state.step() == GameStep.DECLARE_ATTACKERS) state = onwards(state);
        return state;
    }

    /** Stops in the declare attackers step, with the attack triggers on the stack. */
    private GameState attackers(GameState main, UUID... attackers) {
        GameState state = untilChoice(main, ChoiceKind.DECLARE_ATTACKERS);
        return sequencer.choose(state, state.activePlayerId(), List.of(attackers)).state();
    }

    private GameState untilChoice(GameState state, ChoiceKind kind) {
        GameState next = state;
        for (int i = 0; i < 200; i++) {
            if (sequencer.pendingChoice(next).filter(choice -> choice.kind() == kind).isPresent()) return next;
            next = onwards(next);
        }
        throw new AssertionError("Nobody was asked about " + kind);
    }

    /** Resolves everything, and answers every question with as little as possible. */
    private GameState finish(GameState state) { return finishWith(state, 0); }

    private GameState finishWith(GameState state, int count) {
        GameState next = resolve(state);
        for (int i = 0; sequencer.pendingChoice(next).filter(choice -> choice.kind() != ChoiceKind.DECLARE_ATTACKERS).isPresent() && !next.stack().isEmpty(); i++) {
            assertTrue(i < 100, "Never finished");
            PendingChoice choice = sequencer.pendingChoice(next).orElseThrow();
            next = resolve(answer(next, Math.max(choice.minimum(), Math.min(count, Math.min(choice.maximum(), choice.options().size())))));
        }
        return next;
    }

    private GameState castAt(GameState state, PlayerId player, UUID card, int x, UUID... targets) {
        GameState paid = rich(state);
        ManaPool payment = sequencer.suggestPayment(paid, player, card, null, targets.length, x).orElseThrow();
        List<UUID> all = List.of(targets);
        return sequencer.castSpell(paid, player, new CastRequest(card, all.getFirst(), x, payment, all.subList(1, all.size()), null)).state();
    }

    /** Uses the only ability that takes these targets. */
    private GameState useAt(GameState state, PlayerId player, UUID permanent, int x, UUID... targets) {
        GameState paid = rich(state);
        String key = sequencer.project(paid).characteristics(permanent).abilities().stream().filter(one -> one.startsWith("activated:")).findFirst().orElseThrow();
        return sequencer.activateAbility(paid, player, permanent, key, List.of(targets), x).state();
    }

    /** Uses what a spell lets the player do for the rest of the turn. */
    private GameState granted(GameState state, PlayerId player, UUID card) { return grantedFor(rich(state), player, card); }

    private GameState grantedFor(GameState state, PlayerId player, UUID card) {
        var action = new LegalChoices(sequencer).actions(state, player).stream().filter(one -> one.cardId().equals(card)).findFirst().orElseThrow();
        return sequencer.activateAbility(state, player, card, action.ability(), action.targets(), 0).state();
    }

    private GameState useKey(GameState state, PlayerId player, UUID permanent, String start, UUID target) {
        String key = sequencer.project(state).characteristics(permanent).abilities().stream().filter(one -> one.startsWith(start)).findFirst().orElseThrow();
        return sequencer.activateAbility(rich(state), player, permanent, key, target).state();
    }

    /** The upkeep of the first player's second turn, with everything on the table since before. */
    private GameState upkeep() {
        t.library(t.one, 6);
        t.library(t.two, 6);
        return rich(sequencer.start(t.state(3, GameStep.UNTAP)).state());
    }

    private UUID option(GameState state, String label) {
        return sequencer.pendingChoice(state).orElseThrow().labels().entrySet().stream().filter(entry -> entry.getValue().equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError("No option " + label)).getKey();
    }

    private boolean has(GameState state, UUID permanent, String ability) { return sequencer.project(state).characteristics(permanent).abilities().contains(ability); }

    private PlayerId controller(GameState state, UUID permanent) { return sequencer.project(state).characteristics(permanent).controllerId(); }

    private long lands(GameState state, PlayerId player) {
        return state.players().get(player).battlefield().stream().filter(id -> sequencer.project(state).characteristics(id).isLand()).count();
    }

    private static CardObjectReference ref(GameState state, UUID card) { return state.cardInstances().get(card).objectReference(); }
}
