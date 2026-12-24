package org.osswe.mtg.network;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.draft.Draft;
import org.osswe.mtg.draft.DraftTable;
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
import java.util.stream.IntStream;

/** Brings players together, for a game or a draft. Games go on after a restart of the server, but open invitations and challenges are lost. */
@Component
public class GameLobby {
    private static final Logger LOG = LoggerFactory.getLogger(GameLobby.class);

    private record Invitation(UUID gameId, DeckList deck, Terms terms) {}

    /**
     * What has to be sent to the players.
     *
     * @param number increases every time, since two threads may send their news in the wrong order
     * @param drafts for those who sit at a table where something has changed
     */
    record News(long number, Map<String, LobbyView> views, Map<String, DraftView> drafts) {}

    private final CardCatalog catalog;
    private final Map<String, Invitation> invitations = new HashMap<>();
    /** Each player's latest game. A finished game stays visible until the player starts another. */
    private final Map<String, GameRoom> rooms = new HashMap<>();
    private final Set<String> online = new HashSet<>();
    /** They are online too, but they are not counted as players. */
    private final Set<String> robots = new HashSet<>();
    private List<String> developers = List.of();
    private final GameStore store;
    private final Profiles profiles;
    /** The profiles that have been used since the server started. */
    private final Map<String, Profile> known = new HashMap<>();
    private final Challenges challenges;
    private final Drafts drafts;
    private static final Profile ROBOT = new Profile(null, "brassjaw", false);

    private record ToldDraft(UUID id, long revision) {}
    /** The change in their draft that each player was told last. */
    private final Map<String, ToldDraft> toldDraft = new HashMap<>();
    /** What each player who is online was told last. */
    private final Map<String, LobbyView> told = new HashMap<>();
    private long newsNumber;
    /** For {@link #activity}. */
    private final Set<String> seen = new HashSet<>();
    private int gamesStarted;
    private final InstantSource time;
    private final GameClock.Limits limits;

    @Autowired
    GameLobby(GameStore store, Profiles profiles, @Value("${os-swe.clock.away}") Duration away, @Value("${os-swe.clock.free}") Duration free,
              @Value("${os-swe.clock.turn}") Duration turn,
              @Value("${os-swe.clock.start}") Duration start, @Value("${os-swe.clock.reward}") Duration reward, @Value("${os-swe.clock.most}") Duration most,
              @Value("${os-swe.draft.packs}") int packs, @Value("${os-swe.draft.pack-size}") int packSize,
              @Value("${os-swe.draft.pick}") Duration pick, @Value("${os-swe.draft.per-card}") Duration perCard, TrainingGames training,
              @Value("${os-swe.developers}") List<String> developers) {
        this(CardCatalog.load(), store, profiles, InstantSource.system(), new GameClock.Limits(away, free, turn, start, reward, most),
                new Draft.Settings(packs, packSize, pick, perCard), training);
        developers(developers);
    }

    GameLobby(CardCatalog catalog, GameStore store, Profiles profiles, InstantSource time, GameClock.Limits limits) {
        this(catalog, store, profiles, time, limits, Draft.Settings.STANDARD);
    }

    GameLobby(CardCatalog catalog, GameStore store, Profiles profiles, InstantSource time, GameClock.Limits limits, Draft.Settings draft) {
        this(catalog, store, profiles, time, limits, draft, TrainingGames.NONE);
    }

