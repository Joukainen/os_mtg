package org.osswe.mtg.game;
import java.util.Set;
/** Calculated characteristics; never persisted back onto a card instance. */
public record DerivedCharacteristics(PlayerId controllerId, Set<String> supertypes, Set<String> cardTypes,
 Set<String> subtypes, Set<String> colors, Set<String> abilities, Integer power, Integer toughness, String oracleText) {
 public DerivedCharacteristics { supertypes=Set.copyOf(supertypes); cardTypes=Set.copyOf(cardTypes); subtypes=Set.copyOf(subtypes); colors=Set.copyOf(colors); abilities=Set.copyOf(abilities); oracleText=oracleText==null?"":oracleText; }
 public boolean isCreature(){return cardTypes.contains("Creature");}
}