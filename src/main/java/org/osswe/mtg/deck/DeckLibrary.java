package org.osswe.mtg.deck;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Deck;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** The decks each player has saved. Only the owner can see or change them. */
@Service
public class DeckLibrary {
    static final int MAXIMUM_NAME_LENGTH = 60;
    static final int MAXIMUM_DECKS = 200;

    /**
     * @param main      the number of copies by card name
     * @param sideboard the same for the sideboard; may be empty
     * @param problem   why the deck cannot be played yet; null if it can
     */
    public record SavedDeck(UUID id, String name, Map<String, Integer> main, Map<String, Integer> sideboard, String problem) {}

    private final JdbcClient database;
    private final JsonMapper json;
    private final CardCatalog catalog = CardCatalog.load();

    public DeckLibrary(JdbcClient database, JsonMapper json) {
        this.database = database;
        this.json = json;
    }

    public List<SavedDeck> decksOf(String player) {
        return database.sql("SELECT id, name, main, sideboard FROM deck WHERE owner_key = ? ORDER BY name_key").param(AccountService.key(player))
                .query((row, number) -> {
                    Map<String, Integer> main = cards(row.getString("main")), sideboard = cards(row.getString("sideboard"));
                    return new SavedDeck(UUID.fromString(row.getString("id")), row.getString("name"), main, sideboard, problem(main, sideboard));
                }).list();
    }

    /**
     * Saves a deck, also one that is not finished. It replaces the player's deck with the same name, without regard to upper and lower case.
     *
     * @throws IllegalArgumentException with a message for the player
     */
    public SavedDeck save(String player, String name, Map<String, Integer> main, Map<String, Integer> sideboard) {
        String shown = name == null ? "" : Normalizer.normalize(name.strip(), Normalizer.Form.NFC);
        if (shown.isEmpty() || shown.length() > MAXIMUM_NAME_LENGTH || shown.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Give the deck a name with at most " + MAXIMUM_NAME_LENGTH + " characters");
        }
        Map<String, Integer> cards = checked(main), side = checked(sideboard);
        if (cards.isEmpty() && side.isEmpty()) throw new IllegalArgumentException("The deck has no cards");
        String owner = AccountService.key(player), key = AccountService.key(shown);
        // Everything is in one statement, so that two saves at the same time cannot pass the limit.
        int saved = database.sql("""
                        INSERT INTO deck (id, owner_key, name_key, name, main, sideboard)
                        SELECT :id, :owner, :key, :name, :main, :sideboard
                        WHERE (SELECT COUNT(*) FROM deck WHERE owner_key = :owner AND name_key <> :key) < :limit
                        ON CONFLICT (owner_key, name_key) DO UPDATE SET name = excluded.name, main = excluded.main,
                            sideboard = excluded.sideboard, saved_at = CURRENT_TIMESTAMP""")
                .param("id", UUID.randomUUID().toString()).param("owner", owner).param("key", key).param("name", shown)
                .param("main", json.writeValueAsString(cards)).param("sideboard", json.writeValueAsString(side)).param("limit", MAXIMUM_DECKS)
                .update();
        if (saved == 0) throw new IllegalArgumentException("You can save at most " + MAXIMUM_DECKS + " decks");
        UUID id = UUID.fromString(database.sql("SELECT id FROM deck WHERE owner_key = ? AND name_key = ?").params(owner, key).query(String.class).single());
        return new SavedDeck(id, shown, cards, side, problem(cards, side));
    }

    /** Returns false if the player has no such deck. */
    public boolean delete(String player, UUID id) {
        return database.sql("DELETE FROM deck WHERE id = ? AND owner_key = ?").params(id.toString(), AccountService.key(player)).update() > 0;
    }

    /** Refuses what can never be part of a deck. A deck with too few cards can still be saved. */
    private Map<String, Integer> checked(Map<String, Integer> counts) {
        Map<String, Integer> cards = new TreeMap<>(counts == null ? Map.of() : counts);
        List<String> problems = new ArrayList<>();
        cards.forEach((name, count) -> {
            if (catalog.find(name).isEmpty()) problems.add("Unknown card: " + name);
            else if (count == null || count < 1 || count > 1000) problems.add("Invalid number of " + name);
        });
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join(". ", problems.subList(0, Math.min(20, problems.size()))));
        return cards;
    }

    private String problem(Map<String, Integer> main, Map<String, Integer> sideboard) {
        List<String> problems = new ArrayList<>();
        try {
            Deck.of(catalog, main);
        } catch (IllegalArgumentException invalid) {
            problems.add(invalid.getMessage());
        }
        problems.addAll(Deck.sideboardProblems(catalog, main, sideboard));
        return problems.isEmpty() ? null : String.join(". ", problems);
    }

    private Map<String, Integer> cards(String text) { return json.readValue(text, new TypeReference<TreeMap<String, Integer>>() {}); }
}
