package org.osswe.mtg.network;

import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.PlayerStopPreferences;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.DecisionView;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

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

    /** Where the robot wants to be asked, besides where every player is. */
    default PlayerStopPreferences stops() { return PlayerStopPreferences.none(); }
}
