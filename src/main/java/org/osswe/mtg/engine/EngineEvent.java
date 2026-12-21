package org.osswe.mtg.engine;

import java.util.UUID;

/** Deterministic domain event; transport/persistence layers add wall-clock metadata. */
public record EngineEvent(EventType type, UUID playerId, UUID cardInstanceId) {
    public EngineEvent {
        if (type == null) throw new IllegalArgumentException("Event type is required");
    }
    public static EngineEvent of(EventType type, UUID playerId, UUID cardInstanceId) {
        return new EngineEvent(type, playerId, cardInstanceId);
    }
    public enum EventType { CARD_DRAWN, DRAW_FAILED_FROM_EMPTY_LIBRARY, LAND_PLAYED,
        STEP_BEGAN, ABILITY_ACTIVATED, ABILITY_TRIGGERED, ABILITY_RESOLVED, CARD_DISCARDED, PLAYER_LOST,
        MANA_ADDED, SPELL_CAST, SPELL_RESOLVED, SPELL_COUNTERED, SPELL_DID_NOT_RESOLVE,
        ATTACKER_DECLARED, BLOCKER_DECLARED, COMBAT_DAMAGE_DEALT,
        LIBRARY_SHUFFLED, MULLIGAN_DECLARED, CARD_PUT_ON_BOTTOM, HAND_KEPT }
}
