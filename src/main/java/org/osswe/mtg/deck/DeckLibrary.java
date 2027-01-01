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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/** The decks each player has saved, which only the owner can see or change, and the shared decks that every player can use. */
@Service
public class DeckLibrary {
    static final int MAXIMUM_NAME_LENGTH = 60;
    static final int MAXIMUM_DECKS = 200;
    static final int MAXIMUM_PLANS = 10;

    /**
     * @param main      the number of copies by card name
     * @param sideboard the same for the sideboard; may be empty
     * @param rulesets  the rules it can be played by
     * @param problem   why the deck cannot be played by any rules; null if it can
     * @param plans     what the owner changes between the games of a match. Only the owner sees them
     */
    public record SavedDeck(UUID id, String name, Map<String, Integer> main, Map<String, Integer> sideboard, List<Ruleset> rulesets, String problem, List<Plan> plans) {}

    /**
     * Cards that are changed between two games. A plan can be older than the deck, and then it may not fit it any more.
     *
     * @param in  the number of copies by card name that come from the sideboard
     * @param out as many cards that go there
     */
    public record Plan(String name, Map<String, Integer> in, Map<String, Integer> out) {}

    /** A deck that every player can use. The creator is null if it is not known. */
    public record SharedDeck(UUID id, String name, String creator, Map<String, Integer> main, Map<String, Integer> sideboard, List<Ruleset> rulesets) {}

    private record DeckInFile(String name, String creator, Map<String, Integer> main, Map<String, Integer> sideboard) {}

    private final JdbcClient database;
    private final JsonMapper json;
    private final CardAccess access;
    /** By the catalog that the rules of the decks were found with. */
    private final Map<CardCatalog, List<SharedDeck>> shared = new IdentityHashMap<>();

    public DeckLibrary(JdbcClient database, JsonMapper json, CardAccess access) {
        this.database = database;
        this.json = json;
        this.access = access;
        shared.put(access.all(), readShared(access.all()));
        // Nobody has this name. It stands for every player who has not been let in to more.
        shared.computeIfAbsent(access.of(""), DeckLibrary::readShared);
    }

    /** The rules that the player can make decks for here. */
    public List<Ruleset> rulesets(String player) { return access.of(player).rulesets(); }

    /** The decks from {@code /decks/shared-decks.json}, and those for Premodern if it is open for anybody, in the order of the files. Nobody can change them in the game. */
    public List<SharedDeck> sharedDecks() { return shared.get(access.all()); }

    /** Those of them that the player can use. */
    public List<SharedDeck> sharedDecks(String player) { return shared.get(access.of(player)); }

    private static List<SharedDeck> readShared(CardCatalog catalog) {
        List<SharedDeck> all = new ArrayList<>(readShared(catalog, "shared-decks.json"));
        if (catalog.rulesets().contains(Ruleset.PREMODERN)) all.addAll(readShared(catalog, "premodern-decks.json"));
        return List.copyOf(all);
    }

