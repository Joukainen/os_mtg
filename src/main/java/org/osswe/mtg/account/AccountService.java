package org.osswe.mtg.account;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Player accounts. Only a salted hash of each password is stored. */
@Service
public class AccountService implements UserDetailsService {
    static final int MINIMUM_PASSWORD_LENGTH = 10;
    /** BCrypt cannot use more than this. */
    private static final int MAXIMUM_PASSWORD_BYTES = 72;
    /** The letters of the European languages with a Latin alphabet, but not those that look just like another one, so that nobody can copy a name. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_\\-À-ÖØ-öø-žȘșȚț&&[^İıĲĳĸĿŀŉ]]{2,20}");

    /** The account cannot be created; the message can be shown to the player. */
    public static final class InvalidAccount extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String code;

        public InvalidAccount(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() { return code; }
    }

    private final JdbcClient database;
    private final PasswordEncoder encoder;

    public AccountService(JdbcClient database, PasswordEncoder encoder) {
        this.database = database;
        this.encoder = encoder;
    }

    /** A name and a password that can be used, before there is an account. */
    record Prepared(String name, String passwordHash) {
        @Override public String toString() { return "Prepared[name=" + name + "]"; }
    }

    /** Creates an account and returns the name as it is shown to others. */
    public String register(String name, String password) { return add(prepare(name, password)); }

    Prepared prepare(String name, String password) {
        String shown = name == null ? "" : Normalizer.normalize(name.strip(), Normalizer.Form.NFC);
        if (!NAME.matcher(shown).matches()) {
            throw new InvalidAccount("INVALID_NAME", "Use 2 to 20 letters, digits, - or _ in the name");
        }
        requireGoodPassword(shown, password);
        if (database.sql("SELECT count(*) FROM account WHERE name_key = ?").param(key(shown)).query(Integer.class).single() > 0) throw taken();
        return new Prepared(shown, encoder.encode(password));
    }

    private static InvalidAccount taken() { return new InvalidAccount("NAME_TAKEN", "This name is already taken"); }

    String add(Prepared account) {
        int added = database.sql("INSERT INTO account (name_key, name, password_hash) VALUES (?, ?, ?) ON CONFLICT (name_key) DO NOTHING")
                .params(key(account.name()), account.name(), account.passwordHash()).update();
        if (added == 0) throw taken();
        return account.name();
    }

    private static void requireGoodPassword(String shown, String password) {
        if (password == null || password.length() < MINIMUM_PASSWORD_LENGTH) {
            throw new InvalidAccount("INVALID_PASSWORD", "Use at least " + MINIMUM_PASSWORD_LENGTH + " characters in the password");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAXIMUM_PASSWORD_BYTES) {
            throw new InvalidAccount("INVALID_PASSWORD", "The password is too long");
        }
        // Very short names occur in many good passwords.
        if (shown.length() >= 4 && key(password).contains(key(shown))) {
            throw new InvalidAccount("INVALID_PASSWORD", "The password cannot contain the name");
        }
    }

    /**
     * Gives an account a new password with a code that was sent to the player, or one from the owner of the server, who makes it with {@code deploy/osswe.sh}. Only a hash of
     * the code is stored, and it can be used once. Returns the name exactly as it was registered.
     */
    @Transactional
    public String reset(String name, String code, String password) {
        InvalidAccount refused = new InvalidAccount("INVALID_CODE", "This code is wrong, used or too old");
        if (name == null || code == null) throw refused;
        String stored = database.sql("SELECT code_hash FROM password_reset WHERE name_key = ? AND valid_until > ?")
                .params(key(name), Instant.now().getEpochSecond()).query(String.class).optional().orElseThrow(() -> refused);
        if (!MessageDigest.isEqual(stored.getBytes(StandardCharsets.US_ASCII), sha256(EmailAccounts.asSent(code)).getBytes(StandardCharsets.US_ASCII))) throw refused;
        String shown = loadUserByUsername(name).getUsername();
        requireGoodPassword(shown, password);
        database.sql("UPDATE account SET password_hash = ? WHERE name_key = ?").params(encoder.encode(password), key(name)).update();
        database.sql("DELETE FROM password_reset WHERE name_key = ?").param(key(name)).update();
        return shown;
    }

    /** The codes are random and only valid for a short time, so a slow hash is not needed. */
    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Finds an account without regard to upper and lower case. The user gets the name exactly as it was registered. */
    @Override
    public UserDetails loadUserByUsername(String name) {
        return database.sql("SELECT name, password_hash FROM account WHERE name_key = ?").param(key(name))
                .query((row, number) -> User.withUsername(row.getString("name")).password(row.getString("password_hash"))
                        .roles("PLAYER").build())
                .optional().orElseThrow(() -> new UsernameNotFoundException("Unknown player"));
    }

    /** Refuses a wrong password for this account. */
    public void requirePassword(String name, String password) {
        if (password == null || !encoder.matches(password, loadUserByUsername(name).getPassword())) throw new InvalidAccount("WRONG_PASSWORD", "Wrong password");
    }

    /** Deletes the account, its profile, its decks and its cubes. The name can be used by somebody else afterwards. */
    @Transactional
    public void delete(String name) {
        database.sql("DELETE FROM deck WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM deck_plan WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM limited_deck WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM grid_win WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM cube WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM sent_deck WHERE owner_key = ? OR from_key = ?").params(key(name), key(name)).update();
        // Also where others have blocked this player, since somebody else can take the name.
        database.sql("DELETE FROM blocked_player WHERE owner_key = ? OR blocked_key = ?").params(key(name), key(name)).update();
        database.sql("DELETE FROM password_reset WHERE name_key = ?").param(key(name)).update();
        database.sql("DELETE FROM account_email WHERE name_key = ?").param(key(name)).update();
        database.sql("DELETE FROM avatar WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM sleeve WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM unlocked_sleeve WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM rating WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM season_place WHERE owner_key = ?").param(key(name)).update();
        // The matches still count for those who played them, but not with this name. No player can have a name with this sign.
        String nobody = "#" + UUID.randomUUID();
        database.sql("UPDATE season_match SET one_key = ? WHERE one_key = ?").params(nobody, key(name)).update();
        database.sql("UPDATE season_match SET two_key = ? WHERE two_key = ?").params(nobody, key(name)).update();
        database.sql("DELETE FROM league_deck WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM league_player WHERE owner_key = ? AND group_number IS NULL").param(key(name)).update();
        database.sql("UPDATE league_player SET owner_key = ?, note = '' WHERE owner_key = ?").params(nobody, key(name)).update();
        database.sql("UPDATE league_match SET one_key = ? WHERE one_key = ?").params(nobody, key(name)).update();
        database.sql("UPDATE league_match SET two_key = ? WHERE two_key = ?").params(nobody, key(name)).update();
        database.sql("UPDATE league_state SET winner_key = ? WHERE winner_key = ?").params(nobody, key(name)).update();
        database.sql("DELETE FROM profile WHERE owner_key = ?").param(key(name)).update();
        database.sql("DELETE FROM account WHERE name_key = ?").param(key(name)).update();
    }

    /** The form of a name that is the same in upper and lower case. */
    public static String key(String name) {
        return Normalizer.normalize(name.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }
}
