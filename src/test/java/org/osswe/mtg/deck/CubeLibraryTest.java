package org.osswe.mtg.deck;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.draft.Cube;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Saved cubes as the client uses them. No network is used. */
@SpringBootTest
class CubeLibraryTest {
    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    @Autowired private JdbcClient database;
    @Autowired private CubeLibrary library;
    @Autowired private AccountService accounts;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        database.sql("DELETE FROM cube").update();
    }

    private MockHttpServletResponse send(String player, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(user(player)).with(csrf())).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse answer) throws Exception {
        return JsonMapper.shared().readTree(answer.getContentAsString(StandardCharsets.UTF_8));
    }

    private MockHttpServletResponse save(String player, String name, List<String> cards) throws Exception {
        return send(player, post("/api/cubes").contentType("application/json").content(JsonMapper.shared().writeValueAsString(Map.of("name", name, "cards", cards))));
    }

    private JsonNode cubes(String player) throws Exception { return body(send(player, get("/api/cubes"))); }

    @Test
    void aCubeIsSavedReplacedAndDeleted() throws Exception {
        JsonNode saved = body(save("Anna", " Old friends ", List.of("Serra Angel", "Black Lotus", "Juz\u00e1m Djinn")));
        assertEquals("Old friends", saved.get("name").asString());
        assertEquals("[\"Black Lotus\",\"Juz\u00e1m Djinn\",\"Serra Angel\"]", saved.get("cards").toString());
        assertEquals(saved, cubes("anna").get(0));

        JsonNode replaced = body(save("Anna", "OLD FRIENDS", List.of("Serra Angel")));
        assertEquals(saved.get("id"), replaced.get("id"));
        assertEquals(1, cubes("Anna").size());
        assertEquals(204, send("Anna", delete("/api/cubes/" + saved.get("id").asString())).getStatus());
        assertTrue(cubes("Anna").isEmpty());
    }

    @Test
    void aCubeIsOnlyForItsOwner() throws Exception {
        String id = body(save("Anna", "Mine", List.of("Serra Angel"))).get("id").asString();
        assertTrue(cubes("Bo").isEmpty());
        assertEquals(404, send("Bo", delete("/api/cubes/" + id)).getStatus());
        assertTrue(library.find("Bo", UUID.fromString(id)).isEmpty());
        assertEquals("Mine", library.find("ANNA", UUID.fromString(id)).orElseThrow().name());
        assertEquals(401, mvc.perform(get("/api/cubes")).andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(post("/api/cubes").with(user("Anna")).contentType("application/json").content("{}")).andReturn().getResponse().getStatus());
        accounts.delete("Anna");
        assertTrue(cubes("Anna").isEmpty());
    }

    @Test
    void whatCannotBeDraftedIsRefused() throws Exception {
        for (List<String> cards : List.of(List.<String>of(), List.of("Serra Angel", "Serra Angel"), List.of("No such card"), List.of("Island"), List.of("Contract from Below"), List.of("Hymn to Tourach"))) {
            MockHttpServletResponse answer = save("Anna", "Cube", cards);
            assertEquals(400, answer.getStatus(), cards.toString());
            assertEquals("INVALID_CUBE", body(answer).get("code").asString());
        }
        assertEquals(400, save("Anna", " ", List.of("Serra Angel")).getStatus());
        assertEquals(400, save("Anna", "x".repeat(61), List.of("Serra Angel")).getStatus());
        assertEquals(400, send("Anna", post("/api/cubes").contentType("application/json").content("{\"name\":\"x\",\"cards\":[null]}")).getStatus());
        assertEquals(400, send("Anna", post("/api/cubes").contentType("application/json").content("{}")).getStatus());
        assertTrue(cubes("Anna").isEmpty());
    }

    @Test
    void thePageKnowsEveryCardThatCanBeDrafted() throws Exception {
        JsonNode file;
        try (var in = getClass().getResourceAsStream("/static/data/cube-cards.json")) { file = JsonMapper.shared().readTree(in.readAllBytes()); }
        assertEquals(Cube.ofAll(CardCatalog.load(), true).cards().stream().map(card -> card.name()).sorted().toList(), file.get("cards").propertyNames().stream().sorted().toList());
        for (JsonNode card : file.get("cards")) assertTrue(card.get(0).asInt() >= 1 && card.get(0).asInt() <= 5);
    }

    @Test
    void everyCardCanBeInOneCubeAndThereIsRoomForFiftyCubes() throws Exception {
        List<String> all = Cube.ofAll(CardCatalog.load(), true).cards().stream().map(card -> card.name()).toList();
        MockHttpServletResponse answer = save("Anna", "All", all);
        assertEquals(200, answer.getStatus(), answer.getContentAsString());
        assertEquals(all.size(), body(answer).get("cards").size());
        for (int number = 1; number < 50; number++) library.save("Anna", "Cube " + number, List.of("Serra Angel"));
        assertEquals(400, save("Anna", "One more", List.of("Serra Angel")).getStatus());
        assertEquals(200, save("Anna", "Cube 7", List.of("Black Lotus")).getStatus());
    }
}
