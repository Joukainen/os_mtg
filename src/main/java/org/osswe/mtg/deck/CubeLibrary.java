package org.osswe.mtg.deck;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.draft.Cube;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.text.Normalizer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The cubes each player has made. Only the owner can see or change them, but everybody at a draft table can see the cube that is drafted there. */
@Service
public class CubeLibrary {
    static final int MAXIMUM_CUBES = 50;
    static final int MAXIMUM_CARDS = 1000;

    /** @param cards by name, in the order of the alphabet */
    public record SavedCube(UUID id, String name, List<String> cards) {}

    private final JdbcClient database;
    private final JsonMapper json;
    private final CardCatalog catalog;

    public CubeLibrary(JdbcClient database, JsonMapper json, CardCatalog catalog) {
        this.database = database;
        this.json = json;
        this.catalog = catalog;
    }

    public List<SavedCube> cubesOf(String player) {
        return database.sql("SELECT id, name, cards FROM cube WHERE owner_key = ? ORDER BY name_key").param(AccountService.key(player))
                .query((row, number) -> cube(row.getString("id"), row.getString("name"), row.getString("cards"))).list();
    }

    /** Empty if the player has no such cube. */
    public Optional<SavedCube> find(String player, UUID id) {
        return database.sql("SELECT id, name, cards FROM cube WHERE owner_key = ? AND id = ?").params(AccountService.key(player), id.toString())
                .query((row, number) -> cube(row.getString("id"), row.getString("name"), row.getString("cards"))).optional();
    }

    /**
     * Saves a cube, which does not need to have enough cards for a draft yet. It replaces the player's cube with the same name, without regard to upper
     * and lower case.
     *
     * @throws IllegalArgumentException with a message for the player
     */
    public SavedCube save(String player, String name, List<String> cards) {
        String shown = name == null ? "" : Normalizer.normalize(name.strip(), Normalizer.Form.NFC);
        if (shown.isEmpty() || shown.length() > DeckLibrary.MAXIMUM_NAME_LENGTH || shown.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Give the cube a name with at most " + DeckLibrary.MAXIMUM_NAME_LENGTH + " characters");
        }
        if (cards == null || cards.isEmpty()) throw new IllegalArgumentException("The cube has no cards");
        if (cards.size() > MAXIMUM_CARDS) throw new IllegalArgumentException("A cube can have at most " + MAXIMUM_CARDS + " cards");
        if (cards.stream().anyMatch(java.util.Objects::isNull)) throw new IllegalArgumentException("A card has no name");
        // It refuses a card that is there twice, and one that cannot be drafted here.
        Cube.chosen(catalog, cards);
        List<String> sorted = cards.stream().sorted().toList();
        String owner = AccountService.key(player), key = AccountService.key(shown);
        // Everything is in one statement, so that two saves at the same time cannot pass the limit.
        int saved = database.sql("""
                        INSERT INTO cube (id, owner_key, name_key, name, cards)
                        SELECT :id, :owner, :key, :name, :cards
                        WHERE (SELECT COUNT(*) FROM cube WHERE owner_key = :owner AND name_key <> :key) < :limit
                        ON CONFLICT (owner_key, name_key) DO UPDATE SET name = excluded.name, cards = excluded.cards, saved_at = CURRENT_TIMESTAMP""")
                .param("id", UUID.randomUUID().toString()).param("owner", owner).param("key", key).param("name", shown)
                .param("cards", json.writeValueAsString(sorted)).param("limit", MAXIMUM_CUBES)
                .update();
        if (saved == 0) throw new IllegalArgumentException("You can save at most " + MAXIMUM_CUBES + " cubes");
        return new SavedCube(UUID.fromString(database.sql("SELECT id FROM cube WHERE owner_key = ? AND name_key = ?").params(owner, key).query(String.class).single()), shown, sorted);
    }

    /** Returns false if the player has no such cube. */
    public boolean delete(String player, UUID id) {
        return database.sql("DELETE FROM cube WHERE id = ? AND owner_key = ?").params(id.toString(), AccountService.key(player)).update() > 0;
    }

    private SavedCube cube(String id, String name, String cards) {
        return new SavedCube(UUID.fromString(id), name, json.readValue(cards, new TypeReference<List<String>>() {}));
    }
}
