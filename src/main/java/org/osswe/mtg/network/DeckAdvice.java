package org.osswe.mtg.network;

import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.PlayerStopPreferences;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.DecisionView;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** What somebody who knows a deck has told the robot that plays it. Everything it does not mention is left to the robot's rules of thumb. */
interface DeckAdvice {
    DeckAdvice NONE = new DeckAdvice() { };

    /**
     * What to do with an action when the robot has priority.
     *
     * @param usual what the robot would do without advice; empty not to do it now
     */
    default Optional<PlayerDecision> choose(RobotPlayer robot, LegalAction action, CardView card, Supplier<Optional<PlayerDecision>> usual) { return usual.get(); }

    /** Spells are tried from the highest number to the lowest. */
    default int castOrder(RobotPlayer robot, CardView card, int usual) { return usual; }

    /** The answer to a question about which cards to take; empty to leave it to the rules of thumb. */
    default Optional<List<UUID>> pick(RobotPlayer robot, DecisionView asked) { return Optional.empty(); }

    /** The action without the targets it must not choose; empty if it must not be done at all now. */
    default Optional<LegalAction> allowed(RobotPlayer robot, LegalAction action) { return Optional.of(action); }

    /** What is tried before everything else when the robot has priority. */
    default Stream<PlayerDecision> first(RobotPlayer robot, List<LegalAction> actions) { return Stream.empty(); }

    /** The last word on every answer to something else than priority. */
    default PlayerDecision corrected(RobotPlayer robot, DecisionView asked, PlayerDecision usual) { return usual; }

    /** All of the above in words, for the owner of the robot. A card is only in one of them. */
    default List<Concept> concepts() { return List.of(); }

    /** How its owner wants it to play. */
    default Habit.Way way(Habit habit) { return Habit.Way.USUAL; }

    /** Where the robot wants to be asked, besides where every player is. */
    default PlayerStopPreferences stops() { return PlayerStopPreferences.none(); }
}
