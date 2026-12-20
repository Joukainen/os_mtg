package org.osswe.mtg.game;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CardInstanceIdentityTest {
    private CardInstance card(Zone zone, boolean tapped, int damage, Map<String, Integer> counters) {
        PlayerId owner = PlayerId.create();
        return new CardInstance(UUID.randomUUID(), UUID.randomUUID(), owner, owner,
                zone, tapped, damage, counters);
    }

    @Test
    void zoneChangeCreatesANewGameObjectIdentity() {
        CardInstance handCard = card(Zone.HAND, false, 0, Map.of());
        CardObjectReference oldReference = handCard.objectReference();

        CardInstance battlefieldCard = handCard.moveTo(Zone.BATTLEFIELD, handCard.controllerId(), 1);

        assertEquals(handCard.instanceId(), battlefieldCard.instanceId(),
                "Physical-card identity remains stable for zone indexing");
        assertEquals(handCard.zoneChangeCount() + 1, battlefieldCard.zoneChangeCount());
        assertFalse(battlefieldCard.matches(oldReference),
                "A reference to the pre-move object must not identify the new object");
        assertTrue(battlefieldCard.matches(battlefieldCard.objectReference()));
    }

    @Test
    void controlChangeOnBattlefieldDoesNotCreateANewObject() {
        CardInstance permanent = card(Zone.BATTLEFIELD, true, 2, Map.of("+1/+1", 1));
        PlayerId newController = PlayerId.create();

        CardInstance controlled = permanent.moveTo(Zone.BATTLEFIELD, newController);

        assertEquals(permanent.zoneChangeCount(), controlled.zoneChangeCount());
        assertTrue(controlled.matches(permanent.objectReference()));
        assertEquals(newController, controlled.controllerId());
        assertTrue(controlled.tapped());
        assertEquals(2, controlled.markedDamage());
        assertEquals(1, controlled.counters().get("+1/+1"));
    }

    @Test
    void leavingBattlefieldClearsDamageCountersAndTappedStatus() {
        CardInstance permanent = card(Zone.BATTLEFIELD, true, 3, Map.of("charge", 2));

        CardInstance graveyardCard = permanent.moveTo(Zone.GRAVEYARD, permanent.ownerId());

        assertEquals(Zone.GRAVEYARD, graveyardCard.zone());
        assertEquals(permanent.zoneChangeCount() + 1, graveyardCard.zoneChangeCount());
        assertFalse(graveyardCard.tapped());
        assertEquals(0, graveyardCard.markedDamage());
        assertTrue(graveyardCard.counters().isEmpty());
    }
    @Test
    void enteringBattlefieldRequiresTimestamp() {
        CardInstance handCard = card(Zone.HAND, false, 0, Map.of());
        assertThrows(IllegalStateException.class, () -> handCard.moveTo(Zone.BATTLEFIELD, handCard.controllerId()));
    }

}
