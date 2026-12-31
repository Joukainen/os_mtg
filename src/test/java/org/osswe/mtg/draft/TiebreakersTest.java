package org.osswe.mtg.draft;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.draft.DraftTable.Match;
import org.osswe.mtg.draft.DraftTable.Score;
import org.osswe.mtg.draft.DraftTable.Standing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TiebreakersTest {
    private static Match match(String one, String two, int winsOne, int winsTwo) {
        return new Match(one, two, two != null, true, winsOne == winsTwo ? null : winsOne > winsTwo ? one : two, new Score(winsOne, winsTwo, 0));
    }

    private static List<String> order(List<Standing> standings) { return standings.stream().map(one -> one.place() + " " + one.player()).toList(); }

    private static Standing of(String player, List<Standing> standings) { return standings.stream().filter(one -> one.player().equals(player)).findFirst().orElseThrow(); }

    @Test
    void everybodyHasBeatenSomebodyAndTheGamesDecide() {
        List<Match> matches = List.of(match("anna", "Bo", 2, 0), match("cilla", null, 2, 0), match("Bo", "cilla", 2, 1), match("anna", null, 2, 0),
                match("cilla", "anna", 2, 1), match("Bo", null, 2, 0));
        List<Standing> standings = Tiebreakers.standings(List.of("Bo", "cilla", "anna"), matches);
        assertEquals(List.of("1 anna", "2 cilla", "3 Bo"), order(standings));
        for (Standing one : standings) {
            assertEquals(6, one.points());
            assertEquals(2 / 3.0, one.opponentsMatches(), 1e-6);
        }
        assertEquals(5 / 7.0, of("anna", standings).games(), 1e-6);
        assertEquals(5 / 8.0, of("cilla", standings).games(), 1e-6);
        assertEquals(4 / 7.0, of("Bo", standings).games(), 1e-6);
        // A round without an opponent is no opponent.
        assertEquals((4 / 7.0 + 5 / 8.0) / 2, of("anna", standings).opponentsGames(), 1e-6);
    }

    @Test
    void theOpponentsCountBeforeTheGames() {
        // Dag has lost no game, but anna met those who win.
        List<Match> matches = List.of(match("anna", "Bo", 2, 1), match("Dag", "Eva", 2, 0), match("cilla", "Finn", 2, 0),
                match("Bo", "Eva", 2, 0), match("Dag", "Finn", 2, 0), match("anna", "cilla", 2, 1));
        List<Standing> standings = Tiebreakers.standings(List.of("anna", "Bo", "cilla", "Dag", "Eva", "Finn"), matches);
        assertEquals(List.of("1 anna", "2 Dag"), order(standings).subList(0, 2));
        assertEquals(.5, of("anna", standings).opponentsMatches(), 1e-6);
        assertEquals(1, of("Dag", standings).games(), 1e-6);
    }

    @Test
    void noShareIsLowerThanAThird() {
        List<Standing> standings = Tiebreakers.standings(List.of("anna", "Bo"), List.of(match("anna", "Bo", 2, 0)));
        assertEquals(List.of("1 anna", "2 Bo"), order(standings));
        assertEquals(.33, of("anna", standings).opponentsMatches());
        assertEquals(.33, of("Bo", standings).games());
        assertEquals(.33, of("anna", standings).opponentsGames());
    }

    @Test
    void thoseWhoAreTheSameShareThePlace() {
        List<Standing> standings = Tiebreakers.standings(List.of("Dag", "anna", "Bo", "cilla"), List.of(match("anna", "Bo", 2, 0), match("cilla", "Dag", 2, 0)));
        assertEquals(List.of("1 anna", "1 cilla", "3 Bo", "3 Dag"), order(standings));
        assertEquals(List.of("1 anna", "1 Bo"), order(Tiebreakers.standings(List.of("Bo", "anna"), List.of())));
        Match drawn = new Match("anna", "Bo", true, true, null, new Score(0, 0, 1));
        standings = Tiebreakers.standings(List.of("Bo", "anna"), List.of(drawn));
        assertEquals(List.of("1 anna", "1 Bo"), order(standings));
        assertEquals(1 / 3.0, standings.getFirst().games(), 1e-6);
    }

    @Test
    void theOrderOfTheMatchesDoesNotMatter() {
        List<Match> matches = new ArrayList<>(List.of(match("a", "b", 2, 1), match("c", "d", 2, 0), match("e", null, 2, 0), match("a", "c", 1, 2), match("b", "e", 2, 1), match("d", null, 2, 0),
                match("c", "e", 0, 2), match("a", "d", 2, 1), match("b", null, 2, 0)));
        List<Standing> first = Tiebreakers.standings(List.of("a", "b", "c", "d", "e"), matches);
        for (int turn = 0; turn < 9; turn++) {
            Collections.rotate(matches, 1);
            assertEquals(first, Tiebreakers.standings(List.of("e", "d", "c", "b", "a"), matches));
        }
    }
}
