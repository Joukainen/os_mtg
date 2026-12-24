package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.game.*;
import java.util.*;

/**
 * Rules for tap-state-sensitive Old School artifacts.
 * CardDefinition.abilities uses stable keys: winter_orb, howling_mine,
 * and relic_barrier_tap_artifact. This is data-driven; card names are never inspected.
 */
public final class ArtifactRulesEngine {
    public static final String WINTER_ORB = "winter_orb";
    public static final String HOWLING_MINE = "howling_mine";
    public static final String RELIC_BARRIER_TAP_ARTIFACT = "relic_barrier_tap_artifact";
    /** On an Aura: "Enchanted creature doesn't untap during its controller's untap step." */
    static final String ENCHANTED_STAYS_TAPPED = "enchanted_stays_tapped";
    /** "This doesn't untap during your untap step." */
    static final String STAYS_TAPPED = "stays_tapped";
    /** What a permanent remembers: how many untap steps it misses, and that its controller keeps it tapped in this one. */
    static final String MISSES_UNTAP = "note:misses_untap", KEPT_TAPPED = "note:kept_tapped";

    /**
     * Activates "{T}: Tap target artifact". Tapping the source is the cost and happens now; the
     * target is only tapped when the ability resolves (CR 602.2). A tapped artifact is a legal target.
     */
    public EngineResult activateRelicBarrier(GameState state, PlayerId actor, UUID barrierId, UUID targetId) {
        return activateRelicBarrier(state, new ContinuousEffectEngine().project(state, state.untilEndOfTurn()), actor, barrierId, targetId);
    }

    EngineResult activateRelicBarrier(GameState state, DerivedGameState derived, PlayerId actor, UUID barrierId, UUID targetId) {
        if (state.status() != GameStatus.ACTIVE) throw new GameRuleViolation("The game is not active");
        if (state.priority().playerWithPriority().filter(actor::equals).isEmpty())
            throw new GameRuleViolation("The player must have priority to activate an ability");
        CardInstance barrier = requireBattlefield(state, barrierId);
        CardInstance target = requireBattlefield(state, targetId);
        if (!barrier.controllerId().equals(actor)) throw new GameRuleViolation("Only the artifact's controller may activate its ability");
        if (barrier.tapped()) throw new GameRuleViolation("The artifact is already tapped");
        CardDefinition source = definition(state, barrier);
        if (!source.abilities().contains(RELIC_BARRIER_TAP_ARTIFACT))
            throw new GameRuleViolation("This artifact has no Relic Barrier-style tap ability");
        if (!isArtifact(derived, barrier) || !isArtifact(derived, target))
            throw new GameRuleViolation("The ability requires an artifact target");
        Map<UUID,CardInstance> cards = new HashMap<>(state.cardInstances());
        CardInstance tappedBarrier = barrier.withTapped(true);
        cards.put(barrierId, tappedBarrier);
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(StackObject.ability(StackObjectKind.ACTIVATED_ABILITY, actor, tappedBarrier,
            RELIC_BARRIER_TAP_ARTIFACT, List.of(StackObject.TargetReference.card("artifact", target))));
        // CR 117.3c: the activating player receives priority again and earlier passes no longer count.
        GameState next = state.next(state.players(), cards, stack, state.step(), PriorityState.forPlayer(actor));
        return new EngineResult(next, List.of(EngineEvent.aimed(EngineEvent.EventType.ABILITY_ACTIVATED, actor.value(), barrierId, targetId)));
    }

    /** Resolves a Relic Barrier-style ability; it does nothing if its target became illegal (CR 608.2b). */
    GameState resolveTapArtifact(GameState state, DerivedGameState derived, StackObject ability) {
        StackObject.TargetReference reference = ability.targets().getFirst();
        CardInstance target = state.cardInstances().get(reference.targetId());
        if (!reference.stillIdentifies(target) || target.zone() != Zone.BATTLEFIELD
                || !isArtifact(derived, target) || target.tapped()) return state;
        Map<UUID,CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(target.instanceId(), target.withTapped(true));
        return state.next(state.players(), cards, state.stack(), state.step(), state.priority());
    }

    /**
     * Second check of Howling Mine's intervening "if" (CR 603.4). If the Mine that triggered is gone,
     * its last known tapped state is used.
     */
    boolean howlingMineStillDraws(GameState state, StackObject trigger) {
        StackObject.SourceSnapshot source = trigger.source();
        CardInstance current = state.cardInstances().get(source.object().instanceId());
        boolean present = current != null && current.matches(source.object()) && current.zone() == Zone.BATTLEFIELD;
        return present ? !current.tapped() : !source.tapped();
    }

    /** True when an untapped Winter Orb limits land untapping, measured before anything untaps. */
    boolean winterOrbRestricts(GameState state) {
        return state.cardInstances().values().stream()
            .filter(c -> c.zone() == Zone.BATTLEFIELD && !c.tapped())
            .anyMatch(c -> definition(state,c).abilities().contains(WINTER_ORB));
    }

    List<UUID> tappedLands(GameState state, PlayerId player) {
        return state.players().get(player).battlefield().stream()
            .filter(id -> state.cardInstances().get(id).tapped() && isLand(definition(state, state.cardInstances().get(id))))
            .toList();
    }

    /**
     * Performs the untap-step action. Orb presence is snapshotted before any permanent untaps:
     * an Orb tapped at the beginning of the step does not restrict this step, even though it
     * untaps as part of the same action. When an untapped Orb is present, the caller chooses
     * zero or one tapped land to untap; all other tapped nonlands still untap normally.
     */
    public GameState performUntapStep(GameState state, PlayerId activePlayer, UUID chosenLandId) {
        return performUntapStep(state, new ContinuousEffectEngine().project(state, state.untilEndOfTurn()), activePlayer, chosenLandId);
    }

