package org.osswe.mtg.account;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** The email addresses of accounts. Nothing is sent over the network: the messages end in a list, or in a server in this test. */
class EmailAccountsTest {
    private static final String PASSWORD = "correct horse battery";

    private record Message(String to, String subject, String text) {
        String code() {
            Matcher code = Pattern.compile("code is (\\S+)").matcher(text);
            assertTrue(code.find(), text);
            return code.group(1);
        }
    }

    private final SingleConnectionDataSource source = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
    private final JdbcClient database = JdbcClient.create(source);
    private final AccountService accounts = new AccountService(database, new BCryptPasswordEncoder(4));
    private final List<Message> sent = new ArrayList<>();
    /** Begins at the real time, since AccountService looks at the real clock. */
    private Instant now = Instant.now();
    private boolean broken;
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    private final EmailAccounts emails = emails((to, subject, text) -> {
        if (broken) throw new IOException("No connection");
        sent.add(new Message(to, subject, text));
    });

    private EmailAccounts emails(Mail mail) {
        return new EmailAccounts(database, new TransactionTemplate(new DataSourceTransactionManager(source)), accounts, mail, true, new byte[32], clock, Runnable::run, List.of("Joukainen"));
    }

    @BeforeEach
    void makeTables() { new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source); }

    private int rows(String table) { return database.sql("SELECT count(*) FROM " + table).query(Integer.class).single(); }

    private void refused(String code, Runnable action) { assertEquals(code, assertThrows(AccountService.InvalidAccount.class, action::run).code()); }

    private void join(String name, String address) {
        emails.begin(name, PASSWORD, address);
        assertEquals(name, emails.confirm(name, sent.getLast().code()));
    }

    @Test
    void theCodeFromTheMessageMakesTheAccount() {
        emails.begin(" Anna ", PASSWORD, " Anna@Example.org ");
        assertEquals(0, rows("account"));
        assertEquals("Anna@Example.org", sent.getFirst().to());
        String code = sent.getFirst().code();
        refused("INVALID_CODE", () -> emails.confirm("Anna", "AAAA-AAAA"));
        refused("INVALID_CODE", () -> emails.confirm("Bo", code));
        assertEquals("Anna", emails.confirm("anna", " " + code.toLowerCase().replace("-", " ")));
        accounts.requirePassword("Anna", PASSWORD);
        refused("INVALID_CODE", () -> emails.confirm("Anna", code));
        assertEquals(0, rows("signup"));
    }

    @Test
    void theAddressIsNotStored() {
        join("Anna", "anna@example.org");
        emails.begin("Bo", PASSWORD, "bo@example.org");
        for (String table : List.of("account", "account_email", "signup")) {
            assertFalse(database.sql("SELECT * FROM " + table).query().listOfRows().toString().contains("example"), table);
        }
    }

    @Test
    void anAddressHasOneAccount() {
        join("Anna", "anna.b@gmail.com");
        for (String same : List.of("ANNA.B@gmail.com", "annab+ost@googlemail.com")) {
            emails.begin("Second", PASSWORD, same);
            assertTrue(sent.getLast().text().contains("its name is Anna"));
        }
        assertEquals(0, rows("signup"));
        accounts.delete("Anna");
        now = now.plus(Duration.ofHours(2));
        join("Second", "annab@gmail.com");
    }

    @Test
    void twoSignupsWithOneAddressMakeOneAccount() {
        emails.begin("Anna", PASSWORD, "anna@example.org");
        String first = sent.getLast().code();
        emails.begin("Annika", PASSWORD, "anna@example.org");
        String second = sent.getLast().code();
        assertEquals("Annika", emails.confirm("Annika", second));
        refused("INVALID_CODE", () -> emails.confirm("Anna", first));
        assertEquals(1, rows("account"));
    }

    @Test
    void whoeverConfirmsFirstGetsTheName() {
        emails.begin("Anna", PASSWORD, "one@example.org");
        String one = sent.getLast().code();
        emails.begin("anna", PASSWORD, "two@example.org");
        emails.confirm("anna", sent.getLast().code());
        refused("NAME_TAKEN", () -> emails.confirm("Anna", one));
        refused("NAME_TAKEN", () -> emails.begin("ANNA", PASSWORD, "three@example.org"));
        assertEquals(1, rows("account_email"));
    }

    @Test
    void codesAreOldAfterHalfAnHour() {
        emails.begin("Anna", PASSWORD, "anna@example.org");
        now = now.plus(Duration.ofMinutes(30));
        refused("INVALID_CODE", () -> emails.confirm("Anna", sent.getLast().code()));
        emails.begin("Bo", PASSWORD, "bo@example.org");
        assertEquals(1, rows("signup"));
    }

    @Test
    void badAddressesAndTooManyMessagesAreRefused() {
        for (String bad : new String[] {null, "", "anna", "anna@example", "a b@example.org", "anna@example.org\nBcc: bo@example.org", "anna@example.org,bo@example.org", "<anna@example.org>"}) {
            refused("INVALID_EMAIL", () -> emails.begin("Anna", PASSWORD, bad));
        }
        refused("INVALID_PASSWORD", () -> emails.begin("Anna", "short", "anna@example.org"));
        for (int i = 0; i < 3; i++) emails.begin("Anna", PASSWORD, "anna@example.org");
        refused("TOO_MANY_MESSAGES", () -> emails.begin("Anna", PASSWORD, "anna@example.org"));
        assertEquals(3, sent.size());
        broken = true;
        refused("NOT_SENT", () -> emails.begin("Bo", PASSWORD, "bo@example.org"));
        assertEquals(3, rows("signup"));
    }

    @Test
    void anAccountCanBeMadeWithoutAnAddressButNotPlayRanked() {
        assertEquals("Anna", emails.registerWithout(" Anna ", PASSWORD));
        accounts.requirePassword("Anna", PASSWORD);
        assertTrue(sent.isEmpty());
        assertFalse(emails.mayPlayRanked("Anna"));
        refused("NAME_TAKEN", () -> emails.registerWithout("anna", PASSWORD));
        refused("INVALID_NAME", () -> emails.registerWithout(null, PASSWORD));
        refused("INVALID_NAME", () -> emails.registerWithout("joukainen", PASSWORD));
        join("Bo", "bo@example.org");
        assertTrue(emails.mayPlayRanked("BO"));
        accounts.delete("Bo");
        assertEquals("Bo", emails.registerWithout("Bo", PASSWORD));
        assertFalse(emails.mayPlayRanked("Bo"));
    }

    @Test
    void anAddressCanBeAddedAndChangedLater() {
        emails.registerWithout("Anna", PASSWORD);
        refused("WRONG_PASSWORD", () -> emails.beginAddress("Anna", "not the password", "anna@example.org"));
        refused("INVALID_EMAIL", () -> emails.beginAddress("Anna", PASSWORD, "anna"));
        assertTrue(sent.isEmpty());
        emails.beginAddress("Anna", PASSWORD, "anna@example.org");
        String code = sent.getLast().code();
        assertFalse(emails.mayPlayRanked("Anna"));
        emails.registerWithout("Bo", PASSWORD);
        for (String wrong : new String[] {null, "", "AAAA-AAAA"}) refused("INVALID_CODE", () -> emails.confirmAddress("Anna", wrong));
        refused("INVALID_CODE", () -> emails.confirmAddress("Bo", code));
        emails.confirmAddress("Anna", code.toLowerCase());
        assertTrue(emails.mayPlayRanked("Anna"));
        refused("INVALID_CODE", () -> emails.confirmAddress("Anna", code));

        emails.forgot("anna@example.org");
        String forOldAddress = sent.getLast().code();
        emails.beginAddress("Anna", PASSWORD, "new@example.org");
        emails.confirmAddress("Anna", sent.getLast().code());
        refused("INVALID_CODE", () -> accounts.reset("Anna", forOldAddress, "another long password"));
        int before = sent.size();
        emails.forgot("anna@example.org");
        assertEquals(before, sent.size());
        emails.forgot("new@example.org");
        assertTrue(sent.getLast().text().contains("name is Anna"));
        assertEquals(1, rows("account_email"));
        assertEquals(0, rows("email_change"));
    }

    @Test
    void anAddressCannotBeTakenFromAnotherAccount() {
        join("Anna", "anna@example.org");
        emails.registerWithout("Bo", PASSWORD);
        emails.beginAddress("Bo", PASSWORD, "anna@example.org");
        assertTrue(sent.getLast().text().contains("belongs to the player Anna"));
        assertEquals(0, rows("email_change"));

        // Both ask for an address that is free, and one of them is first.
        emails.registerWithout("Cecilia", PASSWORD);
        emails.beginAddress("Bo", PASSWORD, "free@example.org");
        String bo = sent.getLast().code();
        emails.beginAddress("Cecilia", PASSWORD, "free@example.org");
        emails.confirmAddress("Cecilia", sent.getLast().code());
        refused("INVALID_CODE", () -> emails.confirmAddress("Bo", bo));
        emails.beginAddress("Bo", PASSWORD, "late@example.org");
        String late = sent.getLast().code();
        join("Dag", "late@example.org");
        refused("EMAIL_TAKEN", () -> emails.confirmAddress("Bo", late));
        assertFalse(emails.mayPlayRanked("Bo"));
        assertTrue(emails.mayPlayRanked("Anna") && emails.mayPlayRanked("Cecilia") && emails.mayPlayRanked("Dag"));
    }

    @Test
    void anAddressThatIsNotConfirmedInTimeIsForgotten() {
        emails.registerWithout("Anna", PASSWORD);
        emails.beginAddress("Anna", PASSWORD, "anna@example.org");
        assertFalse(database.sql("SELECT * FROM email_change").query().listOfRows().toString().contains("example"));
        now = now.plus(Duration.ofMinutes(30));
        refused("INVALID_CODE", () -> emails.confirmAddress("Anna", sent.getLast().code()));
        broken = true;
        refused("NOT_SENT", () -> emails.beginAddress("Anna", PASSWORD, "anna@example.org"));
        assertEquals(0, rows("email_change"));
        broken = false;
        emails.beginAddress("Anna", PASSWORD, "anna@example.org");
        accounts.delete("Anna");
        assertEquals(0, rows("email_change"));
    }

    @Test
    void onlyAccountsWithoutAnAddressAreMadeWhileNothingCanBeSent() {
        EmailAccounts closed = emails(null);
        assertEquals("Bo", closed.registerWithout("Bo", PASSWORD));
        assertFalse(closed.mayPlayRanked("Bo"));
        refused("CLOSED", () -> closed.beginAddress("Bo", PASSWORD, "bo@example.org"));
        refused("CLOSED", () -> closed.begin("Anna", PASSWORD, "anna@example.org"));
        refused("CLOSED", () -> closed.forgot("anna@example.org"));
    }

    @Test
    void aLostPasswordIsReplacedWithACode() {
        join("Anna", "anna@example.org");
        emails.forgot("nobody@example.org");
        assertEquals(1, sent.size());
        emails.forgot("ANNA@example.org");
        assertTrue(sent.getLast().text().contains("name is Anna"));
        assertEquals("Anna", accounts.reset("Anna", sent.getLast().code().replace("-", "").toLowerCase(), "another long password"));
        accounts.requirePassword("Anna", "another long password");
        refused("INVALID_CODE", () -> accounts.reset("Anna", sent.getLast().code(), "a third long password"));
    }

    @Test
    void theNamesOfTheDevelopersNeedACodeFromTheServer() {
        String server = "0123456789abcdef0123456789abcdef";
        emails.begin("Joukainen", PASSWORD, "owner@example.org");
        String own = sent.getLast().code();
        emails.begin("joukainen", "the password of a stranger", "stranger@example.org");
        String stranger = sent.getLast().code();
        refused("INVALID_CODE", () -> emails.confirm("joukainen", stranger));
        // As deploy/osswe.sh does it.
        database.sql("INSERT INTO password_reset (name_key, code_hash, valid_until) VALUES ('joukainen', ?, ?)").params(AccountService.sha256(server), now.getEpochSecond() + 60).update();
        for (String code : List.of(stranger, own, server, own + " 1" + server.substring(1), "AAAA-AAAA " + server)) refused("INVALID_CODE", () -> emails.confirm("Joukainen", code));
        assertEquals("Joukainen", emails.confirm("Joukainen", own + " " + server));
        accounts.requirePassword("Joukainen", PASSWORD);
        assertEquals(0, rows("password_reset"));
    }

    /** What docs.agentmail.to says about sending and deleting. */
    @Test
    void messagesGoThroughAgentMailAndAreDeletedThere() throws Exception {
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
            boolean refused = body.contains("refused@");
            byte[] answer = (refused ? "{\"code\":\"message_rejected\",\"message\":\"refused@example.org\"}" : "{\"message_id\":\"<one@mail>\",\"thread_id\":\"t\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(refused ? 403 : 200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        try {
            AgentMail mail = new AgentMail("http://127.0.0.1:" + server.getAddress().getPort(), "ost@agentmail.to", "secret", Duration.ofMillis(50));
            mail.send("anna@example.org", "Hello", "Two\nlines");
            assertTrue(requests.getFirst().startsWith("POST /v0/inboxes/ost%40agentmail.to/messages/send Bearer secret {"), requests.toString());
            assertTrue(requests.getFirst().contains("\"to\":\"anna@example.org\"") && requests.getFirst().contains("Two\\nlines"));
            for (int i = 0; i < 100 && requests.size() < 2; i++) Thread.sleep(50);
            assertTrue(requests.get(1).startsWith("DELETE /v0/inboxes/ost%40agentmail.to/messages/%3Cone%40mail%3E Bearer secret"), requests.toString());
            IOException refused = assertThrows(IOException.class, () -> mail.send("refused@example.org", "Hello", "text"));
            assertEquals("AgentMail answered 403 message_rejected", refused.getMessage());
        } finally {
            server.stop(0);
        }
    }
}
