package org.osswe.mtg.game;
import org.osswe.mtg.card.CardDefinition;
import java.util.*;
/** Pure layer projection. Recomputed from printed/base characteristics on every call. */
public final class ContinuousEffectEngine {
 public DerivedGameState project(GameState state,List<ContinuousEffect> effects) {
  Map<UUID,DerivedCharacteristics> base=new HashMap<>();
  for(CardInstance card:state.cardInstances().values()) {
   CardDefinition d=state.cardDefinitions().get(card.cardDefinitionId()); if(d!=null) base.put(card.instanceId(),base(card,d));
  }
  Map<UUID,DerivedCharacteristics> out=new HashMap<>(base);
  List<ContinuousEffect> ordered=order(effects==null?List.of():effects);
  for(ContinuousEffect e:ordered) if(e.layer()==ContinuousEffect.Layer.COPY) apply(e,out,base);
  for(ContinuousEffect.Layer l:ContinuousEffect.Layer.values()) if(l!=ContinuousEffect.Layer.COPY)
   for(ContinuousEffect e:ordered) if(e.layer()==l) apply(e,out,base);
  return new DerivedGameState(out);
 }
 private static DerivedCharacteristics base(CardInstance c,CardDefinition d) {
  String[] halves=d.typeLine().split("\\s+[—–-]\\s+",2);
  Set<String> supers=new LinkedHashSet<>(),types=new LinkedHashSet<>(),subs=new LinkedHashSet<>();
  if(halves.length>0) for(String t:halves[0].trim().split("\\s+")) if(!t.isBlank()) {if(Set.of("Legendary","Basic","Snow","World").contains(t))supers.add(t);else types.add(t);}
  if(halves.length>1) for(String t:halves[1].trim().split("\\s+")) if(!t.isBlank())subs.add(t);
  return new DerivedCharacteristics(c.controllerId(),supers,types,subs,d.colors(),Set.of(),number(d.power()),number(d.toughness()),d.oracleText());
 }
 private static Integer number(String s){return s!=null&&s.matches("-?\\d+")?Integer.valueOf(s):null;}
 private static List<ContinuousEffect> order(List<ContinuousEffect> effects) {
  Map<UUID,ContinuousEffect> ids=new HashMap<>(); for(var e:effects)if(ids.put(e.effectId(),e)!=null)throw new IllegalArgumentException("Duplicate effect id");
  List<ContinuousEffect> remaining=new ArrayList<>(effects),result=new ArrayList<>(); remaining.sort(Comparator.comparingLong(ContinuousEffect::timestamp).thenComparing(e->e.effectId().toString()));
  Set<UUID> done=new HashSet<>(); while(!remaining.isEmpty()) {
   ContinuousEffect next=remaining.stream().filter(e->e.dependsOnEffectIds().stream().allMatch(id->!ids.containsKey(id)||done.contains(id))).findFirst().orElseThrow(()->new IllegalArgumentException("Cyclic continuous-effect dependency"));
   result.add(next);done.add(next.effectId());remaining.remove(next);
  } return result;
 }
 private static void apply(ContinuousEffect e,Map<UUID,DerivedCharacteristics> out,Map<UUID,DerivedCharacteristics> base) {
  DerivedCharacteristics source=e.copySourceObjectId()==null?null:base.get(e.copySourceObjectId());
  for(UUID id:e.affectedObjectIds()) {
   DerivedCharacteristics c=out.get(id);if(c==null)continue;Map<String,String> v=e.values();
   switch(e.operation()) {
    case COPY_CHARACTERISTICS -> {if(source!=null)out.put(id,new DerivedCharacteristics(c.controllerId(),source.supertypes(),source.cardTypes(),source.subtypes(),source.colors(),source.abilities(),source.power(),source.toughness(),source.oracleText()));}
    case SET_CONTROLLER -> out.put(id,with(c,new PlayerId(UUID.fromString(req(v,"controllerId"))),null,null,null,null,null,null,null));
    case SET_ORACLE_TEXT -> out.put(id,with(c,null,null,null,null,null,null,null,req(v,"text")));
    case ADD_SUPERTYPE,REMOVE_SUPERTYPE,ADD_CARD_TYPE,REMOVE_CARD_TYPE,ADD_SUBTYPE,REMOVE_SUBTYPE,ADD_ABILITY,REMOVE_ABILITY -> out.put(id,change(c,e.operation(),req(v,"value")));
    case SET_COLORS -> out.put(id,with(c,null,null,null,null,split(v.get("values")),null,null,null));
    case SET_POWER_TOUGHNESS -> out.put(id,with(c,null,null,null,null,null,number(req(v,"power")),number(req(v,"toughness")),null));
    case MODIFY_POWER_TOUGHNESS -> out.put(id,with(c,null,null,null,null,null,plus(c.power(),e.powerDelta()),plus(c.toughness(),e.toughnessDelta()),null));
    case SWITCH_POWER_TOUGHNESS -> out.put(id,with(c,null,null,null,null,null,c.toughness(),c.power(),null));
   }
  }
 }
 private static Integer plus(Integer n,int d){return n==null?null:Math.addExact(n,d);}
 private static String req(Map<String,String> m,String k){String v=m.get(k);if(v==null||v.isBlank())throw new IllegalArgumentException("Missing effect value "+k);return v;}
 private static Set<String> split(String s){if(s==null||s.isBlank())return Set.of();Set<String> r=new HashSet<>();for(String x:s.split(","))if(!x.isBlank())r.add(x.trim());return Set.copyOf(r);}
 private static DerivedCharacteristics change(DerivedCharacteristics c,ContinuousEffect.Operation op,String v) {
  Set<String> a,b,d,f; boolean add=op.name().startsWith("ADD_");
  switch(op) {
   case ADD_SUPERTYPE,REMOVE_SUPERTYPE -> {a=new HashSet<>(c.supertypes());a=edit(a,v,add);return with(c,null,a,null,null,null,null,null,null);}
   case ADD_CARD_TYPE,REMOVE_CARD_TYPE -> {a=new HashSet<>(c.cardTypes());a=edit(a,v,add);return with(c,null,null,a,null,null,null,null,null);}
   case ADD_SUBTYPE,REMOVE_SUBTYPE -> {a=new HashSet<>(c.subtypes());a=edit(a,v,add);return with(c,null,null,null,a,null,null,null,null);}
   default -> {a=new HashSet<>(c.abilities());a=edit(a,v,add);return with(c,null,null,null,null,null,null,a,null);}
  }
 }
 private static Set<String> edit(Set<String>s,String v,boolean add){if(add)s.add(v);else s.remove(v);return s;}
 private static DerivedCharacteristics with(DerivedCharacteristics c,PlayerId controller,Set<String> supertypes,Set<String> types,Set<String> subtypes,Set<String> colors,Integer power,Integer toughness,Set<String> abilities,String text) {
  return new DerivedCharacteristics(controller==null?c.controllerId():controller,supertypes==null?c.supertypes():supertypes,types==null?c.cardTypes():types,subtypes==null?c.subtypes():subtypes,colors==null?c.colors():colors,abilities==null?c.abilities():abilities,power==null?c.power():power,toughness==null?c.toughness():toughness,text==null?c.oracleText():text);
 }
}