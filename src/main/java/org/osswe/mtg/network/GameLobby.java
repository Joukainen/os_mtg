package org.osswe.mtg.network;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.engine.GameRuleViolation;
import org.osswe.mtg.network.LobbyView.OnlinePlayer;
import org.osswe.mtg.network.LobbyView.Player;
import org.osswe.mtg.network.LobbyView.Status;
import org.osswe.mtg.network.Profiles.Profile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Brings two players together. Games go on after a restart of the server, but open invitations and challenges are lost. */
@Component
public class GameLobby {
    private static final Logger LOG = LoggerFactory.getLogger(GameLobby.class);

    private record Invitation(UUID gameId, Deck deck) {}

    /**
     * What has to be sent to the players.
     *
     * @param number increases every time, since two threads may send their news in the wrong order
     */
    record News(long number, Map<String, LobbyView> views) {}

    private final CardCatalog catalog;
    private final Map<String, Invitation> invitations = new HashMap<>();
    /** Each player's latest game. A finished game stays visible until the player starts another. */
    private final Map<String, GameRoom> rooms = new HashMap<>();
    private final Set<String> online = new HashSet<>();
    private final GameStore store;
    private final Profiles profiles;
    /** The profiles that have been used since the server started. */
    private final Map<String, Profile> known = new HashMap<>();
    private final Challenges challenges;
    /** What each player who is online was told last. */
    private final Map<String, LobbyView> told = new HashMap<>();
    private long newsNumber;
    private final InstantSource time;
    private final GameClock.Limits limits;

    @Autowired
    GameLobby(GameStore store, Profiles profiles, @Value("${os-swe.clock.away}") Duration away, @Value("${os-swe.clock.free}") Duration free,
              @Value("${os-swe.clock.turn}") Duration turn,
              @Value("${os-swe.clock.start}") Duration start, @Value("${os-swe.clock.reward}") Duration reward, @Value("${os-swe.clock.most}") Duration most) {
        this(CardCatalog.load(), store, profiles, InstantSource.system(), new GameClock.Limits(away, free, turn, start, reward, most));
    }

    GameLobby(CardCatalog catalog, GameStore store, Profiles profiles, InstantSource time, GameClock.Limits limits) {
        this.catalog = catalog;
        this.store = store;
        this.profiles = profiles;
        this.time = time;
        this.limits = limits;
        challenges = new Challenges(time);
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
            room.affiliation(player, profile(player).affiliation());
            rooms.put(player, room);
            invitations.remove(player);
            challenges.forget(player);
        }
    }

    /** Remembers whether the player has a connection now, and returns the game that should know about it. */
    synchronized Optional<GameRoom> connectionChanged(String player, BooleanSupplier connected) {
        if (connected.getAsBoolean()) {
            online.add(player);
        } else {
            online.remove(player);
            told.remove(player);
            // A pair who choose decks may come back, for example after reloading the page.
            challenges.forget(player);
        }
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
        return start(gameId, host, invitations.get(host).deck(), player, Deck.of(catalog, deck));
    }

    private GameRoom start(UUID gameId, String one, Deck deckOne, String two, Deck deckTwo) {
        GameRoom room = new GameRoom(gameId, one, deckOne, two, deckTwo, new SecureRandom(), new GameClock(limits, time), store);
        enter(room);
        return room;
    }

    synchronized Optional<GameRoom> roomOf(String player) { return Optional.ofNullable(rooms.get(player)); }

    /** The id of the game the player has opened and nobody has joined yet. */
    synchronized Optional<UUID> invitationOf(String player) {
        return Optional.ofNullable(invitations.get(player)).map(Invitation::gameId);
    }

    synchronized void challenge(String player, String opponent) {
        requireFree(player);
        if (player.equals(opponent)) throw new GameRuleViolation("You cannot challenge yourself");
        // The same answer in every case, so that nobody can find out whether a hidden player is online.
        boolean visible = online.contains(opponent) && (!profile(opponent).hidden() || challenges.incoming(player).contains(opponent));
        if (!visible || isBusy(opponent)) throw new GameRuleViolation("This player is not free to play now");
        challenges.challenge(player, opponent);
        withdrawInvitations(player);
    }

    synchronized void withdrawChallenge(String player) { challenges.withdraw(player); }

    synchronized void accept(String player, String challenger) {
        requireFree(player);
        challenges.accept(challenger, player);
        withdrawInvitations(player);
    }

    synchronized void decline(String player, String challenger) { challenges.decline(challenger, player); }

    /** A pair who have agreed must not be joined by somebody with a game code. */
    private void withdrawInvitations(String player) {
        challenges.matchOf(player).ifPresent(match -> {
            invitations.remove(match.one());
            invitations.remove(match.two());
        });
    }

    /** Chooses a deck for the game the player has agreed to. Returns the game when both have chosen. */
    synchronized Optional<GameRoom> chooseDeck(String player, Map<String, Integer> deck) {
        return challenges.choose(player, Deck.of(catalog, deck)).map(match -> start(UUID.randomUUID(),
                match.one(), match.decks().get(match.one()), match.two(), match.decks().get(match.two())));
    }

    synchronized void leaveMatch(String player) { challenges.leave(player); }

    synchronized boolean isChoosingDeck(String player) { return challenges.matchOf(player).isPresent(); }

    synchronized void changeProfile(String player, Profile profile) {
        profiles.save(player, profile);
        known.put(player, profile);
        roomOf(player).ifPresent(room -> room.affiliation(player, profile.affiliation()));
    }

    /** Everything that is different for somebody since the last time. */
    synchronized News news() {
        challenges.removeOld();
        Map<String, LobbyView> changed = new HashMap<>();
        for (String player : online) {
            LobbyView view = viewOf(player);
            if (!view.equals(told.put(player, view))) changed.put(player, view);
        }
        return new News(++newsNumber, changed);
    }

    /** What the player sees now, whether it has changed or not. */
    synchronized News newsFor(String player) { return new News(++newsNumber, Map.of(player, viewOf(player))); }

    private LobbyView viewOf(String player) {
        List<OnlinePlayer> others = online.stream().filter(other -> !other.equals(player) && !profile(other).hidden())
                .sorted(Comparator.comparing((String name) -> name, String.CASE_INSENSITIVE_ORDER))
                .map(other -> new OnlinePlayer(other, profile(other).affiliation(), isBusy(other) ? Status.PLAYING : Status.FREE)).toList();
        LobbyView.Match match = challenges.matchOf(player).map(agreed -> {
            String opponent = agreed.opponentOf(player);
            return new LobbyView.Match(shown(opponent), online.contains(opponent), agreed.decks().containsKey(player), agreed.decks().containsKey(opponent));
        }).orElse(null);
        return new LobbyView(shown(player), profile(player).hidden(), others, challenges.incoming(player).stream().map(this::shown).toList(),
                challenges.outgoing(player).map(this::shown).orElse(null), match);
    }

    private Player shown(String player) { return new Player(player, profile(player).affiliation()); }

    private Profile profile(String player) { return known.computeIfAbsent(player, profiles::of); }

    private boolean isPlaying(String player) {
        GameRoom room = rooms.get(player);
        return room != null && !room.isFinished();
    }

    private boolean isBusy(String player) { return isPlaying(player) || challenges.matchOf(player).isPresent(); }

    private void requireFree(String player) {
        if (isPlaying(player)) throw new GameRuleViolation("You are already in a game");
        challenges.removeOld();
        challenges.matchOf(player).ifPresent(match -> {
            throw new GameRuleViolation("You have agreed to play against " + match.opponentOf(player) + ". Choose a deck, or cancel first");
        });
    }
}