    GameLobby(CardCatalog catalog, GameStore store, Profiles profiles, InstantSource time, GameClock.Limits limits, Draft.Settings draft, TrainingGames training) {
        this.catalog = catalog;
        this.store = store;
        this.profiles = profiles;
        this.time = time;
        this.limits = limits;
        challenges = new Challenges(time);
        drafts = new Drafts(catalog, draft, store, time, training);
        List<GameRoom> loaded = new java.util.ArrayList<>();
        List<byte[]> savedDrafts = new java.util.ArrayList<>();
        store.load().forEach((gameId, json) -> {
            try {
                if (Drafts.isDraft(json)) {
                    savedDrafts.add(json);
                    return;
                }
                SavedGame saved = SavedGame.fromJson(json);
                BestOfThree match = saved.match() == null ? null : new BestOfThree(catalog, time, saved.match());
                loaded.add(new GameRoom(saved, match, new SecureRandom(), new GameClock(limits, time), store));
            } catch (RuntimeException unreadable) {
                // It is kept, since the version of the server that wrote it can still read it.
                LOG.error("Saved game {} cannot be continued", gameId, unreadable);
            }
        });
        // If the server stopped just as the next game of a match began, the one before it is there too.
        loaded.stream().sorted(Comparator.comparing(room -> !room.isFinished())).forEach(room -> {
            roomOf(room.players().iterator().next()).ifPresent(former -> store.delete(former.gameId()));
            enter(room);
        });
        // The games must be known first, because the drafts wait for them.
        for (byte[] json : savedDrafts) {
            try {
                drafts.restore(json, match -> roomOf(match.one()).filter(room -> room.players().contains(match.two())).isPresent());
            } catch (RuntimeException unreadable) {
                LOG.error("A saved draft cannot be continued", unreadable);
            }
        }
    }

    private void enter(GameRoom room) {
        for (String player : room.players()) {
            room.connected(player, () -> isOnline(player), (other, clock) -> { });
            room.profile(player, profile(player));
            rooms.put(player, room);
            invitations.remove(player);
            challenges.forget(player);
        }
    }

    /** Remembers whether the player has a connection now, and returns the game that should know about it. */
    synchronized Optional<GameRoom> connectionChanged(String player, BooleanSupplier connected) {
        if (connected.getAsBoolean()) {
            online.add(player);
            if (isPerson(player)) seen.add(player);
        } else {
            online.remove(player);
            told.remove(player);
            toldDraft.remove(player);
            // A pair who choose decks may come back, for example after reloading the page.
            challenges.forget(player);
        }
        drafts.connectionChanged(player, online.contains(player));
        return roomOf(player);
    }

    /** Opens a game that another player can join with the returned id. It replaces the player's earlier invitation. */
    synchronized UUID create(String player, Map<String, Integer> deck, Map<String, Integer> sideboard, Terms terms) {
        requireFree(player);
        Invitation invitation = new Invitation(UUID.randomUUID(), DeckList.of(catalog, terms.ruleset(), deck, sideboard), terms);
        invitations.put(player, invitation);
        return invitation.gameId();
    }

    /** @param ruleset what the player expects. The game is not joined if it is played by other rules. */
    synchronized GameRoom join(String player, UUID gameId, Map<String, Integer> deck, Map<String, Integer> sideboard, Ruleset ruleset) {
        requireFree(player);
        String host = invitations.entrySet().stream().filter(entry -> entry.getValue().gameId().equals(gameId))
                .map(Map.Entry::getKey).findFirst().orElseThrow(() -> new GameRuleViolation("There is no open game with this id"));
        if (host.equals(player)) throw new GameRuleViolation("You cannot join your own game");
        Invitation invitation = invitations.get(host);
        Ruleset agreed = invitation.terms().ruleset();
        if (agreed != ruleset) throw new GameRuleViolation("This game is played by the " + agreed.title() + " rules. Choose them to join it");
        return start(gameId, invitation.terms().bestOf(), host, invitation.deck(), player, DeckList.of(catalog, agreed, deck, sideboard));
    }

    private GameRoom start(UUID gameId, int bestOf, String one, DeckList deckOne, String two, DeckList deckTwo) {
        SecureRandom random = new SecureRandom();
        GameClock clock = new GameClock(limits, time);
        drafts.leaveOld(one);
        drafts.leaveOld(two);
        GameRoom room = bestOf == 1 ? new GameRoom(gameId, one, deckOne, two, deckTwo, catalog, random, clock, store)
                : new GameRoom(gameId, new BestOfThree(catalog, time, random, one, deckOne, two, deckTwo), null, random, clock, store);
        if (room.players().stream().anyMatch(this::isPerson)) gamesStarted++;
        enter(room);
        return room;
    }

