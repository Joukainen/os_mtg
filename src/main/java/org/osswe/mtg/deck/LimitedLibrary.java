package org.osswe.mtg.deck;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The decks from drafts that each player has kept, which only the owner can see or change. The cards come from the draft and never from the player,
 * so a deck here always consists of drafted cards and basic lands.
 */
@Service
public class LimitedLibrary {
    static final int MAXIMUM_DECKS = 200;

    /** @param sideboard the drafted cards that are not in the deck */
    public record LimitedDeck(UUID id, String name, Map<String, Integer> main, Map<String, Integer> sideboard) {
        DeckList list() { return new DeckList(main, sideboard, Deck.Kind.LIMITED, Ruleset.SWEDISH); }
    }

    private final JdbcClient database;
    private final JsonMapper json;
    private final CardCatalog catalog;

    public LimitedLibrary(JdbcClient database, JsonMapper json, CardCatalog catalog) {
        this.database = database;
        this.json = json;
        this.catalog = catalog;
    }

    /** The newest first. */
    public List<LimitedDeck> decksOf(String player) {
        return database.sql("SELECT id, name, main, sideboard FROM limited_deck WHERE owner_key = ? ORDER BY saved_at DESC, name").param(AccountService.key(player))
                .query((row, number) -> new LimitedDeck(UUID.fromString(row.getString("id")), row.getString("name"), cards(row.getString("main")), cards(row.getString("sideboard")))).list();
    }

    /** Empty if the player has no such deck. */
    public Optional<DeckList> find(String player, UUID id) { return deck(player, id).map(LimitedDeck::list); }

    private Optional<LimitedDeck> deck(String player, UUID id) { return decksOf(player).stream().filter(deck -> deck.id().equals(id)).findFirst(); }

    /**
     * Keeps the deck a player has made in a draft. If it is already here, it stays as the player has named and changed it since then.
     *
     * @throws IllegalArgumentException with a message for the player
     */
    public LimitedDeck keep(String player, UUID draft, String name, DeckList deck) {
        if (deck.kind() != Deck.Kind.LIMITED) throw new IllegalArgumentException("This deck is not from a draft");
        String shown = checked(name), owner = AccountService.key(player);
        UUID id = UUID.nameUUIDFromBytes((owner + " drafted " + draft).getBytes(StandardCharsets.UTF_8));
        Optional<LimitedDeck> before = deck(player, id);
        if (before.isPresent()) return before.get();
        // Everything is in one statement, so that two saves at the same time cannot pass the limit.
        database.sql("""
                        INSERT INTO limited_deck (id, owner_key, name, main, sideboard)
                        SELECT :id, :owner, :name, :main, :sideboard
                        WHERE (SELECT COUNT(*) FROM limited_deck WHERE owner_key = :owner) < :limit
                        ON CONFLICT (id) DO NOTHING""")
                .param("id", id.toString()).param("owner", owner).param("name", shown).param("main", json.writeValueAsString(deck.main()))
                .param("sideboard", json.writeValueAsString(deck.sideboard())).param("limit", MAXIMUM_DECKS).update();
        // Two clicks at the same time keep it once.
        return deck(player, id).orElseThrow(() -> new IllegalArgumentException("You can keep at most " + MAXIMUM_DECKS + " limited decks"));
    }

    /**
     * Changes the name, and which of the drafted cards are in the deck.
     *
     * @throws IllegalArgumentException with a message for the player
     */
    public LimitedDeck change(String player, UUID id, String name, Map<String, Integer> main) {
        DeckList before = find(player, id).orElseThrow(() -> new IllegalArgumentException("You have no such deck"));
        if (main == null || main.containsValue(null)) throw new IllegalArgumentException("A deck is required");
        String shown = checked(name);
        DeckList deck = before.changed(catalog, main, null);
        database.sql("UPDATE limited_deck SET name = ?, main = ?, sideboard = ? WHERE id = ? AND owner_key = ?")
                .params(shown, json.writeValueAsString(deck.main()), json.writeValueAsString(deck.sideboard()), id.toString(), AccountService.key(player)).update();
        return deck(player, id).orElseThrow();
    }

    /** Returns false if the player has no such deck. */
    public boolean delete(String player, UUID id) {
        return database.sql("DELETE FROM limited_deck WHERE id = ? AND owner_key = ?").params(id.toString(), AccountService.key(player)).update() > 0;
    }

    private static String checked(String name) {
        String shown = name == null ? "" : Normalizer.normalize(name.strip(), Normalizer.Form.NFC);
        if (shown.isEmpty() || shown.length() > DeckLibrary.MAXIMUM_NAME_LENGTH || shown.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Give the deck a name with at most " + DeckLibrary.MAXIMUM_NAME_LENGTH + " characters");
        }
        return shown;
    }

    private Map<String, Integer> cards(String text) { return json.readValue(text, new TypeReference<TreeMap<String, Integer>>() {}); }
}
