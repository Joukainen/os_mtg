package org.osswe.mtg.deck;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.account.AttemptLimiter;
import org.osswe.mtg.deck.DeckLibrary.SavedDeck;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/** Decks that players send to each other with a few words. A deck waits until the other player keeps it or throws it away. */
@Service
public class SentDecks {
    static final int MAXIMUM_TEXT_LENGTH = 200;
    static final int MAXIMUM_PER_DAY = 20;
    /** How many decks from the same player can wait for another. */
    static final int MAXIMUM_FROM_ONE = 3;
    static final int MAXIMUM_WAITING = 50;
    static final int MAXIMUM_BLOCKED = 500;
    static final Duration KEPT = Duration.ofDays(30);

    /** @param from the name of the player who sent it */
    public record SentDeck(UUID id, String from, String name, Map<String, Integer> main, Map<String, Integer> sideboard, String text, Instant sentAt) {}

    /** What waits for a player, the oldest first, and the names of those the player has blocked. */
    public record Mail(List<SentDeck> waiting, List<String> blocked) {}

    private final JdbcClient database;
    private final JsonMapper json;
    private final DeckLibrary decks;
    private final AttemptLimiter perDay = new AttemptLimiter(MAXIMUM_PER_DAY, Duration.ofDays(1), Clock.systemUTC());

    public SentDecks(JdbcClient database, JsonMapper json, DeckLibrary decks) {
        this.database = database;
        this.json = json;
        this.decks = decks;
    }

    public Mail mailOf(String player) {
        deleteOld();
        String owner = AccountService.key(player);
        List<SentDeck> waiting = database.sql("""
                        SELECT sent_deck.id, account.name AS sender, sent_deck.name, main, sideboard, text, sent_at FROM sent_deck
                        JOIN account ON account.name_key = from_key WHERE owner_key = ? ORDER BY sent_at, sent_deck.id""").param(owner)
                .query((row, number) -> new SentDeck(UUID.fromString(row.getString("id")), row.getString("sender"), row.getString("name"), cards(row.getString("main")),
                        cards(row.getString("sideboard")), row.getString("text"), Instant.ofEpochSecond(row.getLong("sent_at")))).list();
        return new Mail(waiting, database.sql("SELECT name FROM blocked_player JOIN account ON name_key = blocked_key WHERE owner_key = ? ORDER BY name_key").param(owner)
                .query(String.class).list());
    }

    /**
     * Sends a copy of one of the player's own saved decks. A player who is blocked gets the same answer as everybody else.
     *
     * @throws IllegalArgumentException with a message for the player
     */
    @Transactional
    public void send(String player, String to, UUID deckId, String text) {
        String words = text == null ? "" : Normalizer.normalize(text.strip(), Normalizer.Form.NFC);
        if (words.length() > MAXIMUM_TEXT_LENGTH || words.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Write at most " + MAXIMUM_TEXT_LENGTH + " characters, on one line");
        }
        SavedDeck deck = decks.decksOf(player).stream().filter(saved -> saved.id().equals(deckId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Save the deck first"));
        if (deck.problem() != null) throw new IllegalArgumentException("This deck cannot be played. " + deck.problem());
        String owner = AccountService.key(to == null ? "" : to), from = AccountService.key(player);
        if (owner.equals(from)) throw new IllegalArgumentException("You already have this deck");
        String shown = database.sql("SELECT name FROM account WHERE name_key = ?").param(owner).query(String.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("There is no player with this name"));
        decks.requireUsable(deck, shown);
        deleteOld();
        if (count("owner_key = ? AND from_key = ?", owner, from) >= MAXIMUM_FROM_ONE) {
            throw new IllegalArgumentException(shown + " has not looked at the last decks you sent. Wait a little");
        }
        if (count("owner_key = ?", owner) >= MAXIMUM_WAITING) throw new IllegalArgumentException("Too many decks wait for " + shown + " already");
        if (!perDay.allow(from)) throw new IllegalArgumentException("You can send at most " + MAXIMUM_PER_DAY + " decks a day");
        if (database.sql("SELECT count(*) FROM blocked_player WHERE owner_key = ? AND blocked_key = ?").params(owner, from).query(Integer.class).single() > 0) return;
        database.sql("INSERT INTO sent_deck (id, owner_key, from_key, name, main, sideboard, text, sent_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(UUID.randomUUID().toString(), owner, from, deck.name(), json.writeValueAsString(deck.main()), json.writeValueAsString(deck.sideboard()), words,
                        Instant.now().getEpochSecond()).update();
    }

    /**
     * Saves the deck among the player's own. It never replaces one of them: it gets another name if the player already has one with the same.
     *
     * @throws IllegalArgumentException with a message for the player; then the deck still waits
     */
    @Transactional
    public SavedDeck keep(String player, UUID id) {
        SentDeck sent = mailOf(player).waiting().stream().filter(deck -> deck.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("This deck is not here any more"));
        Set<String> taken = decks.decksOf(player).stream().map(deck -> AccountService.key(deck.name())).collect(Collectors.toSet());
        String name = sent.name();
        for (int number = 1; taken.contains(AccountService.key(name)); number++) {
            String ending = " from " + sent.from() + (number == 1 ? "" : " " + number);
            name = sent.name().substring(0, Math.min(sent.name().length(), DeckLibrary.MAXIMUM_NAME_LENGTH - ending.length())).strip() + ending;
        }
        SavedDeck kept = decks.save(player, name, sent.main(), sent.sideboard());
        throwAway(player, id);
        return kept;
    }

    /** Returns false if no such deck waits for the player. */
    public boolean throwAway(String player, UUID id) {
        return database.sql("DELETE FROM sent_deck WHERE id = ? AND owner_key = ?").params(id.toString(), AccountService.key(player)).update() > 0;
    }

    /** Takes nothing more from this player, and throws away what waits. The other is not told. */
    @Transactional
    public void block(String player, String other) {
        String owner = AccountService.key(player), blocked = AccountService.key(other == null ? "" : other);
        if (owner.equals(blocked)) throw new IllegalArgumentException("You cannot block yourself");
        if (database.sql("SELECT count(*) FROM account WHERE name_key = ?").param(blocked).query(Integer.class).single() == 0) {
            throw new IllegalArgumentException("There is no player with this name");
        }
        if (database.sql("SELECT count(*) FROM blocked_player WHERE owner_key = ?").param(owner).query(Integer.class).single() >= MAXIMUM_BLOCKED) {
            throw new IllegalArgumentException("You can block at most " + MAXIMUM_BLOCKED + " players");
        }
        database.sql("INSERT INTO blocked_player (owner_key, blocked_key) VALUES (?, ?) ON CONFLICT DO NOTHING").params(owner, blocked).update();
        database.sql("DELETE FROM sent_deck WHERE owner_key = ? AND from_key = ?").params(owner, blocked).update();
    }

    public void unblock(String player, String other) {
        database.sql("DELETE FROM blocked_player WHERE owner_key = ? AND blocked_key = ?").params(AccountService.key(player), AccountService.key(other == null ? "" : other)).update();
    }

    private int count(String condition, String... keys) {
        return database.sql("SELECT count(*) FROM sent_deck WHERE " + condition).params((Object[]) keys).query(Integer.class).single();
    }

    private void deleteOld() { database.sql("DELETE FROM sent_deck WHERE sent_at < ?").param(Instant.now().minus(KEPT).getEpochSecond()).update(); }

    private Map<String, Integer> cards(String text) { return json.readValue(text, new TypeReference<TreeMap<String, Integer>>() {}); }
}
