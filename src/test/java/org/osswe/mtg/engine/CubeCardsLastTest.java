package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The last cards of the first cube: enchantments that come back, targets of several kinds, and cards that do something when they are discarded. */
class CubeCardsLastTest extends CubeCardsHelp {
    private CardInstance card(GameState state, UUID id) { return state.cardInstances().get(id); }

    // Enchantments that enter without being cast

    @Test
    void replenishReturnsEveryEnchantmentAndLeavesAnAuraWithoutAHost() {
        UUID replenish = hand(t.one, "Replenish"), moon = grave("Bad Moon"), rancor = grave("Rancor"), bears = grave("Grizzly Bears"), theirMoon = add(t.two, Zone.GRAVEYARD, "Bad Moon");
        GameState alone = run(spell(replenish, null));
        on(alone, moon);
        dead(alone, rancor, bears, theirMoon);
        UUID giant = theirs("Hill Giant"), lions = mine("Savannah Lions");
        GameState asked = resolveTop(spell(replenish, null));
        assertEquals(Set.of(giant, lions), Set.copyOf(sequencer.pendingChoice(asked).orElseThrow().options()));
        GameState done = run(choose(asked, lions));
        on(done, moon, rancor);
        assertSize(done, lions, 4, 1);
        assertSize(done, giant, 3, 3);
    }

    @Test
    void anAuraDoesNotSeeWhatEntersTogetherWithIt() {
        // An enchantment that is a creature only because of another one is not there yet either.
        UUID replenish = hand(t.one, "Replenish"), growth = grave("Wild Growth");
        dead(run(spell(replenish, null)), growth);
        UUID forest = mine("Forest");
        GameState done = run(spell(replenish, null), pick(forest));
        assertEquals(forest, card(done, growth).attachedTo().instanceId());
    }

    @Test
    void cleansingMeditationReturnsYoursWithThreshold() {
        UUID meditation = hand(t.one, "Cleansing Meditation"), moon = mine("Bad Moon"), crusade = theirs("Crusade"), old = grave("Bad Moon");
        dead(run(spell(meditation, null)), moon, crusade, old);
        graveyard(6);
        GameState threshold = run(spell(meditation, null));
        on(threshold, moon);
        dead(threshold, crusade, old);
    }

    @Test
    void academyRectorFindsAnEnchantmentIfItIsExiled() {
        UUID rector = mine("Academy Rector"), bolt = hand(t.one, "Lightning Bolt"), moon = deck("Bad Moon"), bears = deck("Grizzly Bears");
        GameState asked = resolveTop(resolveTop(spell(bolt, rector)));
        UUID yes = sequencer.pendingChoice(asked).orElseThrow().options().getFirst();
        GameState found = run(asked, pick(yes), pick(moon));
        on(found, moon);
        assertEquals(Zone.EXILE, zone(found, rector));
        GameState refused = run(asked);
        dead(refused, rector);
        assertEquals(Zone.LIBRARY, zone(refused, moon));
        assertEquals(Zone.LIBRARY, zone(found, bears));
    }

    @Test
    void iridescentDrakeWearsAnAura() {
        UUID drake = hand(t.one, "Iridescent Drake"), rancor = add(t.two, Zone.GRAVEYARD, "Rancor"), growth = grave("Wild Growth");
        GameState cast = resolveTop(spell(drake, null));
        GameState worn = run(cast, pick(rancor));
        assertSize(worn, drake, 4, 2);
        assertEquals(t.one, card(worn, rancor).controllerId());
        dead(run(cast, pick(growth)), growth);
    }

    // Enchantments that raise the dead

    @Test
    void danceOfTheDeadRaisesATappedCreature() {
        UUID dance = hand(t.one, "Dance of the Dead"), giant = add(t.two, Zone.GRAVEYARD, "Hill Giant"), blow = hand(t.one, "Disenchant");
        GameState raised = run(spell(dance, giant));
        on(raised, giant, dance);
        assertSize(raised, giant, 4, 4);
        assertTrue(card(raised, giant).tapped());
        assertEquals(t.one, card(raised, giant).controllerId());
        GameState gone = run(cast(raised, t.one, blow, dance));
        dead(gone, dance, giant);
        assertEquals(t.two, card(gone, giant).ownerId());
    }

