package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/** Rules that only one card, or a very small group of cards, has. The amount of the step {@code unique} is the name used here. */
final class UniqueEffects {
    private final Effects effects;
    private final RandomGenerator random;
    private final Function<GameState, DerivedGameState> project;

    UniqueEffects(Effects effects, RandomGenerator random, Function<GameState, DerivedGameState> project) {
        this.effects = effects;
        this.random = random;
        this.project = project;
    }

    /** @param about what the filter of the step names */
    GameState apply(GameState state, DerivedGameState derived, StackObject object, SpellAbility step, List<UUID> about, List<EngineEvent> events) {
        return switch (step.amount()) {
            // Clone-like: the source becomes a copy of the target.
            case "copy_again" -> about.isEmpty() ? state : PausedEffects.copy(state, Amounts.source(object), about.getFirst());
            default -> throw new IllegalStateException("Unknown effect: " + step.amount());
        };
    }
}
