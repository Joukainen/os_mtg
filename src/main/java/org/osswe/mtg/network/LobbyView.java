package org.osswe.mtg.network;

import org.osswe.mtg.card.Ruleset;

import java.util.List;
import java.util.UUID;

/**
 * What one player sees outside the games. Decks and games of others are never included.
 *
 * @param hidden   whether you are missing from the lists of the others
 * @param players  the others who are online and want to be seen, ordered by name. The robots come last, and those that belong to somebody come before the numbered ones
 * @param incoming those who have challenged you, the oldest first
 * @param outgoing the player you have challenged; null if there is none
 * @param match    the game you have agreed to play, while the decks are chosen; otherwise null
 * @param drafts   the tables where a draft has not started
 * @param draft    the draft you sit at, which may be over; null if there is none
 * @param sleeve   the back you have chosen for your cards, one of {@code sleeves}; null if you have not chosen
 * @param sleeves  those you can choose among, also what you have unlocked with a code
 * @param draftInvitations the tables in {@code drafts} where somebody has asked you to sit down, the oldest first
 * @param invitedToDraft the names of those who are asked to your own table, and have not answered
 * @param developers the players who build the game, whether they are online or not. The owner of the server has named them, so the mark behind their names can be trusted
 * @param ratings  your own; the others only see your rank
 * @param search   the match you are looking for; null if you are not
 * @param looking  how many others are looking for a match
 * @param stake    what the match you are playing is worth for your rating; null if it does not count, or if you are not playing
 * @param result   what your last match did to your rating, until you play again; null if there is nothing
 * @param ownRobot the robot you can teach; null if you have none
 * @param counts   how much the server is used, only for those in {@code developers}; null for everybody else
 * @param gridWins how many drafts of open cards you have won against the robot that guards them
 * @param guest    whether you play without an account. Then the lobby shows nothing about the others, and you can only play against a robot
 * @param originalArt whether you can choose the pictures of the printed cards, see {@link OriginalArt}. When it becomes false, the page stops showing them at once
 * @param champions the first three of the last season, the best first, whether they are online or not. Null in the list for somebody who has deleted the account
 */
record LobbyView(Player you, boolean hidden, String sleeve, List<String> sleeves, List<OnlinePlayer> players, List<Challenge> incoming, Challenge outgoing, Match match,
                 List<OpenDraft> drafts, UUID draft, List<DraftInvitation> draftInvitations, List<String> invitedToDraft, List<String> developers, Ratings ratings, Search search, Looking looking, Stake stake, Result result, String ownRobot, Counts counts, GridWins gridWins, boolean guest, List<String> champions, boolean originalArt) {
    /** @param needed how many it takes to have beaten {@code robot} */
    record GridWins(int won, int needed, String robot) {}

    /** WITH_ROBOT: the player plays a robot, and can be challenged. DRAFTING_WITH_ROBOTS: the same, and the draft waits. */
    enum Status { FREE, PLAYING, WITH_ROBOT, DRAFTING, DRAFTING_WITH_ROBOTS }

    /** @param affiliation the clan or team the player has written; null if there is none. Nobody has checked it.
     *  @param avatar one of {@link Profiles#AVATARS} or {@link Profiles#OF_ROBOTS}, or null
     *  @param rank in ranked; null before there is one */
    record Player(String name, String affiliation, String avatar, Rating.Rank rank) {}

    /**
     * @param bestOf 1 or 3 games
     * @param format what it is played with
     */
    record Challenge(String name, String affiliation, String avatar, int bestOf, Ruleset ruleset, Terms.Format format) {}

    /** @param robot whether the server plays, and not a person */
    record OnlinePlayer(String name, String affiliation, String avatar, Rating.Rank rank, Status status, boolean robot) {}

    /**
     * @param players the first one opened the table and starts the draft
     * @param seats   how many can sit there
     * @param bestOf  1 or 3 games in each match
     * @param cube    the name of the cube if somebody has made it; otherwise null
     */
    record OpenDraft(UUID id, List<Player> players, int seats, boolean withPower, boolean strong, int bestOf, String cube, boolean open) {}

    /** @param from sits at the table, but has perhaps not opened it */
    record DraftInvitation(UUID draft, Player from) {}

    /**
     * @param bestOf 1 or 3 games
     * @param format what it is played with; never the decks of the same draft, which need no choice
     * @param ready  whether you have chosen a deck
     */
    record Match(Player opponent, int bestOf, Ruleset ruleset, Terms.Format format, boolean opponentConnected, boolean ready, boolean opponentReady) {}

    /** @param rank only in ranked, and null until {@code placement} is 0
     *  @param placement how many matches are left before the rating is no longer provisional */
    record YourRating(int rating, int wins, int losses, int draws, int placement, Rating.Rank rank) {}

    record Ratings(YourRating casual, YourRating ranked) {}

    record Search(Rating.Kind kind, int bestOf, Ruleset ruleset) {}

    record Looking(int casual, int ranked) {}

    /** Only numbers, and never who. Robots are not counted.
     *  @param online how many are online now, hidden or not
     *  @param games how many games are being played by somebody who is online
     *  @param accounts how many have an account */
    record Counts(int online, int games, int accounts) {}

    /** How much the rating moves by a win, a draw and a loss, negative when it goes down. */
    record Stake(Rating.Kind kind, int win, int draw, int loss) {}

    /** @param gameId the last game of the match
     *  @param change how much the rating went up, or down if it is negative
     *  @param rank as in {@link YourRating}
     *  @param newRank whether the rank is higher than before the match */
    record Result(UUID gameId, Rating.Kind kind, int rating, int change, Rating.Rank rank, boolean newRank) {}
}
