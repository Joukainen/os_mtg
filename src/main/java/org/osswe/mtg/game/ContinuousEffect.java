package org.osswe.mtg.game;
import java.util.Map; import java.util.Set; import java.util.UUID;
/** Data-driven continuous effect with timestamp and explicit dependency ordering. */
public record ContinuousEffect(UUID effectId,long timestamp,Layer layer,int sublayer,Set<CardObjectReference> affectedObjects,
 Set<UUID> dependsOnEffectIds,Operation operation,Map<String,String> values,int powerDelta,int toughnessDelta,CardObjectReference copySourceObject,boolean characteristicDefining) {
 public ContinuousEffect(UUID effectId,long timestamp,Layer layer,int sublayer,Set<CardObjectReference> affectedObjects,
  Set<UUID> dependsOnEffectIds,Operation operation,Map<String,String> values,int powerDelta,int toughnessDelta,CardObjectReference copySourceObject){
  this(effectId,timestamp,layer,sublayer,affectedObjects,dependsOnEffectIds,operation,values,powerDelta,toughnessDelta,copySourceObject,
   operation==Operation.SET_POWER_TOUGHNESS_FROM_CONTROLLED_SUBTYPE_COUNT);
 }
 public enum Layer { COPY, CONTROL, TEXT, TYPE, COLOR, ABILITY, POWER_TOUGHNESS }
 public enum Operation { COPY_CHARACTERISTICS, SET_CONTROLLER, SET_ORACLE_TEXT, ADD_SUPERTYPE, REMOVE_SUPERTYPE,
 ADD_CARD_TYPE, REMOVE_CARD_TYPE, ADD_SUBTYPE, REMOVE_SUBTYPE,
 /** The land has only this land type, and loses its printed abilities (CR 305.7). */
 SET_LAND_TYPE,
 SET_COLORS, ADD_ABILITY,
 /** A value that ends with an asterisk removes every ability key that begins like that. */
 REMOVE_ABILITY, REMOVE_ALL_ABILITIES,
 SET_POWER_TOUGHNESS, SET_POWER_TOUGHNESS_FROM_CONTROLLED_SUBTYPE_COUNT, MODIFY_POWER_TOUGHNESS, SWITCH_POWER_TOUGHNESS }
 public ContinuousEffect {
  if(effectId==null||layer==null||operation==null||timestamp<0) throw new IllegalArgumentException("Invalid continuous effect identity/layer/timestamp");
  affectedObjects=Set.copyOf(affectedObjects==null?Set.of():affectedObjects);
  dependsOnEffectIds=Set.copyOf(dependsOnEffectIds==null?Set.of():dependsOnEffectIds);
  values=Map.copyOf(values==null?Map.of():values);
  if(affectedObjects.isEmpty()) throw new IllegalArgumentException("Continuous effect must affect at least one object");
  if(layer==Layer.POWER_TOUGHNESS?(sublayer<1||sublayer>4):sublayer!=0) throw new IllegalArgumentException("Invalid layer sublayer");
  if(operation==Operation.COPY_CHARACTERISTICS?(layer!=Layer.COPY||copySourceObject==null):copySourceObject!=null) throw new IllegalArgumentException("Invalid copy-effect source/layer");
  if(operation==Operation.SET_CONTROLLER&&layer!=Layer.CONTROL) throw new IllegalArgumentException("Control changes belong in layer 2");
  if(operation==Operation.SET_ORACLE_TEXT&&layer!=Layer.TEXT) throw new IllegalArgumentException("Text changes belong in layer 3");
  if((operation==Operation.ADD_SUPERTYPE||operation==Operation.REMOVE_SUPERTYPE||operation==Operation.ADD_CARD_TYPE||operation==Operation.REMOVE_CARD_TYPE||operation==Operation.ADD_SUBTYPE||operation==Operation.REMOVE_SUBTYPE||operation==Operation.SET_LAND_TYPE)&&layer!=Layer.TYPE) throw new IllegalArgumentException("Type changes belong in layer 4");
  if(operation==Operation.SET_COLORS&&layer!=Layer.COLOR) throw new IllegalArgumentException("Color changes belong in layer 5");
  if((operation==Operation.ADD_ABILITY||operation==Operation.REMOVE_ABILITY||operation==Operation.REMOVE_ALL_ABILITIES)&&layer!=Layer.ABILITY) throw new IllegalArgumentException("Ability changes belong in layer 6");
  if((operation==Operation.SET_POWER_TOUGHNESS||operation==Operation.MODIFY_POWER_TOUGHNESS||operation==Operation.SWITCH_POWER_TOUGHNESS)&&layer!=Layer.POWER_TOUGHNESS) throw new IllegalArgumentException("P/T operations belong in layer 7");
  if(operation==Operation.SET_POWER_TOUGHNESS&&sublayer!=2) throw new IllegalArgumentException("P/T-setting effects belong in layer 7b");
  if(operation==Operation.SET_POWER_TOUGHNESS_FROM_CONTROLLED_SUBTYPE_COUNT&&(layer!=Layer.POWER_TOUGHNESS||sublayer!=1)) throw new IllegalArgumentException("Characteristic-defining P/T effects belong in layer 7a");
  if(operation==Operation.MODIFY_POWER_TOUGHNESS&&sublayer!=3) throw new IllegalArgumentException("P/T-modifying effects belong in layer 7c");
  if(operation==Operation.SWITCH_POWER_TOUGHNESS&&sublayer!=4) throw new IllegalArgumentException("P/T-switching effects belong in layer 7d");
  if(characteristicDefining&&!(layer==Layer.POWER_TOUGHNESS&&sublayer==1||layer==Layer.CONTROL||layer==Layer.TEXT||layer==Layer.TYPE||layer==Layer.COLOR||layer==Layer.ABILITY)) throw new IllegalArgumentException("Characteristic-defining effects must be in layer 2-6 or layer 7a");
  if(layer==Layer.POWER_TOUGHNESS&&sublayer==1&&!characteristicDefining) throw new IllegalArgumentException("Layer 7a effects must be characteristic-defining");
 }
}