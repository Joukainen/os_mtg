package org.osswe.mtg.game;
import org.junit.jupiter.api.Test;import org.osswe.mtg.card.*;import java.util.*;import static org.junit.jupiter.api.Assertions.*;
class ContinuousEffectEngineTest {
 record F(GameState state,CardInstance bear,CardInstance giant){}
 F fixture(Map<String,Integer> counters){
  PlayerId a=PlayerId.create(),b=PlayerId.create();CardDefinition bear=new CardDefinition(UUID.randomUUID(),"Bear",ManaCost.zero(),"Creature — Bear","",Set.of("G"),"2","2");
  CardDefinition giant=new CardDefinition(UUID.randomUUID(),"Giant",ManaCost.zero(),"Creature — Giant","",Set.of("G"),"3","3");
  CardInstance c=new CardInstance(UUID.randomUUID(),bear.oracleId(),a,a,Zone.BATTLEFIELD,false,0,counters),s=new CardInstance(UUID.randomUUID(),giant.oracleId(),a,a,Zone.BATTLEFIELD,false,0,Map.of());
  PlayerState pa=new PlayerState(a,"A",20,ManaPool.empty(),List.of(),List.of(),List.of(c.instanceId(),s.instanceId()),List.of(),List.of(),0);
  GameState g=new GameState(UUID.randomUUID(),0,1,a,GameStep.PRECOMBAT_MAIN,GameStatus.ACTIVE,Map.of(a,pa,b,PlayerState.empty(b,"B")),Map.of(bear.oracleId(),bear,giant.oracleId(),giant),Map.of(c.instanceId(),c,s.instanceId(),s),List.of(),PriorityState.forPlayer(a));return new F(g,c,s);
 }
 ContinuousEffect e(F f,long ts,ContinuousEffect.Layer l,int sub,ContinuousEffect.Operation op,Map<String,String> v,int p,int t,UUID copy,Set<UUID> deps){
  return new ContinuousEffect(UUID.randomUUID(),ts,l,sub,Set.of(f.bear.instanceId()),deps,op,v,p,t,copy);
 }
 @Test void powerToughnessEffectsUseSubLayerThenTimestampOrder(){F f=fixture(Map.of());var set=e(f,2,ContinuousEffect.Layer.POWER_TOUGHNESS,2,ContinuousEffect.Operation.SET_POWER_TOUGHNESS,Map.of("power","4","toughness","4"),0,0,null,Set.of());var mod=e(f,1,ContinuousEffect.Layer.POWER_TOUGHNESS,3,ContinuousEffect.Operation.MODIFY_POWER_TOUGHNESS,Map.of(),1,2,null,Set.of());var d=new ContinuousEffectEngine().project(f.state,List.of(mod,set));assertEquals(5,d.characteristics(f.bear.instanceId()).power());assertEquals(6,d.characteristics(f.bear.instanceId()).toughness());}
 @Test void countersApplyInLayerSevenC(){F f=fixture(Map.of("+1/+1",2,"-1/-1",1));var d=new ContinuousEffectEngine().project(f.state,List.of());assertEquals(3,d.characteristics(f.bear.instanceId()).power());assertEquals(3,d.characteristics(f.bear.instanceId()).toughness());}
 @Test void projectionDoesNotMutatePrintedDefinition(){F f=fixture(Map.of());var mod=e(f,1,ContinuousEffect.Layer.POWER_TOUGHNESS,3,ContinuousEffect.Operation.MODIFY_POWER_TOUGHNESS,Map.of(),3,3,null,Set.of());new ContinuousEffectEngine().project(f.state,List.of(mod));assertEquals("2",f.state.cardDefinitions().get(f.bear.cardDefinitionId()).power());}
 @Test void copyEffectCopiesCopiableValuesButRetainsTargetController(){F f=fixture(Map.of());var copy=e(f,1,ContinuousEffect.Layer.COPY,0,ContinuousEffect.Operation.COPY_CHARACTERISTICS,Map.of(),0,0,f.giant.instanceId(),Set.of());var d=new ContinuousEffectEngine().project(f.state,List.of(copy));assertEquals(3,d.characteristics(f.bear.instanceId()).power());assertTrue(d.characteristics(f.bear.instanceId()).subtypes().contains("Giant"));assertEquals(f.bear.controllerId(),d.characteristics(f.bear.instanceId()).controllerId());}
 @Test void explicitDependenciesOverrideTimestampWithinLayer(){F f=fixture(Map.of());var later=e(f,1,ContinuousEffect.Layer.POWER_TOUGHNESS,3,ContinuousEffect.Operation.MODIFY_POWER_TOUGHNESS,Map.of(),1,1,null,Set.of());var earlier=e(f,2,ContinuousEffect.Layer.POWER_TOUGHNESS,3,ContinuousEffect.Operation.SET_POWER_TOUGHNESS,Map.of("power","4","toughness","4"),0,0,null,Set.of(later.effectId()));var d=new ContinuousEffectEngine().project(f.state,List.of(earlier,later));assertEquals(4,d.characteristics(f.bear.instanceId()).power());}
}