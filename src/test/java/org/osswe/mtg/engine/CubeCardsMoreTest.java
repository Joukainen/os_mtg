package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The cards that cubes want and that needed something new from the engine. */
class CubeCardsMoreTest extends CubeCardsHelp {
    // Other ways to pay

    @Test
    void forceOfWillCanBePaidWithABlueCard() {
        UUID bolt = hand(t.one, "Lightning Bolt"), force = hand(t.two, "Force of Will"), blue = hand(t.two, "Brainstorm"), red = hand(t.two, "Incinerate");
        GameState cast = pass(spell(bolt, t.two.value()));
        UUID target = cast.stack().getLast().objectId();
        GameState free = run(castAs(empty(cast, t.two), t.two, force, "alternative:", target));
        assertEquals(Zone.EXILE, zone(free, blue));
        held(free, red);
        assertEquals(19, life(free, t.two), "One life, and no damage");
        assertEquals(20, life(run(cast(cast, t.two, force, target)), t.two), "Paid with mana");
        GameState poor = Zones.withPlayer(cast, cast.players().get(t.two).withLifeTotal(0));
        assertThrows(GameRuleViolation.class, () -> castAs(empty(poor, t.two), t.two, force, "alternative:", target));
    }

    @Test
    void dazeReturnsAnIsland() {
        UUID bolt = hand(t.one, "Lightning Bolt"), daze = hand(t.two, "Daze"), island = theirs("Island"), swamp = theirs("Swamp");
        GameState cast = empty(pass(spell(bolt, t.two.value())), t.one);
        GameState done = run(castAs(empty(cast, t.two), t.two, daze, "alternative:", cast.stack().getLast().objectId()));
        held(done, island);
        on(done, swamp);
        assertEquals(20, life(done, t.two));
    }

    @Test
    void flashbackWithOtherCosts() {
        UUID deep = grave("Deep Analysis"), dart = grave("Lava Dart"), screech = grave("Battle Screech"), therapy = grave("Cabal Therapy");
        UUID mountain = mine("Mountain"), forest = mine("Forest"), giant = theirs("Hill Giant"), one = mine("Mother of Runes"), two = mine("Silver Knight"), three = mine("Mother of Runes"), red = mine("Mogg Fanatic");
        UUID bolt = hand(t.two, "Lightning Bolt"), other = hand(t.two, "Lightning Bolt"), safe = hand(t.two, "Incinerate");
        GameState main = main();
        GameState drawn = run(castAs(main, t.one, deep, "flashback:", t.one.value()));
        assertEquals(17, life(drawn, t.one));
        assertEquals(hand(main, t.one) + 2, hand(drawn, t.one));
        assertEquals(Zone.EXILE, zone(drawn, deep));
        GameState hit = run(castAs(main, t.one, dart, "flashback:", t.two.value()));
        assertEquals(19, life(hit, t.two));
        dead(hit, mountain);
        on(hit, forest, giant);
        GameState birds = run(castAs(main, t.one, screech, "flashback:"));
        assertEquals(List.of("Bird 1/1", "Bird 1/1"), tokenNames(birds));
        for (UUID id : List.of(one, two, three)) assertTrue(birds.cardInstances().get(id).tapped());
        GameState named = castAs(main, t.one, therapy, "flashback:", t.two.value());
        named = run(choose(named, red), pick(option("Lightning Bolt")));
        dead(named, red, bolt, other);
        held(named, safe);
    }

    @Test
    void cabalTherapyCannotNameALand() {
        UUID therapy = hand(t.one, "Cabal Therapy");
        var names = sequencer.pendingChoice(resolveTop(spell(therapy, t.two.value()))).orElseThrow().options();
        assertTrue(names.contains(option("Lightning Bolt")));
        assertFalse(names.contains(option("Island")) || names.contains(option("Gaea's Cradle")));
    }

    @Test
    void dismantlingBlowWithAndWithoutItsKicker() {
        UUID blow = hand(t.one, "Dismantling Blow"), orb = theirs("Winter Orb");
        GameState main = main();
        GameState plain = run(cast(main, t.one, blow, orb)), kicked = run(castAs(main, t.one, blow, "kicker:", orb));
        dead(plain, orb);
        dead(kicked, orb);
        assertEquals(hand(main, t.one) - 1, hand(plain, t.one));
        assertEquals(hand(main, t.one) + 1, hand(kicked, t.one));
        assertThrows(GameRuleViolation.class, () -> castAs(pools(main, ManaPool.of("WCC"), t.one), t.one, blow, "kicker:", orb));
    }

