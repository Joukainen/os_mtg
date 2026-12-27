package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** The cards of the Stiflenought deck: abilities that are countered, phasing, storm, and costs that are paid with cards. */
class StiflenoughtCardsTest extends PremodernRulesTest {
    private PendingChoice asked(GameState state) { return sequencer.pendingChoice(state).orElseThrow(() -> new AssertionError("Nothing is asked")); }

    private UUID top(GameState state) { return state.stack().getLast().objectId(); }

    /** The one option with this label. */
    private GameState pick(GameState state, String label) {
        return choose(state, asked(state).labels().entrySet().stream().filter(entry -> entry.getValue().equals(label)).findFirst().orElseThrow(() -> new AssertionError(asked(state).labels())).getKey());
    }

    private GameState castTwo(GameState state, UUID card, String begins, UUID... targets) { return castAs(rich(state), card, begins, targets); }

    /** Phyrexian Dreadnought is on the table, and its ability waits on the stack. */
    private GameState dreadnought(UUID card) {
        GameState state = cast(main(), t.one, card);
        while (zone(state, card) == Zone.STACK) state = pass(state);
        assertEquals(1, state.stack().size());
        return state;
    }

    // Phyrexian Dreadnought

    @Test
    void phyrexianDreadnoughtIsSacrificedWhenThereIsNothingElse() {
        UUID ship = hand(t.one, "Phyrexian Dreadnought"), bear = mine("Grizzly Bears");
        GameState done = resolve(dreadnought(ship));
        assertFalse(asks(done), "Nothing can be chosen when the others have too little power");
        assertEquals(Zone.GRAVEYARD, zone(done, ship));
        assertEquals(Zone.BATTLEFIELD, zone(done, bear));
    }

    @Test
    void phyrexianDreadnoughtStaysForTwelvePower() {
        UUID ship = hand(t.one, "Phyrexian Dreadnought"), bear = mine("Grizzly Bears");
        List<UUID> giants = Stream.generate(() -> mine("Hill Giant")).limit(4).toList();
        GameState asked = resolve(dreadnought(ship));
        assertFalse(asked(asked).options().contains(ship));
        GameState again = choose(asked, bear, giants.get(0));
        assertTrue(asks(again), "Too little power is asked again, so that a wrong click costs nothing");
        assertEquals(Zone.BATTLEFIELD, zone(again, bear));
        GameState kept = choose(again, giants.toArray(UUID[]::new));
        assertEquals(Zone.BATTLEFIELD, zone(kept, ship));
        assertSize(kept, ship, 12, 12);
        giants.forEach(giant -> assertEquals(Zone.GRAVEYARD, zone(kept, giant)));
        assertEquals(Zone.BATTLEFIELD, zone(kept, bear));
        GameState refused = choose(asked);
        assertEquals(Zone.GRAVEYARD, zone(refused, ship));
        assertEquals(Zone.BATTLEFIELD, zone(refused, giants.get(0)));
    }

    // Stifle

    @Test
    void stifleKeepsPhyrexianDreadnought() {
        UUID ship = hand(t.one, "Phyrexian Dreadnought"), stifle = hand(t.one, "Stifle");
        assertTrue(ways(main(), stifle).isEmpty(), "There is no ability to counter");
        GameState waiting = dreadnought(ship);
        assertEquals(List.of(top(waiting)), ways(rich(waiting), stifle).getFirst().targets());
        GameState done = resolve(cast(waiting, t.one, stifle, top(waiting)));
        assertEquals(Zone.BATTLEFIELD, zone(done, ship));
        assertTrue(done.stack().isEmpty());
        assertEquals(8, life(blocks(attackFrom(nextTurn(nextTurn(done)), ship)), t.two));
    }

    private GameState blocks(GameState attack) {
        GameState state = attack;
        while (state.step() != GameStep.END_COMBAT && state.step() != GameStep.POSTCOMBAT_MAIN) state = onwards(state);
        return state;
    }

