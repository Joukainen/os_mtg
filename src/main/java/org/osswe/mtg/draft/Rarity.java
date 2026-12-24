package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardDefinition;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** How rare a card was in the packs of its first set, from {@code /cards/rarities.json}, which also says where that comes from. */
public enum Rarity {
    RARE, UNCOMMON, COMMON;

    private record File(String source, String rule, List<String> rare, List<String> uncommon, List<String> common) {}

    private static final Map<String, Rarity> CARDS = read();

    public static Rarity of(CardDefinition card) {
        Rarity rarity = CARDS.get(card.name());
        if (rarity == null) throw new IllegalArgumentException("No rarity for " + card.name());
        return rarity;
    }

    private static Map<String, Rarity> read() {
        try (InputStream file = Rarity.class.getResourceAsStream("/cards/rarities.json")) {
            if (file == null) throw new IllegalStateException("rarities.json is missing");
            File read = JsonMapper.builder().build().readValue(file, File.class);
            Map<String, Rarity> cards = new HashMap<>();
            Map.of(RARE, read.rare(), UNCOMMON, read.uncommon(), COMMON, read.common()).forEach((rarity, names) -> {
                for (String name : names) if (cards.put(name, rarity) != null) throw new IllegalStateException(name + " has two rarities");
            });
            return Map.copyOf(cards);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
