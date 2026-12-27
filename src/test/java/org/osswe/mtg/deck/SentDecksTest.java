package org.osswe.mtg.deck;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osswe.mtg.account.AccountService;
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
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Decks from one player to another, as the client uses them. No network is used. */
@SpringBootTest
class SentDecksTest {
    private static final Map<String, Integer> MAIN = Map.of("Mountain", 56, "Lightning Bolt", 4);

    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    @Autowired private JdbcClient database;
    @Autowired private DeckLibrary library;
    @Autowired private AccountService accounts;
    /** The limit for each day is kept in memory, so every test has its own names. */
    private String anna, bo, eva;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for (String table : new String[] {"deck", "sent_deck", "blocked_player"}) database.sql("DELETE FROM " + table).update();
        String end = UUID.randomUUID().toString().substring(0, 8);
        anna = "Anna-" + end;
        bo = "Bo-" + end;
        eva = "Eva-" + end;
        for (String name : new String[] {anna, bo, eva}) {
            database.sql("INSERT INTO account (name_key, name, password_hash) VALUES (?, ?, 'x')").params(AccountService.key(name), name).update();
        }
    }

    private MockHttpServletResponse send(String player, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(user(player)).with(csrf())).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse answer) throws Exception {
        return JsonMapper.shared().readTree(answer.getContentAsString(StandardCharsets.UTF_8));
    }

    private UUID save(String player, String name) { return library.save(player, name, MAIN, Map.of("Shatter", 3)).id(); }

    private MockHttpServletResponse give(String from, String to, UUID deck, String text) throws Exception {
        Map<String, Object> request = new HashMap<>();
        request.put("to", to);
        request.put("deck", deck);
        request.put("text", text);
        return send(from, post("/api/decks/sent").contentType("application/json").content(JsonMapper.shared().writeValueAsString(request)));
    }

    private void refused(String message, MockHttpServletResponse answer) throws Exception {
        assertEquals(400, answer.getStatus());
        assertTrue(body(answer).get("message").asString().contains(message), answer.getContentAsString());
    }

    private JsonNode mail(String player) throws Exception { return body(send(player, get("/api/decks/sent"))); }

    private void block(String player, String other, boolean blocked) throws Exception {
        assertEquals(204, send(player, post("/api/decks/sent/block").contentType("application/json")
                .content(JsonMapper.shared().writeValueAsString(Map.of("player", other, "blocked", blocked)))).getStatus());
    }

    @Test
    void aDeckArrivesWithItsMessageAndCanBeKept() throws Exception {
        assertEquals(204, give(anna, bo.toUpperCase(), save(anna, "Burn"), " Try this one! <b>æøå</b> ").getStatus());
        JsonNode waiting = mail(bo).get("waiting").get(0);
        assertEquals(anna, waiting.get("from").asString());
        assertEquals("Burn", waiting.get("name").asString());
        assertEquals("Try this one! <b>æøå</b>", waiting.get("text").asString());
        assertEquals(4, waiting.get("main").get("Lightning Bolt").asInt());
        assertTrue(mail(anna).get("waiting").isEmpty());

        String keep = "/api/decks/sent/" + waiting.get("id").asString() + "/keep";
        refused("not here", send(eva, post(keep)));
        assertEquals("Burn", body(send(bo, post(keep))).get("name").asString());
        assertEquals(3, library.decksOf(bo).getFirst().sideboard().get("Shatter"));
        assertTrue(mail(bo).get("waiting").isEmpty());
        refused("not here", send(bo, post(keep)));
        assertEquals(1, library.decksOf(bo).size());
    }

    @Test
    void aKeptDeckNeverReplacesOneOfThePlayersOwn() throws Exception {
        String longName = "B".repeat(DeckLibrary.MAXIMUM_NAME_LENGTH);
        UUID own = library.save(bo, longName, Map.of("Island", 60), Map.of()).id(), deck = save(anna, longName);
        for (int i = 0; i < 2; i++) {
            assertEquals(204, give(anna, bo, deck, null).getStatus());
            assertEquals(200, send(bo, post("/api/decks/sent/" + mail(bo).get("waiting").get(0).get("id").asString() + "/keep")).getStatus());
        }
        assertEquals(3, library.decksOf(bo).size());
        assertEquals(Map.of("Island", 60), library.decksOf(bo).stream().filter(saved -> saved.id().equals(own)).findFirst().orElseThrow().main());
        assertTrue(library.decksOf(bo).stream().anyMatch(saved -> saved.name().endsWith(" from " + anna + " 2")));
    }

    @Test
    void onlyOnesOwnDeckCanBeSentAndOnlyToAPlayer() throws Exception {
        UUID deck = save(anna, "Burn");
        refused("Save the deck first", give(eva, bo, deck, ""));
        refused("no player", give(anna, "Nobody", deck, ""));
        refused("no player", give(anna, null, deck, ""));
        refused("already have", give(anna, anna, deck, ""));
        refused("at most 200", give(anna, bo, deck, "x".repeat(201)));
        refused("one line", give(anna, bo, deck, "a\nb"));
        assertTrue(mail(bo).get("waiting").isEmpty());
        assertEquals(401, mvc.perform(get("/api/decks/sent")).andReturn().getResponse().getStatus());
    }

    @Test
    void aBlockedPlayerIsNotToldAndNothingArrives() throws Exception {
        UUID deck = save(anna, "Burn");
        assertEquals(204, give(anna, bo, deck, "one").getStatus());
        block(bo, anna, true);
        assertTrue(mail(bo).get("waiting").isEmpty(), "What waited is thrown away");
        assertEquals(anna, mail(bo).get("blocked").get(0).asString());
        assertEquals(204, give(anna, bo, deck, "two").getStatus());
        assertTrue(mail(bo).get("waiting").isEmpty());
        assertEquals(204, give(eva, bo, save(eva, "Other"), "").getStatus());
        assertEquals(1, mail(bo).get("waiting").size());
        block(bo, anna, false);
        assertEquals(204, give(anna, bo, deck, "three").getStatus());
        assertEquals(2, mail(bo).get("waiting").size());
    }

    @Test
    void nobodyCanFillAnotherPlayersList() throws Exception {
        UUID deck = save(anna, "Burn");
        for (int i = 0; i < SentDecks.MAXIMUM_FROM_ONE; i++) assertEquals(204, give(anna, bo, deck, "").getStatus());
        refused("has not looked", give(anna, bo, deck, ""));
        for (int i = SentDecks.MAXIMUM_FROM_ONE; i < SentDecks.MAXIMUM_PER_DAY; i++) {
            assertEquals(204, give(anna, eva, deck, "").getStatus());
            assertEquals(204, send(eva, delete("/api/decks/sent/" + mail(eva).get("waiting").get(0).get("id").asString())).getStatus());
        }
        refused("a day", give(anna, eva, deck, ""));
    }

    @Test
    void whatNobodyTakesIsDeletedAndADeletedAccountLeavesNothing() throws Exception {
        UUID deck = save(anna, "Burn");
        give(anna, bo, deck, "");
        String id = mail(bo).get("waiting").get(0).get("id").asString();
        assertEquals(404, send(eva, delete("/api/decks/sent/" + id)).getStatus());
        database.sql("UPDATE sent_deck SET sent_at = sent_at - ?").param(SentDecks.KEPT.toSeconds() + 60).update();
        assertTrue(mail(bo).get("waiting").isEmpty());

        give(anna, bo, deck, "");
        give(bo, eva, save(bo, "Mine"), "");
        block(eva, anna, true);
        accounts.delete(anna);
        assertTrue(mail(bo).get("waiting").isEmpty());
        assertEquals(0, database.sql("SELECT count(*) FROM blocked_player").query(Integer.class).single());
        assertEquals(1, mail(eva).get("waiting").size());
    }
}