    @Test
    void necromancyStaysWhenItIsCastAsASorcery() {
        UUID necromancy = hand(t.one, "Necromancy"), giant = add(t.two, Zone.GRAVEYARD, "Hill Giant"), blow = hand(t.one, "Disenchant");
        t.library(t.one, 5);
        t.library(t.two, 5);
        GameState raised = run(spell(necromancy, null), pick(giant));
        on(raised, giant, necromancy);
        assertTrue(sequencer.project(raised).characteristics(necromancy).subtypes().contains("Aura"));
        on(nextTurn(raised), giant, necromancy);
        dead(run(cast(raised, t.one, blow, necromancy)), giant, necromancy);
    }

    @Test
    void necromancyIsSacrificedInTheCleanupStepWhenItIsCastAsAnInstant() {
        UUID necromancy = hand(t.two, "Necromancy"), giant = grave("Hill Giant");
        t.library(t.one, 5);
        t.library(t.two, 5);
        GameState raised = run(cast(pass(main()), t.two, necromancy, null), pick(giant));
        on(raised, giant, necromancy);
        assertEquals(t.two, card(raised, giant).controllerId());
        on(passUntil(raised, GameStep.END_STEP), giant, necromancy);
        GameState next = nextTurn(raised);
        dead(next, giant, necromancy);
        assertEquals(t.two, next.activePlayerId());
    }

    @Test
    void diabolicServitudeComesBackWhenItsCreatureDies() {
        UUID servitude = hand(t.one, "Diabolic Servitude"), giant = grave("Hill Giant"), bolt = hand(t.one, "Lightning Bolt"), blow = hand(t.one, "Disenchant");
        GameState raised = run(spell(servitude, null), pick(giant));
        on(raised, giant, servitude);
        GameState killed = run(cast(raised, t.one, bolt, giant));
        assertEquals(Zone.EXILE, zone(killed, giant));
        held(killed, servitude);
        GameState broken = run(cast(raised, t.one, blow, servitude));
        assertEquals(Zone.EXILE, zone(broken, giant));
        dead(broken, servitude);
    }

    // Creatures and artifacts

    @Test
    void defiantVanguardTakesItsAttackerAlong() {
        UUID vanguard = theirs("Defiant Vanguard"), wurm = mine("Craw Wurm"), other = mine("Hill Giant");
        GameState blocked = blocks(attack(wurm, other), Map.of(vanguard, wurm));
        GameState after = passUntil(run(blocked), GameStep.POSTCOMBAT_MAIN);
        dead(after, vanguard, wurm);
        on(after, other);
    }

    @Test
    void defiantVanguardFindsARebel() {
        UUID vanguard = mine("Defiant Vanguard"), sivvi = deck("Lin Sivvi, Defiant Hero"), bears = deck("Grizzly Bears");
        GameState asked = resolveTop(act(main(), vanguard, "choose_library"));
        assertEquals(List.of(sivvi), sequencer.pendingChoice(asked).orElseThrow().options());
        on(run(asked, pick(sivvi)), sivvi);
        assertEquals(Zone.LIBRARY, zone(run(asked), bears));
    }

    @Test
    void phyrexianProcessorMakesMinionsOfTheLifeThatWasPaid() {
        UUID processor = hand(t.one, "Phyrexian Processor");
        GameState asked = resolveTop(spell(processor, null));
        var choice = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(21, choice.options().size(), "From nothing to all of it");
        GameState paid = run(choose(asked, choice.options().get(7)));
        assertEquals(13, life(paid, t.one));
        GameState one = run(act(paid, processor, "minion"));
        assertEquals(List.of("Phyrexian Minion 7/7"), tokenNames(one));
        assertEquals(List.of("Phyrexian Minion 7/7"), tokenNames(nextTurn(library(one))));
    }

    private GameState library(GameState state) {
        GameState next = state;
        for (PlayerId player : List.of(t.one, t.two)) for (UUID card : List.copyOf(next.players().get(player).graveyard())) next = Zones.toLibrary(next, card, true);
        return next;
    }

    @Test
    void unquestionedAuthorityProtectsFromCreatures() {
        UUID authority = hand(t.one, "Unquestioned Authority"), bears = mine("Grizzly Bears"), giant = theirs("Hill Giant"), tim = theirs("Prodigal Sorcerer"), bolt = hand(t.two, "Lightning Bolt");
        GameState main = main(), worn = run(cast(main, t.one, authority, bears));
        assertEquals(hand(main, t.one), hand(worn, t.one), "One card less and one more");
        assertThrows(GameRuleViolation.class, () -> use(pass(worn), t.two, tim, bears));
        dead(run(cast(pass(worn), t.two, bolt, bears)), bears);
        GameState attacking = attackFrom(worn, bears);
        assertTrue(sequencer.pendingChoice(attacking).isEmpty(), "Nobody can block");
        on(attacking, giant);
    }

