package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardPool;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The cards of the Sligh and Goblins decks, with the rules that no Old School card has. */
class PremodernCardsTest extends CardRulesTest {
    private static final CardCatalog PREMODERN = CardCatalog.load(true);

    @Override
    CardCatalog catalog() { return PREMODERN; }

    /** In a game that was set up with Premodern decks. */
    @Override
    GameState main() {
        GameState main = super.main();
        return main.withScheduled(main.scheduled().with(edit -> edit.facts.add(new Scheduled.Fact(GameSetup.POOL, t.one, null, null, CardPool.PREMODERN.ordinal()))));
    }

    private List<LegalAction> ways(GameState state, UUID card) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return new LegalChoices(sequencer).actions(state, player).stream().filter(action -> action.cardId().equals(card)).toList();
    }

    private LegalAction way(GameState state, UUID card, String begins) {
        return ways(state, card).stream().filter(action -> action.ability() != null && action.ability().startsWith(begins)).findFirst().orElseThrow();
    }

    /** Casts with the mana in the pool. */
    private GameState castAs(GameState state, UUID card, String begins, UUID... targets) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return sequencer.castSpell(state, player, card, begins == null ? null : way(state, card, begins).ability(), List.of(targets), 0, List.of()).state();
    }

    private GameState useIn(GameState state, UUID card, UUID... targets) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return sequencer.activateAbility(state, player, card, null, List.of(targets), 0).state();
    }

    private boolean asks(GameState state) { return sequencer.pendingChoice(state).isPresent(); }

    private GameState withPool(GameState state, String mana) { return pools(state, ManaPool.of(mana), t.one); }

    private void graveyard(int count) { for (int i = 0; i < count; i++) add(t.one, Zone.GRAVEYARD, "Mountain"); }

    // Other ways to cast a card

    @Test
    void fireblastCanBeCastForTwoMountains() {
        UUID blast = hand(t.one, "Fireblast");
        List<UUID> mountains = List.of(mine("Mountain"), mine("Mountain"), mine("Mountain"));
        UUID island = mine("Island");
        GameState main = empty(main(), t.one);
        LegalAction only = ways(main, blast).getFirst();
        assertEquals(1, ways(main, blast).size(), "There is no mana for the printed cost");
        assertTrue(only.sacrifice());
        assertEquals("You may sacrifice two Mountains rather than pay this spell's mana cost.", only.text());
        GameState asked = castAs(main, blast, "alternative:", t.two.value());
        assertEquals(new HashSet<>(mountains), new HashSet<>(sequencer.pendingChoice(asked).orElseThrow().options()));
        GameState paid = choose(asked, mountains.get(0), mountains.get(2));
        assertEquals(Zone.GRAVEYARD, zone(paid, mountains.get(0)));
        assertEquals(Zone.BATTLEFIELD, zone(paid, island));
        GameState done = resolve(paid);
        assertEquals(16, life(done, t.two));
        assertEquals(Zone.GRAVEYARD, zone(done, blast));
    }

    @Test
    void fireblastNeedsTwoMountainsOrItsMana() {
        UUID blast = hand(t.one, "Fireblast");
        mine("Mountain");
        GameState main = main();
        assertEquals(1, ways(main, blast).size());
        assertEquals(Zone.BATTLEFIELD, main.cardInstances().get(main.players().get(t.one).battlefield().getFirst()).zone());
        GameState done = resolve(castAs(main, blast, null, t.two.value()));
        assertEquals(16, life(done, t.two));
        assertTrue(ways(empty(main, t.one), blast).isEmpty());
    }

    @Test
    void pyrokinesisExilesARedCardButNotItself() {
        UUID fire = hand(t.one, "Pyrokinesis"), red = hand(t.one, "Lightning Bolt"), land = hand(t.one, "Mountain");
        UUID bear = theirs("Grizzly Bears"), giant = theirs("Hill Giant");
        GameState main = empty(main(), t.one);
        GameState cast = castAs(main, fire, "alternative:", bear, bear, giant, giant);
        assertEquals(Zone.EXILE, zone(cast, red));
        assertEquals(Zone.HAND, zone(cast, land));
        GameState done = resolve(cast);
        assertEquals(Zone.GRAVEYARD, zone(done, bear));
        assertEquals(2, done.cardInstances().get(giant).markedDamage());
        assertEquals(4, way(main, fire, "alternative:").divided());
    }

    @Test
    void pyrokinesisAloneInHandCannotPayForItself() {
        UUID fire = hand(t.one, "Pyrokinesis");
        hand(t.one, "Mountain");
        theirs("Grizzly Bears");
        assertTrue(ways(empty(main(), t.one), fire).isEmpty());
    }

    @Test
    void shatteringPulseComesBackWithBuyback() {
        UUID pulse = hand(t.one, "Shattering Pulse"), ring = theirs("Sol Ring"), other = theirs("Mox Pearl");
        GameState main = main();
        assertEquals(2, ways(main, pulse).size());
        assertEquals("Buyback {3}", way(main, pulse, "buyback:").text());
        assertEquals(1, ways(withPool(main, "RRRR"), pulse).size(), "Buyback costs three more");
        GameState done = resolve(castAs(main, pulse, "buyback:", ring));
        assertEquals(Zone.GRAVEYARD, zone(done, ring));
        assertEquals(Zone.HAND, zone(done, pulse));
        GameState last = resolve(castAs(rich(done), pulse, null, other));
        assertEquals(Zone.GRAVEYARD, zone(last, pulse));
    }

    @Test
    void aSpellWithBuybackThatIsCounteredGoesToTheGraveyard() {
        UUID pulse = hand(t.one, "Shattering Pulse"), ring = theirs("Sol Ring"), counter = hand(t.two, "Counterspell");
        GameState cast = castAs(main(), pulse, "buyback:", ring);
        GameState done = resolve(cast(pass(cast), t.two, counter, cast.stack().getLast().objectId()));
        assertEquals(Zone.GRAVEYARD, zone(done, pulse));
        assertEquals(Zone.BATTLEFIELD, zone(done, ring));
    }

    @Test
    void fireboltHasFlashbackAndIsThenExiled() {
        UUID bolt = hand(t.one, "Firebolt");
        GameState main = main();
        assertEquals(1, ways(main, bolt).size(), "Flashback is only for the graveyard");
        GameState once = resolve(castAs(main, bolt, null, t.two.value()));
        assertEquals(Zone.GRAVEYARD, zone(once, bolt));
        assertTrue(ways(withPool(once, "RRRR"), bolt).isEmpty());
        GameState twice = resolve(castAs(withPool(once, "RRRRR"), bolt, "flashback:", t.two.value()));
        assertEquals(16, life(twice, t.two));
        assertEquals(Zone.EXILE, zone(twice, bolt));
        assertEquals(0, twice.players().get(t.one).manaPool().total());
        // It is a sorcery there too.
        assertTrue(ways(rich(passUntil(once, GameStep.END_STEP)), bolt).isEmpty());
    }

    @Test
    void aSpellWithFlashbackIsExiledAlsoWhenItIsCountered() {
        UUID bolt = add(t.one, Zone.GRAVEYARD, "Firebolt"), counter = hand(t.two, "Counterspell");
        GameState cast = castAs(main(), bolt, "flashback:", t.two.value());
        GameState done = resolve(cast(pass(cast), t.two, counter, cast.stack().getLast().objectId()));
        assertEquals(Zone.EXILE, zone(done, bolt));
        assertEquals(20, life(done, t.two));
    }

    @Test
    void nobodyCanUseTheFlashbackOfAnOpponent() {
        UUID bolt = add(t.two, Zone.GRAVEYARD, "Firebolt");
        assertTrue(ways(main(), bolt).isEmpty());
    }

    // Flaring Pain and Sulfuric Vortex

    @Test
    void flaringPainGetsPastPreventionAndProtection() {
        UUID pain = add(t.one, Zone.GRAVEYARD, "Flaring Pain"), bolt = hand(t.one, "Lightning Bolt"), circle = theirs("Circle of Protection: Red");
        GameState shielded = resolve(use(pass(cast(main(), t.one, bolt, t.two.value())), t.two, circle, null));
        assertEquals(20, life(asks(shielded) ? resolve(answer(shielded, 1)) : shielded, t.two), "The circle works");
        GameState painful = resolve(castAs(main(), pain, "flashback:"));
        assertEquals(Zone.EXILE, zone(painful, pain));
        GameState answered = resolve(use(pass(cast(painful, t.one, bolt, t.two.value())), t.two, circle, null));
        assertEquals(17, life(asks(answered) ? resolve(answer(answered, 1)) : answered, t.two));
    }

    @Test
    void flaringPainAlsoCountsForCombatDamage() {
        UUID pain = hand(t.one, "Flaring Pain"), fog = hand(t.two, "Fog"), goblin = mine("Jackal Pup");
        GameState main = main();
        GameState fogged = resolve(cast(pass(main), t.two, fog, null));
        assertEquals(20, life(nextTurnAfterAttack(fogged, goblin), t.two));
        assertEquals(18, life(nextTurnAfterAttack(resolve(cast(fogged, fogged.priority().playerWithPriority().orElseThrow(), pain, null)), goblin), t.two));
    }

    private GameState nextTurnAfterAttack(GameState main, UUID attacker) { return nextTurn(attackFrom(main, attacker)); }

    @Test
    void sulfuricVortexHurtsEachPlayerAndStopsLifeGain() {
        mine("Sulfuric Vortex");
        UUID salve = hand(t.one, "Healing Salve");
        GameState main = main();
        assertEquals(18, life(main, t.one), "The upkeep has been");
        LegalAction gain = ways(main, salve).stream().filter(action -> action.text().contains("gains 3 life")).findFirst().orElseThrow();
        GameState done = resolve(sequencer.castSpell(main, t.one, salve, gain.ability(), List.of(t.one.value()), 0, List.of()).state());
        assertEquals(18, life(done, t.one));
        assertEquals(18, life(passUntil(nextTurn(done), GameStep.PRECOMBAT_MAIN), t.two));
    }

    // Cycling and echo

    @Test
    void cyclingGempalmIncineratorCountsGoblins() {
        UUID gempalm = hand(t.one, "Gempalm Incinerator"), giant = theirs("Hill Giant");
        mine("Mogg Fanatic");
        mine("Goblin Lackey");
        theirs("Mogg Fanatic");
        GameState main = main();
        LegalAction cycling = ways(main, gempalm).stream().filter(action -> action.kind() == LegalChoices.ActionKind.USE_ABILITY).findFirst().orElseThrow();
        assertEquals("Cycling {1}{R}", cycling.text());
        assertEquals(List.of(), ways(withPool(main, "R"), gempalm));
        int hand = main.players().get(t.one).hand().size();
        GameState used = sequencer.activateAbility(main, t.one, gempalm, cycling.ability(), List.of(), 0).state();
        assertEquals(Zone.GRAVEYARD, zone(used, gempalm));
        // The trigger asks for its target and lies above the drawing.
        GameState aimed = asks(used) ? choose(used, giant) : used;
        assertEquals(2, aimed.stack().size());
        GameState may = resolveTop(aimed);
        assertEquals(hand - 1, may.players().get(t.one).hand().size());
        GameState done = resolve(answer(may, 1));
        assertEquals(Zone.GRAVEYARD, zone(done, giant));
        assertEquals(hand, done.players().get(t.one).hand().size());
    }

    @Test
    void cyclingWithoutACreatureStillDraws() {
        UUID gempalm = hand(t.one, "Gempalm Incinerator");
        GameState done = resolve(useIn(main(), gempalm));
        assertEquals(1, done.players().get(t.one).hand().size() - (int) done.players().get(t.one).hand().stream().filter(gempalm::equals).count());
        assertFalse(asks(done));
    }

    @Test
    void echoIsPaidOnlyInTheFirstUpkeep() {
        UUID patrol = hand(t.one, "Goblin Patrol");
        mine("Mountain");
        GameState cast = resolve(cast(main(), t.one, patrol, null));
        assertEquals(Zone.BATTLEFIELD, zone(cast, patrol));
        GameState asked = untilEcho(cast);
        assertEquals(cast.turnNumber() + 2, asked.turnNumber());
        assertEquals(Zone.GRAVEYARD, zone(resolve(answerWith(asked, List.of())), patrol));
        GameState paid = resolve(choose(withPool(asked, "R"), patrol));
        assertEquals(Zone.BATTLEFIELD, zone(paid, patrol));
        GameState later = nextTurn(nextTurn(paid));
        assertEquals(Zone.BATTLEFIELD, zone(passUntil(later, GameStep.DRAW), patrol), "The second upkeep asks for nothing");
    }

    private GameState untilEcho(GameState state) {
        GameState next = nextTurn(state);
        for (int i = 0; i < 200; i++) {
            if (sequencer.pendingChoice(next).filter(choice -> choice.kind() == ChoiceKind.PAY_COST).isPresent()) return next;
            next = onwards(next);
        }
        throw new AssertionError("Echo never asked");
    }

    // Lands

    @Test
    void barbarianRingNeedsSevenCardsInTheGraveyard() {
        UUID ring = mine("Barbarian Ring");
        graveyard(6);
        GameState main = main();
        assertTrue(ways(main, ring).stream().allMatch(action -> action.kind() == LegalChoices.ActionKind.ADD_MANA));
        GameState tapped = sequencer.activateManaAbility(main, t.one, ring, sequencer.manaAbilities(main, ring).getFirst()).state();
        assertEquals(19, life(tapped, t.one));
        add(t.one, Zone.GRAVEYARD, "Lightning Bolt");
        GameState seven = main();
        LegalAction use = ways(seven, ring).stream().filter(action -> action.kind() == LegalChoices.ActionKind.USE_ABILITY).findFirst().orElseThrow();
        assertTrue(use.text().contains("It deals 2 damage to any target"), use.text());
        GameState done = resolve(useIn(seven, ring, t.two.value()));
        assertEquals(18, life(done, t.two));
        assertEquals(Zone.GRAVEYARD, zone(done, ring));
    }

    @Test
    void fetchLandsFindALandAndShuffle() {
        UUID mire = mine("Bloodstained Mire"), foothills = mine("Wooded Foothills");
        UUID mountain = add(t.one, Zone.LIBRARY, "Mountain"), swamp = add(t.one, Zone.LIBRARY, "Badlands"), forest = add(t.one, Zone.LIBRARY, "Forest");
        GameState main = main();
        GameState asked = resolve(useIn(main, mire));
        assertEquals(19, life(asked, t.one));
        assertEquals(Zone.GRAVEYARD, zone(asked, mire));
        Set<UUID> options = new HashSet<>(sequencer.pendingChoice(asked).orElseThrow().options());
        assertTrue(options.containsAll(Set.of(mountain, swamp)) && !options.contains(forest));
        GameState found = resolve(choose(asked, swamp));
        assertEquals(Zone.BATTLEFIELD, zone(found, swamp));
        assertFalse(found.cardInstances().get(swamp).tapped());
        GameState second = resolve(useIn(found, foothills));
        options = new HashSet<>(sequencer.pendingChoice(second).orElseThrow().options());
        assertTrue(options.containsAll(Set.of(mountain, forest)));
        assertEquals(18, life(resolve(answerWith(second, List.of())), t.one), "A player may find nothing");
    }

    @Test
    void wastelandAndRishadanPortStopLands() {
        UUID waste = mine("Wasteland"), port = mine("Rishadan Port"), basic = theirs("Mountain"), dual = theirs("Badlands");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> use(main, t.one, waste, basic));
        GameState wasted = resolve(use(main, t.one, waste, dual));
        assertEquals(Zone.GRAVEYARD, zone(wasted, dual));
        assertEquals(Zone.GRAVEYARD, zone(wasted, waste));
        assertTrue(resolve(use(main, t.one, port, basic)).cardInstances().get(basic).tapped());
    }

    // Red spells

    @Test
    void priceOfProgressCountsNonbasicLandsOfEach() {
        UUID price = hand(t.one, "Price of Progress");
        mine("Mountain");
        mine("Wasteland");
        for (int i = 0; i < 3; i++) theirs("Badlands");
        GameState done = resolve(cast(main(), t.one, price, null));
        assertEquals(18, life(done, t.one));
        assertEquals(14, life(done, t.two));
    }

    @Test
    void pyroblastCanTargetAnythingButOnlyStopsBlue() {
        UUID blast = hand(t.one, "Pyroblast"), tide = hand(t.two, "Counterspell"), bolt = hand(t.one, "Lightning Bolt");
        UUID blue = theirs("Air Elemental"), green = theirs("Grizzly Bears");
        GameState main = main();
        LegalAction destroy = ways(main, blast).getFirst();
        assertEquals("Destroy target permanent if it's blue.", destroy.text());
        assertTrue(destroy.targets().containsAll(List.of(blue, green)));
        assertEquals(Zone.GRAVEYARD, zone(resolve(castAs(main, blast, destroy.ability(), blue)), blue));
        assertEquals(Zone.BATTLEFIELD, zone(resolve(castAs(main, blast, destroy.ability(), green)), green));
        GameState bolted = pass(cast(main, t.one, bolt, t.two.value()));
        GameState countered = pass(cast(bolted, t.two, tide, bolted.stack().getLast().objectId()));
        String counter = ways(countered, blast).stream().map(LegalAction::ability).filter(key -> key.contains("counter")).findFirst().orElseThrow();
        GameState saved = resolve(castAs(rich(countered), blast, counter, countered.stack().getLast().objectId()));
        assertEquals(17, life(saved, t.two));
        GameState wrong = resolve(castAs(rich(countered), blast, counter, countered.stack().getFirst().objectId()));
        assertEquals(20, life(wrong, t.two), "The bolt is red, so Counterspell still stops it");
    }

    @Test
    void incinerateStopsRegeneration() {
        UUID fire = hand(t.one, "Incinerate"), skeletons = theirs("Drudge Skeletons");
        GameState main = main();
        GameState shielded = resolve(use(pass(main), t.two, skeletons, null));
        PlayerId next = shielded.priority().playerWithPriority().orElseThrow();
        GameState mine = next.equals(t.one) ? shielded : pass(shielded);
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(mine, t.one, fire, skeletons)), skeletons));
        assertEquals(17, life(resolve(cast(main, t.one, fire, t.two.value())), t.two));
    }

    // Artifacts and creatures

    @Test
    void cursedScrollDealsDamageForTheRightName() {
        UUID scroll = mine("Cursed Scroll");
        hand(t.one, "Fireblast");
        GameState asked = resolve(use(main(), t.one, scroll, t.two.value()));
        var choice = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(18, life(resolve(choose(asked, named(choice, "Fireblast"))), t.two));
        assertEquals(20, life(resolve(choose(asked, named(choice, "Mountain"))), t.two));
    }

    private static UUID named(RulesSequencer.PendingChoice choice, String name) {
        return choice.labels().entrySet().stream().filter(entry -> entry.getValue().equals(name)).map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    @Test
    void cursedScrollDoesNothingWithAnEmptyHand() {
        UUID scroll = mine("Cursed Scroll");
        GameState asked = resolve(use(main(), t.one, scroll, t.two.value()));
        assertEquals(20, life(resolve(answer(asked, 1)), t.two));
    }

    @Test
    void goblinLackeyPutsAGoblinOntoTheBattlefield() {
        UUID lackey = mine("Goblin Lackey"), siege = hand(t.one, "Siege-Gang Commander");
        hand(t.one, "Lightning Bolt");
        GameState asked = attack(lackey);
        while (!asks(asked) || sequencer.pendingChoice(asked).orElseThrow().kind() == ChoiceKind.DECLARE_BLOCKERS) asked = onwards(asked);
        assertEquals(List.of(siege), sequencer.pendingChoice(asked).orElseThrow().options());
        GameState done = resolve(choose(asked, siege));
        assertEquals(Zone.BATTLEFIELD, zone(done, siege));
        assertEquals(3, tokens(done).size());
        assertEquals(Set.of("Goblin"), sequencer.project(done).characteristics(tokens(done).getFirst()).subtypes());
        UUID token = tokens(done).getFirst(), target = t.two.value();
        GameState shot = use(done, t.one, siege, target);
        assertEquals(17, life(resolve(choose(shot, token)), t.two));
        assertEquals(17, life(resolve(choose(shot, siege)), t.two), "It can sacrifice itself");
    }

    @Test
    void goblinPiledriverCountsTheOtherAttackingGoblins() {
        UUID driver = mine("Goblin Piledriver"), one = mine("Mogg Fanatic"), two = mine("Goblin Lackey"), pup = mine("Jackal Pup");
        mine("Skirk Prospector");
        assertSize(attack(driver, one, two, pup), driver, 5, 2);
        UUID bolt = hand(t.two, "Psionic Blast");
        GameState main = main();
        assertThrows(GameRuleViolation.class, () -> cast(pass(main), t.two, bolt, driver), "Protection from blue");
    }

    @Test
    void goblinRingleaderTakesTheGoblins() {
        UUID ringleader = hand(t.one, "Goblin Ringleader");
        UUID first = add(t.one, Zone.LIBRARY, "Mogg Fanatic"), second = add(t.one, Zone.LIBRARY, "Mountain"),
                third = add(t.one, Zone.LIBRARY, "Goblin Lackey"), fourth = add(t.one, Zone.LIBRARY, "Lightning Bolt"), fifth = add(t.one, Zone.LIBRARY, "Goblin Patrol");
        // The player who begins does not draw in the first turn.
        GameState main = resolve(cast(main(), t.one, ringleader, null));
        assertEquals(Set.of(first, third), Set.copyOf(main.players().get(t.one).hand()));
        assertEquals(fifth, main.players().get(t.one).library().stream().filter(id -> !Set.of(second, fourth).contains(id)).findFirst().orElseThrow());
        assertEquals(Set.of(second, fourth), Set.copyOf(sequencer.pendingChoice(main).orElseThrow().options()));
        List<UUID> rest = sequencer.pendingChoice(main).orElseThrow().options();
        GameState done = resolve(answerWith(main, rest.reversed()));
        List<UUID> library = done.players().get(t.one).library();
        assertEquals(rest.reversed(), library.subList(library.size() - rest.size(), library.size()));
        assertTrue(sequencer.project(done).characteristics(ringleader).abilities().contains("haste"));
    }

    @Test
    void goblinSharpshooterUntapsWhenACreatureDies() {
        UUID sharpshooter = mine("Goblin Sharpshooter"), fanatic = theirs("Mogg Fanatic"), pup = theirs("Jackal Pup");
        GameState shot = resolve(use(main(), t.one, sharpshooter, fanatic));
        assertEquals(Zone.GRAVEYARD, zone(shot, fanatic));
        assertFalse(shot.cardInstances().get(sharpshooter).tapped());
        GameState again = resolve(use(shot, t.one, sharpshooter, pup));
        assertEquals(19, life(again, t.two), "Jackal Pup hurts its controller");
        GameState face = resolve(use(again, t.one, sharpshooter, t.two.value()));
        assertEquals(18, life(face, t.two));
        assertTrue(passUntil(nextTurn(nextTurn(face)), GameStep.PRECOMBAT_MAIN).cardInstances().get(sharpshooter).tapped());
    }

    @Test
    void goblinWarchiefMakesGoblinsCheaperAndFaster() {
        mine("Goblin Warchief");
        UUID driver = hand(t.one, "Goblin Piledriver"), pup = hand(t.one, "Jackal Pup"), gang = hand(t.one, "Siege-Gang Commander"), patrol = hand(t.one, "Goblin Patrol");
        GameState main = main();
        assertEquals("{R}", ways(main, driver).getFirst().changedCost());
        assertEquals("{2}{R}{R}", ways(main, gang).getFirst().changedCost());
        assertNull(ways(main, patrol).getFirst().changedCost(), "Only generic mana becomes less");
        assertNull(ways(main, pup).getFirst().changedCost());
        GameState cast = resolve(cast(withPool(main, "R"), t.one, driver));
        assertTrue(sequencer.project(cast).characteristics(driver).abilities().contains("haste"));
        attackFrom(cast, driver);
    }

    private GameState cast(GameState state, PlayerId player, UUID card) { return sequencer.castSpell(state, player, card, null, List.of(), 0, List.of()).state(); }

    @Test
    void grimLavamancerExilesTwoCards() {
        UUID wizard = mine("Grim Lavamancer");
        graveyard(1);
        assertTrue(ways(main(), wizard).isEmpty());
        graveyard(2);
        GameState asked = use(main(), t.one, wizard, t.two.value());
        GameState done = resolve(answer(asked, 2));
        assertEquals(1, done.players().get(t.one).graveyard().size());
        assertEquals(2, done.players().get(t.one).exile().size());
        assertEquals(18, life(done, t.two));
    }

    @Test
    void goblinsAreSacrificedForManaAndSize() {
        UUID prospector = mine("Skirk Prospector"), fanatic = mine("Mogg Fanatic"), slither = mine("Clickslither");
        GameState main = empty(main(), t.one);
        GameState asked = sequencer.activateAbility(main, t.one, prospector, null, List.of(), 0).state();
        GameState mana = choose(asked, fanatic);
        assertEquals(1, mana.players().get(t.one).manaPool().red());
        assertTrue(mana.stack().isEmpty(), "A mana ability does not use the stack");
        GameState big = resolve(sequencer.activateAbility(mana, t.one, slither, null, List.of(), 0).state());
        assertSize(big, slither, 5, 5);
        assertTrue(sequencer.project(big).characteristics(slither).abilities().containsAll(Set.of("haste", "trample")));
        assertEquals(19, life(resolve(use(main, t.one, fanatic, t.two.value())), t.two));
    }
}