    @Test
    void avatarOfWoeIsCheapWhenManyHaveDied() {
        UUID avatar = hand(t.one, "Avatar of Woe"), giant = theirs("Hill Giant"), out = mine("Avatar of Woe");
        for (int i = 0; i < 9; i++) grave("Hill Giant");
        assertEquals(8, price(main(), t.one, avatar));
        add(t.two, Zone.GRAVEYARD, "Hill Giant");
        assertEquals(2, price(main(), t.one, avatar), "In all graveyards");
        dead(run(act(main(), out, "bury", giant)), giant);
    }

    // From the graveyard

    @Test
    void cardsThatComeBackInTheUpkeep() {
        UUID dragon = grave("Eternal Dragon"), hammer = grave("Hammer of Bogardan"), gladiator = grave("Undead Gladiator"), card = hand(t.one, "Mountain");
        GameState main = main();
        for (UUID id : List.of(dragon, hammer, gladiator)) assertThrows(GameRuleViolation.class, () -> act(main, id, "in_graveyard"), "Only in the upkeep");
        GameState upkeep = inUpkeep();
        held(run(act(upkeep, dragon, "in_graveyard")), dragon);
        held(run(act(upkeep, hammer, "in_graveyard")), hammer);
        GameState back = run(act(upkeep, gladiator, "in_graveyard"), pick(card));
        held(back, gladiator);
        dead(back, card);
        assertTrue(new LegalChoices(sequencer).actions(upkeep, t.one).stream().map(LegalAction::cardId).toList().containsAll(List.of(dragon, hammer, gladiator)));
    }

    @Test
    void ashenGhoulNeedsThreeCreaturesAboveIt() {
        UUID ghoul = grave("Ashen Ghoul");
        grave("Hill Giant");
        grave("Mountain");
        grave("Hill Giant");
        GameState two = inUpkeep();
        assertThrows(GameRuleViolation.class, () -> act(two, ghoul, "in_graveyard"));
        grave("Hill Giant");
        on(run(act(inUpkeep(), ghoul, "in_graveyard")), ghoul);
    }

    @Test
    void gloryProtectsFromTheGraveyardOnly() {
        UUID glory = grave("Glory"), bears = mine("Grizzly Bears"), enemy = theirs("Grizzly Bears"), out = mine("Glory");
        GameState main = main();
        GameState safe = run(act(main, glory, "in_graveyard"), pick(option("red")));
        assertTrue(has(safe, bears, "protection_R"));
        assertFalse(has(safe, enemy, "protection_R"));
        assertThrows(GameRuleViolation.class, () -> act(main, out, "in_graveyard"));
    }

    @Test
    void plainscyclingFindsAPlains() {
        UUID dragon = hand(t.one, "Eternal Dragon"), plains = deck("Plains"), dual = deck("Savannah"), forest = deck("Forest");
        GameState asked = resolve(sequencer.activateAbility(main(), t.one, dragon, null, List.of(), 0).state());
        assertEquals(Set.of(plains, dual), new HashSet<>(sequencer.pendingChoice(asked).orElseThrow().options()));
        GameState done = run(asked, pick(plains));
        held(done, plains);
        dead(done, dragon);
        assertEquals(Zone.LIBRARY, zone(done, forest));
    }

    @Test
    void hornsAndSparksWithACreatureOnTop() {
        UUID horror = grave("Krovikan Horror"), spark = grave("Death Spark");
        grave("Hill Giant");
        GameState start = run(inUpkeep(), pick(spark));
        held(start, spark);
        dead(start, horror);
        GameState end = nextTurn(start);
        dead(end, horror);
        UUID second = mine("Krovikan Horror"), food = mine("Hill Giant");
        assertEquals(19, life(run(act(main(), second, "damage", t.two.value()), pick(food)), t.two));
    }

    @Test
    void krovikanHorrorReturnsInAnyEndStep() {
        UUID horror = grave("Krovikan Horror");
        grave("Hill Giant");
        GameState state = main();
        while (sequencer.pendingChoice(state).isEmpty()) state = pass(state);
        held(run(choose(state, horror)), horror);
    }

    // Costs of abilities

