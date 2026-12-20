package org.osswe.mtg.game;

import java.util.UUID;

/** Stable reference to one particular incarnation of a physical card in a game. */
public record CardObjectReference(UUID instanceId, long zoneChangeCount) {
    public CardObjectReference {
        if (instanceId == null) throw new IllegalArgumentException("instanceId is required");
        if (zoneChangeCount < 0) throw new IllegalArgumentException("zoneChangeCount cannot be negative");
    }
}
