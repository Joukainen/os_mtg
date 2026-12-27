package org.osswe.mtg.game;
import org.osswe.mtg.card.CardDefinition;
import java.util.*;
/** Pure projection of characteristics through layers 1-7. */
public final class ContinuousEffectEngine {
 /** Land types that a land loses when it becomes another type. */
 public static final Set<String> LAND_TYPES=Set.of("Plains","Island","Swamp","Mountain","Forest","Desert","Urza's","Mine","Power-Plant","Tower","Lair");
 private record Types(CardDefinition definition,Set<String> supertypes,Set<String> types,Set<String> subtypes){}
 /** Type lines are read once for each card, because the table is projected very often. */
 private static final Map<UUID,Types> TYPES=new java.util.concurrent.ConcurrentHashMap<>();
 public DerivedGameState project(GameState state,List<ContinuousEffect> effects) {
  List<ContinuousEffect> activeEffects=effects==null?List.of():List.copyOf(effects);
  Map<UUID,ContinuousEffect> effectById=new HashMap<>();
  for(ContinuousEffect effect:activeEffects)if(effectById.put(effect.effectId(),effect)!=null)throw new IllegalArgumentException("Duplicate continuous effect id");
  for(ContinuousEffect effect:activeEffects)for(UUID dependency:effect.dependsOnEffectIds()){
   ContinuousEffect prerequisite=effectById.get(dependency);
   if(prerequisite==null)throw new IllegalArgumentException("Unknown continuous-effect dependency: "+dependency);
   if(prerequisite.layer()!=effect.layer()||prerequisite.sublayer()!=effect.sublayer())
    throw new IllegalArgumentException("Continuous-effect dependencies must be in the same layer and sublayer");
  }
  Map<UUID,DerivedCharacteristics> base=new HashMap<>();
  for(CardInstance card:state.cardInstances().values()){CardDefinition d=state.cardDefinitions().get(card.cardDefinitionId());if(d!=null)base.put(card.instanceId(),base(card,d));}
  Map<UUID,DerivedCharacteristics> out=new HashMap<>(base);
  for(ContinuousEffect.Layer layer:ContinuousEffect.Layer.values()){
   List<ContinuousEffect> group=activeEffects.stream().filter(e->e.layer()==layer).toList();
   if(layer==ContinuousEffect.Layer.POWER_TOUGHNESS){
    for(int sub=1;sub<=4;sub++){
     final int currentSub=sub;
     for(ContinuousEffect e:orderGroup(group.stream().filter(x->x.sublayer()==currentSub).toList()))apply(e,out,base,state);
     if(sub==3)applyPlusMinusCounters(state,out);
    }
   } else for(ContinuousEffect e:orderGroup(group))apply(e,out,base,state);
  }
  return new DerivedGameState(out);
 }
 private static DerivedCharacteristics base(CardInstance c,CardDefinition d){
  Types known=TYPES.get(d.oracleId());
  if(known==null||known.definition()!=d){if(TYPES.size()>5000)TYPES.clear();known=read(d);TYPES.put(d.oracleId(),known);}
  return new DerivedCharacteristics(c.controllerId(),d.name(),d.manaCost(),known.supertypes(),known.types(),known.subtypes(),d.colors(),d.abilities(),number(d.power()),number(d.toughness()),d.oracleText());
 }
 private static Types read(CardDefinition d){
  String[] halves=d.typeLine().split("\\s+[—–-]\\s+",2);Set<String>s=new LinkedHashSet<>(),t=new LinkedHashSet<>(),u=new LinkedHashSet<>();
  if(halves.length>0)for(String x:halves[0].trim().split("\\s+"))if(!x.isBlank()){if(Set.of("Legendary","Basic","Snow","World").contains(x))s.add(x);else t.add(x);}
  if(halves.length>1)for(String x:halves[1].trim().split("\\s+"))if(!x.isBlank())u.add(x);
  return new Types(d,Set.copyOf(s),Set.copyOf(t),Set.copyOf(u));
 }
 private static Integer number(String s){return s!=null&&s.matches("-?\\d+")?Integer.valueOf(s):null;}
 private static List<ContinuousEffect> orderGroup(List<ContinuousEffect> effects){
  Map<UUID,ContinuousEffect> ids=new HashMap<>();for(var e:effects)if(ids.put(e.effectId(),e)!=null)throw new IllegalArgumentException("Duplicate continuous effect id");
  List<ContinuousEffect> remaining=new ArrayList<>(effects),result=new ArrayList<>();remaining.sort(Comparator.comparing((ContinuousEffect e)->!e.characteristicDefining()).thenComparingLong(ContinuousEffect::timestamp).thenComparing(e->e.effectId().toString()));
  Set<UUID> done=new HashSet<>();
  while(!remaining.isEmpty()){
   ContinuousEffect next=remaining.stream().filter(e->e.dependsOnEffectIds().stream().allMatch(id->!ids.containsKey(id)||done.contains(id))).findFirst().orElse(null);
   // CR 613.8b: if dependencies form a loop, ignore the loop and use timestamp order.
   if(next==null)next=remaining.getFirst();
   result.add(next);done.add(next.effectId());remaining.remove(next);
  }return result;
 }
 private static void apply(ContinuousEffect e,Map<UUID,DerivedCharacteristics> out,Map<UUID,DerivedCharacteristics> base,GameState state){
  DerivedCharacteristics source=copySource(e,out,state);
  for(CardObjectReference target:e.affectedObjects()){
   CardInstance targetCard=state.cardInstances().get(target.instanceId());
   if(targetCard==null||!targetCard.matches(target))continue;
   UUID id=target.instanceId();
   DerivedCharacteristics c=out.get(id);if(c==null)continue;Map<String,String>v=e.values();
   switch(e.operation()){
    case COPY_CHARACTERISTICS->{if(source!=null)out.put(id,new DerivedCharacteristics(c.controllerId(),source.name(),source.manaCost(),source.supertypes(),source.cardTypes(),source.subtypes(),source.colors(),source.abilities(),source.power(),source.toughness(),source.oracleText()));}
    case SET_CONTROLLER->out.put(id,new DerivedCharacteristics(new PlayerId(UUID.fromString(req(v,"controllerId"))),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),c.abilities(),c.power(),c.toughness(),c.oracleText()));
    case SET_ORACLE_TEXT->out.put(id,new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),c.abilities(),c.power(),c.toughness(),req(v,"text")));
    case ADD_SUPERTYPE,REMOVE_SUPERTYPE,ADD_CARD_TYPE,REMOVE_CARD_TYPE,ADD_SUBTYPE,REMOVE_SUBTYPE,ADD_ABILITY,REMOVE_ABILITY->out.put(id,change(c,e.operation(),req(v,"value")));
    case SET_LAND_TYPE->{Set<String> kept=new HashSet<>(c.subtypes());kept.removeAll(LAND_TYPES);kept.add(req(v,"value"));out.put(id,new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),kept,c.colors(),Set.of(),c.power(),c.toughness(),c.oracleText()));}
    case REMOVE_ALL_ABILITIES->out.put(id,new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),Set.of(),c.power(),c.toughness(),c.oracleText()));
    case SET_COLORS->out.put(id,new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),split(v.get("values")),c.abilities(),c.power(),c.toughness(),c.oracleText()));
    case SET_POWER_TOUGHNESS->out.put(id,new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),c.abilities(),v.containsKey("power")?number(v.get("power")):c.power(),v.containsKey("toughness")?number(v.get("toughness")):c.toughness(),c.oracleText()));
    case SET_POWER_TOUGHNESS_FROM_CONTROLLED_SUBTYPE_COUNT->{String subtype=req(v,"subtype");int count=0;for(CardInstance candidate:state.cardInstances().values()){DerivedCharacteristics d=out.get(candidate.instanceId());if(candidate.zone()==Zone.BATTLEFIELD&&d!=null&&d.controllerId().equals(c.controllerId())&&d.cardTypes().contains("Land")&&d.subtypes().contains(subtype))count++;}out.put(id,new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),c.abilities(),count,count,c.oracleText()));}
    case MODIFY_POWER_TOUGHNESS->out.put(id,new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),c.abilities(),plus(c.power(),e.powerDelta()),plus(c.toughness(),e.toughnessDelta()),c.oracleText()));
    case SWITCH_POWER_TOUGHNESS->out.put(id,new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),c.abilities(),c.toughness(),c.power(),c.oracleText()));
   }
  }
 }
 private static DerivedCharacteristics copySource(ContinuousEffect effect,Map<UUID,DerivedCharacteristics> out,GameState state){
  CardObjectReference ref=effect.copySourceObject();if(ref==null)return null;
  CardInstance source=state.cardInstances().get(ref.instanceId());
  return source!=null&&source.matches(ref)?out.get(ref.instanceId()):null;
 }
 private static void applyPlusMinusCounters(GameState state,Map<UUID,DerivedCharacteristics> out){
  for(CardInstance card:state.cardInstances().values()){
   if(card.zone()!=Zone.BATTLEFIELD)continue;
   DerivedCharacteristics c=out.get(card.instanceId());if(c==null||c.power()==null||c.toughness()==null)continue;
   int power=0,toughness=0;
   for(var counter:card.counters().entrySet())if(counter.getKey().matches("[+-]\\d+/[+-]\\d+")){
    String[] size=counter.getKey().split("/");power+=counter.getValue()*Integer.parseInt(size[0]);toughness+=counter.getValue()*Integer.parseInt(size[1]);
   }
   if(power!=0||toughness!=0)out.put(card.instanceId(),new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),c.abilities(),Math.addExact(c.power(),power),Math.addExact(c.toughness(),toughness),c.oracleText()));
  }
 }
 private static Integer plus(Integer n,int d){return n==null?null:Math.addExact(n,d);}
 private static String req(Map<String,String>m,String k){String v=m.get(k);if(v==null||v.isBlank())throw new IllegalArgumentException("Missing effect value "+k);return v;}
 private static Set<String>split(String s){if(s==null||s.isBlank())return Set.of();Set<String>r=new HashSet<>();for(String x:s.split(","))if(!x.isBlank())r.add(x.trim());return Set.copyOf(r);}
 private static DerivedCharacteristics change(DerivedCharacteristics c,ContinuousEffect.Operation op,String value){
  boolean add=op.name().startsWith("ADD_");Set<String>s;
  switch(op){
   case ADD_SUPERTYPE,REMOVE_SUPERTYPE->{s=new HashSet<>(c.supertypes());edit(s,value,add);return new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),s,c.cardTypes(),c.subtypes(),c.colors(),c.abilities(),c.power(),c.toughness(),c.oracleText());}
   case ADD_CARD_TYPE,REMOVE_CARD_TYPE->{s=new HashSet<>(c.cardTypes());edit(s,value,add);return new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),s,c.subtypes(),c.colors(),c.abilities(),c.power(),c.toughness(),c.oracleText());}
   case ADD_SUBTYPE,REMOVE_SUBTYPE->{s=new HashSet<>(c.subtypes());edit(s,value,add);return new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),s,c.colors(),c.abilities(),c.power(),c.toughness(),c.oracleText());}
   default->{s=new HashSet<>(c.abilities());edit(s,value,add);return new DerivedCharacteristics(c.controllerId(),c.name(),c.manaCost(),c.supertypes(),c.cardTypes(),c.subtypes(),c.colors(),s,c.power(),c.toughness(),c.oracleText());}
  }
 }
 private static void edit(Set<String>s,String v,boolean add){if(add)s.add(v);else if(v.endsWith("*"))s.removeIf(x->x.startsWith(v.substring(0,v.length()-1)));else s.remove(v);}
}