package org.osswe.mtg.network;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.engine.GameRuleViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Brings two players together. Games go on after a restart of the server, but open invitations are lost. */
@Component
public class GameLobby {
    private static final Logger LOG = LoggerFactory.getLogger(GameLobby.class);

    private record Invitation(UUID gameId, Deck deck) {}

    private final CardCatalog catalog;
    private final Map<String, Invitation> invitations = new HashMap<>();
    /** Each player's latest game. A finished game stays visible until the player starts another. */
    private final Map<String, GameRoom> rooms = new HashMap<>();
    private final Set<String> online = new HashSet<>();
    private final GameStore store;
    private final InstantSource time;
    private final GameClock.Limits limits;

    @Autowired
    GameLobby(GameStore store, @Value("${os-swe.clock.away}") Duration away, @Value("${os-swe.clock.decision}") Duration decision,
              @Value("${os-swe.clock.total}") Duration total) {
        this(CardCatalog.load(), store, InstantSource.system(), new GameClock.Limits(away, decision, total));
    }

    GameLobby(CardCatalog catalog, GameStore store, InstantSource time, GameClock.Limits limits) {
        this.catalog = catalog;
        this.store = store;
        this.time = time;
        this.limits = limits;
        store.load().forEach((gameId, json) -> {
            try {
                enter(new GameRoom(SavedGame.fromJson(json), new SecureRandom(), new GameClock(limits, time), store));
            } catch (RuntimeException unreadable) {
                // It is kept, since the version of the server that wrote it can still read it.
                LOG.error("Saved game {} cannot be continued", gameId, unreadable);
            }
        });
    }

    private void enter(GameRoom room) {
        for (String player : room.players()) {
            room.connected(player, () -> online.contains(player), (other, clock) -> { });
            rooms.put(player, room);
        }
    }

    /** Remembers whether the player has a connection now, and returns the game that should know about it. */
    synchronized Optional<GameRoom> connectionChanged(String player, BooleanSupplier connected) {
        if (connected.getAsBoolean()) online.add(player);
        else online.remove(player);
        return roomOf(player);
    }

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
        GameRoom room = new GameRoom(gameId, host, invitations.get(host).deck(), player, Deck.of(catalog, deck), new SecureRandom(),
                new GameClock(limits, time), store);
        invitations.remove(host);
        invitations.remove(player);
        enter(room);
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
