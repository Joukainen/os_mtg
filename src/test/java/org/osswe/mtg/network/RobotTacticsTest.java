package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.game.ManaPool;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.game.StackObjectKind;
import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.network.GameView.*;
import org.osswe.mtg.network.PlayerDecision.Action;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** What every robot does in one position. Joukainen saw most of the mistakes that are ruled out here. */
class RobotTacticsTest {
    private static final UUID ME = UUID.randomUUID(), THEM = UUID.randomUUID();
    private static final String PESTILENCE = "{B}: This enchantment deals 1 damage to each creature and each player.", CANE = "{T}, Exile this artifact: Shuffle your graveyard into your library.",
            BREATH = "{R}: This creature gets +1/+0 until end of turn.", BONES = "{B}: Regenerate this creature.";

    private final List<CardView> own = new ArrayList<>(), theirs = new ArrayList<>(), hand = new ArrayList<>(), graveyard = new ArrayList<>();
    private final List<AttackView> attacks = new ArrayList<>();
    private final List<StackView> stack = new ArrayList<>();
    private int library = 40, life = 20;

    private static CardView card(String name, String type, String text, UUID owner, String power, String toughness, boolean tapped) {
        return new CardView(UUID.randomUUID(), UUID.randomUUID(), name, "{2}", type, text, Set.of(), power, toughness, Set.of(), owner, owner, tapped, 0, null, false, Map.of());
    }

    private CardView mine(String name, String type, String text, String power, String toughness) {
        CardView card = card(name, type, text, ME, power, toughness, false);
        own.add(card);
        return card;
    }

    private CardView creatureOfTheirs(String name, String power, String toughness) {
        CardView card = card(name, "Creature", "", THEM, power, toughness, false);
        theirs.add(card);
        return card;
    }

    private void lands(String name, int count) { for (int i = 0; i < count; i++) mine(name, "Basic Land — " + name, "", null, null); }

    private static LegalAction action(ActionKind kind, CardView card, String text) {
        return new LegalAction(kind, card.id(), List.of(), null, null, false, 1, null, text, 1, List.of(), 0, null);
    }

    private PlayerDecision decide(GameStep step, boolean myTurn, LegalAction action, PlayerDecision... done) {
        PlayerInfo me = new PlayerInfo(ME, "", null, null, null, Map.of(), life, 0, ManaPool.empty(), List.of(), hand.size(), library, 0, own, graveyard, List.of(), List.of(), null);
        PlayerInfo them = new PlayerInfo(THEM, "", null, null, null, Map.of(), 20, 0, ManaPool.empty(), List.of(), 3, 40, 0, theirs, List.of(), List.of(), List.of(), null);
        GameView view = new GameView(UUID.randomUUID(), 1, ME, GameView.Phase.PLAYING, 5, myTurn ? ME : THEM, step, ME, ME, null, List.of(me, them), hand, stack, attacks,
                new DecisionView("PRIORITY", List.of(action), List.of(), 0, 0), null, null, 0, null, Ruleset.SWEDISH, null, null, null, null);
        return new RobotPlayer(view, new Random(1)).decide(List.of(), List.of(done));
    }

    private boolean uses(GameStep step, boolean myTurn, CardView card, PlayerDecision... done) {
        PlayerDecision decision = decide(step, myTurn, action(ActionKind.USE_ABILITY, card, card.rulesText()), done);
        assertTrue(decision.action() == Action.PASS || decision.action() == Action.USE_ABILITY && decision.cardId().equals(card.id()));
        return decision.action() == Action.USE_ABILITY;
    }

