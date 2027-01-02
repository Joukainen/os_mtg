package org.osswe.mtg.network;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.engine.*;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.GameOpening.DecisionKind;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;
import org.osswe.mtg.network.GameView.*;
import org.osswe.mtg.network.SavedGame.PassingTurn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * One game between two logged-in players. It passes their decisions to the engine and shows each of them
 * only what they may see. All methods are safe to call from several threads.
 */
final class GameRoom {
    private static final Logger LOG = LoggerFactory.getLogger(GameRoom.class);

    /** What one player receives after a change. */
    record Update(GameView view, List<EventView> events) {}

    /** The client acted on an outdated view. */
    static final class StaleRevision extends RuntimeException {
        private static final long serialVersionUID = 1L;
        StaleRevision() { super("The game has changed since this decision was made"); }
    }

    private final UUID gameId;
    private final Map<String, PlayerId> seats = new LinkedHashMap<>();
    /** Decides every order of the libraries, or null for a game that nobody can check. */
    private final FairShuffle shuffle;
    /** Whether dice are thrown before the cards are dealt. */
    private final boolean throwsDice;
    private final GameSetup setup;
    private final RulesSequencer sequencer;
    private final LegalChoices choices;
    private final AutoPass autoPass;
    private final Map<PlayerId, Automation> automation = new HashMap<>();
    private final Map<PlayerId, PassingTurn> passingTurn = new HashMap<>();
    /** The step in which the player who has priority last chose to do something. Not saved: after a restart they are asked once more. */
    private ActedIn actedIn;
    /** Mana that can be taken back. Not saved. */
    private UndoableMana undoableMana = UndoableMana.NONE;
    /** What a player repeats to make mana, or null. Not saved: after a restart it stops with the mana that has been made. */
    private Repeating repeating;
    /** The game as it was when a player last took mana back, or null. Whoever does that is not done, so the server does not go on for them. Not saved. */
    private GameState tookBack;
    /** What the players have chosen to show about themselves. */
    private final Map<PlayerId, Profiles.Profile> profiles = new java.util.concurrent.ConcurrentHashMap<>();
    /** The cards with a painting that belongs to the player, see {@link OwnCards}. */
    private final Map<PlayerId, Map<String, String>> ownCards = new java.util.concurrent.ConcurrentHashMap<>();
    private List<EngineEvent> firstDeal = List.of();
    /** False while the players add their numbers to the shuffle. Until then, nobody sees the game. */
    private volatile boolean dealt;
    private Adding adding;
    private final Set<UUID> losers = new HashSet<>();
    private final GameClock clock;
    private final GameStore store;
    /** Null for a single game. */
    private final BestOfThree match;
    private final Ruleset ruleset;
    /** Which rating the match counts for, or null. */
    private volatile Rating.Kind counts;
    /** The finished game before this one in the match, which is kept until this one is saved; otherwise null. */
    private final UUID previousGame;
    /**
     * What a player decided, or what came of it, for {@link #record}.
     *
     * @param decision null when the entry says what happened
     */
    private record Happened(long revision, int turn, GameStep step, String player, PlayerDecision decision, List<EngineEvent> events) {}

    private static final int REMEMBERED = 1_000;
    /** The latest that has happened, oldest first. Not saved: after a restart it begins again. */
    private final java.util.ArrayDeque<Happened> history = new java.util.ArrayDeque<>();
    /** The record that is kept of the game, or null. */
    private MatchLog log;
    /** The cards whose names are in the record. */
    private final Set<UUID> named = new HashSet<>();
    /** The player the server is acting for, or null. */
    private String actingFor;
    /** What the players receive when the current command is finished and saved. */
    private final List<Map.Entry<String, Update>> outbox = new ArrayList<>();
    /** Null once both players have kept their hands. */
    private GameOpening opening;
    private volatile GameState state;
    /** True while the server is about to act for the player it would otherwise wait for. */
    private boolean movingOn;
    /** The orders of triggers that a player wants every time, by the abilities they are about. They are asked again after a restart. */
    private final Map<PlayerId, Map<Set<String>, List<String>>> triggerOrders = new HashMap<>();

    GameRoom(UUID gameId, String one, DeckList deckOne, String two, DeckList deckTwo, CardCatalog catalog, RandomGenerator random, GameClock clock, GameStore store) {
        this(gameId, one, deckOne, two, deckTwo, catalog, null, random, clock, store);
    }

    /** @param shuffle null for a game that nobody can check; otherwise {@link #prepare} deals the cards */
    GameRoom(UUID gameId, String one, DeckList deckOne, String two, DeckList deckTwo, CardCatalog catalog, FairShuffle shuffle, RandomGenerator random, GameClock clock, GameStore store) {
        this(gameId, one, deckOne.deck(catalog), deckOne.sideboardCards(catalog), two, deckTwo.deck(catalog), deckTwo.sideboardCards(catalog), null, null, null, shuffle, random, clock, store);
    }

    /** The first game of a match, or the next one. */
    GameRoom(UUID gameId, BestOfThree match, UUID previousGame, FairShuffle shuffle, RandomGenerator random, GameClock clock, GameStore store) {
        this(gameId, first(match), match.deckOf(first(match)), match.sideboardOf(first(match)), second(match), match.deckOf(second(match)), match.sideboardOf(second(match)), match.beginner(), match, previousGame, shuffle, random, clock, store);
    }

    private static String first(BestOfThree match) { return List.copyOf(match.players()).getFirst(); }

    private static String second(BestOfThree match) { return List.copyOf(match.players()).getLast(); }

    /** @param beginner null when dice decide who chooses, or a coin in a game that nobody can check */
    private GameRoom(UUID gameId, String one, Deck deckOne, List<CardDefinition> sideboardOne, String two, Deck deckTwo, List<CardDefinition> sideboardTwo, String beginner, BestOfThree match, UUID previousGame,
                     FairShuffle shuffle, RandomGenerator random, GameClock clock, GameStore store) {
        if (one.equals(two)) throw new IllegalArgumentException("A game needs two different players");
        this.gameId = gameId;
        PlayerId first = PlayerId.create(), second = PlayerId.create();
        seats.put(one, first);
        seats.put(two, second);
        seats.values().forEach(id -> automation.put(id, new Automation(PlayerStopPreferences.none(), false, StopMode.STANDARD)));
        this.shuffle = shuffle;
        RandomGenerator chance = shuffle == null ? random : new Dealer(random);
        setup = new GameSetup(chance);
        sequencer = new RulesSequencer(chance);
        choices = new LegalChoices(sequencer);
        autoPass = new AutoPass(choices);
        state = GameSetup.table(new GameSetup.Seat(first, one, deckOne, sideboardOne), new GameSetup.Seat(second, two, deckTwo, sideboardTwo),
                beginner == null ? setup.flipCoin(first, second) : seats.get(beginner), deckOne.ruleset().manaBurn());
        ruleset = deckOne.ruleset();
        this.clock = clock;
        this.store = store;
        this.match = match;
        this.previousGame = previousGame;
        throwsDice = shuffle != null && (match == null || match.isFirstGame());
        if (shuffle == null) deal();
        else shuffle.begin(gameId);
    }

    /** Deals the first hands, or throws the dice that decide who chooses who begins. The cards are then dealt after that choice. */
    private void deal() {
        opening = throwsDice ? setup.letChoose(state, List.copyOf(seats.values()).get(shuffle.throwDice())) : setup.open(state);
        firstDeal = opening.events();
        state = opening.table();
        dealt = true;
        clock.waitFor(deciding());
    }

