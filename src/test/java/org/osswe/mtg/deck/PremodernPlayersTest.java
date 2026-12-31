package org.osswe.mtg.deck;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** A server where Premodern is open for some accounts only. For the others it must be the same as when it is closed. */
@SpringBootTest(properties = "os-swe.premodern-players= Anna,BO ")
class PremodernPlayersTest {
    private static final Map<String, Integer> NEW = Map.of("Mountain", 56, "Jackal Pup", 4), OLD = Map.of("Mountain", 56, "Lightning Bolt", 4);

    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    @Autowired private JdbcClient database;
    @Autowired private DeckLibrary library;
    @Autowired private SentDecks sent;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for (String table : new String[] {"deck", "sent_deck"}) database.sql("DELETE FROM " + table).update();
        for (String name : List.of("Anna", "Bo", "Cilla")) {
            database.sql("INSERT INTO account (name_key, name, password_hash) VALUES (?, ?, 'x') ON CONFLICT DO NOTHING").params(AccountService.key(name), name).update();
        }
    }

    private MockHttpServletResponse send(String player, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(user(player)).with(csrf())).andReturn().getResponse();
    }

    private String text(String player, String path) throws Exception { return send(player, get(path)).getContentAsString(StandardCharsets.UTF_8); }

    private List<String> rulesets(String player) throws Exception {
        return JsonMapper.shared().readTree(text(player, "/api/decks/rulesets")).valueStream().map(ruleset -> ruleset.get("id").asString()).toList();
    }

    private MockHttpServletResponse save(String player, Map<String, Integer> main) throws Exception {
        return send(player, post("/api/decks").contentType("application/json").content(JsonMapper.shared().writeValueAsString(Map.of("name", "Deck", "main", main, "sideboard", Map.of()))));
    }

    @Test
    void theChosenPlayersHaveThePremodernRulesDecksAndCards() throws Exception {
        for (String player : List.of("Anna", "anna", "Bo")) {
            assertTrue(rulesets(player).contains("PREMODERN"), player);
            assertTrue(text(player, "/api/decks/shared").contains("Stiflenought"), player);
            JsonNode cards = JsonMapper.shared().readTree(text(player, "/api/decks/premodern-cards")).get("cards");
            assertTrue(cards.valueStream().anyMatch(card -> card.get("name").asString().equals("Goblin Lackey")), player);
        }
        assertEquals(200, save("Anna", NEW).getStatus());
    }

    @Test
    void nobodyElseSeesAnythingOfIt() throws Exception {
        assertEquals(List.of("SWEDISH", "ATLANTIC", "ETERNAL_CENTRAL", "PACIFIC", "X_POINTS"), rulesets("Cilla"));
        String shared = text("Cilla", "/api/decks/shared");
        assertFalse(shared.contains("PREMODERN") || shared.contains("Stiflenought") || shared.contains("Goblin Lackey"));
        assertEquals(404, send("Cilla", get("/api/decks/premodern-cards")).getStatus());
        assertEquals(404, send("Cilla", get("/data/premodern-cards.json")).getStatus());
        assertEquals(401, mvc.perform(get("/api/decks/premodern-cards")).andReturn().getResponse().getStatus());

        MockHttpServletResponse refused = save("Cilla", NEW);
        assertEquals(400, refused.getStatus());
        assertTrue(refused.getContentAsString().contains("Unknown card: Jackal Pup"));
        String saved = save("Cilla", OLD).getContentAsString();
        assertTrue(saved.contains("SWEDISH") && !saved.contains("PREMODERN"), saved);
    }

    @Test
    void theOldSchoolDecksAreTheSameForEverybody() {
        List<String> old = library.sharedDecks("Cilla").stream().map(DeckLibrary.SharedDeck::name).toList();
        assertFalse(old.isEmpty());
        assertEquals(old, library.sharedDecks("Anna").stream().filter(deck -> !deck.rulesets().equals(List.of(Ruleset.PREMODERN))).map(DeckLibrary.SharedDeck::name).toList());
        assertEquals(new CardAccess(false, List.of()).all().all().size(), new CardAccess(false, List.of("Anna")).of("Cilla").all().size());
    }

    @Test
    void aDeckCanOnlyBeSentToSomebodyWhoCanUseIt() {
        UUID deck = library.save("Anna", "Pups", NEW, Map.of()).id();
        assertEquals("Cilla cannot play by the Premodern rules here yet", assertThrows(IllegalArgumentException.class, () -> sent.send("Anna", "cilla", deck, "")).getMessage());
        assertTrue(sent.mailOf("Cilla").waiting().isEmpty());
        sent.send("Anna", "Bo", deck, "");
        assertEquals("Pups", sent.keep("Bo", sent.mailOf("Bo").waiting().getFirst().id()).name());
        sent.send("Anna", "Cilla", library.save("Anna", "Bolts", OLD, Map.of()).id(), "");
        assertEquals(1, sent.mailOf("Cilla").waiting().size());
    }

    /** A list always makes it narrower, whatever the other setting says. */
    @Test
    void theNamesDecideWhenThereAreSome() {
        assertFalse(isOpen(new CardAccess(false, List.of()), "Anna"));
        assertTrue(isOpen(new CardAccess(true, List.of()), "Anna"));
        assertTrue(isOpen(new CardAccess(true, List.of("Anna")), "Anna"));
        assertFalse(isOpen(new CardAccess(true, List.of("Anna")), "Cilla"));
        assertFalse(isOpen(new CardAccess(false, List.of("", " ")), ""));
        assertFalse(isOpen(new CardAccess(false, List.of("Anna", " ")), ""));
        assertTrue(CardAccess.forAll(CardCatalog.load(true)).of("Cilla").rulesets().contains(Ruleset.PREMODERN));
    }

    private static boolean isOpen(CardAccess access, String player) { return access.of(player).rulesets().contains(Ruleset.PREMODERN); }
}