    @Test
    void stifleCountersActivatedAbilitiesButNoSpellAndNoMana() {
        UUID stifle = hand(t.two, "Stifle"), mire = mine("Bloodstained Mire"), bolt = hand(t.one, "Lightning Bolt"), forest = mine("Forest");
        add(t.one, Zone.LIBRARY, "Swamp");
        GameState main = main();
        assertTrue(ways(rich(pass(cast(main, t.one, bolt, t.two.value()))), stifle).isEmpty(), "A spell is not an ability");
        assertTrue(sequencer.activateManaAbility(main, t.one, forest, sequencer.manaAbilities(main, forest).getFirst()).state().stack().isEmpty());
        GameState fetching = pass(useIn(main, mire));
        GameState done = resolve(cast(fetching, t.two, stifle, top(fetching)));
        assertFalse(asks(done));
        assertEquals(Zone.GRAVEYARD, zone(done, mire));
        assertEquals(19, life(done, t.one), "What was paid is not paid back");
        assertEquals(1, done.players().get(t.one).battlefield().size());
    }

    @Test
    void theGameWaitsWhenStifleCanSaveYourOwnPermanent() {
        UUID ship = hand(t.one, "Phyrexian Dreadnought"), stifle = hand(t.one, "Stifle");
        mine("Island");
        AutoPass passes = new AutoPass(new LegalChoices(sequencer));
        GameState waiting = empty(dreadnought(ship), t.one);
        for (StopMode mode : StopMode.values()) assertFalse(passes.passes(waiting, t.one, PlayerStopPreferences.none(), mode, true));
        assertFalse(passes.passesRestOfTurn(waiting, t.one));
        GameState answered = cast(waiting, t.one, stifle, top(waiting));
        assertTrue(passes.passes(empty(answered, t.one), t.one, PlayerStopPreferences.none(), StopMode.ARENA_STYLE, true), "Then the answer resolves by itself");
        GameState without = Zones.discard(waiting, t.one, List.of(stifle), new ArrayList<>());
        assertTrue(passes.passes(without, t.one, PlayerStopPreferences.none(), StopMode.ARENA_STYLE, true));
    }

    // Vision Charm

    @Test
    void visionCharmLetsPhyrexianDreadnoughtPhaseOut() {
        UUID ship = hand(t.one, "Phyrexian Dreadnought"), charm = hand(t.one, "Vision Charm");
        GameState waiting = dreadnought(ship);
        GameState away = resolveTop(castTwo(waiting, charm, "spell:unique:phase", ship));
        assertEquals(Zone.EXILE, zone(away, ship));
        GameState done = resolve(away);
        assertFalse(asks(done));
        assertEquals(Zone.EXILE, zone(done, ship), "What is phased out cannot be sacrificed");
        GameState theirs = nextTurn(done);
        assertEquals(Zone.EXILE, zone(theirs, ship), "It waits for the untap step of its controller");
        GameState back = nextTurn(theirs);
        while (!back.priority().isOpen()) back = onwards(back);
        assertEquals(Zone.BATTLEFIELD, zone(back, ship));
        assertTrue(back.stack().isEmpty(), "It has not entered again");
        assertFalse(back.cardInstances().get(ship).tapped());
        assertEquals(8, life(blocks(attackFrom(back, ship)), t.two), "It can attack at once");
    }

