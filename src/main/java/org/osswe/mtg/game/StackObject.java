package org.osswe.mtg.game;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Stack is ordered bottom-to-top; the final element is the top object. */
public record StackObject(
        UUID objectId, StackObjectKind kind, PlayerId controllerId,
        UUID cardInstanceId, UUID sourceCardInstanceId, String abilityKey,
        List<TargetReference> targets, UUID copiedFromObjectId, SourceSnapshot source, int chosenX, Memory memory) {

    /**
     * What an object remembers until it has resolved.
     *
     * @param numbers amounts by name, such as the damage that caused a trigger, and {@code yes} for the latest answer
     * @param chosen  what a player has chosen so far, or the other object of the event that caused a trigger
     * @param event   what caused a trigger; may be null
     * @param player  the player the event was about; may be null
     */
    public record Memory(Map<String, Integer> numbers, List<UUID> chosen, TargetReference event, PlayerId player) {
        public static final Memory NONE = new Memory(Map.of(), List.of(), null, null);

        public Memory {
            numbers = Map.copyOf(numbers);
            chosen = List.copyOf(chosen);
        }

        public Memory with(String name, int number) {
            Map<String, Integer> all = new HashMap<>(numbers);
            all.put(name, number);
            return new Memory(all, chosen, event, player);
        }

        public Memory withChosen(List<UUID> newChosen) { return new Memory(numbers, newChosen, event, player); }
    }

    /** Constructor for an object that has nothing to remember yet. */
    public StackObject(UUID objectId, StackObjectKind kind, PlayerId controllerId,
                       UUID cardInstanceId, UUID sourceCardInstanceId, String abilityKey,
                       List<TargetReference> targets, UUID copiedFromObjectId, SourceSnapshot source, int chosenX) {
        this(objectId, kind, controllerId, cardInstanceId, sourceCardInstanceId, abilityKey, targets, copiedFromObjectId,
                source, chosenX, Memory.NONE);
    }

    /** Constructor for objects whose resolution does not depend on their source's state. */
    public StackObject(UUID objectId, StackObjectKind kind, PlayerId controllerId,
                       UUID cardInstanceId, UUID sourceCardInstanceId, String abilityKey,
                       List<TargetReference> targets, UUID copiedFromObjectId) {
        this(objectId, kind, controllerId, cardInstanceId, sourceCardInstanceId,
                abilityKey, targets, copiedFromObjectId, null, 0);
    }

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
        if (chosenX < 0) throw new IllegalArgumentException("Chosen X cannot be negative");
        if (source != null && !source.object().instanceId().equals(sourceCardInstanceId)) {
            throw new IllegalArgumentException("Source snapshot must describe the source card instance");
        }
        targets = List.copyOf(targets == null ? List.of() : targets);
        memory = memory == null ? Memory.NONE : memory;
    }

    /** An ability on the stack that remembers which incarnation of its source created it. */
    public static StackObject ability(StackObjectKind kind, PlayerId controllerId, CardInstance source,
                                      String abilityKey, List<TargetReference> targets) {
        return new StackObject(UUID.randomUUID(), kind, controllerId, null, source.instanceId(), abilityKey,
                targets, null, new SourceSnapshot(source.objectReference(), source.tapped()), 0);
    }

    public static StackObject spell(PlayerId controllerId, UUID cardInstanceId, List<TargetReference> targets, int chosenX) {
        return new StackObject(UUID.randomUUID(), StackObjectKind.SPELL, controllerId, cardInstanceId, null, null,
                targets, null, null, chosenX);
    }

    /** @param mode which of the spell's effects was chosen; null if there is only one */
    public static StackObject spell(PlayerId controllerId, UUID cardInstanceId, String mode, List<TargetReference> targets, int chosenX) {
        return new StackObject(UUID.randomUUID(), StackObjectKind.SPELL, controllerId, cardInstanceId, null, mode,
                targets, null, null, chosenX);
    }

    /** For a spell whose text is changed after one of its effects was chosen. */
    public StackObject withAbilityKey(String newKey) {
        return new StackObject(objectId, kind, controllerId, cardInstanceId, sourceCardInstanceId, newKey,
                targets, copiedFromObjectId, source, chosenX, memory);
    }

    public StackObject withMemory(Memory newMemory) {
        return new StackObject(objectId, kind, controllerId, cardInstanceId, sourceCardInstanceId, abilityKey,
                targets, copiedFromObjectId, source, chosenX, newMemory);
    }

    public StackObject withChosenX(int newChosenX) {
        return new StackObject(objectId, kind, controllerId, cardInstanceId, sourceCardInstanceId, abilityKey,
                targets, copiedFromObjectId, source, newChosenX, memory);
    }

    public StackObject withTargets(List<TargetReference> newTargets) {
        return new StackObject(objectId, kind, controllerId, cardInstanceId, sourceCardInstanceId, abilityKey,
                newTargets, copiedFromObjectId, source, chosenX, memory);
    }

    public StackObject withSource(SourceSnapshot newSource) {
        return new StackObject(objectId, kind, controllerId, cardInstanceId, sourceCardInstanceId, abilityKey,
                targets, copiedFromObjectId, newSource, chosenX, memory);
    }

    /** Last known information about an ability's source (CR 113.7a, 608.2h). */
    public record SourceSnapshot(CardObjectReference object, boolean tapped) {
        public SourceSnapshot {
            if (object == null) throw new IllegalArgumentException("Source object is required");
        }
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
