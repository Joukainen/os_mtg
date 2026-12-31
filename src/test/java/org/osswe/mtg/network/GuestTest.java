package org.osswe.mtg.network;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.osswe.mtg.account.Guest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Somebody without an account gets a login that opens the game, and nothing else. Runs without a network. */
@SpringBootTest
class GuestTest {
    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    private MockMvc mvc;

    @BeforeEach
    void setUp() { mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build(); }

    /** Each test comes from an address of its own, since only a few guests can come from the same one. */
    private MockHttpSession enter(String address) throws Exception {
        var answer = mvc.perform(post("/api/guest").with(csrf()).with(request -> { request.setRemoteAddr(address); return request; })).andReturn();
        assertEquals(204, answer.getResponse().getStatus());
        return (MockHttpSession) answer.getRequest().getSession(false);
    }

    private String account(MockHttpSession login) throws Exception { return mvc.perform(get("/api/account").session(login)).andReturn().getResponse().getContentAsString(); }

    @Test
    void aGuestGetsANameThatNoAccountCanHave() throws Exception {
        String one = account(enter("10.1.0.1")), two = account(enter("10.1.0.1"));
        assertTrue(one.matches("\\{\"(name\":\"Guest \\d+\",\"guest\":true|guest\":true,\"name\":\"Guest \\d+\")}"), one);
        assertNotEquals(one, two);
        assertTrue(Guest.isGuest("Guest 1"));
        assertFalse(Guest.isGuest("Guest1"));
    }

    @Test
    void whoeverIsLoggedInStaysTheSame() throws Exception {
        MockHttpSession login = enter("10.1.0.2");
        String before = account(login);
        assertEquals(204, mvc.perform(post("/api/guest").with(csrf()).session(login)).andReturn().getResponse().getStatus());
        assertEquals(before, account(login));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/data/card-catalog-preview.json", "/api/decks", "/api/decks/shared", "/api/decks/rulesets", "/api/own-cards", "/api/playmats"})
    void thePageOpensForAGuest(String path) throws Exception {
        assertEquals(200, mvc.perform(get(path).session(enter("10.1.1." + Math.floorMod(path.hashCode(), 250)))).andReturn().getResponse().getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/start-picture", "/api/playmats/playmat", "/api/locked-sleeves/tryllepapp", "/api/problems", "/api/grid-wins?player=Anna", "/api/cubes", "/api/decks/premodern-cards"})
    void aGuestCannotReadWhatIsForPlayers(String path) throws Exception {
        assertEquals(403, mvc.perform(get(path).session(enter("10.1.2." + Math.floorMod(path.hashCode(), 250)))).andReturn().getResponse().getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/decks", "/api/decks/sent", "/api/decks/sent/block", "/api/cubes", "/api/problem", "/api/account/avatar", "/api/account/delete", "/api/decks/limited/from-draft"})
    void aGuestCannotStoreAnything(String path) throws Exception {
        var request = post(path).with(csrf()).contentType("application/json").content("{}").session(enter("10.1.3." + Math.floorMod(path.hashCode(), 250)));
        assertEquals(403, mvc.perform(request).andReturn().getResponse().getStatus());
    }

    @Test
    void onlyAFewGuestsComeFromTheSamePlace() throws Exception {
        for (int number = 0; number < 20; number++) enter("10.1.0.3");
        assertEquals(429, mvc.perform(post("/api/guest").with(csrf()).with(request -> { request.setRemoteAddr("10.1.0.3"); return request; })).andReturn().getResponse().getStatus());
    }

    @Test
    void anotherPageCannotMakeAGuest() throws Exception {
        assertEquals(403, mvc.perform(post("/api/guest")).andReturn().getResponse().getStatus());
    }
}
