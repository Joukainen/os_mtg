package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.game.ManaPool;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.DecisionView;
import org.osswe.mtg.network.GameView.PlayerInfo;
import org.osswe.mtg.network.Lesson.Act;
import org.osswe.mtg.network.Lesson.Compare;
import org.osswe.mtg.network.Lesson.Condition;
import org.osswe.mtg.network.Lesson.Deed;
import org.osswe.mtg.network.Lesson.Verdict;
import org.osswe.mtg.network.Lesson.What;
import org.osswe.mtg.network.PlayerDecision.Action;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** What a robot does in one position, before and after it has been taught something. */
class TaughtAdviceTest {
    private static final UUID ME = UUID.randomUUID(), THEM = UUID.randomUUID();
    private static final String TAP = "{1}, {T}: Tap target artifact.";

    private final CardView barrier = card("Relic Barrier", "Artifact", TAP, ME, null), orb = card("Winter Orb", "Artifact", "", ME, null), mox = card("Mox Jet", "Artifact", "{T}: Add {B}.", THEM, null);
    private final CardView bear = card("Grizzly Bears", "Creature — Bear", "", ME, "2"), wall = card("Hill Giant", "Creature — Giant", "", THEM, "3");
    private final CardView tutor = card("Sinkhole", "Sorcery", "", ME, null), lotus = card("Black Lotus", "Artifact", "", ME, null);

    private static CardView card(String name, String type, String text, UUID owner, String size) {
        return new CardView(UUID.randomUUID(), UUID.randomUUID(), name, "{2}", type, text, Set.of(), size, size, Set.of(), owner, owner, false, 0, null, false, Map.of());
    }

    private static CardView tapped(CardView card) {
        return new CardView(card.id(), card.oracleId(), card.name(), card.manaCost(), card.typeLine(), card.rulesText(), card.colors(), card.power(), card.toughness(), card.abilities(), card.ownerId(),
                card.controllerId(), true, 0, null, false, Map.of());
    }

    private static PlayerInfo player(UUID id, List<CardView> battlefield) {
        return new PlayerInfo(id, "", null, null, null, Map.of(), 20, 0, ManaPool.empty(), List.of(), 3, 40, 0, battlefield, List.of(), List.of(), List.of(), null);
    }

    private static GameView view(GameStep step, boolean mine, List<CardView> own, List<CardView> theirs, List<CardView> hand, DecisionView asked) {
        return new GameView(UUID.randomUUID(), 1, ME, GameView.Phase.PLAYING, 5, mine ? ME : THEM, step, ME, ME, null, List.of(player(ME, own), player(THEM, theirs)), hand, List.of(), List.of(), asked,
                null, null, 0, null, Ruleset.SWEDISH, null, null, null, null);
    }

    private static Lesson lesson(Verdict verdict, Deed deed, Condition... when) { return new Lesson(UUID.randomUUID(), true, verdict, deed, List.of(when)); }

    private static PlayerDecision decide(GameView view, Lesson... lessons) {
        return new RobotPlayer(view, new Random(1), new TaughtAdvice(DeckAdvice.NONE, () -> List.of(lessons), java.util.Set::of)).decide(List.of(), List.of());
    }

    private GameView withBarrier(GameStep step, boolean mine, CardView orb) {
        LegalAction tap = new LegalAction(ActionKind.USE_ABILITY, barrier.id(), List.of(orb.id(), mox.id()), null, null, false, 1, null, null, 1, List.of(), 0, null);
        return view(step, mine, List.of(barrier, orb), List.of(mox), List.of(), new DecisionView("PRIORITY", List.of(tap), List.of(), 0, 0));
    }

    private static Deed tap(String target, Boolean theirs) { return new Deed(Act.USE, "Relic Barrier", null, null, target, theirs, null); }

    @Test
    void itDoesWhatItWasTaughtWhenTheConditionsHold() {
        Lesson open = lesson(Verdict.DO, tap("Winter Orb", false), new Condition(What.THEIR_TURN), new Condition(What.STEP, "END_STEP"));
        PlayerDecision done = decide(withBarrier(GameStep.END_STEP, false, orb), open);
        assertEquals(List.of(Action.USE_ABILITY, barrier.id(), orb.id()), List.of(done.action(), done.cardId(), done.targetId()));
        assertEquals(Action.PASS, decide(withBarrier(GameStep.UPKEEP, false, orb), open).action());
        assertEquals(Action.PASS, decide(withBarrier(GameStep.END_STEP, true, orb), open).action());
        assertEquals(Action.PASS, decide(withBarrier(GameStep.END_STEP, false, orb), open.turned(false)).action());
        assertEquals(Action.PASS, decide(withBarrier(GameStep.END_STEP, false, tapped(orb)), open).action(), "It is tapped already");
    }