    @Test
    void theGameWaitsWhenVisionCharmCanSaveYourOwnPermanent() {
        UUID ship = hand(t.one, "Phyrexian Dreadnought");
        hand(t.one, "Vision Charm");
        mine("Island");
        AutoPass passes = new AutoPass(new LegalChoices(sequencer));
        GameState waiting = dreadnought(ship);
        assertFalse(passes.passes(empty(waiting, t.one), t.one, PlayerStopPreferences.none(), StopMode.ARENA_STYLE, true));
        UUID charm = waiting.players().get(t.one).hand().stream().filter(id -> waiting.cardDefinitions().get(waiting.cardInstances().get(id).cardDefinitionId()).name().equals("Vision Charm")).findFirst().orElseThrow();
        GameState away = resolveTop(castTwo(waiting, charm, "spell:unique:phase", ship));
        assertTrue(passes.passes(away, t.one, PlayerStopPreferences.none(), StopMode.ARENA_STYLE, true), "When it is safe, there is nothing more to wait for");
    }

    @Test
    void anArtifactPhasesInAsItWasWithWhatIsOnIt() {
        UUID ring = theirs("Sol Ring"), warp = hand(t.one, "Living Artifact"), charm = hand(t.one, "Vision Charm"), keg = theirs("Powder Keg");
        GameState main = resolve(cast(main(), t.one, warp, ring));
        main = Zones.withCard(main, main.cardInstances().get(keg).withCounters("fuse", 2));
        main = Zones.withCard(main, main.cardInstances().get(ring).withTapped(true));
        GameState away = resolve(castTwo(main, charm, "spell:unique:phase", ring));
        assertEquals(List.of(Zone.EXILE, Zone.EXILE), List.of(zone(away, ring), zone(away, warp)));
        GameState back = away;
        while (back.cardInstances().get(ring).zone() == Zone.EXILE) back = onwards(back);
        assertEquals(t.two, back.activePlayerId());
        assertEquals(ring, back.cardInstances().get(warp).attachedTo().instanceId());
        assertFalse(back.cardInstances().get(ring).tapped(), "It untaps in the same untap step");
        GameState kegAway = resolve(castTwo(main, charm, "spell:unique:phase", keg));
        GameState kegBack = kegAway;
        while (kegBack.cardInstances().get(keg).zone() == Zone.EXILE) kegBack = onwards(kegBack);
        assertEquals(2, kegBack.cardInstances().get(keg).counters("fuse"));
    }

    @Test
    void visionCharmMillsOrChangesLands() {
        UUID charm = hand(t.one, "Vision Charm"), island = theirs("Island"), sea = theirs("Volcanic Island"), plains = theirs("Plains"), mine = theirs("Urza's Mine");
        GameState main = main();
        assertEquals(List.of("Target player mills four cards.", "Choose a land type and a basic land type. Each land of the first chosen type becomes the second chosen type until end of turn."),
                ways(main, charm).stream().map(LegalAction::text).filter(text -> !text.startsWith("Target artifact")).toList());
        int library = main.players().get(t.two).library().size();
        GameState milled = resolve(castTwo(main, charm, "spell:mill", t.two.value()));
        assertEquals(library - 4, milled.players().get(t.two).library().size());
        assertEquals(4, milled.players().get(t.two).graveyard().size());

        GameState asked = resolve(castTwo(main, charm, "spell:remember"));
        assertTrue(asked(asked).labels().values().containsAll(List.of("Plains", "Island", "Swamp", "Mountain", "Forest", "Mine", "Urza's")));
        GameState done = pick(pick(asked, "Island"), "Forest");
        DerivedGameState now = sequencer.project(done);
        for (UUID land : List.of(island, sea)) {
            assertEquals(Set.of("Forest"), now.characteristics(land).subtypes());
            assertEquals(List.of("G"), sequencer.manaAbilities(done, land).stream().map(ManaAbility::mana).toList());
        }
        assertEquals(Set.of("Plains"), now.characteristics(plains).subtypes());
        assertEquals(Set.of("Island", "Mountain"), sequencer.project(nextTurn(done)).characteristics(sea).subtypes());
        GameState changed = pick(pick(asked, "Urza's"), "Swamp");
        assertEquals(Set.of("Swamp"), sequencer.project(changed).characteristics(mine).subtypes());
    }

    // Costs that are paid with cards

