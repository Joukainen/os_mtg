package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.*;

/**
 * A permanent that makes more mana than it costs to untap it, such as Basalt Monolith with Power Artifact. It is found by playing one
 * round: tap it, pay for its ability with the mana, and let the ability resolve. If nothing but the amount of mana has changed, the round
 * can be repeated as often as the player likes. The player says how often, and the opponent may stop it at any round (CR 732.2).
 *
 * @param ability the ability that untaps it
 * @param gain    how much more mana there is after each round
 */
public record ManaLoop(UUID cardId, AutoTap.Tap tap, String ability, ManaPool gain) {

    /** The loop of this permanent for the player who has priority, if it has one now. */
    static Optional<ManaLoop> find(RulesSequencer sequencer, GameState state, PlayerId actor, UUID cardId) {
        CardInstance card = state.cardInstances().get(cardId);
        // After the ability has resolved, the player whose turn it is gets priority. The opponent could not go on.
        if (state.status() != GameStatus.ACTIVE || !actor.equals(state.activePlayerId()) || state.priority().playerWithPriority().filter(actor::equals).isEmpty()
                || card == null || card.tapped() || !state.players().get(actor).battlefield().contains(cardId)) return Optional.empty();
        for (ActivatedAbility ability : ActivatedAbility.all(sequencer.project(state).characteristics(cardId).abilities())) {
            // A condition can be a limit to how often it is used.
            if (!ability.key().contains(":untap:") || !ability.condition().isEmpty()) continue;
            for (ManaAbility mana : sequencer.manaAbilities(state, cardId)) {
                if (mana.sacrifice() || mana.damage() > 0) continue;
                Optional<ManaLoop> found = tried(sequencer, state, actor, new AutoTap.Tap(cardId, mana.mana()), ability.key());
                if (found.isPresent()) return found;
            }
        }
        return Optional.empty();
    }

    private static Optional<ManaLoop> tried(RulesSequencer sequencer, GameState state, PlayerId actor, AutoTap.Tap tap, String ability) {
        try {
            ManaLoop loop = new ManaLoop(tap.cardId(), tap, ability, ManaPool.empty());
            GameState asked = loop.round(sequencer, state, actor).state();
            Optional<PlayerId> opponent = asked.priority().playerWithPriority();
            if (opponent.isEmpty() || opponent.get().equals(actor)) return Optional.empty();
            GameState after = sequencer.pass(asked, opponent.get()).state();
            ManaPool before = state.players().get(actor).manaPool(), now = after.players().get(actor).manaPool();
            return now.contains(before) && now.total() > before.total() && loop.isSame(state, after, actor)
                    ? Optional.of(new ManaLoop(tap.cardId(), tap, ability, now.minus(before))) : Optional.empty();
        } catch (GameRuleViolation cannotBePaid) {
            return Optional.empty();
        }
    }

    /** How many times the permanent has been untapped this way this turn. */
    public int played(GameState state) {
        CardInstance card = state.cardInstances().get(cardId);
        return (int) state.scheduled().facts("activated " + ability).stream().filter(fact -> card.matches(fact.card())).count();
    }

    /** Taps the permanent, uses the ability that untaps it, and passes, so that the opponent can respond. */
    EngineResult round(RulesSequencer sequencer, GameState state, PlayerId actor) {
        EngineResult tapped = sequencer.tapForMana(state, actor, List.of(tap));
        EngineResult used = sequencer.activateAbility(tapped.state(), actor, cardId, ability, List.of(), 0);
        EngineResult passed = sequencer.pass(used.state(), actor);
        List<EngineEvent> events = new ArrayList<>();
        events.addAll(tapped.events());
        events.addAll(used.events());
        events.addAll(passed.events());
        return new EngineResult(passed.state(), events);
    }

    /** Whether nothing is different but the mana of the player and how often the ability has been used. */
    boolean isSame(GameState one, GameState other, PlayerId player) {
        return one.step() == other.step() && one.turnNumber() == other.turnNumber() && one.status() == other.status() && one.priority().equals(other.priority())
                && one.stack().equals(other.stack()) && one.cardInstances().equals(other.cardInstances()) && one.cardDefinitions().equals(other.cardDefinitions())
                && withoutUses(one).equals(withoutUses(other)) && one.untilEndOfTurn().equals(other.untilEndOfTurn()) && Objects.equals(one.combat(), other.combat())
                && withoutMana(one, player).equals(withoutMana(other, player));
    }

    private Scheduled withoutUses(GameState state) { return state.scheduled().with(edit -> edit.facts.removeIf(fact -> fact.key().equals("activated " + ability))); }

    private static Map<PlayerId, PlayerState> withoutMana(GameState state, PlayerId player) {
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.computeIfPresent(player, (id, each) -> each.withManaPool(ManaPool.empty()));
        return players;
    }

    /** The game after this many more rounds without a response. */
    GameState repeated(GameState state, PlayerId actor, int rounds) {
        PlayerState player = state.players().get(actor);
        ManaPool made = new ManaPool(gain.white() * rounds, gain.blue() * rounds, gain.black() * rounds, gain.red() * rounds, gain.green() * rounds, gain.colorless() * rounds);
        return Zones.withPlayer(state, player.withManaPool(player.manaPool().plus(made)));
    }
}