    @Test
    void aTargetCanBeForbiddenWithoutForbiddingTheOthers() {
        GameView view = withBarrier(GameStep.PRECOMBAT_MAIN, true, orb);
        assertEquals(mox.id(), decide(view).targetId());
        assertEquals(Action.PASS, decide(view, lesson(Verdict.DONT, tap("Mox Jet", true))).action());
        assertEquals(mox.id(), decide(view, lesson(Verdict.DONT, tap("Winter Orb", false))).targetId());
        assertEquals(Action.PASS, decide(view, lesson(Verdict.DONT, tap(null, null))).action());
        // Not to do it is stronger than to do it.
        assertEquals(Action.PASS, decide(view, lesson(Verdict.DO, tap("Mox Jet", true)), lesson(Verdict.DONT, tap(null, null))).action());
    }

    @Test
    void numbersAndCardsAreConditions() {
        GameView view = withBarrier(GameStep.PRECOMBAT_MAIN, true, orb);
        RobotPlayer robot = new RobotPlayer(view, new Random(1));
        assertTrue(new Condition(What.LIFE, null, Compare.AT_LEAST, 20).holds(robot) && new Condition(What.LIFE, null, Compare.AT_MOST, 20).holds(robot));
        assertFalse(new Condition(What.THEIR_LIFE, null, Compare.AT_MOST, 19).holds(robot) || new Condition(What.LANDS, null, Compare.AT_LEAST, 1).holds(robot));
        assertTrue(new Condition(What.OUT, "Winter Orb").holds(robot) && new Condition(What.THEY_LACK, "Winter Orb").holds(robot) && new Condition(What.THEY_HAVE, "Mox Jet").holds(robot));
        assertFalse(new Condition(What.NOT_OUT, "Winter Orb").holds(robot) || new Condition(What.IN_HAND, "Winter Orb").holds(robot));
    }

    @Test
    void itLearnsToAttackAndToStayAtHome() {
        DecisionView attack = new DecisionView("DECLARE_ATTACKERS", List.of(), List.of(bear.id()), 0, 1);
        GameView open = view(GameStep.DECLARE_ATTACKERS, true, List.of(bear), List.of(), List.of(), attack), guarded = view(GameStep.DECLARE_ATTACKERS, true, List.of(bear), List.of(wall), List.of(), attack);
        Deed bears = new Deed(Act.ATTACK, "Grizzly Bears");
        assertEquals(List.of(bear.id()), decide(open).cards());
        assertEquals(List.of(), decide(open, lesson(Verdict.DONT, bears)).cards());
        assertEquals(List.of(), decide(guarded).cards());
        assertEquals(List.of(bear.id()), decide(guarded, lesson(Verdict.DO, bears)).cards());
    }

    private static PlayerDecision decide(GameView view, Habit habit, Habit.Way way) {
        return new RobotPlayer(view, new Random(1), new TaughtAdvice(DeckAdvice.NONE, List::of, java.util.Set::of, () -> Map.of(habit, way))).decide(List.of(), List.of());
    }

    @Test
    void itsOwnerDecidesHowItFights() {
        CardView giant = card("Hurloon Minotaur", "Creature — Minotaur", "", ME, "3");
        DecisionView attack = new DecisionView("DECLARE_ATTACKERS", List.of(), List.of(giant.id()), 0, 1);
        CardView small = card("Grizzly Bears", "Creature — Bear", "", THEM, "3");
        GameView even = view(GameStep.DECLARE_ATTACKERS, true, List.of(giant), List.of(small), List.of(), attack);
        assertEquals(List.of(), decide(even, Habit.ATTACKS, Habit.Way.LESS).cards());
        assertEquals(List.of(giant.id()), decide(even, Habit.ATTACKS, Habit.Way.MORE).cards());
    }

    @Test
    void itsOwnerDecidesWhereTheDamageGoes() {
        CardView bolt = card("Lightning Bolt", "Instant", "Lightning Bolt deals 3 damage to any target.", ME, null), angel = card("Serra Angel", "Creature — Angel", "", THEM, "3");
        LegalAction cast = new LegalAction(ActionKind.CAST, bolt.id(), List.of(THEM, angel.id()), null, null, false, 1, null, null, 1, List.of(), 0, null);
        LegalAction alone = new LegalAction(ActionKind.CAST, bolt.id(), List.of(THEM), null, null, false, 1, null, null, 1, List.of(), 0, null);
        GameView both = view(GameStep.PRECOMBAT_MAIN, true, List.of(), List.of(angel), List.of(bolt), new DecisionView("PRIORITY", List.of(cast), List.of(), 0, 0));
        GameView empty = view(GameStep.PRECOMBAT_MAIN, true, List.of(), List.of(), List.of(bolt), new DecisionView("PRIORITY", List.of(alone), List.of(), 0, 0));
        assertEquals(THEM, decide(both, Habit.DAMAGE, Habit.Way.MORE).targetId());
        assertEquals(angel.id(), decide(both, Habit.DAMAGE, Habit.Way.LESS).targetId());
        assertEquals(THEM, decide(empty).targetId());
        assertEquals(Action.PASS, decide(empty, Habit.DAMAGE, Habit.Way.LESS).action(), "It saves it");
    }

