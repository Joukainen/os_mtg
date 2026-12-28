package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.util.*;

/**
 * Madness (CR 702.35): the card is discarded into exile, and then its owner casts it for another cost or puts it into the graveyard.
 *
 * <p>The spell is cast while the triggered ability resolves, so its type decides nothing. The target is chosen before the cost is paid,
 * and a player who does not pay has not cast it.
 */
final class Madness {
    private static final SpellEngine SPELLS = new SpellEngine();
    private static final String STEPS = "when:madness this::unique:madness_look:&[aims>0]choose_among:0-1:&unique:madness_aim:"
            + "&[able>0]pay:madness:&[able>0,yes]unique:madness_cast:&unique:madness_end:";

    private Madness() {}

    /** The way to cast the card with madness, if it has it. */
    static Optional<Casting> of(CardDefinition card) { return Casting.all(card).stream().filter(casting -> casting.from() == Zone.EXILE).findFirst(); }

    /** What triggers when the card has been discarded into exile. */
    static StackObject trigger(PlayerId owner, CardInstance card) { return StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, owner, card, STEPS, List.of()); }

    /** With one target, as all these spells have at most. */
    static ManaCost cost(GameState state, DerivedGameState derived, StackObject object) {
        UUID card = Amounts.source(object);
        return SpellEngine.spellCosts(state, derived, object.controllerId(), card, of(Effects.definition(state, card)).orElseThrow().mode(), 1, 0).getFirst();
    }

    private static boolean isHere(GameState state, StackObject object) {
        CardInstance card = state.cardInstances().get(Amounts.source(object));
        return card.zone() == Zone.EXILE && card.matches(object.source().object());
    }

    /** Offers the targets, and finds out whether the spell can be cast at all. */
    static GameState look(GameState state, DerivedGameState derived, StackObject object) {
        UUID card = Amounts.source(object);
        CardDefinition definition = Effects.definition(state, card);
        String mode = of(definition).orElseThrow().mode();
        SpellAbility step = SpellEngine.targetStep(definition, mode);
        Optional<LegalChoices.Found> found = !isHere(state, object) ? Optional.empty() : LegalChoices.action(SPELLS, state, derived, step, SpellEngine.isAura(definition), false,
                x -> StackObject.spell(object.controllerId(), card, null, List.of(), x), (targets, x) -> cast(state, derived, object, targets), 0);
        List<UUID> targets = found.map(LegalChoices.Found::targets).orElse(List.of());
        return Effects.remember(state, memory -> memory.withChosen(targets).with("aims", targets.isEmpty() ? 0 : 1).with("able", found.isPresent() ? 1 : 0));
    }

    /** Without a target the player does not cast it. */
    static GameState aim(GameState state, StackObject object) {
        boolean declined = object.memory().numbers().get("aims") > 0 && object.memory().chosen().isEmpty();
        return declined ? Effects.remember(state, memory -> memory.with("able", 0)) : state;
    }

    /** The mana has been paid already. It goes through the pool once more, so that the spell is cast like every other one. */
    private static EngineResult cast(GameState state, DerivedGameState derived, StackObject object, List<UUID> targets) {
        ManaCost cost = cost(state, derived, object);
        ManaPool paid = new ManaPool(cost.white(), cost.blue(), cost.black(), cost.red(), cost.green(), cost.generic() + cost.colorless());
        PlayerState player = state.players().get(object.controllerId());
        UUID card = Amounts.source(object);
        return SPELLS.castNow(Zones.withPlayer(state, player.withManaPool(player.manaPool().plus(paid))), derived, player.id(), new SpellEngine.CastRequest(card,
                targets.isEmpty() ? null : targets.getFirst(), 0, paid, List.of(), of(Effects.definition(state, card)).orElseThrow().mode()), true);
    }

    static GameState play(GameState state, DerivedGameState derived, StackObject object, List<EngineEvent> events) {
        EngineResult cast = cast(state, derived, object, object.memory().numbers().get("aims") > 0 ? object.memory().chosen() : List.of());
        events.addAll(cast.events());
        return Command.below(cast.state());
    }

    /** "Or put it into your graveyard." */
    static GameState end(GameState state, StackObject object) {
        return isHere(state, object) ? Zones.move(state, Amounts.source(object), Zone.GRAVEYARD, null, state.stack()) : state;
    }
}
