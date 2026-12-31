package org.osswe.mtg.account;

import org.osswe.mtg.account.AccountService.InvalidAccount;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;

/**
 * Accounts with an email address, which no player has to give: one for each address, and it is confirmed with a code. The address itself is never stored, only a keyed
 * hash of it, which is enough to recognize it. So the owner cannot write to the players, and a copy of the database tells nobody's address.
 */
public class EmailAccounts {
    private static final Logger LOG = LoggerFactory.getLogger(EmailAccounts.class);
    static final Duration VALID = Duration.ofMinutes(30);
    /** Without characters that look like each other. */
    private static final String CODE_CHARACTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;
    private static final Pattern ADDRESS = Pattern.compile("[A-Za-z0-9._%+'-]{1,64}@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,24}");

    private final JdbcClient database;
    private final TransactionOperations together;
    private final AccountService accounts;
    private final Mail mail;
    private final SecretKeySpec key;
    private final Clock clock;
    private final Executor background;
    private final List<String> reserved;
    private final AttemptLimiter messages;
    private final AttemptLimiter forgotten;
    private final AttemptLimiter allMessages;
    private final SecureRandom random = new SecureRandom();

    /**
     * @param mail     null when nothing can be sent
     * @param reserved names that can only be taken with a code from the server itself, since they are shown with the mark of the game
     */
    public EmailAccounts(JdbcClient database, TransactionOperations together, AccountService accounts, Mail mail, byte[] key, Clock clock, Executor background, List<String> reserved) {
        this.database = database;
        this.together = together;
        this.accounts = accounts;
        this.mail = mail;
        this.key = new SecretKeySpec(key, "HmacSHA256");
        this.clock = clock;
        this.background = background;
        this.reserved = reserved.stream().filter(name -> !name.isBlank()).map(AccountService::key).toList();
        messages = new AttemptLimiter(3, Duration.ofHours(1), clock);
        // Counted for itself, so that nobody can stop a player from getting a new password by asking for new accounts with their address.
        forgotten = new AttemptLimiter(3, Duration.ofHours(1), clock);
        allMessages = new AttemptLimiter(200, Duration.ofHours(1), clock);
    }

    /** Whether a player can give an address. Nobody has to, since the Fan Content Policy of Wizards does not allow a fan site to require it. */
    public boolean offered() { return mail != null; }

    /** Makes an account without an address. If its password is lost, only the owner of the server can give it a new one. */
    public String register(String name, String password) {
        if (name != null && isReserved(name)) throw new InvalidAccount("NAME_RESERVED", "This name belongs to somebody who builds the game");
        return accounts.register(name, password);
    }

    /** Sends a code for a new account with an address. Whether the address has one already is only told to whoever reads its mail. */
    public void begin(String name, String password, String address) {
        AccountService.Prepared account = accounts.prepare(name, password);
        String hash = hash(address);
        if (mail == null) throw new InvalidAccount("CLOSED", "No codes can be sent right now. You can make the account without an address");
        if (!messages.allow(hash)) throw new InvalidAccount("TOO_MANY_MESSAGES", "This address has been sent several codes. Try again in an hour");
        if (!allMessages.allow("")) throw new InvalidAccount("NOT_SENT", "Very many ask for a code right now. Try again in an hour");
        Optional<String> owner = owner(hash);
        String code = null;
        if (owner.isEmpty()) {
            code = newCode();
            long now = clock.instant().getEpochSecond();
            database.sql("DELETE FROM signup WHERE valid_until <= ?").param(now).update();
            database.sql("INSERT INTO signup (code_hash, name_key, name, password_hash, email_hash, valid_until) VALUES (?, ?, ?, ?, ?, ?)")
                    .params(AccountService.sha256(code), AccountService.key(account.name()), account.name(), account.passwordHash(), hash, now + VALID.toSeconds()).update();
        }
        try {
            if (code == null) {
                mail.send(address.strip(), "You already have an account at Old School Table", "Somebody, probably you, wanted to make an account with this address.\n\nYou already have one, and its name is " + owner.get()
                        + ". If you have lost the password, choose \"I have lost my password\" on the login page.\n\nIf it was not you, you can ignore this message.\n");
            } else if (isReserved(account.name())) {
                mail.send(address.strip(), "This name is reserved", "This name belongs to somebody who builds the game.\n\nYour code is " + shown(code)
                        + "\n\nWrite it, a space, and then the code that is shown on the server itself.\n");
            } else {
                mail.send(address.strip(), "Your code for Old School Table", "Your code is " + shown(code) + "\n\nWrite it on the page where you made the account. It works for half an hour.\n\n"
                        + "If you did not ask for it, you can ignore this message. Never give the code to anybody.\n");
            }
        } catch (IOException | RuntimeException failure) {
            LOG.error("A code could not be sent: {}", failure.toString());
            if (code != null) database.sql("DELETE FROM signup WHERE code_hash = ?").param(AccountService.sha256(code)).update();
            throw new InvalidAccount("NOT_SENT", "The message could not be sent. Check the address, or try again later");
        }
    }

