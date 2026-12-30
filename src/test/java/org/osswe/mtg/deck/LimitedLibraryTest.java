package org.osswe.mtg.deck;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Decks that are kept from drafts, as the client uses them. No network is used. */
@SpringBootTest
class LimitedLibraryTest {
    private static final CardCatalog CATALOG = CardCatalog.load();

    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    @Autowired private JdbcClient database;
    @Autowired private LimitedLibrary library;
    @Autowired private AccountService accounts;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        database.sql("DELETE FROM limited_deck").update();
    }

    /** Two of the three drafted cards are played. */
    private static DeckList drafted() {
        return DeckList.limited(CATALOG, Stream.of("Black Lotus", "Hypnotic Specter", "Mind Twist").map(name -> CATALOG.find(name).orElseThrow()).toList(),
                Map.of("Swamp", 38, "Black Lotus", 1, "Mind Twist", 1));
    }

    private MockHttpServletResponse send(String player, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(user(player)).with(csrf())).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse answer) throws Exception { return JsonMapper.shared().readTree(answer.getContentAsString(StandardCharsets.UTF_8)); }

    private MockHttpServletResponse change(String player, UUID id, String name, Map<String, Integer> main) throws Exception {
        return send(player, post("/api/decks/limited/" + id).contentType("application/json").content(JsonMapper.shared().writeValueAsString(Map.of("name", name, "main", main))));
    }

    @Test
    void aDeckIsKeptOnceForEachDraftAndOnlyItsOwnerSeesIt() throws Exception {
        UUID draft = UUID.randomUUID();
        UUID id = library.keep("Anna", draft, " Grid ", drafted()).id();
        assertEquals("Grid", library.keep("Anna", draft, "Again", drafted()).name());
        library.keep("Bo", draft, "Bo's", drafted());
        JsonNode decks = body(send("anna", get("/api/decks/limited")));
        assertEquals(1, decks.size());
        assertEquals("Grid", decks.get(0).get("name").asString());
        assertEquals(Map.of("Hypnotic Specter", 1), library.decksOf("anna").getFirst().sideboard());
        assertEquals(drafted(), library.find("ANNA", id).orElseThrow());
        assertTrue(library.find("Bo", id).isEmpty());
        assertEquals(404, send("Bo", delete("/api/decks/limited/" + id)).getStatus());
        assertEquals(204, send("Anna", delete("/api/decks/limited/" + id)).getStatus());
        assertTrue(library.decksOf("Anna").isEmpty());
        assertEquals(1, library.decksOf("Bo").size());
        assertNotEquals(200, mvc.perform(get("/api/decks/limited")).andReturn().getResponse().getStatus());
    }

    @Test
    void onlyDraftedCardsAndBasicLandsCanBePutIn() throws Exception {
        UUID id = library.keep("Anna", UUID.randomUUID(), "Grid", drafted()).id();
        for (Map<String, Integer> wrong : List.of(Map.of("Swamp", 39, "Mox Jet", 1), Map.of("Swamp", 38, "Black Lotus", 2), Map.of("Swamp", 39))) {
            MockHttpServletResponse answer = change("Anna", id, "Grid", wrong);
            assertEquals(400, answer.getStatus());
            assertEquals("INVALID_DECK", body(answer).get("code").asString());
        }
        assertEquals(400, change("Bo", id, "Mine", Map.of("Swamp", 40)).getStatus());
        assertEquals(400, change("Anna", id, "  ", Map.of("Swamp", 40)).getStatus());
        assertEquals(drafted(), library.find("Anna", id).orElseThrow());
        // The rest of the draft is never lost, so a card that is taken out can come back.
        assertEquals(200, change("Anna", id, "Slower", Map.of("Swamp", 40)).getStatus());
        assertEquals(3, library.decksOf("Anna").getFirst().sideboard().size());
        assertEquals(200, change("Anna", id, "Faster", Map.of("Island", 37, "Black Lotus", 1, "Mind Twist", 1, "Hypnotic Specter", 1)).getStatus());
        assertEquals("Faster", library.decksOf("Anna").getFirst().name());
        assertEquals(Map.of(), library.decksOf("Anna").getFirst().sideboard());
    }

    @Test
    void aDeckIsOnlyTakenFromADraft() throws Exception {
        MockHttpServletResponse answer = send("Anna", post("/api/decks/limited/from-draft").contentType("application/json").content("{\"name\":\"Mine\"}"));
        assertEquals(400, answer.getStatus());
        assertEquals("You are not in a draft", body(answer).get("message").asString());
        DeckList constructed = DeckList.of(CATALOG, Ruleset.SWEDISH, Map.of("Swamp", 60), null);
        assertThrows(IllegalArgumentException.class, () -> library.keep("Anna", UUID.randomUUID(), "Mine", constructed));
    }

    @Test
    void theDecksAreDeletedWithTheAccount() {
        String name = "Lim" + UUID.randomUUID().toString().substring(0, 8), password = UUID.randomUUID().toString();
        accounts.register(name, password);
        library.keep(name, UUID.randomUUID(), "Grid", drafted());
        accounts.delete(name);
        assertTrue(library.decksOf(name).isEmpty());
    }
}
