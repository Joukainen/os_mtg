package org.osswe.mtg.game;
import java.util.List;import java.util.function.BiFunction;import java.util.function.Function;
/**
 * Runs the priority-boundary settlement loop: project layers, apply all current SBAs,
 * repeat; only when stable may the trigger callback put waiting triggers on the stack.
 * Trigger detection itself remains the responsibility of the event/trigger subsystem.
 */
public final class GameSettler {
 private static final int MAX_ITERATIONS=256;
 private final ContinuousEffectEngine layers;private final StateBasedActionEngine sbas;
 public GameSettler(ContinuousEffectEngine layers,StateBasedActionEngine sbas){this.layers=layers;this.sbas=sbas;}
 public GameState settle(GameState initial,Function<GameState,List<ContinuousEffect>> effects,
  StateBasedActionContext context,BiFunction<GameState,CardInstance,CardInstance> destructionReplacement,
  Function<GameState,GameState> putWaitingTriggersOnStack){
  GameState state=initial;StateBasedActionContext pending=context==null?StateBasedActionContext.empty():context;
  for(int i=0;i<MAX_ITERATIONS;i++){
   DerivedGameState projected=layers.project(state,effects==null?List.of():effects.apply(state));
   List<StateBasedAction> actions=sbas.evaluate(state,projected,pending);pending=StateBasedActionContext.empty();
   if(!actions.isEmpty()){state=sbas.apply(state,actions,destructionReplacement);continue;}
   GameState withTriggers=putWaitingTriggersOnStack==null?state:putWaitingTriggersOnStack.apply(state);
   if(withTriggers==null)throw new IllegalStateException("Trigger processor returned null");
   if(withTriggers!=state){state=withTriggers;continue;}
   return state;
  }
  throw new IllegalStateException("Game did not reach a stable state after "+MAX_ITERATIONS+" SBA/trigger iterations");
 }
}