    synchronized void openDraft(String player, DraftTable.Options options) {
        requireFree(player);
        drafts.open(player, options);
        stopLooking(player);
    }

    synchronized void joinDraft(String player, UUID draft) {
        requireFree(player);
        drafts.join(player, draft);
        stopLooking(player);
    }

    /** A player at a draft cannot be drawn into another game. */
    private void stopLooking(String player) {
        invitations.remove(player);
        challenges.forget(player);
    }

    synchronized void leaveDraft(String player) { drafts.leave(player); }

    /** A robot at a draft table is only there, so it needs a name that no other robot has now. */
    synchronized void startDraft(String player) {
        drafts.table(player).start(player, IntStream.iterate(1, number -> number + 1).mapToObj(number -> Robots.NAME + number)
                .filter(name -> !robots.contains(name) && !drafts.hasRobot(name) && !isPlaying(name)).limit(Draft.MOST_SEATS).toList());
    }

    /** The robots from the draft tables that have a match now. */
    synchronized List<String> robotsAtDrafts() { return rooms.keySet().stream().filter(name -> isRobot(name) && !robots.contains(name) && isPlaying(name)).toList(); }

    /** No account can have a name like this, see {@link Robots}. */
    static boolean isRobot(String name) { return name.startsWith(Robots.NAME); }

    private boolean isOnline(String player) { return online.contains(player) || isRobot(player); }

    synchronized void pick(String player, String card) { drafts.table(player).pick(player, card); }

    synchronized void buildDeck(String player, Map<String, Integer> deck, boolean ready) { drafts.table(player).build(player, deck, ready); }

    synchronized void allowLearning(String player, boolean allowed) { drafts.table(player).allowLearning(player, allowed); }

    synchronized void readyForDraftMatch(String player) { drafts.table(player).ready(player); }

    /** Goes on with the drafts and the matches, and returns the games that start now. */
    synchronized List<GameRoom> startNextGames() {
        List<GameRoom> started = new java.util.ArrayList<>(nextGamesOfMatches());
        for (DraftTable table : drafts.all()) {
            table.timePasses(drafts::isAbsent);
            for (DraftTable.Match match : table.currentRound()) {
                if (!match.started() || match.over()) continue;
                GameRoom room = rooms.get(match.one());
                if (room.isOver()) table.ended(match, room.winner().orElse(null));
            }
            for (DraftTable.Match match : table.matchesToStart()) {
                started.add(start(UUID.randomUUID(), table.options().bestOf(), match.one(), table.deck(match.one()), match.two(), table.deck(match.two())));
                table.started(match);
            }
        }
        drafts.removeOld();
        drafts.save();
        // Nobody waits for robots that play each other at a table that is gone.
        List<GameRoom> left = rooms.values().stream().distinct().filter(room -> room.players().stream().allMatch(name -> isRobot(name) && !drafts.hasRobot(name))).toList();
        for (GameRoom room : left) {
            store.delete(room.gameId());
            rooms.values().removeIf(room::equals);
        }
        return started;
    }

    /** Starts the next game of every match where both players are done with their sideboards, or have no more time for it. */
    private List<GameRoom> nextGamesOfMatches() {
        List<GameRoom> last = rooms.values().stream().distinct().filter(room -> room.readyForNextGame().isPresent()).toList();
        return last.stream().map(room -> {
            BestOfThree match = room.readyForNextGame().orElseThrow();
            match.startNextGame();
            GameRoom next = new GameRoom(UUID.randomUUID(), match, room.gameId(), new SecureRandom(), new GameClock(limits, time), store);
            if (next.players().stream().anyMatch(this::isPerson)) gamesStarted++;
            enter(next);
            return next;
        }).toList();
    }