    @Test
    void pulsemageAdvocateNeedsThreeCardsOfAnOpponent() {
        UUID advocate = mine("Pulsemage Advocate"), giant = grave("Hill Giant"), one = add(t.two, Zone.GRAVEYARD, "Terror"), two = add(t.two, Zone.GRAVEYARD, "Mox Pearl");
        assertFalse(can(main(), advocate, "advocate"));
        UUID three = add(t.two, Zone.GRAVEYARD, "Craw Wurm"), four = add(t.two, Zone.GRAVEYARD, "Forest");
        GameState main = main();
        assertTrue(can(main, advocate, "advocate"));
        GameState done = run(act(main, advocate, "advocate", one, giant, two, three));
        held(done, one, two, three);
        on(done, giant);
        dead(done, four);
        assertThrows(GameRuleViolation.class, () -> act(main, advocate, "advocate", one, two, three, four));
    }

    @Test
    void decimateNeedsOneOfEach() {
        UUID decimate = hand(t.one, "Decimate"), giant = theirs("Hill Giant"), moon = theirs("Bad Moon"), orb = theirs("Winter Orb");
        assertThrows(GameRuleViolation.class, () -> decimate(main(), decimate, giant, moon, orb));
        UUID land = theirs("Mountain"), other = theirs("Forest");
        GameState main = main();
        GameState done = run(decimate(main, decimate, giant, moon, orb, land));
        dead(done, giant, moon, orb, land);
        on(done, other);
        assertThrows(GameRuleViolation.class, () -> decimate(main, decimate, giant, moon, orb));
        assertThrows(GameRuleViolation.class, () -> decimate(main, decimate, giant, moon, land, other));
        // The same artifact creature is a legal choice for both words.
        UUID thopter = theirs("Ornithopter");
        dead(run(decimate(main(), decimate, thopter, moon, land)), thopter, moon, land);
        var action = new LegalChoices(sequencer).actions(main(), t.one).stream().filter(one -> one.cardId().equals(decimate)).findFirst().orElseThrow();
        assertEquals(List.of(3, 4), List.of(action.minimumTargets(), action.maximumTargets()));
    }

    private GameState decimate(GameState state, UUID decimate, UUID... targets) { return sequencer.castSpell(state, t.one, decimate, null, List.of(targets), 0, List.of()).state(); }

    @Test
    void krosanRestorerUntapsMoreWithThreshold() {
        UUID restorer = mine("Krosan Restorer"), one = mine("Forest"), two = mine("Mountain"), three = mine("Swamp");
        GameState main = main();
        for (UUID land : List.of(one, two, three)) main = Zones.withCard(main, card(main, land).withTapped(true));
        assertFalse(can(main, restorer, "threshold"));
        GameState single = run(act(main, restorer, "tap::untap", two));
        assertEquals(List.of(true, false, true), List.of(card(single, one).tapped(), card(single, two).tapped(), card(single, three).tapped()));
        graveyard(7);
        GameState full = main();
        for (UUID land : List.of(one, two, three)) full = Zones.withCard(full, card(full, land).withTapped(true));
        assertTrue(can(full, restorer, "threshold"));
        GameState all = run(act(full, restorer, "threshold", one, two, three));
        for (UUID land : List.of(one, two, three)) assertFalse(card(all, land).tapped());
        run(act(full, restorer, "threshold"));
    }

    @Test
    void celestialGatekeeperBringsBackUpToTwo() {
        UUID gatekeeper = mine("Celestial Gatekeeper"), bolt = hand(t.one, "Lightning Bolt"), first = grave("Mother of Runes"), second = grave("Academy Rector"), third = grave("Celestial Gatekeeper"), giant = grave("Hill Giant");
        GameState asked = resolveTop(spell(bolt, gatekeeper));
        var choice = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(List.of(0, 2), List.of(choice.minimum(), choice.maximum()));
        assertFalse(choice.options().contains(giant));
        assertTrue(choice.options().containsAll(List.of(first, second, third, gatekeeper)));
        GameState two = run(choose(asked, second, third));
        on(two, second, third);
        dead(two, first);
        assertEquals(Zone.EXILE, zone(two, gatekeeper));
        GameState itself = run(choose(asked, gatekeeper, first));
        on(itself, first);
        assertEquals(Zone.EXILE, zone(itself, gatekeeper), "It is exiled first, and is then another object");
        assertEquals(Zone.EXILE, zone(run(answerWith(asked, List.of())), gatekeeper));
    }

