package org.osswe.mtg.network;

import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import org.osswe.mtg.engine.GameOpening;
import org.osswe.mtg.game.CardObjectReference;
import org.osswe.mtg.game.GameState;
import org.osswe.mtg.game.PlayerId;
import org.osswe.mtg.network.GameView.Automation;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.KeyDeserializer;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Everything that is needed to go on with a game after the server has been restarted. It contains both hands and the
 * order of the libraries, so it must never be sent to a player.
 *
 * @param opening    null once both players have kept their hands
 * @param usedMillis how long each player has been thinking
 */
record SavedGame(int format, UUID gameId, List<Seat> seats, GameOpening opening, GameState state, Set<UUID> losers,
                 Map<PlayerId, Automation> automation, Map<PlayerId, PassingTurn> passingTurn, Map<PlayerId, Long> usedMillis) {
    /** Increase this when an older game can no longer be read correctly. */
    static final int FORMAT = 1;

    record Seat(String name, PlayerId id) {}

    /** A player passes for the rest of this turn; {@code responses} is true if they still want to respond to the opponent. */
    record PassingTurn(int turn, boolean responses) {}

    /** Reads and writes only the components of the records, and fails instead of guessing when something is missing or unknown. */
    private static final JsonMapper JSON = JsonMapper.builder()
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
        SavedGame game = JSON.readValue(json, SavedGame.class);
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