    /** How much the server is used now, and what is new since the last time it was asked. */
    synchronized Usage.Activity activity() {
        Usage.Activity now = new Usage.Activity(Set.copyOf(seen), (int) online.stream().filter(this::isPerson).count(),
                (int) rooms.values().stream().distinct().filter(room -> !room.isFinished() && room.players().stream().anyMatch(player -> online.contains(player) && isPerson(player))).count(),
                (int) drafts.all().stream().filter(table -> table.phase() != DraftTable.Phase.OPEN && table.phase() != DraftTable.Phase.OVER
                        && table.players().stream().anyMatch(online::contains)).count(), gamesStarted);
        seen.clear();
        online.stream().filter(this::isPerson).forEach(seen::add);
        gamesStarted = 0;
        return now;
    }

    private boolean isPerson(String player) { return !isRobot(player); }

    /** Call it before the robot is online. */
    synchronized void addRobot(String name) {
        robots.add(name);
        roomOf(name).ifPresent(room -> room.profile(name, profile(name)));
    }

    /** The one who has waited longest for an answer to a challenge. */
    synchronized Optional<String> challengerOf(String player) {
        challenges.removeOld();
        return challenges.incoming(player).stream().findFirst();
    }

    /** What the player has agreed to play without having chosen a deck yet. */
    synchronized Optional<Terms> deckWanted(String player) {
        return challenges.matchOf(player).filter(match -> !match.decks().containsKey(player)).map(Challenges.Match::terms);
    }

    synchronized Optional<GameRoom> roomOf(String player) { return Optional.ofNullable(rooms.get(player)); }

    /** The id of the game the player has opened and nobody has joined yet. */
    synchronized Optional<UUID> invitationOf(String player) {
        return Optional.ofNullable(invitations.get(player)).map(Invitation::gameId);
    }

