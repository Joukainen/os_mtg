package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.network.GameView.CardView;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.InstantSource;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** What Proxy13 does with the advice for Grixis Tempo Flying, in whole games against the other shared decks. */
class DeckAdviceTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final String PROXY = Robots.NAME + "Proxy13", OTHER = Robots.NAME + "Ask", GRIXIS = "Grixis Tempo Flying";

    /** @param target null without one */
    private record Used(String card, boolean cast, GameStep step, boolean ownTurn, CardView target, int life) {}

    private static List<SharedDeck> decks() throws IOException {
        List<SharedDeck> decks = new ArrayList<>();
        try (InputStream file = DeckAdviceTest.class.getResourceAsStream("/decks/shared-decks.json")) {
            for (JsonNode deck : JsonMapper.builder().build().readTree(file)) {
                decks.add(new SharedDeck(UUID.randomUUID(), deck.get("name").asString(), "", cards(deck.get("main")), cards(deck.get("sideboard")), List.of(Ruleset.SWEDISH)));
            }
        }
        return decks;
    }

    private static Map<String, Integer> cards(JsonNode list) {
        Map<String, Integer> cards = new HashMap<>();
        if (list != null) list.properties().forEach(card -> cards.put(card.getKey(), card.getValue().asInt()));
        return cards;
    }

    private static List<Used> play(SharedDeck grixis, SharedDeck other, long seed) {
        List<Used> used = new ArrayList<>();
        RobotGame game = new RobotGame(new RobotGame.Pilot(PROXY, grixis, new GrixisTempoAdvice()), new RobotGame.Pilot(OTHER, other, DeckAdvice.NONE), CATALOG,
                InstantSource.system(), new Random(seed), (robot, update) -> {
            if (!robot.equals(PROXY)) return;
            GameView view = update.view();
            if (view.stack().isEmpty() || update.events().stream().noneMatch(event -> Set.of("SPELL_CAST", "ABILITY_ACTIVATED").contains(event.type()))) return;
            GameView.StackView top = view.stack().getLast();
            if (!top.controllerId().equals(view.you()) || top.card() == null) return;
            CardView target = top.targets().isEmpty() ? null : view.players().stream().flatMap(player -> player.battlefield().stream()).filter(card -> card.id().equals(top.targets().getFirst())).findFirst().orElse(null);
            used.add(new Used(top.card().name(), top.kind().name().startsWith("SPELL"), view.step(), view.activePlayer().equals(view.you()), target, view.players().getFirst().life()));
        });
        game.begin();
        while (!game.isOver()) game.decide();
        assertFalse(game.hasFailed());
        return used;
    }

    @Test
    void proxy13FollowsTheAdvice() throws IOException {
        List<SharedDeck> decks = decks();
        SharedDeck grixis = decks.stream().filter(deck -> deck.name().equals(GRIXIS)).findFirst().orElseThrow();
        List<Used> used = decks.stream().filter(deck -> deck != grixis).flatMap(other -> Stream.of(1L, 2L, 3L).flatMap(seed -> play(grixis, other, seed).stream())).toList();

        List<Used> barriers = used.stream().filter(each -> each.card().equals("Relic Barrier") && !each.cast()).toList();
        assertFalse(barriers.isEmpty());
        assertTrue(barriers.stream().allMatch(each -> !each.ownTurn() && each.step() == GameStep.UPKEEP), barriers::toString);

        List<Used> balls = used.stream().filter(each -> each.card().equals("Ball Lightning") && each.cast()).toList();
        assertFalse(balls.isEmpty());
        assertTrue(balls.stream().allMatch(each -> each.step() == GameStep.PRECOMBAT_MAIN), balls::toString);

        List<Used> denials = used.stream().filter(each -> each.cast() && Set.of("Sinkhole", "Boomerang").contains(each.card()) && each.target() != null && each.target().typeLine().contains("Land")).toList();
        assertFalse(denials.isEmpty());
        assertTrue(denials.stream().allMatch(each -> !each.target().name().equals("Mishra's Factory") || each.life() <= 10), denials::toString);
    }
}
