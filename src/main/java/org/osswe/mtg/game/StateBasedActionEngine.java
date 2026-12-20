package org.osswe.mtg.game;
import java.util.*;
import java.util.function.BiFunction;
/** Evaluates and applies the SBA subset represented by the current domain model. */
public final class StateBasedActionEngine {
 public List<StateBasedAction> evaluate(GameState state,DerivedGameState derived,StateBasedActionContext context) {
  List<StateBasedAction> actions=new ArrayList<>();
  for(PlayerState p:state.players().values()){
   if(p.lifeTotal()<=0)actions.add(new StateBasedAction.PlayerLoses(p.id(),"704.5a"));
   else if(context.attemptedDrawFromEmptyLibrary().contains(p.id()))actions.add(new StateBasedAction.PlayerLoses(p.id(),"704.5b"));
  }
  for(CardInstance card:state.cardInstances().values()){
   if(card.zone()!=Zone.BATTLEFIELD)continue;
   int plus=card.counters().getOrDefault("+1/+1",0),minus=card.counters().getOrDefault("-1/-1",0);
   if(plus>0&&minus>0)actions.add(new StateBasedAction.AnnihilateCounters(card.objectReference(),Math.min(plus,minus)));
   DerivedCharacteristics c=derived.characteristics(card.instanceId());
   if(c==null||!c.isCreature()||c.toughness()==null)continue;
   if(c.toughness()<=0)actions.add(new StateBasedAction.PutCreatureIntoGraveyard(card.objectReference(),"704.5f"));
   else if(card.markedDamage()>=c.toughness())actions.add(new StateBasedAction.DestroyCreature(card.objectReference(),"704.5g"));
  }
  return List.copyOf(actions);
 }
 /**
  * Applies a batch as one state transition. Every action was evaluated before any mutation.
  * destroyReplacement returns true if destruction is replaced (for example by regeneration).
  */
 public GameState apply(GameState state,List<StateBasedAction> batch,BiFunction<GameState,CardInstance,CardInstance> destroyReplacement) {
  if(batch==null||batch.isEmpty())return state;
  Map<PlayerId,PlayerState> players=new HashMap<>(state.players());
  Map<UUID,CardInstance> cards=new HashMap<>(state.cardInstances());
  Set<UUID> moved=new HashSet<>();boolean playerLost=false;
  // Counter annihilation first in implementation order; the batch was still evaluated from the original snapshot.
  for(StateBasedAction a:batch)if(a instanceof StateBasedAction.AnnihilateCounters x){
   CardInstance c=current(cards,x.object());if(c==null)continue;
   Map<String,Integer> counters=new HashMap<>(c.counters());
   int n=Math.min(x.count(),Math.min(counters.getOrDefault("+1/+1",0),counters.getOrDefault("-1/-1",0)));
   put(counters,"+1/+1",counters.getOrDefault("+1/+1",0)-n);put(counters,"-1/-1",counters.getOrDefault("-1/-1",0)-n);
   cards.put(c.instanceId(),new CardInstance(c.instanceId(),c.cardDefinitionId(),c.ownerId(),c.controllerId(),c.zone(),c.tapped(),c.markedDamage(),counters,c.zoneChangeCount()));
  }
  for(StateBasedAction a:batch){
   if(a instanceof StateBasedAction.PlayerLoses){playerLost=true;continue;}
   if(a instanceof StateBasedAction.PutCreatureIntoGraveyard x)move(x.object(),cards,players,moved);
   if(a instanceof StateBasedAction.DestroyCreature x){
    CardInstance c=current(cards,x.object());
    if(c!=null&&!moved.contains(c.instanceId())){
     CardInstance replaced=destroyReplacement==null?null:destroyReplacement.apply(state,c);
     if(replaced!=null){if(!replaced.matches(c.objectReference())||replaced.zone()!=Zone.BATTLEFIELD)throw new IllegalArgumentException("A destruction replacement must preserve the current battlefield object identity");cards.put(c.instanceId(),replaced);}
     else move(x.object(),cards,players,moved);
    }
   }
  }
  return new GameState(state.gameId(),state.revision()+1,state.turnNumber(),state.activePlayerId(),state.step(),
   playerLost?GameStatus.COMPLETED:state.status(),players,state.cardDefinitions(),cards,state.stack(),state.priority(),state.normalDrawPerformedThisTurn());
 }
 private static CardInstance current(Map<UUID,CardInstance>cards,CardObjectReference ref){CardInstance c=cards.get(ref.instanceId());return c!=null&&c.matches(ref)?c:null;}
 private static void put(Map<String,Integer>m,String k,int v){if(v==0)m.remove(k);else m.put(k,v);}
 private static void move(CardObjectReference ref,Map<UUID,CardInstance>cards,Map<PlayerId,PlayerState>players,Set<UUID>moved){
  CardInstance c=current(cards,ref);if(c==null||c.zone()!=Zone.BATTLEFIELD||!moved.add(c.instanceId()))return;
  PlayerState controller=players.get(c.controllerId()),owner=players.get(c.ownerId());
  List<UUID> field=new ArrayList<>(controller.battlefield());field.remove(c.instanceId());
  List<UUID> grave=new ArrayList<>(owner.graveyard());grave.add(c.instanceId());
  if(controller.id().equals(owner.id())){
   players.put(owner.id(),new PlayerState(owner.id(),owner.displayName(),owner.lifeTotal(),owner.manaPool(),owner.library(),owner.hand(),field,grave,owner.exile(),owner.landPlaysThisTurn()));
  }else{
   players.put(controller.id(),new PlayerState(controller.id(),controller.displayName(),controller.lifeTotal(),controller.manaPool(),controller.library(),controller.hand(),field,controller.graveyard(),controller.exile(),controller.landPlaysThisTurn()));
   players.put(owner.id(),new PlayerState(owner.id(),owner.displayName(),owner.lifeTotal(),owner.manaPool(),owner.library(),owner.hand(),owner.battlefield(),grave,owner.exile(),owner.landPlaysThisTurn()));
  }
  cards.put(c.instanceId(),c.moveTo(Zone.GRAVEYARD,c.ownerId()));
 }
}