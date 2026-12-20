package org.osswe.mtg.game;
import java.util.List;
/** Actions identified from one and the same pre-action game snapshot. */
public sealed interface StateBasedAction permits StateBasedAction.PlayerLoses,StateBasedAction.PutPermanentIntoGraveyard,
 StateBasedAction.DestroyCreature,StateBasedAction.AnnihilateCounters,StateBasedAction.LegendRuleChoiceRequired,StateBasedAction.CeaseTokenToExist {
 record PlayerLoses(PlayerId playerId,String rule) implements StateBasedAction {
  public PlayerLoses {if(playerId==null||rule==null||rule.isBlank())throw new IllegalArgumentException("Player loss requires player and rule");}
 }
 record PutPermanentIntoGraveyard(CardObjectReference object,String rule) implements StateBasedAction {
  public PutPermanentIntoGraveyard {if(object==null||rule==null||rule.isBlank())throw new IllegalArgumentException("Graveyard action requires object and rule");}
 }
 /** Destruction is distinct because regeneration/replacement effects can replace it. */
 record DestroyCreature(CardObjectReference object,String rule) implements StateBasedAction {
  public DestroyCreature {if(object==null||rule==null||rule.isBlank())throw new IllegalArgumentException("Destroy action requires object and rule");}
 }
 record CeaseTokenToExist(CardObjectReference object) implements StateBasedAction {
  public CeaseTokenToExist {if(object==null)throw new IllegalArgumentException("Token action requires an object reference");}
 }
 record AnnihilateCounters(CardObjectReference object,int count) implements StateBasedAction {
  public AnnihilateCounters {if(object==null||count<1)throw new IllegalArgumentException("Counter annihilation requires object and positive count");}
 }
 /** The controller must choose one permanent to keep; all other listed objects are put into owners' graveyards. */
 record LegendRuleChoiceRequired(PlayerId controllerId,String name,List<CardObjectReference> permanents) implements StateBasedAction {
  public LegendRuleChoiceRequired {if(controllerId==null||name==null||name.isBlank())throw new IllegalArgumentException("Legend choice requires controller and name");permanents=List.copyOf(permanents);if(permanents.size()<2)throw new IllegalArgumentException("Legend rule needs at least two permanents");}
 }
}