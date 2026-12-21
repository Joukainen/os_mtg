package org.osswe.mtg.game;
import java.util.List;import java.util.Objects;import java.util.UUID;
/** Player-owned zones plus the stored battlefield index. */
public record PlayerState(PlayerId id,String displayName,int lifeTotal,int poisonCounters,ManaPool manaPool,
 List<UUID> library,List<UUID> hand,List<UUID> battlefield,List<UUID> graveyard,List<UUID> exile,int landPlaysThisTurn) {
 public PlayerState(PlayerId id,String displayName,int lifeTotal,ManaPool manaPool,List<UUID> library,List<UUID> hand,
  List<UUID> battlefield,List<UUID> graveyard,List<UUID> exile,int landPlaysThisTurn){
  this(id,displayName,lifeTotal,0,manaPool,library,hand,battlefield,graveyard,exile,landPlaysThisTurn);
 }
 public PlayerState {
  Objects.requireNonNull(id,"id is required");if(displayName==null||displayName.isBlank())throw new IllegalArgumentException("displayName is required");
  if(poisonCounters<0)throw new IllegalArgumentException("poisonCounters cannot be negative");
  manaPool=manaPool==null?ManaPool.empty():manaPool;library=List.copyOf(library==null?List.of():library);
  hand=List.copyOf(hand==null?List.of():hand);battlefield=List.copyOf(battlefield==null?List.of():battlefield);
  graveyard=List.copyOf(graveyard==null?List.of():graveyard);exile=List.copyOf(exile==null?List.of():exile);
  if(landPlaysThisTurn<0)throw new IllegalArgumentException("landPlaysThisTurn cannot be negative");
 }
 public static PlayerState empty(PlayerId id,String name){return new PlayerState(id,name,20,0,ManaPool.empty(),List.of(),List.of(),List.of(),List.of(),List.of(),0);}
 public List<UUID> cardsIn(Zone zone){return switch(zone){case LIBRARY->library;case HAND->hand;case BATTLEFIELD->battlefield;case GRAVEYARD->graveyard;case EXILE->exile;case STACK->List.of();};}
 public PlayerState withPoisonCounters(int newPoisonCounters){
  return new PlayerState(id,displayName,lifeTotal,newPoisonCounters,manaPool,library,hand,battlefield,graveyard,exile,landPlaysThisTurn);
 }
 public PlayerState withLifeTotal(int newLifeTotal){
  return new PlayerState(id,displayName,newLifeTotal,poisonCounters,manaPool,library,hand,battlefield,graveyard,exile,landPlaysThisTurn);
 }
 public PlayerState withManaPool(ManaPool newManaPool){
  return new PlayerState(id,displayName,lifeTotal,poisonCounters,newManaPool,library,hand,battlefield,graveyard,exile,landPlaysThisTurn);
 }
 public PlayerState withLandPlays(int newLandPlaysThisTurn){
  return new PlayerState(id,displayName,lifeTotal,poisonCounters,manaPool,library,hand,battlefield,graveyard,exile,newLandPlaysThisTurn);
 }
 public PlayerState withZones(List<UUID> newLibrary,List<UUID> newHand,List<UUID> newBattlefield,List<UUID> newGraveyard,List<UUID> newExile,int newLandPlaysThisTurn){
  return new PlayerState(id,displayName,lifeTotal,poisonCounters,manaPool,newLibrary,newHand,newBattlefield,newGraveyard,newExile,newLandPlaysThisTurn);
 }
}