    /** Goes on with a game that was being played when the server stopped. Nobody loses time while it is stopped. */
    GameRoom(SavedGame saved, BestOfThree match, RandomGenerator random, GameClock clock, GameStore store) {
        gameId = saved.gameId();
        ruleset = saved.ruleset();
        counts = saved.counts();
        saved.seats().forEach(seat -> seats.put(seat.name(), seat.id()));
        automation.putAll(saved.automation());
        passingTurn.putAll(saved.passingTurn());
        losers.addAll(saved.losers());
        shuffle = saved.shuffle() == null ? null : new FairShuffle(saved.shuffle());
        RandomGenerator chance = shuffle == null ? random : new Dealer(random);
        setup = new GameSetup(chance);
        sequencer = new RulesSequencer(chance);
        choices = new LegalChoices(sequencer);
        autoPass = new AutoPass(choices);
        opening = saved.opening();
        state = saved.state();
        dealt = true;
        this.clock = clock;
        this.store = store;
        this.match = match;
        previousGame = null;
        throwsDice = false;
        clock.restore(saved.savedMillis());
        clock.waitFor(deciding());
    }

    UUID gameId() { return gameId; }

    /** For the next game of the match, which is checked together with this one. */
    FairShuffle shuffle() { return shuffle; }

    /** Every order of a library, and nothing else, comes from {@link #shuffle}. */
    private final class Dealer implements LibraryShuffler {
        private final RandomGenerator other;
        /** What has been shuffled, by player and number. Some of it only while the engine tried something. */
        private final Map<List<Integer>, Map<String, Integer>> piles = new HashMap<>();

        Dealer(RandomGenerator other) {
            this.other = other;
            dealer = this;
        }

        @Override public long nextLong() { return other.nextLong(); }

        @Override
        public List<UUID> shuffle(PlayerId owner, int number, Map<UUID, String> names) {
            int player = List.copyOf(seats.values()).indexOf(owner);
            piles.put(List.of(player, number), FairShuffle.counted(names.values()));
            return shuffle.order(player, number, names, Comparator.naturalOrder());
        }

        /** Keeps what has been shuffled in the game as it is now. */
        void keep() {
            for (int player = 0; player < 2; player++) {
                int count = LibraryShuffler.count(state, List.copyOf(seats.values()).get(player));
                for (int number = shuffle.piles(player); number < count; number++) shuffle.shuffled(player, piles.get(List.of(player, number)));
            }
            piles.clear();
        }
    }

    private Dealer dealer;

    // The numbers that the players add before the cards are dealt

    /** How long the players have for each of the two steps. It takes their browsers a moment, and nobody has to do anything. */
    static final java.time.Duration ADDING = java.time.Duration.ofSeconds(4);

    /** @param players who are still expected to add a number; @param showing whether the locks are known, so that the numbers can be shown */
    private record Adding(Set<String> players, boolean showing, java.time.Instant until) {}

    /**
     * What the client of a player has to do before the cards are dealt.
     *
     * @param step    {@code LOCK_NUMBER} or {@code SHOW_NUMBER}
     * @param lock    the hash of the secret of the server
     * @param you     the place of this player in the lists
     * @param players in the order of the seats
     * @param locks   the hashes of the numbers, in the same order; null for a player who does not add one
     */
    record AddNumber(String step, String lock, int you, List<String> players, List<String> locks) {}

    boolean isDealt() { return dealt; }

    /**
     * Deals the cards when the players have added their numbers, or have had the time for it.
     *
     * @param players who can add a number; the others are not waited for
     */
    synchronized void prepare(Set<String> players, java.time.Instant now, BiConsumer<String, AddNumber> ask, BiConsumer<String, Update> publish) {
        if (dealt) {
            begin(publish);
            return;
        }
        adding = new Adding(Set.copyOf(players), false, now.plus(ADDING));
        adding.players().forEach(player -> ask.accept(player, asked(player)));
        goOn(now, ask, publish);
    }

    private AddNumber asked(String player) {
        List<String> players = List.copyOf(seats.keySet());
        return new AddNumber(adding.showing() ? "SHOW_NUMBER" : "LOCK_NUMBER", shuffle.lock(), players.indexOf(player), players, shuffle.locks());
    }

    /** Asks a player again, whose page may have been loaded again. */
    synchronized void remind(String player, BiConsumer<String, AddNumber> ask) {
        if (!dealt && adding != null && adding.players().contains(player)) ask.accept(player, asked(player));
    }

    synchronized void lockNumber(String player, String lock, java.time.Instant now, BiConsumer<String, AddNumber> ask, BiConsumer<String, Update> publish) {
        // A player with two windows has two numbers. The first one counts, and the other window sees that.
        if (dealt || adding == null || adding.showing() || !adding.players().contains(player) || shuffle.hasLock(player)) return;
        shuffle.lockNumber(player, lock);
        goOn(now, ask, publish);
    }

    synchronized void showNumber(String player, String number, java.time.Instant now, BiConsumer<String, AddNumber> ask, BiConsumer<String, Update> publish) {
        if (dealt || adding == null || !adding.showing() || !adding.players().contains(player) || shuffle.hasNumber(player)) return;
        shuffle.showNumber(player, number);
        goOn(now, ask, publish);
    }

    /** Call it often until the cards are dealt, since the time runs out by itself. */
    synchronized void goOn(java.time.Instant now, BiConsumer<String, AddNumber> ask, BiConsumer<String, Update> publish) {
        if (dealt || adding == null) return;
        boolean late = !now.isBefore(adding.until());
        if (!adding.showing() && (late || adding.players().stream().allMatch(shuffle::hasLock))) {
            adding = new Adding(adding.players().stream().filter(shuffle::hasLock).collect(java.util.stream.Collectors.toUnmodifiableSet()), true, now.plus(ADDING));
            adding.players().forEach(player -> ask.accept(player, asked(player)));
            late = false;
        }
        if (!adding.showing() || !late && !adding.players().stream().allMatch(shuffle::hasNumber)) return;
        adding = null;
        deal();
        begin(publish);
    }

    private void requireDealt() { if (!dealt) throw new GameRuleViolation("The cards are being shuffled"); }

    /** Everything that is needed to check the shuffles. It shows both decks, so nobody gets it before the match is over. */
    synchronized FairShuffle.Saved proof() {
        if (shuffle == null) throw new GameRuleViolation("The shuffles of this game cannot be checked");
        if (!isOver()) throw new GameRuleViolation("The shuffles can be checked when the match is over");
        return shuffle.saved();
    }

    /** Which rating the match counts for; null for none, or when it has been counted. */
    Rating.Kind counts() { return counts; }

    /** Call it before the game begins, so that it is saved, and with null when the match has been counted. */
    void countsFor(Rating.Kind kind) { counts = kind; }

    /** The names of the players. */
    Set<String> players() { return seats.keySet(); }

    /** Does not wait for the room, since the lobby asks about all rooms. */
    boolean isFinished() { return stopped || state.status() != GameStatus.ACTIVE; }

    /** Whether the players are free to play somebody else. In a match, that is after the last game. */
    boolean isOver() { return stopped || isFinished() && (match == null || match.isOver()); }

    /** Who won the match, or the single game. Empty for a draw, and while it is not over. */
    synchronized Optional<String> winner() {
        if (!isOver() || stopped) return Optional.empty();
        if (match != null) return Optional.of(match.winner());
        return losers.size() != 1 ? Optional.empty() : seats.entrySet().stream().filter(seat -> !losers.contains(seat.getValue().value())).map(Map.Entry::getKey).findFirst();
    }

    /** Whether the game ended without a result, see {@link #stop}. */
    private volatile boolean stopped;

    /** How many games the player has won in the match, or the single game, when it is over. */
    synchronized int gamesWonBy(String player) { return match != null ? match.winsOf(player) : winner().filter(player::equals).isPresent() ? 1 : 0; }

    /** How many games nobody won, when the match is over. */
    synchronized int gamesDrawn() { return match != null ? match.drawn() : winner().isEmpty() ? 1 : 0; }

    /** The match, if the next game of it can start now. */
    Optional<BestOfThree> readyForNextGame() { return isFinished() && match != null && match.isReady() ? Optional.of(match) : Optional.empty(); }

    /** The player is done with the sideboard. Both players see it, but not what was changed. */
    synchronized void sideboard(String player, Map<String, Integer> main, Map<String, Integer> sideboard, Boolean begin, BiConsumer<String, MatchView> publish) {
        if (match == null) throw new GameRuleViolation("You can only change your deck between the games of a match");
        match.choose(player, main, sideboard, begin);
        save();
        seats.keySet().forEach(name -> publish.accept(name, match.view(name)));
    }

