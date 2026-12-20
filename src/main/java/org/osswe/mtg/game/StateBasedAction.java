package org.osswe.mtg.game;
import java.util.List;
/** Actions identified from one and the same pre-action game snapshot. */
public sealed interface StateBasedAction permits StateBasedAction.PlayerLoses,StateBasedAction.PutPermanentIntoGraveyard,
 StateBasedAction.DestroyCreature,StateBasedAction.AnnihilateCounters,StateBasedAction.LegendRuleChoiceRequired {
 record PlayerLoses(PlayerId playerId,String rule) implements StateBasedAction {}
 record PutPermanentIntoGraveyard(CardObjectReference object,String rule) implements StateBasedAction {}
 /** Destruction is distinct because regeneration/replacement effects can replace it. */
 record DestroyCreature(CardObjectReference object,String rule) implements StateBasedAction {}
 record AnnihilateCounters(CardObjectReference object,int count) implements StateBasedAction {}
 /** The controller must choose one permanent to keep; all other listed objects are put into graveyards. */
 record LegendRuleChoiceRequired(PlayerId controllerId,String name,List<CardObjectReference> permanents) implements StateBasedAction {
  public LegendRuleChoiceRequired {permanents=List.copyOf(permanents);if(permanents.size()<2)throw new IllegalArgumentException("Legend rule needs at least two permanents");}
 }
}