    private static List<SharedDeck> readShared(CardCatalog catalog, String file) {
        // A mistake in the file must stop the start of the server, not a player who wants to use the deck.
        JsonMapper mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        try (InputStream input = DeckLibrary.class.getResourceAsStream("/decks/" + file)) {
            if (input == null) throw new IllegalStateException("Missing file: " + file);
            return Arrays.stream(mapper.readValue(input, DeckInFile[].class)).map(deck -> {
                Map<String, Integer> main = checked(catalog, deck.main()), sideboard = checked(catalog, deck.sideboard());
                String problem = problem(catalog, main, sideboard);
                if (problem != null) throw new IllegalStateException("The shared deck " + deck.name() + " cannot be played: " + problem);
                UUID id = UUID.nameUUIDFromBytes(("shared deck " + deck.name()).getBytes(StandardCharsets.UTF_8));
                return new SharedDeck(id, deck.name(), deck.creator(), main, sideboard, rulesets(catalog, main, sideboard));
            }).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    public List<SavedDeck> decksOf(String player) {
        CardCatalog catalog = access.of(player);
        return database.sql("SELECT id, name, main, sideboard, plans FROM deck LEFT JOIN deck_plan ON deck_id = id WHERE deck.owner_key = ? ORDER BY name_key").param(AccountService.key(player))
                .query((row, number) -> {
                    Map<String, Integer> main = cards(row.getString("main")), sideboard = cards(row.getString("sideboard"));
                    return new SavedDeck(UUID.fromString(row.getString("id")), row.getString("name"), main, sideboard, rulesets(catalog, main, sideboard), problem(catalog, main, sideboard), plans(row.getString("plans")));
                }).list();
    }

    /**
     * Saves a deck that can be played by at least one of the {@link Ruleset}s. Lists are imported finished, from Moxfield and the like, so a deck that breaks a
     * rule is refused with what is wrong. It replaces the player's deck with the same name, without regard to upper and lower case.
     *
     * @throws IllegalArgumentException with a message for the player
     */
    public SavedDeck save(String player, String name, Map<String, Integer> main, Map<String, Integer> sideboard) {
        String shown = named(name, "deck");
        CardCatalog catalog = access.of(player);
        Map<String, Integer> cards = checked(catalog, main), side = checked(catalog, sideboard);
        if (cards.isEmpty() && side.isEmpty()) throw new IllegalArgumentException("The deck has no cards");
        String problem = problem(catalog, cards, side);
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
        return new SavedDeck(id, shown, cards, side, rulesets(catalog, cards, side), null, plansOf(id));
    }

    /**
     * Keeps these plans for a deck instead of those it had.
     *
     * @return the deck with them; empty if the player has no such deck
     * @throws IllegalArgumentException with a message for the player
     */
    public Optional<SavedDeck> plan(String player, UUID id, List<Plan> plans) {
        Optional<SavedDeck> deck = decksOf(player).stream().filter(saved -> saved.id().equals(id)).findFirst();
        if (deck.isEmpty()) return deck;
        if (plans == null || plans.size() > MAXIMUM_PLANS) throw new IllegalArgumentException("A deck can have at most " + MAXIMUM_PLANS + " plans");
        CardCatalog catalog = access.of(player);
        List<Plan> known = deck.get().plans(), kept = new ArrayList<>();
        for (Plan plan : plans) {
            // One that was saved before is kept as it is, also when the deck has been changed since.
            if (known.contains(plan)) { kept.add(plan); continue; }
            if (plan == null) throw new IllegalArgumentException("The plan is missing");
            Plan checked = new Plan(named(plan.name(), "plan"), checked(catalog, plan.in()), checked(catalog, plan.out()));
            if (!isPart(checked.in(), deck.get().sideboard())) throw new IllegalArgumentException("The sideboard does not have all the cards that come in");
            if (!isPart(checked.out(), deck.get().main())) throw new IllegalArgumentException("The deck does not have all the cards that go out");
            int in = size(checked.in()), out = size(checked.out());
            if (in == 0 || in != out) throw new IllegalArgumentException("As many cards must go out as come in");
            kept.add(checked);
        }
        if (kept.stream().map(plan -> AccountService.key(plan.name())).distinct().count() < kept.size()) throw new IllegalArgumentException("Two plans have the same name");
        database.sql("""
                        INSERT INTO deck_plan (deck_id, owner_key, plans) SELECT id, owner_key, :plans FROM deck WHERE id = :id AND owner_key = :owner
                        ON CONFLICT (deck_id) DO UPDATE SET plans = excluded.plans""")
                .param("plans", json.writeValueAsString(kept)).param("id", id.toString()).param("owner", AccountService.key(player)).update();
        return decksOf(player).stream().filter(saved -> saved.id().equals(id)).findFirst();
    }

    private static boolean isPart(Map<String, Integer> cards, Map<String, Integer> all) {
        return cards.entrySet().stream().allMatch(card -> card.getValue() <= all.getOrDefault(card.getKey(), 0));
    }

    private static int size(Map<String, Integer> cards) { return cards.values().stream().mapToInt(Integer::intValue).sum(); }

    private List<Plan> plansOf(UUID id) {
        return database.sql("SELECT plans FROM deck_plan WHERE deck_id = ?").param(id.toString()).query(String.class).optional().map(this::plans).orElse(List.of());
    }

    private List<Plan> plans(String text) { return text == null ? List.of() : json.readValue(text, new TypeReference<List<Plan>>() {}); }

    /** The name as it is shown, or a refusal that says what it is for. */
    private static String named(String name, String what) {
        String shown = name == null ? "" : Normalizer.normalize(name.strip(), Normalizer.Form.NFC);
        if (shown.isEmpty() || shown.length() > MAXIMUM_NAME_LENGTH || shown.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Give the " + what + " a name with at most " + MAXIMUM_NAME_LENGTH + " characters");
        }
        return shown;
    }

    /** Returns false if the player has no such deck. */
    public boolean delete(String player, UUID id) {
        database.sql("DELETE FROM deck_plan WHERE deck_id = ? AND owner_key = ?").params(id.toString(), AccountService.key(player)).update();
        return database.sql("DELETE FROM deck WHERE id = ? AND owner_key = ?").params(id.toString(), AccountService.key(player)).update() > 0;
    }

    /**
     * Refuses a deck for a player who cannot use its cards.
     *
     * @param shown the name of the player as others see it
     */
    void requireUsable(SavedDeck deck, String shown) {
        CardCatalog catalog = access.of(shown);
        if (rulesets(catalog, deck.main(), deck.sideboard()).isEmpty()) {
            throw new IllegalArgumentException(shown + " cannot play by the " + deck.rulesets().stream().map(Ruleset::title).collect(Collectors.joining(" or ")) + " rules here yet");
        }
    }

    /** Refuses what can never be part of a deck. */
    private static Map<String, Integer> checked(CardCatalog catalog, Map<String, Integer> counts) {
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

    private static List<Ruleset> rulesets(CardCatalog catalog, Map<String, Integer> main, Map<String, Integer> sideboard) {
        return catalog.rulesets().stream().filter(ruleset -> Deck.problems(catalog, ruleset, main, sideboard).isEmpty()).toList();
    }

    /** Null if there are rules that the deck can be played by. Otherwise what the first rules say about it, or those that have all of its cards. */
    private static String problem(CardCatalog catalog, Map<String, Integer> main, Map<String, Integer> sideboard) {
        if (!rulesets(catalog, main, sideboard).isEmpty()) return null;
        Ruleset closest = catalog.rulesets().stream().filter(ruleset -> java.util.stream.Stream.concat(main.keySet().stream(), sideboard.keySet().stream()).allMatch(ruleset.pool()::contains))
                .findFirst().orElse(Ruleset.SWEDISH);
        return String.join(". ", Deck.problems(catalog, closest, main, sideboard));
    }

    private Map<String, Integer> cards(String text) { return json.readValue(text, new TypeReference<TreeMap<String, Integer>>() {}); }
}
