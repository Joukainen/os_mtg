package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.*;
import org.osswe.mtg.game.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ArtifactRulesEngineTest {
    private final ArtifactRulesEngine engine = new ArtifactRulesEngine();

    @Test void tappedWinterOrbDoesNotRestrictThisUntapStepAndUntapsItself() {
        Fixture f = fixture(GameStep.UNTAP, true, true, true, true, false);
        GameState next = engine.performUntapStep(f.state, f.one, null);
        assertFalse(next.cardInstances().get(f.orb).tapped());
        assertFalse(next.cardInstances().get(f.landA).tapped());
        assertTrue(next.cardInstances().get(f.landB).tapped());
    }

    @Test void untappedWinterOrbRestrictsBothPlayersToOneLandButUntapsNonlands() {
        Fixture f = fixture(GameStep.UNTAP, false, true, true, true, false);
        GameState next = engine.performUntapStep(f.state, f.one, f.landA);
        assertTrue(next.cardInstances().get(f.orb).tapped() == false);
        assertFalse(next.cardInstances().get(f.landA).tapped());
        assertTrue(next.cardInstances().get(f.landB).tapped());
        assertFalse(next.cardInstances().get(f.barrier).tapped());
    }

    @Test void untappedWinterOrbRestrictsOpponentAsWell() {
        Fixture f = fixture(GameStep.UNTAP, false, true, true, false, true);
        GameState stateForTwo = new GameState(f.state.gameId(),f.state.revision(),f.state.turnNumber(),f.two,f.state.step(),f.state.status(),f.state.players(),f.state.cardDefinitions(),f.state.cardInstances(),f.state.stack(),f.state.priority(),f.state.normalDrawPerformedThisTurn());
        GameState next = engine.performUntapStep(stateForTwo, f.two, f.landB);
        assertFalse(next.cardInstances().get(f.landB).tapped());
        assertTrue(next.cardInstances().get(f.landC).tapped());
    }

    @Test void tappedHowlingMineDoesNotCreateDrawTrigger() {
        Fixture f = fixture(GameStep.DRAW, false, false, false, false, false);
        GameState s = replaceTapped(f.state, f.mine, true);
        assertEquals(0, engine.howlingMineTriggersAtDrawStep(s, f.one));
    }

    @Test void eachUntappedHowlingMineCreatesOneTrigger() {
        Fixture f = fixture(GameStep.DRAW, false, false, false, false, false);
        assertEquals(1, engine.howlingMineTriggersAtDrawStep(f.state, f.one));
    }

    @Test void relicBarrierTapsItselfAsCostAndPutsItsAbilityOnTheStack() {
        Fixture f = fixture(GameStep.PRECOMBAT_MAIN, false, false, false, false, false);
        EngineResult result = engine.activateRelicBarrier(withPriority(f.state, f.one), f.one, f.barrier, f.orb);
        assertTrue(result.state().cardInstances().get(f.barrier).tapped());
        assertFalse(result.state().cardInstances().get(f.orb).tapped());
        assertEquals(1, result.state().stack().size());
        GameState resolved = engine.resolveTapArtifact(result.state(), new ContinuousEffectEngine().project(result.state(), List.of()), result.state().stack().getLast());
        assertTrue(resolved.cardInstances().get(f.orb).tapped());
    }

    @Test void relicBarrierRequiresPriority() {
        Fixture f = fixture(GameStep.PRECOMBAT_MAIN, false, false, false, false, false);
        assertThrows(GameRuleViolation.class, () -> engine.activateRelicBarrier(f.state, f.one, f.barrier, f.orb));
        assertThrows(GameRuleViolation.class, () -> engine.activateRelicBarrier(withPriority(f.state, f.two), f.one, f.barrier, f.orb));
    }

    @Test void relicBarrierRejectsNonArtifactTarget() {
        Fixture f = fixture(GameStep.PRECOMBAT_MAIN, false, false, false, false, false);
        assertThrows(GameRuleViolation.class, () -> engine.activateRelicBarrier(withPriority(f.state, f.one), f.one, f.barrier, f.landA));
    }

    private GameState withPriority(GameState s, PlayerId player) {
        return s.next(s.players(), s.cardInstances(), s.stack(), s.step(), PriorityState.forPlayer(player));
    }

    private GameState replaceTapped(GameState s, UUID id, boolean tapped) {
        Map<UUID,CardInstance> cards=new HashMap<>(s.cardInstances());cards.put(id,cards.get(id).withTapped(tapped));
        return new GameState(s.gameId(),s.revision(),s.turnNumber(),s.activePlayerId(),s.step(),s.status(),s.players(),s.cardDefinitions(),cards,s.stack(),s.priority(),s.normalDrawPerformedThisTurn());
    }

    private Fixture fixture(GameStep step, boolean orbTapped, boolean landATapped, boolean landBTapped,
                            boolean barrierTapped, boolean mineTapped) {
        PlayerId one=PlayerId.create(), two=PlayerId.create();
        Map<UUID,CardDefinition> defs=new HashMap<>();Map<UUID,CardInstance> cards=new HashMap<>();
        UUID orb=add(defs,cards,one,one,"Winter Orb","Artifact",Set.of(ArtifactRulesEngine.WINTER_ORB),orbTapped);
        UUID mine=add(defs,cards,one,one,"Howling Mine","Artifact",Set.of(ArtifactRulesEngine.HOWLING_MINE),mineTapped);
        UUID barrier=add(defs,cards,one,one,"Relic Barrier","Artifact",Set.of(ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT),barrierTapped);
        UUID landA=add(defs,cards,one,one,"Island","Basic Land — Island",Set.of(),landATapped);
        UUID landB=add(defs,cards,two,two,"Island","Basic Land — Island",Set.of(),landBTapped);
        UUID landC=add(defs,cards,two,two,"Island","Basic Land — Island",Set.of(),landBTapped);
        PlayerState p1=new PlayerState(one,"A",20,ManaPool.empty(),List.of(),List.of(),List.of(orb,mine,barrier,landA),List.of(),List.of(),0);
        PlayerState p2=new PlayerState(two,"B",20,ManaPool.empty(),List.of(),List.of(),List.of(landB,landC),List.of(),List.of(),0);
        GameState state=new GameState(UUID.randomUUID(),0,1,step==GameStep.UNTAP?one:one,step,GameStatus.ACTIVE,
            Map.of(one,p1,two,p2),defs,cards,List.of(),PriorityState.closed());
        return new Fixture(state,one,two,orb,mine,barrier,landA,landB,landC);
    }

    private UUID add(Map<UUID,CardDefinition> defs,Map<UUID,CardInstance> cards,PlayerId owner,PlayerId controller,
                     String name,String type,Set<String> abilities,boolean tapped) {
        UUID def=UUID.randomUUID(),id=UUID.randomUUID();
        defs.put(def,new CardDefinition(def,name,ManaCost.zero(),type,"",Set.of(),null,null,abilities));
        cards.put(id,new CardInstance(id,def,owner,controller,Zone.BATTLEFIELD,tapped,0,Map.of(),0,null,1,false));
        return id;
    }
    private record Fixture(GameState state,PlayerId one,PlayerId two,UUID orb,UUID mine,UUID barrier,UUID landA,UUID landB,UUID landC) {}
}
