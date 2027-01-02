package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.engine.AutoTap.Doubt;
import org.osswe.mtg.engine.AutoTap.Plan;
import org.osswe.mtg.engine.AutoTap.Tap;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class AutoTapTest extends CardRulesTest {
    /** The first main phase with nothing in the mana pools. */
    private GameState dry() { return pools(main(), ManaPool.empty(), null); }

    private Plan plan(GameState state, UUID card, int x, UUID... targets) { return sequencer.planPayment(state, t.one, card, null, List.of(targets), x); }

    private static Set<UUID> tapped(Plan plan) { return plan.taps().stream().map(Tap::cardId).collect(Collectors.toSet()); }

    private GameState castTapping(GameState state, UUID card, int x, UUID... targets) {
        return sequencer.castSpell(state, t.one, card, null, List.of(targets), x, plan(state, card, x, targets).taps()).state();
    }

    private Optional<LegalAction> offered(GameState state, UUID card) {
        return new LegalChoices(sequencer).actionsWithAutoTap(state, t.one).stream()
                .filter(action -> action.cardId().equals(card) && (action.kind() == LegalChoices.ActionKind.CAST || action.kind() == LegalChoices.ActionKind.USE_ABILITY)).findFirst();
    }

    private Set<UUID> tappedCards(GameState state) {
        return state.cardInstances().values().stream().filter(CardInstance::tapped).map(CardInstance::instanceId).collect(Collectors.toSet());
    }

    @Test
    void allManaTapsWhatHasNoOtherPrice() {
        UUID mountain = mine("Mountain"), ring = mine("Sol Ring"), vault = mine("Mana Vault"), elves = mine("Llanowar Elves");
        mine("City of Brass");
        mine("Black Lotus");
        theirs("Mountain");
        GameState state = dry();
        List<Tap> all = sequencer.allMana(state, t.one);
        EngineResult made = sequencer.tapForMana(state, t.one, all);
        assertEquals(Set.of(mountain, ring, vault, elves), tappedCards(made.state()));
        assertEquals(ManaPool.of("RGCCCCC"), made.state().players().get(t.one).manaPool());
        assertTrue(RulesSequencer.onlyMadeMana(state, made));
        assertEquals(List.of(), sequencer.allMana(state, t.two));
    }

    /** A target must still be there when the cost has been paid, so the last mana cannot come from the target itself. */
    @Test
    void aTargetThatWouldBeSacrificedForTheCostIsNotOffered() {
        UUID icy = mine("Icy Manipulator"), lotus = mine("Black Lotus"), ring = theirs("Sol Ring"), disenchant = hand(t.one, "Disenchant");
        GameState state = dry();
        assertEquals(Set.of(icy, ring), Set.copyOf(offered(state, icy).orElseThrow().targets()));
        assertEquals(Set.of(icy, ring), Set.copyOf(offered(state, disenchant).orElseThrow().targets()));
        for (UUID target : offered(state, disenchant).orElseThrow().targets()) castTapping(state, disenchant, 0, target);
        mine("Plains");
        mine("Plains");
        assertTrue(offered(dry(), icy).orElseThrow().targets().contains(lotus));
        assertTrue(offered(dry(), disenchant).orElseThrow().targets().contains(lotus));
    }

    @Test
    void allManaMakesTheColorsTheHandAsksFor() {
        mine("Badlands");
        mine("Badlands");
        mine("Swamp");
        hand(t.one, "Hypnotic Specter");
        hand(t.one, "Lightning Bolt");
        GameState state = dry();
        assertEquals(ManaPool.of("BBR"), sequencer.tapForMana(state, t.one, sequencer.allMana(state, t.one)).state().players().get(t.one).manaPool());
    }

    @Test
    void manaIsTakenBackOneAtATimeOrAllTogether() {
        UUID mountain = mine("Mountain"), ring = mine("Sol Ring");
        GameState state = dry();
        List<Tap> all = sequencer.allMana(state, t.one);
        GameState made = sequencer.tapForMana(state, t.one, all).state();
        GameState one = sequencer.undoMana(made, t.one, state, all.stream().filter(tap -> tap.cardId().equals(mountain)).toList()).state();
        assertEquals(Set.of(mountain), tappedCards(one));
        assertEquals(ManaPool.of("R"), one.players().get(t.one).manaPool());
        assertTrue(one.revision() > made.revision());
        GameState none = sequencer.undoMana(one, t.one, state, List.of()).state();
        assertEquals(Set.of(), tappedCards(none));
        assertEquals(0, none.players().get(t.one).manaPool().total());
        assertTrue(none.revision() > one.revision());
        assertFalse(none.cardInstances().get(ring).tapped());
    }

    @Test
    void manaThatHadAPriceCannotBeTakenBack() {
        for (String name : List.of("City of Brass", "Black Lotus")) {
            UUID card = mine(name);
            GameState state = dry();
            assertFalse(RulesSequencer.onlyMadeMana(state, sequencer.tapForMana(state, t.one, List.of(new Tap(card, sequencer.manaAbilities(state, card).getFirst().mana())))), name);
        }
    }

    @Test
    void whatHasTheFewestOptionsIsTappedFirst() {
        UUID city = mine("City of Brass"), badlands = mine("Badlands"), mountain = mine("Mountain"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = dry();
        assertEquals(List.of(new Tap(mountain, "R")), plan(state, bolt, 0, t.two.value()).taps());
        assertEquals(Set.of(), plan(state, bolt, 0, t.two.value()).doubts());
        GameState after = castTapping(state, bolt, 0, t.two.value());
        assertTrue(after.cardInstances().get(mountain).tapped());
        assertFalse(after.cardInstances().get(badlands).tapped() || after.cardInstances().get(city).tapped());
        assertEquals(0, after.players().get(t.one).manaPool().total());
        assertEquals(17, life(resolve(after), t.two));
    }

    @Test
    void aDualLandIsUsedBeforeALandThatHurts() {
        UUID city = mine("City of Brass"), badlands = mine("Badlands"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = dry();
        assertEquals(Set.of(badlands), tapped(plan(state, bolt, 0, t.two.value())));
        assertFalse(state.cardInstances().get(city).tapped());
    }

    @Test
    void colorsForTheOtherCardsInTheHandAreSpared() {
        UUID island = mine("Island"), mountain = mine("Mountain"), sol = mine("Mox Pearl"), stone = hand(t.one, "Fellwar Stone");
        hand(t.one, "Counterspell");
        assertEquals(Set.of(mountain, sol), tapped(plan(dry(), stone, 0)));
        assertFalse(tapped(plan(dry(), stone, 0)).contains(island));
    }

    @Test
    void thePlayerIsAskedWhenAColorTheyNeedRunsOut() {
        // One of the two lands must go. Then either the red or the blue card cannot be cast.
        mine("Island");
        mine("Mountain");
        UUID ring = hand(t.one, "Sol Ring");
        hand(t.one, "Lightning Bolt");
        hand(t.one, "Unsummon");
        assertEquals(Set.of(Doubt.COLORS), plan(dry(), ring, 0).doubts());
    }

    @Test
    void aSacrificeIsTheLastWayOutAndThePlayerIsAsked() {
        UUID lotus = mine("Black Lotus"), swamp = mine("Swamp"), ritual = hand(t.one, "Dark Ritual"), knight = hand(t.one, "Hypnotic Specter");
        GameState state = dry();
        assertEquals(Set.of(swamp), tapped(plan(state, ritual, 0)));
        Plan specter = plan(state, knight, 0);
        assertEquals(List.of(new Tap(lotus, "BBB")), specter.taps());
        assertEquals(Set.of(Doubt.SACRIFICE), specter.doubts());
    }

    @Test
    void damageForTappingIsAskedAboutAndGoesOnTheStackAboveTheSpell() {
        UUID city = mine("City of Brass"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = dry();
        Plan plan = plan(state, bolt, 0, t.two.value());
        assertEquals(List.of(new Tap(city, "R")), plan.taps());
        assertEquals(Set.of(Doubt.CONSEQUENCE), plan.doubts());
        GameState after = castTapping(state, bolt, 0, t.two.value());
        assertEquals(2, after.stack().size());
        assertEquals(StackObjectKind.TRIGGERED_ABILITY, after.stack().getLast().kind());
        after = resolveTop(after);
        assertEquals(19, life(after, t.one));
        assertEquals(20, life(after, t.two));
    }

    @Test
    void whatOtherCardsDoWhenALandIsTappedIsSeen() {
        UUID mountain = mine("Mountain"), mox = mine("Mox Ruby"), bolt = hand(t.one, "Lightning Bolt");
        assertEquals(1, plan(dry(), bolt, 0, t.two.value()).taps().size());
        theirs("Manabarbs");
        Plan plan = plan(dry(), bolt, 0, t.two.value());
        assertEquals(Set.of(mox), tapped(plan));
        assertFalse(tapped(plan).contains(mountain));
    }

    @Test
    void creaturesAndUtilityLandsAreKeptForTheirOtherUse() {
        UUID elves = mine("Llanowar Elves"), forest = mine("Forest"), factory = mine("Mishra's Factory"), growth = hand(t.one, "Giant Growth"), ring = hand(t.one, "Sol Ring");
        GameState state = dry();
        assertEquals(Set.of(forest), tapped(plan(state, growth, 0, elves)));
        assertEquals(Set.of(forest), tapped(plan(state, ring, 0)));
        assertFalse(state.cardInstances().get(factory).tapped());
    }

    @Test
    void noMoreManaThanNeededIsMade() {
        UUID ring = mine("Sol Ring"), island = mine("Island"), mox = hand(t.one, "Sol Ring"), stone = hand(t.one, "Fellwar Stone");
        GameState state = dry();
        assertEquals(Set.of(island), tapped(plan(state, mox, 0)));
        assertEquals(Set.of(ring), tapped(plan(state, stone, 0)));
    }

    @Test
    void manaInThePoolIsSpentFirst() {
        UUID mountain = mine("Mountain"), stone = hand(t.one, "Fellwar Stone");
        mine("Mountain");
        GameState state = pools(dry(), new ManaPool(0, 0, 0, 1, 0, 0), t.one);
        assertEquals(1, plan(state, stone, 0).taps().size());
        GameState full = pools(dry(), new ManaPool(0, 0, 0, 2, 0, 0), t.one);
        assertEquals(List.of(), plan(full, stone, 0).taps());
        assertFalse(sequencer.castSpell(full, t.one, stone, null, List.of(), 0, List.of()).state().cardInstances().get(mountain).tapped());
    }

    /** Three red mana from Black Lotus can pay for all of Manabarbs, or for the red part only. */
    @Test
    void thePlayerDecidesHowMuchOfTheUnspentManaIsUsed() {
        UUID barbs = hand(t.one, "Manabarbs");
        for (int i = 0; i < 4; i++) mine("Plains");
        GameState state = pools(main(), ManaPool.of("RRR"), null);
        assertEquals(Set.of(), plan(state, barbs, 0).doubts(), "Nothing else can use the mana");
        assertEquals("", plan(state, barbs, 0).keep());
        hand(t.one, "Lightning Bolt");
        state = pools(main(), ManaPool.of("RRR"), null);
        Plan plan = plan(state, barbs, 0);
        assertTrue(plan.doubts().contains(Doubt.FLOATING) && plan.choice());
        assertEquals(1, plan.taps().size());
        List<Tap> lands = plan.sources().stream().map(source -> new Tap(source.cardId(), "W")).toList();
        GameState start = state;
        GameState kept = sequencer.castSpell(start, t.one, barbs, null, List.of(), 0, lands.subList(0, 3), ManaPool.of("RR")).state();
        assertEquals(ManaPool.of("RR"), kept.players().get(t.one).manaPool());
        assertEquals(1, kept.stack().size());
        assertEquals(3, tappedCards(kept).size());
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(start, t.one, barbs, null, List.of(), 0, lands.subList(0, 2), ManaPool.of("RR")), "Too little is left");
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(start, t.one, barbs, null, List.of(), 0, lands, ManaPool.of("RRR")), "The red part must be paid with red");
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(start, t.one, barbs, null, List.of(), 0, lands, ManaPool.of("RRRR")), "Nobody can keep what they do not have");
    }

    @Test
    void unspentManaCanBeKeptFromAnAbilityToo() {
        UUID icy = mine("Icy Manipulator"), target = theirs("Mountain");
        mine("Plains");
        GameState state = pools(main(), ManaPool.of("R"), null);
        UUID plains = plan(state, icy, 0, target).sources().getFirst().cardId();
        GameState used = sequencer.activateAbility(state, t.one, icy, null, List.of(target), 0, List.of(new Tap(plains, "W")), ManaPool.of("R")).state();
        assertEquals(ManaPool.of("R"), used.players().get(t.one).manaPool());
        assertEquals(1, used.stack().size());
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(state, t.one, icy, null, List.of(target), 0, List.of(), ManaPool.of("R")));
    }

    @Test
    void exactlyTheRightManaIsNotAskedAbout() {
        UUID barbs = hand(t.one, "Manabarbs");
        hand(t.one, "Lightning Bolt");
        for (int i = 0; i < 4; i++) mine("Mountain");
        Plan plan = plan(pools(main(), ManaPool.of("RRRR"), null), barbs, 0);
        assertEquals(Set.of(), plan.doubts());
        assertFalse(plan.choice());
    }

    @Test
    void mishrasWorkshopOnlyPaysForArtifacts() {
        UUID workshop = mine("Mishra's Workshop"), stone = hand(t.one, "Fellwar Stone"), bears = hand(t.one, "Hill Giant");
        mine("Mountain");
        GameState state = dry();
        assertEquals(Set.of(workshop), tapped(plan(state, stone, 0)));
        assertTrue(offered(state, stone).isPresent());
        assertTrue(offered(state, bears).isEmpty());
        assertEquals(List.of(), plan(state, bears, 0).taps());
    }

    @Test
    void anAbilityIsNotPaidWithItsOwnPermanent() {
        UUID disk = mine("Nevinyrral's Disk"), land = mine("Island");
        GameState state = dry();
        LegalAction action = offered(state, disk).orElseThrow();
        assertEquals(List.of(land), action.taps());
        GameState after = sequencer.activateAbility(state, t.one, disk, action.ability(), List.of(), 0,
                sequencer.planPayment(state, t.one, disk, action.ability(), List.of(), 0).taps()).state();
        assertTrue(after.cardInstances().get(land).tapped() && after.cardInstances().get(disk).tapped());
        assertEquals(1, after.stack().size());
    }

    @Test
    void mishrasFactoryIsNotTappedToBecomeACreature() {
        UUID factory = mine("Mishra's Factory"), ring = mine("Sol Ring");
        GameState state = dry();
        LegalAction action = offered(state, factory).orElseThrow();
        assertEquals(List.of(ring), action.taps());
        Plan plan = sequencer.planPayment(state, t.one, factory, action.ability(), List.of(), 0);
        assertEquals(Set.of(ring), tapped(plan));
        assertTrue(plan.sources().stream().noneMatch(source -> source.cardId().equals(factory)));

        // Alone, it is only used if the player taps it first.
        GameState alone = Zones.withCard(state, state.cardInstances().get(ring).withTapped(true));
        assertTrue(offered(alone, factory).isEmpty());
        GameState tapped = Zones.withCard(pools(alone, new ManaPool(0, 0, 0, 0, 0, 1), t.one), alone.cardInstances().get(factory).withTapped(true));
        assertEquals(List.of(), offered(tapped, factory).orElseThrow().taps());
    }

    @Test
    void theHighestXCountsEverythingThatCanBeTapped() {
        for (int i = 0; i < 4; i++) mine("Mountain");
        mine("Sol Ring");
        UUID blast = hand(t.one, "Disintegrate");
        GameState state = dry();
        LegalAction action = offered(state, blast).orElseThrow();
        assertEquals(5, action.maximumX());
        assertEquals(1, action.taps().size());
        GameState after = castTapping(state, blast, 5, t.two.value());
        assertEquals(15, life(resolve(after), t.two));
        assertEquals(List.of(), plan(state, blast, 6, t.two.value()).taps());
    }

    @Test
    void onlyWhatThePlayerMayUseCanBeTapped() {
        UUID mountain = mine("Mountain"), foreign = theirs("Mountain"), stone = hand(t.one, "Fellwar Stone");
        GameState state = dry();
        for (List<Tap> taps : List.of(
                List.of(new Tap(mountain, "R"), new Tap(foreign, "R")),
                List.of(new Tap(mountain, "R"), new Tap(mountain, "R")),
                List.of(new Tap(mountain, "RR")),
                List.of(new Tap(mountain, "R")),
                List.of(new Tap(stone, "C"), new Tap(mountain, "R")),
                List.of(new Tap(UUID.randomUUID(), "R")))) {
            assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(state, t.one, stone, null, List.of(), 0, taps), taps.toString());
        }
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(state, t.two, stone, null, List.of(), 0, List.of(new Tap(foreign, "R"))));
    }

    @Test
    void thePlayerCanPayInAnotherWay() {
        UUID mountain = mine("Mountain"), badlands = mine("Badlands"), bolt = hand(t.one, "Lightning Bolt");
        GameState after = sequencer.castSpell(dry(), t.one, bolt, null, List.of(t.two.value()), 0, List.of(new Tap(badlands, "R"))).state();
        assertTrue(after.cardInstances().get(badlands).tapped());
        assertFalse(after.cardInstances().get(mountain).tapped());
    }

    /** Compares with trying every way to tap. */
    @Test
    void nothingBetterIsFoundByTryingEverything() {
        List<String> sources = List.of("Mountain", "Island", "Badlands", "Underground Sea", "City of Brass", "Mox Ruby", "Sol Ring", "Black Lotus", "Mana Vault", "Mishra's Factory", "Volcanic Island");
        List<String> costs = List.of("{R}", "{1}{R}", "{U}{U}", "{2}{B}", "{B}{B}{1}", "{3}{R}{U}", "{4}", "{R}{R}{R}", "{U}{B}{R}", "{5}{B}", "{1}{G}");
        Random random = new Random(11);
        int payable = 0;
        for (int round = 0; round < 400; round++) {
            TestTable table = new TestTable();
            for (int i = random.nextInt(1, 7); i > 0; i--) table.card(table.one, Zone.BATTLEFIELD, CATALOG.find(sources.get(random.nextInt(sources.size()))).orElseThrow());
            GameState state = table.state(3, GameStep.PRECOMBAT_MAIN);
            DerivedGameState derived = sequencer.project(state);
            ManaCost cost = ManaCost.parse(costs.get(random.nextInt(costs.size())));
            SpellEngine spells = new SpellEngine();
            AutoTap tapper = new AutoTap(spells, sequencer::project, state, derived, table.one);
            Optional<List<Tap>> found = tapper.taps(List.of(cost), null, null, List.of());
            long best = cheapest(spells, state, derived, table.one, new ArrayList<>(state.players().get(table.one).battlefield()), 0, cost);
            assertEquals(best < Long.MAX_VALUE, found.isPresent(), cost + " " + state.players().get(table.one).battlefield().size());
            if (found.isEmpty()) continue;
            payable++;
            assertEquals(best, price(derived, found.get()), () -> cost + " " + found.get());
            assertTrue(tapper.tap(found.get()).state().players().get(table.one).manaPool().suggestPayment(cost, 0).isPresent());
        }
        assertTrue(payable > 100, payable + " costs could be paid");
    }

    /** Sacrifices first, then prices for tapping, then the amount of mana. */
    private static long price(DerivedGameState derived, List<Tap> taps) {
        return taps.stream().mapToLong(tap -> {
            String name = derived.characteristics(tap.cardId()).name();
            return (name.equals("Black Lotus") ? 1_000_000 : 0) + (name.equals("City of Brass") || name.equals("Mana Vault") ? 1_000 : 0) + tap.mana().length();
        }).sum();
    }

    private long cheapest(SpellEngine spells, GameState state, DerivedGameState derived, PlayerId player, List<UUID> left, long price, ManaCost cost) {
        long best = state.players().get(player).manaPool().suggestPayment(cost, 0).isPresent() ? price : Long.MAX_VALUE;
        for (int i = 0; i < left.size(); i++) {
            for (ManaAbility ability : spells.manaAbilities(state, derived, left.get(i))) {
                // Projected once: what these permanents can add does not change while others are tapped.
                GameState next = spells.makeMana(state, derived, player, left.get(i), ability).state();
                best = Math.min(best, cheapest(spells, next, derived, player, left.subList(i + 1, left.size()),
                        price + price(derived, List.of(new Tap(left.get(i), ability.mana()))), cost));
            }
        }
        return best;
    }

    @Test
    void aFullTableDoesNotMakeTheServerSlow() {
        for (String name : List.of("City of Brass", "Fellwar Stone", "Underground Sea", "Volcanic Island", "Mishra's Factory", "Mox Ruby")) for (int i = 0; i < 4; i++) mine(name);
        for (String name : List.of("Plains", "Island", "Swamp", "Mountain", "Forest")) theirs(name);
        for (int i = 0; i < 8; i++) theirs("Hill Giant");
        for (String name : List.of("Fireball", "Lightning Bolt", "Disintegrate", "Counterspell", "Braingeyser", "Shivan Dragon", "Terror")) hand(t.one, name);
        GameState state = dry();
        LegalChoices choices = new LegalChoices(sequencer);
        long milliseconds = quickest(() -> assertFalse(choices.actionsWithAutoTap(state, t.one).isEmpty()));
        System.out.println("actionsWithAutoTap took " + milliseconds + " ms");
        assertTrue(milliseconds < 1_000, milliseconds + " ms");
    }

    /** The best of several tries in milliseconds, since a computer that is busy with something else can make any one of them slow. */
    static long quickest(Runnable work) {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 6; i++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000);
        }
        return best;
    }
}
