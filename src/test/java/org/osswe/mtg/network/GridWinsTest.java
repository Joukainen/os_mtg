package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GridWinsTest {
    private final GridWins wins = GridWins.inMemory();

    @Test
    void aDraftCountsOnce() {
        UUID first = UUID.randomUUID();
        wins.add("Bo", first, Instant.EPOCH.plusSeconds(5));
        wins.add("bo", first, Instant.EPOCH.plusSeconds(9));
        wins.add("bo", UUID.randomUUID(), Instant.EPOCH);
        assertEquals(List.of(Instant.EPOCH, Instant.EPOCH.plusSeconds(5)), wins.of("BO"));
        assertEquals(List.of(), wins.of("anna"));
    }

    @Test
    void onlyTheOwnerOfTheServerCanLookSomebodyUp() {
        wins.add("bo", UUID.randomUUID(), Instant.EPOCH);
        GridWinsController page = new GridWinsController(wins, " Joukainen ");
        for (String owner : List.of("Joukainen", "joukainen")) assertEquals(List.of(Instant.EPOCH), page.of(() -> owner, " Bo ").getBody().wins());
        for (String other : List.of("bo", "Joukaine", "Joukainen2", "")) {
            assertEquals(404, page.of(() -> other, "bo").getStatusCode().value(), other);
            assertNull(page.of(() -> other, "bo").getBody(), other);
        }
        for (String player : List.of("Joukainen", "", " ")) assertEquals(404, new GridWinsController(wins, " ").of(() -> player, "bo").getStatusCode().value());
    }
}
