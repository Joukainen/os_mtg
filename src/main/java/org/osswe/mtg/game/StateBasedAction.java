package org.osswe.mtg.game;
/** Actions identified from one and the same pre-action game snapshot. */
public sealed interface StateBasedAction permits StateBasedAction.PlayerLoses,StateBasedAction.PutCreatureIntoGraveyard,StateBasedAction.DestroyCreature,StateBasedAction.AnnihilateCounters {
 record PlayerLoses(PlayerId playerId,String rule) implements StateBasedAction {}
 record PutCreatureIntoGraveyard(CardObjectReference object,String rule) implements StateBasedAction {}
 /** Destruction is distinct: regeneration/replacement effects can replace it. */
 record DestroyCreature(CardObjectReference object,String rule) implements StateBasedAction {}
 record AnnihilateCounters(CardObjectReference object,int count) implements StateBasedAction {}
}