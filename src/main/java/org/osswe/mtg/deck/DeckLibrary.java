package org.osswe.mtg.deck;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.card.Ruleset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** The decks each player has saved, which only the owner can see or change, and the shared decks that every player can use. */
@Service
public class DeckLibrary {
    static final int MAXIMUM_NAME_LENGTH = 60;
    static final int MAXIMUM_DECKS = 200;

    /**
     * @param main      the number of copies by card name
     * @param sideboard the same for the sideboard; may be empty
     * @param rulesets  the rules it can be played by
     * @param problem   why the deck cannot be played by any rules; null if it can
     */
    public record SavedDeck(UUID id, String name, Map<String, Integer> main, Map<String, Integer> sideboard, List<Ruleset> rulesets, String problem) {}

    /** A deck that every player can use. The creator is null if it is not known. */
    public record SharedDeck(UUID id, String name, String creator, Map<String, Integer> main, Map<String, Integer> sideboard, List<Ruleset> rulesets) {}

    private record DeckInFile(String name, String creator, Map<String, Integer> main, Map<String, Integer> sideboard) {}

    private final JdbcClient database;
    private final JsonMapper json;
    private final CardCatalog catalog;
    private final List<SharedDeck> shared;

    public DeckLibrary(JdbcClient database, JsonMapper json, CardCatalog catalog) {
        this.database = database;
        this.json = json;
        this.catalog = catalog;
        List<SharedDeck> all = new ArrayList<>(readShared("shared-decks.json"));
        if (rulesets().contains(Ruleset.PREMODERN)) all.addAll(readShared("premodern-decks.json"));
        shared = List.copyOf(all);
    }

    /** The rules that decks can be made for here. */
    public List<Ruleset> rulesets() { return catalog.rulesets(); }

    /** The decks from {@code /decks/shared-decks.json}, and those for Premodern if it is open, in the order of the files. Nobody can change them in the game. */
    public List<SharedDeck> sharedDecks() { return shared; }

    private List<SharedDeck> readShared(String file) {
        // A mistake in the file must stop the start of the server, not a player who wants to use the deck.
        JsonMapper mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        try (InputStream input = DeckLibrary.class.getResourceAsStream("/decks/" + file)) {
            if (input == null) throw new IllegalStateException("Missing file: " + file);
            return Arrays.stream(mapper.readValue(input, DeckInFile[].class)).map(deck -> {
                Map<String, Integer> main = checked(deck.main()), sideboard = checked(deck.sideboard());
                String problem = problem(main, sideboard);
                if (problem != null) throw new IllegalStateException("The shared deck " + deck.name() + " cannot be played: " + problem);
                UUID id = UUID.nameUUIDFromBytes(("shared deck " + deck.name()).getBytes(StandardCharsets.UTF_8));
                return new SharedDeck(id, deck.name(), deck.creator(), main, sideboard, rulesets(main, sideboard));
            }).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    public List<SavedDeck> decksOf(String player) {
        return database.sql("SELECT id, name, main, sideboard FROM deck WHERE owner_key = ? ORDER BY name_key").param(AccountService.key(player))
                .query((row, number) -> {
                    Map<String, Integer> main = cards(row.getString("main")), sideboard = cards(row.getString("sideboard"));
                    return new SavedDeck(UUID.fromString(row.getString("id")), row.getString("name"), main, sideboard, rulesets(main, sideboard), problem(main, sideboard));
                }).list();
    }

    /**
     * Saves a deck that can be played by at least one of the {@link Ruleset}s. Lists are imported finished, from Moxfield and the like, so a deck that breaks a
     * rule is refused with what is wrong. It replaces the player's deck with the same name, without regard to upper and lower case.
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
        String problem = problem(cards, side);
        if (problem != null) throw new IllegalArgumentException("The deck was not saved. " + problem);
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
        return new SavedDeck(id, shown, cards, side, rulesets(cards, side), null);
    }

    /** Returns false if the player has no such deck. */
    public boolean delete(String player, UUID id) {
        return database.sql("DELETE FROM deck WHERE id = ? AND owner_key = ?").params(id.toString(), AccountService.key(player)).update() > 0;
    }

    /** Refuses what can never be part of a deck. */
    private Map<String, Integer> checked(Map<String, Integer> counts) {
        Map<String, Integer> cards = new TreeMap<>(counts == null ? Map.of() : counts);
        List<String> problems = new ArrayList<>();
        if (cards.size() > Deck.MAXIMUM_SIZE) throw new IllegalArgumentException("There are too many different cards");
        cards.forEach((name, count) -> {
            if (catalog.find(name).isEmpty()) problems.add("Unknown card: " + name);
            else if (count == null || count < 1 || count > 1000) problems.add("Invalid number of " + name);
        });
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join(". ", problems.subList(0, Math.min(20, problems.size()))));
        return cards;
    }

    private List<Ruleset> rulesets(Map<String, Integer> main, Map<String, Integer> sideboard) {
        return rulesets().stream().filter(ruleset -> Deck.problems(catalog, ruleset, main, sideboard).isEmpty()).toList();
    }

    /** Null if there are rules that the deck can be played by. Otherwise what the first rules say about it, or those that have all of its cards. */
    private String problem(Map<String, Integer> main, Map<String, Integer> sideboard) {
        if (!rulesets(main, sideboard).isEmpty()) return null;
        Ruleset closest = rulesets().stream().filter(ruleset -> java.util.stream.Stream.concat(main.keySet().stream(), sideboard.keySet().stream()).allMatch(ruleset.pool()::contains))
                .findFirst().orElse(Ruleset.SWEDISH);
        return String.join(". ", Deck.problems(catalog, closest, main, sideboard));
    }

    private Map<String, Integer> cards(String text) { return json.readValue(text, new TypeReference<TreeMap<String, Integer>>() {}); }
}
