package org.osswe.mtg.network;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The pictures of the printed cards: off until the owner turns them on, and off for everybody at once. */
@SpringBootTest(properties = "os-swe.owner=Anna")
class OriginalArtTest {
    @Autowired private JdbcClient database;
    @Autowired private OriginalArt art;
    @Autowired private OriginalArtController controller;
    @Autowired private GameLobby lobby;

    @AfterEach
    void clean() {
        art.turn(false);
        database.sql("DELETE FROM owner_choice").update();
    }

    @Test
    void onlyTheOwnerCanTurnItOnAndOff() {
        assertFalse(lobby.viewOf("Bo").originalArt());
        assertEquals(404, controller.isOn(() -> "Bo").getStatusCode().value());
        assertEquals(404, controller.turn(() -> "Bo", new OriginalArtController.Choice(true)).getStatusCode().value());
        assertFalse(art.isOn());

        assertEquals(new OriginalArtController.Choice(true), controller.turn(() -> "anna", new OriginalArtController.Choice(true)).getBody());
        assertTrue(lobby.viewOf("Bo").originalArt());
        controller.turn(() -> "Anna", new OriginalArtController.Choice(false));
        assertFalse(lobby.viewOf("Bo").originalArt());
        assertFalse(new OriginalArt(database, true).isOn(), "it stays off after a restart, whatever the settings say");
    }

    @Test
    void theSettingCountsUntilTheOwnerHasChosen() {
        assertTrue(new OriginalArt(database, true).isOn());
        assertFalse(new OriginalArt(database, false).isOn());
    }

    @Test
    void onlyThePageWithCardsMayGetPicturesFromElsewhere() {
        assertEquals(SecurityConfiguration.CONTENT_POLICY, SecurityConfiguration.contentPolicy("/", false));
        assertEquals(SecurityConfiguration.CONTENT_POLICY, SecurityConfiguration.contentPolicy("/login", true));
        String open = SecurityConfiguration.contentPolicy("/", true);
        assertTrue(open.contains("img-src 'self' data: https://cards.scryfall.io;"));
        assertEquals(SecurityConfiguration.CONTENT_POLICY, open.replace(" https://cards.scryfall.io", ""));
    }

    @Test
    void everyCardHasAPrintingWithAnArtist() throws Exception {
        try (InputStream file = getClass().getResourceAsStream("/static/data/original-cards.json")) {
            JsonNode cards = JsonMapper.builder().build().readTree(file);
            CardCatalog.load().all().forEach(card -> assertTrue(cards.has(card.name()), card.name()));
            cards.forEach(printings -> {
                assertFalse(printings.isEmpty());
                printings.forEach(printing -> {
                    assertEquals(printing.get(0).asString(), UUID.fromString(printing.get(0).asString()).toString());
                    assertTrue(printing.get(1).asLong() > 0);
                    assertFalse(printing.get(2).asString().isBlank());
                });
            });
        }
    }
}
