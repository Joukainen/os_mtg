package org.osswe.mtg.game;
import java.util.Set;
/** Facts that exist only between checks; a failed draw cannot be inferred from the resulting GameState. */
public record StateBasedActionContext(Set<PlayerId> attemptedDrawFromEmptyLibrary) {
 public StateBasedActionContext { attemptedDrawFromEmptyLibrary=Set.copyOf(attemptedDrawFromEmptyLibrary==null?Set.of():attemptedDrawFromEmptyLibrary); }
 public static StateBasedActionContext empty(){return new StateBasedActionContext(Set.of());}
}