    /** Gives up the match between two games. Does nothing at any other time. */
    synchronized void leaveMatch(String player, BiConsumer<String, MatchView> publish) {
        if (match == null || !match.forfeitBetweenGames(player)) return;
        save();
        seats.keySet().forEach(name -> publish.accept(name, match.view(name)));
    }

    synchronized GameView view(String player) { return viewOf(seats.get(player)); }

    /** Sends the first hands. Like every change, it is published while the room is locked, so updates keep their order. */
    synchronized void begin(BiConsumer<String, Update> publish) {
        if (stopped) return;
        requireDealt();
        keepShuffles();
        if (log != null && log.isEmpty()) logTable("BEGAN");
        save();
        if (previousGame != null) forget(previousGame);
        seats.forEach((name, id) -> publish.accept(name, new Update(viewOf(id), EventView.ofOpening(firstDeal, null, id))));
    }

    /** Changes when the server passes for a player. It takes effect the next time they receive priority. */
    synchronized void automate(String player, Automation settings, java.util.function.Consumer<GameView> publish) {
        requireDealt();
        if (settings.equals(automation.put(seats.get(player), settings))) {
            publish.accept(view(player));
            return;
        }
        if (changes++ < MOST_REFUSALS) logged(player, "SETTINGS", entry -> entry.set("settings", SavedGame.JSON.valueToTree(settings)));
        save();
        publish.accept(view(player));
    }

    /** The players see it with the next change in the game. Like {@link #isFinished}, it does not wait for the room. */
    void profile(String player, Profiles.Profile profile, Map<String, String> own) {
        profiles.put(seats.get(player), profile);
        ownCards.put(seats.get(player), own);
    }

    /** Remembers whether the player has a connection. The opponent is told, but nothing in the game changes. */
    synchronized void connected(String player, BooleanSupplier connected, BiConsumer<String, ClockView> publish) {
        PlayerId id = seats.get(player);
        // Asked here, since several connections of a player can change at the same time.
        boolean now = connected.getAsBoolean();
        if (clock.isConnected(id) == now) return;
        clock.connected(id, now);
        if (dealt) logged(player, now ? "CONNECTED" : "DISCONNECTED", entry -> { });
        if (dealt && !isFinished()) seats.forEach((name, other) -> { if (!other.equals(id)) publish.accept(name, clockView(other)); });
    }

    synchronized void decide(String player, long expectedRevision, PlayerDecision decision, BiConsumer<String, Update> publish) {
        PlayerId actor = seats.get(player);
        requireDealt();
        if (isFinished()) throw new GameRuleViolation("The game is finished");
        if (expectedRevision != state.revision()) throw new StaleRevision();
        remember(player, decision, List.of());
        saveAndPublish(publish, () -> {
            try {
                carryOut(actor, decision);
            } catch (GameRuleViolation refused) {
                if (refusals++ < MOST_REFUSALS) log(player, "REFUSED", entry -> entry.put("because", refused.getMessage()).set("decision", ofFairSize(brief(decision))));
                throw refused;
            }
        });
    }

    private void carryOut(PlayerId actor, PlayerDecision decision) {
        GameState before = state;
        if (opening == null) {
            RulesSequencer.PendingChoice asked = sequencer.pendingChoice(state).orElse(null);
            EngineResult result = decideGame(actor, decision);
            log(nameOf(actor), "DECIDED", entry -> {
                entry.set("decision", ofFairSize(brief(decision)));
                if (asked != null) entry.put("asked", asked.kind().name()).set("chosen", SavedGame.JSON.valueToTree(decision.cards().stream().map(asked.labels()::get).filter(java.util.Objects::nonNull).toList()));
            });
            if (asked != null && asked.kind() == RulesSequencer.ChoiceKind.ORDER_TRIGGERS && Boolean.TRUE.equals(decision.always())) {
                List<String> order = decision.cards().stream().map(asked.labels()::get).distinct().toList();
                triggerOrders.computeIfAbsent(actor, player -> new HashMap<>()).put(Set.copyOf(order), order);
            }
            switch (decision.action()) {
                case PASS_TURN -> passingTurn.put(actor, new PassingTurn(before.turnNumber(), true));
                case PASS_TURN_NO_RESPONSES -> passingTurn.put(actor, new PassingTurn(before.turnNumber(), false));
                // Required choices do not end the passing; anything the player chooses to do does.
                case CHOOSE, BLOCK, ASSIGN_DAMAGE -> { }
                default -> passingTurn.remove(actor);
            }
            if (!NOT_ACTING.contains(decision.action())) actedIn = new ActedIn(actor, before.turnNumber(), before.step());
            undoableMana = undoable(actor, decision, result);
            finish(before, List.of(), result);
            return;
        }
        GameOpening next = decideOpening(actor, decision);
        log(nameOf(actor), "DECIDED", entry -> entry.set("decision", brief(decision)));
        if (next.isComplete()) {
            EngineResult started = sequencer.start(setup.finish(next));
            opening = null;
            state = next.table();
            logEvents(before, next.events());
            // The opening events already describe cards put back by this decision.
            finish(next.table(), next.events(), started);
        } else {
            opening = next;
            state = next.table();
            logEvents(before, next.events());
            clock.waitFor(deciding());
            seats.forEach((name, id) -> outbox.add(Map.entry(name, new Update(viewOf(id), EventView.ofOpening(next.events(), before, id)))));
        }
    }

    /** Gives up the game at any time, also when the game waits for the opponent (CR 104.3a). In a subgame, only that one is lost. */
    synchronized void concede(String player, BiConsumer<String, Update> publish) {
        requireDealt();
        if (isFinished()) throw new GameRuleViolation("The game is finished");
        log(player, "CONCEDED", entry -> { });
        saveAndPublish(publish, () -> lose(seats.get(player)));
    }

    /** Ends a game against a robot without a winner, because the player goes on to play a person. */
    synchronized void stop(String player) {
        if (isOver()) return;
        logged(player, "LEFT_TO_PLAY_A_PERSON", entry -> { });
        stopped = true;
        if (dealt) closeLog();
        forget(gameId);
    }

    private void lose(PlayerId player) {
        GameState now = state;
        opening = null;
        finish(now, List.of(), sequencer.concede(now, player));
    }

    /** Wins the whole game, with all subgames, and the match, because the opponent has used too much time. */
    synchronized void claimWin(String player, BiConsumer<String, Update> publish) {
        if (isFinished()) throw new GameRuleViolation("The game is finished");
        PlayerId slow = deciding();
        if (slow == null || slow.equals(seats.get(player)) || !clock.untilClaim().isZero()) {
            throw new GameRuleViolation("Your opponent still has time");
        }
        log(player, "CLAIMED_WIN_ON_TIME", entry -> { });
        saveAndPublish(publish, () -> {
            if (match != null) match.forfeit(nameOf(slow));
            while (!isFinished()) lose(slow);
        });
    }

    /** Whether the game waits for a decision from this player. */
    synchronized boolean waitsFor(String player) { return seats.get(player).equals(deciding()); }

    /** Who can see what the camera of this player shows: the opponent, while the player flips a real card. */
    synchronized Optional<String> seesFlipOf(String player) {
        Scheduled.Pause paused = state == null ? null : state.scheduled().paused();
        if (paused == null || paused.reason() != Scheduled.PauseReason.ORB_HIT || !paused.playerId().equals(seats.get(player))) return Optional.empty();
        return seats.keySet().stream().filter(other -> !other.equals(player)).findFirst();
    }

    synchronized boolean canClaimWin(String player) {
        PlayerId slow = deciding();
        return slow != null && !slow.equals(seats.get(player)) && clock.untilClaim() != null && clock.untilClaim().isZero();
    }

    private String nameOf(PlayerId id) { return seats.entrySet().stream().filter(seat -> seat.getValue().equals(id)).findFirst().orElseThrow().getKey(); }

