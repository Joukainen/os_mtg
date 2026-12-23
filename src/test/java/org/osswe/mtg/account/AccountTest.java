package org.osswe.mtg.account;

import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Accounts as the login page uses them: with the real cookie and header, not a test shortcut. No network is used. */
@SpringBootTest
class AccountTest {
    private static final String PASSWORD = "correct horse battery";
    private static final AtomicInteger ADDRESS = new AtomicInteger();

    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    @Autowired private JdbcClient database;
    private MockMvc mvc;
    private String address;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        database.sql("DELETE FROM account").update();
        // Attempts are counted per address, so each test gets its own.
        address = "10.0.0." + ADDRESS.incrementAndGet();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(raw -> { raw.setRemoteAddr(address); return raw; })).andReturn().getResponse();
    }

    private MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request) throws Exception {
        Cookie token = send(get("/api/account")).getCookie("XSRF-TOKEN");
        assertNotNull(token, "The page gets a token without asking for anything special");
        assertFalse(token.isHttpOnly(), "The page must be able to read it");
        return request.cookie(token).header("X-XSRF-TOKEN", token.getValue());
    }

    private MockHttpServletResponse register(String name, String password) throws Exception {
        Map<String, String> body = new HashMap<>();
        body.put("name", name);
        body.put("password", password);
        return send(withToken(post("/api/account/register")).contentType("application/json")
                .content(JsonMapper.shared().writeValueAsString(body)));
    }

    private int login(String name, String password, MockHttpSession session) throws Exception {
        return send(withToken(post("/login")).session(session).param("username", name).param("password", password)).getStatus();
    }

    private String nameOf(MockHttpSession session) throws Exception {
        return send(get("/api/account").session(session)).getContentAsString();
    }

    @Test
    void aNewPlayerCanLogInAndOut() throws Exception {
        assertEquals(201, register("Anna", PASSWORD).getStatus());
        MockHttpSession session = new MockHttpSession();
        assertEquals("{\"name\":null}", nameOf(session));
        assertEquals(204, login("anna", PASSWORD, session));
        assertEquals("{\"name\":\"Anna\"}", nameOf(session), "The name is always the registered one");
        assertEquals(204, send(withToken(post("/logout")).session(session)).getStatus());
        assertTrue(session.isInvalid());
    }

    @Test
    void wrongPasswordsAndUnknownNamesGetTheSameAnswer() throws Exception {
        register("Anna", PASSWORD);
        assertEquals(401, login("Anna", "something else", new MockHttpSession()));
        assertEquals(401, login("Nobody", PASSWORD, new MockHttpSession()));
        assertEquals(401, login("", "", new MockHttpSession()));
    }

    @Test
    void namesAreUniqueWithoutRegardToCase() throws Exception {
        assertEquals(201, register("Åse", PASSWORD).getStatus());
        MockHttpServletResponse taken = register("åSE", PASSWORD);
        assertEquals(409, taken.getStatus());
        assertTrue(taken.getContentAsString().contains("NAME_TAKEN"));
        assertEquals(401, login("Åse", "another password", new MockHttpSession()));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "a, correct horse battery, INVALID_NAME", "null, correct horse battery, INVALID_NAME",
            "a b c, correct horse battery, INVALID_NAME", "<b>anna</b>, correct horse battery, INVALID_NAME",
            "Аnna, correct horse battery, INVALID_NAME", "anna, short, INVALID_PASSWORD", "anna, null, INVALID_PASSWORD",
            "anna, my name is Anna, INVALID_PASSWORD"})
    void badNamesAndPasswordsAreRefused(String name, String password, String code) throws Exception {
        MockHttpServletResponse answer = register(name, password);
        assertEquals(400, answer.getStatus());
        assertTrue(answer.getContentAsString().contains(code), answer.getContentAsString());
        assertEquals(0, database.sql("SELECT COUNT(*) FROM account").query(Integer.class).single());
    }

    @Test
    void shortNamesAreAllowed() throws Exception {
        assertEquals(201, register("Bo", "robots in the garden").getStatus());
    }

    @Test
    void aPasswordThatBcryptWouldCutIsRefused() throws Exception {
        assertEquals(400, register("anna", "å".repeat(37)).getStatus());
        assertEquals(201, register("anna", "å".repeat(36)).getStatus());
    }

    @Test
    void onlyAHashIsStored() throws Exception {
        register("anna", PASSWORD);
        String stored = database.sql("SELECT password_hash FROM account").query(String.class).single();
        assertTrue(stored.startsWith("{bcrypt}$2"));
        assertFalse(stored.contains(PASSWORD));
    }

    @Test
    void otherSitesCannotPostForAPlayer() throws Exception {
        assertEquals(403, send(post("/login").param("username", "anna").param("password", PASSWORD)).getStatus());
        assertEquals(403, send(post("/logout")).getStatus());
        assertEquals(403, send(post("/api/account/register").contentType("application/json").content("{}")).getStatus());
    }

    @Test
    void theSessionChangesWhenLoggingIn() throws Exception {
        register("anna", PASSWORD);
        MockHttpSession session = new MockHttpSession();
        String before = session.getId();
        MockHttpServletRequestBuilder request = withToken(post("/login")).session(session)
                .param("username", "anna").param("password", PASSWORD);
        // A browser sends the id of its session; the test tool leaves it out.
        assertEquals(204, send(request.with(raw -> { raw.setRequestedSessionId(before); return raw; })).getStatus());
        assertNotEquals(before, session.getId());
    }

    @Test
    void guessingIsStoppedForThatAddressOnly() throws Exception {
        register("anna", PASSWORD);
        for (int i = 0; i < 10; i++) assertEquals(401, login("anna", "wrong password", new MockHttpSession()));
        assertEquals(429, login("ANNA", PASSWORD, new MockHttpSession()));
        address = "10.0.1.1";
        assertEquals(204, login("anna", PASSWORD, new MockHttpSession()));
    }

    @Test
    void loggingInOftenIsNotGuessing() throws Exception {
        register("anna", PASSWORD);
        for (int i = 0; i < 12; i++) assertEquals(204, login("anna", PASSWORD, new MockHttpSession()));
    }

    private MockHttpServletResponse delete(String password, MockHttpSession session) throws Exception {
        return send(withToken(post("/api/account/delete")).session(session).contentType("application/json")
                .content(JsonMapper.shared().writeValueAsString(Map.of("password", password))));
    }

    private int rows(String table) { return database.sql("SELECT COUNT(*) FROM " + table).query(Integer.class).single(); }

    @Test
    void aDeletedAccountLeavesNothingBehind() throws Exception {
        for (String table : new String[] {"deck", "profile"}) database.sql("DELETE FROM " + table).update();
        for (String name : new String[] {"Anna", "Bo"}) {
            register(name, PASSWORD);
            String key = AccountService.key(name);
            database.sql("INSERT INTO deck (id, owner_key, name_key, name, main, sideboard) VALUES (?, ?, 'd', 'D', '{}', '{}')").params(name, key).update();
            database.sql("INSERT INTO profile (owner_key, affiliation, hidden) VALUES (?, 'Clan', TRUE)").param(key).update();
        }
        MockHttpSession here = new MockHttpSession(), elsewhere = new MockHttpSession(), other = new MockHttpSession();
        assertEquals(204, login("Anna", PASSWORD, here));
        assertEquals(204, login("Anna", PASSWORD, elsewhere));
        assertEquals(204, login("Bo", PASSWORD, other));

        MockHttpServletResponse wrong = delete("something else", here);
        assertEquals(403, wrong.getStatus());
        assertTrue(wrong.getContentAsString().contains("WRONG_PASSWORD"));
        assertEquals(2, rows("account"));

        assertEquals(204, delete(PASSWORD, here).getStatus());
        for (String table : new String[] {"account", "deck", "profile"}) assertEquals(1, rows(table), table);
        assertEquals("{\"name\":null}", nameOf(here));
        assertEquals("{\"name\":\"Bo\"}", nameOf(other));
        assertEquals(401, login("Anna", PASSWORD, new MockHttpSession()));

        // Somebody else takes the name before the old login is used again.
        assertEquals(201, register("Anna", "another long password").getStatus());
        assertEquals("{\"name\":null}", nameOf(elsewhere));
        assertEquals(1, rows("deck"));
    }

    @Test
    void onlyThePlayerCanDeleteTheAccount() throws Exception {
        register("Anna", PASSWORD);
        assertEquals(401, delete(PASSWORD, new MockHttpSession()).getStatus());
        MockHttpSession session = new MockHttpSession();
        login("Anna", PASSWORD, session);
        assertEquals(403, send(post("/api/account/delete").session(session).contentType("application/json").content("{\"password\":\"" + PASSWORD + "\"}")).getStatus());
        for (int i = 0; i < 9; i++) assertEquals(403, delete("a guess " + i, session).getStatus());
        assertEquals(429, delete(PASSWORD, session).getStatus());
        assertEquals(1, rows("account"));
    }

    @Test
    void browsersAreSentToTheLoginPage() throws Exception {
        MockHttpServletResponse page = send(get("/").accept("text/html"));
        assertEquals(302, page.getStatus());
        assertTrue(page.getRedirectedUrl().endsWith("/login"));
        assertEquals("/login.html", send(get("/login")).getForwardedUrl());
        assertEquals(200, send(get("/login.html")).getStatus());
    }

    @Test
    void attemptsAreAllowedAgainAfterThePeriod() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);
        InstantSource source = now::get;
        AttemptLimiter limiter = new AttemptLimiter(2, Duration.ofMinutes(15), source.withZone(ZoneOffset.UTC));
        assertTrue(limiter.allow("a"));
        assertTrue(limiter.allow("a"));
        assertFalse(limiter.allow("a"));
        assertTrue(limiter.allow("b"));
        now.set(Instant.EPOCH.plus(Duration.ofMinutes(15)));
        assertTrue(limiter.allow("a"));
    }
}
