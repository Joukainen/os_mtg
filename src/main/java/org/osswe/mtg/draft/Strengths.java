package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardDefinition;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;

/**
 * How much each card helps a deck that a robot plays, from {@code /cards/robot-strengths.json}, which also says how it was found: robots played Grid decks
 * against each other, and nobody's games were copied. It is not about how good a card is for a player: a robot wins less with a card it plays badly.
 */
final class Strengths {
    /** How much they count beside {@link DraftRobot}'s own judgement, which gets the rest. Both were measured, robot against robot. */
    private static final double WEIGHT = 12, OWN_JUDGEMENT = .5;

    private record Found(String about, int games, Map<String, Double> cards) {}

    private static final Map<String, Double> CARDS = read();

    private Strengths() {}

    static double worth(CardDefinition card, double own) { return OWN_JUDGEMENT * own + (1 - OWN_JUDGEMENT) + WEIGHT * CARDS.getOrDefault(card.name(), 0.0); }

    static Map<String, Double> cards() { return CARDS; }

    private static Map<String, Double> read() {
        try (InputStream file = Strengths.class.getResourceAsStream("/cards/robot-strengths.json")) {
            if (file == null) throw new IllegalStateException("robot-strengths.json is missing");
            return Map.copyOf(JsonMapper.builder().build().readValue(file, Found.class).cards());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
