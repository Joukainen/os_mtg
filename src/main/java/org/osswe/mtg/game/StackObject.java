package org.osswe.mtg.game;

import java.util.List;
import java.util.UUID;

/** Stack is ordered bottom-to-top; the final element is the top object. */
public record StackObject(
        UUID objectId, StackObjectKind kind, PlayerId controllerId,
        UUID cardInstanceId, UUID sourceCardInstanceId, String abilityKey,
        List<TargetReference> targets, UUID copiedFromObjectId) {

    /** Backwards-compatible constructor for existing spell and ability creation. */
    public StackObject(UUID objectId, StackObjectKind kind, PlayerId controllerId,
                       UUID cardInstanceId, UUID sourceCardInstanceId, String abilityKey,
                       List<TargetReference> targets) {
        this(objectId, kind, controllerId, cardInstanceId, sourceCardInstanceId,
                abilityKey, targets, null);
    }

    public StackObject {
        if (objectId == null || kind == null || controllerId == null) {
            throw new IllegalArgumentException("Stack object identity, kind and controller are required");
        }
        if (kind == StackObjectKind.SPELL && cardInstanceId == null) {
            throw new IllegalArgumentException("A physical spell stack object must reference its card instance");
        }
        if (kind == StackObjectKind.SPELL_COPY) {
            if (cardInstanceId != null) {
                throw new IllegalArgumentException("A spell copy cannot reference a physical card instance");
            }
            if (copiedFromObjectId == null) {
                throw new IllegalArgumentException("A spell copy must record the stack object it copied");
            }
        } else if (copiedFromObjectId != null) {
            throw new IllegalArgumentException("Only a spell copy may reference a copied stack object");
        }
        if ((kind == StackObjectKind.ACTIVATED_ABILITY || kind == StackObjectKind.TRIGGERED_ABILITY)
                && (abilityKey == null || abilityKey.isBlank())) {
            throw new IllegalArgumentException("An ability stack object must have an ability key");
        }
        targets = List.copyOf(targets == null ? List.of() : targets);
    }

    public record TargetReference(String targetType, UUID targetId, Long expectedZoneChangeCount) {
        public TargetReference(String targetType, UUID targetId) {
            this(targetType, targetId, null);
        }

        public TargetReference {
            if (targetType == null || targetType.isBlank() || targetId == null) {
                throw new IllegalArgumentException("Target type and id are required");
            }
            if (expectedZoneChangeCount != null && expectedZoneChangeCount < 0) {
                throw new IllegalArgumentException("Expected zone change count cannot be negative");
            }
        }

        public static TargetReference card(String targetType, CardInstance card) {
            return new TargetReference(targetType, card.instanceId(), card.zoneChangeCount());
        }

        public boolean stillIdentifies(CardInstance card) {
            return card != null && targetId.equals(card.instanceId())
                    && (expectedZoneChangeCount == null || expectedZoneChangeCount == card.zoneChangeCount());
        }
    }
}
