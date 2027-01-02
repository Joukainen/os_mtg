package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.account.Guest;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.CardAccess;
import org.osswe.mtg.deck.DeckLibrary;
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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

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
    /** Players whose clients can add a number to the shuffle, see {@link FairShuffle}. */
    private final Set<String> addsNumbers = new HashSet<>();
    /** They are online too, but they are not counted as players. */
    private final Set<String> robots = new HashSet<>();
    /** By the key of the owner. */
    private final Map<String, String> ownRobots = new HashMap<>();
    private List<String> developers = List.of();
    /** Which rules each player can play by. */
    private CardAccess access;
    /** The cards with a painting that belongs to one player. */
    private OwnCards ownCards = OwnCards.NONE;
    /** The code of each sleeve that is locked. A sleeve without a code cannot be unlocked. */
    private Map<String, String> sleeveCodes = Map.of();
    /** When each player wrote a code that did not work, so that nobody can try them all. */
    private final Map<String, List<Instant>> wrongCodes = new HashMap<>();
    private static final int MOST_WRONG_CODES = 5;
    private static final Duration WRONG_CODES_LAST = Duration.ofMinutes(10);
    private final Map<String, List<String>> knownSleeves = new HashMap<>();
    /** How many have an account. */
    private java.util.function.IntSupplier accounts = () -> 0;
    private final GameStore store;
    private final Profiles profiles;
    /** The profiles that have been used since the server started. */
    private final Map<String, Profile> known = new HashMap<>();
    private final Challenges challenges;
    private final DraftInvitations draftInvitations;
    private final Matchmaker matchmaker;
    private final Ratings ratings;
    /** The ratings that have been used since the server started. */
    private final Map<String, Map<Rating.Kind, Rating>> knownRatings = new HashMap<>();
    /** The keys of the players who have The Nine Moxen. */
    private Set<String> best;
    /** What the last match did to the rating of each player, until they play again. */
    private final Map<String, LobbyView.Result> results = new HashMap<>();
    private final Drafts drafts;
    private GridWins gridWins = GridWins.inMemory();
    /** How many each player has, for those who have been asked about since the server started. */
    private final Map<String, Integer> knownGridWins = new HashMap<>();
    private static final Profile ROBOT = new Profile(null, "brassjaw", false), GRID_ROBOT = new Profile(null, Profiles.GRID_KEEPER, false);

    private record ToldDraft(UUID id, long revision, boolean waits) {}
    /** The change in their draft that each player was told last. */
    private final Map<String, ToldDraft> toldDraft = new HashMap<>();
    /** What each player who is online was told last. */
    private final Map<String, LobbyView> told = new HashMap<>();
    private long newsNumber;
    /** For {@link #activity}. */
    private final Set<String> seen = new HashSet<>();
    private int gamesStarted;
    /** When each guest was seen without a connection for the first time. */
    private final Map<String, Instant> guestsLeft = new HashMap<>();
    private int mostGuests = 10;
    static final String NO_ROOM_FOR_GUEST = "All the tables for guests are taken right now. Try again in a few minutes, or create an account";
    /** A guest who has been gone this long after the game does not come back. */
    static final Duration GUEST_STAYS = Duration.ofMinutes(10);
    /** What a guest plays when they have not chosen anything else, and what they meet. */
    static final String GUEST_DECK = "UWb Midrange";
    private final InstantSource time;
    private final GameClock.Limits limits;
    /** Null to keep no records of the games. */
    private MatchLogs logs;
    /** Null when nobody counts the matches of a season. */
    private Seasons seasons;
    /** Null when there are no leagues. */
    private Leagues leagues;
    /** Null when nobody can choose it. */
    private OriginalArt originalArt;

    @Autowired
    GameLobby(GameStore store, Profiles profiles, Ratings ratings, @Value("${os-swe.clock.away}") Duration away, @Value("${os-swe.clock.free}") Duration free,
              @Value("${os-swe.clock.turn}") Duration turn,
              @Value("${os-swe.clock.start}") Duration start, @Value("${os-swe.clock.reward}") Duration reward, @Value("${os-swe.clock.most}") Duration most,
              @Value("${os-swe.draft.packs}") int packs, @Value("${os-swe.draft.pack-size}") int packSize,
              @Value("${os-swe.draft.pick}") Duration pick, @Value("${os-swe.draft.per-card}") Duration perCard, TrainingGames training,
              @Value("${os-swe.developers}") List<String> developers, @Value("${os-swe.sleeve-codes}") List<String> sleeveCodes, MatchLogs logs, GridWins gridWins, CardAccess access,
              OwnCards ownCards, @Value("${os-swe.guests}") int guests, Seasons seasons, Leagues leagues, OriginalArt originalArt) {
        this(access.all(), store, profiles, InstantSource.system(), new GameClock.Limits(away, free, turn, start, reward, most),
                new Draft.Settings(packs, packSize, pick, perCard), training, ratings);
        developers(developers);
        sleeveCodes(sleeveCodes);
        keepRecords(logs);
        this.gridWins = gridWins;
        access(access);
        ownCards(ownCards);
        guests(guests);
        seasons(seasons);
        leagues(leagues);
        this.originalArt = originalArt;
    }

    GameLobby(CardCatalog catalog, GameStore store, Profiles profiles, InstantSource time, GameClock.Limits limits) {
        this(catalog, store, profiles, time, limits, Draft.Settings.STANDARD);
    }

    GameLobby(CardCatalog catalog, GameStore store, Profiles profiles, InstantSource time, GameClock.Limits limits, Draft.Settings draft) {
        this(catalog, store, profiles, time, limits, draft, TrainingGames.NONE);
    }

    GameLobby(CardCatalog catalog, GameStore store, Profiles profiles, InstantSource time, GameClock.Limits limits, Draft.Settings draft, TrainingGames training) {
        this(catalog, store, profiles, time, limits, draft, training, Ratings.inMemory());
    }

    GameLobby(CardCatalog catalog, GameStore store, Profiles profiles, InstantSource time, GameClock.Limits limits, Draft.Settings draft, TrainingGames training, Ratings ratings) {
        this.catalog = catalog;
        access = CardAccess.forAll(catalog);
        this.store = store;
        this.profiles = profiles;
        this.time = time;
        this.limits = limits;
        this.ratings = ratings;
        best = Set.copyOf(ratings.best());
        challenges = new Challenges(time);
        draftInvitations = new DraftInvitations(time);
        matchmaker = new Matchmaker(time);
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
            // The result of the match before this one must not be lost, even if nobody has looked at it yet.
            roomOf(player).ifPresent(this::count);
            results.remove(player);
            room.connected(player, () -> isOnline(player), (other, clock) -> { });
            room.profile(player, profile(player), ownCards.of(player));
            rooms.put(player, room);
            if (isPerson(player) && room.players().stream().anyMatch(GameLobby::isRobot)) stopAsking(player);
            else stopLooking(player);
        }
        record(room);
    }

    /** Remembers whether the player has a connection now, and returns the game that should know about it. */
    synchronized Optional<GameRoom> connectionChanged(String player, BooleanSupplier connected) {
        if (connected.getAsBoolean()) {
            online.add(player);
            guestsLeft.remove(player);
            if (hasAccount(player)) seen.add(player);
        } else {
            online.remove(player);
            addsNumbers.remove(player);
            told.remove(player);
            toldDraft.remove(player);
            // A pair who choose decks may come back, for example after reloading the page.
            challenges.forget(player);
            matchmaker.stop(player);
        }
        drafts.connectionChanged(player, online.contains(player));
        return roomOf(player);
    }

    /** Opens a game that another player can join with the returned id. It replaces the player's earlier invitation. */
    synchronized UUID create(String player, Map<String, Integer> deck, Map<String, Integer> sideboard, Terms terms) {
        requireFree(player);
        Invitation invitation = new Invitation(UUID.randomUUID(), DeckList.of(cardsOf(player), terms.ruleset(), deck, sideboard), terms);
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
        DeckList.requireOpen(cardsOf(player), agreed);
        if (agreed != ruleset) throw new GameRuleViolation("This game is played by the " + agreed.title() + " rules. Choose them to join it");
        return start(gameId, Rating.Kind.CASUAL, invitation.terms().bestOf(), host, invitation.deck(), player, DeckList.of(cardsOf(player), agreed, deck, sideboard));
    }

    /** @param kind which rating it counts for, or null. A match with a robot never counts. */
    private GameRoom start(UUID gameId, Rating.Kind kind, int bestOf, String one, DeckList deckOne, String two, DeckList deckTwo) {
        drafts.leaveOld(one);
        drafts.leaveOld(two);
        league(league -> league.begins(one, two, false));
        return begin(gameId, kind, bestOf, one, deckOne, two, deckTwo);
    }

    /** Starts a match between two who stay at the draft table if they sit at one. */
    private GameRoom begin(UUID gameId, Rating.Kind kind, int bestOf, String one, DeckList deckOne, String two, DeckList deckTwo) {
        SecureRandom random = new SecureRandom();
        GameClock clock = new GameClock(limits, time);
        FairShuffle shuffle = new FairShuffle(random, List.of(one, two));
        GameRoom room = bestOf == 1 ? new GameRoom(gameId, one, deckOne, two, deckTwo, catalog, shuffle, random, clock, store)
                : new GameRoom(gameId, new BestOfThree(catalog, time, random, one, deckOne, two, deckTwo), null, shuffle, random, clock, store);
        if (room.players().stream().allMatch(this::isPerson)) room.countsFor(kind);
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
        matchmaker.stop(player);
    }

    /** A player who meets a robot can still be challenged by a person. */
    private void stopAsking(String player) {
        invitations.remove(player);
        challenges.forgetFrom(player);
        matchmaker.stop(player);
    }

    synchronized void leaveDraft(String player) { drafts.leave(player); }

    /** Asks somebody to sit down at the table where the player sits. */
    synchronized void inviteToDraft(String player, String other) {
        DraftTable table = drafts.table(player);
        if (table.phase() != DraftTable.Phase.OPEN) throw new GameRuleViolation("This draft has already started");
        if (table.players().size() == table.options().seats()) throw new GameRuleViolation("This table is full");
        if (table.players().contains(other)) throw new GameRuleViolation(other + " sits at this table already");
        if (isRobot(other)) throw new GameRuleViolation("The robots take the empty seats when the draft starts");
        // The same answer in every case, so that nobody can find out whether a hidden player is online.
        if (!online.contains(other) || Guest.isGuest(other) || profile(other).hidden() || isBusy(other)) throw new GameRuleViolation("This player is not free to draft now");
        draftInvitations.invite(player, other, table.id());
    }

    synchronized void declineDraft(String player, UUID draft) { draftInvitations.decline(player, draft); }

    /** An invitation is open while there is a seat, and the one who sent it is at the table. */
    private boolean isOpen(DraftInvitations.Invitation invitation) {
        return drafts.openTables().stream().filter(table -> table.id().equals(invitation.draft())).anyMatch(table ->
                table.players().size() < table.options().seats() && table.players().contains(invitation.from()) && !table.players().contains(invitation.to()));
    }

    /** A robot at a draft table is only there, so it needs a name that no other robot has now. */
    synchronized void startDraft(String player) { startDraft(player, false); }

    /** @param own whether the player wants to meet their own robot in a draft of open cards. In the other drafts it always sits down */
    synchronized void startDraft(String player, boolean own) {
        boolean grid = drafts.table(player).options().grid();
        drafts.start(player, robot -> (own || !grid) && robots.contains(robot) && !isBusy(robot), IntStream.iterate(1, number -> number + 1)
                .mapToObj(number -> !grid ? Robots.NAME + number : number == 1 ? Robots.GRID : Robots.GRID + " " + number)
                .filter(name -> !robots.contains(name) && !drafts.hasRobot(name) && !isPlaying(name)).limit(Draft.MOST_SEATS).toList());
    }

    /** The robots from the draft tables that have a match now. The robot of a player is one of them during the whole draft. */
    synchronized List<String> robotsAtDrafts() {
        return java.util.stream.Stream.concat(robots.stream().filter(drafts::isBusy), rooms.keySet().stream().filter(name -> isRobot(name) && !robots.contains(name) && isPlaying(name))).toList();
    }

    /** No account can have a name like this, see {@link Robots}. */
    static boolean isRobot(String name) { return name.startsWith(Robots.NAME); }

    private boolean isOnline(String player) { return online.contains(player) || isRobot(player); }

    synchronized void pick(String player, String card) { drafts.table(player).pick(player, card); }

    synchronized void takeLine(String player, int grid, int line) { drafts.table(player).takeLine(player, grid, line); }

    synchronized void buildDeck(String player, Map<String, Integer> deck, boolean ready) { drafts.table(player).build(player, deck, ready); }

    synchronized void allowLearning(String player, boolean allowed) { drafts.table(player).allowLearning(player, allowed); }

    synchronized void readyForDraftMatch(String player) { drafts.table(player).ready(player); }

    /** The client of the player can add a number to the shuffle, so it is asked before each game. */
    synchronized void addsNumbers(String player) { if (online.contains(player)) addsNumbers.add(player); }

    /** The players of the room who are asked for a number. */
    synchronized Set<String> addingNumbers(GameRoom room) {
        return room.players().stream().filter(player -> online.contains(player) && addsNumbers.contains(player)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    synchronized List<GameRoom> notDealt() { return rooms.values().stream().distinct().filter(room -> !room.isDealt()).toList(); }

    Instant now() { return time.instant(); }

    /** Goes on with the drafts and the matches, and returns the games that start now. */
    synchronized List<GameRoom> startNextGames() {
        List.copyOf(rooms.values()).forEach(this::count);
        List<GameRoom> started = new java.util.ArrayList<>(nextGamesOfMatches());
        for (Matchmaker.Pair pair : matchmaker.pairs()) {
            Matchmaker.Search one = pair.one(), two = pair.two();
            started.add(start(UUID.randomUUID(), one.kind(), one.terms().bestOf(), one.player(), one.deck(), two.player(), two.deck()));
        }
        for (DraftTable table : drafts.all()) {
            boolean waits = drafts.waits(table, table.players().stream().anyMatch(player -> drafts.isAmongRobots(player) && playsOutsideDraft(player)));
            if (!waits) table.timePasses(drafts::isAbsent);
            for (DraftTable.Match match : table.currentRound()) {
                if (!match.started() || match.over()) continue;
                GameRoom room = rooms.get(match.one());
                if (!room.isOver()) continue;
                table.ended(match, room.winner().orElse(null), new DraftTable.Score(room.gamesWonBy(match.one()), room.gamesWonBy(match.two()), room.gamesDrawn()));
                if (table.options().grid()) room.winner().filter(winner -> isPerson(winner) && match.opponentOf(winner).startsWith(Robots.GRID)).ifPresent(winner -> beatRobot(winner, table.id()));
            }
            if (waits) continue;
            for (DraftTable.Match match : table.matchesToStart()) {
                started.add(start(UUID.randomUUID(), null, table.options().bestOf(), match.one(), table.deck(match.one()), match.two(), table.deck(match.two())));
                table.started(match);
            }
        }
        drafts.all().stream().filter(table -> table.phase() == DraftTable.Phase.OVER && table.players().stream().anyMatch(this::isPlaying)).forEach(drafts::goesOn);
        drafts.removeOld();
        drafts.save();
        forgetGuests();
        // Nobody waits for robots that play each other at a table that is gone.
        List<GameRoom> left = rooms.values().stream().distinct().filter(room -> room.players().stream().allMatch(name -> isRobot(name) && !drafts.hasRobot(name))).toList();
        for (GameRoom room : left) {
            store.delete(room.gameId());
            rooms.values().removeIf(room::equals);
        }
        return started;
    }

    /** The game goes on even if it cannot be saved. */
    private void beatRobot(String player, UUID draft) {
        try {
            gridWins.add(player, draft, time.instant());
            knownGridWins.remove(player);
        } catch (RuntimeException failed) {
            LOG.error("A win against a robot was not saved", failed);
        }
    }

    /** Starts the next game of every match where both players are done with their sideboards, or have no more time for it. */
    private List<GameRoom> nextGamesOfMatches() {
        List<GameRoom> last = rooms.values().stream().distinct().filter(room -> room.readyForNextGame().isPresent()).toList();
        return last.stream().map(room -> {
            BestOfThree match = room.readyForNextGame().orElseThrow();
            match.startNextGame();
            // The match can have begun before the players could check the shuffles.
            FairShuffle shuffle = room.shuffle() != null ? room.shuffle() : new FairShuffle(new SecureRandom(), List.copyOf(match.players()));
            GameRoom next = new GameRoom(UUID.randomUUID(), match, room.gameId(), shuffle, new SecureRandom(), new GameClock(limits, time), store);
            next.countsFor(room.counts());
            if (next.players().stream().anyMatch(this::isPerson)) gamesStarted++;
            enter(next);
            return next;
        }).toList();
    }

    /** How much the server is used now, and what is new since the last time it was asked. */
    synchronized Usage.Activity activity() {
        Usage.Activity now = new Usage.Activity(Set.copyOf(seen), peopleOnline(), gamesPlayed(),
                (int) drafts.all().stream().filter(table -> table.phase() != DraftTable.Phase.OPEN && table.phase() != DraftTable.Phase.OVER
                        && table.players().stream().anyMatch(online::contains)).count(), gamesStarted);
        seen.clear();
        online.stream().filter(GameLobby::hasAccount).forEach(seen::add);
        gamesStarted = 0;
        return now;
    }

    private int peopleOnline() { return (int) online.stream().filter(GameLobby::hasAccount).count(); }

    private int gamesPlayed() {
        return (int) rooms.values().stream().distinct().filter(room -> !room.isFinished() && room.players().stream().anyMatch(player -> online.contains(player) && isPerson(player))).count();
    }

    private boolean isPerson(String player) { return !isRobot(player); }

    private static boolean hasAccount(String player) { return !isRobot(player) && !Guest.isGuest(player); }

    /** @param most how many guests can play at the same time; 0 for none */
    void guests(int most) { mostGuests = most; }

    synchronized boolean hasRoomForGuest() { return rooms.keySet().stream().filter(Guest::isGuest).filter(this::isPlaying).count() < mostGuests; }

    /**
     * Starts one game by the Swedish rules between a guest and a robot that is only there for this game.
     *
     * @param wanted the id of the deck the guest wants to play, or null
     * @param decks  those anybody can play
     */
    synchronized GameRoom tryRobot(String guest, UUID wanted, List<DeckLibrary.SharedDeck> decks) {
        if (!Guest.isGuest(guest)) throw new GameRuleViolation("Challenge a robot from the start page");
        requireFree(guest);
        if (!hasRoomForGuest()) throw new GameRuleViolation(NO_ROOM_FOR_GUEST);
        List<DeckLibrary.SharedDeck> fitting = new ArrayList<>(decks.stream().filter(deck -> deck.rulesets().contains(Ruleset.SWEDISH)).toList());
        if (fitting.isEmpty()) throw new GameRuleViolation("There are no decks here");
        DeckLibrary.SharedDeck own = wanted == null ? fitting.stream().filter(deck -> deck.name().equals(GUEST_DECK)).findFirst().orElse(fitting.getFirst())
                : fitting.stream().filter(deck -> deck.id().equals(wanted)).findFirst().orElseThrow(() -> new GameRuleViolation("There is no such deck"));
        // The same deck on both sides is less fun.
        if (fitting.size() > 1) fitting.remove(own);
        DeckLibrary.SharedDeck other = fitting.get(new SecureRandom().nextInt(fitting.size()));
        String robot = IntStream.iterate(1, number -> number + 1).mapToObj(number -> Robots.NAME + number)
                .filter(name -> !robots.contains(name) && !drafts.hasRobot(name) && !isPlaying(name)).findFirst().orElseThrow();
        return begin(UUID.randomUUID(), null, 1, guest, DeckList.of(catalog, Ruleset.SWEDISH, own.main(), own.sideboard()), robot, DeckList.of(catalog, Ruleset.SWEDISH, other.main(), other.sideboard()));
    }

    /** Nothing about a guest is kept after the game. */
    private void forgetGuests() {
        for (String guest : rooms.keySet().stream().filter(Guest::isGuest).toList()) {
            if (online.contains(guest) || guestsLeft.computeIfAbsent(guest, any -> time.instant()).plus(GUEST_STAYS).isAfter(time.instant()) || isPlaying(guest)) continue;
            GameRoom room = rooms.get(guest);
            store.delete(room.gameId());
            rooms.values().removeIf(room::equals);
        }
        guestsLeft.keySet().retainAll(rooms.keySet());
    }

    /** Call it before the robot is online. */
    synchronized void addRobot(String name) {
        robots.add(name);
        roomOf(name).ifPresent(room -> room.profile(name, profile(name), ownCards.of(name)));
    }

    /** @param avatar       the picture of the robot, which its owner can use too; null if it has none of its own
     *  @param draftsByPlan whether it follows the plan of its owner in a draft now */
    synchronized void addOwner(String robot, String owner, String avatar, BooleanSupplier draftsByPlan) {
        ownRobots.put(AccountService.key(owner), robot);
        if (avatar != null) known.put(robot, new Profile(null, avatar, false));
        drafts.addOwner(robot, owner, draftsByPlan);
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
        boolean visible = online.contains(opponent) && !Guest.isGuest(opponent) && (!profile(opponent).hidden() || challenges.incoming(player).contains(opponent));
        if (!visible || isBusy(opponent) && !playsOnlyRobot(opponent) && !draftsAmongRobots(opponent)) throw new GameRuleViolation("This player is not free to play now");
        if (terms.format() == Terms.Format.LIMITED && isRobot(opponent)) throw new GameRuleViolation("A robot has no limited decks of its own. Draft with it, and play again when the draft is over");
        DeckList.requireOpen(cardsOf(player), terms.ruleset());
        if (!cardsOf(opponent).rulesets().contains(terms.ruleset())) throw new GameRuleViolation(opponent + " cannot play by the " + terms.ruleset().title() + " rules here yet");
        challenges.challenge(player, opponent, terms);
        withdrawInvitations(player);
    }

    /** Asks for a match in the league. The terms are the same for everybody, and the decks are those they have signed up with. It starts at once if the opponent has asked too. */
    synchronized Optional<GameRoom> challengeInLeague(String player, String opponent) {
        requireLeagueMatch(player, opponent);
        challenge(player, opponent, new Terms(3, Ruleset.SWEDISH, Terms.Format.LEAGUE));
        return withLeagueDecks(player);
    }

    /** Starts the match of a pair who have agreed to play in the league. */
    private Optional<GameRoom> withLeagueDecks(String player) {
        Challenges.Match match = challenges.matchOf(player).filter(agreed -> agreed.terms().format() == Terms.Format.LEAGUE).orElse(null);
        if (match == null) return Optional.empty();
        challenges.leave(player);
        GameRoom room = start(UUID.randomUUID(), Rating.Kind.RANKED, match.terms().bestOf(), match.one(), leagues.deck(match.one(), match.two()), match.two(), leagues.deck(match.two(), match.one()));
        league(league -> league.begins(match.one(), match.two(), true));
        return Optional.of(room);
    }

    private void requireLeagueMatch(String player, String opponent) {
        if (leagues == null || !leagues.canPlay(player, opponent, time.instant())) throw new GameRuleViolation("You have no match to play against " + opponent + " in the league now");
        leagues.deck(player, opponent);
        leagues.deck(opponent, player);
    }

    /**
     * Asks somebody from a draft that is over for another match with the same decks. The match starts when both have asked, or the other accepts.
     * A robot is always ready.
     */
    synchronized Optional<GameRoom> playDraftAgain(String player, String opponent) {
        requireFree(player);
        DraftTable table = drafts.finishedBy(player, opponent).filter(any -> !player.equals(opponent))
                .orElseThrow(() -> new GameRuleViolation(opponent + " has left the table. Keep your deck, and you can challenge them from the start page"));
        if (isPlaying(opponent) || challenges.matchOf(opponent).isPresent()) throw new GameRuleViolation("This player is not free to play now");
        Terms terms = new Terms(table.options().bestOf(), Ruleset.SWEDISH, Terms.Format.SAME_DRAFT);
        if (isRobot(opponent)) return Optional.of(again(table, terms, player, opponent));
        if (!online.contains(opponent)) throw new GameRuleViolation("This player is not free to play now");
        challenges.challenge(player, opponent, terms);
        withdrawInvitations(player);
        return withDraftedDecks(player);
    }

    /** Starts the match of a pair who have agreed to play again with the decks from their draft. */
    private Optional<GameRoom> withDraftedDecks(String player) {
        Challenges.Match match = challenges.matchOf(player).filter(agreed -> agreed.terms().format() == Terms.Format.SAME_DRAFT).orElse(null);
        if (match == null) return Optional.empty();
        challenges.leave(player);
        return Optional.of(again(drafts.finishedBy(match.one(), match.two()).orElseThrow(), match.terms(), match.one(), match.two()));
    }

    private GameRoom again(DraftTable table, Terms terms, String one, String two) {
        drafts.goesOn(table);
        return begin(UUID.randomUUID(), null, terms.bestOf(), one, table.deck(one), two, table.deck(two));
    }

    /** @param draft the id of the draft */
    record Drafted(UUID draft, DeckList deck) {}

    /** The deck the player has made at the table where they sit. */
    synchronized Drafted drafted(String player) {
        DraftTable table = drafts.table(player);
        if (table.phase() != DraftTable.Phase.PLAYING && table.phase() != DraftTable.Phase.OVER) throw new GameRuleViolation("Your deck is not finished yet");
        return new Drafted(table.id(), table.deck(player));
    }

    synchronized void withdrawChallenge(String player) { challenges.withdraw(player); }

    /**
     * Returns the game if it starts at once, because the decks are known. A game the player has against a robot stops, and nobody has lost it.
     * A draft with robots waits until the player is back.
     */
    synchronized Optional<GameRoom> accept(String player, String challenger) {
        challenges.removeOld();
        boolean leavesRobot = playsOnlyRobot(player);
        if (!leavesRobot && !draftsAmongRobots(player)) requireFree(player);
        if (challenges.incoming(player).contains(challenger) && challenges.terms(challenger, player).format() == Terms.Format.SAME_DRAFT && drafts.finishedBy(player, challenger).isEmpty()) {
            challenges.decline(challenger, player);
            throw new GameRuleViolation("You no longer sit at the same draft table. Challenge each other from the start page instead");
        }
        if (challenges.incoming(player).contains(challenger) && challenges.terms(challenger, player).format() == Terms.Format.LEAGUE) {
            try {
                requireLeagueMatch(player, challenger);
            } catch (GameRuleViolation late) {
                challenges.decline(challenger, player);
                throw late;
            }
        }
        challenges.accept(challenger, player);
        if (leavesRobot) {
            GameRoom room = rooms.get(player);
            room.stop(player);
            rooms.values().removeIf(room::equals);
        }
        withdrawInvitations(player);
        return withDraftedDecks(player).or(() -> withLeagueDecks(player));
    }

    synchronized void decline(String player, String challenger) { challenges.decline(challenger, player); }

    /** A pair who have agreed must not be joined by somebody with a game code. */
    private void withdrawInvitations(String player) {
        challenges.matchOf(player).ifPresent(match -> {
            for (String agreed : List.of(match.one(), match.two())) {
                invitations.remove(agreed);
                matchmaker.stop(agreed);
            }
        });
    }

    /** Chooses a deck for the game the player has agreed to. Returns the game when both have chosen. */
    synchronized Optional<GameRoom> chooseDeck(String player, Map<String, Integer> deck, Map<String, Integer> sideboard) {
        challenges.removeOld();
        if (isLimited(player)) throw new GameRuleViolation("This match is played with decks from drafts. Choose one of your limited decks");
        Ruleset ruleset = challenges.matchOf(player).map(match -> match.terms().ruleset()).orElse(Ruleset.SWEDISH);
        return choose(player, DeckList.of(cardsOf(player), ruleset, deck, sideboard));
    }

    private boolean isLimited(String player) { return challenges.matchOf(player).filter(match -> match.terms().format() == Terms.Format.LIMITED).isPresent(); }

    /**
     * The same with a deck from a draft.
     *
     * @param kept a deck that the player has kept
     * @param main the cards to play now, of those that are in {@code kept}, and basic lands
     */
    synchronized Optional<GameRoom> chooseLimitedDeck(String player, DeckList kept, Map<String, Integer> main) {
        challenges.removeOld();
        if (challenges.matchOf(player).isPresent() && !isLimited(player)) throw new GameRuleViolation("A deck from a draft can only meet other decks from drafts");
        return choose(player, kept.changed(catalog, main, null));
    }

    private Optional<GameRoom> choose(String player, DeckList deck) {
        // What a deck from a draft can do depends on the packs, so those matches do not count for the rating.
        return challenges.choose(player, deck).map(match -> start(UUID.randomUUID(), match.terms().format() == Terms.Format.LIMITED ? null : Rating.Kind.CASUAL, match.terms().bestOf(),
                match.one(), match.decks().get(match.one()), match.two(), match.decks().get(match.two())));
    }

    /** Looks for somebody to play with. The game starts by itself, see {@link #startNextGames}. */
    synchronized void findMatch(String player, Map<String, Integer> deck, Map<String, Integer> sideboard, Rating.Kind kind, Terms terms) {
        requireFree(player);
        // The game would start without a player who has just lost the connection.
        if (!online.contains(player)) throw new GameRuleViolation("You are not connected");
        matchmaker.look(player, DeckList.of(cardsOf(player), terms.ruleset(), deck, sideboard), kind, terms, rating(player, kind).rating());
    }

    synchronized void stopSearch(String player) { matchmaker.stop(player); }

    /** Changes the ratings when a match is over, once. */
    private void count(GameRoom room) {
        Rating.Kind kind = room.counts();
        if (kind == null || !room.isOver()) return;
        room.countsFor(null);
        List<String> players = List.copyOf(room.players());
        String one = players.getFirst(), two = players.getLast(), winner = room.winner().orElse(null);
        if (kind == Rating.Kind.RANKED) league(league -> league.played(one, two, winner, room.gamesWonBy(one), room.gamesWonBy(two), room.gamesDrawn(), time.instant()));
        Rating oneBefore = rating(one, kind), twoBefore = rating(two, kind);
        Rating.Rank rankOne = rank(one), rankTwo = rank(two);
        double score = winner == null ? 0.5 : winner.equals(one) ? 1 : 0;
        Rating oneAfter = oneBefore.after(score, twoBefore), twoAfter = twoBefore.after(1 - score, oneBefore);
        // A season that is over must not be decided by this match.
        if (kind == Rating.Kind.RANKED) season(season -> season.endIfOver(time.instant()));
        try {
            ratings.save(kind, one, oneAfter, two, twoAfter);
        } catch (RuntimeException failure) {
            LOG.error("The result of match {} could not be saved", room.gameId(), failure);
            return;
        }
        knownRatings.get(one).put(kind, oneAfter);
        knownRatings.get(two).put(kind, twoAfter);
        if (kind == Rating.Kind.RANKED) {
            best = Set.copyOf(ratings.best());
            season(season -> season.played(one, two, winner, time.instant()));
        }
        results.put(one, result(room, kind, one, oneBefore, oneAfter, rankOne));
        results.put(two, result(room, kind, two, twoBefore, twoAfter, rankTwo));
    }

    /** A fault here must never stop a match from ending. */
    private void season(java.util.function.Consumer<Seasons> does) {
        if (seasons == null) return;
        try {
            does.accept(seasons);
        } catch (RuntimeException failure) {
            LOG.error("The season could not be counted", failure);
        }
    }

    /** The same for the league. */
    private void league(java.util.function.Consumer<Leagues> does) {
        if (leagues == null) return;
        try {
            does.accept(leagues);
        } catch (RuntimeException failure) {
            LOG.error("The league could not be written down", failure);
        }
    }

    private LobbyView.Result result(GameRoom room, Rating.Kind kind, String player, Rating before, Rating after, Rating.Rank rankBefore) {
        Rating.Rank rank = kind == Rating.Kind.RANKED ? rank(player) : null;
        return new LobbyView.Result(room.gameId(), kind, after.rating(), after.rating() - before.rating(), rank,
                rank != null && (rankBefore == null || rank.compareTo(rankBefore) > 0));
    }

    private Rating rating(String player, Rating.Kind kind) {
        return knownRatings.computeIfAbsent(player, any -> new HashMap<>()).computeIfAbsent(kind, any -> ratings.of(player, kind));
    }

    /** In ranked. Null for a robot, and for a player who has not played enough. */
    private Rating.Rank rank(String player) {
        return !hasAccount(player) ? null : rating(player, Rating.Kind.RANKED).rank(best.contains(AccountService.key(player)));
    }

    private LobbyView.YourRating yourRating(String player, Rating.Kind kind) {
        Rating rating = rating(player, kind);
        return new LobbyView.YourRating(rating.rating(), rating.wins(), rating.losses(), rating.draws(), Math.max(0, Rating.PLACEMENT - rating.matches()),
                kind == Rating.Kind.RANKED ? rank(player) : null);
    }

    /** What the match they are playing is worth, or null. */
    private LobbyView.Stake stake(String player) {
        GameRoom room = rooms.get(player);
        Rating.Kind kind = room == null ? null : room.counts();
        if (kind == null) return null;
        Rating own = rating(player, kind), opponent = rating(room.players().stream().filter(other -> !other.equals(player)).findFirst().orElseThrow(), kind);
        return new LobbyView.Stake(kind, own.change(1, opponent), own.change(0.5, opponent), own.change(0, opponent));
    }

    synchronized void leaveMatch(String player) { challenges.leave(player); }

    synchronized boolean isChoosingDeck(String player) { return challenges.matchOf(player).isPresent(); }

    /** @param avatar null to keep the one the player has
     *  @param sleeve the same */
    synchronized void changeProfile(String player, String affiliation, String avatar, String sleeve, boolean hidden) {
        String robot = ownRobots.get(AccountService.key(player));
        if (avatar != null && !Profiles.AVATARS.contains(avatar) && (robot == null || !avatar.equals(profile(robot).avatar()))) throw new IllegalArgumentException("There is no such avatar");
        if (sleeve != null && !sleeves(player).contains(sleeve)) throw new IllegalArgumentException("There are no such sleeves");
        Profile profile = new Profile(affiliation, avatar == null ? profile(player).avatar() : avatar, sleeve == null ? profile(player).sleeve() : sleeve, hidden);
        profiles.save(player, profile);
        known.put(player, profile);
        roomOf(player).ifPresent(room -> room.profile(player, profile, ownCards.of(player)));
    }

    /** Those that the player can choose among. */
    private List<String> sleeves(String player) {
        return knownSleeves.computeIfAbsent(player, any -> Stream.concat(Profiles.SLEEVES.stream(), profiles.unlocked(player).stream()).toList());
    }

    /** The first who writes the code of a locked sleeve gets it, and nobody else after that. The cards of the player get it at once. */
    synchronized void unlockSleeve(String player, String code) {
        List<Instant> wrong = wrongCodes.computeIfAbsent(player, any -> new ArrayList<>());
        wrong.removeIf(when -> !when.plus(WRONG_CODES_LAST).isAfter(time.instant()));
        if (wrong.size() >= MOST_WRONG_CODES) throw new GameRuleViolation("You have tried too many codes. Wait ten minutes, and try again");
        String sleeve = sleeveCodes.entrySet().stream().filter(entry -> isSameCode(entry.getValue(), code)).map(Map.Entry::getKey).findFirst().orElse(null);
        if (sleeve == null) {
            wrong.add(time.instant());
            throw new GameRuleViolation("That code does not work");
        }
        if (!profiles.unlock(player, sleeve)) throw new GameRuleViolation("Somebody has used that code already");
        wrongCodes.remove(player);
        knownSleeves.remove(player);
        changeProfile(player, profile(player).affiliation(), null, sleeve, profile(player).hidden());
    }

    /** Capital and small letters are the same. It takes as long whether much or little of the code is right. */
    private static boolean isSameCode(String right, String written) {
        return MessageDigest.isEqual(right.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8), written.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }

    void ownCards(OwnCards ownCards) { this.ownCards = ownCards; }

    /** @param codes each as sleeve=code */
    void sleeveCodes(List<String> codes) {
        sleeveCodes = codes.stream().map(code -> code.strip().split("=", 2)).filter(pair -> pair.length == 2 && !pair[1].isBlank() && Profiles.LOCKED_SLEEVES.contains(pair[0]))
                .collect(Collectors.toUnmodifiableMap(pair -> pair[0], pair -> pair[1]));
    }

    synchronized void changeAvatar(String player, String avatar) { changeProfile(player, profile(player).affiliation(), avatar, null, profile(player).hidden()); }

    /** Everything that is different for somebody since the last time. */
    synchronized News news() {
        challenges.removeOld();
        draftInvitations.keepOnly(this::isOpen);
        Map<String, LobbyView> changed = new HashMap<>();
        Map<String, DraftView> changedDrafts = new HashMap<>();
        for (String player : online) {
            LobbyView view = viewOf(player);
            if (!view.equals(told.put(player, view))) changed.put(player, view);
            drafts.tableOf(player).ifPresent(table -> {
                ToldDraft now = new ToldDraft(table.id(), table.revision(), drafts.isWaiting(table));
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
        roomOf(player).ifPresent(this::count);
        // Leaving can keep what the robots may learn, so it comes before everything is deleted.
        drafts.leaveOld(player);
        delete.run();
        stopLooking(player);
        draftInvitations.forget(player);
        rooms.remove(player);
        online.remove(player);
        addsNumbers.remove(player);
        told.remove(player);
        toldDraft.remove(player);
        known.remove(player);
        knownSleeves.remove(player);
        wrongCodes.remove(player);
        knownRatings.remove(player);
        knownGridWins.remove(player);
        results.remove(player);
        best = Set.copyOf(ratings.best());
        season(Seasons::forget);
    }

    private DraftView draftView(DraftTable table, String player) { return DraftView.of(table, player, this::shown, this::isOnline, drafts.isWaiting(table)); }

    /** A guest is told nothing about the players, and nothing about a guest is looked up. */
    private LobbyView guestView(String guest) {
        LobbyView.YourRating none = new LobbyView.YourRating(Rating.NEW.rating(), 0, 0, 0, Rating.PLACEMENT, null);
        return new LobbyView(shown(guest), false, null, Profiles.SLEEVES, List.of(), List.of(), null, null, List.of(), null, List.of(), List.of(), developers,
                new LobbyView.Ratings(none, none), null, new LobbyView.Looking(0, 0), null, null, null, null, new LobbyView.GridWins(0, GridWins.NEEDED, Robots.GRID), true, List.of(), false);
    }

    LobbyView viewOf(String player) {
        if (Guest.isGuest(player)) return guestView(player);
        List<OnlinePlayer> others = online.stream().filter(other -> !other.equals(player) && !Guest.isGuest(other) && !profile(other).hidden())
                .sorted(Comparator.comparing((String name) -> robots.contains(name)).thenComparing(name -> !ownRobots.containsValue(name)).thenComparing(name -> name, String.CASE_INSENSITIVE_ORDER))
                .map(other -> new OnlinePlayer(other, profile(other).affiliation(), profile(other).avatar(), rank(other), draftsAmongRobots(other) ? Status.DRAFTING_WITH_ROBOTS : drafts.isBusy(other) && !playsOutsideDraft(other) ? Status.DRAFTING : playsOnlyRobot(other) ? Status.WITH_ROBOT : isBusy(other) ? Status.PLAYING : Status.FREE, robots.contains(other))).toList();
        LobbyView.Match match = challenges.matchOf(player).map(agreed -> {
            String opponent = agreed.opponentOf(player);
            return new LobbyView.Match(shown(opponent), agreed.terms().bestOf(), agreed.terms().ruleset(), agreed.terms().format(), online.contains(opponent), agreed.decks().containsKey(player), agreed.decks().containsKey(opponent));
        }).orElse(null);
        return new LobbyView(shown(player), profile(player).hidden(), profile(player).sleeve(), sleeves(player), others, challenges.incoming(player).stream().map(from -> challenge(from, from, player)).toList(),
                challenges.outgoing(player).map(to -> challenge(to, player, to)).orElse(null), match,
                drafts.openTables().stream().map(table -> new LobbyView.OpenDraft(table.id(), table.players().stream().map(this::shown).toList(),
                        table.options().seats(), table.options().withPower(), table.options().strong(), table.options().bestOf(),
                        table.options().cube() == null ? null : table.options().cube().name(), table.options().grid())).toList(),
                drafts.tableOf(player).map(DraftTable::id).orElse(null),
                draftInvitations.of(player).stream().filter(this::isOpen).map(invitation -> new LobbyView.DraftInvitation(invitation.draft(), shown(invitation.from()))).toList(),
                drafts.tableOf(player).map(table -> draftInvitations.invited(table.id())).orElse(List.of()), developers,
                new LobbyView.Ratings(yourRating(player, Rating.Kind.CASUAL), yourRating(player, Rating.Kind.RANKED)),
                matchmaker.of(player).map(search -> new LobbyView.Search(search.kind(), search.terms().bestOf(), search.terms().ruleset())).orElse(null),
                new LobbyView.Looking(matchmaker.others(player, Rating.Kind.CASUAL, cardsOf(player).rulesets()), matchmaker.others(player, Rating.Kind.RANKED, cardsOf(player).rulesets())), stake(player), results.get(player), ownRobots.get(AccountService.key(player)), counts(player),
                new LobbyView.GridWins(knownGridWins.computeIfAbsent(player, any -> gridWins.of(player).size()), GridWins.NEEDED, Robots.GRID), false, seasons == null ? List.of() : seasons.champions(), originalArt != null && originalArt.isOn());
    }

    private LobbyView.Challenge challenge(String shown, String from, String to) {
        Terms terms = challenges.terms(from, to);
        return new LobbyView.Challenge(shown, profile(shown).affiliation(), profile(shown).avatar(), terms.bestOf(), terms.ruleset(), terms.format());
    }

    /** Call it before anybody is online. */
    /** Keeps a record of every game with a person in it, also of those that go on after a restart. */
    synchronized void keepRecords(MatchLogs logs) {
        this.logs = logs;
        rooms.values().stream().distinct().forEach(this::record);
    }

    private void record(GameRoom room) { if (logs != null && room.players().stream().anyMatch(GameLobby::hasAccount)) room.record(logs.of(room.gameId())); }

    /** Call it before anybody is online. */
    void access(CardAccess access) { this.access = access; }

    /** The cards a player can choose among. A game is played with all of them. The robots only play what somebody has challenged them to. */
    private CardCatalog cardsOf(String player) { return isRobot(player) ? catalog : access.of(player); }

    void seasons(Seasons seasons) { this.seasons = seasons; }

    void leagues(Leagues leagues) { this.leagues = leagues; }

    void developers(List<String> names) { developers = List.copyOf(names); }

    synchronized void accounts(java.util.function.IntSupplier count) { accounts = count; }

    private LobbyView.Counts counts(String player) {
        boolean builds = developers.stream().anyMatch(name -> AccountService.key(name).equals(AccountService.key(player)));
        return builds ? new LobbyView.Counts(peopleOnline(), gamesPlayed(), accounts.getAsInt()) : null;
    }

    private Player shown(String player) { return new Player(player, profile(player).affiliation(), profile(player).avatar(), rank(player)); }

    private Profile profile(String player) { return Guest.isGuest(player) ? Profile.NONE : isRobot(player) ? player.startsWith(Robots.GRID) ? GRID_ROBOT : known.getOrDefault(player, ROBOT) : known.computeIfAbsent(player, profiles::of); }

    private boolean isPlaying(String player) {
        GameRoom room = rooms.get(player);
        return room != null && !room.isOver();
    }

    private boolean isBusy(String player) { return isPlaying(player) || challenges.matchOf(player).isPresent() || drafts.isBusy(player); }

    /** Whether the player meets a robot, so that a person may ask them for a game. A match in a draft is not left for another one. */
    private boolean playsOnlyRobot(String player) {
        return isPerson(player) && isPlaying(player) && rooms.get(player).players().stream().anyMatch(GameLobby::isRobot) && challenges.matchOf(player).isEmpty() && !drafts.isBusy(player)
                && !playsInDraft(player);
    }

    /** Whether the player drafts with robots only, so that a person may ask them for a game, and the draft can wait. In the middle of a match there, it cannot. */
    private boolean draftsAmongRobots(String player) {
        return isPerson(player) && drafts.isAmongRobots(player) && !isPlaying(player) && challenges.matchOf(player).isEmpty();
    }

    private boolean playsInDraft(String player) {
        return drafts.all().stream().flatMap(table -> table.currentRound().stream()).anyMatch(match -> match.started() && !match.over() && (match.one().equals(player) || match.two().equals(player)));
    }

    /** Whether somebody who drafts has agreed to another match, or plays it. */
    private boolean playsOutsideDraft(String player) { return challenges.matchOf(player).isPresent() || isPlaying(player) && !playsInDraft(player); }

    private void requireFree(String player) {
        if (isPlaying(player)) throw new GameRuleViolation(rooms.get(player).isFinished() ? "Your match is not over yet" : "You are already in a game");
        if (drafts.isBusy(player)) throw new GameRuleViolation("You are in a draft. Leave it first");
        challenges.removeOld();
        challenges.matchOf(player).ifPresent(match -> {
            throw new GameRuleViolation("You have agreed to play against " + match.opponentOf(player) + ". Choose a deck, or cancel first");
        });
    }
}