    /**
     * Players only see what has been saved, so a restart never takes back something they have seen. A refused command changes nothing.
     * Nobody sees a game between robots, so it begins again after a restart.
     */
    private void saveAndPublish(BiConsumer<String, Update> publish, Runnable command) {
        try {
            command.run();
        } finally {
            keepShuffles();
            if (log != null) log.write();
            List<Map.Entry<String, Update>> updates = List.copyOf(outbox);
            outbox.clear();
            if (!updates.isEmpty() && (isFinished() || !seats.keySet().stream().allMatch(GameLobby::isRobot))) save();
            updates.forEach(update -> publish.accept(update.getKey(), update.getValue()));
        }
    }

    private void keepShuffles() { if (dealer != null) dealer.keep(); }

    /** The game goes on even if it cannot be saved. */
    private void save() {
        try {
            if (isOver()) store.delete(gameId);
            else store.save(gameId, saved().toJson());
        } catch (RuntimeException failure) {
            LOG.error("Game {} could not be saved", gameId, failure);
        }
    }

    private SavedGame saved() {
        return new SavedGame(SavedGame.FORMAT, gameId, seats.entrySet().stream().map(seat -> new SavedGame.Seat(seat.getKey(), seat.getValue())).toList(),
                opening == null ? null : new GameOpening(state, opening.hands(), List.of()), state, losers, automation, passingTurn, clock.savedMillis(),
                ruleset, match == null ? null : match.saved(), counts, shuffle == null ? null : shuffle.saved());
    }

    /** Everything about the game, also what is hidden, for whoever has to find a fault in it. It must never be sent to a player. */
    synchronized ObjectNode record() {
        ObjectNode record = SavedGame.JSON.createObjectNode();
        record.set("history", SavedGame.JSON.valueToTree(history));
        record.set("now", SavedGame.JSON.valueToTree(saved()));
        return record;
    }

    /** Keeps a record of the game from now on, and says how it stands when it has begun already. */
    synchronized void record(MatchLog log) {
        this.log = log;
        if (dealt && !isFinished() && !log.isEmpty()) logTable("GOES_ON_AFTER_RESTART");
    }

    /** So that nobody can fill the disk of the server with commands that are refused. */
    private static final int MOST_REFUSALS = 300;
    private int refusals, changes;

    private void log(String player, String what, java.util.function.Consumer<ObjectNode> details) {
        if (log == null) return;
        // A game from before there were records.
        if (log.isEmpty() && !what.equals("BEGAN")) logTable("RECORD_BEGINS");
        ObjectNode entry = SavedGame.JSON.createObjectNode();
        entry.put("what", what).put("turn", state.turnNumber()).put("step", state.step() == null ? null : state.step().name()).put("revision", state.revision());
        if (player != null) entry.put("player", player);
        details.accept(entry);
        log.add(entry);
    }

    /** For what happens outside a command. */
    private void logged(String player, String what, java.util.function.Consumer<ObjectNode> details) {
        if (log == null || isFinished()) return;
        log(player, what, details);
        log.write();
    }

    /** Every card, and where it is. With the shuffles that can be checked, the rest of the game follows from this and the decisions. */
    private void logTable(String what) {
        ObjectNode entry = SavedGame.JSON.createObjectNode(), players = entry.putObject("players");
        seats.forEach((name, id) -> players.put(id.value().toString(), name));
        entry.put("what", what).put("game", gameId.toString()).put("turn", state.turnNumber()).put("revision", state.revision()).put("rules", ruleset.name());
        if (match != null) entry.set("match", SavedGame.JSON.valueToTree(match.view(seats.keySet().iterator().next())));
        if (shuffle != null) entry.put("shuffleLock", shuffle.lock());
        if (shuffle != null && !shuffle.dice().isEmpty()) entry.set("dice", SavedGame.JSON.valueToTree(shuffle.dice()));
        entry.put("activePlayer", state.activePlayerId().value().toString());
        nameCards(entry);
        for (PlayerState player : state.players().values()) {
            ObjectNode table = entry.putObject(nameOf(player.id()));
            table.put("life", player.lifeTotal()).set("library", SavedGame.JSON.valueToTree(player.library()));
            table.set("hand", SavedGame.JSON.valueToTree(player.hand()));
        }
        ObjectNode others = entry.putObject("others");
        state.cardInstances().forEach((id, card) -> { if (card.zone() != Zone.LIBRARY && card.zone() != Zone.HAND) others.put(id.toString(), card.zone().name()); });
        log.add(entry);
        log.write();
    }

    private void nameCards(ObjectNode entry) {
        ObjectNode cards = SavedGame.JSON.createObjectNode();
        state.cardInstances().forEach((id, card) -> { if (named.add(id)) cards.put(id.toString(), state.cardDefinitions().get(card.ownDefinitionId() == null ? card.cardDefinitionId() : card.ownDefinitionId()).name()); });
        if (!cards.isEmpty()) entry.set("cards", cards);
    }

    /** What came of a command, or of what the server did for a player: the events, the cards that went somewhere, and the life totals that changed. */
    private void logEvents(GameState before, List<EngineEvent> events) {
        if (log == null) return;
        log(actingFor, actingFor == null ? "HAPPENED" : "SERVER_ACTED_FOR", entry -> {
            nameCards(entry);
            if (!events.isEmpty()) entry.set("events", SavedGame.JSON.valueToTree(events.stream().map(GameRoom::brief).toList()));
            ObjectNode moved = SavedGame.JSON.createObjectNode(), life = SavedGame.JSON.createObjectNode();
            state.cardInstances().forEach((id, card) -> {
                CardInstance old = before.cardInstances().get(id);
                if (old == null || old.zone() != card.zone()) moved.put(id.toString(), (old == null ? "" : old.zone() + " to ") + card.zone());
            });
            state.players().forEach((id, player) -> { if (before.players().get(id).lifeTotal() != player.lifeTotal()) life.put(nameOf(id), player.lifeTotal()); });
            if (!moved.isEmpty()) entry.set("moved", moved);
            if (!life.isEmpty()) entry.set("life", life);
        });
    }

    private void closeLog() {
        if (log == null) return;
        ObjectNode end = SavedGame.JSON.createObjectNode();
        end.put("turn", state.turnNumber()).put("revision", state.revision()).set("lost", SavedGame.JSON.valueToTree(seats.entrySet().stream().filter(seat -> losers.contains(seat.getValue().value())).map(Map.Entry::getKey).toList()));
        if (shuffle != null) end.set("shuffle", SavedGame.JSON.valueToTree(shuffle.saved()));
        log.close(end);
    }

    /** Without the fields that say nothing. */
    private static JsonNode brief(Object value) {
        ObjectNode all = SavedGame.JSON.valueToTree(value);
        List.copyOf(all.propertyNames()).forEach(name -> {
            JsonNode field = all.get(name);
            if (field.isNull() || field.isContainer() && field.isEmpty() || name.equals("amount") && field.asInt() == 0) all.remove(name);
        });
        return all;
    }

    /** Only the fields that belong to the action are used, so somebody could send a lot in the others. */
    private static JsonNode ofFairSize(JsonNode decision) {
        return decision.toString().length() < 6_000 ? decision : SavedGame.JSON.createObjectNode().put("action", decision.path("action").asString("")).put("tooLong", true);
    }

    private void remember(String player, PlayerDecision decision, List<EngineEvent> events) {
        if (history.size() >= REMEMBERED) history.removeFirst();
        history.add(new Happened(state.revision(), state.turnNumber(), state.step(), player, decision, List.copyOf(events)));
    }

    private void forget(UUID finished) {
        try {
            store.delete(finished);
        } catch (RuntimeException failure) {
            LOG.error("The finished game {} could not be deleted", finished, failure);
        }
    }

    /** Keeps the result of a command, and then of every step the server takes for the players. */
    private void finish(GameState before, List<EngineEvent> openingEvents, EngineResult result) {
        apply(before, openingEvents, result);
        while (movingOn) {
            actingFor = nameOf(deciding());
            try {
                apply(state, List.of(), moveOn());
            } finally {
                actingFor = null;
            }
        }
    }