    @Test
    void pestilenceKillsWhatTheManaIsEnoughFor() {
        CardView pestilence = mine("Pestilence", "Enchantment", PESTILENCE, null, null);
        lands("Swamp", 3);
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, pestilence), "There is nothing to kill");
        creatureOfTheirs("Tetravus", "4", "4");
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, pestilence), "Three damage is not enough");
        lands("Swamp", 1);
        assertTrue(uses(GameStep.PRECOMBAT_MAIN, true, pestilence));
        assertTrue(uses(GameStep.DECLARE_ATTACKERS, false, pestilence));
        life = 7;
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, pestilence), "It must live to see it");
    }

    @Test
    void feldonsCaneSavesAnEmptyLibrary() {
        CardView cane = mine("Feldon's Cane", "Artifact", CANE, null, null);
        for (int i = 0; i < 10; i++) graveyard.add(card("Swamp", "Basic Land — Swamp", "", ME, null, null, false));
        assertFalse(uses(GameStep.END_STEP, false, cane));
        library = 0;
        assertTrue(uses(GameStep.END_STEP, false, cane));
    }

    @Test
    void itDoesNotDrawItsLastCards() {
        CardView tome = mine("Jayemdae Tome", "Artifact", "{4}, {T}: Draw a card.", null, null);
        assertTrue(uses(GameStep.PRECOMBAT_MAIN, true, tome));
        library = 5;
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, tome));
    }

    @Test
    void jalumTomeNeedsAnotherCardInHand() {
        CardView tome = mine("Jalum Tome", "Artifact", "{2}, {T}: Draw a card, then discard a card.", null, null);
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, tome), "It would throw away the card it drew");
        hand.add(card("Swamp", "Basic Land — Swamp", "", ME, null, null, false));
        assertTrue(uses(GameStep.PRECOMBAT_MAIN, true, tome));
    }

    @Test
    void itCountsWhatUnderworldDreamsCosts() {
        CardView jalum = mine("Jalum Tome", "Artifact", "{2}, {T}: Draw a card, then discard a card.", null, null), jayemdae = mine("Jayemdae Tome", "Artifact", "{4}, {T}: Draw a card.", null, null);
        CardView wheel = card("Wheel of Fortune", "Sorcery", "Each player discards their hand, then draws seven cards.", ME, null, null, false);
        hand.add(wheel);
        theirs.add(card("Underworld Dreams", "Enchantment", "Whenever an opponent draws a card, this enchantment deals 1 damage to that player.", THEM, null, null, false));
        assertTrue(uses(GameStep.PRECOMBAT_MAIN, true, jalum), "It has life enough");
        assertEquals(Action.CAST, decide(GameStep.PRECOMBAT_MAIN, true, action(ActionKind.CAST, wheel, null)).action());
        life = 10;
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, jalum));
        assertTrue(uses(GameStep.PRECOMBAT_MAIN, true, jayemdae), "A whole card is worth one life");
        assertEquals(Action.PASS, decide(GameStep.PRECOMBAT_MAIN, true, action(ActionKind.CAST, wheel, null)).action());
        life = 6;
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, jayemdae));
        theirs.clear();
        assertTrue(uses(GameStep.PRECOMBAT_MAIN, true, jayemdae), "Only the opponent's hurts");
    }

    private boolean casts(CardView card) {
        hand.add(card);
        PlayerDecision decision = decide(GameStep.PRECOMBAT_MAIN, true, action(ActionKind.CAST, card, null));
        hand.remove(card);
        return decision.action() == Action.CAST;
    }

    @Test
    void lordOfThePitNeedsSomethingToEat() {
        CardView lord = card("Lord of the Pit", "Creature — Demon", "Flying, trample\nAt the beginning of your upkeep, sacrifice a creature other than this creature. If you can't, this creature deals 7 damage to you.", ME, "7", "7", false);
        lands("Swamp", 7);
        assertFalse(casts(lord), "It would only eat its owner");
        mine("Grizzly Bears", "Creature", "", "2", "2");
        assertFalse(casts(lord), "One bear is not enough for three turns");
        mine("Grizzly Bears", "Creature", "", "2", "2");
        assertTrue(casts(lord));
        life = 12;
        assertFalse(casts(lord), "The third turn costs seven life");
        mine("Grizzly Bears", "Creature", "", "2", "2");
        assertTrue(casts(lord));
        theirs.add(card("Icy Manipulator", "Artifact", "{1}, {T}: Tap target artifact, creature, or land.", THEM, null, null, false));
        assertFalse(casts(lord), "It would be tapped, and hungry");
    }

    @Test
    void forceOfNatureNeedsTheManaEveryTurn() {
        CardView force = card("Force of Nature", "Creature — Elemental", "Trample\nAt the beginning of your upkeep, this creature deals 8 damage to you unless you pay {G}{G}{G}{G}.", ME, "8", "8", false);
        lands("Forest", 3);
        lands("Swamp", 3);
        assertFalse(casts(force));
        lands("Forest", 1);
        assertTrue(casts(force));
        mine("Force of Nature", "Creature — Elemental", force.rulesText(), "8", "8");
        assertFalse(casts(force), "Not for two of them");
    }

    @Test
    void transmuteArtifactNeedsAnArtifact() {
        CardView transmute = card("Transmute Artifact", "Sorcery", "Sacrifice an artifact. If you do, search your library for an artifact card.", ME, null, null, false);
        hand.add(transmute);
        assertEquals(Action.PASS, decide(GameStep.PRECOMBAT_MAIN, true, action(ActionKind.CAST, transmute, null)).action());
        mine("Mox Jet", "Artifact", "{T}: Add {B}.", null, null);
        assertEquals(Action.CAST, decide(GameStep.PRECOMBAT_MAIN, true, action(ActionKind.CAST, transmute, null)).action());
    }

    @Test
    void itDoesNotCastWhatNetherVoidWouldCounter() {
        CardView giant = card("Hill Giant", "Creature — Giant", "", ME, "3", "3", false);
        hand.add(giant);
        lands("Mountain", 4);
        LegalAction cast = action(ActionKind.CAST, giant, null);
        assertEquals(Action.CAST, decide(GameStep.PRECOMBAT_MAIN, true, cast).action());
        mine("Nether Void", "World Enchantment", "Whenever a player casts a spell, counter it unless that player pays {3}.", null, null);
        assertEquals(Action.PASS, decide(GameStep.PRECOMBAT_MAIN, true, cast).action(), "It costs two, and three more");
        lands("Mountain", 1);
        assertEquals(Action.CAST, decide(GameStep.PRECOMBAT_MAIN, true, cast).action());
        mine("Presence of the Master", "Enchantment", "Whenever a player casts an enchantment spell, counter it.", null, null);
        assertEquals(Action.CAST, decide(GameStep.PRECOMBAT_MAIN, true, cast).action());
        CardView moon = card("Blood Moon", "Enchantment", "Nonbasic lands are Mountains.", ME, null, null, false);
        hand.add(moon);
        lands("Mountain", 5);
        assertEquals(Action.PASS, decide(GameStep.PRECOMBAT_MAIN, true, action(ActionKind.CAST, moon, null)).action());
    }

    /** Whether it pays four to untap Mana Vault in its upkeep. */
    private boolean untapsTheVault() { return !paysForTheVaultWith().isEmpty(); }

    private List<UUID> paysForTheVaultWith() {
        List<UUID> sources = own.stream().filter(card -> !card.tapped()).map(CardView::id).toList();
        PlayerInfo me = new PlayerInfo(ME, "", null, null, null, Map.of(), life, 0, ManaPool.empty(), List.of(), hand.size(), library, 0, own, graveyard, List.of(), List.of(), null);
        PlayerInfo them = new PlayerInfo(THEM, "", null, null, null, Map.of(), 20, 0, ManaPool.empty(), List.of(), 3, 40, 0, theirs, List.of(), List.of(), List.of(), null);
        DecisionView asked = new DecisionView("PAY_COST", List.of(), sources, List.of(), 0, 1, Map.of(), List.of(), Map.of(), "You may pay {4}. If you do, untap Mana Vault.", List.of(), Map.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null);
        GameView view = new GameView(UUID.randomUUID(), 1, ME, GameView.Phase.PLAYING, 5, ME, GameStep.UPKEEP, ME, ME, null, List.of(me, them), hand, stack, attacks, asked, null, null, 0, null, Ruleset.SWEDISH, null, null, null, null);
        return new RobotPlayer(view, new Random(1)).decide(List.of(), List.of()).cards();
    }

    /** That would only move the damage from one to the other, and cost a land. */
    @Test
    void itDoesNotTapOneManaVaultToUntapAnother() {
        String text = "{T}: Add {C}{C}{C}. At the beginning of your draw step, if this artifact is tapped, it deals 1 damage to you.";
        own.add(card("Mana Vault", "Artifact", text, ME, null, null, true));
        CardView untapped = card("Mana Vault", "Artifact", text, ME, null, null, false);
        own.add(untapped);
        lands("Swamp", 3);
        assertFalse(untapsTheVault(), "Three lands are not enough");
        lands("Swamp", 1);
        List<UUID> paid = paysForTheVaultWith();
        assertEquals(1, paid.size());
        assertFalse(paid.contains(untapped.id()));
    }

    @Test
    void itDoesNotSaveManaForWhatNetherVoidWouldCounter() {
        own.add(card("Mana Vault", "Artifact", "{T}: Add {C}{C}{C}. At the beginning of your draw step, if this artifact is tapped, it deals 1 damage to you.", ME, null, null, true));
        lands("Swamp", 4);
        hand.add(new CardView(UUID.randomUUID(), UUID.randomUUID(), "Sengir Vampire", "{3}{B}", "Creature — Vampire", "", Set.of("B"), "4", "4", Set.of(), ME, ME, false, 0, null, false, Map.of()));
        life = 19;
        assertFalse(untapsTheVault(), "The four lands can cast the Vampire");
        mine("Nether Void", "World Enchantment", "Whenever a player casts a spell, counter it unless that player pays {3}.", null, null);
        assertTrue(untapsTheVault());
        own.removeLast();
        life = 15;
        assertTrue(untapsTheVault());
    }

    @Test
    void whatCostsNothingIsNotDoneAgainAndAgain() {
        CardView eater = mine("Eater of the Dead", "Creature — Horror", "{0}: If this creature is tapped, exile target creature card from a graveyard and untap this creature.", "3", "4");
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, eater), "It is not tapped");
        CardView mask = mine("Illusionary Mask", "Artifact", "{X}: You may choose a creature card in your hand whose mana cost could be paid by some amount of the mana you spent on {X}.", null, null);
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, mask));
    }

    @Test
    void aDragonBreathesFireWhenNobodyBlocksIt() {
        CardView dragon = mine("Shivan Dragon", "Creature — Dragon", BREATH, "5", "5");
        lands("Mountain", 2);
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, dragon), "Not before the attack");
        attacks.add(new AttackView(dragon.id(), false, List.of(), List.of()));
        assertTrue(uses(GameStep.DECLARE_BLOCKERS, true, dragon));
        CardView wall = creatureOfTheirs("Wall of Stone", "0", "8");
        attacks.set(0, new AttackView(dragon.id(), true, List.of(wall.id()), List.of()));
        assertFalse(uses(GameStep.DECLARE_BLOCKERS, true, dragon), "Two more are not enough");
        lands("Mountain", 1);
        assertTrue(uses(GameStep.DECLARE_BLOCKERS, true, dragon));
    }

    @Test
    void aDragonWhelpIsNotLostForItsBreath() {
        CardView whelp = mine("Dragon Whelp", "Creature — Dragon", "{R}: This creature gets +1/+0 until end of turn. If this ability has been activated four or more times this turn, sacrifice this creature.", "2", "3");
        lands("Mountain", 6);
        attacks.add(new AttackView(whelp.id(), false, List.of(), List.of()));
        PlayerDecision breath = decide(GameStep.DECLARE_BLOCKERS, true, action(ActionKind.USE_ABILITY, whelp, whelp.rulesText()));
        assertEquals(Action.USE_ABILITY, breath.action());
        assertTrue(uses(GameStep.DECLARE_BLOCKERS, true, whelp, breath, breath));
        assertFalse(uses(GameStep.DECLARE_BLOCKERS, true, whelp, breath, breath, breath));
    }

    @Test
    void aSkeletonComesBackOnceInAFightItWouldLose() {
        CardView skeleton = mine("Drudge Skeletons", "Creature — Skeleton", BONES, "1", "1"), giant = creatureOfTheirs("Hill Giant", "3", "3");
        lands("Swamp", 2);
        assertFalse(uses(GameStep.PRECOMBAT_MAIN, true, skeleton));
        attacks.add(new AttackView(giant.id(), true, List.of(skeleton.id()), List.of()));
        PlayerDecision first = decide(GameStep.DECLARE_BLOCKERS, false, action(ActionKind.USE_ABILITY, skeleton, BONES));
        assertEquals(Action.USE_ABILITY, first.action());
        assertFalse(uses(GameStep.DECLARE_BLOCKERS, false, skeleton, first));
    }

    /** With Stifle, it would only save the creature of the opponent. */
    @Test
    void itLetsTheOpponentLoseTheirOwnDreadnought() {
        CardView stifle = card("Stifle", "Instant", "Counter target activated or triggered ability. (Mana abilities can't be targeted.)", ME, null, null, false);
        hand.add(stifle);
        lands("Island", 1);
        assertEquals(Action.CAST, answerTo(stifle, card("Goblin Ringleader", "Creature — Goblin", "When this creature enters, reveal the top four cards of your library.", THEM, "2", "2", false)).action());
        assertEquals(Action.PASS, answerTo(stifle, card("Phyrexian Dreadnought", "Artifact Creature — Dreadnought",
                "Trample\nWhen this creature enters, sacrifice it unless you sacrifice any number of creatures with total power 12 or greater.", THEM, "12", "12", false)).action());
    }

    private PlayerDecision answerTo(CardView answer, CardView source) {
        StackView trigger = new StackView(UUID.randomUUID(), StackObjectKind.TRIGGERED_ABILITY, THEM, source, List.of(), 0);
        stack.clear();
        stack.add(trigger);
        return decide(GameStep.PRECOMBAT_MAIN, false, new LegalAction(ActionKind.CAST, answer.id(), List.of(trigger.id()), null, null, false, 1, null, null, 1, List.of(), 0, null));
    }
}