    synchronized void challenge(String player, String opponent, Terms terms) {
        requireFree(player);
        if (player.equals(opponent)) throw new GameRuleViolation("You cannot challenge yourself");
        // The same answer in every case, so that nobody can find out whether a hidden player is online.
        boolean visible = online.contains(opponent) && (!profile(opponent).hidden() || challenges.incoming(player).contains(opponent));
        if (!visible || isBusy(opponent)) throw new GameRuleViolation("This player is not free to play now");
        challenges.challenge(player, opponent, terms);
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
    synchronized Optional<GameRoom> chooseDeck(String player, Map<String, Integer> deck, Map<String, Integer> sideboard) {
        challenges.removeOld();
        Ruleset ruleset = challenges.matchOf(player).map(match -> match.terms().ruleset()).orElse(Ruleset.SWEDISH);
        return challenges.choose(player, DeckList.of(catalog, ruleset, deck, sideboard)).map(match -> start(UUID.randomUUID(), match.terms().bestOf(),
                match.one(), match.decks().get(match.one()), match.two(), match.decks().get(match.two())));
    }

    synchronized void leaveMatch(String player) { challenges.leave(player); }

    synchronized boolean isChoosingDeck(String player) { return challenges.matchOf(player).isPresent(); }

    /** @param avatar null to keep the one the player has */
    synchronized void changeProfile(String player, String affiliation, String avatar, boolean hidden) {
        Profile profile = new Profile(affiliation, avatar == null ? profile(player).avatar() : avatar, hidden);
        profiles.save(player, profile);
        known.put(player, profile);
        roomOf(player).ifPresent(room -> room.profile(player, profile));
    }

    synchronized void changeAvatar(String player, String avatar) { changeProfile(player, profile(player).affiliation(), avatar, profile(player).hidden()); }

    /** Everything that is different for somebody since the last time. */
    synchronized News news() {
        challenges.removeOld();
        Map<String, LobbyView> changed = new HashMap<>();
        Map<String, DraftView> changedDrafts = new HashMap<>();
        for (String player : online) {
            LobbyView view = viewOf(player);
            if (!view.equals(told.put(player, view))) changed.put(player, view);
            drafts.tableOf(player).ifPresent(table -> {
                ToldDraft now = new ToldDraft(table.id(), table.revision());
                if (!now.equals(toldDraft.put(player, now))) changedDrafts.put(player, draftView(table, player));
            });
        }
        return new News(++newsNumber, changed, changedDrafts);
    }

    /** What the player sees now, whether it has changed or not. */
    synchronized News newsFor(String player) {
        return new News(++newsNumber, Map.of(player, viewOf(player)), drafts.tableOf(player).map(table -> Map.of(player, draftView(table, player))).orElse(Map.of()));
    }

    /**
     * Forgets a player who deletes the account, unless somebody waits for them in a game or a draft.
     *
     * @param delete deletes what is stored; nothing can start with the player before it is done
     */
    synchronized void forget(String player, Runnable delete) {
        requireFree(player);
        // Leaving can keep what the robots may learn, so it comes before everything is deleted.
        drafts.leaveOld(player);
        delete.run();
        stopLooking(player);
        rooms.remove(player);
        online.remove(player);
        told.remove(player);
        toldDraft.remove(player);
        known.remove(player);
    }

    private DraftView draftView(DraftTable table, String player) { return DraftView.of(table, player, this::shown, this::isOnline); }

    private LobbyView viewOf(String player) {
        List<OnlinePlayer> others = online.stream().filter(other -> !other.equals(player) && !profile(other).hidden())
                .sorted(Comparator.comparing((String name) -> robots.contains(name)).thenComparing(name -> name, String.CASE_INSENSITIVE_ORDER))
                .map(other -> new OnlinePlayer(other, profile(other).affiliation(), profile(other).avatar(), drafts.isBusy(other) ? Status.DRAFTING : isBusy(other) ? Status.PLAYING : Status.FREE, robots.contains(other))).toList();
        LobbyView.Match match = challenges.matchOf(player).map(agreed -> {
            String opponent = agreed.opponentOf(player);
            return new LobbyView.Match(shown(opponent), agreed.terms().bestOf(), agreed.terms().ruleset(), online.contains(opponent), agreed.decks().containsKey(player), agreed.decks().containsKey(opponent));
        }).orElse(null);
        return new LobbyView(shown(player), profile(player).hidden(), others, challenges.incoming(player).stream().map(from -> challenge(from, from, player)).toList(),
                challenges.outgoing(player).map(to -> challenge(to, player, to)).orElse(null), match,
                drafts.openTables().stream().map(table -> new LobbyView.OpenDraft(table.id(), table.players().stream().map(this::shown).toList(),
                        table.options().seats(), table.options().withPower(), table.options().strong(), table.options().bestOf())).toList(),
                drafts.tableOf(player).map(DraftTable::id).orElse(null), developers);
    }

    private LobbyView.Challenge challenge(String shown, String from, String to) {
        Terms terms = challenges.terms(from, to);
        return new LobbyView.Challenge(shown, profile(shown).affiliation(), profile(shown).avatar(), terms.bestOf(), terms.ruleset());
    }

    /** Call it before anybody is online. */
    void developers(List<String> names) { developers = List.copyOf(names); }

    private Player shown(String player) { return new Player(player, profile(player).affiliation(), profile(player).avatar()); }

    private Profile profile(String player) { return isRobot(player) ? ROBOT : known.computeIfAbsent(player, profiles::of); }

    private boolean isPlaying(String player) {
        GameRoom room = rooms.get(player);
        return room != null && !room.isOver();
    }

    private boolean isBusy(String player) { return isPlaying(player) || challenges.matchOf(player).isPresent() || drafts.isBusy(player); }

    private void requireFree(String player) {
        if (isPlaying(player)) throw new GameRuleViolation(rooms.get(player).isFinished() ? "Your match is not over yet" : "You are already in a game");
        if (drafts.isBusy(player)) throw new GameRuleViolation("You are in a draft. Leave it first");
        challenges.removeOld();
        challenges.matchOf(player).ifPresent(match -> {
            throw new GameRuleViolation("You have agreed to play against " + match.opponentOf(player) + ". Choose a deck, or cancel first");
        });
    }
}
