package org.osswe.mtg.network;

import org.osswe.mtg.card.Ruleset;

import java.util.List;
import java.util.UUID;

/**
 * What one player sees outside the games. Decks and games of others are never included.
 *
 * @param hidden   whether you are missing from the lists of the others
 * @param players  the others who are online and want to be seen, ordered by name
 * @param incoming those who have challenged you, the oldest first
 * @param outgoing the player you have challenged; null if there is none
 * @param match    the game you have agreed to play, while the decks are chosen; otherwise null
 * @param drafts   the tables where a draft has not started
 * @param draft    the draft you sit at, which may be over; null if there is none
 * @param developers the players who build the game, whether they are online or not. The owner of the server has named them, so the mark behind their names can be trusted
 */
record LobbyView(Player you, boolean hidden, List<OnlinePlayer> players, List<Challenge> incoming, Challenge outgoing, Match match,
                 List<OpenDraft> drafts, UUID draft, List<String> developers) {
    enum Status { FREE, PLAYING, DRAFTING }

    /** @param affiliation the clan or team the player has written; null if there is none. Nobody has checked it.
     *  @param avatar one of {@link Profiles#AVATARS}, or null */
    record Player(String name, String affiliation, String avatar) {}

    /** @param bestOf 1 or 3 games */
    record Challenge(String name, String affiliation, String avatar, int bestOf, Ruleset ruleset) {}

    /** @param robot whether the server plays, and not a person */
    record OnlinePlayer(String name, String affiliation, String avatar, Status status, boolean robot) {}

    /**
     * @param players the first one opened the table and starts the draft
     * @param seats   how many can sit there
     * @param bestOf  1 or 3 games in each match
     */
    record OpenDraft(UUID id, List<Player> players, int seats, boolean withPower, boolean strong, int bestOf) {}

    /**
     * @param bestOf 1 or 3 games
     * @param ready  whether you have chosen a deck
     */
    record Match(Player opponent, int bestOf, Ruleset ruleset, boolean opponentConnected, boolean ready, boolean opponentReady) {}
}
