package org.osswe.mtg.network;

import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.engine.AutoTap;
import org.osswe.mtg.engine.LegalChoices.DamageDivision;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.engine.RulesSequencer;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.game.ManaPool;
import org.osswe.mtg.game.PlayerStopPreferences;
import org.osswe.mtg.game.StopMode;
import org.osswe.mtg.game.StackObjectKind;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Everything one player is allowed to see. It never contains cards in the opponent's hand or in a library.
 *
 * @param revision   increases with every accepted command; a view with a lower revision is outdated
 * @param you        the id of the player this view is for
 * @param priority   the player who has priority, if any
 * @param waitingFor the player who must act now; null when the game is finished or moves on by itself
 * @param winner     the winner of a finished game; null for a draw
 * @param players    you first, then the opponent
 * @param stack      bottom to top; the last object resolves first
 * @param decision   what you can do now; null while the game waits for the opponent or moves on by itself
 * @param blackjack  the latest flip of Chaos Orb or Falling Star of this turn; null if there was none
 * @param automation your own settings for automatic passing
 * @param subgame    how many games wait for this one because of Shahrazad; the table is another one whenever it changes
 * @param clock      how much time is left; null when the game is finished
 * @param ruleset    what the players agreed on; {@code SWEDISH} for drafted cards
 * @param match      the match this game belongs to; null for a single game
 * @param shuffleLock the hash of the secret that decides the shuffles of the whole match, see {@link FairShuffle}; null for a game that cannot be checked
 * @param dice       how it was decided who chooses who begins, while the opening hands are settled; null when no dice were thrown
 * @param receipt    the fingerprint of the record of this game; null until it is over, and for a game without a record
 */
