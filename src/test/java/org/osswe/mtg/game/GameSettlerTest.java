package org.osswe.mtg.game;
import org.junit.jupiter.api.Test;import org.osswe.mtg.card.*;import java.util.*;import java.util.concurrent.atomic.AtomicInteger;import static org.junit.jupiter.api.Assertions.*;
class GameSettlerTest {
 @Test void settlesSbasBeforeOfferingWaitingTriggersAndRechecksAfterward(){
  PlayerId a=PlayerId.create(),b=PlayerId.create();CardDefinition d=new CardDefinition(UUID.randomUUID(),"Zero Bear",ManaCost.zero(),"Creature — Bear","",Set.of(),"0","0");
  CardInstance c=new CardInstance(UUID.randomUUID(),d.oracleId(),a,a,Zone.BATTLEFIELD,false,0,Map.of());
  PlayerState p=new PlayerState(a,"A",20,ManaPool.empty(),List.of(),List.of(),List.of(c.instanceId()),List.of(),List.of(),0);
  GameState start=new GameState(UUID.randomUUID(),0,1,a,GameStep.PRECOMBAT_MAIN,GameStatus.ACTIVE,Map.of(a,p,b,PlayerState.empty(b,"B")),Map.of(d.oracleId(),d),Map.of(c.instanceId(),c),List.of(),PriorityState.forPlayer(a));
  AtomicInteger triggerPasses=new AtomicInteger();
  GameSettler settler=new GameSettler(new ContinuousEffectEngine(),new StateBasedActionEngine());
  GameState end=settler.settle(start,s->List.of(),StateBasedActionContext.empty(),null,s->{triggerPasses.incrementAndGet();return s;});
  assertTrue(end.players().get(a).battlefield().isEmpty());assertEquals(1,end.players().get(a).graveyard().size());assertEquals(1,triggerPasses.get());
 }
 @Test void failsFastOnNonConvergingReplacementInsteadOfInfiniteLoop(){
  PlayerId a=PlayerId.create(),b=PlayerId.create();CardDefinition d=new CardDefinition(UUID.randomUUID(),"Bear",ManaCost.zero(),"Creature — Bear","",Set.of(),"2","2");
  CardInstance c=new CardInstance(UUID.randomUUID(),d.oracleId(),a,a,Zone.BATTLEFIELD,false,2,Map.of());
  PlayerState p=new PlayerState(a,"A",20,ManaPool.empty(),List.of(),List.of(),List.of(c.instanceId()),List.of(),List.of(),0);
  GameState start=new GameState(UUID.randomUUID(),0,1,a,GameStep.PRECOMBAT_MAIN,GameStatus.ACTIVE,Map.of(a,p,b,PlayerState.empty(b,"B")),Map.of(d.oracleId(),d),Map.of(c.instanceId(),c),List.of(),PriorityState.forPlayer(a));
  GameSettler settler=new GameSettler(new ContinuousEffectEngine(),new StateBasedActionEngine());
  assertThrows(IllegalStateException.class,()->settler.settle(start,s->List.of(),StateBasedActionContext.empty(),(s,x)->x,s->s));
 }
}