    /** The tapped permanents that nothing keeps from untapping, apart from limits on how many. */
    List<UUID> untapping(GameState state, DerivedGameState derived, PlayerId player) {
        return state.players().get(player).battlefield().stream().filter(id -> state.cardInstances().get(id).tapped()
            && !staysTapped(state, derived, state.cardInstances().get(id))).toList();
    }

    GameState performUntapStep(GameState state, DerivedGameState derived, PlayerId activePlayer, UUID chosenLandId) {
        if (state.status() != GameStatus.ACTIVE) throw new GameRuleViolation("The game is not active");
        if (!state.activePlayerId().equals(activePlayer)) throw new GameRuleViolation("Only the active player performs the untap step");
        if (state.step() != GameStep.UNTAP) throw new GameRuleViolation("The game is not in the untap step");

        boolean orbRestricts = winterOrbRestricts(state);

        CardInstance chosen = chosenLandId == null ? null : requireBattlefield(state, chosenLandId);
        if (chosen != null) {
            if (!chosen.controllerId().equals(activePlayer) || !isLand(definition(state,chosen)) || !chosen.tapped())
                throw new GameRuleViolation("Chosen land must be a tapped land controlled by the active player");
        }
        if (!orbRestricts && chosenLandId != null)
            throw new GameRuleViolation("A land choice is only needed while Winter Orb restricts untapping");

        Map<UUID,CardInstance> cards = new HashMap<>(state.cardInstances());
        for (CardInstance permanent : state.cardInstances().values()) {
            if (permanent.zone() != Zone.BATTLEFIELD || !permanent.controllerId().equals(activePlayer)) continue;
            if (permanent.counters(MISSES_UNTAP) > 0 || permanent.counters(KEPT_TAPPED) > 0) {
                cards.put(permanent.instanceId(), permanent.withCounters(MISSES_UNTAP, permanent.counters(MISSES_UNTAP) - 1).withCounters(KEPT_TAPPED, 0));
            }
            if (!permanent.tapped() || staysTapped(state, derived, permanent)) continue;
            CardDefinition d = definition(state, permanent);
            if (!isLand(d) || !orbRestricts || permanent.instanceId().equals(chosenLandId))
                cards.put(permanent.instanceId(), permanent.withTapped(false));
        }
        return state.next(state.players(), cards, state.stack(), state.step(), state.priority());
    }

    /** {@code untap_forbidden=<filter>} is on a permanent that keeps all matching ones tapped, and {@code stays_tapped_while=<filter>} on the permanent itself. */
    private static boolean staysTapped(GameState state, DerivedGameState derived, CardInstance permanent) {
        DerivedCharacteristics c = derived.characteristics(permanent.instanceId());
        if (permanent.counters(MISSES_UNTAP) > 0 || permanent.counters(KEPT_TAPPED) > 0 || permanent.counters("glyph") > 0 || c.abilities().contains(STAYS_TAPPED)) return true;
        for (CardInstance other : state.cardInstances().values()) {
            if (other.zone() != Zone.BATTLEFIELD) continue;
            for (String key : derived.characteristics(other.instanceId()).abilities()) {
                if (key.startsWith("untap_forbidden=") && Targets.matches(key.substring("untap_forbidden=".length()), other.controllerId(),
                        other.instanceId(), state, permanent.instanceId(), c)) return true;
            }
        }
        return state.cardInstances().values().stream().anyMatch(aura -> aura.zone() == Zone.BATTLEFIELD
            && permanent.matches(aura.attachedTo()) && definition(state, aura).abilities().contains(ENCHANTED_STAYS_TAPPED));
    }

    /** Number of Howling Mine draw triggers created at the beginning of this player's draw step. */
    public int howlingMineTriggersAtDrawStep(GameState state, PlayerId drawingPlayer) {
        return howlingMineTriggers(state, drawingPlayer).size();
    }

    /**
     * Triggers in the order they go on the stack: the active player's first (CR 603.3b).
     * Triggers with the same controller are interchangeable, so no ordering choice is needed.
     */
    List<StackObject> howlingMineTriggers(GameState state, PlayerId drawingPlayer) {
        if (state.step() != GameStep.DRAW || !state.activePlayerId().equals(drawingPlayer))
            throw new GameRuleViolation("Howling Mine triggers are checked at the active player's draw step");
        return state.cardInstances().values().stream()
            .filter(c -> c.zone() == Zone.BATTLEFIELD && !c.tapped())
            .filter(c -> definition(state,c).abilities().contains(HOWLING_MINE))
            .sorted(Comparator.comparing((CardInstance c) -> !c.controllerId().equals(drawingPlayer))
                .thenComparing(CardInstance::instanceId))
            .map(c -> StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, c.controllerId(), c, HOWLING_MINE, List.of()))
            .toList();
    }

    private static CardInstance requireBattlefield(GameState state, UUID id) {
        CardInstance card = id == null ? null : state.cardInstances().get(id);
        if (card == null || card.zone() != Zone.BATTLEFIELD) throw new GameRuleViolation("Target permanent is not on the battlefield");
        return card;
    }
    private static CardDefinition definition(GameState state, CardInstance card) {
        CardDefinition d = state.cardDefinitions().get(card.cardDefinitionId());
        if (d == null) throw new IllegalStateException("Missing card definition for battlefield permanent");
        return d;
    }
    private static boolean isArtifact(DerivedGameState derived, CardInstance card) {
        return derived.characteristics(card.instanceId()).cardTypes().contains("Artifact");
    }
    private static boolean isLand(CardDefinition d) { return d.isLand(); }
}
