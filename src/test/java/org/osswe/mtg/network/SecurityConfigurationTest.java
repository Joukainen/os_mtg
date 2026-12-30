package org.osswe.mtg.network;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The login page and the client's styles and scripts are public; everything else still needs a login. Runs without a network. */
@SpringBootTest
class SecurityConfigurationTest {
    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    private MockMvc mvc;

    @BeforeEach
    void setUp() { mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build(); }

    @ParameterizedTest
    @ValueSource(strings = {"/login.html", "/img/cellar.webp", "/security", "/security.html", "/faq", "/faq.html", "/contest.html", "/tv", "/tv.html", "/api/tv", "/img/battlefields/bayou.jpg", "/img/os-logo.png", "/img/os-badge.png", "/css/app.css", "/js/app.js", "/actuator/health", "/api/program"})
    void clientFilesNeedNoLogin(String path) throws Exception {
        // The files belong to the client branch, so "not found" is fine here; being stopped is not.
        int status = mvc.perform(get(path)).andReturn().getResponse().getStatus();
        assertTrue(status == 200 || status == 404, path + " answered " + status);
    }

    /** An installed client asks before anybody logs in. */
    @Test
    void theProtocolVersionNeedsNoLogin() throws Exception {
        var answer = mvc.perform(get("/api/protocol")).andReturn().getResponse();
        assertEquals(200, answer.getStatus());
        assertEquals("{\"version\":" + ClientProtocol.VERSION + ",\"oldest\":" + ClientProtocol.OLDEST + "}", answer.getContentAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/ws/games", "/actuator/info", "/anything", "/application.yml", "/cards/card-data.json", "/api/start-picture", "/api/locked-sleeves/tryllepapp", "/api/grid-wins?player=Anna", "/api/playmats", "/api/playmats/playmat", "/api/rating-rules", "/api/problems", "/private/playmat/playmat-start.jpg"})
    void everythingElseNeedsALogin(String path) throws Exception {
        assertEquals(401, mvc.perform(get(path)).andReturn().getResponse().getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/login", "/", "/js/app.js", "/actuator/health"})
    void theBrowserOnlyRunsScriptsOfThisServer(String path) throws Exception {
        var answer = mvc.perform(get(path)).andReturn().getResponse();
        assertEquals(SecurityConfiguration.CONTENT_POLICY, answer.getHeader("Content-Security-Policy"));
        assertFalse(SecurityConfiguration.CONTENT_POLICY.contains("unsafe"));
        assertEquals("same-origin", answer.getHeader("Referrer-Policy"));
        assertEquals("nosniff", answer.getHeader("X-Content-Type-Options"));
    }

    /** Cloudflare lies in between, and would otherwise put a script of its own into the pages. */
    @ParameterizedTest
    @ValueSource(strings = {"/login.html", "/security.html", "/faq.html", "/contest.html", "/tv.html"})
    void nobodyMayChangeAPageOnTheWay(String path) throws Exception {
        assertEquals(SecurityConfiguration.UNCHANGED, mvc.perform(get(path)).andReturn().getResponse().getHeader("Cache-Control"));
    }

    /** The policy stops these in the browser, so a page that has them would not work. */
    @Test
    void noPageHasScriptsOrStylesOfItsOwn() throws Exception {
        var pages = new org.springframework.core.io.support.PathMatchingResourcePatternResolver().getResources("classpath:/static/*.html");
        assertTrue(pages.length >= 3);
        for (var page : pages) {
            String html = page.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            assertFalse(java.util.regex.Pattern.compile("<style|\\sstyle\\s*=|\\son[a-z]+\\s*=|<script(?![^>]*\\ssrc=\"/)|(src|action)\\s*=\\s*\"(https?:)?//", java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(html).find(), page.getFilename());
        }
    }

    @Test
    void publicFilesCannotBePostedTo() throws Exception {
        assertEquals(403, mvc.perform(post("/login.html")).andReturn().getResponse().getStatus());
    }
}
