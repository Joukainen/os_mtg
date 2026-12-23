package org.osswe.mtg.game;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CombatStateTest {
    /** A saved game is read back with its blocks in any order, and the players must still see the same thing. */
    @Test
    void theBlockersOfAnAttackerComeInTheSameOrderHoweverTheyWereDeclared() {
        Random random = new Random(1);
        for (int i = 0; i < 200; i++) {
            CardObjectReference attacker = creature(random), first = creature(random), second = creature(random), third = creature(random);
            assertEquals(blockers(attacker, List.of(first, second, third)), blockers(attacker, List.of(third, second, first)));
        }
    }

    private static List<CardObjectReference> blockers(CardObjectReference attacker, List<CardObjectReference> declared) {
        Map<CardObjectReference, List<CardObjectReference>> blocks = new LinkedHashMap<>();
        declared.forEach(blocker -> blocks.put(blocker, List.of(attacker)));
        return CombatState.attack(List.of(attacker)).withBlocks(blocks).blockersOf(attacker);
    }

    private static CardObjectReference creature(Random random) { return new CardObjectReference(new UUID(random.nextLong(), random.nextLong()), 1); }
}
