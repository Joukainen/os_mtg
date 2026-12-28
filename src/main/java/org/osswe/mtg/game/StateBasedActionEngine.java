package org.osswe.mtg.game;
import java.util.*;import java.util.function.BiFunction;
/** Evaluates supported SBAs against one immutable snapshot and applies them as a single transition. */
public final class StateBasedActionEngine {
 /** On a card that is kept in exile because the permanent has phased out. */
 public static final String PHASED="note:phased";
 /** On an Aura for a card in a graveyard, after it has moved to the permanent that the card became. */
 public static final String ANIMATED="note:animated";
 private record LegendKey(PlayerId controller,String name){}
 public List<StateBasedAction> evaluate(GameState state,DerivedGameState derived,StateBasedActionContext context){
  List<StateBasedAction> actions=new ArrayList<>();
  StateBasedActionContext facts=context==null?StateBasedActionContext.empty():context;
  for(PlayerState p:state.players().values()){
   if(p.lifeTotal()<=0&&!survivesWithoutLife(state,p))actions.add(new StateBasedAction.PlayerLoses(p.id(),"704.5a"));
   else if(facts.attemptedDrawFromEmptyLibrary().contains(p.id()))actions.add(new StateBasedAction.PlayerLoses(p.id(),"704.5b"));
   else if(p.poisonCounters()>=10)actions.add(new StateBasedAction.PlayerLoses(p.id(),"704.5c"));
  }
  Map<LegendKey,List<CardObjectReference>> legends=new HashMap<>();
  List<CardInstance> worlds=new ArrayList<>();
  for(CardInstance card:state.cardInstances().values()){
   // A copy of a spell is on the stack, and a token that has phased out is only kept in exile.
   if(card.token()&&card.zone()!=Zone.BATTLEFIELD&&card.zone()!=Zone.STACK&&card.counters(PHASED)==0){actions.add(new StateBasedAction.CeaseTokenToExist(card.objectReference()));continue;}
   if(card.zone()!=Zone.BATTLEFIELD)continue;
   int plus=card.counters().getOrDefault("+1/+1",0),minus=card.counters().getOrDefault("-1/-1",0);
   if(plus>0&&minus>0)actions.add(new StateBasedAction.AnnihilateCounters(card.objectReference(),Math.min(plus,minus)));
   DerivedCharacteristics c=derived.characteristics(card.instanceId());if(c==null)continue;
   if(c.supertypes().contains("Legendary"))legends.computeIfAbsent(new LegendKey(c.controllerId(),c.name()),k->new ArrayList<>()).add(card.objectReference());
   if(c.supertypes().contains("World"))worlds.add(card);
   if(c.isCreature()&&c.toughness()!=null){
    if(c.toughness()<=0)actions.add(new StateBasedAction.PutPermanentIntoGraveyard(card.objectReference(),"704.5f"));
    else if(card.markedDamage()>=c.toughness())actions.add(new StateBasedAction.DestroyCreature(card.objectReference(),"704.5g"));
   }
   if(c.subtypes().contains("Aura")&&!hasLegalBattlefieldAttachment(state,derived,card))
    actions.add(new StateBasedAction.PutPermanentIntoGraveyard(card.objectReference(),"704.5m"));
  }
  for(var entry:legends.entrySet())if(entry.getValue().size()>1)
   actions.add(new StateBasedAction.LegendRuleChoiceRequired(entry.getKey().controller(),entry.getKey().name(),entry.getValue()));
  addWorldRuleActions(worlds,actions);
  return List.copyOf(actions);
 }
 /** "You don't lose the game for having 0 or less life." */
 public static boolean survivesWithoutLife(GameState state,PlayerState player){
  return player.battlefield().stream().anyMatch(id->state.cardDefinitions().get(state.cardInstances().get(id).cardDefinitionId()).abilities().contains("no_loss_without_life"));
 }
 private static boolean hasLegalBattlefieldAttachment(GameState state,DerivedGameState derived,CardInstance aura){
  CardObjectReference ref=aura.attachedTo();if(ref==null)return false;
  CardInstance target=state.cardInstances().get(ref.instanceId());
  if(state.cardDefinitions().get(aura.cardDefinitionId()).oracleText().startsWith("Enchant creature card in a graveyard")&&aura.counters(ANIMATED)==0)
   return target!=null&&target.matches(ref)&&target.zone()==Zone.GRAVEYARD;
  if(aura.matches(ref)||target==null||!target.matches(ref)||target.zone()!=Zone.BATTLEFIELD)return false;
  DerivedCharacteristics auraCharacteristics=derived.characteristics(aura.instanceId());
  DerivedCharacteristics targetCharacteristics=derived.characteristics(target.instanceId());
  if(auraCharacteristics==null||targetCharacteristics==null)return false;
  if(targetCharacteristics.abilities().contains("no_other_auras")&&state.cardInstances().values().stream().anyMatch(other->other!=aura&&target.matches(other.attachedTo())
   &&derived.characteristics(other.instanceId()).abilities().contains("enchanted_ability:no_other_auras")&&other.battlefieldTimestamp()>=0
   &&!auraCharacteristics.abilities().contains("enchanted_ability:no_other_auras")))return false;
  // Necromancy and those like it: "enchant creature put onto the battlefield with" this.
  return (aura.counters(ANIMATED)>0?targetCharacteristics.isCreature():enchantAllows(state.cardDefinitions().get(aura.cardDefinitionId()).oracleText(),auraCharacteristics.controllerId(),targetCharacteristics))
   &&auraCharacteristics.colors().stream().map("protection_"::concat).noneMatch(protection->targetCharacteristics.abilities().contains(protection)&&!onlyFrom(state,aura,target,protection));
 }
 /** "This effect doesn't remove this Aura": true if nothing else than this Aura gives the protection. */
 private static boolean onlyFrom(GameState state,CardInstance aura,CardInstance target,String protection){
  return grants(state,aura,protection)&&!state.cardDefinitions().get(target.cardDefinitionId()).abilities().contains(protection)
   &&state.cardInstances().values().stream().noneMatch(other->other!=aura&&target.matches(other.attachedTo())&&grants(state,other,protection));
 }
 private static boolean grants(GameState state,CardInstance aura,String protection){
  return state.cardDefinitions().get(aura.cardDefinitionId()).abilities().contains("enchanted_ability:"+protection);
 }
 /** Whether an Aura with this rules text and controller may enchant a permanent with these characteristics (CR 303.4a). */
 public static boolean enchantAllows(String text,PlayerId auraController,DerivedCharacteristics targetCharacteristics){
  String restriction=text.lines().map(String::trim).filter(line->line.regionMatches(true,0,"Enchant ",0,8)).findFirst().orElse("");
  if(restriction.isBlank())return false;
  String q=restriction.substring(8).replaceAll("[.]+$","").toLowerCase(Locale.ROOT);
  boolean creature=q.contains("creature")&&targetCharacteristics.isCreature();
  boolean artifact=q.contains("artifact")&&targetCharacteristics.cardTypes().contains("Artifact");
  boolean land=q.contains("land")&&targetCharacteristics.isLand();
  boolean enchantment=q.contains("enchantment")&&targetCharacteristics.cardTypes().contains("Enchantment");
  boolean typeConstraint=q.contains("creature")||q.contains("artifact")||q.contains("land")||q.contains("enchantment");
  if(typeConstraint){
   boolean typeMatch=q.contains(" or ")?(creature||artifact||land||enchantment):
    (!q.contains("creature")||creature)&&(!q.contains("artifact")||artifact)&&(!q.contains("land")||land)&&(!q.contains("enchantment")||enchantment);
   if(!typeMatch)return false;
  }
  if(q.contains("nonblack")&&targetCharacteristics.colors().contains("B"))return false;
  if(q.contains("nonwhite")&&targetCharacteristics.colors().contains("W"))return false;
  if(q.contains("white")&&!q.contains("nonwhite")&&!targetCharacteristics.colors().contains("W"))return false;
  if(q.contains("black")&&!q.contains("nonblack")&&!targetCharacteristics.colors().contains("B"))return false;
  if(q.contains("you control")&&!targetCharacteristics.controllerId().equals(auraController))return false;
  if(q.contains("opponent controls")&&targetCharacteristics.controllerId().equals(auraController))return false;
  if(q.contains("nonbasic")&&targetCharacteristics.supertypes().contains("Basic"))return false;
  if(q.contains("basic")&&!q.contains("nonbasic")&&!targetCharacteristics.supertypes().contains("Basic"))return false;
  return q.contains("creature")||q.contains("artifact")||q.contains("land")||q.contains("enchantment")||q.contains("permanent")
   ||targetCharacteristics.subtypes().stream().anyMatch(q::equalsIgnoreCase); // e.g. Animate Wall: "Enchant Wall"
 }
 private static void addWorldRuleActions(List<CardInstance> worlds,List<StateBasedAction> actions){
  if(worlds.size()<2)return;
  // CR 704.5k: only the permanent that has been a world permanent for the shortest time survives.
  long newest=worlds.stream().mapToLong(CardInstance::battlefieldTimestamp).max().orElseThrow();
  long newestCount=worlds.stream().filter(c->c.battlefieldTimestamp()==newest).count();
  for(CardInstance world:worlds)if(newestCount!=1||world.battlefieldTimestamp()!=newest)
   actions.add(new StateBasedAction.PutPermanentIntoGraveyard(world.objectReference(),"704.5k"));
 }
 /**
  * Applies one evaluated batch. All references are incarnation-aware. A replacement handler
  * returns the new battlefield state for a destroyed creature, or null when destruction occurs.
  */
 public GameState apply(GameState state,List<StateBasedAction> batch,BiFunction<GameState,CardInstance,CardInstance> destroyReplacement){
  return apply(state,batch,destroyReplacement,null);
 }
 /** @param derivedFrom the projection the batch was found in; null if no permanent can go anywhere else than to a graveyard */
 public GameState apply(GameState state,List<StateBasedAction> batch,BiFunction<GameState,CardInstance,CardInstance> destroyReplacement,DerivedGameState derivedFrom){
  if(batch==null||batch.isEmpty())return state;
  Map<PlayerId,PlayerState> players=new HashMap<>(state.players());Map<UUID,CardInstance> cards=new HashMap<>(state.cardInstances());
  Set<UUID> moved=new HashSet<>();boolean playerLost=false;
  for(StateBasedAction a:batch)if(a instanceof StateBasedAction.CeaseTokenToExist x)ceaseToken(x.object(),cards,players);
  for(StateBasedAction a:batch)if(a instanceof StateBasedAction.AnnihilateCounters x){
   CardInstance c=current(cards,x.object());if(c==null)continue;Map<String,Integer> counters=new HashMap<>(c.counters());
   int n=Math.min(x.count(),Math.min(counters.getOrDefault("+1/+1",0),counters.getOrDefault("-1/-1",0)));
   put(counters,"+1/+1",counters.getOrDefault("+1/+1",0)-n);put(counters,"-1/-1",counters.getOrDefault("-1/-1",0)-n);
   cards.put(c.instanceId(),new CardInstance(c.instanceId(),c.cardDefinitionId(),c.ownerId(),c.controllerId(),c.zone(),c.tapped(),c.markedDamage(),counters,c.zoneChangeCount(),c.attachedTo(),c.battlefieldTimestamp(),c.token(),c.ownDefinitionId()));
  }
  for(StateBasedAction a:batch){
   if(a instanceof StateBasedAction.PlayerLoses){playerLost=true;continue;}
   if(a instanceof StateBasedAction.CeaseTokenToExist)continue;
   if(a instanceof StateBasedAction.LegendRuleChoiceRequired)throw new IllegalArgumentException("Legend-rule choice must be resolved by GameSettler before applying the batch");
   if(a instanceof StateBasedAction.PutPermanentIntoGraveyard x)move(x.object(),cards,players,moved,state,derivedFrom);
   if(a instanceof StateBasedAction.DestroyCreature x){
    CardInstance c=current(cards,x.object());if(c!=null&&!moved.contains(c.instanceId())){
     CardInstance replacement=destroyReplacement==null?null:destroyReplacement.apply(state,c);
     if(replacement!=null){if(!replacement.matches(c.objectReference())||replacement.zone()!=Zone.BATTLEFIELD)throw new IllegalArgumentException("Destruction replacement must preserve the current battlefield object identity");cards.put(c.instanceId(),replacement);}
     else move(x.object(),cards,players,moved,state,derivedFrom);
    }
   }
  }
  return new GameState(state.gameId(),state.revision()+1,state.turnNumber(),state.activePlayerId(),state.step(),playerLost?GameStatus.COMPLETED:state.status(),players,state.cardDefinitions(),cards,state.stack(),state.priority(),state.normalDrawPerformedThisTurn(),state.turnStartRevisions(),state.combat(),state.untilEndOfTurn(),state.scheduled());
 }
 private static void ceaseToken(CardObjectReference ref,Map<UUID,CardInstance>cards,Map<PlayerId,PlayerState>players){
  CardInstance token=cards.get(ref.instanceId());if(token==null||!token.matches(ref)||!token.token()||token.zone()==Zone.BATTLEFIELD)return;
  PlayerState owner=players.get(token.ownerId());if(owner==null)throw new IllegalStateException("Token owner is not in game");
  List<UUID> library=new ArrayList<>(owner.library()),hand=new ArrayList<>(owner.hand()),grave=new ArrayList<>(owner.graveyard()),exile=new ArrayList<>(owner.exile());
  switch(token.zone()){
   case LIBRARY -> library.remove(token.instanceId());
   case HAND -> hand.remove(token.instanceId());
   case GRAVEYARD -> grave.remove(token.instanceId());
   case EXILE -> exile.remove(token.instanceId());
   case STACK -> throw new IllegalStateException("A token card cannot occupy the stack as a physical spell");
   case BATTLEFIELD -> {return;}
  }
  players.put(owner.id(),new PlayerState(owner.id(),owner.displayName(),owner.lifeTotal(),owner.poisonCounters(),owner.manaPool(),library,hand,owner.battlefield(),grave,exile,owner.landPlaysThisTurn()));
  cards.remove(token.instanceId());
 }
 private static CardInstance current(Map<UUID,CardInstance>cards,CardObjectReference ref){CardInstance c=cards.get(ref.instanceId());return c!=null&&c.matches(ref)?c:null;}
 private static void put(Map<String,Integer>m,String k,int v){if(v==0)m.remove(k);else m.put(k,v);}
 /** Where a permanent goes when it would be put into a graveyard. */
 public static Zone graveyardOrInstead(GameState state,CardInstance permanent,DerivedCharacteristics c){
  if(state.scheduled().exileIfDies().contains(permanent.objectReference()))return Zone.EXILE;
  return c!=null&&c.isCreature()&&c.abilities().contains("returns_to_hand_if_dies")?Zone.HAND:Zone.GRAVEYARD;
 }
 /** Firestorm Phoenix is revealed and cannot be played until its owner's next turn. */
 public static CardInstance inHand(CardInstance card,DerivedCharacteristics before){
  return before!=null&&before.abilities().contains("locked_in_hand")?card.withCounters("note:locked",1):card;
 }
 private static void move(CardObjectReference ref,Map<UUID,CardInstance>cards,Map<PlayerId,PlayerState>players,Set<UUID>moved,GameState state,DerivedGameState derived){
  CardInstance c=current(cards,ref);if(c==null||c.zone()!=Zone.BATTLEFIELD||!moved.add(c.instanceId()))return;
  Zone destination=graveyardOrInstead(state,c,derived==null?null:derived.characteristics(c.instanceId()));
  if(destination!=Zone.GRAVEYARD){
   PlayerState holder=players.get(c.controllerId());List<UUID> rest=new ArrayList<>(holder.battlefield());rest.remove(c.instanceId());
   players.put(holder.id(),holder.withZones(holder.library(),holder.hand(),rest,holder.graveyard(),holder.exile(),holder.landPlaysThisTurn()));
   PlayerState receiver=players.get(c.ownerId());List<UUID> hand=new ArrayList<>(receiver.hand()),exile=new ArrayList<>(receiver.exile());
   (destination==Zone.HAND?hand:exile).add(c.instanceId());
   players.put(receiver.id(),receiver.withZones(receiver.library(),hand,receiver.battlefield(),receiver.graveyard(),exile,receiver.landPlaysThisTurn()));
   CardInstance gone=c.moveTo(destination,c.ownerId());
   cards.put(c.instanceId(),destination==Zone.HAND?inHand(gone,derived.characteristics(c.instanceId())):gone);
   return;
  }
  PlayerState controller=players.get(c.controllerId()),owner=players.get(c.ownerId());
  List<UUID> field=new ArrayList<>(controller.battlefield());field.remove(c.instanceId());List<UUID> grave=new ArrayList<>(owner.graveyard());grave.add(c.instanceId());
  if(controller.id().equals(owner.id()))players.put(owner.id(),new PlayerState(owner.id(),owner.displayName(),owner.lifeTotal(),owner.poisonCounters(),owner.manaPool(),owner.library(),owner.hand(),field,grave,owner.exile(),owner.landPlaysThisTurn()));
  else{
   players.put(controller.id(),new PlayerState(controller.id(),controller.displayName(),controller.lifeTotal(),controller.poisonCounters(),controller.manaPool(),controller.library(),controller.hand(),field,controller.graveyard(),controller.exile(),controller.landPlaysThisTurn()));
   players.put(owner.id(),new PlayerState(owner.id(),owner.displayName(),owner.lifeTotal(),owner.poisonCounters(),owner.manaPool(),owner.library(),owner.hand(),owner.battlefield(),grave,owner.exile(),owner.landPlaysThisTurn()));
  }
  cards.put(c.instanceId(),c.moveTo(Zone.GRAVEYARD,c.ownerId()));
 }
}