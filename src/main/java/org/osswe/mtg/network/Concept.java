package org.osswe.mtg.network;

import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.network.GameView.CardView;

import java.util.List;
import java.util.Set;

/**
 * One thing a robot knows about how its deck is played, told so that its owner can read it and turn it off. Then it plays these cards by its rules of thumb.
 *
 * @param id    never changes, since it is kept when the concept is turned off
 * @param title what it is about
 * @param text  what the robot does, in the same words as the code
 * @param cards which cards it is about, and {@link #LAND} for playing a land, and {@link #SEARCH} for what it takes when it can choose any card
 */
record Concept(String id, String title, List<String> text, Set<String> cards) {
    static final String LAND = "land", SEARCH = "search";

    boolean isAbout(LegalAction action, CardView card) { return cards.contains(action.kind() == ActionKind.PLAY_LAND ? LAND : card.name()); }
}