    @Test
    void foilCanBeCastForAnIslandCardAndAnotherCard() {
        UUID foil = hand(t.two, "Foil"), island = hand(t.two, "Island"), bolt = hand(t.one, "Lightning Bolt");
        GameState cast = empty(pass(cast(main(), t.one, bolt, t.two.value())), t.two);
        assertTrue(ways(cast, foil).isEmpty(), "The Island cannot be both cards");
        UUID other = hand(t.two, "Volcanic Island"), third = hand(t.two, "Counterspell");
        cast = empty(pass(cast(main(), t.one, bolt, t.two.value())), t.two);
        GameState first = castAs(cast, foil, "alternative:", top(cast));
        assertEquals(Set.of(island, other), Set.copyOf(asked(first).options()));
        GameState second = choose(first, other);
        assertEquals(Set.of(island, third), Set.copyOf(asked(second).options()));
        GameState done = resolve(choose(second, third));
        assertEquals(20, life(done, t.two));
        assertEquals(List.of(Zone.GRAVEYARD, Zone.HAND, Zone.GRAVEYARD, Zone.GRAVEYARD, Zone.GRAVEYARD), Stream.of(foil, island, other, third, bolt).map(id -> zone(done, id)).toList());
    }

    @Test
    void gushReturnsTwoIslandsAlsoTappedOnes() {
        UUID gush = hand(t.one, "Gush"), one = mine("Island"), two = mine("Volcanic Island"), three = mine("Island");
        mine("Mountain");
        GameState main = empty(main(), t.one);
        main = Zones.withCard(main, main.cardInstances().get(one).withTapped(true));
        assertEquals("You may return two Islands you control to their owner's hand rather than pay this spell's mana cost.", way(main, gush, "alternative:").text());
        GameState asked = castAs(main, gush, "alternative:");
        assertEquals(Set.of(one, two, three), Set.copyOf(asked(asked).options()));
        GameState paid = choose(asked, one, two);
        assertEquals(List.of(Zone.HAND, Zone.HAND, Zone.BATTLEFIELD), Stream.of(one, two, three).map(id -> zone(paid, id)).toList());
        int cards = paid.players().get(t.one).hand().size();
        assertEquals(cards + 2, resolve(paid).players().get(t.one).hand().size());
    }

    @Test
    void thwartNeedsThreeIslands() {
        UUID thwart = hand(t.two, "Thwart"), bolt = hand(t.one, "Lightning Bolt");
        List<UUID> islands = List.of(theirs("Island"), theirs("Island"));
        GameState cast = empty(pass(cast(main(), t.one, bolt, t.two.value())), t.two);
        assertTrue(ways(cast, thwart).isEmpty());
        UUID third = theirs("Island");
        cast = empty(pass(cast(main(), t.one, bolt, t.two.value())), t.two);
        GameState done = resolve(castAs(cast, thwart, "alternative:", top(cast)));
        assertEquals(20, life(done, t.two));
        Stream.concat(islands.stream(), Stream.of(third)).forEach(island -> assertEquals(Zone.HAND, zone(done, island)));
    }

