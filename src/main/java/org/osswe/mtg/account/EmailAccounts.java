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
 * The email address of an account: one account for each address, and it is confirmed with a code. An account can be made without one, and get it
 * later. Ranked needs it, and so does a player who wants a new password. The address itself is never stored, only a keyed hash of it, which is
 * enough to recognize it. So the owner cannot write to the players, and a copy of the database tells nobody's address.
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
    private final boolean required;
    private final SecretKeySpec key;
    private final Clock clock;
    private final Executor background;
    private final List<String> reserved;
    private final AttemptLimiter messages;
    private final AttemptLimiter forgotten;
    private final AttemptLimiter allMessages;
    private final AttemptLimiter withoutAddress;
    private final SecureRandom random = new SecureRandom();

    /**
     * @param mail     null when nothing can be sent
     * @param required whether ranked needs an address even while nothing can be sent. Otherwise it is only asked for when something can be sent
     * @param reserved names that can only be taken with a code from the server itself, since they are shown with the mark of the game
     */
    public EmailAccounts(JdbcClient database, TransactionOperations together, AccountService accounts, Mail mail, boolean required, byte[] key, Clock clock, Executor background, List<String> reserved) {
        this.database = database;
        this.together = together;
        this.accounts = accounts;
        this.mail = mail;
        this.required = required;
        this.key = new SecretKeySpec(key, "HmacSHA256");
        this.clock = clock;
        this.background = background;
        this.reserved = reserved.stream().filter(name -> !name.isBlank()).map(AccountService::key).toList();
        messages = new AttemptLimiter(3, Duration.ofHours(1), clock);
        // Counted for itself, so that nobody can stop a player from getting a new password by asking for new accounts with their address.
        forgotten = new AttemptLimiter(3, Duration.ofHours(1), clock);
        allMessages = new AttemptLimiter(200, Duration.ofHours(1), clock);
        withoutAddress = new AttemptLimiter(200, Duration.ofHours(1), clock);
    }

    /** Whether this server knows the players by their addresses. */
    public boolean used() { return required || mail != null; }

    /** Whether the account has an address that is confirmed. */
    public boolean hasAddress(String name) {
        return database.sql("SELECT count(*) FROM account_email WHERE name_key = ?").param(AccountService.key(name)).query(Integer.class).single() > 0;
    }

    /** So that nobody climbs the ranks with many accounts. */
    public boolean mayPlayRanked(String name) { return !used() || hasAddress(name); }

    /** Makes an account at once, without an address. Returns the name as it is shown to others. */
    public String registerWithout(String name, String password) {
        AccountService.Prepared account = accounts.prepare(name, password);
        if (used() && isReserved(account.name())) throw new InvalidAccount("INVALID_NAME", "This name belongs to somebody who builds the game");
        if (used() && !withoutAddress.allow("")) throw new InvalidAccount("TOO_MANY_ACCOUNTS", "Very many make an account right now. Try again in an hour, or use an email address");
        return accounts.add(account);
    }

    /** Sends a code for a new account. Whether the address has one already is only told to whoever reads its mail. */
    public void begin(String name, String password, String address) {
        AccountService.Prepared account = accounts.prepare(name, password);
        String hash = hashToWriteTo(address);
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

    /**
     * Sends a code to a player who wants to give the account an address, or another one. The password is needed, since whoever has the address can
     * choose a new password. Whether the address has an account already is only told to whoever reads its mail.
     */
    public void beginAddress(String player, String password, String address) {
        accounts.requirePassword(player, password);
        String hash = hashToWriteTo(address), nameKey = AccountService.key(player);
        Optional<String> owner = owner(hash);
        String code = newCode();
        try {
            if (owner.isPresent()) {
                mail.send(address.strip(), "This address is already in use", "Somebody, probably you, wanted to use this address for the player " + player + " at Old School Table.\n\nIt already belongs to the player "
                        + owner.get() + ", and an address can only have one account.\n\nIf it was not you, you can ignore this message.\n");
                return;
            }
            database.sql("INSERT OR REPLACE INTO email_change (name_key, code_hash, email_hash, valid_until) VALUES (?, ?, ?, ?)")
                    .params(nameKey, AccountService.sha256(code), hash, clock.instant().getEpochSecond() + VALID.toSeconds()).update();
            mail.send(address.strip(), "Your code for Old School Table", "The player " + player + " wants to use this address.\n\nYour code is " + shown(code) + "\n\nWrite it on the page where you asked for it. It works for half an hour.\n\n"
                    + "If you did not ask for it, you can ignore this message. Never give the code to anybody.\n");
        } catch (IOException | RuntimeException failure) {
            LOG.error("A code for an address could not be sent: {}", failure.toString());
            database.sql("DELETE FROM email_change WHERE name_key = ?").param(nameKey).update();
            throw new InvalidAccount("NOT_SENT", "The message could not be sent. Check the address, or try again later");
        }
    }

    /** Gives the account the address that the code was sent to. */
    public void confirmAddress(String player, String code) {
        String nameKey = AccountService.key(player);
        String hash = database.sql("SELECT email_hash FROM email_change WHERE name_key = ? AND valid_until > ? AND code_hash = ?")
                .params(nameKey, clock.instant().getEpochSecond(), AccountService.sha256(plain(code == null ? "" : code))).query(String.class).optional()
                .orElseThrow(() -> new InvalidAccount("INVALID_CODE", "This code is wrong, used or too old"));
        together.executeWithoutResult(all -> {
            try {
                // Nothing happens if the account has just been deleted.
                database.sql("INSERT INTO account_email (name_key, email_hash) SELECT name_key, ? FROM account WHERE name_key = ? ON CONFLICT (name_key) DO UPDATE SET email_hash = excluded.email_hash")
                        .params(hash, nameKey).update();
            } catch (DataAccessException used) {
                throw new InvalidAccount("EMAIL_TAKEN", "There is already an account with this address");
            }
            database.sql("DELETE FROM email_change WHERE email_hash = ? OR name_key = ?").params(hash, nameKey).update();
            database.sql("DELETE FROM signup WHERE email_hash = ?").param(hash).update();
            // One that was sent to the old address.
            database.sql("DELETE FROM password_reset WHERE name_key = ?").param(nameKey).update();
        });
    }

    /** Refuses when no message can be sent to this address now. */
    private String hashToWriteTo(String address) {
        String hash = hash(address);
        if (mail == null) throw new InvalidAccount("CLOSED", "The server cannot send messages right now");
        if (!messages.allow(hash)) throw new InvalidAccount("TOO_MANY_MESSAGES", "This address has been sent several codes. Try again in an hour");
        if (!allMessages.allow("")) throw new InvalidAccount("NOT_SENT", "Very many ask for a code right now. Try again in an hour");
        return hash;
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
