package org.osswe.mtg.game;
import java.util.Map; import java.util.UUID;
/** Immutable projection of the characteristics of all card objects. */
public record DerivedGameState(Map<UUID,DerivedCharacteristics> objects) {
 public DerivedGameState { objects=Map.copyOf(objects); }
 public DerivedCharacteristics characteristics(UUID id){return objects.get(id);}
}