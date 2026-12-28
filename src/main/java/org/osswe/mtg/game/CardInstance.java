package org.osswe.mtg.game;
import java.util.Map;import java.util.Objects;import java.util.UUID;
/** Card or token game object; (instanceId, zoneChangeCount) identifies its current incarnation.
 * @param ownDefinitionId the card itself, while this permanent is a copy of another card; otherwise null */
public record CardInstance(UUID instanceId,UUID cardDefinitionId,PlayerId ownerId,PlayerId controllerId,
 Zone zone,boolean tapped,int markedDamage,Map<String,Integer> counters,long zoneChangeCount,
 CardObjectReference attachedTo,long battlefieldTimestamp,boolean token,UUID ownDefinitionId) {
 /** An object that is not a copy of another one. */
 public CardInstance(UUID instanceId,UUID cardDefinitionId,PlayerId ownerId,PlayerId controllerId,
  Zone zone,boolean tapped,int markedDamage,Map<String,Integer> counters,long zoneChangeCount,
  CardObjectReference attachedTo,long battlefieldTimestamp,boolean token){
  this(instanceId,cardDefinitionId,ownerId,controllerId,zone,tapped,markedDamage,counters,zoneChangeCount,attachedTo,battlefieldTimestamp,token,null);
 }
 public CardInstance(UUID instanceId,UUID cardDefinitionId,PlayerId ownerId,PlayerId controllerId,Zone zone,
  boolean tapped,int markedDamage,Map<String,Integer> counters,long zoneChangeCount,CardObjectReference attachedTo,long battlefieldTimestamp){
  this(instanceId,cardDefinitionId,ownerId,controllerId,zone,tapped,markedDamage,counters,zoneChangeCount,attachedTo,battlefieldTimestamp,false);
 }
 public CardInstance(UUID instanceId,UUID cardDefinitionId,PlayerId ownerId,PlayerId controllerId,Zone zone,
  boolean tapped,int markedDamage,Map<String,Integer> counters,long zoneChangeCount){
  this(instanceId,cardDefinitionId,ownerId,controllerId,zone,tapped,markedDamage,counters,zoneChangeCount,null,0,false);
 }
 public CardInstance(UUID instanceId,UUID cardDefinitionId,PlayerId ownerId,PlayerId controllerId,Zone zone,
  boolean tapped,int markedDamage,Map<String,Integer> counters){
  this(instanceId,cardDefinitionId,ownerId,controllerId,zone,tapped,markedDamage,counters,0,null,0,false);
 }
 public CardInstance {
  Objects.requireNonNull(instanceId,"instanceId is required");Objects.requireNonNull(cardDefinitionId,"cardDefinitionId is required");
  Objects.requireNonNull(ownerId,"ownerId is required");Objects.requireNonNull(controllerId,"controllerId is required");Objects.requireNonNull(zone,"zone is required");
  if(markedDamage<0||zoneChangeCount<0||battlefieldTimestamp<0)throw new IllegalArgumentException("Damage and timestamps cannot be negative");
  counters=Map.copyOf(counters==null?Map.of():counters);
  if(counters.values().stream().anyMatch(v->v==null||v<0))throw new IllegalArgumentException("Counter values cannot be negative or null");
  if(zone!=Zone.BATTLEFIELD&&(attachedTo!=null||battlefieldTimestamp!=0||tapped))throw new IllegalArgumentException("Only battlefield permanents can be tapped, attached, or have battlefield timestamps");
 }
 public static CardInstance token(UUID instanceId,UUID definitionId,PlayerId ownerId,PlayerId controllerId,long battlefieldTimestamp){
  return new CardInstance(instanceId,definitionId,ownerId,controllerId,Zone.BATTLEFIELD,false,0,Map.of(),0,null,battlefieldTimestamp,true);
 }
 public CardObjectReference objectReference(){return new CardObjectReference(instanceId,zoneChangeCount);}
 public boolean matches(CardObjectReference ref){return ref!=null&&instanceId.equals(ref.instanceId())&&zoneChangeCount==ref.zoneChangeCount();}
 /** Set on a creature that was cast face down with Illusionary Mask. Its definition is then not the card's own. */
 public static final String FACE_DOWN="note:masked";
 public boolean isFaceDown(){return counters(FACE_DOWN)>0;}
 /** The card itself, with everything that has happened to the permanent (CR 708.8). */
 public CardInstance turnedUp(){
  if(!isFaceDown())return this;
  Map<String,Integer> all=new java.util.HashMap<>(counters);all.remove(FACE_DOWN);
  return new CardInstance(instanceId,ownDefinitionId,ownerId,controllerId,zone,tapped,markedDamage,all,zoneChangeCount,attachedTo,battlefieldTimestamp,token,null);
 }
 /** A face-down creature that would become tapped is turned face up. */
 public CardInstance withTapped(boolean newTapped){return newTapped&&!tapped?turnedUp().enteringTapped(true):enteringTapped(newTapped);}
 /** Without becoming tapped, for a permanent that enters that way. */
 public CardInstance enteringTapped(boolean newTapped){
  if(zone!=Zone.BATTLEFIELD)throw new IllegalStateException("Only a battlefield permanent can be tapped or untapped");
  if(tapped==newTapped)return this;
  return new CardInstance(instanceId,cardDefinitionId,ownerId,controllerId,zone,newTapped,markedDamage,counters,zoneChangeCount,attachedTo,battlefieldTimestamp,token,ownDefinitionId);
 }
 public CardInstance withMarkedDamage(int newMarkedDamage){
  if(markedDamage==newMarkedDamage)return this;
  return new CardInstance(instanceId,cardDefinitionId,ownerId,controllerId,zone,tapped,newMarkedDamage,counters,zoneChangeCount,attachedTo,battlefieldTimestamp,token,ownDefinitionId);
 }
 /** Zero removes the counters of that kind. A kind that begins with "note:" is something the permanent remembers. */
 public CardInstance withCounters(String kind,int amount){
  Map<String,Integer> all=new java.util.HashMap<>(counters);
  if(amount<=0)all.remove(kind);else all.put(kind,amount);
  return new CardInstance(instanceId,cardDefinitionId,ownerId,controllerId,zone,tapped,markedDamage,all,zoneChangeCount,attachedTo,battlefieldTimestamp,token,ownDefinitionId);
 }
 public int counters(String kind){return counters.getOrDefault(kind,0);}
 /** The timestamp is new, because the new controller has not controlled it since their turn began (CR 302.6). */
 public CardInstance withController(PlayerId newController,long timestamp){
  if(zone!=Zone.BATTLEFIELD)throw new IllegalStateException("Only a battlefield permanent can change controller");
  return new CardInstance(instanceId,cardDefinitionId,ownerId,newController,zone,tapped,markedDamage,counters,zoneChangeCount,attachedTo,timestamp,token,ownDefinitionId);
 }
 public CardInstance attachTo(CardObjectReference target){return attachTo(target,battlefieldTimestamp);}
 public CardInstance attachTo(CardObjectReference target,long timestamp){
  if(zone!=Zone.BATTLEFIELD)throw new IllegalStateException("Only a battlefield permanent can be attached");
  if(timestamp<0)throw new IllegalArgumentException("timestamp cannot be negative");
  return new CardInstance(instanceId,cardDefinitionId,ownerId,controllerId,zone,tapped,markedDamage,counters,zoneChangeCount,target,timestamp,token,ownDefinitionId);
 }
 public CardInstance moveTo(Zone destination,PlayerId newController){
  if(zone!=Zone.BATTLEFIELD&&destination==Zone.BATTLEFIELD)throw new IllegalStateException("Entering the battlefield requires an explicit timestamp");
  return moveTo(destination,newController,battlefieldTimestamp);
 }
 public CardInstance moveTo(Zone destination,PlayerId newController,long timestamp){
  Objects.requireNonNull(destination,"destination is required");if(timestamp<0)throw new IllegalArgumentException("timestamp cannot be negative");
  PlayerId controller=newController==null?controllerId:newController;boolean changed=zone!=destination;
  boolean remains=zone==Zone.BATTLEFIELD&&destination==Zone.BATTLEFIELD;
  long nextTimestamp=destination==Zone.BATTLEFIELD?(remains?battlefieldTimestamp:timestamp):0;
  boolean keepsText=remains||zone==Zone.STACK&&destination==Zone.BATTLEFIELD;
  UUID definition=keepsText||ownDefinitionId==null?cardDefinitionId:ownDefinitionId;
  return new CardInstance(instanceId,definition,ownerId,controller,destination,remains&&tapped,remains?markedDamage:0,
   remains?counters:keepsText?textNotes():Map.of(),zoneChangeCount+(changed?1:0),remains?attachedTo:null,nextTimestamp,token,keepsText?ownDefinitionId:null);
 }
 /** What a spell with changed text, or that is face down, remembers also as the permanent it becomes. */
 private Map<String,Integer> textNotes(){
  Map<String,Integer> notes=new java.util.HashMap<>(counters);notes.keySet().removeIf(kind->!kind.startsWith("note:text")&&!kind.equals(FACE_DOWN));return notes;
 }
 /** Makes this permanent a copy, until it leaves the battlefield. A spell can have its text changed, also for the permanent it becomes. */
 public CardInstance asCopy(UUID definitionId){
  if(zone!=Zone.BATTLEFIELD&&zone!=Zone.STACK)throw new IllegalStateException("Only a battlefield permanent can be a copy");
  return showing(definitionId);
 }
 /** The same card with other characteristics, until it moves to another zone. */
 CardInstance showing(UUID definitionId){
  return new CardInstance(instanceId,definitionId,ownerId,controllerId,zone,tapped,markedDamage,counters,zoneChangeCount,attachedTo,battlefieldTimestamp,token,
   ownDefinitionId==null?cardDefinitionId:ownDefinitionId);
 }
}