    private EngineResult moveOn() {
        PlayerId player = deciding();
        if (state.priority().isOpen()) return pass(player, null);
        RulesSequencer.PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
        return sequencer.choose(state, player, choice.kind() == RulesSequencer.ChoiceKind.ORDER_TRIGGERS ? knownOrder(choice) : List.of());
    }

    /** As much as X can be. */
    private static final int MOST_REPEATED_MANA = 1000;

    /** The rounds a player plays one by one each turn before the rest can be repeated, so that the opponent sees it coming and can respond. */
    private static final int ROUNDS_FIRST = 3;

    /** What this permanent of the player can repeat now. */
    private Optional<ManaLoop> repeatable(PlayerId player, UUID permanent) {
        return sequencer.manaLoop(state, player, permanent).filter(loop -> loop.played(state) >= ROUNDS_FIRST);
    }

    /**
     * @param rounds how many are left, with the one that has begun
     * @param before the game before that round
     * @param asked  the game when the opponent was asked. If it has become another one in any other way than by passing, nothing is repeated
     */
    private record Repeating(PlayerId player, ManaLoop loop, int rounds, GameState before, GameState asked) { }

    /** @param told what has happened before the round, and is told together with it */
    private EngineResult beginRound(PlayerId player, ManaLoop loop, int rounds, GameState before, List<EngineEvent> told) {
        EngineResult begun = sequencer.beginRound(loop, before, player);
        repeating = new Repeating(player, loop, rounds, before, begun.state());
        List<EngineEvent> events = new ArrayList<>(told);
        events.addAll(begun.events());
        return new EngineResult(begun.state(), events);
    }

    /** @param stopAt while the opponent repeats something, the round in which to be asked again, counted from the one that waits; null to allow all of them */
    private EngineResult pass(PlayerId player, Integer stopAt) {
        Repeating now = repeating;
        EngineResult passed = sequencer.pass(state, player);
        if (now == null || now.asked() != state) return passed;
        if (stopAt != null && (stopAt < 2 || stopAt > now.rounds())) throw new GameRuleViolation("There is no such round");
        repeating = null;
        int allowed = stopAt == null ? now.rounds() : stopAt - 1;
        GameState after = sequencer.repeat(now.loop(), now.before(), passed.state(), now.player(), allowed - 1);
        boolean all = allowed == 1 || after != passed.state();
        List<EngineEvent> events = new ArrayList<>(passed.events());
        events.add(new EngineEvent(EventType.MANA_REPEATED, now.player().value(), now.loop().cardId(), null, (all ? allowed : 1) * now.loop().gain().total(), null));
        if (all && allowed < now.rounds() && sequencer.manaLoop(after, now.player(), now.loop().cardId()).isPresent()) {
            return beginRound(now.player(), now.loop(), now.rounds() - allowed, after, events);
        }
        return new EngineResult(after, events);
    }

    private GameView.RepeatView repeating(PlayerId viewer) {
        if (repeating == null || repeating.asked() != state || repeating.player().equals(viewer)) return null;
        int gain = repeating.loop().gain().total();
        return new GameView.RepeatView(repeating.loop().cardId(), repeating.rounds(), gain,
                repeating.before().players().get(repeating.player()).manaPool().total() + repeating.rounds() * gain);
    }

    /** The order the player has asked for every time; empty if they have not. */
    private List<UUID> knownOrder(RulesSequencer.PendingChoice choice) {
        List<String> order = triggerOrders.getOrDefault(choice.playerId(), Map.of()).get(Set.copyOf(choice.labels().values()));
        return order == null ? List.of() : choice.options().stream().sorted(Comparator.comparing(id -> order.indexOf(choice.labels().get(id)))).toList();
    }

    private record ActedIn(PlayerId player, int turn, GameStep step) { }

    /** Making mana, or taking it back, is not yet doing something. */
    private static final Set<PlayerDecision.Action> NOT_ACTING = EnumSet.of(PlayerDecision.Action.PASS, PlayerDecision.Action.PASS_TURN,
            PlayerDecision.Action.PASS_TURN_NO_RESPONSES, PlayerDecision.Action.ADD_MANA, PlayerDecision.Action.ADD_ALL_MANA, PlayerDecision.Action.UNDO_MANA);

    /** Called before the result becomes the state of the game. What the opponent does can depend on what was tapped, so then it stays tapped. */
    private UndoableMana undoable(PlayerId actor, PlayerDecision decision, EngineResult result) {
        return switch (decision.action()) {
            case ADD_MANA -> sequencer.tapped(undoableMana, actor, state, List.of(new AutoTap.Tap(decision.cardId(), decision.mana())), result.state());
            case ADD_ALL_MANA -> sequencer.tapped(undoableMana, actor, state, sequencer.allMana(state, actor), result.state());
            case UNDO_MANA, PASS, PASS_TURN, PASS_TURN_NO_RESPONSES -> undoableMana;
            default -> actor.equals(undoableMana.player()) ? undoableMana : UndoableMana.NONE;
        };
    }

    /** Whether the server acts for the player the game waits for. Choices are never made for them, except not to attack, and an order they have asked for. */
    private boolean shouldMoveOn() {
        PlayerId player = deciding();
        if (player == null) return false;
        PassingTurn passing = passingTurn.get(player);
        boolean passesTurn = passing != null && passing.turn() == state.turnNumber();
        if (!state.priority().isOpen()) {
            RulesSequencer.PendingChoice choice = opening != null ? null : sequencer.pendingChoice(state).orElseThrow();
            if (choice != null && choice.kind() == RulesSequencer.ChoiceKind.ORDER_TRIGGERS) return !knownOrder(choice).isEmpty();
            return passesTurn && choice != null && choice.kind() == RulesSequencer.ChoiceKind.DECLARE_ATTACKERS
                    && choices.mustAttack(state).isEmpty();
        }
        if (state == tookBack) return false;
        if (passesTurn) return !passing.responses() || autoPass.passesRestOfTurn(state, player);
        Automation settings = automation.get(player);
        return !settings.fullControl() && autoPass.passes(state, player, settings.stops(), settings.stopMode(),
                new ActedIn(player, state.turnNumber(), state.step()).equals(actedIn));
    }

    private void apply(GameState before, List<EngineEvent> openingEvents, EngineResult result) {
        if (result.state().revision() <= before.revision()) throw new IllegalStateException("A change must increase the revision");
        state = result.state();
        if (!result.events().isEmpty()) remember(null, null, result.events());
        logEvents(before, result.events());
        result.events().stream().filter(event -> event.type() == EventType.PLAYER_LOST).forEach(event -> losers.add(event.playerId()));
        int subgamesBefore = RulesSequencer.subgames(before);
        if (subgamesBefore != RulesSequencer.subgames(state)) {
            passingTurn.clear();
            actedIn = null;
        }
        if (isFinished() && match != null) {
            match.gameEnded(losers.size() != 1 ? null : seats.entrySet().stream().filter(seat -> !losers.contains(seat.getValue().value())).findFirst().orElseThrow().getKey());
        }
        if (isFinished()) {
            keepShuffles();
            closeLog();
        }
        undoableMana = sequencer.goOn(undoableMana, state);
        movingOn = shouldMoveOn();
        clock.waitFor(movingOn ? null : deciding());
        if (subgamesBefore == RulesSequencer.subgames(state) && before.turnNumber() < state.turnNumber()) clock.turnEnded(before.activePlayerId());
        seats.forEach((name, id) -> {
            List<EventView> events = new ArrayList<>(EventView.ofOpening(openingEvents, null, id));
            events.addAll(EventView.ofGame(result.events(), before, state, id));
            outbox.add(Map.entry(name, new Update(viewOf(id), events)));
        });
    }

