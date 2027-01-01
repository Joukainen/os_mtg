package org.osswe.mtg.deck;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Saved decks as the client uses them. No network is used. */
@SpringBootTest
class DeckLibraryTest {
    private static final Map<String, Integer> MAIN = Map.of("Mountain", 56, "Lightning Bolt", 4);

    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    @Autowired private JdbcClient database;
    @Autowired private DeckLibrary library;
    @Autowired private org.osswe.mtg.account.AccountService accounts;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        database.sql("DELETE FROM deck").update();
        database.sql("DELETE FROM deck_plan").update();
    }

    private MockHttpServletResponse send(String player, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(user(player)).with(csrf())).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse answer) throws Exception {
        return JsonMapper.shared().readTree(answer.getContentAsString(StandardCharsets.UTF_8));
    }

    private MockHttpServletResponse save(String player, String name, Map<String, Integer> main, Map<String, Integer> sideboard) throws Exception {
        return send(player, post("/api/decks").contentType("application/json")
                .content(JsonMapper.shared().writeValueAsString(Map.of("name", name, "main", main, "sideboard", sideboard))));
    }

    private JsonNode decks(String player) throws Exception { return body(send(player, get("/api/decks"))); }

    @Test
    void aDeckIsSavedWithItsSideboardAndCanBeReplacedAndDeleted() throws Exception {
        JsonNode saved = body(save("Anna", " Burn ", MAIN, Map.of("Red Elemental Blast", 4, "Shatter", 3)));
        assertEquals("Burn", saved.get("name").asString());
        assertTrue(saved.get("problem").isNull(), saved.toString());
        assertEquals(saved, decks("anna").get(0));
        assertEquals(4, saved.get("sideboard").get("Red Elemental Blast").asInt());

        JsonNode replaced = body(save("Anna", "BURN", MAIN, Map.of()));
        assertEquals(saved.get("id"), replaced.get("id"));
        assertEquals(1, decks("Anna").size());
        assertTrue(decks("Anna").get(0).get("sideboard").isEmpty());

        assertEquals(204, send("Anna", delete("/api/decks/" + saved.get("id").asString())).getStatus());
        assertTrue(decks("Anna").isEmpty());
    }

    private MockHttpServletResponse plan(String player, String deck, Object plans) throws Exception {
        return send(player, post("/api/decks/" + deck + "/plans").contentType("application/json").content(JsonMapper.shared().writeValueAsString(plans)));
    }

    @Test
    void aPlanIsKeptWithTheDeckUntilTheDeckIsDeleted() throws Exception {
        Map<String, Integer> side = Map.of("Red Elemental Blast", 4, "Shatter", 3);
        String id = body(save("Anna", "Burn", MAIN, side)).get("id").asString();
        assertTrue(decks("Anna").get(0).get("plans").isEmpty());
        Map<String, Object> blue = Map.of("name", " Against blue ", "in", Map.of("Red Elemental Blast", 4), "out", Map.of("Lightning Bolt", 4));

        JsonNode planned = body(plan("Anna", id, java.util.List.of(blue)));
        assertEquals("Against blue", planned.get("plans").get(0).get("name").asString());
        assertEquals(planned, decks("Anna").get(0));
        // The deck can be changed and saved again without losing it, also when the plan does not fit any more.
        JsonNode changed = body(save("Anna", "Burn", MAIN, Map.of("Shatter", 3)));
        assertEquals(planned.get("plans"), changed.get("plans"));
        Map<String, Object> artifacts = Map.of("name", "Artifacts", "in", Map.of("Shatter", 2), "out", Map.of("Mountain", 2));
        assertEquals(2, body(plan("Anna", id, java.util.List.of(JsonMapper.shared().convertValue(planned.get("plans").get(0), Map.class), artifacts))).get("plans").size());

        assertEquals(404, plan("Bert", id, java.util.List.of()).getStatus());
        assertEquals(2, decks("Anna").get(0).get("plans").size());
        send("Bert", delete("/api/decks/" + id));
        assertEquals(2, decks("Anna").get(0).get("plans").size());
        send("Anna", delete("/api/decks/" + id));
        assertEquals(0, database.sql("SELECT COUNT(*) FROM deck_plan").query(Integer.class).single());
    }

    @Test
    void thePlansAreDeletedWithTheAccount() throws Exception {
        for (String name : java.util.List.of("Anna", "Bert")) {
            String id = body(save(name, "Burn", MAIN, Map.of("Shatter", 3))).get("id").asString();
            plan(name, id, java.util.List.of(Map.of("name", "Artifacts", "in", Map.of("Shatter", 2), "out", Map.of("Mountain", 2))));
        }
        accounts.delete("Anna");
        assertEquals(1, database.sql("SELECT COUNT(*) FROM deck_plan").query(Integer.class).single());
        assertEquals(1, decks("Bert").get(0).get("plans").size());
    }

    @Test
    void aPlanThatCannotBeUsedIsRefused() throws Exception {
        String id = body(save("Anna", "Burn", MAIN, Map.of("Shatter", 3))).get("id").asString();
        Map<String, Integer> two = Map.of("Shatter", 2), bolts = Map.of("Lightning Bolt", 2);
        Map<String, Object> good = Map.of("name", "Same", "in", two, "out", bolts);
        for (Object wrong : java.util.List.of(
                java.util.List.of(Map.of("name", "", "in", two, "out", bolts)), java.util.List.of(Map.of("name", "a".repeat(61), "in", two, "out", bolts)),
                java.util.List.of(Map.of("name", "Too many in", "in", Map.of("Shatter", 4), "out", Map.of("Mountain", 4))), java.util.List.of(Map.of("name", "Too many out", "in", two, "out", Map.of("Lightning Bolt", 5))),
                java.util.List.of(Map.of("name", "Uneven", "in", two, "out", Map.of("Mountain", 1))), java.util.List.of(Map.of("name", "Empty", "in", Map.of(), "out", Map.of())),
                java.util.List.of(Map.of("name", "Unknown", "in", Map.of("No Such Card", 1), "out", Map.of("Mountain", 1))), java.util.List.of(Map.of("name", "Negative", "in", Map.of("Shatter", -1), "out", Map.of("Mountain", -1))),
                java.util.List.of(good, Map.of("name", "SAME", "in", two, "out", bolts)), java.util.Collections.nCopies(11, good))) {
            assertEquals(400, plan("Anna", id, wrong).getStatus(), wrong.toString());
        }
        assertTrue(decks("Anna").get(0).get("plans").isEmpty());
    }

    @Test
    void premodernIsClosedUntilTheServerIsOpenedForIt() throws Exception {
        assertEquals(java.util.List.of("SWEDISH", "ATLANTIC", "ETERNAL_CENTRAL", "PACIFIC", "X_POINTS"),
                body(send("Anna", get("/api/decks/rulesets"))).valueStream().map(ruleset -> ruleset.get("id").asString()).toList());
        assertTrue(library.sharedDecks().stream().noneMatch(deck -> deck.name().equals("Sligh")));
        assertEquals(404, send("Anna", get("/api/decks/premodern-cards")).getStatus());
        assertNotEquals(200, save("Anna", "New", Map.of("Mountain", 56, "Jackal Pup", 4), Map.of()).getStatus());
    }

    @Test
    void nobodyElseCanSeeReplaceOrDeleteADeck() throws Exception {
        JsonNode saved = body(save("Anna", "Secret", MAIN, Map.of()));
        String path = "/api/decks/" + saved.get("id").asString();
        assertTrue(decks("Bo").isEmpty());
        assertEquals(404, send("Bo", delete(path)).getStatus());
        save("Bo", "Secret", Map.of("Island", 60), Map.of());
        assertEquals(saved, decks("Anna").get(0));
        assertEquals(401, mvc.perform(get("/api/decks")).andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(delete(path).with(user("Anna"))).andReturn().getResponse().getStatus(), "Another website cannot delete it");
        assertEquals(1, decks("Anna").size());
    }

    @Test
    void everyPlayerGetsTheSharedDecksButNobodyCanChangeThem() throws Exception {
        JsonNode shared = body(send("Anna", get("/api/decks/shared")));
        assertEquals(shared, body(send("Bo", get("/api/decks/shared"))));
        assertEquals(java.util.List.of("Robs 2.0 by Baronen", "Weenie Special by LeifisLeif", "Angels in Stasis arguing by Joukainen",
                "Grixis Tempo Flying by Joukainen", "UWb Midrange by Monomachos", "The Priest Brought a Rocketlauncher by Baronen", "The Deck by "),
                shared.valueStream().map(deck -> deck.get("name").asString() + " by " + deck.get("creator").asString()).toList());
        JsonNode robs = shared.get(0);
        assertEquals("Robs 2.0", robs.get("name").asString());
        assertEquals(61, robs.get("main").valueStream().mapToInt(JsonNode::asInt).sum());
        assertEquals(15, robs.get("sideboard").valueStream().mapToInt(JsonNode::asInt).sum());
        assertEquals("Baronen", robs.get("creator").asString());
        assertTrue(decks("Anna").isEmpty(), "They are not among the player's own decks");

        assertEquals(404, send("Anna", delete("/api/decks/" + robs.get("id").asString())).getStatus());
        JsonNode copy = body(save("Anna", "Robs 2.0", MAIN, Map.of()));
        assertNotEquals(robs.get("id"), copy.get("id"));
        assertEquals(shared, body(send("Anna", get("/api/decks/shared"))));
        assertEquals(401, mvc.perform(get("/api/decks/shared")).andReturn().getResponse().getStatus());
    }

    @Test
    void aDeckThatBreaksARuleIsNotSavedAndSaysWhy() throws Exception {
        MockHttpServletResponse answer = save("Anna", "Draft", Map.of("Mountain", 10, "Lightning Bolt", 3), Map.of("Lightning Bolt", 2, "Plains", 14));
        assertEquals(400, answer.getStatus());
        String problem = body(answer).get("message").asString();
        assertTrue(problem.contains("13 cards") && problem.contains("5 copies of Lightning Bolt") && problem.contains("16 cards"), problem);
        assertFalse(problem.contains("Plains"));
        MockHttpServletResponse lotus = save("Anna", "Two lotus", Map.of("Mountain", 58, "Black Lotus", 2), Map.of());
        assertEquals(400, lotus.getStatus());
        assertTrue(body(lotus).get("message").asString().contains("2 copies of Black Lotus; it is restricted"), body(lotus).toString());
        assertTrue(decks("Anna").isEmpty());
    }

    @Test
    void aDeckCanFollowOtherRulesThanTheSwedish() throws Exception {
        JsonNode burn = body(save("Anna", "Burn", MAIN, Map.of()));
        assertEquals("[\"SWEDISH\",\"ATLANTIC\",\"ETERNAL_CENTRAL\",\"PACIFIC\",\"X_POINTS\"]", burn.get("rulesets").toString());
        JsonNode strips = body(save("Anna", "Strips", Map.of("Mountain", 56, "Strip Mine", 4), Map.of()));
        assertEquals("[\"ETERNAL_CENTRAL\",\"PACIFIC\"]", strips.get("rulesets").toString());
        assertTrue(strips.get("problem").isNull());
        assertEquals(strips, decks("Anna").get(1));
        for (JsonNode shared : body(send("Bo", get("/api/decks/shared")))) assertEquals("SWEDISH", shared.get("rulesets").get(0).asString());
    }

    @Test
    void theRulesetsAreExplained() throws Exception {
        JsonNode rulesets = body(send("Anna", get("/api/decks/rulesets")));
        assertEquals(5, rulesets.size());
        assertEquals(java.util.List.of("SWEDISH", "Swedish", false, 0, 22), java.util.List.of(rulesets.get(0).get("id").asString(), rulesets.get(0).get("title").asString(),
                rulesets.get(0).get("manaBurn").asBoolean(), rulesets.get(0).get("maximumPoints").asInt(), rulesets.get(0).get("restricted").size()));
        assertEquals(java.util.List.of(10, 6, 27), java.util.List.of(rulesets.get(4).get("maximumPoints").asInt(), rulesets.get(4).get("points").get("Ancestral Recall").asInt(),
                rulesets.get(4).get("points").size()));
    }

    @Test
    void impossibleDecksAreRefused() throws Exception {
        for (MockHttpServletResponse answer : java.util.List.of(save("Anna", " ", MAIN, Map.of()), save("Anna", "x".repeat(61), MAIN, Map.of()),
                save("Anna", "a\nb", MAIN, Map.of()), save("Anna", "Empty", Map.of(), Map.of()), save("Anna", "Zero", Map.of("Mountain", 0), Map.of()),
                save("Anna", "Unknown", MAIN, Map.of("Tarmogoyf", 1)))) {
            assertEquals(400, answer.getStatus());
            assertFalse(body(answer).get("message").asString().isBlank());
        }
        assertEquals(400, send("Anna", post("/api/decks").contentType("application/json").content("{\"name\":\"x\",\"main\":{\"Mountain\":null}}")).getStatus());
        assertEquals(400, send("Anna", delete("/api/decks/nothing")).getStatus());
        assertEquals(404, send("Anna", delete("/api/decks/" + UUID.randomUUID())).getStatus());
        assertTrue(decks("Anna").isEmpty());
    }

    @Test
    void theNumberOfDecksIsLimitedButOldOnesCanStillBeChanged() {
        for (int i = 0; i < DeckLibrary.MAXIMUM_DECKS; i++) library.save("Anna", "Deck " + i, MAIN, Map.of());
        assertThrows(IllegalArgumentException.class, () -> library.save("Anna", "One more", MAIN, Map.of()));
        library.save("Anna", "deck 7", Map.of("Island", 60), Map.of());
        library.save("Bo", "First", MAIN, Map.of());
        assertEquals(DeckLibrary.MAXIMUM_DECKS, library.decksOf("Anna").size());
    }
}