    @Test
    void cephalidIllusionistMillsWhenItIsATarget() {
        UUID illusionist = mine("Cephalid Illusionist"), giant = mine("Hill Giant"), blocker = theirs("Craw Wurm"), growth = hand(t.one, "Giant Growth");
        for (int i = 0; i < 8; i++) deck("Forest");
        GameState main = main();
        GameState aimed = cast(main, t.one, growth, illusionist);
        assertEquals(2, aimed.stack().size());
        GameState milled = run(aimed);
        assertEquals(3 + 1, milled.players().get(t.one).graveyard().size());
        GameState own = run(act(main, illusionist, "no_combat_damage", illusionist));
        assertEquals(3, own.players().get(t.one).graveyard().size());
        GameState shielded = run(act(main, illusionist, "no_combat_damage", giant));
        assertEquals(0, shielded.players().get(t.one).graveyard().size());
        GameState fought = passUntil(blocks(attackFrom(shielded, giant), Map.of(blocker, giant)), GameStep.POSTCOMBAT_MAIN);
        on(fought, giant, blocker);
        assertEquals(0, card(fought, blocker).markedDamage());
    }

    // Cycling

    @Test
    void astralSlideTakesACreatureAwayUntilTheEndStep() {
        UUID slide = mine("Astral Slide"), giant = theirs("Hill Giant"), cloud = hand(t.one, "Cloud of Faeries"), theirCloud = hand(t.two, "Cloud of Faeries");
        t.library(t.one, 5);
        t.library(t.two, 5);
        GameState asked = resolveTop(act(main(), cloud, "cycling"));
        UUID yes = sequencer.pendingChoice(asked).orElseThrow().options().getFirst();
        GameState away = run(asked, pick(yes));
        assertEquals(Zone.EXILE, zone(away, giant));
        GameState back = run(passUntil(away, GameStep.END_STEP));
        on(back, giant, slide);
        assertEquals(t.two, card(back, giant).controllerId());
        GameState theirs = resolveTop(act(pass(main()), theirCloud, "cycling"));
        assertEquals(t.one, sequencer.pendingChoice(theirs).orElseThrow().playerId(), "Whoever cycles, the one with the Slide decides");
        on(run(asked), giant);
    }

    @Test
    void decreeOfJusticeMakesAngelsOrSoldiers() {
        UUID decree = hand(t.one, "Decree of Justice");
        deck("Forest");
        GameState main = main();
        assertEquals(List.of("Angel 4/4", "Angel 4/4"), tokenNames(run(castX(main, t.one, decree, null, 2))));
        GameState cycled = resolveTop(act(main, decree, "cycling"));
        var choice = sequencer.pendingChoice(cycled).orElseThrow();
        assertEquals(t.one, choice.playerId());
        GameState asked = choose(cycled, choice.options().get(3));
        UUID yes = sequencer.pendingChoice(asked).orElseThrow().options().getFirst();
        assertEquals(List.of("Soldier 1/1", "Soldier 1/1", "Soldier 1/1"), tokenNames(run(asked, pick(yes))));
        assertEquals(List.of(), tokenNames(run(choose(cycled, choice.options().getFirst()))));
    }

    @Test
    void teferisResponseSavesALand() {
        UUID rain = hand(t.one, "Stone Rain"), response = hand(t.two, "Teferi's Response"), land = theirs("Mountain"), mine = mine("Mountain"), mineToo = mine("Strip Mine");
        t.library(t.two, 5);
        GameState cast = pass(spell(rain, land));
        GameState saved = run(cast(cast, t.two, response, cast.stack().getLast().objectId()));
        on(saved, land);
        dead(saved, rain, response);
        assertEquals(2, hand(saved, t.two));
        GameState wrong = pass(spell(rain, mine));
        assertThrows(GameRuleViolation.class, () -> cast(wrong, t.two, response, wrong.stack().getLast().objectId()));
        UUID disk = mine("Icy Manipulator");
        GameState tapping = pass(use(main(), t.one, disk, land));
        GameState destroyed = run(cast(tapping, t.two, response, tapping.stack().getLast().objectId()));
        dead(destroyed, disk);
        assertFalse(card(destroyed, land).tapped());
        on(destroyed, mineToo);
    }
}