    private GameOpening decideOpening(PlayerId actor, PlayerDecision decision) {
        return switch (decision.action()) {
            case PLAY_FIRST, DRAW_FIRST -> {
                GameOpening next = setup.choose(opening, actor, decision.action() == PlayerDecision.Action.PLAY_FIRST);
                if (match != null) match.chosen(nameOf(actor), decision.action() == PlayerDecision.Action.PLAY_FIRST);
                yield next;
            }
            case KEEP -> setup.keep(opening, actor);
            case MULLIGAN -> setup.mulligan(opening, actor);
            case PUT_ON_BOTTOM -> setup.putOnBottom(opening, actor, decision.cards());
            default -> throw new GameRuleViolation("The opening hands are not settled yet");
        };
    }

    private EngineResult decideGame(PlayerId actor, PlayerDecision decision) {
        return switch (decision.action()) {
            case KEEP, MULLIGAN, PUT_ON_BOTTOM -> {
                if (!RulesSequencer.isOpeningSubgame(state)) throw new GameRuleViolation("The opening hands are already settled");
                yield sequencer.choose(state, actor, decision.action() == PlayerDecision.Action.PUT_ON_BOTTOM ? decision.cards()
                        : sequencer.pendingChoice(state).orElseThrow().labels().entrySet().stream()
                                .filter(option -> option.getValue().equalsIgnoreCase(decision.action().name())).map(Map.Entry::getKey).toList());
            }
            case PLAY_FIRST, DRAW_FIRST -> throw new GameRuleViolation("It is already settled who begins");
            case PASS, PASS_TURN, PASS_TURN_NO_RESPONSES -> pass(actor, decision.x());
            case REPEAT_FOR_MANA -> {
                ManaLoop loop = repeatable(actor, decision.cardId()).orElseThrow(() -> new GameRuleViolation("This cannot be repeated for mana"));
                if (decision.x() == null || decision.x() < 1 || decision.x() > MOST_REPEATED_MANA) throw new GameRuleViolation("Choose from 1 to " + MOST_REPEATED_MANA + " mana");
                // Nothing in the game needs more, and the server has to work through what can be paid with it.
                if (state.players().get(actor).manaPool().total() >= 10 * MOST_REPEATED_MANA) throw new GameRuleViolation("You have more mana than anything can use");
                yield beginRound(actor, loop, (decision.x() + loop.gain().total() - 1) / loop.gain().total(), state, List.of());
            }
            case PLAY_LAND -> sequencer.playLand(state, actor, decision.cardId());
            case CAST -> cast(actor, decision);
            case ADD_MANA -> sequencer.activateManaAbility(state, actor, decision.cardId(),
                    sequencer.manaAbilities(state, decision.cardId()).stream()
                            .filter(ability -> ability.mana().equals(decision.mana())).findFirst()
                            .orElseThrow(() -> new GameRuleViolation("The permanent cannot add this mana")));
            case ADD_ALL_MANA -> {
                List<AutoTap.Tap> all = sequencer.allMana(state, actor);
                if (all.isEmpty()) throw new GameRuleViolation("There is nothing to tap for mana");
                yield sequencer.tapForMana(state, actor, all);
            }
            case UNDO_MANA -> {
                UndoableMana.Undone undone = sequencer.undoMana(undoableMana, state, actor, decision.cardId());
                undoableMana = undone.left();
                tookBack = undone.result().state();
                yield undone.result();
            }
            case USE_ABILITY -> {
                if (decision.ability() != null && !sequencer.hasAbility(state, actor, decision.cardId(), decision.ability())) {
                    throw new GameRuleViolation("The permanent does not have such an ability");
                }
                List<UUID> targets = targets(decision);
                int x = decision.x() != null ? decision.x() : decision.ability() == null || !state.cardInstances().containsKey(decision.cardId()) ? 0
                        : sequencer.impliedX(state, decision.cardId(), decision.ability(), targets).orElse(0);
                yield paid(actor, decision, targets, x, taps -> sequencer.activateAbility(state, actor, decision.cardId(), decision.ability(), targets, x, taps, kept(decision)));
            }
            case CHOOSE -> decision.bands().isEmpty() ? sequencer.choose(state, actor, decision.cards())
                    : sequencer.declareAttackers(state, actor, decision.cards(), decision.bands());
            case BLOCK -> {
                Map<UUID, List<UUID>> blocks = new HashMap<>(decision.moreBlocks());
                decision.blocks().forEach((blocker, attacker) -> blocks.putIfAbsent(blocker, List.of(attacker)));
                yield sequencer.declareBlocks(state, actor, blocks);
            }
            case ASSIGN_DAMAGE -> sequencer.assignCombatDamage(state, actor, decision.damage());
        };
    }

    private EngineResult cast(PlayerId actor, PlayerDecision decision) {
        PlayerState player = state.players().get(actor);
        // Checked first, so that an error message never says anything about a hidden card.
        String mode = decision.ability();
        boolean fromGraveyard = mode != null && player.graveyard().contains(decision.cardId()) && sequencer.hasAbility(state, actor, decision.cardId(), mode);
        if (!fromGraveyard && !player.hand().contains(decision.cardId())) throw new GameRuleViolation("The card must be in the player's hand");
        List<UUID> targets = targets(decision);
        if (mode != null && !sequencer.hasAbility(state, actor, decision.cardId(), mode)) throw new GameRuleViolation("Choose one of the spell's effects");
        int x = decision.x() != null ? decision.x() : sequencer.impliedX(state, decision.cardId(), mode, targets).orElse(0);
        if (decision.mana() == null) return paid(actor, decision, targets, x, taps -> sequencer.castSpell(state, actor, decision.cardId(), mode, targets, x, taps, kept(decision)));
        return sequencer.castSpell(state, actor, new CastRequest(decision.cardId(), decision.targetId(), x, ManaPool.of(decision.mana()), decision.moreTargets(), mode));
    }

    /** What the player is asked before the server taps anything that could also have been done in another way. Nothing has changed yet. */
    static final class ConfirmPayment extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient GameView.PaymentView payment;

        private ConfirmPayment(GameView.PaymentView payment) {
            super("The player must confirm the payment", null, false, false);
            this.payment = payment;
        }

