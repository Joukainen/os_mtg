package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Power Surge counts the untapped lands of the player whose upkeep it is, as they were before that player untapped. */
class PowerSurgeTest extends CardRulesTest {
    private static GameState tap(GameState state, List<UUID> lands) {
        GameState next = state;
        for (UUID land : lands) next = Zones.withCard(next, next.cardInstances().get(land).withTapped(true));
        return next;
    }

    private List<UUID> lands(PlayerId player, int count) {
        List<UUID> lands = new ArrayList<>();
        for (int i = 0; i < count; i++) lands.add(add(player, Zone.BATTLEFIELD, "Mountain"));
        return lands;
    }

    private static int lifeOf(GameState state, PlayerId player) { return state.players().get(player).lifeTotal(); }

    @Test
    void tappedLandsOfTheOpponentDoNotCount() {
        theirs("Power Surge");
        lands(t.one, 6);
        List<UUID> opponents = lands(t.two, 6);
        GameState opponentsTurn = tap(passUntil(nextTurn(main()), GameStep.PRECOMBAT_MAIN), opponents);

        GameState mine = passUntil(nextTurn(opponentsTurn), GameStep.PRECOMBAT_MAIN);
        assertEquals(lifeOf(opponentsTurn, t.one) - 6, lifeOf(mine, t.one), "All six lands of the player were untapped as the turn began");
        assertEquals(lifeOf(opponentsTurn, t.two), lifeOf(mine, t.two), "It is not the upkeep of the opponent");

        GameState theirs = passUntil(nextTurn(mine), GameStep.PRECOMBAT_MAIN);
        assertEquals(lifeOf(mine, t.two), lifeOf(theirs, t.two), "The lands were still tapped as the turn began, and untapped after that");
    }

    @Test
    void onlyTheUntappedOnesCountForThePlayerWhoseUpkeepItIs() {
        mine("Power Surge");
        List<UUID> mine = lands(t.one, 5);
        lands(t.two, 3);
        GameState state = tap(main(), mine.subList(0, 4));

        GameState theirs = passUntil(nextTurn(state), GameStep.PRECOMBAT_MAIN);
        assertEquals(lifeOf(state, t.two) - 3, lifeOf(theirs, t.two));
        GameState again = passUntil(nextTurn(theirs), GameStep.PRECOMBAT_MAIN);
        assertEquals(lifeOf(theirs, t.one) - 1, lifeOf(again, t.one));
    }
}
