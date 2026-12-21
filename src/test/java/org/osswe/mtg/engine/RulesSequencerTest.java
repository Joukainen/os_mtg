package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class RulesSequencerTest {
    private final RulesSequencer sequencer = new RulesSequencer();
    private final Table t = new Table();

    @Test
    void firstTurnSkipsTheDrawStepAndSecondTurnDoesNot() {
        t.library(t.one, 5);
        t.library(t.two, 5);
        GameState state = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        assertEquals(GameStep.UPKEEP, state.step());
        assertEquals(t.one, holder(state));
        state = passBoth(state);
        assertEquals(GameStep.PRECOMBAT_MAIN, state.step());
        assertTrue(state.players().get(t.one).hand().isEmpty());

        state = passUntil(state, GameStep.DRAW);
        assertEquals(2, state.turnNumber());
        assertEquals(t.two, state.activePlayerId());
        assertEquals(1, state.players().get(t.two).hand().size());
        assertEquals(t.two, holder(state));
    }

    @Test
    void turnWithoutAttackersSkipsBlockersAndDamage() {
        t.library(t.two, 1);
        List<GameStep> visited = new ArrayList<>();
        GameState state = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        while (state.turnNumber() == 1) {
            visited.add(state.step());
            state = passBoth(state);
        }
        assertEquals(List.of(GameStep.UPKEEP, GameStep.PRECOMBAT_MAIN, GameStep.BEGIN_COMBAT, GameStep.DECLARE_ATTACKERS,
                GameStep.END_COMBAT, GameStep.POSTCOMBAT_MAIN, GameStep.END_STEP), visited);
        assertEquals(GameStep.UPKEEP, state.step());
    }

    @Test
    void landPlayKeepsPriorityAndTheAllowanceResetsNextTurn() {
        UUID land = t.hand(t.one, "Island", "Basic Land — Island");
        UUID second = t.hand(t.one, "Island", "Basic Land — Island");
        t.library(t.two, 3);
        t.library(t.one, 3);
        GameState state = passUntil(sequencer.start(t.state(1, GameStep.UNTAP)).state(), GameStep.PRECOMBAT_MAIN);
        state = sequencer.playLand(state, t.one, land).state();
        assertEquals(t.one, holder(state));
        GameState afterFirst = state;
        assertThrows(GameRuleViolation.class, () -> sequencer.playLand(afterFirst, t.one, second));
        do state = passBoth(state); while (state.turnNumber() < 3 || state.step() != GameStep.PRECOMBAT_MAIN);
        assertEquals(2, sequencer.playLand(state, t.one, second).state().players().get(t.one).battlefield().size());
    }

    @Test
    void howlingMineDrawsOnResolutionAfterTheTurnDraw() {
        t.permanent(t.two, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, false);
        t.library(t.one, 5);
        GameState state = enterDraw();
        assertEquals(1, state.players().get(t.one).hand().size());
        assertEquals(1, state.stack().size());
        state = passBoth(state);
        assertEquals(2, state.players().get(t.one).hand().size());
        assertTrue(state.stack().isEmpty());
        assertEquals(GameStep.DRAW, state.step());
        assertEquals(t.one, holder(state));
    }

    @Test
    void activePlayersMineTriggerGoesOnTheStackFirst() {
        t.permanent(t.two, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, false);
        t.permanent(t.one, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, false);
        t.library(t.one, 5);
        assertEquals(List.of(t.one, t.two), enterDraw().stack().stream().map(StackObject::controllerId).toList());
    }

    @Test
    void tappingHowlingMineInResponseStopsTheExtraDraw() {
        UUID mine = t.permanent(t.two, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, false);
        UUID barrier = t.permanent(t.two, "Relic Barrier", "Artifact", ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT, false);
        t.library(t.one, 5);
        GameState state = sequencer.pass(enterDraw(), t.one).state();
        state = sequencer.activateRelicBarrier(state, t.two, barrier, mine).state();
        assertEquals(t.two, holder(state));
        assertEquals(2, state.stack().size());
        assertFalse(state.cardInstances().get(mine).tapped());
        state = passBoth(state);
        assertTrue(state.cardInstances().get(mine).tapped());
        assertEquals(t.one, holder(state));
        state = passBoth(state);
        assertTrue(state.stack().isEmpty());
        assertEquals(1, state.players().get(t.one).hand().size());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void howlingMineUsesLastKnownTappedStateAfterLeaving(boolean tappedBeforeLeaving) {
        UUID mine = t.permanent(t.two, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, false);
        UUID barrier = t.permanent(t.one, "Relic Barrier", "Artifact", ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT, false);
        t.library(t.one, 5);
        GameState state = enterDraw();
        if (tappedBeforeLeaving) state = passBoth(sequencer.activateRelicBarrier(state, t.one, barrier, mine).state());
        CardInstance gone = state.cardInstances().get(mine);
        state = new StateBasedActionEngine().apply(state,
                List.of(new StateBasedAction.PutPermanentIntoGraveyard(gone.objectReference(), "test")), null);
        state = passBoth(state);
        assertEquals(tappedBeforeLeaving ? 1 : 2, state.players().get(t.one).hand().size());
    }

    @Test
    void relicBarrierDoesNothingWhenItsTargetLeft() {
        UUID orb = t.permanent(t.two, "Winter Orb", "Artifact", ArtifactRulesEngine.WINTER_ORB, false);
        UUID barrier = t.permanent(t.one, "Relic Barrier", "Artifact", ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT, false);
        GameState state = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        state = sequencer.activateRelicBarrier(state, t.one, barrier, orb).state();
        state = new StateBasedActionEngine().apply(state, List.of(new StateBasedAction.PutPermanentIntoGraveyard(
                state.cardInstances().get(orb).objectReference(), "test")), null);
        state = passBoth(state);
        assertTrue(state.stack().isEmpty());
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(orb).zone());
    }

    @Test
    void untappedWinterOrbAsksWhichLandToUntap() {
        t.permanent(t.two, "Winter Orb", "Artifact", ArtifactRulesEngine.WINTER_ORB, false);
        UUID a = t.permanent(t.one, "Island", "Basic Land — Island", null, true);
        UUID b = t.permanent(t.one, "Island", "Basic Land — Island", null, true);
        GameState waiting = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        var choice = sequencer.pendingChoice(waiting).orElseThrow();
        assertEquals(ChoiceKind.UNTAP_ONE_LAND, choice.kind());
        assertEquals(Set.of(a, b), Set.copyOf(choice.options()));
        assertThrows(GameRuleViolation.class, () -> sequencer.pass(waiting, t.one));
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(waiting, t.two, List.of(a)));
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(waiting, t.one, List.of(a, b)));
        GameState state = sequencer.choose(waiting, t.one, List.of(b)).state();
        assertEquals(GameStep.UPKEEP, state.step());
        assertTrue(state.cardInstances().get(a).tapped());
        assertFalse(state.cardInstances().get(b).tapped());
    }

    @Test
    void winterOrbTappedByBarrierLetsAllLandsUntap() {
        UUID orb = t.permanent(t.one, "Winter Orb", "Artifact", ArtifactRulesEngine.WINTER_ORB, false);
        UUID barrier = t.permanent(t.one, "Relic Barrier", "Artifact", ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT, false);
        UUID a = t.permanent(t.two, "Island", "Basic Land — Island", null, true);
        UUID b = t.permanent(t.two, "Island", "Basic Land — Island", null, true);
        GameState state = passUntil(sequencer.start(t.state(1, GameStep.UNTAP)).state(), GameStep.END_STEP);
        state = passBoth(sequencer.activateRelicBarrier(state, t.one, barrier, orb).state());
        state = passBoth(state);
        assertEquals(2, state.turnNumber());
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertFalse(state.cardInstances().get(a).tapped());
        assertFalse(state.cardInstances().get(b).tapped());
        assertTrue(state.cardInstances().get(orb).tapped());
    }

    @Test
    void cleanupRequiresDiscardToSevenThenStartsNextTurnWithoutPriority() {
        for (int i = 0; i < 9; i++) t.hand(t.one, "Island", "Basic Land — Island");
        GameState state = passUntil(sequencer.start(t.state(1, GameStep.UNTAP)).state(), GameStep.END_STEP);
        GameState cleanup = passBoth(state);
        var choice = sequencer.pendingChoice(cleanup).orElseThrow();
        assertEquals(ChoiceKind.DISCARD_TO_HAND_SIZE, choice.kind());
        assertEquals(2, choice.count());
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(cleanup, t.one, choice.options().subList(0, 1)));
        UUID same = choice.options().getFirst();
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(cleanup, t.one, List.of(same, same)));
        GameState next = sequencer.choose(cleanup, t.one, choice.options().subList(0, 2)).state();
        assertEquals(7, next.players().get(t.one).hand().size());
        assertEquals(2, next.players().get(t.one).graveyard().size());
        assertEquals(2, next.turnNumber());
        assertEquals(GameStep.UPKEEP, next.step());
    }

    @Test
    void damageAndManaAreGoneNextTurn() {
        UUID bear = t.creature(t.one, 1, "2");
        t.mana(t.one, new ManaPool(0, 3, 0, 0, 0, 0));
        GameState state = sequencer.start(t.state(1, GameStep.UNTAP)).state();
        assertEquals(3, state.players().get(t.one).manaPool().blue());
        state = passBoth(state);
        assertEquals(ManaPool.empty(), state.players().get(t.one).manaPool());
        assertEquals(1, state.cardInstances().get(bear).markedDamage());
        state = passUntil(state, GameStep.UPKEEP);
        assertEquals(0, state.cardInstances().get(bear).markedDamage());
    }

    @Test
    void stateBasedActionDuringCleanupGivesPriorityAndRepeatsCleanup() {
        // An until-end-of-turn toughness bonus that no longer applies in the cleanup step.
        UUID wall = t.creature(t.one, 0, "0");
        RulesSequencer withBonus = new RulesSequencer(s -> s.step() == GameStep.CLEANUP
                || s.cardInstances().get(wall).zone() != Zone.BATTLEFIELD ? List.of()
                : List.of(new ContinuousEffect(UUID.randomUUID(), 1, ContinuousEffect.Layer.POWER_TOUGHNESS, 3,
                        Set.of(s.cardInstances().get(wall).objectReference()), Set.of(),
                        ContinuousEffect.Operation.MODIFY_POWER_TOUGHNESS, Map.of(), 0, 1, null)));
        GameState state = withBonus.start(t.state(1, GameStep.UNTAP)).state();
        while (state.step() != GameStep.CLEANUP) state = passBoth(withBonus, state);
        assertEquals(Zone.GRAVEYARD, state.cardInstances().get(wall).zone());
        assertEquals(t.one, holder(state));
        state = passBoth(withBonus, state);
        assertEquals(2, state.turnNumber());
    }

    @Test
    void secondLegendaryLandAsksItsControllerWhichToKeep() {
        UUID old = t.permanent(t.one, "Karakas", "Legendary Land", null, false);
        t.permanent(t.two, "Karakas", "Legendary Land", null, false);
        UUID fresh = t.hand(t.one, "Karakas", "Legendary Land");
        GameState state = passUntil(sequencer.start(t.state(1, GameStep.UNTAP)).state(), GameStep.PRECOMBAT_MAIN);
        GameState waiting = sequencer.playLand(state, t.one, fresh).state();
        var choice = sequencer.pendingChoice(waiting).orElseThrow();
        assertEquals(ChoiceKind.LEGEND_RULE, choice.kind());
        assertEquals(t.one, choice.playerId());
        assertFalse(waiting.priority().isOpen());
        GameState next = sequencer.choose(waiting, t.one, List.of(fresh)).state();
        assertEquals(List.of(fresh), next.players().get(t.one).battlefield());
        assertEquals(List.of(old), next.players().get(t.one).graveyard());
        assertEquals(1, next.players().get(t.two).battlefield().size());
        assertEquals(t.one, holder(next));
    }

    @Test
    void failedExtraDrawLosesTheGameAndClosesPriority() {
        t.permanent(t.two, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, false);
        t.library(t.one, 1);
        GameState state = sequencer.pass(enterDraw(), t.one).state();
        EngineResult last = sequencer.pass(state, t.two);
        assertEquals(GameStatus.COMPLETED, last.state().status());
        assertFalse(last.state().priority().isOpen());
        assertEquals(List.of(t.one.value()), last.events().stream()
                .filter(e -> e.type() == EventType.PLAYER_LOST).map(EngineEvent::playerId).toList());
        assertThrows(GameRuleViolation.class, () -> sequencer.pass(last.state(), t.one));
    }

    /** Plays whole games with random legal actions and checks invariants after every command. */
    @Test
    void randomGamesAlwaysReachALegalEnd() {
        for (int seed = 0; seed < 60; seed++) {
            Random random = new Random(seed);
            Table table = new Table();
            for (PlayerId p : List.of(table.one, table.two)) {
                table.library(p, 30);
                for (int i = 0; i < 4; i++) table.hand(p, "Karakas", "Legendary Land");
                for (int i = 0; i < 3; i++) table.permanent(p, "Island", "Basic Land — Island", null, true);
                table.permanent(p, "Winter Orb", "Artifact", ArtifactRulesEngine.WINTER_ORB, random.nextBoolean());
                table.permanent(p, "Howling Mine", "Artifact", ArtifactRulesEngine.HOWLING_MINE, random.nextBoolean());
                table.permanent(p, "Relic Barrier", "Artifact", ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT, false);
            }
            GameState state = sequencer.start(table.state(1, GameStep.UNTAP)).state();
            int cards = state.cardInstances().size();
            int commands = 0;
            while (state.status() == GameStatus.ACTIVE) {
                assertTrue(++commands < 20_000, "Game did not end, seed " + seed);
                assertNotEquals(state.priority().isOpen(), sequencer.pendingChoice(state).isPresent(), "seed " + seed);
                long revision = state.revision();
                state = randomCommand(state, random);
                assertTrue(state.revision() > revision);
                assertEquals(cards, state.cardInstances().size());
            }
            assertFalse(state.priority().isOpen());
        }
    }

    private GameState randomCommand(GameState state, Random random) {
        var choice = sequencer.pendingChoice(state);
        if (choice.isPresent()) {
            List<UUID> options = new ArrayList<>(choice.get().options());
            Collections.shuffle(options, random);
            return sequencer.choose(state, choice.get().playerId(), options.subList(0, choice.get().count())).state();
        }
        PlayerId actor = holder(state);
        List<UUID> field = new ArrayList<>(state.players().get(actor).battlefield());
        for (PlayerState p : state.players().values()) if (!p.id().equals(actor)) field.addAll(p.battlefield());
        try {
            int roll = random.nextInt(6);
            if (roll == 0 && !state.players().get(actor).hand().isEmpty()) {
                List<UUID> hand = state.players().get(actor).hand();
                return sequencer.playLand(state, actor, hand.get(random.nextInt(hand.size()))).state();
            }
            if (roll == 1) {
                return sequencer.activateRelicBarrier(state, actor, field.get(random.nextInt(field.size())),
                        field.get(random.nextInt(field.size()))).state();
            }
        } catch (GameRuleViolation illegal) {
            // An illegal attempt must leave the game playable; fall through and pass.
        }
        return sequencer.pass(state, actor).state();
    }

    private GameState enterDraw() {
        return passUntil(sequencer.start(t.state(2, GameStep.UNTAP)).state(), GameStep.DRAW);
    }

    private GameState passUntil(GameState state, GameStep step) {
        do state = passBoth(state); while (state.step() != step);
        return state;
    }

    private GameState passBoth(GameState state) {
        return passBoth(sequencer, state);
    }

    private static GameState passBoth(RulesSequencer sequencer, GameState state) {
        GameState first = sequencer.pass(state, holder(state)).state();
        return sequencer.pass(first, holder(first)).state();
    }

    private static PlayerId holder(GameState state) {
        return state.priority().playerWithPriority().orElseThrow();
    }

    private static final class Table {
        final PlayerId one = PlayerId.create();
        final PlayerId two = PlayerId.create();
        private final Map<UUID, CardDefinition> definitions = new HashMap<>();
        private final Map<UUID, CardInstance> cards = new HashMap<>();
        private final Map<PlayerId, Map<Zone, List<UUID>>> zones = new HashMap<>();
        private final Map<PlayerId, ManaPool> mana = new HashMap<>();

        void library(PlayerId p, int count) {
            for (int i = 0; i < count; i++) add(p, Zone.LIBRARY, "Island", "Basic Land — Island", null, false, 0, null);
        }
        UUID hand(PlayerId p, String name, String type) { return add(p, Zone.HAND, name, type, null, false, 0, null); }
        UUID permanent(PlayerId p, String name, String type, String ability, boolean tapped) {
            return add(p, Zone.BATTLEFIELD, name, type, ability, tapped, 0, null);
        }
        UUID creature(PlayerId p, int damage, String toughness) {
            return add(p, Zone.BATTLEFIELD, "Bear", "Creature — Bear", null, false, damage, toughness);
        }
        void mana(PlayerId p, ManaPool pool) { mana.put(p, pool); }

        private UUID add(PlayerId p, Zone zone, String name, String type, String ability, boolean tapped,
                         int damage, String toughness) {
            UUID definition = UUID.randomUUID(), id = UUID.randomUUID();
            definitions.put(definition, new CardDefinition(definition, name, ManaCost.zero(), type, "", Set.of(),
                    toughness, toughness, ability == null ? Set.of() : Set.of(ability)));
            cards.put(id, new CardInstance(id, definition, p, p, zone, tapped, damage, Map.of(), 0, null,
                    zone == Zone.BATTLEFIELD ? cards.size() + 1 : 0, false));
            zones.computeIfAbsent(p, k -> new EnumMap<>(Zone.class)).computeIfAbsent(zone, k -> new ArrayList<>()).add(id);
            return id;
        }

        GameState state(int turn, GameStep step) {
            Map<PlayerId, PlayerState> players = new HashMap<>();
            for (PlayerId p : List.of(one, two)) {
                Map<Zone, List<UUID>> z = zones.getOrDefault(p, Map.of());
                players.put(p, new PlayerState(p, p.equals(one) ? "A" : "B", 20, mana.get(p),
                        z.get(Zone.LIBRARY), z.get(Zone.HAND), z.get(Zone.BATTLEFIELD), List.of(), List.of(), 0));
            }
            return new GameState(UUID.randomUUID(), 1000, turn, one, step, GameStatus.ACTIVE, players,
                    definitions, cards, List.of(), PriorityState.closed());
        }
    }
}
