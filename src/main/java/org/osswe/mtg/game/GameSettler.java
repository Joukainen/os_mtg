package org.osswe.mtg.game;
import java.util.*;import java.util.function.BiFunction;import java.util.function.Function;import java.util.function.UnaryOperator;
/** Repeats layer projection and simultaneous SBA batches before delegating waiting-trigger placement. */
public final class GameSettler {
 private static final int MAX_ITERATIONS=256;
 private final ContinuousEffectEngine layers;private final StateBasedActionEngine sbas;
 public GameSettler(ContinuousEffectEngine layers,StateBasedActionEngine sbas){this.layers=layers;this.sbas=sbas;}
 public GameState settle(GameState initial,Function<GameState,List<ContinuousEffect>> effects,StateBasedActionContext context,
  BiFunction<GameState,CardInstance,CardInstance> destructionReplacement,Function<GameState,GameState> putWaitingTriggersOnStack){
  return settle(initial,effects,context,destructionReplacement,null,putWaitingTriggersOnStack);
 }
 public GameState settle(GameState initial,Function<GameState,List<ContinuousEffect>> effects,StateBasedActionContext context,
  BiFunction<GameState,CardInstance,CardInstance> destructionReplacement,
  Function<StateBasedAction.LegendRuleChoiceRequired,CardObjectReference> legendChoiceProvider,
  Function<GameState,GameState> putWaitingTriggersOnStack){
  return settle(initial,effects,context,destructionReplacement,legendChoiceProvider,UnaryOperator.identity(),putWaitingTriggersOnStack);
 }
 /** @param observe called after every batch of state-based actions, so that everything that happened is noticed */
 public GameState settle(GameState initial,Function<GameState,List<ContinuousEffect>> effects,StateBasedActionContext context,
  BiFunction<GameState,CardInstance,CardInstance> destructionReplacement,
  Function<StateBasedAction.LegendRuleChoiceRequired,CardObjectReference> legendChoiceProvider,UnaryOperator<GameState> observe,
  Function<GameState,GameState> putWaitingTriggersOnStack){
  GameState state=initial;if(state.status()!=GameStatus.ACTIVE)return state;StateBasedActionContext pending=context==null?StateBasedActionContext.empty():context;
  for(int i=0;i<MAX_ITERATIONS;i++){
   DerivedGameState projected=layers.project(state,effects==null?List.of():effects.apply(state));
   List<StateBasedAction> actions=new ArrayList<>(sbas.evaluate(state,projected,pending));pending=StateBasedActionContext.empty();
   boolean playerLost=actions.stream().anyMatch(StateBasedAction.PlayerLoses.class::isInstance);
   List<StateBasedAction.LegendRuleChoiceRequired> choices=actions.stream().filter(StateBasedAction.LegendRuleChoiceRequired.class::isInstance).map(StateBasedAction.LegendRuleChoiceRequired.class::cast).toList();
   if(playerLost)actions.removeIf(StateBasedAction.LegendRuleChoiceRequired.class::isInstance);
   else if(!choices.isEmpty()){
    if(legendChoiceProvider==null)throw new IllegalStateException("Legend rule requires a player choice provider");
    actions.removeIf(StateBasedAction.LegendRuleChoiceRequired.class::isInstance);
    for(var choice:choices){
     CardObjectReference keep=legendChoiceProvider.apply(choice);
     if(keep==null||!choice.permanents().contains(keep))throw new IllegalArgumentException("Legend-rule choice must identify one of the listed permanents");
     for(CardObjectReference ref:choice.permanents())if(!ref.equals(keep))actions.add(new StateBasedAction.PutPermanentIntoGraveyard(ref,"704.5j"));
    }
   }
   if(!actions.isEmpty()){state=observe.apply(sbas.apply(state,actions,destructionReplacement,projected));if(state.status()!=GameStatus.ACTIVE)return state;continue;}
   GameState withTriggers=putWaitingTriggersOnStack==null?state:putWaitingTriggersOnStack.apply(state);
   if(withTriggers==null)throw new IllegalStateException("Trigger processor returned null");
   if(withTriggers!=state){state=withTriggers;continue;}
   return state;
  }
  throw new IllegalStateException("Game did not reach a stable state after "+MAX_ITERATIONS+" SBA/trigger iterations");
 }
}