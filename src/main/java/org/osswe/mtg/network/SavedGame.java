package org.osswe.mtg.network;

import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.engine.GameOpening;
import org.osswe.mtg.game.CardObjectReference;
import org.osswe.mtg.game.GameState;
import org.osswe.mtg.game.PlayerId;
import org.osswe.mtg.network.GameView.Automation;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.KeyDeserializer;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Everything that is needed to go on with a game after the server has been restarted. It contains both hands and the
 * order of the libraries, so it must never be sent to a player.
 *
 * @param opening     null once both players have kept their hands
 * @param savedMillis the thinking time each player has saved; missing for one who has what everybody starts with
 * @param ruleset     what both decks followed; {@code SWEDISH} for drafted cards
 * @param match       null for a single game. Between two games, it is saved with the one that is finished
 * @param counts      which rating the match counts for; null for none
 * @param shuffle     what decides the shuffles of the whole match; null for a game from before the players could check them
 */
record SavedGame(int format, UUID gameId, List<Seat> seats, GameOpening opening, GameState state, Set<UUID> losers,
                 Map<PlayerId, Automation> automation, Map<PlayerId, PassingTurn> passingTurn, Map<PlayerId, Long> savedMillis,
                 Ruleset ruleset, BestOfThree.Saved match, Rating.Kind counts, FairShuffle.Saved shuffle) {
    /** Increase this when an older game can no longer be read correctly. */
    static final int FORMAT = 9;

    record Seat(String name, PlayerId id) {}

    /** A player passes for the rest of this turn; {@code responses} is true if they still want to respond to the opponent. */
    record PassingTurn(int turn, boolean responses) {}

    /** Reads and writes only the components of the records, and fails instead of guessing when something is missing or unknown. */
    static final JsonMapper JSON = JsonMapper.builder()
            .changeDefaultVisibility(all -> all.withFieldVisibility(Visibility.ANY)
                    .withGetterVisibility(Visibility.NONE).withIsGetterVisibility(Visibility.NONE))
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .addModule(new SimpleModule("map keys")
                    .addKeySerializer(PlayerId.class, key(id -> id.value().toString()))
                    .addKeyDeserializer(PlayerId.class, parsed(text -> new PlayerId(UUID.fromString(text))))
                    .addKeySerializer(CardObjectReference.class, key(card -> card.instanceId() + "/" + card.zoneChangeCount()))
                    .addKeyDeserializer(CardObjectReference.class, parsed(text -> {
                        String[] parts = text.split("/");
                        return new CardObjectReference(UUID.fromString(parts[0]), Long.parseLong(parts[1]));
                    })))
            .build();

    byte[] toJson() { return JSON.writeValueAsBytes(this); }

    static SavedGame fromJson(byte[] json) {
        JsonNode saved = JSON.readTree(json);
        if (saved instanceof ObjectNode old && old.path("format").asInt() == 1) {
            // It had the time that was used instead. The players get the time everybody starts with.
            old.remove("usedMillis");
            old.putObject("savedMillis");
            old.put("format", 2);
        }
        if (saved instanceof ObjectNode old && old.path("format").asInt() == 2) {
            // There were only single games.
            old.putNull("match");
            // The stop mode came without a new number, so some games of this format have it.
            for (JsonNode settings : old.path("automation")) if (!settings.has("stopMode")) ((ObjectNode) settings).putNull("stopMode");
            old.put("format", 3);
        }
        if (saved instanceof ObjectNode old && old.path("format").asInt() == 3) {
            // There were no drafts.
            for (JsonNode seat : old.path("match").path("seats")) ((ObjectNode) seat.get("cards")).put("kind", "CONSTRUCTED");
            old.put("format", 4);
        }
        if (saved instanceof ObjectNode old && old.path("format").asInt() == 4) {
            // Falling Star could only hit one creature. In a subgame, the games around it are saved inside it.
            for (JsonNode state = old.path("state"); state.isObject(); state = state.path("scheduled").path("outer")) {
                if (!(state.path("scheduled").path("blackjack") instanceof ObjectNode round)) continue;
                JsonNode aim = round.remove("aim");
                ArrayNode aims = round.putArray("aims");
                if (aim != null && !aim.isNull()) aims.add(aim);
            }
            old.put("format", 5);
        }
        if (saved instanceof ObjectNode old && old.path("format").asInt() == 5) {
            // Everybody played by the Swedish rules.
            old.put("ruleset", "SWEDISH");
            for (JsonNode seat : old.path("match").path("seats")) ((ObjectNode) seat.get("cards")).put("ruleset", "SWEDISH");
            old.put("format", 6);
        }
        if (saved instanceof ObjectNode old && old.path("format").asInt() == 6) {
            // There were no ratings when it began.
            old.putNull("counts");
            old.put("format", 7);
        }
        if (saved instanceof ObjectNode old && old.path("format").asInt() == 7) {
            // Nobody could check the shuffles.
            old.putNull("shuffle");
            old.put("format", 8);
        }
        if (saved instanceof ObjectNode old && old.path("format").asInt() == 8) {
            // Chance decided who began, and nobody saw it.
            for (JsonNode played : old.path("shuffle").path("games")) ((ObjectNode) played).putArray("dice");
            old.put("format", FORMAT);
        }
        SavedGame game = JSON.treeToValue(saved, SavedGame.class);
        if (game.format() != FORMAT) throw new IllegalArgumentException("Unknown format " + game.format());
        return game;
    }

    private static <T> ValueSerializer<T> key(Function<T, String> text) {
        return new ValueSerializer<>() {
            @Override
            public void serialize(T value, JsonGenerator generator, SerializationContext context) { generator.writeName(text.apply(value)); }
        };
    }

    private static KeyDeserializer parsed(Function<String, Object> value) {
        return new KeyDeserializer() {
            @Override
            public Object deserializeKey(String text, DeserializationContext context) { return value.apply(text); }
        };
    }
}
