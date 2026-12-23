package org.osswe.mtg.network;

import java.util.List;

/**
 * What one player sees outside the games. Decks and games of others are never included.
 *
 * @param hidden   whether you are missing from the lists of the others
 * @param players  the others who are online and want to be seen, ordered by name
 * @param incoming those who have challenged you, the oldest first
 * @param outgoing the player you have challenged; null if there is none
 * @param match    the game you have agreed to play, while the decks are chosen; otherwise null
 */
record LobbyView(Player you, boolean hidden, List<OnlinePlayer> players, List<Challenge> incoming, Challenge outgoing, Match match) {
    enum Status { FREE, PLAYING }

    /** @param affiliation the clan or team the player has written; null if there is none. Nobody has checked it. */
    record Player(String name, String affiliation) {}

    /** @param bestOf 1 or 3 games */
    record Challenge(String name, String affiliation, int bestOf) {}

    record OnlinePlayer(String name, String affiliation, Status status) {}

    /**
     * @param bestOf 1 or 3 games
     * @param ready  whether you have chosen a deck
     */
    record Match(Player opponent, int bestOf, boolean opponentConnected, boolean ready, boolean opponentReady) {}
}