    @Test
    void flashOfInsightExilesBlueCardsForX() {
        UUID flash = add(t.one, Zone.GRAVEYARD, "Flash of Insight");
        List<UUID> blue = List.of(add(t.one, Zone.GRAVEYARD, "Opt"), add(t.one, Zone.GRAVEYARD, "Stifle"), add(t.one, Zone.GRAVEYARD, "Gush"));
        UUID red = add(t.one, Zone.GRAVEYARD, "Lightning Bolt");
        GameState main = withPool(main(), "UU");
        LegalAction way = way(main, flash, "flashback:");
        assertEquals(3, way.maximumX(), "It cannot exile itself, and a red card does not count");
        assertEquals("Flashback—{1}{U}, Exile X blue cards from your graveyard.", way.text());
        List<UUID> library = main.players().get(t.one).library();
        GameState asked = sequencer.castSpell(main, t.one, flash, way.ability(), List.of(), 2, List.of()).state();
        assertEquals(new HashSet<>(blue), new HashSet<>(asked(asked).options()));
        GameState looking = resolve(choose(asked, blue.get(0), blue.get(2)));
        assertEquals(library.subList(0, 2), asked(looking).options());
        GameState done = choose(looking, library.get(1));
        assertEquals(Zone.HAND, zone(done, library.get(1)));
        assertEquals(library.getFirst(), done.players().get(t.one).library().getLast());
        assertEquals(List.of(Zone.EXILE, Zone.EXILE, Zone.GRAVEYARD, Zone.EXILE, Zone.GRAVEYARD), Stream.of(flash, blue.get(0), blue.get(1), blue.get(2), red).map(id -> zone(done, id)).toList());
        GameState none = resolve(sequencer.castSpell(main, t.one, flash, way.ability(), List.of(), 0, List.of()).state());
        assertFalse(asks(none));
        assertEquals(library, none.players().get(t.one).library());
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(main, t.one, flash, way.ability(), List.of(), 4, List.of()));
    }

    // Looking at cards

    @Test
    void impulseTakesOneOfFourAndTheRestGoesToTheBottomInOrder() {
        UUID impulse = hand(t.one, "Impulse");
        GameState main = main();
        List<UUID> library = main.players().get(t.one).library();
        GameState looking = resolve(cast(main, t.one, impulse));
        assertEquals(ChoiceKind.CHOOSE_CARDS, asked(looking).kind());
        assertEquals(library.subList(0, 4), asked(looking).options());
        GameState ordering = choose(looking, library.get(2));
        assertEquals(ChoiceKind.ORDER_CARDS, asked(ordering).kind());
        GameState done = choose(ordering, library.get(3), library.get(0), library.get(1));
        List<UUID> now = done.players().get(t.one).library();
        assertEquals(List.of(library.get(3), library.get(0), library.get(1)), now.subList(now.size() - 3, now.size()));
        assertEquals(Zone.HAND, zone(done, library.get(2)));
        assertEquals(Zone.GRAVEYARD, zone(done, impulse));
    }

    @Test
    void optLooksBeforeItDraws() {
        UUID opt = hand(t.one, "Opt");
        GameState main = main();
        List<UUID> library = main.players().get(t.one).library();
        GameState asked = resolve(cast(main, t.one, opt));
        assertEquals(ChoiceKind.SCRY, asked(asked).kind());
        assertEquals(library.subList(0, 1), asked(asked).options());
        assertEquals(Zone.HAND, zone(choose(asked), library.get(0)));
        GameState other = choose(asked, library.get(0));
        assertEquals(Zone.HAND, zone(other, library.get(1)));
        assertEquals(library.get(0), other.players().get(t.one).library().getLast());
    }

    @Test
    void portentIsForAnyLibraryAndDrawsInTheNextUpkeep() {
        UUID portent = hand(t.one, "Portent");
        GameState main = main();
        List<UUID> library = main.players().get(t.two).library();
        int cards = main.players().get(t.one).hand().size() - 1;
        GameState asked = resolve(cast(main, t.one, portent, t.two.value()));
        assertEquals(t.one, asked(asked).playerId());
        GameState ordered = choose(asked, library.get(2), library.get(0), library.get(1));
        GameState done = choose(ordered);
        assertEquals(List.of(library.get(2), library.get(0), library.get(1)), done.players().get(t.two).library().subList(0, 3));
        assertEquals(cards, done.players().get(t.one).hand().size());
        GameState next = nextTurn(done);
        while (next.step() == GameStep.UNTAP || !next.stack().isEmpty()) next = onwards(next);
        assertEquals(GameStep.UPKEEP, next.step());
        assertEquals(t.two, next.activePlayerId());
        assertEquals(cards + 1, next.players().get(t.one).hand().size());
        assertTrue(answer(ordered, 1).stack().isEmpty(), "Shuffling is allowed too");
    }

    @Test
    void accumulatedKnowledgeCountsBothGraveyardsButNotItself() {
        UUID knowledge = hand(t.one, "Accumulated Knowledge");
        int before = main().players().get(t.one).hand().size() - 1;
        assertEquals(before + 1, resolve(cast(main(), t.one, knowledge)).players().get(t.one).hand().size());
        add(t.one, Zone.GRAVEYARD, "Accumulated Knowledge");
        add(t.two, Zone.GRAVEYARD, "Accumulated Knowledge");
        add(t.two, Zone.GRAVEYARD, "Opt");
        assertEquals(before + 3, resolve(cast(main(), t.one, knowledge)).players().get(t.one).hand().size());
    }

    // Answers

    @Test
    void chainOfVaporCanBeSentOnForALand() {
        UUID chain = hand(t.one, "Chain of Vapor"), bear = theirs("Grizzly Bears"), ring = mine("Sol Ring"), land = theirs("Forest"), own = mine("Island");
        GameState main = main();
        assertFalse(ways(main, chain).getFirst().targets().contains(land));
        GameState asked = resolve(cast(main, t.one, chain, bear));
        assertEquals(Zone.HAND, zone(asked, bear));
        assertEquals(t.two, asked(asked).playerId());
        assertEquals(List.of(land), asked(asked).options());
        assertTrue(choose(asked).stack().isEmpty());
        GameState aiming = choose(asked, land);
        assertEquals(ChoiceKind.NEW_TARGETS, asked(aiming).kind());
        assertEquals(t.two, asked(aiming).playerId());
        GameState back = resolve(choose(aiming, ring));
        assertEquals(Zone.HAND, zone(back, ring));
        assertEquals(Zone.GRAVEYARD, zone(back, land));
        assertEquals(t.one, asked(back).playerId());
        assertEquals(List.of(own), asked(back).options());
        GameState done = choose(back);
        assertTrue(done.stack().isEmpty());
        assertEquals(Zone.GRAVEYARD, zone(done, chain));
    }

    @Test
    void annulAndHydroblastOnlyStopWhatTheySay() {
        UUID annul = hand(t.two, "Annul"), blast = hand(t.two, "Hydroblast"), bolt = hand(t.one, "Lightning Bolt"), ring = hand(t.one, "Sol Ring"), web = hand(t.one, "Essence Flare");
        UUID bear = mine("Grizzly Bears"), pup = mine("Jackal Pup");
        GameState red = rich(pass(cast(main(), t.one, bolt, t.two.value())));
        assertTrue(ways(red, annul).isEmpty());
        assertEquals(20, life(resolve(castAs(red, blast, "spell:[target=red]counter", top(red))), t.two));
        GameState artifact = rich(pass(cast(main(), t.one, ring)));
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(artifact, t.two, annul, top(artifact))), ring));
        // Hydroblast can have any spell as its target, but does nothing unless it is red.
        assertEquals(Zone.BATTLEFIELD, zone(resolve(castAs(artifact, blast, "spell:[target=red]counter", top(artifact))), ring));
        GameState aura = rich(pass(cast(main(), t.one, web, bear)));
        assertEquals(List.of(top(aura)), ways(aura, annul).getFirst().targets());
        assertEquals(Zone.GRAVEYARD, zone(resolve(castAs(aura, blast, "spell:[target=red]destroy", pup)), pup));
        assertEquals(Zone.BATTLEFIELD, zone(resolve(castAs(aura, blast, "spell:[target=red]destroy", bear)), bear));
    }

    @Test
    void hibernationReturnsEverythingGreen() {
        UUID sleep = hand(t.one, "Hibernation"), bear = theirs("Grizzly Bears"), own = mine("Grizzly Bears"), giant = theirs("Hill Giant"), forest = theirs("Forest");
        GameState done = resolve(cast(main(), t.one, sleep));
        assertEquals(List.of(Zone.HAND, Zone.HAND, Zone.BATTLEFIELD, Zone.BATTLEFIELD), Stream.of(bear, own, giant, forest).map(id -> zone(done, id)).toList());
        assertTrue(done.players().get(t.two).hand().contains(bear));
    }

    @Test
    void dominatePaysForTheManaValueAndKeepsTheCreature() {
        UUID dominate = hand(t.one, "Dominate"), giant = theirs("Hill Giant"), bear = theirs("Grizzly Bears");
        GameState main = withPool(main(), "UUCCCC");
        LegalAction only = ways(main, dominate).getFirst();
        assertEquals(List.of(bear), only.targets(), "Hill Giant costs one more than there is");
        assertNull(only.maximumX(), "The target decides X");
        GameState rich = main();
        assertEquals(4, sequencer.impliedX(rich, dominate, null, List.of(giant)).orElseThrow());
        GameState done = resolve(sequencer.castSpell(rich, t.one, dominate, null, List.of(giant), 4, List.of()).state());
        assertEquals(t.one, sequencer.project(done).characteristics(giant).controllerId());
        assertEquals(t.one, sequencer.project(nextTurn(nextTurn(done))).characteristics(giant).controllerId());
        assertThrows(GameRuleViolation.class, () -> sequencer.castSpell(rich, t.one, dominate, null, List.of(giant), 3, List.of()));
    }

    @Test
    void essenceFlareShrinksTheCreatureInEachUpkeepOfItsController() {
        UUID flare = hand(t.one, "Essence Flare"), bear = theirs("Grizzly Bears");
        GameState done = resolve(cast(main(), t.one, flare, bear));
        assertSize(done, bear, 4, 2);
        GameState theirs = passUntil(nextTurn(done), GameStep.PRECOMBAT_MAIN);
        assertSize(theirs, bear, 4, 1);
        GameState mine = passUntil(nextTurn(theirs), GameStep.PRECOMBAT_MAIN);
        assertSize(mine, bear, 4, 1);
        GameState dead = passUntil(nextTurn(mine), GameStep.PRECOMBAT_MAIN);
        assertEquals(List.of(Zone.GRAVEYARD, Zone.GRAVEYARD), List.of(zone(dead, bear), zone(dead, flare)));
    }

    @Test
    void powderKegDestroysWhatHasAsManyManaAsItHadCounters() {
        UUID keg = mine("Powder Keg"), ring = theirs("Sol Ring"), bear = theirs("Grizzly Bears"), prospector = theirs("Skirk Prospector"), land = theirs("Mishra's Factory"), bond = theirs("Fastbond"), mox = theirs("Mox Pearl");
        GameState zero = resolve(use(main(), t.one, keg, null));
        assertEquals(List.of(Zone.GRAVEYARD, Zone.BATTLEFIELD, Zone.BATTLEFIELD), Stream.of(mox, ring, land).map(id -> zone(zero, id)).toList());
        GameState state = nextTurn(main());
        while (state.activePlayerId().equals(t.two) || !asks(state)) state = onwards(state);
        state = resolve(answer(state, 1));
        assertEquals(1, state.cardInstances().get(keg).counters("fuse"));
        GameState done = resolve(use(state, t.one, keg, null));
        assertEquals(List.of(Zone.GRAVEYARD, Zone.GRAVEYARD, Zone.GRAVEYARD, Zone.BATTLEFIELD, Zone.BATTLEFIELD, Zone.BATTLEFIELD),
                Stream.of(keg, ring, prospector, bear, bond, mox).map(id -> zone(done, id)).toList());
    }

    @Test
    void tsabosWebHoldsLandsWithAbilities() {
        UUID web = hand(t.one, "Tsabo's Web"), port = theirs("Rishadan Port"), factory = theirs("Mishra's Factory"), island = theirs("Island"), ring = theirs("Barbarian Ring"), stone = theirs("Sol Ring");
        GameState main = main();
        int cards = main.players().get(t.one).hand().size() - 1;
        GameState done = resolve(cast(main, t.one, web));
        assertEquals(cards + 1, done.players().get(t.one).hand().size());
        for (UUID id : List.of(port, factory, island, ring, stone)) done = Zones.withCard(done, done.cardInstances().get(id).withTapped(true));
        GameState theirs = nextTurn(done);
        assertEquals(List.of(true, true, false, true, false), Stream.of(port, factory, island, ring, stone).map(id -> theirs.cardInstances().get(id).tapped()).toList());
    }

    // Storm

    private GameState brainFreezeAfterTwoSpells(UUID freeze) {
        UUID one = hand(t.one, "Lightning Bolt"), two = hand(t.two, "Lightning Bolt");
        t.library(t.two, 20);
        GameState first = cast(main(), t.one, one, t.two.value());
        GameState second = cast(pass(first), t.two, two, t.one.value());
        return cast(resolve(second), t.one, freeze, t.two.value());
    }

    @Test
    void stormCopiesTheSpellForEachSpellBeforeIt() {
        UUID freeze = hand(t.one, "Brain Freeze");
        GameState cast = brainFreezeAfterTwoSpells(freeze);
        assertEquals(2, cast.stack().size(), "Storm waits above the spell");
        GameState asked = resolve(cast);
        int graveyard = asked.players().get(t.two).graveyard().size();
        GameState copies = pick(asked, "Same target for every copy");
        assertEquals(3, copies.stack().size());
        assertEquals(graveyard + 9, resolve(copies).players().get(t.two).graveyard().size());
        GameState each = pick(asked, "Choose for each copy");
        assertEquals(ChoiceKind.NEW_TARGETS, asked(each).kind());
        GameState other = choose(choose(each, t.one.value()));
        GameState done = resolve(other);
        assertEquals(graveyard + 6, done.players().get(t.two).graveyard().size());
        // Lightning Bolt, three cards and Brain Freeze itself.
        assertEquals(5, done.players().get(t.one).graveyard().size());
        assertTrue(done.cardInstances().values().stream().noneMatch(CardInstance::token), "The copies are gone");
    }

    @Test
    void stormAloneDoesNothing() {
        UUID freeze = hand(t.one, "Brain Freeze");
        t.library(t.two, 20);
        GameState done = resolve(cast(main(), t.one, freeze, t.two.value()));
        assertFalse(asks(done));
        assertEquals(3, done.players().get(t.two).graveyard().size());
    }

    @Test
    void stormStillCopiesASpellThatWasCountered() {
        UUID freeze = hand(t.one, "Brain Freeze"), counter = hand(t.two, "Counterspell");
        GameState cast = brainFreezeAfterTwoSpells(freeze);
        GameState countered = resolveTop(cast(pass(cast), t.two, counter, cast.stack().getFirst().objectId()));
        assertEquals(Zone.GRAVEYARD, zone(countered, freeze));
        int graveyard = countered.players().get(t.two).graveyard().size();
        GameState done = resolve(pick(resolve(countered), "Same target for every copy"));
        // Counterspell was cast after Brain Freeze, so there are still two copies.
        assertEquals(graveyard + 6, done.players().get(t.two).graveyard().size());
    }

    @Test
    void stifleCountersStorm() {
        UUID freeze = hand(t.one, "Brain Freeze"), stifle = hand(t.two, "Stifle");
        GameState cast = brainFreezeAfterTwoSpells(freeze);
        int graveyard = cast.players().get(t.two).graveyard().size();
        GameState done = resolve(cast(pass(cast), t.two, stifle, top(cast)));
        assertEquals(graveyard + 4, done.players().get(t.two).graveyard().size(), "Three cards and Stifle");
    }
}
