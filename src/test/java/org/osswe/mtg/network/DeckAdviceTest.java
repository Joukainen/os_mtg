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

/** What Spellslingerx13 does with the advice for its decks, in whole games against the other shared decks. */
class DeckAdviceTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final String PROXY = Robots.NAME + "Spellslingerx13", OTHER = Robots.NAME + "Ask", GRIXIS = "Grixis Tempo Flying";

    /** @param target null without one */
    private record Used(String card, boolean cast, GameStep step, boolean ownTurn, CardView target, int life, int turn) {}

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

    private static List<Used> play(SharedDeck grixis, SharedDeck other, long seed) { return play(grixis, new GrixisTempoAdvice(), other, seed); }

    private static List<Used> play(SharedDeck deck, DeckAdvice advice, SharedDeck other, long seed) {
        List<Used> used = new ArrayList<>();
        RobotGame game = new RobotGame(new RobotGame.Pilot(PROXY, deck, advice), new RobotGame.Pilot(OTHER, other, DeckAdvice.NONE), CATALOG,
                InstantSource.system(), new Random(seed), (robot, update) -> {
            if (!robot.equals(PROXY)) return;
            GameView view = update.view();
            if (view.stack().isEmpty() || update.events().stream().noneMatch(event -> Set.of("SPELL_CAST", "ABILITY_ACTIVATED").contains(event.type()))) return;
            GameView.StackView top = view.stack().getLast();
            if (!top.controllerId().equals(view.you()) || top.card() == null) return;
            CardView target = top.targets().isEmpty() ? null : view.players().stream().flatMap(player -> player.battlefield().stream()).filter(card -> card.id().equals(top.targets().getFirst())).findFirst().orElse(null);
            used.add(new Used(top.card().name(), top.kind().name().startsWith("SPELL"), view.step(), view.activePlayer().equals(view.you()), target, view.players().getFirst().life(), view.turn()));
        });
        game.begin();
        while (!game.isOver()) game.decide();
        assertFalse(game.hasFailed());
        return used;
    }

    @Test
    void aCardIsOnlyInOneConceptAndADeckWithoutOneIsPlayedByRulesOfThumb() throws IOException {
        for (DeckAdvice advice : List.of(new DimirParfaitAdvice(), new GrixisTempoAdvice())) {
            List<String> cards = advice.concepts().stream().flatMap(concept -> concept.cards().stream()).toList();
            assertEquals(cards.size(), Set.copyOf(cards).size());
            assertTrue(cards.stream().filter(name -> !Set.of(Concept.LAND, Concept.SEARCH).contains(name)).allMatch(name -> CATALOG.find(name).isPresent()), cards::toString);
        }
        List<SharedDeck> decks = decks();
        SharedDeck grixis = decks.stream().filter(deck -> deck.name().equals(GRIXIS)).findFirst().orElseThrow();
        SharedDeck other = decks.stream().filter(deck -> deck != grixis).findFirst().orElseThrow();
        DeckAdvice without = new TaughtAdvice(new GrixisTempoAdvice(), List::of, () -> Set.of("grixis-barrier"));
        List<Used> with = new ArrayList<>(), off = new ArrayList<>();
        for (long seed = 1; seed <= 4; seed++) { with.addAll(play(grixis, other, seed)); off.addAll(play(grixis, without, other, seed)); }
        assertNotEquals(with.stream().map(Used::card).toList(), off.stream().map(Used::card).toList());
    }

    /** Whether Relic Barrier can tap Howling Mine instead of the own Winter Orb. */
    @Test
    void itStaysLockedWhenItHasEnoughMana() {
        assertTrue(DimirParfaitAdvice.canStayLocked(1, 4, 2, List.of(3, 4)));
        assertFalse(DimirParfaitAdvice.canStayLocked(0, 4, 1, List.of(3)));
        assertTrue(DimirParfaitAdvice.canStayLocked(0, 4, 1, List.of(8, 2)), "It could not pay for the first one anyway");
        assertFalse(DimirParfaitAdvice.canStayLocked(0, 4, 0, List.of()), "One mana is not enough to draw for");
        assertTrue(DimirParfaitAdvice.canStayLocked(4, 4, 0, List.of(4)));
    }

    /** One land and an empty hand, against somebody who has just kept seven cards. */
    @Test
    void balanceCountsWhatTheOpponentLoses() {
        assertEquals(5, DimirParfaitAdvice.gainOfBalance(2, 1, 0, 7, 1, 0));
        assertEquals(-4, DimirParfaitAdvice.gainOfBalance(6, 2, 0, 3, 1, 0));
        assertEquals(3, DimirParfaitAdvice.gainOfBalance(1, 3, 0, 1, 3, 3));
    }

    @Test
    void balanceComesInTheFirstTurnsAfterTheCheapArtifacts() throws IOException {
        SharedDeck deck = new SharedDeck(UUID.randomUUID(), "Dimir Parfait", null, Map.of("Balance", 1, "Black Vise", 4, "Mox Pearl", 1, "Mox Jet", 1, "Mox Sapphire", 1, "Sol Ring", 1, "Black Lotus", 1,
                "Tundra", 4, "Plains", 46), Map.of(), List.of(Ruleset.SWEDISH));
        List<Used> all = decks().parallelStream().flatMap(other -> Stream.of(1L, 2L, 3L, 4L).flatMap(seed -> play(deck, new DimirParfaitAdvice(), other, seed).stream())).toList();
        assertTrue(all.stream().filter(each -> each.card().equals("Balance")).allMatch(Used::ownTurn));
        assertTrue(all.stream().anyMatch(each -> each.card().equals("Balance") && each.turn() <= 4), "It is best early");
    }

    /** Whether it casts Wheel of Fortune or Timetwister. */
    @Test
    void sevenNewCardsAreNotForAnOpponentWhoIsLocked() {
        assertTrue(DimirParfaitAdvice.wantsNewHands(false, 0, 2, 2, 20));
        assertFalse(DimirParfaitAdvice.wantsNewHands(true, 0, 2, 2, 20));
        assertTrue(DimirParfaitAdvice.wantsNewHands(true, 0, 1, 6, 20), "Unless they hardly gain anything");
        assertTrue(DimirParfaitAdvice.wantsNewHands(true, 1, 4, 0, 20), "Or it hurts them");
        assertTrue(DimirParfaitAdvice.wantsNewHands(true, 2, 7, 0, 14));
        assertFalse(DimirParfaitAdvice.wantsNewHands(false, 1, 7, 0, 14));
    }

    @Test
    void spellslingerFollowsTheAdvice() throws IOException {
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

    /** Not the real list, only enough of it for the cards to meet. */
    private static final Map<String, Integer> DIMIR = Map.of("Relic Barrier", 4, "Winter Orb", 4, "Howling Mine", 4, "Underworld Dreams", 4, "Boomerang", 4, "Sinkhole", 4, "Mox Jet", 1,
            "Underground Sea", 4, "Swamp", 21, "Island", 10);

    @Test
    void spellslingerOpensItsOwnWinterOrbInTheEndStepOfTheOpponent() throws IOException {
        SharedDeck dimir = new SharedDeck(UUID.randomUUID(), "Dimir Parfait", null, DIMIR, Map.of(), List.of(Ruleset.SWEDISH));
        List<Used> used = decks().parallelStream().flatMap(other -> Stream.of(1L, 2L, 3L, 4L, 5L).flatMap(seed -> play(dimir, new DimirParfaitAdvice(), other, seed).stream())).toList();

        List<Used> barriers = used.stream().filter(each -> each.card().equals("Relic Barrier") && !each.cast()).toList();
        assertTrue(barriers.stream().noneMatch(Used::ownTurn), barriers::toString);
        assertFalse(barriers.stream().filter(each -> each.target() != null && each.target().name().equals("Winter Orb")).toList().isEmpty());
        assertTrue(barriers.stream().filter(each -> each.step() == GameStep.END_STEP).allMatch(each -> each.target().name().equals("Winter Orb")), barriers::toString);
        assertTrue(barriers.stream().filter(each -> each.target() != null && Set.of("Winter Orb", "Howling Mine").contains(each.target().name()))
                .allMatch(each -> each.step() == (each.target().name().equals("Winter Orb") ? GameStep.END_STEP : GameStep.UPKEEP)), barriers::toString);

        List<Used> taken = used.stream().filter(each -> each.card().equals("Boomerang") && each.target() != null && each.target().typeLine().contains("Land") && !each.ownTurn()).toList();
        assertFalse(taken.isEmpty());
        assertTrue(taken.stream().allMatch(each -> each.step() == GameStep.UPKEEP), taken::toString);
    }
}
