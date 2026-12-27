package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The cards of Fallen Empires. */
class FallenEmpiresCardsTest extends CardRulesTest {
    private GameState with(GameState state, UUID card, String kind, int count) {
        return Zones.withCard(state, state.cardInstances().get(card).withCounters(kind, count));
    }

    private static int counters(GameState state, UUID card, String kind) { return state.cardInstances().get(card).counters(kind); }
    private static boolean tapped(GameState state, UUID card) { return state.cardInstances().get(card).tapped(); }
    private PendingChoice asked(GameState state) { return sequencer.pendingChoice(state).orElseThrow(() -> new AssertionError("Nothing is asked")); }
    private boolean has(GameState state, UUID card, String ability) { return sequencer.project(state).characteristics(card).abilities().contains(ability); }
    private static int handSize(GameState state, PlayerId player) { return state.players().get(player).hand().size(); }

    private GameState pick(GameState state, String label) {
        return choose(state, asked(state).labels().entrySet().stream().filter(entry -> entry.getValue().equals(label)).findFirst().orElseThrow().getKey());
    }

    private GameState yes(GameState state) { return answer(state, 1); }
    private GameState no(GameState state) { return choose(state); }

    /** The ability whose key has this in it, for the player who has priority, with the mana that is in the pool. */
    private GameState useIn(GameState state, UUID card, String part, int x, UUID... targets) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        String key = ActivatedAbility.all(sequencer.project(state).characteristics(card).abilities()).stream().map(ActivatedAbility::key).filter(each -> each.contains(part)).findFirst().orElseThrow();
        return sequencer.activateAbility(state, player, card, key, List.of(targets), x).state();
    }

    private GameState useFor(GameState state, UUID card, String part, UUID... targets) { return useIn(rich(state), card, part, 0, targets); }

    /** The upkeep of the next turn of the first player, with what triggers there on the stack. */
    private GameState upkeep(GameState state) {
        GameState next = nextTurn(nextTurn(state));
        while (next.step() != GameStep.UPKEEP) next = onwards(next);
        return next;
    }

    private ManaPool pool(GameState state, PlayerId player) { return state.players().get(player).manaPool(); }

    private GameState declared(UUID... attackers) {
        GameState state = attack(attackers);
        assertEquals(GameStep.DECLARE_BLOCKERS, state.step());
        return state;
    }

    // Lands

    @ParameterizedTest
    @CsvSource({"Bottomless Vault,B", "Dwarven Hold,R", "Hollow Trees,G", "Icatian Store,W", "Sand Silos,U"})
    void storageLandsStoreWhileTapped(String name, String color) {
        UUID land = hand(t.one, name);
        GameState played = sequencer.playLand(main(), t.one, land).state();
        assertTrue(tapped(played, land));
        GameState turn = nextTurn(played);
        while (sequencer.pendingChoice(turn).filter(choice -> choice.kind() == RulesSequencer.ChoiceKind.KEEP_TAPPED).isEmpty()) turn = onwards(turn);
        turn = passUntil(choose(turn, land), GameStep.PRECOMBAT_MAIN);
        assertTrue(tapped(turn, land));
        assertEquals(1, counters(turn, land, "storage"));
        GameState ready = empty(with(Zones.withCard(turn, turn.cardInstances().get(land).withTapped(false)), land, "storage", 5), t.one);
        GameState used = useIn(ready, land, "storage", 3);
        assertEquals(ManaPool.of(color.repeat(3)), pool(used, t.one));
        assertEquals(2, counters(used, land, "storage"));
        assertTrue(tapped(used, land));
        assertThrows(GameRuleViolation.class, () -> useIn(ready, land, "storage", 6));
    }

    @ParameterizedTest
    @CsvSource({"Dwarven Ruins,R", "Ebon Stronghold,B", "Havenwood Battleground,G", "Ruins of Trokair,W", "Svyelunite Temple,U"})
    void landsThatCanBeSacrificedForTwoMana(String name, String color) {
        UUID land = mine(name), played = hand(t.one, name);
        GameState main = empty(main(), t.one);
        assertTrue(tapped(sequencer.playLand(main, t.one, played).state(), played));
        assertEquals(ManaPool.of(color), pool(sequencer.tapForMana(main, t.one, List.of(new AutoTap.Tap(land, color))).state(), t.one));
        GameState two = sequencer.tapForMana(main, t.one, List.of(new AutoTap.Tap(land, color + color))).state();
        assertEquals(ManaPool.of(color + color), pool(two, t.one));
        assertEquals(Zone.GRAVEYARD, zone(two, land));
    }

    @Test
    void rainbowValeGoesToTheOpponent() {
        UUID vale = mine("Rainbow Vale");
        GameState used = pick(useIn(empty(main(), t.one), vale, "add_mana", 0), "blue");
        assertEquals(ManaPool.of("U"), pool(used, t.one));
        assertTrue(used.stack().isEmpty(), "It is a mana ability");
        assertEquals(t.one, used.cardInstances().get(vale).controllerId());
        assertEquals(t.two, nextTurn(used).cardInstances().get(vale).controllerId());
    }

    // Counters

    @Test
    void thallidsGrowSaprolings() {
        UUID thallid = mine("Thallid"), devourer = mine("Thallid Devourer"), farmer = mine("Elvish Farmer"), thorn = mine("Thorn Thallid"), feral = mine("Feral Thallid"),
                flower = mine("Spore Flower"), bloom = mine("Fungal Bloom"), bear = theirs("Grizzly Bears");
        GameState main = main();
        List<UUID> all = List.of(thallid, devourer, farmer, thorn, feral, flower);
        for (UUID each : all) assertEquals(1, counters(main, each, "spore"));
        assertThrows(GameRuleViolation.class, () -> useFor(main, thallid, "create_token"));
        GameState state = resolve(useFor(main, bloom, "spore", thallid));
        assertEquals(2, counters(state, thallid, "spore"));
        assertThrows(GameRuleViolation.class, () -> useFor(main, bloom, "spore", farmer));
        for (UUID each : all) state = with(state, each, "spore", 3);
        state = resolve(useFor(state, thallid, "create_token"));
        state = resolve(useFor(state, devourer, "create_token"));
        state = resolve(useFor(state, farmer, "create_token"));
        assertEquals(3, tokens(state).size());
        assertSize(state, tokens(state).getFirst(), 1, 1);
        assertEquals(0, counters(state, thallid, "spore"));
        state = resolve(choose(useFor(state, devourer, "sac"), tokens(state).getFirst()));
        assertSize(state, devourer, 3, 4);
        state = resolve(choose(useFor(state, farmer, "sac"), tokens(state).getFirst()));
        assertEquals(22, life(state, t.one));
        assertEquals(1, tokens(state).size());
        assertEquals(1, resolve(useFor(state, thorn, "damage", bear)).cardInstances().get(bear).markedDamage());
        state = resolve(useFor(state, feral, "regenerate"));
        assertEquals(0, counters(state, feral, "spore"));
        assertTrue(resolve(useFor(state, flower, "prevent")).scheduled().noCombat());
    }

    @Test
    void homaridFollowsTheTide() {
        UUID homarid = hand(t.one, "Homarid");
        GameState state = resolve(cast(main(), t.one, homarid, null));
        int[][] sizes = {{1, 1}, {2, 2}, {3, 3}, {2, 2}, {1, 1}};
        for (int[] size : sizes) {
            assertSize(state, homarid, size[0], size[1]);
            state = passUntil(nextTurn(nextTurn(state)), GameStep.PRECOMBAT_MAIN);
        }
    }

    @Test
    void tidalInfluenceMovesAllBlueCreatures() {
        UUID influence = hand(t.one, "Tidal Influence"), second = hand(t.one, "Tidal Influence"), mine = mine("Air Elemental"), theirs = theirs("Air Elemental"), giant = mine("Hill Giant");
        GameState state = resolve(cast(main(), t.one, influence, null));
        assertSize(state, mine, 2, 4);
        assertSize(state, theirs, 2, 4);
        assertSize(state, giant, 3, 3);
        GameState there = state;
        assertThrows(GameRuleViolation.class, () -> cast(there, t.one, second, null));
        assertSize(with(state, influence, "tide", 2), mine, 4, 4);
        assertSize(with(state, influence, "tide", 3), theirs, 6, 4);
        GameState full = resolve(upkeep(with(state, influence, "tide", 3)));
        assertEquals(0, counters(full, influence, "tide"));
        assertSize(full, mine, 4, 4);
    }

    @Test
    void icatianMoneychangerPaysBack() {
        UUID changer = hand(t.one, "Icatian Moneychanger");
        GameState state = resolve(cast(main(), t.one, changer, null));
        assertEquals(17, life(state, t.one));
        assertEquals(3, counters(state, changer, "credit"));
        GameState there = state;
        assertThrows(GameRuleViolation.class, () -> useFor(there, changer, "gain_life"));
        state = resolveTop(upkeep(state));
        assertEquals(4, counters(state, changer, "credit"));
        assertEquals(21, life(resolve(useFor(state, changer, "gain_life")), t.one));
    }

    @Test
    void icatianJavelineersHaveOneJavelin() {
        UUID javelineers = hand(t.one, "Icatian Javelineers");
        GameState state = passUntil(nextTurn(nextTurn(resolve(cast(main(), t.one, javelineers, null)))), GameStep.PRECOMBAT_MAIN);
        state = resolve(useFor(state, javelineers, "damage", t.two.value()));
        assertEquals(19, life(state, t.two));
        GameState used = passUntil(nextTurn(nextTurn(state)), GameStep.PRECOMBAT_MAIN);
        assertFalse(tapped(used, javelineers));
        assertThrows(GameRuleViolation.class, () -> useFor(used, javelineers, "damage", t.two.value()));
    }

    @Test
    void ebonPraetorFeedsOnThrulls() {
        UUID praetor = mine("Ebon Praetor"), thrull = mine("Basal Thrull"), bear = mine("Grizzly Bears");
        GameState upkeep = resolve(passUntil(sequencer.start(library().state(1, GameStep.UNTAP)).state(), GameStep.UPKEEP));
        assertSize(upkeep, praetor, 3, 3);
        GameState fed = resolve(choose(useFor(upkeep, praetor, "sac"), thrull));
        assertSize(fed, praetor, 6, 5);
        assertThrows(GameRuleViolation.class, () -> useFor(fed, praetor, "sac"), "Only once each turn");
        GameState plain = resolve(choose(useFor(upkeep, praetor, "sac"), bear));
        assertSize(plain, praetor, 5, 5);
        assertThrows(GameRuleViolation.class, () -> useFor(passUntil(upkeep, GameStep.PRECOMBAT_MAIN), praetor, "sac"));
    }

    private TestTable library() {
        t.library(t.one, 6);
        t.library(t.two, 6);
        return t;
    }

    @Test
    void merseineHoldsItsCreatureUntilItIsPaidFor() {
        UUID giant = theirs("Hill Giant"), merseine = hand(t.one, "Merseine");
        GameState state = resolve(cast(main(), t.one, merseine, giant));
        assertEquals(3, counters(state, merseine, "net"));
        state = Zones.withCard(state, state.cardInstances().get(giant).withTapped(true));
        GameState mine = state;
        assertThrows(GameRuleViolation.class, () -> useFor(mine, merseine, "net"), "Only the controller of the creature");
        state = passUntil(nextTurn(state), GameStep.PRECOMBAT_MAIN);
        assertTrue(tapped(state, giant));
        GameState poor = pools(state, ManaPool.of("RRRR"), t.two);
        assertThrows(GameRuleViolation.class, () -> useIn(pools(poor, ManaPool.of("RRR"), t.two), merseine, "net", 0));
        GameState paid = resolve(useIn(poor, merseine, "net", 0));
        assertEquals(2, counters(paid, merseine, "net"));
        assertEquals(ManaPool.empty(), pool(paid, t.two));
        paid = with(paid, merseine, "net", 0);
        assertFalse(tapped(passUntil(nextTurn(nextTurn(paid)), GameStep.PRECOMBAT_MAIN), giant));
    }

    // Costs

    @Test
    void derelorMakesBlackSpellsCostMoreBlack() {
        mine("Derelor");
        UUID ritual = hand(t.one, "Dark Ritual"), theirs = hand(t.two, "Dark Ritual"), bolt = hand(t.one, "Lightning Bolt");
        GameState main = main();
        assertTrue(sequencer.suggestPayment(pools(main, ManaPool.of("BR"), t.one), t.one, ritual, null, 0, 0).isEmpty(), "Two black mana");
        assertEquals(ManaPool.of("BB"), sequencer.suggestPayment(main, t.one, ritual, null, 0, 0).orElseThrow());
        assertEquals(ManaPool.of("B"), sequencer.suggestPayment(main, t.two, theirs, null, 0, 0).orElseThrow());
        assertEquals(ManaPool.of("R"), sequencer.suggestPayment(main, t.one, bolt, null, 1, 0).orElseThrow());
    }

    @Test
    void handOfJusticeTapsThreeOthers() {
        UUID justice = mine("Hand of Justice"), giant = theirs("Hill Giant");
        List<UUID> lions = List.of(mine("Savannah Lions"), mine("Savannah Lions"));
        GameState two = main();
        assertThrows(GameRuleViolation.class, () -> useFor(two, justice, "destroy", giant), "It cannot tap itself for both");
        UUID third = mine("Savannah Lions"), fourth = mine("Savannah Lions"), bear = mine("Grizzly Bears");
        GameState asked = useFor(main(), justice, "destroy", giant);
        assertFalse(asked(asked).options().contains(bear));
        assertFalse(asked(asked).options().contains(justice));
        GameState paid = choose(asked, lions.get(0), lions.get(1), third);
        assertTrue(tapped(paid, justice) && tapped(paid, third) && !tapped(paid, fourth));
        assertEquals(Zone.GRAVEYARD, zone(resolve(paid), giant));
    }

    @Test
    void vodalianWarMachineNeedsMerfolk() {
        UUID machine = mine("Vodalian War Machine"), one = mine("Merfolk of the Pearl Trident"), two = mine("Merfolk of the Pearl Trident"), swords = hand(t.one, "Terror"), other = mine("Merfolk of the Pearl Trident");
        GameState state = resolve(choose(useFor(main(), machine, "attacks_despite"), one));
        state = resolve(choose(useFor(state, machine, "+2/+1"), two));
        assertSize(state, machine, 2, 5);
        GameState fighting = attackFrom(state, machine);
        assertTrue(fighting.combat().attackers().stream().anyMatch(ref -> ref.instanceId().equals(machine)));
        GameState dead = resolve(cast(state, t.one, swords, machine));
        assertEquals(Zone.GRAVEYARD, zone(dead, one));
        assertEquals(Zone.GRAVEYARD, zone(dead, two));
        assertEquals(Zone.BATTLEFIELD, zone(dead, other));
    }

    @Test
    void nightSoilExilesTwoFromTheSameGraveyard() {
        UUID soil = mine("Night Soil");
        UUID a = add(t.one, Zone.GRAVEYARD, "Hill Giant"), b = add(t.two, Zone.GRAVEYARD, "Hill Giant");
        GameState apart = main();
        assertThrows(GameRuleViolation.class, () -> useFor(apart, soil, "create_token"), "One in each graveyard");
        UUID c = add(t.two, Zone.GRAVEYARD, "Grizzly Bears"), d = add(t.two, Zone.GRAVEYARD, "Air Elemental"), bolt = add(t.two, Zone.GRAVEYARD, "Lightning Bolt");
        GameState asked = useFor(main(), soil, "create_token");
        assertEquals(Set.of(b, c, d), Set.copyOf(asked(asked).options()));
        asked = choose(asked, c);
        assertEquals(Set.of(b, d), Set.copyOf(asked(asked).options()));
        GameState done = resolve(choose(asked, d));
        assertEquals(List.of(Zone.EXILE, Zone.EXILE, Zone.GRAVEYARD, Zone.GRAVEYARD), List.of(zone(done, c), zone(done, d), zone(done, a), zone(done, bolt)));
        assertEquals(1, tokens(done).size());
    }

    @Test
    void soulExchangeGivesCountersForAThrull() {
        UUID exchange = hand(t.one, "Soul Exchange"), thrull = mine("Armor Thrull"), bear = mine("Grizzly Bears"), giant = add(t.one, Zone.GRAVEYARD, "Hill Giant");
        GameState asked = cast(main(), t.one, exchange, giant);
        GameState thrulls = resolve(choose(asked, thrull)), bears = resolve(choose(asked, bear));
        assertEquals(Zone.EXILE, zone(thrulls, thrull));
        assertSize(thrulls, giant, 5, 5);
        assertSize(bears, giant, 3, 3);
        assertEquals(t.one, bears.cardInstances().get(giant).controllerId());
    }

    @Test
    void goblinsPayForThings() {
        UUID grenade = hand(t.one, "Goblin Grenade"), warrens = mine("Goblin Warrens"), chirurgeon = mine("Goblin Chirurgeon"), giant = mine("Hill Giant");
        List<UUID> goblins = List.of(mine("Mons's Goblin Raiders"), mine("Mons's Goblin Raiders"), mine("Mons's Goblin Raiders"));
        GameState main = main(), state = resolve(choose(cast(main, t.one, grenade, t.two.value()), goblins.getFirst()));
        assertEquals(15, life(state, t.two));
        assertEquals(Zone.GRAVEYARD, zone(state, goblins.getFirst()));
        state = resolve(choose(useFor(main, warrens, "create_token"), goblins.get(0), goblins.get(1)));
        assertEquals(3, tokens(state).size());
        assertSize(state, tokens(state).getFirst(), 1, 1);
        UUID bolt = hand(t.one, "Lightning Bolt");
        state = resolve(choose(useFor(main(), chirurgeon, "regenerate", giant), goblins.getFirst()));
        state = resolve(cast(state, t.one, bolt, giant));
        assertEquals(Zone.BATTLEFIELD, zone(state, giant));
        assertTrue(tapped(state, giant));
    }

    @Test
    void homaridSpawningBedCountsTheManaValue() {
        UUID bed = mine("Homarid Spawning Bed"), elemental = mine("Air Elemental");
        mine("Hill Giant");
        GameState state = resolve(useFor(main(), bed, "create_token"));
        assertEquals(Zone.GRAVEYARD, zone(state, elemental));
        assertEquals(5, tokens(state).size());
        assertEquals(Set.of("U"), sequencer.project(state).characteristics(tokens(state).getFirst()).colors());
    }

    @Test
    void artifactsThatAreUsedOnce() {
        UUID pile = mine("Aeolipile"), horn = mine("Conch Horn"), lyre = mine("Elven Lyre"), implements_ = mine("Implements of Sacrifice"), balm = mine("Balm of Restoration"), bear = mine("Grizzly Bears");
        GameState main = main();
        assertEquals(18, life(resolve(useFor(main, pile, "damage", t.two.value())), t.two));
        assertSize(resolve(useFor(main, lyre, "+2/+2", bear)), bear, 4, 4);
        int before = handSize(main, t.one);
        GameState drawn = resolve(useFor(main, horn, "draw"));
        assertEquals(before + 2, handSize(drawn, t.one));
        UUID back = asked(drawn).options().getFirst();
        drawn = resolve(choose(drawn, back));
        assertEquals(back, drawn.players().get(t.one).library().getFirst());
        GameState mana = pick(useIn(pools(main, ManaPool.of("C"), t.one), implements_, "add_mana", 0), "green");
        assertEquals(ManaPool.of("GG"), pool(mana, t.one));
        assertEquals(22, life(resolve(useFor(main, balm, "gain_life")), t.one));
        UUID bolt = hand(t.one, "Lightning Bolt");
        GameState safe = resolve(useFor(main(), balm, "prevent_damage", bear));
        assertEquals(1, resolve(cast(safe, t.one, bolt, bear)).cardInstances().get(bear).markedDamage());
        assertEquals("You gain 2 life.", ActivatedAbility.parse("activated:1_tap_sacrifice::gain_life:2:").text(CATALOG.find("Balm of Restoration").orElseThrow().oracleText(),
                CATALOG.find("Balm of Restoration").orElseThrow().abilities()).replaceAll("(?s).*(You gain 2 life\\.).*", "$1"));
    }

    @Test
    void theTextOfAnAbilityIsItsOwn() {
        for (String[] each : new String[][]{{"Icatian Infantry", "banding", "banding until"}, {"Icatian Infantry", "first_strike", "first strike"},
                {"Vodalian War Machine", "+2/+1", "gets +2/+1"}, {"Vodalian War Machine", "attacks_despite", "can attack this turn"},
                {"Elvish Farmer", "sac(", "You gain 2 life"}, {"Elvish Farmer", "remove(", "Saproling creature token"}, {"Tourach's Gate", "tap(", "+2/-1"},
                {"Tourach's Gate", "sac(", "three time counters"}, {"Delif's Cube", "regenerate", "Regenerate"}, {"Order of Leitbur", "+1/+0", "gets +1/+0"}}) {
            CardDefinition card = CATALOG.find(each[0]).orElseThrow();
            ActivatedAbility ability = ActivatedAbility.all(card.abilities()).stream().filter(one -> one.key().contains(each[1])).findFirst().orElseThrow();
            assertTrue(ability.text(card.oracleText(), card.abilities()).contains(each[2]), each[0] + ": " + ability.text(card.oracleText(), card.abilities()));
        }
    }

    // Mana

    @Test
    void highTideGivesBlueManaToAllIslands() {
        UUID island = mine("Island"), other = theirs("Island"), swamp = mine("Swamp"), tide = hand(t.one, "High Tide"), second = hand(t.one, "High Tide");
        GameState state = resolve(cast(main(), t.one, tide, null));
        assertEquals(ManaPool.of("UU"), pool(sequencer.tapForMana(empty(state, t.one), t.one, List.of(new AutoTap.Tap(island, "U"))).state(), t.one));
        assertEquals(ManaPool.of("B"), pool(sequencer.tapForMana(empty(state, t.one), t.one, List.of(new AutoTap.Tap(swamp, "B"))).state(), t.one));
        GameState twice = resolve(cast(state, t.one, second, null));
        assertEquals(ManaPool.of("UUU"), pool(sequencer.tapForMana(empty(twice, t.one), t.one, List.of(new AutoTap.Tap(island, "U"))).state(), t.one));
        GameState theirs = empty(pass(twice), t.two);
        assertEquals(ManaPool.of("UUU"), pool(sequencer.tapForMana(theirs, t.two, List.of(new AutoTap.Tap(other, "U"))).state(), t.two));
        GameState later = empty(passUntil(nextTurn(nextTurn(twice)), GameStep.PRECOMBAT_MAIN), t.one);
        assertEquals(ManaPool.of("U"), pool(sequencer.tapForMana(later, t.one, List.of(new AutoTap.Tap(island, "U"))).state(), t.one));
    }

    @ParameterizedTest
    @CsvSource({"Farrelite Priest,W", "Initiates of the Ebon Hand,B"})
    void theFourthTimeCostsThePriest(String name, String color) {
        UUID priest = mine(name);
        GameState state = pools(main(), ManaPool.of("RRRRR"), t.one);
        for (int i = 0; i < 3; i++) state = useIn(state, priest, "add_mana", 0);
        assertEquals(ManaPool.of("RR" + color.repeat(3)), pool(state, t.one));
        assertEquals(Zone.BATTLEFIELD, zone(nextTurn(state), priest));
        assertEquals(Zone.GRAVEYARD, zone(nextTurn(useIn(state, priest, "add_mana", 0)), priest));
    }

    @Test
    void basalThrullIsWorthTwoBlackMana() {
        UUID thrull = mine("Basal Thrull");
        assertEquals(ManaPool.of("BB"), pool(sequencer.tapForMana(empty(main(), t.one), t.one, List.of(new AutoTap.Tap(thrull, "BB"))).state(), t.one));
    }

    // Combat

    @Test
    void goblinWarDrumsNeedTwoBlockers() {
        mine("Goblin War Drums");
        UUID bear = mine("Grizzly Bears"), one = theirs("Hill Giant"), two = theirs("Hill Giant");
        GameState state = declared(bear);
        assertThrows(GameRuleViolation.class, () -> blocks(state, Map.of(one, bear)));
        assertDoesNotThrow(() -> blocks(state, Map.of()));
        GameState both = blocks(state, Map.of(one, bear, two, bear));
        assertEquals(2, both.combat().blocks().size());
    }

    @Test
    void oneCreatureAloneCannotBlockWithDrumsEvenIfLured() {
        mine("Goblin War Drums");
        UUID bear = mine("Grizzly Bears"), plain = mine("Hill Giant"), lure = hand(t.one, "Lure"), one = theirs("Hill Giant");
        GameState lured = attackFrom(resolve(cast(main(), t.one, lure, bear)), bear, plain);
        assertTrue(lured.step().compareTo(GameStep.DECLARE_BLOCKERS) >= 0);
        if (sequencer.pendingChoice(lured).isPresent()) assertDoesNotThrow(() -> blocks(lured, Map.of()));
        assertFalse(new CombatEngine().requiredBlocks(lured, sequencer.project(lured)).containsKey(one));
    }

    @Test
    void luredCreaturesBlockTogether() {
        mine("Goblin War Drums");
        UUID bear = mine("Grizzly Bears"), lure = hand(t.one, "Lure"), one = theirs("Hill Giant"), two = theirs("Hill Giant");
        GameState lured = attackFrom(resolve(cast(main(), t.one, lure, bear)), bear);
        assertThrows(GameRuleViolation.class, () -> blocks(lured, Map.of()));
        assertThrows(GameRuleViolation.class, () -> blocks(lured, Map.of(one, bear)));
        assertDoesNotThrow(() -> blocks(lured, Map.of(one, bear, two, bear)));
        assertEquals(Set.of(one, two), new CombatEngine().requiredBlocks(lured, sequencer.project(lured)).keySet());
    }

    @Test
    void someCreaturesCannotBlockStrongOnes() {
        UUID bear = mine("Grizzly Bears"), lions = mine("Savannah Lions"), thrull = mine("Merfolk of the Pearl Trident"), giant = mine("Hill Giant");
        UUID brassclaw = theirs("Brassclaw Orcs"), veteran = theirs("Orcish Veteran"), orgg = theirs("Orgg");
        GameState state = declared(bear, lions, thrull, giant);
        assertThrows(GameRuleViolation.class, () -> blocks(state, Map.of(brassclaw, bear)));
        assertDoesNotThrow(() -> blocks(state, Map.of(brassclaw, thrull)));
        assertThrows(GameRuleViolation.class, () -> blocks(state, Map.of(veteran, lions)));
        assertDoesNotThrow(() -> blocks(state, Map.of(veteran, giant)));
        assertThrows(GameRuleViolation.class, () -> blocks(state, Map.of(orgg, giant)));
        assertDoesNotThrow(() -> blocks(state, Map.of(orgg, bear)));
    }

    @Test
    void orggStaysHomeFromStrongUntappedCreatures() {
        UUID orgg = mine("Orgg"), giant = theirs("Hill Giant");
        GameState main = main();
        assertThrows(RuntimeException.class, () -> attackFrom(main, orgg));
        assertDoesNotThrow(() -> attackFrom(Zones.withCard(main, main.cardInstances().get(giant).withTapped(true)), orgg));
    }

    @Test
    void dwarvenSoldierIsReadyForOrcsOncePerCombat() {
        UUID soldier = mine("Dwarven Soldier"), one = theirs("Orcish Artillery"), two = theirs("Orcish Artillery"), bear = theirs("Grizzly Bears");
        GameState state = declared(soldier);
        assertSize(resolve(blocks(state, Map.of(one, soldier, two, soldier))), soldier, 2, 3);
        assertSize(resolve(blocks(state, Map.of(bear, soldier))), soldier, 2, 1);
    }

    @Test
    void dwarvenSoldierIsReadyWhenItBlocksAnOrc() {
        UUID soldier = theirs("Dwarven Soldier"), orc = mine("Ironclaw Orcs");
        assertSize(resolve(blocks(declared(orc), Map.of(soldier, orc))), soldier, 2, 3);
    }

    @Test
    void goblinFlotillaGivesFirstStrikeUnlessItIsPaidFor() {
        UUID flotilla = mine("Goblin Flotilla"), giant = theirs("Hill Giant");
        mine("Mountain");
        GameState combat = main();
        while (sequencer.pendingChoice(combat).isEmpty()) combat = pass(combat);
        combat = rich(combat);
        GameState unpaid = resolve(blocks(attackFrom(no(combat), flotilla), Map.of(giant, flotilla)));
        assertTrue(has(unpaid, giant, "first_strike"));
        GameState paid = resolve(blocks(attackFrom(yes(combat), flotilla), Map.of(giant, flotilla)));
        assertFalse(has(paid, giant, "first_strike"));
    }

    @Test
    void icatianSkirmishersLeadTheirBand() {
        UUID skirmishers = mine("Icatian Skirmishers"), bear = mine("Grizzly Bears"), alone = mine("Hill Giant");
        theirs("Hill Giant");
        GameState state = main();
        while (state.step() != GameStep.DECLARE_ATTACKERS) state = onwards(state);
        state = resolve(sequencer.declareAttackers(state, t.one, List.of(skirmishers, bear, alone), List.of(List.of(skirmishers, bear))).state());
        assertTrue(has(state, bear, "first_strike"));
        assertFalse(has(state, alone, "first_strike"));
    }

    @Test
    void creaturesThatDoSomethingElseWhenTheyAreNotBlocked() {
        UUID zealot = mine("Farrel's Zealot"), mindstab = mine("Mindstab Thrull"), necrite = mine("Necrite"), giant = theirs("Hill Giant");
        for (int i = 0; i < 4; i++) hand(t.two, "Mountain");
        GameState main = main();
        GameState shot = blocks(attackFrom(main, zealot), Map.of());
        shot = resolve(answerIfTarget(shot, giant));
        GameState hit = resolve(yes(shot)), missed = resolve(no(shot));
        assertEquals(Zone.GRAVEYARD, zone(hit, giant));
        assertEquals(20, life(nextTurn(hit), t.two));
        assertEquals(18, life(nextTurn(missed), t.two));
        GameState mind = resolve(yes(resolve(blocks(attackFrom(main, mindstab), Map.of()))));
        int before = handSize(main, t.two);
        assertEquals(t.two, asked(mind).playerId());
        mind = resolve(answer(mind, 3));
        assertEquals(before - 3, handSize(mind, t.two));
        assertEquals(Zone.GRAVEYARD, zone(mind, mindstab));
        GameState dead = resolve(yes(resolve(answerIfTarget(blocks(attackFrom(main, necrite), Map.of()), giant))));
        assertEquals(Zone.GRAVEYARD, zone(dead, giant));
        assertEquals(Zone.GRAVEYARD, zone(dead, necrite));
    }

    /** A target is only asked for when there is more than one. */
    private GameState answerIfTarget(GameState state, UUID target) {
        return sequencer.pendingChoice(state).isPresent() ? choose(state, target) : state;
    }

    @Test
    void farrelsMantleHitsAnotherCreature() {
        UUID bear = mine("Grizzly Bears"), mantle = hand(t.one, "Farrel's Mantle"), giant = theirs("Wall of Stone");
        GameState state = blocks(attackFrom(resolve(cast(main(), t.one, mantle, bear)), bear), Map.of());
        state = resolve(answerIfTarget(state, giant));
        GameState hit = resolve(yes(state));
        assertEquals(4, hit.cardInstances().get(giant).markedDamage());
        assertEquals(20, life(nextTurn(hit), t.two));
        assertEquals(18, life(nextTurn(resolve(no(state))), t.two));
    }

    @Test
    void delifsConeAndCubeWaitForAnUnblockedAttack() {
        UUID cone = mine("Delif's Cone"), cube = mine("Delif's Cube"), giant = mine("Hill Giant"), blocker = theirs("Grizzly Bears");
        GameState main = main(), coned = resolve(useFor(main, cone, "watch", giant));
        GameState asked = resolve(blocks(attackFrom(coned, giant), Map.of()));
        GameState gained = resolve(yes(asked));
        assertEquals(23, life(gained, t.one));
        assertEquals(20, life(nextTurn(gained), t.two));
        assertEquals(17, life(nextTurn(resolve(no(asked))), t.two));
        GameState blocked = resolve(blocks(attackFrom(coned, giant), Map.of(blocker, giant)));
        assertTrue(sequencer.pendingChoice(blocked).isEmpty());
        GameState cubed = resolve(blocks(attackFrom(resolve(useFor(main, cube, "watch", giant)), giant), Map.of()));
        assertEquals(1, counters(cubed, cube, "cube"));
        assertEquals(20, life(nextTurn(cubed), t.two));
        assertEquals(0, counters(resolve(useFor(cubed, cube, "regenerate", giant)), cube, "cube"));
    }

    @Test
    void heroismAsksForEveryRedAttacker() {
        UUID heroism = mine("Heroism"), one = theirs("Hill Giant"), two = theirs("Hill Giant"), bear = theirs("Grizzly Bears");
        List<UUID> lions = List.of(mine("Savannah Lions"), mine("Savannah Lions"));
        GameState turn = passUntil(nextTurn(main()), GameStep.PRECOMBAT_MAIN);
        while (turn.step() != GameStep.DECLARE_ATTACKERS) turn = onwards(turn);
        turn = sequencer.choose(turn, t.two, List.of(one, two, bear)).state();
        turn = pass(turn);
        GameState asked = resolve(choose(useFor(turn, heroism, "sac"), lions.getFirst()));
        assertEquals(t.two, asked(asked).playerId());
        assertEquals(Set.of(one, two), Set.copyOf(asked(asked).options()));
        GameState paid = choose(rich(asked), one);
        paid = resolve(yes(paid));
        paid = resolve(no(paid));
        assertEquals(20 - 3 - 2, life(nextTurn(paid), t.one));
        assertEquals(20 - 2, life(nextTurn(resolve(no(asked))), t.one));
    }

    @Test
    void tidalFlatsHelpsTheBlockers() {
        UUID flats = mine("Tidal Flats"), blocker = mine("Grizzly Bears"), other = mine("Grizzly Bears"), one = theirs("Hill Giant"), two = theirs("Hill Giant"), flier = theirs("Air Elemental");
        GameState turn = passUntil(nextTurn(main()), GameStep.PRECOMBAT_MAIN);
        turn = blocks(attackFrom(turn, one, two, flier), Map.of(blocker, one, other, two));
        GameState asked = resolve(useFor(turn.priority().playerWithPriority().orElseThrow().equals(t.one) ? turn : pass(turn), flats, "took"));
        assertEquals(Set.of(one, two), Set.copyOf(asked(asked).options()));
        GameState paid = resolve(no(resolve(yes(choose(rich(asked), one)))));
        assertFalse(has(paid, blocker, "first_strike"));
        assertTrue(has(paid, other, "first_strike"));
    }

    @Test
    void sporeCloudEndsTheFight() {
        UUID cloud = hand(t.one, "Spore Cloud"), giant = mine("Hill Giant"), blocker = theirs("Grizzly Bears"), idle = theirs("Grizzly Bears");
        GameState state = resolve(cast(blocks(attackFrom(main(), giant), Map.of(blocker, giant)), t.one, cloud, null));
        assertTrue(tapped(state, blocker) && !tapped(state, idle));
        GameState theirTurn = passUntil(nextTurn(state), GameStep.PRECOMBAT_MAIN);
        assertEquals(Zone.BATTLEFIELD, zone(theirTurn, blocker));
        assertTrue(tapped(theirTurn, blocker));
        GameState mine = passUntil(nextTurn(theirTurn), GameStep.PRECOMBAT_MAIN);
        assertTrue(tapped(mine, giant));
        assertFalse(tapped(passUntil(nextTurn(mine), GameStep.PRECOMBAT_MAIN), blocker));
    }

    @Test
    void elvenFortressAndScout() {
        UUID fortress = mine("Elven Fortress"), scout = mine("Elvish Scout"), giant = mine("Hill Giant"), blocker = theirs("Grizzly Bears");
        GameState state = blocks(attackFrom(main(), giant), Map.of(blocker, giant));
        assertSize(resolve(useFor(state, fortress, "+0/+1", blocker)), blocker, 2, 3);
        assertThrows(GameRuleViolation.class, () -> useFor(state, fortress, "+0/+1", giant));
        GameState back = resolve(useFor(state, scout, "untap", giant));
        assertFalse(tapped(back, giant));
        assertEquals(0, passUntil(back, GameStep.POSTCOMBAT_MAIN).cardInstances().get(giant).markedDamage());
        assertEquals(Zone.BATTLEFIELD, zone(nextTurn(back), blocker));
    }

    @Test
    void vodalianKnightsNeedIslands() {
        UUID knights = mine("Vodalian Knights"), island = mine("Island"), rain = hand(t.one, "Stone Rain");
        GameState dry = main();
        assertThrows(RuntimeException.class, () -> attackFrom(dry, knights));
        assertTrue(has(resolve(useFor(dry, knights, "flying")), knights, "flying"));
        theirs("Island");
        assertDoesNotThrow(() -> attackFrom(main(), knights));
        GameState without = resolve(cast(dry, t.one, rain, island));
        assertEquals(Zone.GRAVEYARD, zone(without, knights));
    }

    @Test
    void tourachsGateTapsItsLand() {
        UUID swamp = mine("Swamp"), theirs = theirs("Swamp"), gate = hand(t.one, "Tourach's Gate"), giant = mine("Hill Giant"), thrull = mine("Basal Thrull");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> cast(main, t.one, gate, theirs));
        GameState state = resolve(cast(main, t.one, gate, swamp));
        state = resolve(useFor(state, gate, "sac"));
        assertEquals(3, counters(state, gate, "time"));
        assertEquals(Zone.GRAVEYARD, zone(state, thrull));
        GameState fight = resolve(useFor(attackFrom(state, giant).step() == GameStep.DECLARE_BLOCKERS && sequencer.pendingChoice(attackFrom(state, giant)).isPresent()
                ? blocks(attackFrom(state, giant), Map.of()) : attackFrom(state, giant), gate, "+2/-1"));
        assertSize(fight, giant, 5, 2);
        assertTrue(tapped(fight, swamp));
        assertThrows(GameRuleViolation.class, () -> useFor(fight, gate, "+2/-1"));
        GameState last = resolve(upkeep(with(state, gate, "time", 1)));
        assertEquals(Zone.GRAVEYARD, zone(last, gate));
        assertEquals(2, counters(resolve(upkeep(state)), gate, "time"));
    }

    // Control

    @Test
    void seasingerCallsAcrossTheWater() {
        UUID singer = mine("Seasinger"), giant = theirs("Hill Giant"), twiddle = hand(t.one, "Twiddle");
        mine("Island");
        GameState dry = main();
        assertThrows(GameRuleViolation.class, () -> useFor(dry, singer, "gain_control", giant));
        theirs("Island");
        GameState state = resolve(useFor(main(), singer, "gain_control", giant));
        assertEquals(t.one, state.cardInstances().get(giant).controllerId());
        GameState turned = resolve(cast(state, t.one, twiddle, singer));
        while (sequencer.pendingChoice(turned).isPresent()) turned = resolve(yes(turned));
        assertFalse(tapped(turned, singer));
        assertEquals(t.two, turned.cardInstances().get(giant).controllerId());
    }

    @Test
    void thrullChampionLeadsThrulls() {
        UUID champion = mine("Thrull Champion"), theirs = theirs("Basal Thrull"), bear = theirs("Grizzly Bears"), swords = hand(t.one, "Swords to Plowshares");
        GameState main = main();
        assertSize(main, champion, 3, 3);
        assertSize(main, theirs, 2, 3);
        assertThrows(GameRuleViolation.class, () -> useFor(main, champion, "gain_control", bear));
        GameState state = resolve(useFor(main, champion, "gain_control", theirs));
        assertEquals(t.one, state.cardInstances().get(theirs).controllerId());
        assertEquals(t.one, nextTurn(nextTurn(state)).cardInstances().get(theirs).controllerId());
        assertEquals(t.two, resolve(cast(state, t.one, swords, champion)).cardInstances().get(theirs).controllerId());
    }

    // Lands and enchantments against colors

    @Test
    void raidingPartyBurnsThePlainsThatNobodyDefends() {
        UUID party = mine("Raiding Party"), orc = mine("Ironclaw Orcs"), lions = theirs("Savannah Lions"), bear = theirs("Grizzly Bears"), own = mine("Plains");
        List<UUID> plains = List.of(theirs("Plains"), theirs("Plains"), theirs("Plains"));
        UUID disenchant = hand(t.two, "Disenchant"), island = theirs("Island");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> cast(pass(main), t.two, disenchant, party));
        GameState asked = resolve(useFor(main, party, "sac"));
        assertEquals(t.two, asked(asked).playerId());
        assertEquals(List.of(lions), asked(asked).options());
        GameState saved = choose(asked, lions);
        assertEquals(2, asked(saved).maximum());
        saved = resolve(choose(saved, plains.get(0), plains.get(1)));
        assertEquals(List.of(Zone.BATTLEFIELD, Zone.BATTLEFIELD, Zone.GRAVEYARD, Zone.GRAVEYARD, Zone.BATTLEFIELD),
                List.of(zone(saved, plains.get(0)), zone(saved, plains.get(1)), zone(saved, plains.get(2)), zone(saved, own), zone(saved, island)));
        assertTrue(tapped(saved, lions) && !tapped(saved, bear));
        assertEquals(Zone.GRAVEYARD, zone(saved, orc));
        GameState burnt = resolve(no(asked));
        for (UUID each : plains) assertEquals(Zone.GRAVEYARD, zone(burnt, each));
    }

    @ParameterizedTest
    @CsvSource({"Thelon's Chant,Swamp", "Tourach's Chant,Forest"})
    void theChantsPunishLands(String name, String land) {
        UUID chant = mine(name), bear = mine("Grizzly Bears"), played = hand(t.one, land), other = hand(t.one, "Island");
        GameState main = rich(resolve(yes(resolve(rich(passUntil(sequencer.start(library().state(1, GameStep.UNTAP)).state(), GameStep.UPKEEP))))));
        main = passUntil(main, GameStep.PRECOMBAT_MAIN);
        assertEquals(Zone.BATTLEFIELD, zone(main, chant));
        GameState asked = resolve(sequencer.playLand(main, t.one, played).state());
        assertSize(resolve(choose(asked, bear)), bear, 1, 1);
        assertEquals(20, life(resolve(choose(asked, bear)), t.one));
        assertEquals(17, life(resolve(no(asked)), t.one));
        assertTrue(sequencer.playLand(main, t.one, other).state().stack().isEmpty());
    }

    @Test
    void thelonsCurseMakesBlueCreaturesCostToUntap() {
        mine("Thelon's Curse");
        UUID one = theirs("Air Elemental"), two = theirs("Air Elemental"), bear = theirs("Grizzly Bears");
        GameState state = main();
        for (UUID each : List.of(one, two, bear)) state = Zones.withCard(state, state.cardInstances().get(each).withTapped(true));
        state = nextTurn(state);
        while (sequencer.pendingChoice(state).isEmpty()) state = pass(state);
        assertTrue(tapped(state, one) && !tapped(state, bear));
        assertEquals(t.two, asked(state).playerId());
        GameState paid = resolve(yes(choose(pools(state, ManaPool.of("U"), t.two), one)));
        assertTrue(!tapped(paid, one) && tapped(paid, two));
        assertTrue(pool(paid, t.two).equals(ManaPool.empty()));
    }

    @Test
    void theloniteMonkAndDruidUseTheForest() {
        UUID monk = mine("Thelonite Monk"), druid = mine("Thelonite Druid"), elves = mine("Llanowar Elves"), giant = mine("Hill Giant"), island = theirs("Island"), forest = mine("Forest");
        GameState main = main(), state = resolve(choose(useFor(main, monk, "land=Forest", island), elves));
        assertTrue(sequencer.project(nextTurn(nextTurn(state))).characteristics(island).subtypes().contains("Forest"));
        GameState grown = resolve(choose(useFor(main, druid, "=2/3"), giant));
        assertSize(grown, forest, 2, 3);
        assertTrue(sequencer.project(grown).characteristics(forest).isLand());
        assertFalse(sequencer.project(nextTurn(grown)).characteristics(forest).isCreature());
    }

    // Counterspells and discard

    @Test
    void thrullWizardAcceptsTwoPrices() {
        UUID wizard = mine("Thrull Wizard"), knight = hand(t.two, "Black Knight");
        GameState turn = passUntil(nextTurn(main()), GameStep.PRECOMBAT_MAIN);
        GameState spell = pass(cast(turn, t.two, knight, null)), asked = resolveTop(useFor(spell, wizard, "counter", spell.stack().getLast().objectId()));
        assertEquals(t.two, asked(asked).playerId());
        assertEquals(Zone.GRAVEYARD, zone(resolve(pick(asked, "Do not pay")), knight));
        GameState black = pick(pools(asked, ManaPool.of("B"), t.two), "Pay {B}");
        assertEquals(Zone.BATTLEFIELD, zone(resolve(yes(black)), knight));
        assertEquals(Zone.GRAVEYARD, zone(resolve(no(black)), knight));
        assertEquals(Zone.BATTLEFIELD, zone(resolve(yes(pick(pools(asked, ManaPool.of("RRR"), t.two), "Pay {3}"))), knight));
    }

    @Test
    void vodalianMageAsksForOneMana() {
        UUID mage = mine("Vodalian Mage"), giant = hand(t.two, "Hill Giant");
        GameState turn = passUntil(nextTurn(main()), GameStep.PRECOMBAT_MAIN);
        GameState spell = pass(cast(turn, t.two, giant, null)), asked = resolveTop(useFor(spell, mage, "counter", spell.stack().getLast().objectId()));
        assertEquals(Zone.GRAVEYARD, zone(resolve(no(asked)), giant));
        assertEquals(Zone.BATTLEFIELD, zone(resolve(yes(rich(asked))), giant));
    }

    @Test
    void hymnToTourachTakesTwoCards() {
        UUID hymn = hand(t.one, "Hymn to Tourach");
        for (int i = 0; i < 4; i++) hand(t.two, "Mountain");
        GameState main = main(), state = resolve(cast(main, t.one, hymn, t.two.value()));
        assertEquals(handSize(main, t.two) - 2, handSize(state, t.two));
        assertTrue(sequencer.pendingChoice(state).isEmpty(), "Nobody chooses");
    }

    @Test
    void discardingForSomething() {
        UUID cylix = mine("Draconian Cylix"), armorer = mine("Dwarven Armorer"), ring = mine("Ring of Renewal"), bear = mine("Grizzly Bears");
        for (int i = 0; i < 3; i++) hand(t.one, "Mountain");
        GameState main = main();
        int before = handSize(main, t.one);
        assertEquals(before - 1, handSize(resolve(useFor(main, cylix, "regenerate", bear)), t.one));
        GameState asked = resolve(answer(useFor(main, armorer, "+0/+1", bear), 1));
        assertSize(resolve(pick(asked, "+0/+1 counter")), bear, 2, 3);
        assertSize(resolve(pick(asked, "+1/+0 counter")), bear, 3, 2);
        assertEquals(before + 1, handSize(resolve(useFor(main, ring, "draw")), t.one));
    }

    // Creatures

    @Test
    void deepSpawnEatsTheLibraryAndHides() {
        UUID spawn = mine("Deep Spawn"), warrior = mine("Homarid Warrior"), bolt = hand(t.two, "Lightning Bolt");
        GameState upkeep = resolve(passUntil(sequencer.start(library().state(1, GameStep.UNTAP)).state(), GameStep.UPKEEP));
        int library = upkeep.players().get(t.one).library().size();
        assertEquals(library - 2, resolve(yes(upkeep)).players().get(t.one).library().size());
        assertEquals(Zone.GRAVEYARD, zone(resolve(no(upkeep)), spawn));
        GameState main = passUntil(resolve(yes(upkeep)), GameStep.PRECOMBAT_MAIN);
        for (UUID each : List.of(spawn, warrior)) {
            GameState hidden = resolve(useFor(main, each, "shroud"));
            assertTrue(tapped(hidden, each) && has(hidden, each, "shroud"));
            assertThrows(GameRuleViolation.class, () -> cast(pass(hidden), t.two, bolt, each));
            GameState next = nextTurn(nextTurn(hidden));
            assertTrue(tapped(next, each) && !has(next, each, "shroud"));
        }
    }

    @Test
    void breedingPitMakesThrulls() {
        UUID pit = mine("Breeding Pit");
        GameState upkeep = resolve(rich(passUntil(sequencer.start(library().state(1, GameStep.UNTAP)).state(), GameStep.UPKEEP)));
        assertEquals(Zone.GRAVEYARD, zone(resolve(no(upkeep)), pit));
        GameState paid = nextTurn(resolve(yes(upkeep)));
        assertEquals(1, tokens(paid).size());
        assertSize(paid, tokens(paid).getFirst(), 0, 1);
        assertEquals(1, tokens(nextTurn(paid)).size(), "Only at the end of its controller's turn");
    }

    @Test
    void creaturesThatPump() {
        UUID dwarf = mine("Dwarven Lieutenant"), soldier = mine("Icatian Lieutenant"), priest = mine("Icatian Priest"), scout = mine("Icatian Scout"), infantry = mine("Icatian Infantry"),
                leitbur = mine("Order of Leitbur"), ebon = mine("Order of the Ebon Hand"), veteran = mine("Orcish Veteran"), merfolk = mine("River Merfolk"), bear = theirs("Grizzly Bears"), medic = mine("Combat Medic");
        GameState main = main();
        assertSize(resolve(useFor(main, dwarf, "+1/+0", dwarf)), dwarf, 2, 2);
        assertThrows(GameRuleViolation.class, () -> useFor(main, dwarf, "+1/+0", bear));
        assertSize(resolve(useFor(main, soldier, "+1/+0", infantry)), infantry, 2, 1);
        assertSize(resolve(useFor(main, priest, "+1/+1", bear)), bear, 3, 3);
        assertTrue(has(resolve(useFor(main, scout, "first_strike", bear)), bear, "first_strike"));
        assertTrue(has(resolve(useFor(main, infantry, "banding")), infantry, "banding"));
        assertTrue(has(resolve(useFor(main, infantry, "first_strike")), infantry, "first_strike"));
        assertSize(resolve(useFor(main, leitbur, "+1/+0")), leitbur, 3, 1);
        assertSize(resolve(useFor(main, ebon, "+1/+0")), ebon, 3, 1);
        assertTrue(has(main, leitbur, "protection_B") && has(main, ebon, "protection_W"));
        assertTrue(has(resolve(useFor(main, veteran, "first_strike")), veteran, "first_strike"));
        assertTrue(has(resolve(useFor(main, merfolk, "landwalk")), merfolk, "landwalk_mountain"));
        UUID bolt = hand(t.two, "Lightning Bolt");
        GameState safe = resolve(useFor(main(), medic, "prevent_damage", t.one.value()));
        assertEquals(18, life(resolve(cast(pass(safe), t.two, bolt, t.one.value())), t.one));
    }

    @Test
    void thrullsGiveThemselvesUp() {
        UUID armor = mine("Armor Thrull"), bear = mine("Grizzly Bears"), retainer = hand(t.one, "Thrull Retainer"), bolt = hand(t.one, "Lightning Bolt");
        GameState main = main();
        assertSize(resolve(useFor(main, armor, "+1/+2", bear)), bear, 3, 4);
        GameState worn = resolve(cast(main, t.one, retainer, bear));
        assertSize(worn, bear, 3, 3);
        GameState saved = resolve(cast(resolve(useFor(worn, retainer, "regenerate")), t.one, bolt, bear));
        assertEquals(Zone.GRAVEYARD, zone(saved, retainer));
        assertEquals(Zone.BATTLEFIELD, zone(saved, bear));
    }

    @Test
    void icatianTownHasFourCitizens() {
        UUID town = hand(t.one, "Icatian Town");
        GameState state = resolve(cast(main(), t.one, town, null));
        assertEquals(4, tokens(state).size());
        assertSize(state, tokens(state).getFirst(), 1, 1);
    }

    @Test
    void dwarvenCatapultDividesEvenly() {
        UUID catapult = hand(t.one, "Dwarven Catapult"), one = theirs("Hill Giant"), two = theirs("Craw Wurm"), mine = mine("Grizzly Bears");
        GameState state = resolve(castX(main(), t.one, catapult, t.two.value(), 5));
        assertEquals(List.of(2, 2, 0), List.of(one, two, mine).stream().map(id -> state.cardInstances().get(id).markedDamage()).toList());
    }

    @Test
    void tappingAndHolding() {
        UUID shaman = mine("Homarid Shaman"), hunter = mine("Elvish Hunter"), bear = theirs("Grizzly Bears"), giant = theirs("Hill Giant"), shield = mine("Spirit Shield"), sword = mine("Zelyon Sword");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> useFor(main, shaman, "tap", giant));
        GameState held = resolve(useFor(resolve(useFor(main, shaman, "tap", bear)), hunter, "misses_untap", bear));
        assertTrue(tapped(nextTurn(passUntil(nextTurn(held), GameStep.PRECOMBAT_MAIN)), bear));
        GameState third = passUntil(nextTurn(nextTurn(nextTurn(held))), GameStep.PRECOMBAT_MAIN);
        assertFalse(tapped(third, bear), "Only the next time");
        GameState armed = resolve(useFor(resolve(useFor(main, shield, "+0/+2", giant)), sword, "+2/+0", giant));
        assertSize(armed, giant, 5, 5);
        assertSize(nextTurn(armed), giant, 5, 5);
        assertSize(Zones.withCard(armed, armed.cardInstances().get(sword).withTapped(false)), giant, 3, 5);
    }

    @Test
    void svyelunitePriestWorksInTheUpkeep() {
        UUID priest = mine("Svyelunite Priest"), bear = mine("Grizzly Bears");
        GameState upkeep = passUntil(sequencer.start(library().state(1, GameStep.UNTAP)).state(), GameStep.UPKEEP);
        assertTrue(has(resolve(useFor(upkeep, priest, "shroud", bear)), bear, "shroud"));
        assertThrows(GameRuleViolation.class, () -> useFor(passUntil(upkeep, GameStep.PRECOMBAT_MAIN), priest, "shroud", bear));
    }

    @Test
    void coinsDecideForOrcsAndKites() {
        UUID captain = mine("Orcish Captain"), orc = mine("Ironclaw Orcs"), kites = mine("Goblin Kites"), bear = mine("Grizzly Bears"), giant = mine("Hill Giant");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> useFor(main, kites, "flying", giant));
        Set<String> sizes = new HashSet<>(), kept = new HashSet<>();
        for (int i = 0; i < 24; i++) {
            GameState flipped = resolve(useFor(main, captain, "flip", orc));
            sizes.add(zone(flipped, orc) == Zone.BATTLEFIELD ? sequencer.project(flipped).characteristics(orc).power() + "" : "dead");
            GameState flying = resolve(useFor(main, kites, "flying", bear));
            assertTrue(has(flying, bear, "flying"));
            kept.add(zone(nextTurn(flying), bear).name());
        }
        assertEquals(Set.of("4", "dead"), sizes);
        assertEquals(Set.of("BATTLEFIELD", "GRAVEYARD"), kept);
    }

    @Test
    void orcishSpyLooksAtThreeCards() {
        UUID spy = mine("Orcish Spy");
        GameState state = resolve(useFor(main(), spy, "look", t.two.value()));
        assertEquals(t.one, asked(state).playerId());
        assertEquals(state.players().get(t.two).library().subList(0, 3), asked(state).options());
    }
}
