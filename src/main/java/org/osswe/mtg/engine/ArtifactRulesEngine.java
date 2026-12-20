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

    /** Tap an untapped artifact controlled by actor using a Relic Barrier-style ability. */
    public EngineResult activateRelicBarrier(GameState state, PlayerId actor, UUID barrierId, UUID targetId) {
        CardInstance barrier = requireBattlefield(state, barrierId);
        CardInstance target = requireBattlefield(state, targetId);
        if (!barrier.controllerId().equals(actor)) throw new GameRuleViolation("Only the artifact's controller may activate its ability");
        if (barrier.tapped()) throw new GameRuleViolation("The artifact is already tapped");
        CardDefinition source = definition(state, barrier);
        CardDefinition targetDefinition = definition(state, target);
        if (!source.abilities().contains(RELIC_BARRIER_TAP_ARTIFACT))
            throw new GameRuleViolation("This artifact has no Relic Barrier-style tap ability");
        if (!isArtifact(source) || !isArtifact(targetDefinition))
            throw new GameRuleViolation("The ability requires an artifact target");
        Map<UUID,CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(barrierId, barrier.withTapped(true));
        cards.put(targetId, target.withTapped(true));
        return new EngineResult(state.next(state.players(), cards, state.stack(), state.step(), state.priority()), List.of());
    }

    /**
     * Performs the untap-step action. Orb presence is snapshotted before any permanent untaps:
     * an Orb tapped at the beginning of the step does not restrict this step, even though it
     * untaps as part of the same action. When an untapped Orb is present, the caller chooses
     * zero or one tapped land to untap; all other tapped nonlands still untap normally.
     */
    public GameState performUntapStep(GameState state, PlayerId activePlayer, UUID chosenLandId) {
        if (state.status() != GameStatus.ACTIVE) throw new GameRuleViolation("The game is not active");
        if (!state.activePlayerId().equals(activePlayer)) throw new GameRuleViolation("Only the active player performs the untap step");
        if (state.step() != GameStep.UNTAP) throw new GameRuleViolation("The game is not in the untap step");

        boolean orbRestricts = state.cardInstances().values().stream()
            .filter(c -> c.zone() == Zone.BATTLEFIELD && !c.tapped())
            .anyMatch(c -> definition(state,c).abilities().contains(WINTER_ORB));

        CardInstance chosen = chosenLandId == null ? null : requireBattlefield(state, chosenLandId);
        if (chosen != null) {
            if (!chosen.controllerId().equals(activePlayer) || !isLand(definition(state,chosen)) || !chosen.tapped())
                throw new GameRuleViolation("Chosen land must be a tapped land controlled by the active player");
        }
        if (!orbRestricts && chosenLandId != null)
            throw new GameRuleViolation("A land choice is only needed while Winter Orb restricts untapping");

        Map<UUID,CardInstance> cards = new HashMap<>(state.cardInstances());
        for (CardInstance permanent : state.cardInstances().values()) {
            if (permanent.zone() != Zone.BATTLEFIELD || !permanent.controllerId().equals(activePlayer) || !permanent.tapped()) continue;
            CardDefinition d = definition(state, permanent);
            if (!isLand(d) || !orbRestricts || permanent.instanceId().equals(chosenLandId))
                cards.put(permanent.instanceId(), permanent.withTapped(false));
        }
        return state.next(state.players(), cards, state.stack(), state.step(), state.priority());
    }

    /** Number of Howling Mine draw triggers created at the beginning of this player's draw step. */
    public int howlingMineTriggersAtDrawStep(GameState state, PlayerId drawingPlayer) {
        if (state.step() != GameStep.DRAW || !state.activePlayerId().equals(drawingPlayer))
            throw new GameRuleViolation("Howling Mine triggers are checked at the active player's draw step");
        return Math.toIntExact(state.cardInstances().values().stream()
            .filter(c -> c.zone() == Zone.BATTLEFIELD && !c.tapped())
            .filter(c -> definition(state,c).abilities().contains(HOWLING_MINE))
            .count());
    }

    private static CardInstance requireBattlefield(GameState state, UUID id) {
        CardInstance card = state.cardInstances().get(id);
        if (card == null || card.zone() != Zone.BATTLEFIELD) throw new GameRuleViolation("Target permanent is not on the battlefield");
        return card;
    }
    private static CardDefinition definition(GameState state, CardInstance card) {
        CardDefinition d = state.cardDefinitions().get(card.cardDefinitionId());
        if (d == null) throw new IllegalStateException("Missing card definition for battlefield permanent");
        return d;
    }
    private static boolean isArtifact(CardDefinition d) { return d.typeLine().matches("(?i).*\\bArtifact\\b.*"); }
    private static boolean isLand(CardDefinition d) { return d.isLand(); }
}