    @Test
    void enchantmentsThatReturnToTheHand() {
        UUID nightmare = mine("Recurring Nightmare"), attunement = mine("Attunement"), bears = mine("Grizzly Bears"), giant = grave("Hill Giant");
        UUID a = hand(t.one, "Mountain"), b = hand(t.one, "Forest"), c = hand(t.one, "Swamp"), d = hand(t.one, "Plains");
        GameState main = main();
        GameState raised = run(act(main, nightmare, "return(self)", giant));
        held(raised, nightmare);
        on(raised, giant);
        dead(raised, bears);
        GameState drawn = run(act(main, attunement, "return(self)"), pick(a, b, c, d));
        held(drawn, attunement);
        dead(drawn, a, b, c, d);
        assertEquals(hand(main, t.one), hand(drawn, t.one), "Attunement and three cards for four");
    }

    @Test
    void manaFromWallsAndMills() {
        UUID roots = mine("Wall of Roots"), kin = mine("Millikin"), tinder = mine("Tinder Wall");
        GameState main = empty(main(), t.one);
        GameState green = sequencer.activateAbility(main, t.one, roots, null, List.of(), 0).state();
        assertEquals(ManaPool.of("G"), pool(green, t.one));
        assertSize(green, roots, 0, 4);
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(green, t.one, roots, null, List.of(), 0), "Once each turn");
        UUID top = main.players().get(t.one).library().getFirst();
        GameState milled = sequencer.activateAbility(main, t.one, kin, null, List.of(), 0).state();
        assertEquals(ManaPool.of("C"), pool(milled, t.one));
        dead(milled, top);
        assertEquals(ManaPool.of("RR"), made(main, tinder));
    }

    @Test
    void tinderWallBurnsWhatItBlocks() {
        UUID giant = mine("Grizzly Bears"), wall = theirs("Tinder Wall"), other = mine("Grizzly Bears");
        GameState blocked = blocks(attackFrom(main(), giant, other), Map.of(wall, giant));
        GameState theirTurn = blocked.priority().playerWithPriority().orElseThrow().equals(t.two) ? blocked : pass(blocked);
        assertThrows(GameRuleViolation.class, () -> act(theirTurn, wall, "damage", other));
        dead(run(act(theirTurn, wall, "damage", giant)), giant, wall);
    }

    // Fading

    @Test
    void tangleWireTapsAndFades() {
        UUID wire = hand(t.one, "Tangle Wire");
        List<UUID> theirs = new ArrayList<>();
        for (int i = 0; i < 5; i++) theirs.add(theirs("Mountain"));
        GameState state = resolve(spell(wire, null));
        assertEquals(4, state.cardInstances().get(wire).counters("fade"));
        GameState turn = passUntil(nextTurn(state), GameStep.PRECOMBAT_MAIN);
        assertEquals(4, theirs.stream().filter(id -> turn.cardInstances().get(id).tapped()).count());
        assertEquals(3, passUntil(nextTurn(turn), GameStep.PRECOMBAT_MAIN).cardInstances().get(wire).counters("fade"));
        GameState last = Zones.withCard(turn, turn.cardInstances().get(wire).withCounters("fade", 0));
        dead(passUntil(nextTurn(last), GameStep.PRECOMBAT_MAIN), wire);
    }

    @Test
    void parallaxWaveGivesBackWhatItTook() {
        UUID wave = hand(t.one, "Parallax Wave"), giant = theirs("Hill Giant"), bears = mine("Grizzly Bears"), vindicate = hand(t.one, "Vindicate");
        GameState state = resolve(spell(wave, null));
        assertEquals(5, state.cardInstances().get(wave).counters("fade"));
        GameState gone = run(act(run(act(state, wave, "exile_linked", giant)), wave, "exile_linked", bears));
        assertEquals(List.of(Zone.EXILE, Zone.EXILE), List.of(zone(gone, giant), zone(gone, bears)));
        GameState back = run(cast(gone, t.one, vindicate, wave));
        on(back, giant, bears);
        assertEquals(t.two, back.cardInstances().get(giant).controllerId());
    }

    // Graveyards

    @Test
    void cardsFromTheLibraryToTheGraveyard() {
        UUID entomb = hand(t.one, "Entomb"), buried = hand(t.one, "Buried Alive"), a = deck("Hill Giant"), b = deck("Grizzly Bears"), c = deck("Verdant Force"), ring = deck("Sol Ring");
        GameState main = main();
        dead(run(cast(main, t.one, entomb, null), pick(ring)), ring);
        GameState three = run(cast(main, t.one, buried, null), pick(a, b, c));
        dead(three, a, b, c);
        assertEquals(Zone.LIBRARY, zone(three, ring));
    }

    @Test
    void exhumeIsForEverybody() {
        UUID exhume = hand(t.one, "Exhume"), giant = grave("Hill Giant"), bears = grave("Grizzly Bears"), force = add(t.two, Zone.GRAVEYARD, "Verdant Force");
        GameState asked = resolveTop(spell(exhume, null));
        assertEquals(t.one, sequencer.pendingChoice(asked).orElseThrow().playerId());
        GameState done = run(asked, pick(giant));
        on(done, giant, force);
        dead(done, bears);
        assertEquals(t.two, done.cardInstances().get(force).controllerId());
    }

    @Test
    void livingDeathSwapsTheDeadAndTheLiving() {
        UUID death = hand(t.one, "Living Death"), giant = grave("Hill Giant"), bears = mine("Grizzly Bears"), force = add(t.two, Zone.GRAVEYARD, "Verdant Force"), elf = theirs("Fyndhorn Elves"), land = grave("Mountain");
        GameState done = run(spell(death, null));
        on(done, giant, force);
        dead(done, bears, elf, land);
        assertEquals(t.two, done.cardInstances().get(force).controllerId());
    }

    @Test
    void theTopCreatureDancesForATurn() {
        for (String name : List.of("Shallow Grave", "Corpse Dance")) {
            UUID card = hand(t.one, name), low = grave("Hill Giant"), high = grave("Grizzly Bears");
            grave("Mountain");
            GameState done = run(spell(card, null));
            on(done, high);
            dead(done, low);
            assertTrue(has(done, high, "haste"));
            assertEquals(Zone.EXILE, zone(nextTurn(done), high));
        }
        UUID dance = hand(t.one, "Corpse Dance");
        held(run(castAs(main(), t.one, dance, "buyback:")), dance);
    }

    @Test
    void goblinWelderSwapsArtifacts() {
        UUID welder = mine("Goblin Welder"), ring = theirs("Sol Ring"), orb = add(t.two, Zone.GRAVEYARD, "Winter Orb"), mineToo = grave("Mindless Automaton");
        GameState main = main();
        GameState done = run(act(main, welder, "weld", ring, orb));
        dead(done, ring);
        on(done, orb);
        assertEquals(t.two, done.cardInstances().get(orb).controllerId());
        assertThrows(GameRuleViolation.class, () -> act(main, welder, "weld", ring, mineToo), "Two different players");
    }

    // Hands and libraries

    @Test
    void duressLooksForSomethingElseThanCreaturesAndLands() {
        UUID duress = hand(t.one, "Duress"), bolt = hand(t.two, "Lightning Bolt"), ring = hand(t.two, "Sol Ring"), giant = hand(t.two, "Hill Giant"), land = hand(t.two, "Mountain");
        GameState asked = resolveTop(spell(duress, t.two.value()));
        var choice = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(t.one, choice.playerId());
        assertEquals(Set.of(bolt, ring), new HashSet<>(choice.options()));
        GameState done = run(asked, pick(ring));
        dead(done, ring);
        held(done, bolt, giant, land);
    }

    @Test
    void gerrardsVerdictCountsLands() {
        UUID verdict = hand(t.one, "Gerrard's Verdict"), land = hand(t.two, "Mountain"), other = hand(t.two, "Forest"), bolt = hand(t.two, "Lightning Bolt");
        GameState asked = resolveTop(spell(verdict, t.two.value()));
        assertEquals(t.two, sequencer.pendingChoice(asked).orElseThrow().playerId());
        assertEquals(26, life(run(asked, pick(land, other)), t.one));
        assertEquals(23, life(run(asked, pick(land, bolt)), t.one));
    }

    @Test
    void factOrFictionMakesTwoPiles() {
        UUID fact = hand(t.one, "Fact or Fiction");
        GameState main = main();
        List<UUID> five = main.players().get(t.one).library().subList(0, 5);
        GameState asked = resolveTop(cast(main, t.one, fact, null));
        var split = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(t.two, split.playerId());
        assertEquals(new HashSet<>(five), new HashSet<>(split.options()));
        GameState chosen = choose(asked, five.get(0), five.get(1));
        var pile = sequencer.pendingChoice(chosen).orElseThrow();
        assertEquals(t.one, pile.playerId());
        GameState second = run(chosen, pick(pile.options().get(1)));
        held(second, five.get(2), five.get(3), five.get(4));
        dead(second, five.get(0), five.get(1));
        GameState first = run(chosen, pick(pile.options().get(0)));
        held(first, five.get(0), five.get(1));
        dead(first, five.get(2), five.get(3), five.get(4));
    }

    @Test
    void predictAndTheWitchNameACard() {
        UUID predict = hand(t.one, "Predict"), witch = mine("Divining Witch"), food = hand(t.one, "Mountain");
        GameState main = main();
        String top = name(main, main.players().get(t.two).library().getFirst());
        int before = hand(main, t.one);
        assertEquals(before + 1, hand(run(cast(main, t.one, predict, t.two.value()), pick(option(top))), t.one));
        assertEquals(before, hand(run(cast(main, t.one, predict, t.two.value()), pick(option("Black Lotus").equals(option(top)) ? option("Sol Ring") : option("Lightning Bolt"))), t.one));
        UUID bolt = deck("Lightning Bolt");
        GameState with = main();
        List<UUID> library = with.players().get(t.one).library();
        int at = library.indexOf(bolt);
        GameState found = run(act(with, witch, "divine"), pick(food), pick(option("Lightning Bolt")));
        assertEquals(at < 6 ? Zone.EXILE : Zone.HAND, zone(found, bolt));
        assertEquals(at < 6 ? 0 : library.size() - at - 1, found.players().get(t.one).library().size());
    }

    @Test
    void scrollRackSwapsHandAndLibrary() {
        UUID rack = mine("Scroll Rack"), a = hand(t.one, "Mountain"), b = hand(t.one, "Forest");
        GameState main = main();
        List<UUID> two = main.players().get(t.one).library().subList(0, 2);
        GameState done = run(act(main, rack, "rack"), pick(a, b), pick(b, a));
        held(done, two.get(0), two.get(1));
        assertEquals(List.of(b, a), done.players().get(t.one).library().subList(0, 2));
    }

    @Test
    void goblinRecruiterStacksTheLibrary() {
        UUID recruiter = hand(t.one, "Goblin Recruiter"), a = deck("Mogg Fanatic"), b = deck("Goblin Matron"), giant = deck("Hill Giant");
        GameState done = run(spell(recruiter, null), pick(a, b), pick(b, a));
        assertEquals(List.of(b, a), done.players().get(t.one).library().subList(0, 2));
        assertEquals(Zone.LIBRARY, zone(done, giant));
    }

    @Test
    void wildResearchDiscardsAtRandom() {
        UUID research = mine("Wild Research"), moon = deck("Bad Moon"), bolt = deck("Lightning Bolt");
        GameState main = main();
        for (var one : Map.of("{1}{W}", moon, "{1}{U}", bolt).entrySet()) {
            GameState done = run(act(main, research, one.getKey()), pick(one.getValue()));
            assertNotEquals(Zone.LIBRARY, zone(done, one.getValue()));
            assertEquals(hand(main, t.one), hand(done, t.one));
            assertEquals(1, done.players().get(t.one).graveyard().size());
        }
    }

    @Test
    void grindstoneRepeatsForSharedColors() {
        UUID stone = mine("Grindstone");
        GameState main = main();
        List<UUID> library = List.copyOf(main.players().get(t.two).library());
        GameState done = run(act(main, stone, "grind", t.two.value()));
        assertEquals(2, library.size() - done.players().get(t.two).library().size(), "Lands have no color");
        for (int i = 0; i < 3; i++) add(t.two, Zone.LIBRARY, "Lightning Bolt");
        GameState red = main();
        List<UUID> cards = red.players().get(t.two).library();
        List<UUID> reds = cards.stream().sorted(Comparator.comparing(id -> name(red, id).equals("Lightning Bolt") ? 0 : 1)).toList();
        PlayerState player = red.players().get(t.two);
        GameState ordered = Zones.withPlayer(red, player.withZones(reds, player.hand(), player.battlefield(), player.graveyard(), player.exile(), player.landPlaysThisTurn()));
        assertEquals(4, reds.size() - run(act(ordered, stone, "grind", t.two.value())).players().get(t.two).library().size());
    }

    @Test
    void anvilOfBogardanLootsForEverybody() {
        mine("Anvil of Bogardan");
        UUID card = hand(t.one, "Mountain");
        for (int i = 0; i < 9; i++) hand(t.two, "Forest");
        GameState end = passUntil(nextTurn(upkeep()), GameStep.PRECOMBAT_MAIN);
        assertEquals(10, hand(end, t.two), "One more, and one less");
        GameState kept = nextTurn(end);
        assertEquals(10, hand(kept, t.two), "No maximum hand size");
        GameState asked = kept;
        while (asked.step() != GameStep.DRAW) asked = onwards(asked);
        while (sequencer.pendingChoice(asked).isEmpty()) asked = pass(asked);
        assertEquals(t.one, sequencer.pendingChoice(asked).orElseThrow().playerId());
        dead(run(asked, pick(card)), card);
    }

    // Everything else

    @Test
    void shadowAndFear() {
        UUID priest = mine("Soltari Priest"), infiltrator = mine("Shadowmage Infiltrator"), giant = mine("Hill Giant"), bears = theirs("Grizzly Bears"), shade = theirs("Soltari Priest"), knight = theirs("Black Knight");
        GameState attacked = attackFrom(main(), priest, infiltrator, giant);
        assertThrows(GameRuleViolation.class, () -> blocks(attacked, Map.of(bears, priest)));
        assertThrows(GameRuleViolation.class, () -> blocks(attacked, Map.of(shade, giant)));
        assertThrows(GameRuleViolation.class, () -> blocks(attacked, Map.of(bears, infiltrator)));
        assertDoesNotThrow(() -> blocks(attacked, Map.of(shade, priest)));
        assertDoesNotThrow(() -> blocks(attacked, Map.of(knight, infiltrator)));
        int before = hand(attacked, t.one);
        GameState hit = blocks(attacked, Map.of());
        while (sequencer.pendingChoice(hit).isEmpty()) hit = pass(hit);
        assertEquals(before + 1, hand(run(choose(hit, infiltrator)), t.one));
    }

    @Test
    void creaturesWithFlash() {
        UUID snake = hand(t.two, "Mystic Snake"), bolt = hand(t.one, "Lightning Bolt"), caller = hand(t.two, "Caller of the Claw"), giant = theirs("Hill Giant"), elf = theirs("Fyndhorn Elves"), wrath = hand(t.one, "Kirtar's Wrath");
        GameState main = main();
        GameState cast = pass(cast(main, t.one, bolt, t.two.value()));
        GameState countered = run(cast(cast, t.two, snake, null), pick(cast.stack().getLast().objectId()));
        on(countered, snake);
        assertEquals(20, life(countered, t.two));
        GameState swept = pass(run(cast(main, t.one, wrath, null)));
        dead(swept, giant, elf);
        assertEquals(List.of("Bear 2/2", "Bear 2/2"), tokenNames(run(cast(swept, t.two, caller, null))));
    }

    @Test
    void cityOfTraitorsLeavesForAnotherLand() {
        UUID city = hand(t.one, "City of Traitors"), other = hand(t.one, "Mountain"), enemy = theirs("City of Traitors");
        GameState played = run(sequencer.playLand(main(), t.one, city).state());
        on(played, city);
        UUID out = mine("City of Traitors");
        GameState next = run(sequencer.playLand(main(), t.one, other).state());
        dead(next, out);
        on(next, other, enemy);
    }

    @Test
    void dromarsCharmHasThreeEffectsInOrder() {
        UUID charm = hand(t.one, "Dromar's Charm"), bears = theirs("Grizzly Bears"), bolt = hand(t.one, "Lightning Bolt");
        GameState main = main();
        assertEquals(25, life(run(castAs(main, t.one, charm, "gain_life")), t.one));
        dead(run(castAs(main, t.one, charm, "-2/-2", bears)), bears);
        GameState cast = cast(main, t.one, bolt, t.two.value());
        assertEquals(20, life(run(castAs(cast, t.one, charm, "counter", cast.stack().getLast().objectId())), t.two));
        List<String> texts = new LegalChoices(sequencer).actions(cast, t.one).stream().filter(action -> action.cardId().equals(charm)).map(LegalAction::text).toList();
        assertEquals(Set.of("You gain 5 life.", "Counter target spell.", "Target creature gets -2/-2 until end of turn."), new HashSet<>(texts));
    }

    @Test
    void arcLightningDividesThree() {
        UUID arc = hand(t.one, "Arc Lightning"), elf = theirs("Fyndhorn Elves"), bears = theirs("Grizzly Bears");
        GameState main = main();
        GameState done = run(sequencer.castSpell(main, t.one, arc, null, List.of(elf, bears, bears), 0, List.of()).state());
        dead(done, elf, bears);
        assertEquals(17, life(run(cast(main, t.one, arc, t.two.value())), t.two));
        LegalAction action = new LegalChoices(sequencer).actions(main, t.one).stream().filter(one -> one.cardId().equals(arc)).findFirst().orElseThrow();
        assertEquals(3, action.maximumTargets());
    }

    @Test
    void abeyanceSilencesForATurn() {
        UUID abeyance = hand(t.one, "Abeyance"), bolt = hand(t.two, "Lightning Bolt"), fanatic = theirs("Goblin Bombardment"), food = theirs("Hill Giant"), mountain = theirs("Mountain");
        GameState main = main();
        GameState quiet = pass(run(cast(main, t.one, abeyance, t.two.value())));
        assertEquals(hand(main, t.one), hand(quiet, t.one));
        assertThrows(GameRuleViolation.class, () -> cast(quiet, t.two, bolt, t.one.value()));
        assertThrows(GameRuleViolation.class, () -> act(quiet, fanatic, "damage", t.one.value()));
        assertDoesNotThrow(() -> sequencer.activateManaAbility(quiet, t.two, mountain, sequencer.manaAbilities(quiet, mountain).getFirst()));
        on(quiet, food);
    }

    @Test
    void arcaneDenialGivesCardsInTheNextUpkeep() {
        UUID denial = hand(t.two, "Arcane Denial"), bolt = hand(t.one, "Lightning Bolt");
        GameState cast = pass(spell(bolt, t.two.value()));
        GameState countered = run(cast(cast, t.two, denial, cast.stack().getLast().objectId()));
        assertEquals(20, life(countered, t.two));
        int one = hand(countered, t.one), two = hand(countered, t.two);
        GameState upkeep = countered;
        while (upkeep.step() != GameStep.UPKEEP) upkeep = onwards(upkeep);
        GameState drawn = run(upkeep);
        boolean asked = false;
        for (GameState state = upkeep; !state.stack().isEmpty() || sequencer.pendingChoice(state).isPresent(); ) {
            var choice = sequencer.pendingChoice(state).orElse(null);
            if (choice != null) {
                // The other question is about the order of the two triggers.
                boolean draws = choice.kind() == RulesSequencer.ChoiceKind.CHOOSE_OPTION;
                if (draws) assertEquals(t.one, choice.playerId());
                asked |= draws;
                state = draws ? choose(state, choice.options().getLast()) : sequencer.choose(state, choice.playerId(), choice.options()).state();
            } else state = pass(state);
            drawn = state;
        }
        assertTrue(asked);
        assertEquals(one + 2, hand(drawn, t.one));
        assertEquals(two + 1, hand(drawn, t.two));
    }

    @Test
    void thopterSquadronComesApartAndTogether() {
        UUID squadron = hand(t.one, "Thopter Squadron");
        GameState state = resolve(spell(squadron, null));
        assertSize(state, squadron, 3, 3);
        GameState split = run(act(state, squadron, "create_token"));
        assertSize(split, squadron, 2, 2);
        assertEquals(List.of("Thopter 1/1"), tokenNames(split));
        assertTrue(has(split, tokens(split).getFirst(), "flying"));
        GameState joined = run(act(split, squadron, "add_counters"));
        assertSize(joined, squadron, 3, 3);
        assertTrue(tokens(joined).isEmpty());
    }

    @Test
    void kjeldoranOutpostNeedsAPlains() {
        UUID outpost = hand(t.one, "Kjeldoran Outpost");
        dead(run(sequencer.playLand(main(), t.one, outpost).state()), outpost);
        UUID plains = mine("Plains"), mountain = mine("Mountain");
        GameState played = run(sequencer.playLand(main(), t.one, outpost).state(), pick(plains));
        on(played, outpost, mountain);
        dead(played, plains);
        UUID out = mine("Kjeldoran Outpost");
        assertEquals(List.of("Soldier 1/1"), tokenNames(run(act(main(), out, "create_token"))));
    }

    @Test
    void flashIsPaidForOrTheCreatureDies() {
        UUID flash = hand(t.one, "Flash"), wurm = hand(t.one, "Symbiotic Wurm"), delver = hand(t.one, "Hill Giant");
        GameState main = main();
        GameState asked = resolveTop(cast(main, t.one, flash, null));
        GameState shown = choose(asked, wurm);
        on(shown, wurm);
        GameState refused = run(shown, List.of());
        dead(refused, wurm);
        assertEquals(7, tokens(refused).size());
        GameState cheap = choose(asked, delver);
        GameState paid = sequencer.choose(pools(cheap, ManaPool.of("CR"), t.one), t.one, pick(flash)).state();
        on(resolve(paid), delver);
        assertEquals(0, pool(paid, t.one).total(), "Four mana less two");
    }

    @Test
    void jinxedRingCanBeGivenAway() {
        UUID ring = mine("Jinxed Ring"), giant = mine("Hill Giant");
        GameState done = run(act(main(), ring, "give_control", t.two.value()), pick(giant));
        assertEquals(t.two, sequencer.project(done).characteristics(ring).controllerId());
        assertEquals(19, life(done, t.one), "The giant was put into its owner's graveyard");
    }

    @Test
    void broodSliverMakesSlivers() {
        UUID brood = mine("Brood Sliver");
        GameState hit = passUntil(attackFrom(main(), brood), GameStep.POSTCOMBAT_MAIN);
        assertEquals(List.of("Sliver 1/1"), tokenNames(hit));
    }

    @Test
    void theLastEasyOnes() {
        UUID kavu = hand(t.one, "Flametongue Kavu"), giant = theirs("Hill Giant"), stone = mine("Mind Stone"), infestation = mine("Zombie Infestation"), a = hand(t.one, "Mountain"), b = hand(t.one, "Forest");
        GameState main = main();
        dead(run(cast(main, t.one, kavu, null), pick(giant)), giant);
        assertEquals(ManaPool.of("C"), pool(sequencer.activateManaAbility(empty(main, t.one), t.one, stone, sequencer.manaAbilities(main, stone).getFirst()).state(), t.one));
        GameState drawn = run(act(main, stone, "draw"));
        dead(drawn, stone);
        assertEquals(hand(main, t.one) + 1, hand(drawn, t.one));
        GameState zombie = run(act(main, infestation, "create_token"), pick(a, b));
        dead(zombie, a, b);
        assertEquals(List.of("Zombie 2/2"), tokenNames(zombie));
    }

    @Test
    void cauldronDanceBorrowsTwoCreatures() {
        UUID dance = hand(t.one, "Cauldron Dance"), dead = grave("Hill Giant"), held = hand(t.one, "Grizzly Bears");
        assertThrows(GameRuleViolation.class, () -> spell(dance, dead), "Only during combat");
        GameState combat = main();
        while (combat.step() != GameStep.BEGIN_COMBAT) combat = pass(combat);
        GameState out = run(cast(rich(combat), t.one, dance, dead), pick(held));
        on(out, dead, held);
        assertTrue(has(out, dead, "haste") && has(out, held, "haste"));
        GameState after = nextTurn(out);
        held(after, dead);
        dead(after, held);
    }

    @Test
    void gamekeeperFindsAnotherCreature() {
        UUID keeper = mine("Gamekeeper"), vindicate = hand(t.one, "Vindicate"), giant = deck("Hill Giant");
        GameState main = main();
        List<UUID> library = main.players().get(t.one).library();
        GameState done = run(cast(main, t.one, vindicate, keeper), pick(keeper));
        assertEquals(Zone.EXILE, zone(done, keeper));
        on(done, giant);
        for (UUID id : library.subList(0, library.indexOf(giant))) dead(done, id);
        GameState left = run(cast(main, t.one, vindicate, keeper));
        dead(left, keeper);
        assertEquals(Zone.LIBRARY, zone(left, giant));
    }

    // Helpers

    /** The first player has priority in their upkeep. */
    private GameState inUpkeep() {
        t.library(t.one, 6);
        t.library(t.two, 6);
        GameState next = withPool(sequencer.start(t.state(1, GameStep.UNTAP)).state());
        while (next.step() != GameStep.UPKEEP) next = pass(next);
        return rich(next);
    }

    private static String name(GameState state, UUID card) { return state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).name(); }
}
