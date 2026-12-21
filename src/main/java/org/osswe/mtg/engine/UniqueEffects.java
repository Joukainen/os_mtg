package org.osswe.mtg.engine;

import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.Shield;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
        PlayerId you = object.controllerId();
        UUID source = Amounts.source(object);
        return switch (step.amount()) {
            // Vesuvan Doppelganger becomes a copy of the target.
            case "copy_again" -> about.isEmpty() || object.source() == null || !state.cardInstances().get(source).matches(object.source().object())
                    ? state : PausedEffects.copy(state, source, about.getFirst(), false);
            // Mirror Universe
            case "exchange_life" -> {
                if (about.isEmpty()) yield state;
                PlayerState one = state.players().get(you), two = state.players().get(new PlayerId(about.getFirst()));
                yield Zones.withPlayer(Zones.withPlayer(state, one.withLifeTotal(two.lifeTotal())), two.withLifeTotal(one.lifeTotal()));
            }
            // Martyr's Cry: "For each creature exiled this way, its controller draws a card."
            case "exile_white_creatures" -> {
                GameState next = state;
                Map<PlayerId, Integer> exiled = new HashMap<>();
                for (CardObjectReference creature : Targets.all("creature white", you, source, state, derived)) {
                    exiled.merge(derived.characteristics(creature.instanceId()).controllerId(), 1, Integer::sum);
                    next = Zones.move(next, creature.instanceId(), Zone.EXILE, null, next.stack());
                }
                for (PlayerId player : Effects.turnOrder(state)) next = effects.draw(next, player, exiled.getOrDefault(player, 0), events);
                yield next;
            }
            // Shimian Night Stalker takes the damage from the target.
            case "take_damage_from" -> {
                if (about.isEmpty() || !state.cardInstances().get(source).matches(object.source().object())) yield state;
                Shield shield = new Shield(you.value(), null, -1, false, "", about.getFirst(), "redirect", source);
                yield state.withScheduled(state.scheduled().with(edit -> edit.shields.add(shield)));
            }
            // Tracker: the target deals damage equal to its power to the source.
            case "strike_back" -> {
                UUID target = Effects.firstTarget(object);
                DerivedCharacteristics striker = target == null ? null : Amounts.characteristics(state, derived, target);
                yield striker == null || striker.power() == null ? state
                        : Damage.deal(state, derived, target, striker.controllerId(), source, striker.power(), false, events);
            }
            // Sindbad: "Draw a card and reveal it. If it isn't a land card, discard it."
            case "draw_and_keep_land" -> {
                List<UUID> library = state.players().get(you).library();
                GameState next = effects.draw(state, you, 1, events);
                if (library.isEmpty()) yield next;
                UUID drawn = library.getFirst();
                events.add(EngineEvent.of(EventType.CARD_REVEALED, you.value(), drawn));
                yield Effects.definition(next, drawn).isLand() || next.cardInstances().get(drawn).zone() != Zone.HAND ? next
                        : Zones.discard(next, you, List.of(drawn), events);
            }
            default -> throw new IllegalStateException("Unknown effect: " + step.amount());
        };
    }
}
