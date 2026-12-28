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
 *
 * <p>The cards of Fallen Empires have files of their own too, because the Swedish rules do not allow them. They are always loaded, and
 * {@link CardPool} says who can use them.
 *
 * <p>The cards that are only for Premodern have files of their own, so that nothing about them can reach an Old School game.
 */
public final class CardCatalog {
    private static final String DATA_FILE = "card-data.json";
    private static final List<String> KEY_FILES = List.of("ability-keys.json", "creature-ability-keys.json",
            "until-end-of-turn-ability-keys.json", "basic-land-ability-keys.json", "fallen-empires-ability-keys.json");
    private static final String FALLEN_EMPIRES_DATA_FILE = "fallen-empires-card-data.json";
    private static final String PREMODERN_DATA_FILE = "premodern-card-data.json";
    private static final String PREMODERN_KEY_FILE = "premodern-ability-keys.json";
    /** The names of the older cards that are also in Premodern. */
    private static final String IN_BOTH_FILE = "premodern-names.json";

    private record CardData(String name, UUID oracleId, String manaCost, String typeLine, Set<String> colors,
                            String power, String toughness) {}

    private record Token(String key, String name, String typeLine, String oracleText, Set<String> colors, String power, String toughness,
                         Set<String> abilities) {}

    private record CardKeys(String name, String oracleText, Set<String> abilities) {}

    /** Loaded once, because every game uses the same tokens. */
    private static final Map<String, CardDefinition> TOKENS = tokens();

    private final Map<String, CardDefinition> cards;
    private final Set<CardPool> pools;

    private CardCatalog(Map<String, CardDefinition> cards, Set<CardPool> pools) {
        this.cards = cards;
        this.pools = pools;
    }

    /** The cards of Old School. */
    public static CardCatalog load() { return load(false); }

    /** @param premodern whether to have the cards that are only for Premodern too */
    public static CardCatalog load(boolean premodern) {
        return premodern ? read(Set.of(CardPool.values()), join(KEY_FILES, PREMODERN_KEY_FILE), List.of(DATA_FILE, FALLEN_EMPIRES_DATA_FILE, PREMODERN_DATA_FILE))
                : read(Set.of(CardPool.OLD_SCHOOL, CardPool.WITH_FALLEN_EMPIRES), KEY_FILES, List.of(DATA_FILE, FALLEN_EMPIRES_DATA_FILE));
    }

    private static List<String> join(List<String> files, String another) { return java.util.stream.Stream.concat(files.stream(), java.util.stream.Stream.of(another)).toList(); }

    private static CardCatalog read(Set<CardPool> pools, List<String> keyFiles, List<String> dataFiles) {
        // A misspelled field must not silently produce a card without abilities.
        JsonMapper mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        Map<String, CardKeys> keys = new TreeMap<>();
        for (String file : keyFiles) {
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
        for (String file : dataFiles) {
            for (CardData data : read(mapper, file, CardData[].class)) {
                CardKeys card = keys.remove(data.name());
                if (card == null) throw new IllegalStateException("No ability keys, or duplicate data, for " + data.name());
                cards.put(data.name(), new CardDefinition(data.oracleId(), data.name(), ManaCost.parse(data.manaCost()),
                        data.typeLine(), card.oracleText(), data.colors(), data.power(), data.toughness(), card.abilities()));
            }
        }
        if (!keys.isEmpty()) throw new IllegalStateException("No card data for " + keys.keySet());
        return new CardCatalog(cards, pools);
    }

    static Set<String> namesOnlyInPremodern() { return namesIn(PREMODERN_DATA_FILE); }

    static Set<String> namesInFallenEmpires() { return namesIn(FALLEN_EMPIRES_DATA_FILE); }

    private static Set<String> namesIn(String file) {
        JsonMapper mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        return read(mapper, file, CardData[].class).stream().map(CardData::name).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    static Set<String> namesInBoth() { return Set.copyOf(read(JsonMapper.builder().build(), IN_BOTH_FILE, String[].class)); }

    /** The rulesets that this catalog has the cards for. */
    public List<Ruleset> rulesets() { return java.util.Arrays.stream(Ruleset.values()).filter(ruleset -> pools.contains(ruleset.pool())).toList(); }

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
            // Two different tokens can have the same name, and then one of them has another key.
            String key = token.key() == null ? token.name() : token.key();
            UUID id = UUID.nameUUIDFromBytes(("token " + key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            tokens.put(key, new CardDefinition(id, token.name(), ManaCost.zero(), token.typeLine(), token.oracleText(),
                    token.colors(), token.power(), token.toughness(), token.abilities()));
        }
        return Map.copyOf(tokens);
    }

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
