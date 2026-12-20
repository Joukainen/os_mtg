package org.osswe.mtg.game;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One physical card copy during one game.
 *
 * The physical instance id remains stable for zone indexing. The pair
 * (instanceId, zoneChangeCount) identifies the current game object. A zone
 * change increments the counter, so references to an earlier incarnation
 * cannot accidentally identify the new object.
 */
public record CardInstance(
        UUID instanceId, UUID cardDefinitionId, PlayerId ownerId, PlayerId controllerId,
        Zone zone, boolean tapped, int markedDamage, Map<String, Integer> counters,
        long zoneChangeCount) {

    /** Backwards-compatible constructor for a card that has not changed zones. */
    public CardInstance(UUID instanceId, UUID cardDefinitionId, PlayerId ownerId, PlayerId controllerId,
                        Zone zone, boolean tapped, int markedDamage, Map<String, Integer> counters) {
        this(instanceId, cardDefinitionId, ownerId, controllerId, zone, tapped, markedDamage, counters, 0);
    }

    public CardInstance {
        Objects.requireNonNull(instanceId, "instanceId is required");
        Objects.requireNonNull(cardDefinitionId, "cardDefinitionId is required");
        Objects.requireNonNull(ownerId, "ownerId is required");
        Objects.requireNonNull(controllerId, "controllerId is required");
        Objects.requireNonNull(zone, "zone is required");
        if (markedDamage < 0) throw new IllegalArgumentException("Marked damage cannot be negative");
        if (zoneChangeCount < 0) throw new IllegalArgumentException("zoneChangeCount cannot be negative");
        counters = counters == null ? Map.of() : Map.copyOf(counters);
        if (counters.values().stream().anyMatch(value -> value == null || value < 0)) {
            throw new IllegalArgumentException("Counter values cannot be negative or null");
        }
    }

    public CardObjectReference objectReference() {
        return new CardObjectReference(instanceId, zoneChangeCount);
    }

    public boolean matches(CardObjectReference reference) {
        return reference != null
                && instanceId.equals(reference.instanceId())
                && zoneChangeCount == reference.zoneChangeCount();
    }

    public CardInstance moveTo(Zone destination, PlayerId newController) {
        Objects.requireNonNull(destination, "destination is required");
        PlayerId controller = newController == null ? controllerId : newController;
        boolean changesZone = zone != destination;
        boolean remainsOnBattlefield = zone == Zone.BATTLEFIELD && destination == Zone.BATTLEFIELD;
        return new CardInstance(instanceId, cardDefinitionId, ownerId, controller, destination,
                remainsOnBattlefield && tapped, remainsOnBattlefield ? markedDamage : 0,
                remainsOnBattlefield ? counters : Map.of(), zoneChangeCount + (changesZone ? 1 : 0));
    }
}
