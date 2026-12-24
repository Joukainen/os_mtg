package org.osswe.mtg.card;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The playable cards, read from the JSON files in {@code /cards}.
 *
 * <p>{@code card-data.json} holds cost, types, colors, power and toughness. The key files hold rules text and
 * ability keys. Every card must be in both, and in only one key file. Nothing is fetched from the network.
 */
public final class CardCatalog {
    private static final String DATA_FILE = "card-data.json";
    private static final List<String> KEY_FILES = List.of("ability-keys.json", "creature-ability-keys.json",
            "until-end-of-turn-ability-keys.json", "basic-land-ability-keys.json");

    private record CardData(String name, UUID oracleId, String manaCost, String typeLine, Set<String> colors,
                            String power, String toughness) {}

    private record Token(String name, String typeLine, String oracleText, Set<String> colors, String power, String toughness,
                         Set<String> abilities) {}

    private record CardKeys(String name, String oracleText, Set<String> abilities) {}

    /** Loaded once, because every game uses the same tokens. */
    private static final Map<String, CardDefinition> TOKENS = tokens();

    private final Map<String, CardDefinition> cards;

    private CardCatalog(Map<String, CardDefinition> cards) { this.cards = cards; }

    public static CardCatalog load() {
        // A misspelled field must not silently produce a card without abilities.
        JsonMapper mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        Map<String, CardKeys> keys = new TreeMap<>();
        for (String file : KEY_FILES) {
            for (CardKeys card : read(mapper, file, CardKeys[].class)) {
                if (card.oracleText() == null || card.abilities() == null) {
                    throw new IllegalStateException("Rules text or abilities are missing in " + file + ": " + card.name());
                }
                if (keys.put(card.name(), card) != null) {
                    throw new IllegalStateException("The card has ability keys twice: " + card.name());
                }
            }
        }
        Map<String, CardDefinition> cards = new TreeMap<>();
        for (CardData data : read(mapper, DATA_FILE, CardData[].class)) {
            CardKeys card = keys.remove(data.name());
            if (card == null) throw new IllegalStateException("No ability keys, or duplicate data, for " + data.name());
            cards.put(data.name(), new CardDefinition(data.oracleId(), data.name(), ManaCost.parse(data.manaCost()),
                    data.typeLine(), card.oracleText(), data.colors(), data.power(), data.toughness(), card.abilities()));
        }
        if (!keys.isEmpty()) throw new IllegalStateException("No card data for " + keys.keySet());
        return new CardCatalog(cards);
    }

    /** The token with this name, from {@code tokens.json}. */
    public static CardDefinition token(String name) {
        CardDefinition token = TOKENS.get(name);
        if (token == null) throw new IllegalStateException("Unknown token: " + name);
        return token;
    }

    private static Map<String, CardDefinition> tokens() {
        JsonMapper mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        Map<String, CardDefinition> tokens = new TreeMap<>();
        for (Token token : read(mapper, "tokens.json", Token[].class)) {
            UUID id = UUID.nameUUIDFromBytes(("token " + token.name()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            tokens.put(token.name(), new CardDefinition(id, token.name(), ManaCost.zero(), token.typeLine(), token.oracleText(),
                    token.colors(), token.power(), token.toughness(), token.abilities()));
        }
        return Map.copyOf(tokens);
    }

    /** Loaded the first time a player must name a card. */
    private static final class Names {
        private static final List<String> ALL = List.copyOf(load().cards.keySet());
    }

    /** The names of all cards, in alphabetical order. */
    public static List<String> names() { return Names.ALL; }

    /** All cards, ordered by name. */
    public Collection<CardDefinition> all() { return List.copyOf(cards.values()); }

    /** Finds a card by its exact English name. */
    public Optional<CardDefinition> find(String name) { return Optional.ofNullable(cards.get(name)); }

    private static <T> List<T> read(JsonMapper mapper, String file, Class<T[]> type) {
        try (InputStream input = CardCatalog.class.getResourceAsStream("/cards/" + file)) {
            if (input == null) throw new IllegalStateException("Missing card file: " + file);
            return List.of(mapper.readValue(input, type));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }
}
