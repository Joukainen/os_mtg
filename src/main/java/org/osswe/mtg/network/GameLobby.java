package org.osswe.mtg.network;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.engine.GameRuleViolation;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Brings two players together. Games are kept in memory only and are lost when the server stops. */
@Component
public class GameLobby {
    private record Invitation(UUID gameId, Deck deck) {}

    private final CardCatalog catalog = CardCatalog.load();
    private final Map<String, Invitation> invitations = new HashMap<>();
    /** Each player's latest game. A finished game stays visible until the player starts another. */
    private final Map<String, GameRoom> rooms = new HashMap<>();

    /** Opens a game that another player can join with the returned id. It replaces the player's earlier invitation. */
    synchronized UUID create(String player, Map<String, Integer> deck) {
        requireFree(player);
        Invitation invitation = new Invitation(UUID.randomUUID(), Deck.of(catalog, deck));
        invitations.put(player, invitation);
        return invitation.gameId();
    }

    synchronized GameRoom join(String player, UUID gameId, Map<String, Integer> deck) {
        requireFree(player);
        String host = invitations.entrySet().stream().filter(entry -> entry.getValue().gameId().equals(gameId))
                .map(Map.Entry::getKey).findFirst().orElseThrow(() -> new GameRuleViolation("There is no open game with this id"));
        if (host.equals(player)) throw new GameRuleViolation("You cannot join your own game");
        GameRoom room = new GameRoom(gameId, host, invitations.get(host).deck(), player, Deck.of(catalog, deck), new SecureRandom());
        invitations.remove(host);
        invitations.remove(player);
        rooms.put(host, room);
        rooms.put(player, room);
        return room;
    }

    synchronized Optional<GameRoom> roomOf(String player) { return Optional.ofNullable(rooms.get(player)); }

    /** The id of the game the player has opened and nobody has joined yet. */
    synchronized Optional<UUID> invitationOf(String player) {
        return Optional.ofNullable(invitations.get(player)).map(Invitation::gameId);
    }

    private void requireFree(String player) {
        GameRoom room = rooms.get(player);
        if (room != null && !room.isFinished()) throw new GameRuleViolation("You are already in a game");
    }
}
