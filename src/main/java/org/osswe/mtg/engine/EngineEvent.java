package org.osswe.mtg.engine;

import org.osswe.mtg.game.GameStep;

import java.util.UUID;

/**
 * Deterministic domain event; transport/persistence layers add wall-clock metadata.
 *
 * @param targetId the permanent, player or stack object the event is aimed at; null when there is none
 * @param amount   the amount of damage for {@code DAMAGE_DEALT}, of life for {@code MANA_BURNED}, and of mana for {@code MANA_REPEATED}; otherwise mostly zero
 * @param step     the step for {@code STEP_BEGAN}; otherwise null
 */
public record EngineEvent(EventType type, UUID playerId, UUID cardInstanceId, UUID targetId, int amount, GameStep step) {
    public EngineEvent {
        if (type == null) throw new IllegalArgumentException("Event type is required");
    }
    public static EngineEvent of(EventType type, UUID playerId, UUID cardInstanceId) {
        return new EngineEvent(type, playerId, cardInstanceId, null, 0, null);
    }
    static EngineEvent aimed(EventType type, UUID playerId, UUID cardInstanceId, UUID targetId) {
        return new EngineEvent(type, playerId, cardInstanceId, targetId, 0, null);
    }
    static EngineEvent damage(UUID playerId, UUID sourceId, UUID recipientId, int amount) {
        return new EngineEvent(EventType.DAMAGE_DEALT, playerId, sourceId, recipientId, amount, null);
    }
    static EngineEvent stepBegan(UUID activePlayerId, GameStep step) {
        return new EngineEvent(EventType.STEP_BEGAN, activePlayerId, null, null, 0, step);
    }
    public enum EventType { CARD_DRAWN, DRAW_FAILED_FROM_EMPTY_LIBRARY, LAND_PLAYED,
        STEP_BEGAN, ABILITY_ACTIVATED, ABILITY_TRIGGERED, ABILITY_RESOLVED, CARD_DISCARDED, PLAYER_LOST,
        MANA_ADDED, SPELL_CAST, SPELL_RESOLVED, SPELL_COUNTERED, SPELL_DID_NOT_RESOLVE,
        ATTACKER_DECLARED, BLOCKER_DECLARED, COMBAT_DAMAGE_DEALT, DAMAGE_DEALT,
        /** All cards in the player's hand and graveyard went into their library. */
        HAND_AND_GRAVEYARD_SHUFFLED,
        /** The amount is what the player lost for unspent mana, by rules that have mana burn. */
        MANA_BURNED,
        /** A player has used a permanent again and again for mana, such as Basalt Monolith with Power Artifact. */
        MANA_REPEATED,
        LIBRARY_SHUFFLED, CARD_REVEALED,
        /** The amount is 1 for heads, which is also winning the flip. */
        COIN_FLIPPED,
        /** Shahrazad: a game inside the game, with the player who goes first in it. The table is another one until it has ended. */
        SUBGAME_BEGAN, SUBGAME_LOST, SUBGAME_ENDED,
        MULLIGAN_DECLARED, CARD_PUT_ON_BOTTOM, HAND_KEPT }
}
