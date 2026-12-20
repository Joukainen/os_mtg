package org.osswe.mtg.game;
import org.osswe.mtg.card.ManaCost;
import java.util.Set;
/** Calculated characteristics, including copiable values; never persisted onto a card instance. */
public record DerivedCharacteristics(PlayerId controllerId,String name,ManaCost manaCost,
 Set<String> supertypes,Set<String> cardTypes,Set<String> subtypes,Set<String> colors,Set<String> abilities,
 Integer power,Integer toughness,String oracleText) {
 public DerivedCharacteristics {
  if(controllerId==null||name==null||manaCost==null)throw new IllegalArgumentException("Controller and copiable identity characteristics are required");
  supertypes=Set.copyOf(supertypes);cardTypes=Set.copyOf(cardTypes);subtypes=Set.copyOf(subtypes);colors=Set.copyOf(colors);abilities=Set.copyOf(abilities);oracleText=oracleText==null?"":oracleText;
 }
 public boolean isCreature(){return cardTypes.contains("Creature");}
 public boolean isLand(){return cardTypes.contains("Land");}
}