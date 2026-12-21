package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** One test for each kind of rule in the cards that need choices, counters, delayed effects and other steps. */
class MoreCardsRulesTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private final RulesSequencer sequencer = new RulesSequencer(new Random(5));
    private final TestTable t = new TestTable();

    // Choices while resolving

    @Test
    void forceSpikeAsksTheControllerToPay() {
        UUID giant = hand(t.one, "Hill Giant"), spike = hand(t.two, "Force Spike");
        GameState onStack = cast(main(), t.one, giant, null);
        GameState spiked = cast(pass(onStack), t.two, spike, onStack.stack().getLast().objectId());
        PendingChoice pay = sequencer.pendingChoice(resolve(spiked)).orElseThrow();
        assertEquals(t.one, pay.playerId());
        assertEquals(Zone.BATTLEFIELD, zone(resolve(answer(resolve(spiked), 1)), giant));
        assertEquals(Zone.GRAVEYARD, zone(resolve(answer(resolve(spiked), 0)), giant));
    }

    @Test
    void forceSpikeCountersWhenNothingCanBePaid() {
        UUID giant = hand(t.one, "Hill Giant"), spike = hand(t.two, "Force Spike");
        GameState onStack = empty(cast(main(), t.one, giant, null), t.one);
        GameState state = resolve(castOnly(pass(onStack), t.two, spike, onStack.stack().getLast().objectId()));
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
    }

    @Test
    void circleOfProtectionPreventsOneChosenSource() {
        UUID circle = mine("Circle of Protection: Red"), giant = theirs("Hill Giant"), bolt = hand(t.two, "Lightning Bolt");
        theirs("Grizzly Bears");
        GameState state = pass(main());
        state = pass(cast(state, t.two, bolt, t.one.value()));
        // Now the first player has priority with the bolt on the stack.
        GameState asked = resolveTop(use(state, t.one, circle, null));
        PendingChoice source = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(ChoiceKind.CHOOSE_SOURCE, source.kind());
        assertEquals(Set.of(bolt, giant), Set.copyOf(source.options()));
        assertEquals(20, life(resolve(choose(asked, bolt)), t.one));
        assertEquals(17, life(resolve(choose(asked, giant)), t.one));
    }

    @Test
    void aBasaltMonolithStaysTappedAndCanBeUntapped() {
        UUID monolith = mine("Basalt Monolith");
        GameState state = main();
        ManaAbility mana = sequencer.manaAbilities(state, monolith).getFirst();
        state = sequencer.activateManaAbility(state, t.one, monolith, mana).state();
        GameState later = nextTurn(nextTurn(state));
        assertTrue(later.cardInstances().get(monolith).tapped());
        assertFalse(resolve(use(state, t.one, monolith, null)).cardInstances().get(monolith).tapped());
    }

    @Test
    void landTaxFetchesBasicLandsWhenTheOpponentHasMore() {
        mine("Land Tax"); theirs("Island"); theirs("Island");
        t.library(t.one, 12);
        t.library(t.two, 12);
        GameState state = sequencer.start(t.state(3, GameStep.UNTAP)).state();
        state = answer(resolve(state), 1);
        PendingChoice search = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(0, search.minimum());
        assertEquals(3, search.maximum());
        state = resolve(answer(state, 3));
        assertEquals(3, state.players().get(t.one).hand().size());
        assertEquals(9, state.players().get(t.one).library().size());
    }

    @Test
    void celestialPrismMakesTheChosenColorWithoutTheStack() {
        UUID prism = mine("Celestial Prism");
        GameState asked = use(main(), t.one, prism, null);
        PendingChoice color = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(ChoiceKind.CHOOSE_OPTION, color.kind());
        UUID red = color.labels().entrySet().stream().filter(entry -> entry.getValue().equals("red")).findFirst().orElseThrow().getKey();
        GameState state = choose(asked, red);
        assertTrue(state.stack().isEmpty());
        assertEquals(10, state.players().get(t.one).manaPool().red());
    }

    @Test
    void disruptingScepterLetsTheOpponentChoose() {
        UUID scepter = mine("Disrupting Scepter"), giant = hand(t.two, "Hill Giant"), bears = hand(t.two, "Grizzly Bears");
        GameState asked = resolve(use(main(), t.one, scepter, t.two.value()));
        assertEquals(t.two, sequencer.pendingChoice(asked).orElseThrow().playerId());
        GameState state = choose(asked, bears);
        assertEquals(Zone.GRAVEYARD, zone(state, bears));
        assertEquals(Zone.HAND, zone(state, giant));
    }

    // Triggers

    @Test
    void aBasiliskKillsAtEndOfCombat() {
        UUID basilisk = mine("Thicket Basilisk"), giant = theirs("Hill Giant"), wall = theirs("Wall of Stone");
        GameState state = blocks(attack(basilisk), Map.of(giant, basilisk, wall, basilisk));
        state = resolve(state);
        state = passUntil(state, GameStep.END_COMBAT);
        state = resolve(state);
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
        assertEquals(Zone.BATTLEFIELD, zone(state, wall));
    }

    @Test
    void nevinyrralsDiskDestroysEverythingButLands() {
        UUID disk = mine("Nevinyrral's Disk"), land = mine("Island"), giant = theirs("Hill Giant"), moon = mine("Bad Moon");
        GameState state = resolve(use(main(), t.one, disk, null));
        for (UUID gone : List.of(disk, giant, moon)) assertEquals(Zone.GRAVEYARD, zone(state, gone));
        assertEquals(Zone.BATTLEFIELD, zone(state, land));
        UUID second = hand(t.one, "Nevinyrral's Disk");
        GameState cast = resolve(cast(main(), t.one, second, null));
        assertTrue(cast.cardInstances().get(second).tapped());
    }

    @Test
    void lordOfThePitEatsAnotherCreatureOrItsController() {
        UUID lord = mine("Lord of the Pit"), giant = mine("Hill Giant");
        t.library(t.one, 5);
        t.library(t.two, 5);
        GameState state = resolve(sequencer.start(t.state(3, GameStep.UNTAP)).state());
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
        assertEquals(Zone.BATTLEFIELD, zone(state, lord));
        assertEquals(20, life(state, t.one));
        state = nextTurn(nextTurn(state));
        state = resolve(passUntil(state, GameStep.UPKEEP));
        assertEquals(13, life(state, t.one));
    }

    @Test
    void spiritLinkGivesLifeToItsControllerForDamage() {
        UUID giant = theirs("Hill Giant"), link = hand(t.one, "Spirit Link"), mine = mine("Craw Wurm");
        GameState state = resolve(cast(main(), t.one, link, giant));
        state = attackFrom(state, mine);
        state = resolve(passUntil(blocks(state, Map.of(giant, mine)), GameStep.COMBAT_DAMAGE));
        assertEquals(23, life(state, t.one));
    }

    @Test
    void soulNetAsksAfterEachDeath() {
        mine("Soul Net");
        UUID giant = theirs("Hill Giant"), terror = hand(t.one, "Terror");
        GameState state = resolve(cast(main(), t.one, terror, giant));
        assertEquals(ChoiceKind.PAY_COST, sequencer.pendingChoice(state).orElseThrow().kind());
        assertEquals(21, life(resolve(answer(state, 1)), t.one));
        assertEquals(20, life(resolve(answer(state, 0)), t.one));
    }

    @Test
    void hypnoticSpecterDiscardsAtRandom() {
        UUID specter = mine("Hypnotic Specter");
        hand(t.two, "Hill Giant"); hand(t.two, "Grizzly Bears");
        GameState state = resolve(passUntil(attack(specter), GameStep.COMBAT_DAMAGE));
        assertEquals(18, life(state, t.two));
        assertEquals(1, state.players().get(t.two).hand().size());
    }

    @Test
    void rukhEggHatchesAtTheEndStep() {
        UUID egg = mine("Rukh Egg"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, bolt, egg));
        assertTrue(tokens(state).isEmpty());
        state = resolve(passUntil(state, GameStep.END_STEP));
        assertEquals(1, tokens(state).size());
        assertSize(state, tokens(state).getFirst(), 4, 4);
    }

    @Test
    void netherVoidAndPresenceOfTheMasterWatchSpells() {
        mine("Presence of the Master");
        UUID moon = hand(t.one, "Bad Moon"), giant = hand(t.one, "Hill Giant");
        GameState state = resolve(cast(main(), t.one, moon, null));
        assertEquals(Zone.GRAVEYARD, zone(state, moon));
        assertEquals(Zone.BATTLEFIELD, zone(resolve(cast(state, t.one, giant, null)), giant));
    }

    @Test
    void serendibDjinnHurtsOnlyWhenAnIslandIsSacrificed() {
        mine("Serendib Djinn");
        UUID island = mine("Island"), forest = mine("Forest");
        t.library(t.one, 5);
        GameState asked = resolve(sequencer.start(t.state(3, GameStep.UNTAP)).state());
        assertEquals(17, life(resolve(choose(asked, island)), t.one));
        assertEquals(20, life(resolve(choose(asked, forest)), t.one));
    }

    // Changes that last

    @Test
    void sizesFollowTheTable() {
        UUID mob = mine("Angry Mob"), wombat = mine("Rabid Wombat"), wolf = mine("Grizzly Bears");
        theirs("Swamp"); theirs("Swamp"); theirs("Swamp");
        mine("Forest"); mine("Forest"); mine("Forest");
        UUID aspect = hand(t.one, "Aspect of Wolf"), strength = hand(t.one, "Holy Strength");
        GameState state = main();
        assertSize(state, mob, 5, 5);
        state = resolve(cast(state, t.one, aspect, wolf));
        assertSize(state, wolf, 3, 4);
        state = resolve(cast(state, t.one, strength, wombat));
        assertSize(state, wombat, 3, 5);
        assertSize(nextTurn(state), mob, 2, 2);
    }

    @Test
    void landsBecomeCreaturesAndOtherLands() {
        UUID forest = mine("Forest"), island = theirs("Island"), city = mine("City of Brass");
        mine("Living Lands");
        UUID moon = hand(t.one, "Blood Moon"), evil = hand(t.one, "Evil Presence");
        GameState state = main();
        assertSize(state, forest, 1, 1);
        state = resolve(cast(state, t.one, moon, null));
        assertEquals(List.of("R"), sequencer.manaAbilities(state, city).stream().map(ManaAbility::mana).toList());
        state = resolve(cast(state, t.one, evil, island));
        assertEquals(List.of("B"), sequencer.manaAbilities(state, island).stream().map(ManaAbility::mana).toList());
    }

    @Test
    void titaniasSongContinuesForTheRestOfTheTurn() {
        UUID song = mine("Titania's Song"), ring = theirs("Sol Ring"), disk = mine("Icy Manipulator"), tranquility = hand(t.one, "Tranquility");
        GameState state = main();
        assertSize(state, ring, 1, 1);
        assertTrue(sequencer.manaAbilities(state, ring).isEmpty());
        state = resolve(cast(state, t.one, tranquility, null));
        assertEquals(Zone.GRAVEYARD, zone(state, song));
        assertSize(state, disk, 4, 4);
        state = nextTurn(state);
        assertFalse(sequencer.project(state).characteristics(disk).isCreature());
        assertFalse(sequencer.manaAbilities(state, ring).isEmpty());
    }

    @Test
    void lacesAndWardsUseTheNewColor() {
        UUID giant = theirs("Hill Giant"), lace = hand(t.one, "Deathlace"), terror = hand(t.one, "Terror");
        GameState state = resolve(cast(main(), t.one, lace, giant));
        assertEquals(Set.of("B"), sequencer.project(state).characteristics(giant).colors());
        GameState black = state;
        assertThrows(GameRuleViolation.class, () -> cast(black, t.one, terror, giant));
        assertEquals(Set.of("B"), sequencer.project(nextTurn(state)).characteristics(giant).colors());
    }

    @Test
    void aLaceOnASpellStaysOnThePermanent() {
        UUID giant = hand(t.one, "Hill Giant"), lace = hand(t.one, "Purelace");
        GameState state = cast(main(), t.one, giant, null);
        state = resolve(cast(state, t.one, lace, state.stack().getLast().objectId()));
        assertEquals(Set.of("W"), sequencer.project(state).characteristics(giant).colors());
    }

    @Test
    void preacherKeepsWhatTheOpponentChoseWhileTapped() {
        UUID preacher = mine("Preacher"), giant = theirs("Hill Giant"), bears = theirs("Grizzly Bears");
        GameState asked = resolve(use(main(), t.one, preacher, null));
        assertEquals(t.two, sequencer.pendingChoice(asked).orElseThrow().playerId());
        GameState state = choose(asked, bears);
        assertEquals(t.one, state.cardInstances().get(bears).controllerId());
        assertEquals(t.two, state.cardInstances().get(giant).controllerId());
        state = nextTurn(state);
        GameState untap = nextTurnUntilChoice(state);
        assertEquals(ChoiceKind.KEEP_TAPPED, sequencer.pendingChoice(untap).orElseThrow().kind());
        assertEquals(t.one, choose(untap, preacher).cardInstances().get(bears).controllerId());
        assertEquals(t.two, choose(untap).cardInstances().get(bears).controllerId());
    }

    @Test
    void cloneAndDoppelgangerCopy() {
        UUID giant = theirs("Hill Giant"), clone = hand(t.one, "Clone"), vesuvan = hand(t.one, "Vesuvan Doppelganger");
        GameState state = choose(resolve(cast(main(), t.one, clone, null)), giant);
        assertSize(state, clone, 3, 3);
        state = choose(resolve(cast(state, t.one, vesuvan, null)), giant);
        assertEquals("Hill Giant", sequencer.project(state).characteristics(vesuvan).name());
        assertEquals(Set.of("U"), sequencer.project(state).characteristics(vesuvan).colors());
        assertTrue(sequencer.project(state).characteristics(vesuvan).abilities().stream().anyMatch(key -> key.contains("copy_again")));
    }

    // Combat

    @Test
    void trapsAndLuresForceBlocks() {
        UUID lured = mine("Grizzly Bears"), other = mine("Hill Giant"), wall = theirs("Wall of Stone"), giant = theirs("Hill Giant");
        UUID lure = hand(t.one, "Lure");
        GameState state = attackFrom(resolve(cast(main(), t.one, lure, lured)), lured, other);
        assertThrows(GameRuleViolation.class, () -> blocks(state, Map.of(wall, lured, giant, other)));
        assertThrows(GameRuleViolation.class, () -> blocks(state, Map.of()));
        assertEquals(GameStep.DECLARE_BLOCKERS, blocks(state, Map.of(wall, lured, giant, lured)).step());
    }

    @Test
    void cavernsOfDespairLimitAttackers() {
        mine("Caverns of Despair");
        UUID one = mine("Hill Giant"), two = mine("Hill Giant"), three = mine("Hill Giant");
        GameState state = main();
        assertThrows(GameRuleViolation.class, () -> attackFrom(state, one, two, three));
        assertEquals(2, attackFrom(state, one, two).combat().attackers().size());
    }

    @Test
    void glyphOfDestructionMakesAWallHitHardOnce() {
        UUID attacker = mine("Craw Wurm"), wall = theirs("Wall of Wood"), glyph = hand(t.two, "Glyph of Destruction");
        GameState state = blocks(attack(attacker), Map.of(wall, attacker));
        state = resolve(cast(pass(state), t.two, glyph, wall));
        assertSize(state, wall, 10, 3);
        state = passUntil(state, GameStep.POSTCOMBAT_MAIN);
        assertEquals(Zone.GRAVEYARD, zone(state, attacker));
        assertEquals(Zone.BATTLEFIELD, zone(state, wall));
        assertSize(state, wall, 0, 3);
        assertEquals(Zone.GRAVEYARD, zone(resolve(passUntil(state, GameStep.END_STEP)), wall));
    }

    @Test
    void abuJafarTakesHisEnemiesWithHim() {
        UUID abu = theirs("Abu Ja'far"), wurm = mine("Craw Wurm"), skeletons = theirs("Grizzly Bears");
        GameState state = resolve(passUntil(blocks(attack(wurm), Map.of(abu, wurm)), GameStep.COMBAT_DAMAGE));
        assertEquals(Zone.GRAVEYARD, zone(state, abu));
        assertEquals(Zone.GRAVEYARD, zone(state, wurm));
        assertEquals(Zone.BATTLEFIELD, zone(state, skeletons));
    }

    @Test
    void veteranBodyguardTakesDamageFromUnblockedCreatures() {
        UUID guard = theirs("Veteran Bodyguard"), giant = mine("Hill Giant");
        GameState state = passUntil(blocks(attack(giant), Map.of()), GameStep.POSTCOMBAT_MAIN);
        assertEquals(20, life(state, t.two));
        assertEquals(3, state.cardInstances().get(guard).markedDamage());
    }

    // Costs and mana

    @Test
    void sacrificingForManaRemembersTheManaValue() {
        UUID wurm = mine("Craw Wurm"), priest = mine("Priest of Yawgmoth"), golem = mine("Obsianus Golem"), sacrifice = hand(t.one, "Sacrifice");
        GameState state = use(main(), t.one, priest, null);
        assertEquals(9 + 6, state.players().get(t.one).manaPool().black());
        assertEquals(Zone.GRAVEYARD, zone(state, golem));
        assertTrue(state.stack().isEmpty());
        GameState asked = cast(state, t.one, sacrifice, null);
        assertEquals(ChoiceKind.CHOOSE_COST, sequencer.pendingChoice(asked).orElseThrow().kind());
        GameState done = resolve(choose(asked, wurm));
        assertEquals(8 + 6, done.players().get(t.one).manaPool().black());
    }

    @Test
    void gloomMakesWhiteSpellsCostMore() {
        theirs("Gloom");
        UUID knight = hand(t.one, "White Knight");
        GameState state = main();
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, knight, null));
        var payment = sequencer.suggestPayment(rich(state), t.one, knight, null, 0, 0).orElseThrow();
        assertEquals(5, payment.total());
    }

    @Test
    void theUrzaLandsWorkTogether() {
        UUID mine = mine("Urza's Mine"), tower = mine("Urza's Tower");
        GameState state = main();
        assertEquals("C", sequencer.manaAbilities(state, tower).getFirst().mana());
        UUID plant = mine("Urza's Power Plant");
        state = main();
        assertEquals(List.of("CC"), sequencer.manaAbilities(state, mine).stream().map(ManaAbility::mana).toList());
        assertEquals(List.of("CC"), sequencer.manaAbilities(state, plant).stream().map(ManaAbility::mana).toList());
        assertEquals(List.of("CCC"), sequencer.manaAbilities(state, tower).stream().map(ManaAbility::mana).toList());
    }

    @Test
    void theWorkshopManaIsOnlyForArtifacts() {
        UUID workshop = mine("Mishra's Workshop"), giant = hand(t.one, "Hill Giant"), golem = hand(t.one, "Obsianus Golem");
        mine("Mountain"); mine("Mountain"); mine("Mountain"); mine("Mountain");
        GameState state = empty(main(), t.one);
        state = sequencer.activateManaAbility(state, t.one, workshop, sequencer.manaAbilities(state, workshop).getFirst()).state();
        for (UUID land : state.players().get(t.one).battlefield()) {
            if (!land.equals(workshop)) state = sequencer.activateManaAbility(state, t.one, land, sequencer.manaAbilities(state, land).getFirst()).state();
            if (state.players().get(t.one).manaPool().total() == 6) break;
        }
        assertTrue(sequencer.suggestPayment(state, t.one, golem, null, 0, 0).isPresent());
        assertTrue(sequencer.suggestPayment(state, t.one, giant, null, 0, 0).isEmpty());
    }

    @Test
    void clockworkBeastWindsDown() {
        UUID beast = hand(t.one, "Clockwork Beast");
        GameState state = resolve(cast(main(), t.one, beast, null));
        assertSize(state, beast, 7, 4);
        state = nextTurn(nextTurn(state));
        state = resolve(passUntil(attackFrom(state, beast), GameStep.END_COMBAT));
        assertSize(state, beast, 6, 4);
    }

    @Test
    void rockHydraLosesHeadsInsteadOfTakingDamage() {
        UUID hydra = hand(t.one, "Rock Hydra"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(castX(main(), t.one, hydra, null, 5));
        assertSize(state, hydra, 5, 5);
        state = resolve(cast(state, t.one, bolt, hydra));
        assertSize(state, hydra, 2, 2);
        assertEquals(0, state.cardInstances().get(hydra).markedDamage());
    }

    @Test
    void lichTradesLifeForPermanents() {
        UUID lich = hand(t.one, "Lich"), island = mine("Island"), bolt = hand(t.one, "Lightning Bolt"), healing = hand(t.one, "Stream of Life");
        mine("Forest"); mine("Swamp");
        GameState state = resolve(cast(main(), t.one, lich, null));
        assertEquals(0, life(state, t.one));
        assertEquals(GameStatus.ACTIVE, state.status());
        int hand = state.players().get(t.one).hand().size();
        GameState drawn = resolve(castX(state, t.one, healing, t.one.value(), 2));
        assertEquals(hand - 1 + 2, drawn.players().get(t.one).hand().size());
        GameState asked = resolve(cast(state, t.one, bolt, t.one.value()));
        assertEquals(3, sequencer.pendingChoice(asked).orElseThrow().minimum());
        GameState lost = resolve(answerWith(asked, List.of(lich, island, sequencer.pendingChoice(asked).orElseThrow().options().stream()
                .filter(id -> !id.equals(lich) && !id.equals(island)).findFirst().orElseThrow())));
        assertEquals(GameStatus.COMPLETED, lost.status());
    }

    @Test
    void berserkDoublesPowerAndDestroysTheAttackerLater() {
        UUID berserk = hand(t.one, "Berserk"), giant = mine("Hill Giant"), siren = hand(t.two, "Siren's Call");
        GameState state = resolve(cast(attack(giant), t.one, berserk, giant));
        assertSize(state, giant, 6, 3);
        state = passUntil(state, GameStep.POSTCOMBAT_MAIN);
        assertEquals(14, life(state, t.two));
        GameState after = state;
        assertThrows(GameRuleViolation.class, () -> cast(pass(after), t.two, siren, null));
        assertEquals(Zone.GRAVEYARD, zone(resolve(passUntil(state, GameStep.END_STEP)), giant));
    }

    @Test
    void mirrorUniverseExchangesLife() {
        UUID mirror = mine("Mirror Universe"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = resolve(cast(main(), t.one, bolt, t.one.value()));
        GameState upkeep = passUntil(nextTurn(nextTurn(state)), GameStep.UPKEEP);
        upkeep = resolve(use(upkeep, t.one, mirror, t.two.value()));
        assertEquals(20, life(upkeep, t.one));
        assertEquals(17, life(upkeep, t.two));
    }

    @Test
    void hazezonsWarriorsComeAndGo() {
        UUID hazezon = hand(t.one, "Hazezon Tamar"), terror = hand(t.one, "Swords to Plowshares");
        mine("Island"); mine("Island");
        GameState state = resolve(cast(main(), t.one, hazezon, null));
        state = resolve(passUntil(nextTurn(nextTurn(state)), GameStep.UPKEEP));
        assertEquals(2, tokens(state).size());
        state = resolve(cast(state, t.one, terror, hazezon));
        assertTrue(tokens(state).isEmpty());
    }

    @Test
    void theHiveAndSerpentGeneratorMakeTokensWithAbilities() {
        UUID hive = mine("The Hive"), generator = mine("Serpent Generator");
        GameState state = resolve(use(main(), t.one, hive, null));
        assertTrue(sequencer.project(state).characteristics(tokens(state).getFirst()).abilities().contains("flying"));
        UUID wasp = tokens(state).getFirst();
        state = resolve(use(state, t.one, generator, null));
        UUID snake = tokens(state).stream().filter(id -> !id.equals(wasp)).findFirst().orElseThrow();
        state = nextTurn(nextTurn(state));
        state = resolve(passUntil(attackFrom(state, snake), GameStep.COMBAT_DAMAGE));
        assertEquals(1, state.players().get(t.two).poisonCounters());
    }

    @Test
    void rustCountersAnAbilityOfAnArtifact() {
        UUID rod = theirs("Rod of Ruin"), rust = hand(t.one, "Rust");
        GameState state = use(pass(main()), t.two, rod, t.one.value());
        UUID ability = state.stack().getLast().objectId();
        state = resolve(cast(pass(state), t.one, rust, ability));
        assertEquals(20, life(state, t.one));
        assertTrue(state.cardInstances().get(rod).tapped());
    }

    @Test
    void puppetMasterReturnsTheCardAndCanBeBoughtBack() {
        UUID giant = mine("Hill Giant"), puppet = hand(t.one, "Puppet Master"), terror = hand(t.one, "Terror");
        GameState state = resolve(cast(main(), t.one, puppet, giant));
        state = resolve(cast(state, t.one, terror, giant));
        assertEquals(Zone.HAND, zone(state, giant));
        assertEquals(Zone.HAND, zone(resolve(answer(state, 1)), puppet));
    }

    @Test
    void venarianGoldSleepsForAsLongAsWasPaid() {
        UUID giant = theirs("Hill Giant"), gold = hand(t.one, "Venarian Gold");
        GameState state = resolve(castX(main(), t.one, gold, giant, 1));
        assertTrue(state.cardInstances().get(giant).tapped());
        state = nextTurn(state);
        assertTrue(state.cardInstances().get(giant).tapped());
        state = resolve(passUntil(state, GameStep.UPKEEP));
        state = nextTurn(nextTurn(state));
        assertFalse(state.cardInstances().get(giant).tapped());
    }

    // Helpers

    private UUID mine(String name) { return add(t.one, Zone.BATTLEFIELD, name); }
    private UUID theirs(String name) { return add(t.two, Zone.BATTLEFIELD, name); }
    private UUID hand(PlayerId player, String name) { return add(player, Zone.HAND, name); }
    private UUID add(PlayerId player, Zone zone, String name) { return t.card(player, zone, CATALOG.find(name).orElseThrow(() -> new AssertionError(name))); }

    /** The first main phase of the first player's third turn, with everything on the table since before. */
    private GameState main() {
        t.library(t.one, 6);
        t.library(t.two, 6);
        return rich(passUntil(sequencer.start(t.state(1, GameStep.UNTAP)).state(), GameStep.PRECOMBAT_MAIN));
    }

    private static GameState rich(GameState state) { return pools(state, new ManaPool(9, 9, 9, 9, 9, 9), null); }

    private static GameState empty(GameState state, PlayerId player) { return pools(state, ManaPool.empty(), player); }

    private static GameState pools(GameState state, ManaPool pool, PlayerId only) {
        Map<PlayerId, PlayerState> players = new HashMap<>();
        state.players().forEach((id, player) -> players.put(id, only == null || id.equals(only) ? player.withManaPool(pool) : player));
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }

    private GameState cast(GameState state, PlayerId player, UUID card, UUID target) { return castX(state, player, card, target, 0); }

    private GameState castX(GameState state, PlayerId player, UUID card, UUID target, int x) { return castIn(rich(state), player, card, target, x); }

    /** Without filling the mana pool of the other player. */
    private GameState castOnly(GameState state, PlayerId player, UUID card, UUID target) {
        return castIn(pools(state, new ManaPool(9, 9, 9, 9, 9, 9), player), player, card, target, 0);
    }

    private GameState castIn(GameState paid, PlayerId player, UUID card, UUID target, int x) {
        var cost = paid.cardDefinitions().get(paid.cardInstances().get(card).cardDefinitionId()).manaCost();
        return sequencer.castSpell(paid, player, new CastRequest(card, target, x,
                paid.players().get(player).manaPool().suggestPayment(cost, x).orElseThrow())).state();
    }

    /** Uses the first ability that accepts the target. */
    private GameState use(GameState state, PlayerId player, UUID permanent, UUID target) {
        return sequencer.activateAbility(rich(state), player, permanent, target).state();
    }

    private GameState choose(GameState state, UUID... chosen) { return answerWith(state, List.of(chosen)); }

    private GameState answerWith(GameState state, List<UUID> chosen) {
        return sequencer.choose(state, sequencer.pendingChoice(state).orElseThrow().playerId(), chosen).state();
    }

    /** Chooses the first options. */
    private GameState answer(GameState state, int count) {
        return answerWith(state, sequencer.pendingChoice(state).orElseThrow().options().subList(0, count));
    }

    /** Both players pass until the stack is empty or somebody has to choose. */
    private GameState resolve(GameState state) {
        GameState next = state;
        while (!next.stack().isEmpty() && sequencer.pendingChoice(next).isEmpty() && next.status() == GameStatus.ACTIVE) next = pass(next);
        return next;
    }

    private GameState resolveTop(GameState state) {
        int size = state.stack().size();
        GameState next = state;
        while (next.stack().size() == size && sequencer.pendingChoice(next).isEmpty()) next = pass(next);
        return next;
    }

    private GameState pass(GameState state) { return sequencer.pass(state, state.priority().playerWithPriority().orElseThrow()).state(); }

    private GameState passUntil(GameState state, GameStep step) {
        GameState next = state;
        for (int i = 0; next.step() != step; i++) {
            assertTrue(i < 100, "Never reached " + step);
            next = onwards(next);
        }
        return next;
    }

    private GameState nextTurn(GameState state) {
        GameState next = state;
        for (int i = 0; next.turnNumber() == state.turnNumber(); i++) {
            assertTrue(i < 200, "The turn never ended");
            next = onwards(next);
        }
        return next;
    }

    private GameState nextTurnUntilChoice(GameState state) {
        GameState next = state;
        for (int i = 0; i < 200; i++) {
            if (sequencer.pendingChoice(next).filter(choice -> choice.kind() == ChoiceKind.KEEP_TAPPED).isPresent()) return next;
            next = onwards(next);
        }
        throw new AssertionError("Nothing was asked");
    }

    /** Passes, or answers with as little as possible. */
    private GameState onwards(GameState state) {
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

    private GameState attack(UUID... attackers) { return attackFrom(main(), attackers); }

    private GameState attackFrom(GameState main, UUID... attackers) {
        GameState state = main;
        while (state.step() != GameStep.DECLARE_ATTACKERS) state = onwards(state);
        if (state.priority().isOpen()) throw new GameRuleViolation("Nothing can attack");
        state = resolve(sequencer.choose(state, state.activePlayerId(), List.of(attackers)).state());
        while (state.step() == GameStep.DECLARE_ATTACKERS) state = pass(state);
        return state;
    }

    private GameState blocks(GameState state, Map<UUID, UUID> blocks) {
        return sequencer.declareBlockers(state, sequencer.pendingChoice(state).orElseThrow().playerId(), blocks).state();
    }

    private void assertSize(GameState state, UUID creature, int power, int toughness) {
        DerivedCharacteristics c = sequencer.project(state).characteristics(creature);
        assertEquals(power + "/" + toughness, c.power() + "/" + c.toughness(), c.name());
    }

    private static List<UUID> tokens(GameState state) {
        return state.cardInstances().values().stream().filter(card -> card.token() && card.zone() == Zone.BATTLEFIELD).map(CardInstance::instanceId).toList();
    }

    private static Zone zone(GameState state, UUID card) { return state.cardInstances().get(card).zone(); }
    private static int life(GameState state, PlayerId player) { return state.players().get(player).lifeTotal(); }
}