        GameView.PaymentView payment() { return payment; }
    }

    /** Taps what the player has chosen, or otherwise what the server finds. With full control, the player always sees that first. */
    private EngineResult paid(PlayerId actor, PlayerDecision decision, List<UUID> targets, int x, Function<List<AutoTap.Tap>, EngineResult> action) {
        if (decision.taps() != null) return action.apply(decision.taps());
        AutoTap.Plan plan = sequencer.planPayment(state, actor, decision.cardId(), decision.ability(), targets, x);
        EngineResult result = action.apply(plan.taps());
        boolean always = automation.get(actor).fullControl();
        if (!plan.taps().isEmpty() && (always || !plan.doubts().isEmpty()) || plan.choice() && (always || plan.doubts().contains(AutoTap.Doubt.FLOATING))) {
            throw new ConfirmPayment(new GameView.PaymentView(plan.cost(), plan.taps(), plan.sources(), plan.doubts(), plan.keep()));
        }
        return result;
    }

    private static ManaPool kept(PlayerDecision decision) { return decision.keep() == null ? ManaPool.empty() : ManaPool.of(decision.keep()); }

    private static List<UUID> targets(PlayerDecision decision) {
        List<UUID> targets = new ArrayList<>(decision.moreTargets());
        if (decision.targetId() != null) targets.addFirst(decision.targetId());
        return targets;
    }

    private GameView viewOf(PlayerId viewer) {
        PlayerId opponent = state.players().keySet().stream().filter(id -> !id.equals(viewer)).findFirst().orElseThrow();
        DerivedGameState derived = sequencer.project(state);
        PlayerId deciding = movingOn ? null : deciding();
        boolean finished = isFinished();
        UUID winner = !finished || losers.size() != 1 ? null
                : losers.contains(viewer.value()) ? opponent.value() : viewer.value();
        Phase phase = finished ? Phase.FINISHED : opening != null || RulesSequencer.isOpeningSubgame(state) ? Phase.OPENING_HANDS : Phase.PLAYING;
        return new GameView(gameId, state.revision(), viewer.value(), phase, state.turnNumber(),
                state.activePlayerId().value(), state.step(), state.priority().playerWithPriority().map(PlayerId::value).orElse(null),
                deciding == null ? null : deciding.value(), winner, List.of(player(viewer, derived, viewer), player(opponent, derived, viewer)),
                cards(state.players().get(viewer).hand(), derived, viewer),
                state.stack().stream().map(object -> onStack(object, derived, viewer)).toList(), attacks(),
                viewer.equals(deciding) ? decision(viewer) : null, blackjack(viewer), automation.get(viewer), RulesSequencer.subgames(state),
                finished ? null : clockView(viewer), ruleset, match == null ? null : match.view(nameOf(viewer)), shuffle == null ? null : shuffle.lock(), dice(), log == null ? null : log.receipt());
    }

    private GameView.DiceView dice() {
        if (opening == null || shuffle == null || shuffle.dice().isEmpty()) return null;
        List<UUID> ids = seats.values().stream().map(PlayerId::value).toList();
        List<Integer> last = shuffle.dice().getLast();
        return new GameView.DiceView(shuffle.dice().stream().map(thrown -> Map.of(ids.get(0), thrown.subList(0, 2), ids.get(1), thrown.subList(2, 4))).toList(),
                ids.get(last.get(0) + last.get(1) > last.get(2) + last.get(3) ? 0 : 1),
                setup.pendingDecision(opening).orElseThrow().kind() == DecisionKind.PLAY_OR_DRAW ? null : state.activePlayerId().value());
    }

    private ClockView clockView(PlayerId viewer) {
        PlayerId opponent = seats.values().stream().filter(id -> !id.equals(viewer)).findFirst().orElseThrow();
        java.time.Duration free = clock.freeLeft(), claim = clock.untilClaim();
        return new ClockView(clock.left(viewer).toSeconds(), clock.left(opponent).toSeconds(), free == null ? null : free.toSeconds(),
                clock.isConnected(opponent), claim == null ? null : claim.plusMillis(999).toSeconds());
    }

    /** The player the game waits for, or null when it is finished. */
    private PlayerId deciding() {
        if (isFinished() || !dealt) return null;
        if (opening != null) return setup.pendingDecision(opening).orElseThrow().playerId();
        return state.priority().playerWithPriority()
                .orElseGet(() -> sequencer.pendingChoice(state).orElseThrow().playerId());
    }

    private DecisionView decision(PlayerId viewer) {
        if (opening != null) {
            GameOpening.Decision decision = setup.pendingDecision(opening).orElseThrow();
            boolean bottom = decision.kind() == DecisionKind.PUT_ON_BOTTOM;
            return new DecisionView(decision.kind().name(), List.of(), bottom ? state.players().get(viewer).hand() : List.of(),
                    decision.cardsToPutBack(), decision.cardsToPutBack());
        }
        if (state.priority().isOpen()) {
            return new DecisionView("PRIORITY", choices.actionsWithAutoTap(state, viewer), List.of(), List.of(), 0, 0, Map.of(), List.of(), Map.of(), null, List.of(), Map.of(),
                    choices.attackersNext(state, viewer), choices.triggersNext(state, viewer),
                    sequencer.allMana(state, viewer).stream().map(AutoTap.Tap::cardId).toList(), undoableMana.permanents(state, viewer),
                    state.players().get(viewer).battlefield().stream().filter(id -> repeatable(viewer, id).isPresent()).toList(), repeating(viewer));
        }
        RulesSequencer.PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
        return new DecisionView(choice.kind().name(), List.of(), choice.options(),
                cards(choice.options().stream().filter(id -> isHiddenFrom(viewer, id)).toList(), sequencer.project(state), viewer),
                choice.minimum(), choice.maximum(),
                choice.kind() == RulesSequencer.ChoiceKind.DECLARE_BLOCKERS ? choices.blocks(state) : Map.of(),
                choice.kind() == RulesSequencer.ChoiceKind.ASSIGN_COMBAT_DAMAGE ? choices.divisions(state) : List.of(),
                choice.labels(), prompt(choice), choice.kind() == RulesSequencer.ChoiceKind.DECLARE_ATTACKERS ? choices.mustAttack(state)
                        : choice.kind() == RulesSequencer.ChoiceKind.DECLARE_BLOCKERS ? choices.mustBlock(state) : List.of(),
                choice.kind() == RulesSequencer.ChoiceKind.DECLARE_BLOCKERS ? choices.blocksEach(state) : Map.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null);
    }

    /** Cards in a library, or in the opponent's hand, are only shown to the player who may choose among them. */
    private boolean isHiddenFrom(PlayerId viewer, UUID id) {
        CardInstance card = state.cardInstances().get(id);
        return card != null && (card.zone() == Zone.LIBRARY || card.zone() == Zone.HAND && !card.ownerId().equals(viewer));
    }

    /** The rules text of the object that asks. Its source can be hidden again, and then nothing is said. */
    private String prompt(RulesSequencer.PendingChoice choice) {
        if (state.scheduled().paused() == null || choice.kind() == RulesSequencer.ChoiceKind.ORDER_TRIGGERS) return null;
        StackObject asking = state.scheduled().paused().reason() == Scheduled.PauseReason.TRIGGER_TARGET ? state.scheduled().waiting().getFirst()
                : state.stack().isEmpty() ? null : state.stack().getLast();
        UUID card = asking == null ? null : asking.cardInstanceId() != null ? asking.cardInstanceId() : asking.sourceCardInstanceId();
        if (card == null || state.cardInstances().get(card).zone() == Zone.HAND || state.cardInstances().get(card).zone() == Zone.LIBRARY) return null;
        if (choice.kind() == RulesSequencer.ChoiceKind.CHOOSE_CARDS && asking.memory().numbers().containsKey("command_lands")) return "Choose the lands that are tapped to pay for the spell. If you choose too few, others are added.";
        // Vision Charm asks two times in a row, and must say which question this is.
        if (choice.kind() == RulesSequencer.ChoiceKind.CHOOSE_OPTION && asking.abilityKey() != null && asking.abilityKey().contains("choose_option:land_types")) {
            return definition(card).name() + (asking.memory().numbers().containsKey("option") ? ": What do those lands become until end of turn?" : ": Which lands are to change? Choose their type.");
        }
        return definition(card).name() + ": " + definition(card).oracleText();
    }

    private PlayerInfo player(PlayerId id, DerivedGameState derived, PlayerId viewer) {
        PlayerState player = state.players().get(id);
        Profiles.Profile profile = profiles.getOrDefault(id, Profiles.Profile.NONE);
        return new PlayerInfo(id.value(), player.displayName(), profile.affiliation(), profile.avatar(), profile.sleeve(), ownCards.getOrDefault(id, Map.of()), player.lifeTotal(), player.poisonCounters(), player.manaPool(),
                RulesSequencer.limitedMana(state, id),
                player.hand().size(), player.library().size(), opening == null ? RulesSequencer.subgameMulligans(state, id) : opening.hands().get(id).mulligans(),
                cards(player.battlefield(), derived, viewer), cards(player.graveyard(), derived, viewer), cards(player.exile(), derived, viewer),
                cards(player.hand().stream().filter(card -> state.cardInstances().get(card).counters("note:locked") > 0 || isInPlay("hands_revealed")).toList(), derived, viewer),
                player.library().isEmpty() || !isInPlay("tops_revealed") ? null : card(player.library().getFirst(), derived, viewer));
    }

    private boolean isInPlay(String ability) {
        return opening == null && state.players().values().stream().flatMap(player -> player.battlefield().stream()).anyMatch(id -> definition(id).abilities().contains(ability));
    }

    /** In gentleman blackjack the other player only sees how many cards somebody has until they stand or go over 21. */
    private BlackjackView blackjack(PlayerId viewer) {
        Blackjack round = state.scheduled().blackjack();
        if (round == null) return null;
        Map<UUID, List<String>> hands = new HashMap<>();
        Map<UUID, Integer> totals = new HashMap<>();
        Scheduled.Pause paused = state.scheduled().paused();
        PlayerId drawing = round.gentleman() && paused != null && paused.reason() == Scheduled.PauseReason.ORB_DRAW ? paused.playerId() : null;
        round.hands().forEach((player, cards) -> {
            if (player.equals(drawing) && !player.equals(viewer)) {
                hands.put(player.value(), Collections.nCopies(cards.size(), "?"));
                return;
            }
            hands.put(player.value(), cards);
            totals.put(player.value(), round.total(player));
        });
        return new BlackjackView(round.flipper().value(), round.gentleman(), hands, totals, round.result().name(), round.card(), round.aims(), round.lowestHit(),
                round.wasReal() || paused != null && (paused.reason() == Scheduled.PauseReason.ORB_REAL || paused.reason() == Scheduled.PauseReason.ORB_HIT));
    }

    /** A creature that has left stays in the engine's combat until the next step, but it is another object now, perhaps a card in a hand. */
    private List<AttackView> attacks() {
        CombatState combat = state.combat();
        return combat == null ? List.of() : combat.attackers().stream().filter(this::isStillThere).map(attacker -> new AttackView(attacker.instanceId(),
                combat.blocked().contains(attacker),
                combat.blockersOf(attacker).stream().filter(this::isStillThere).map(CardObjectReference::instanceId).toList(),
                combat.bandOf(attacker).stream().filter(other -> !other.equals(attacker) && isStillThere(other)).map(CardObjectReference::instanceId).sorted().toList())).toList();
    }

    private boolean isStillThere(CardObjectReference creature) {
        CardInstance card = state.cardInstances().get(creature.instanceId());
        // A token that has left is gone.
        return card != null && card.matches(creature);
    }

    private StackView onStack(StackObject object, DerivedGameState derived, PlayerId viewer) {
        UUID card = object.cardInstanceId() != null ? object.cardInstanceId() : object.sourceCardInstanceId();
        CardInstance source = card == null ? null : state.cardInstances().get(card);
        // A source that has gone back to a hand or library is hidden again.
        boolean visible = source != null && source.zone() != Zone.HAND && source.zone() != Zone.LIBRARY;
        return new StackView(object.objectId(), object.kind(), object.controllerId().value(), visible ? card(card, derived, viewer) : null,
                object.targets().stream().map(StackObject.TargetReference::targetId).toList(), object.chosenX());
    }

    private List<CardView> cards(List<UUID> ids, DerivedGameState derived, PlayerId viewer) {
        return ids.stream().map(id -> card(id, derived, viewer)).toList();
    }

    private CardView card(UUID id, DerivedGameState derived, PlayerId viewer) {
        CardInstance card = state.cardInstances().get(id);
        CardDefinition printed = definition(id);
        if (EventView.isExiledFaceDown(card)) {
            // Its own id would tell who it is, if it was seen before it went to the library. The place in the pile is enough for the client.
            List<UUID> pile = state.players().get(card.ownerId()).exile().stream().filter(other -> EventView.isExiledFaceDown(state.cardInstances().get(other))).toList();
            UUID place = UUID.nameUUIDFromBytes((card.ownerId().value() + " face down " + pile.indexOf(id)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return new CardView(place, null, "Face-down card", "", "", "", Set.of(), null, null, Set.of(), card.ownerId().value(), card.controllerId().value(), false, 0, null, false, Map.of());
        }
        boolean permanent = card.zone() == Zone.BATTLEFIELD;
        DerivedCharacteristics now = permanent ? derived.characteristics(id) : null;
        return new CardView(id, printed.oracleId(), printed.name(), symbols(printed), permanent ? typeLine(printed, now) : printed.typeLine(), rulesText(card, printed, permanent ? now.controllerId() : card.controllerId(), viewer),
                permanent ? now.colors() : printed.colors(),
                permanent ? text(now.power()) : printed.power(), permanent ? text(now.toughness()) : printed.toughness(),
                permanent ? now.abilities() : printed.abilities(), card.ownerId().value(),
                (permanent ? now.controllerId() : card.controllerId()).value(), card.tapped(), card.markedDamage(),
                card.attachedTo() == null ? null : card.attachedTo().instanceId(),
                permanent && (now.isCreature() || now.abilities().stream().anyMatch(key -> key.contains("::become_creature:"))) && !now.abilities().contains("haste") && !state.presentSinceControllersTurnBegan(card),
                visibleCounters(card));
    }

    /** Only the controller of a face-down creature may look at it (CR 708.5), until it is shown when the game ends (CR 708.9). */
    private String rulesText(CardInstance card, CardDefinition printed, PlayerId controller, PlayerId viewer) {
        if (!card.isFaceDown()) {
            String real = card.token() || card.ownDefinitionId() == null ? printed.name() : state.cardDefinitions().get(card.ownDefinitionId()).name();
            return printed.oracleText() + chosen(card) + (real.equals(printed.name()) ? "" : "\n(This card is " + real + ", a copy of " + printed.name() + ".)");
        }
        if (!controller.equals(viewer) && !isFinished()) return printed.oracleText();
        CardDefinition own = state.cardDefinitions().get(card.ownDefinitionId());
        return "This is " + own.name() + " " + symbols(own) + ". " + own.typeLine() + ". " + own.oracleText();
    }

    /** The color or land type that was chosen for a permanent, and whether it has phased out. Both players know it. */
    private static String chosen(CardInstance card) {
        StringBuilder text = new StringBuilder();
        for (String kind : new TreeSet<>(card.counters().keySet())) {
            if (kind.startsWith("note:color=")) text.append("\nChosen color: ").append(List.of("white", "blue", "black", "red", "green").get("WUBRG".indexOf(kind.substring("note:color=".length())))).append('.');
            if (kind.startsWith("note:land=")) text.append("\nChosen land type: ").append(kind.substring("note:land=".length())).append('.');
            if (kind.equals("note:phase_until_untap")) text.append("\nPhased out. It comes back just before its controller untaps.");
        }
        return text.toString();
    }

    /** Without what the engine only uses to remember something about a permanent. */
    private static Map<String, Integer> visibleCounters(CardInstance card) {
        Map<String, Integer> counters = new TreeMap<>(card.counters());
        counters.keySet().removeIf(kind -> kind.startsWith("note"));
        return counters;
    }

    /** The printed type line, with the types a permanent has gained, such as "Artifact Creature Land — Assembly-Worker". */
    private static String typeLine(CardDefinition printed, DerivedCharacteristics now) {
        String[] parts = printed.typeLine().split(" — ", 2);
        String types = now.cardTypes().stream().filter(type -> !parts[0].contains(type)).sorted()
                .map(type -> type + " ").collect(java.util.stream.Collectors.joining()) + parts[0];
        String subtypes = (parts.length > 1 ? parts[1] : "") + now.subtypes().stream()
                .filter(type -> !printed.typeLine().contains(type)).sorted().map(type -> " " + type).collect(java.util.stream.Collectors.joining());
        return subtypes.isBlank() ? types : types + " — " + subtypes.trim();
    }

    private CardDefinition definition(UUID id) {
        return state.cardDefinitions().get(state.cardInstances().get(id).cardDefinitionId());
    }

    private static String text(Integer value) { return value == null ? null : value.toString(); }

    /** The mana cost as text, for example {@code {X}{2}{R}}; empty for a land. */
    private static String symbols(CardDefinition card) {
        if (card.isLand()) return "";
        ManaCost cost = card.manaCost();
        String symbols = "{X}".repeat(cost.xSymbols()) + (cost.generic() > 0 ? "{" + cost.generic() + "}" : "")
                + "{W}".repeat(cost.white()) + "{U}".repeat(cost.blue()) + "{B}".repeat(cost.black())
                + "{R}".repeat(cost.red()) + "{G}".repeat(cost.green()) + "{C}".repeat(cost.colorless());
        return symbols.isEmpty() ? "{0}" : symbols;
    }
}
