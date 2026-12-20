package org.osswe.mtg.network;
import org.osswe.mtg.game.PlayerId;
public record PlayerSummary(PlayerId playerId,String displayName,int lifeTotal,int poisonCounters,int handSize,int librarySize) {
 public PlayerSummary(PlayerId playerId,String displayName,int lifeTotal,int handSize,int librarySize){
  this(playerId,displayName,lifeTotal,0,handSize,librarySize);
 }
}