    /** Makes the account with the code that was sent. Returns the name as it is shown to others. */
    public String confirm(String name, String code) {
        InvalidAccount refused = new InvalidAccount("INVALID_CODE", "This code is wrong, used or too old");
        if (name == null || code == null) throw refused;
        String nameKey = AccountService.key(name);
        long now = clock.instant().getEpochSecond();
        record Signup(String codeHash, String name, String passwordHash, String emailHash) {}
        String fromMessage = code.strip();
        if (isReserved(name)) {
            // Both codes, since somebody else can have asked for the name too, with another password.
            int space = fromMessage.lastIndexOf(' ');
            if (space < 0 || database.sql("SELECT count(*) FROM password_reset WHERE name_key = ? AND code_hash = ? AND valid_until > ?")
                    .params(nameKey, AccountService.sha256(fromMessage.substring(space + 1)), now).query(Integer.class).single() == 0) throw refused;
            fromMessage = fromMessage.substring(0, space);
        }
        Signup signup = database.sql("SELECT * FROM signup WHERE name_key = ? AND valid_until > ? AND code_hash = ?").params(nameKey, now, AccountService.sha256(plain(fromMessage)))
                .query((row, number) -> new Signup(row.getString("code_hash"), row.getString("name"), row.getString("password_hash"), row.getString("email_hash"))).optional().orElseThrow(() -> refused);
        together.executeWithoutResult(all -> {
            accounts.add(new AccountService.Prepared(signup.name(), signup.passwordHash()));
            try {
                database.sql("INSERT INTO account_email (name_key, email_hash) VALUES (?, ?)").params(nameKey, signup.emailHash()).update();
            } catch (DataAccessException used) {
                throw new InvalidAccount("EMAIL_TAKEN", "There is already an account with this address");
            }
            database.sql("DELETE FROM signup WHERE email_hash = ?").param(signup.emailHash()).update();
            database.sql("DELETE FROM password_reset WHERE name_key = ?").param(nameKey).update();
        });
        return signup.name();
    }

    /** Sends the name and a code for a new password, if the address has an account. The answer is the same, and equally fast, if it has not. */
    public void forgot(String address) {
        String hash = hash(address);
        if (mail == null) throw new InvalidAccount("CLOSED", "The server cannot send messages. Ask its owner for a code");
        if (!forgotten.allow(hash)) return;
        background.execute(() -> {
            try {
                Optional<String> name = owner(hash);
                if (name.isEmpty() || !allMessages.allow("")) return;
                String code = newCode();
                database.sql("INSERT OR REPLACE INTO password_reset (name_key, code_hash, valid_until) VALUES (?, ?, ?)")
                        .params(AccountService.key(name.get()), AccountService.sha256(shown(code)), clock.instant().getEpochSecond() + VALID.toSeconds()).update();
                mail.send(address.strip(), "A new password for Old School Table", "Your player name is " + name.get() + "\nYour code is " + shown(code)
                        + "\n\nWrite both on the login page and choose a new password. The code works once, for half an hour.\n\nIf you did not ask for it, you can ignore this message. Never give the code to anybody.\n");
            } catch (IOException | RuntimeException failure) {
                LOG.error("A code for a new password could not be sent: {}", failure.toString());
            }
        });
    }

    private boolean isReserved(String name) { return reserved.contains(AccountService.key(name)); }

    private Optional<String> owner(String hash) {
        return database.sql("SELECT name FROM account JOIN account_email USING (name_key) WHERE email_hash = ?").param(hash).query(String.class).optional();
    }

    /** The same for all ways to write an address that reach the same person, so that nobody gets many accounts with one address. */
    private String hash(String address) {
        String written = address == null ? "" : address.strip();
        if (written.length() > 200 || !ADDRESS.matcher(written).matches()) throw new InvalidAccount("INVALID_EMAIL", "This is not an email address");
        String[] parts = written.toLowerCase(Locale.ROOT).split("@");
        String person = parts[0].replaceFirst("(?<=.)\\+.*", ""), place = parts[1].equals("googlemail.com") ? "gmail.com" : parts[1];
        if (place.equals("gmail.com")) person = person.replace(".", "");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(("ost-email:" + person + "@" + place).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String newCode() {
        StringBuilder code = new StringBuilder();
        while (code.length() < CODE_LENGTH) code.append(CODE_CHARACTERS.charAt(random.nextInt(CODE_CHARACTERS.length())));
        return code.toString();
    }

    private static String shown(String code) { return code.substring(0, 4) + "-" + code.substring(4); }

    private static String plain(String code) { return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT); }

    /** The form that {@link #forgot} stores, for a code that a player may have written in another way. Codes from the owner are left as they are. */
    static String asSent(String code) {
        String plain = plain(code);
        return plain.length() == CODE_LENGTH ? shown(plain) : code.strip();
    }
}