public record GameView(UUID gameId, long revision, UUID you, Phase phase, int turn, UUID activePlayer, GameStep step,
                       UUID priority, UUID waitingFor, UUID winner, List<PlayerInfo> players, List<CardView> hand,
                       List<StackView> stack, List<AttackView> attacks, DecisionView decision,
                       BlackjackView blackjack, Automation automation, int subgame, ClockView clock, Ruleset ruleset, MatchView match, String shuffleLock, DiceView dice, MatchLog.Receipt receipt) {

    /**
     * Also the payload of {@code MATCH}.
     *
     * @param bestOf       always 3
     * @param game         the number of this game, from 1; a draw counts too
     * @param winner       the name of the player who won the match; null until it is over
     * @param sideboarding null while a game is played and when the match is over
     */
    public record MatchView(int bestOf, int game, int yourWins, int opponentsWins, String winner, SideboardingView sideboarding) {}

    /**
     * What you may change between two games. Your opponent's cards are never here.
     *
     * @param limited       whether the cards are drafted. The deck then needs 40 cards, and any number of basic lands can be added
     * @param ready         whether you have sent {@code SIDEBOARD}
     * @param youChoose     whether you choose who begins the next game, because you lost the last one
     * @param youBegin      what you have chosen, or true if you have not; null if it is not your choice
     * @param secondsLeft   how long until the game starts with the cards as they are, when the message was sent
     */
    public record SideboardingView(Map<String, Integer> main, Map<String, Integer> sideboard, boolean limited, boolean ready, boolean opponentReady,
                                   boolean youChoose, Boolean youBegin, long secondsLeft) {}

    /**
     * Also the payload of {@code CLOCK}. All numbers are seconds when the message was sent.
     *
     * @param yourTime          the time you have saved
     * @param opponentsTime     the time the opponent has saved
     * @param freeTime          what is left of the free time for this decision, before the player in {@code waitingFor} uses saved time;
     *                          null while the server moves on by itself
     * @param opponentConnected whether the opponent has a connection to the server
     * @param claimIn           when the player in {@code waitingFor} has no time left, so that the other one may send {@code CLAIM_WIN}; null while the server moves on by itself
     */
    public record ClockView(long yourTime, long opponentsTime, Long freeTime, boolean opponentConnected, Long claimIn) {}

    /**
     * @param fullControl true to be asked every time you have priority
     * @param stopMode    where you are asked otherwise; left out by older clients and in older saved games
     */
    public record Automation(PlayerStopPreferences stops, boolean fullControl, StopMode stopMode) {
        public Automation {
            if (stopMode == null) stopMode = StopMode.STANDARD;
            if (stops == null) throw new IllegalArgumentException("stops is required");
        }
    }

    public enum Phase { OPENING_HANDS, PLAYING, FINISHED }

    /**
     * @param affiliation the clan or team the player has written; null if there is none
     * @param avatar    the picture the player has chosen; null if there is none
     * @param sleeve    the back the player has chosen for their cards; null if they have not chosen
     * @param ownCards  the cards that look different when this player owns them, by name, and which painting they have
     * @param limitedMana the part of the mana that can only be spent on some spells
     * @param mulligans the number of mulligans taken so far; only counted during the opening hands
     * @param revealed  cards in hand that a card says must be revealed
     * @param topCard   the top card of the library while it must be revealed; otherwise null
     */
    public record PlayerInfo(UUID id, String name, String affiliation, String avatar, String sleeve, Map<String, String> ownCards, int life, int poison, ManaPool mana, List<RulesSequencer.LimitedMana> limitedMana,
                             int handSize, int librarySize,
                             int mulligans, List<CardView> battlefield, List<CardView> graveyard, List<CardView> exile,
                             List<CardView> revealed, CardView topCard) {}

    /** The colors, power, toughness, abilities and controller of a permanent include all current effects. */
    public record CardView(UUID id, UUID oracleId, String name, String manaCost, String typeLine, String rulesText,
                           Set<String> colors, String power, String toughness, Set<String> abilities, UUID ownerId,
                           UUID controllerId, boolean tapped, int damage, UUID attachedTo, boolean summoningSick,
                           Map<String, Integer> counters) {}

    /**
     * @param rolls  every throw in order, with the two dice of each player. Only the last one has a winner; the others were equal
     * @param winner the player who chooses who begins
     * @param beginner the player who begins; null until that is chosen
     */
    public record DiceView(List<Map<UUID, List<Integer>>> rolls, UUID winner, UUID beginner) {}

    /** @param card the spell, or the source of an ability; null if the source is hidden or gone */
    public record StackView(UUID id, StackObjectKind kind, UUID controllerId, CardView card, List<UUID> targets, int x) {}

    /**
     * @param gentleman whether both players play
     * @param hands     the playing cards by player, such as {@code 10♥}; a player who has not started is missing.
     *                  In gentleman blackjack, the cards of the other player are {@code ?} until they have finished drawing
     * @param totals    what each hand is worth; missing for a hand that is hidden
     * @param result    {@code PLAYING}, {@code HIT} or {@code MISS}
     * @param card      the name of the card that is flipped
     * @param aimIds    the permanents that are hit if the flip succeeds
     * @param lowestHit what the flipper needs to hit alone, and against an opponent too with several in {@code aimIds}
     * @param real      whether the flipper flips a real card instead, or has asked the opponent whether they may
     */
    public record BlackjackView(UUID flipperId, boolean gentleman, Map<UUID, List<String>> hands, Map<UUID, Integer> totals,
                                String result, String card, List<UUID> aimIds, int lowestHit, boolean real) {}

    /** @param band the other attackers in the same band */
    public record AttackView(UUID attackerId, boolean blocked, List<UUID> blockers, List<UUID> band) {}

    /**
     * @param kind      {@code PLAY_OR_DRAW}, {@code KEEP_OR_MULLIGAN}, {@code PUT_ON_BOTTOM}, {@code PRIORITY}, or the kind of a required choice
     * @param actions   for {@code PRIORITY}, everything you may do besides passing
     * @param options   the objects to choose from
     * @param cards     the cards in {@code options} that are not shown anywhere else, for example when a library is searched
     * @param minimum   how many options you must choose at least
     * @param maximum   how many options you may choose at most
     * @param blocks    for {@code DECLARE_BLOCKERS}, the attackers each creature may block
     * @param divisions for {@code ASSIGN_COMBAT_DAMAGE}, the damage to divide
     * @param labels    what an option means when it is not a card, for example a color
     * @param prompt    the rules text of the card that asks; null if it does not come from a card
     * @param required  for {@code DECLARE_ATTACKERS} creatures that must attack, and for {@code DECLARE_BLOCKERS} those that must block
     * @param blocksEach for {@code DECLARE_BLOCKERS}, how many attackers a creature may block, if it is more than one
     * @param attackers for {@code PRIORITY} in your own turn before the attack, the creatures that can attack if you pass now
     * @param triggersNext for {@code PRIORITY}, the opponent's cards that trigger at the beginning of the coming draw step or end step
     * @param allMana   for {@code PRIORITY}, what {@code ADD_ALL_MANA} would tap
     * @param undoMana  for {@code PRIORITY}, the permanents that {@code UNDO_MANA} can untap, because their mana has not been used
     * @param manaLoops for {@code PRIORITY}, the permanents that {@code REPEAT_FOR_MANA} can use to make as much mana as you like
     * @param repeating for {@code PRIORITY}, what the opponent repeats if you allow it; null otherwise
     */
    public record DecisionView(String kind, List<LegalAction> actions, List<UUID> options, List<CardView> cards, int minimum, int maximum,
                               Map<UUID, List<UUID>> blocks, List<DamageDivision> divisions, Map<UUID, String> labels,
                               String prompt, List<UUID> required, Map<UUID, Integer> blocksEach, List<UUID> attackers, List<UUID> triggersNext,
                               List<UUID> allMana, List<UUID> undoMana, List<UUID> manaLoops, RepeatView repeating) {
        DecisionView(String kind, List<LegalAction> actions, List<UUID> options, int minimum, int maximum) {
            this(kind, actions, options, List.of(), minimum, maximum, Map.of(), List.of(), Map.of(), null, List.of(), Map.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null);
        }
    }

    /**
     * @param cardId the permanent that makes the mana
     * @param rounds how many rounds are left, with the one that waits on the stack
     * @param gain   how much more mana each round gives
     * @param total  how much mana the player has after all of them
     */
    public record RepeatView(UUID cardId, int rounds, int gain, int total) {}

    /**
     * The payload of {@code CONFIRM_PAYMENT}.
     *
     * @param cost    what is paid, such as {@code {2}{R}}
     * @param taps    what the server suggests
     * @param sources everything that could be tapped instead, with the mana to choose from
     * @param reasons why the player is asked; empty if it is only because of full control
     * @param keep    the mana in the pool that would be left, one letter for each
     */
    public record PaymentView(String cost, List<AutoTap.Tap> taps, List<AutoTap.Source> sources, Set<AutoTap.Doubt> reasons, String keep) {}
}
