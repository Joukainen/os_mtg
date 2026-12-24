package org.osswe.mtg.game;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StackObjectTest {
    @Test
    void spellCopyDoesNotRequireOrRepresentAPhysicalCard() {
        PlayerId controller = PlayerId.create();
        UUID copiedObjectId = UUID.randomUUID();

        StackObject copy = new StackObject(UUID.randomUUID(), StackObjectKind.SPELL_COPY,
                controller, null, null, null, List.of(), copiedObjectId);

        assertEquals(StackObjectKind.SPELL_COPY, copy.kind());
        assertNull(copy.cardInstanceId());
        assertEquals(copiedObjectId, copy.copiedFromObjectId());
    }

    @Test
    void spellCopyCannotClaimPhysicalCardIdentity() {
        assertThrows(IllegalArgumentException.class, () -> new StackObject(
                UUID.randomUUID(), StackObjectKind.SPELL_COPY, PlayerId.create(),
                UUID.randomUUID(), null, null, List.of(), UUID.randomUUID()));
    }

    @Test
    void spellCopyMustRecordItsCopiedStackObject() {
        assertThrows(IllegalArgumentException.class, () -> new StackObject(
                UUID.randomUUID(), StackObjectKind.SPELL_COPY, PlayerId.create(),
                null, null, null, List.of(), null));
    }

    @Test
    void cardTargetReferenceStopsMatchingAfterZoneChange() {
        PlayerId owner = PlayerId.create();
        CardInstance original = new CardInstance(UUID.randomUUID(), UUID.randomUUID(), owner, owner,
                Zone.BATTLEFIELD, false, 0, java.util.Map.of());
        StackObject.TargetReference target = StackObject.TargetReference.card("CARD", original);

        CardInstance newObject = original.moveTo(Zone.GRAVEYARD, owner);

        assertFalse(target.stillIdentifies(newObject));
        assertTrue(target.stillIdentifies(original));
    }
}