    @Test
    void itsOwnerDecidesHowItBegins() {
        GameView dice = view(null, true, List.of(), List.of(), List.of(), new DecisionView("PLAY_OR_DRAW", List.of(), List.of(), 0, 0));
        assertEquals(Action.PLAY_FIRST, decide(dice).action());
        assertEquals(Action.DRAW_FIRST, decide(dice, Habit.START, Habit.Way.MORE).action());
        List<CardView> five = java.util.stream.Stream.concat(java.util.stream.Stream.generate(() -> card("Swamp", "Basic Land — Swamp", "", ME, null)).limit(5), java.util.stream.Stream.of(tutor, lotus)).toList();
        GameView hand = view(null, true, List.of(), List.of(), five, new DecisionView("KEEP_OR_MULLIGAN", List.of(), List.of(), 0, 0));
        assertEquals(Action.KEEP, decide(hand).action());
        assertEquals(Action.MULLIGAN, decide(hand, Habit.HANDS, Habit.Way.MORE).action());
    }

    @Test
    void itsOwnerDecidesWhatToCounter() {
        CardView counterspell = card("Counterspell", "Instant", "Counter target spell.", ME, null), small = card("Sol Ring", "Artifact", "", THEM, null);
        GameView.StackView waiting = new GameView.StackView(UUID.randomUUID(), org.osswe.mtg.game.StackObjectKind.SPELL, THEM, small, List.of(), 0);
        LegalAction cast = new LegalAction(ActionKind.CAST, counterspell.id(), List.of(waiting.id()), null, null, false, 1, null, null, 1, List.of(), 0, null);
        GameView view = new GameView(UUID.randomUUID(), 1, ME, GameView.Phase.PLAYING, 5, THEM, GameStep.PRECOMBAT_MAIN, ME, ME, null, List.of(player(ME, List.of()), player(THEM, List.of())), List.of(counterspell), List.of(waiting), List.of(),
                new DecisionView("PRIORITY", List.of(cast), List.of(), 0, 0), null, null, 0, null, Ruleset.SWEDISH, null, null, null, null);
        assertEquals(Action.CAST, decide(view).action());
        assertEquals(Action.PASS, decide(view, Habit.COUNTERS, Habit.Way.LESS).action());
    }

    @Test
    void itLearnsWhichCardToTakeForEachKindOfQuestion() {
        GameView search = view(GameStep.PRECOMBAT_MAIN, true, List.of(), List.of(), List.of(tutor, lotus), new DecisionView("SEARCH_LIBRARY", List.of(), List.of(tutor.id(), lotus.id()), 1, 1));
        UUID usual = decide(search).cards().getFirst();
        CardView other = usual.equals(tutor.id()) ? lotus : tutor;
        CardView first = usual.equals(tutor.id()) ? tutor : lotus;
        assertEquals(List.of(other.id()), decide(search, lesson(Verdict.DO, take(other, "SEARCH_LIBRARY"))).cards());
        assertEquals(List.of(other.id()), decide(search, lesson(Verdict.DONT, take(first, "SEARCH_LIBRARY"))).cards());
        assertEquals(List.of(usual), decide(search, lesson(Verdict.DO, take(other, "DISCARD_CARDS"))).cards(), "That was about something else");
    }

    private static Deed take(CardView card, String asked) { return new Deed(Act.TAKE, card.name(), null, null, null, null, asked); }

    @Test
    void itLearnsWhichHandsToKeep() {
        GameView hand = view(null, true, List.of(), List.of(), List.of(lotus), new DecisionView("KEEP_OR_MULLIGAN", List.of(), List.of(), 0, 0));
        Condition few = new Condition(What.LANDS_IN_HAND, null, Compare.AT_MOST, 1);
        assertEquals(Action.MULLIGAN, decide(hand, lesson(Verdict.DO, new Deed(Act.MULLIGAN, null), few)).action());
        assertEquals(Action.KEEP, decide(hand, lesson(Verdict.DO, new Deed(Act.KEEP, null), few)).action());
        assertEquals(Action.MULLIGAN, decide(hand, lesson(Verdict.DONT, new Deed(Act.KEEP, null), few)).action());
    }
}
