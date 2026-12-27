package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.CardPool;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.GameOpening.Decision;
import org.osswe.mtg.engine.GameOpening.DecisionKind;
import org.osswe.mtg.engine.GameOpening.Hand;
import org.osswe.mtg.engine.GameOpening.Progress;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.random.RandomGenerator;

/**
 * Starts a game: shuffling, opening hands and mulligans (CR 103).
 *
 * <p>House rule, decided by the project owner on 2026-12-21: a player sees all seven cards of a new hand before choosing
 * to keep it or take another mulligan, and puts cards on the bottom only after keeping. CR 103.5 puts them back first.
 *
 * <p>Use a {@link java.security.SecureRandom} for real games, so that nobody can predict a shuffle.
 */
public final class GameSetup {
    public static final int STARTING_HAND_SIZE = 7;

    /**
     * One player with the deck for this game.
     *
     * @param sideboard the cards the player owns outside the game
     */
    public record Seat(PlayerId playerId, String displayName, Deck deck, List<CardDefinition> sideboard) {
        public Seat { sideboard = List.copyOf(sideboard); }

        public Seat(PlayerId playerId, String displayName, Deck deck) { this(playerId, displayName, deck, List.of()); }
    }

    /** One card outside the game: its owner, and what it is as the target. It lasts for the whole game. */
    static final String OUTSIDE = "kept:outside";

    /** The pool that the cards of this game come from, as its place in {@link CardPool}. Old School without it. It lasts for the whole game. */
    static final String POOL = "kept:pool";

    private final RandomGenerator random;

    public GameSetup(RandomGenerator random) {
        this.random = Objects.requireNonNull(random, "random is required");
    }

    /** Picks the starting player at random, as a coin flip would (CR 103.1). */
    public PlayerId flipCoin(PlayerId one, PlayerId two) { return random.nextBoolean() ? one : two; }

    /** Shuffles both decks and deals the first hands (CR 103.3-103.5). */
    public GameOpening deal(Seat one, Seat two, PlayerId startingPlayer) { return deal(one, two, startingPlayer, false); }

    /** @param manaBurn whether unspent mana costs life in this game */
    public GameOpening deal(Seat one, Seat two, PlayerId startingPlayer, boolean manaBurn) { return open(table(one, two, startingPlayer, manaBurn)); }

    /** The cards that a player can name in this game. */
    static CardPool pool(GameState state) {
        return state.scheduled().facts(POOL).stream().findFirst().map(fact -> CardPool.values()[fact.amount()]).orElse(CardPool.OLD_SCHOOL);
    }

    /** The table before the decks are shuffled. */
    public static GameState table(Seat one, Seat two, PlayerId startingPlayer, boolean manaBurn) {
        Map<PlayerId, PlayerState> players = new HashMap<>();
        Map<UUID, CardDefinition> definitions = new HashMap<>();
        Map<UUID, CardInstance> cards = new HashMap<>();
        List<Scheduled.Fact> facts = new ArrayList<>();
        if (manaBurn) facts.add(new Scheduled.Fact(ManaBurn.KEY, startingPlayer, null, null, 1));
        CardPool pool = one.deck().ruleset().pool();
        if (pool != CardPool.OLD_SCHOOL) facts.add(new Scheduled.Fact(POOL, startingPlayer, null, null, pool.ordinal()));
        for (Seat seat : List.of(one, two)) {
            PlayerId id = seat.playerId();
            for (CardDefinition definition : seat.sideboard()) {
                definitions.put(definition.oracleId(), definition);
                facts.add(new Scheduled.Fact(OUTSIDE, id, null, definition.oracleId(), 1));
            }
            List<UUID> library = new ArrayList<>();
            for (CardDefinition definition : seat.deck().cards()) {
                UUID card = UUID.randomUUID();
                definitions.put(definition.oracleId(), definition);
                cards.put(card, new CardInstance(card, definition.oracleId(), id, id, Zone.LIBRARY, false, 0, Map.of()));
                library.add(card);
            }
            players.put(id, PlayerState.empty(id, seat.displayName()).withZones(library, List.of(), List.of(), List.of(), List.of(), 0));
        }
        GameState table = new GameState(UUID.randomUUID(), 0, 1, startingPlayer, GameStep.UNTAP, GameStatus.ACTIVE,
                players, definitions, cards, List.of(), PriorityState.closed());
        return facts.isEmpty() ? table : table.withScheduled(table.scheduled().with(edit -> edit.facts.addAll(facts)));
    }

    /** One player chooses who begins (CR 103.1). Nothing is shuffled or dealt before that. */
    public GameOpening letChoose(GameState table, PlayerId chooser) {
        Map<PlayerId, Hand> hands = new HashMap<>();
        for (PlayerId player : table.players().keySet()) hands.put(player, new Hand(player.equals(chooser) ? Progress.CHOOSING : Progress.WAITING, 0));
        return new GameOpening(table.withFirstPlayer(chooser), hands, List.of());
    }

    /** Answers {@link DecisionKind#PLAY_OR_DRAW}, and deals the first hands. @param play whether the actor takes the first turn */
    public GameOpening choose(GameOpening opening, PlayerId actor, boolean play) {
        requireDecision(opening, actor, DecisionKind.PLAY_OR_DRAW);
        PlayerId other = opening.table().players().keySet().stream().filter(id -> !id.equals(actor)).findFirst().orElseThrow();
        return open(opening.table().withFirstPlayer(play ? actor : other));
    }

    /** Shuffles the libraries of a table where nothing has happened yet, and deals the first hands. */
    public GameOpening open(GameState given) {
        GameState table = given;
        List<EngineEvent> events = new ArrayList<>();
        Map<PlayerId, Hand> hands = new HashMap<>();
        for (PlayerId player : turnOrder(given)) {
            table = shuffleAndDraw(table, player, events);
            hands.put(player, new Hand(Progress.DECIDING, 0));
        }
        return new GameOpening(table, hands, events);
    }

    /** The decision the game waits for; empty when both players have kept. */
    public Optional<Decision> pendingDecision(GameOpening opening) {
        // A player who keeps finishes their hand before anyone else declares.
        for (Progress progress : List.of(Progress.CHOOSING, Progress.PUTTING_BACK, Progress.DECIDING)) {
            for (PlayerId player : turnOrder(opening.table())) {
                Hand hand = opening.hands().get(player);
                if (hand.progress() != progress) continue;
                return Optional.of(progress == Progress.CHOOSING ? new Decision(DecisionKind.PLAY_OR_DRAW, player, 0)
                        : progress == Progress.DECIDING ? new Decision(DecisionKind.KEEP_OR_MULLIGAN, player, 0)
                        : new Decision(DecisionKind.PUT_ON_BOTTOM, player, Math.min(hand.mulligans(), opening.table().players().get(player).hand().size())));
            }
        }
        return Optional.empty();
    }

    public GameOpening keep(GameOpening opening, PlayerId actor) {
        requireDecision(opening, actor, DecisionKind.KEEP_OR_MULLIGAN);
        return declare(opening, actor, opening.hands().get(actor).mulligans() > 0 ? Progress.PUTTING_BACK : Progress.KEPT, EventType.HAND_KEPT);
    }

    /** Declares a mulligan. The new hand is dealt when every player has declared (CR 103.5). */
    public GameOpening mulligan(GameOpening opening, PlayerId actor) {
        requireDecision(opening, actor, DecisionKind.KEEP_OR_MULLIGAN);
        return declare(opening, actor, Progress.WILL_MULLIGAN, EventType.MULLIGAN_DECLARED);
    }

    /** Puts one card for each mulligan from the kept hand on the bottom of the library; the last card in the list ends up lowest. */
    public GameOpening putOnBottom(GameOpening opening, PlayerId actor, List<UUID> chosen) {
        int count = requireDecision(opening, actor, DecisionKind.PUT_ON_BOTTOM).cardsToPutBack();
        PlayerState player = opening.table().players().get(actor);
        if (chosen == null || chosen.size() != count || new HashSet<>(chosen).size() != count
                || !new HashSet<>(player.hand()).containsAll(chosen)) {
            throw new GameRuleViolation("Choose " + count + " different cards from your hand");
        }
        List<UUID> hand = new ArrayList<>(player.hand());
        List<UUID> library = new ArrayList<>(player.library());
        hand.removeAll(chosen);
        library.addAll(chosen);
        List<EngineEvent> events = new ArrayList<>();
        chosen.forEach(card -> events.add(EngineEvent.of(EventType.CARD_PUT_ON_BOTTOM, actor.value(), card)));
        return new GameOpening(rearrange(opening.table(), actor, library, hand),
                with(opening.hands(), actor, new Hand(Progress.KEPT, opening.hands().get(actor).mulligans())), events);
    }

    /** The state to give to {@link RulesSequencer#start} once both players have kept. */
    public GameState finish(GameOpening opening) {
        if (!opening.isComplete()) throw new GameRuleViolation("The opening hands are not settled yet");
        return opening.table();
    }

    private GameOpening declare(GameOpening opening, PlayerId actor, Progress progress, EventType event) {
        Map<PlayerId, Hand> hands = with(opening.hands(), actor, new Hand(progress, opening.hands().get(actor).mulligans()));
        List<EngineEvent> events = new ArrayList<>(List.of(EngineEvent.of(event, actor.value(), null)));
        GameState table = opening.table();
        // A declaration changes what the game waits for, so it needs a new revision as well.
        table = table.next(table.players(), table.cardInstances(), table.stack(), table.step(), table.priority());
        if (hands.values().stream().noneMatch(hand -> hand.progress() == Progress.DECIDING)) {
            for (PlayerId player : turnOrder(table)) {
                Hand hand = hands.get(player);
                if (hand.progress() != Progress.WILL_MULLIGAN) continue;
                table = shuffleAndDraw(table, player, events);
                // With no cards left there is nothing to decide and no further mulligan (CR 103.5).
                boolean nothingLeft = hand.mulligans() + 1 >= table.players().get(player).hand().size();
                hands.put(player, new Hand(nothingLeft ? Progress.PUTTING_BACK : Progress.DECIDING, hand.mulligans() + 1));
            }
        }
        return new GameOpening(table, hands, events);
    }

    private Decision requireDecision(GameOpening opening, PlayerId actor, DecisionKind kind) {
        Decision decision = pendingDecision(opening)
                .orElseThrow(() -> new GameRuleViolation("The opening hands are already settled"));
        if (!decision.playerId().equals(actor)) throw new GameRuleViolation("Another player must decide first");
        if (decision.kind() != kind) throw new GameRuleViolation("The pending decision is " + decision.kind());
        return decision;
    }

    /** Shuffles the hand into the library and draws a full starting hand, or everything there is in a small library. */
    private GameState shuffleAndDraw(GameState table, PlayerId id, List<EngineEvent> events) {
        PlayerState player = table.players().get(id);
        List<UUID> library = new ArrayList<>(player.library());
        library.addAll(player.hand());
        library = LibraryShuffler.shuffled(table, id, library, random);
        int size = Math.min(STARTING_HAND_SIZE, library.size());
        List<UUID> hand = List.copyOf(library.subList(0, size));
        events.add(EngineEvent.of(EventType.LIBRARY_SHUFFLED, id.value(), null));
        hand.forEach(card -> events.add(EngineEvent.of(EventType.CARD_DRAWN, id.value(), card)));
        return LibraryShuffler.counted(rearrange(table, id, library.subList(size, library.size()), hand), id, random);
    }

    private static GameState rearrange(GameState table, PlayerId id, List<UUID> library, List<UUID> hand) {
        Map<UUID, CardInstance> cards = new HashMap<>(table.cardInstances());
        library.forEach(card -> cards.put(card, cards.get(card).moveTo(Zone.LIBRARY, id)));
        hand.forEach(card -> cards.put(card, cards.get(card).moveTo(Zone.HAND, id)));
        Map<PlayerId, PlayerState> players = new HashMap<>(table.players());
        players.computeIfPresent(id, (key, player) -> player.withZones(library, hand, player.battlefield(),
                player.graveyard(), player.exile(), player.landPlaysThisTurn()));
        return table.next(players, cards, table.stack(), table.step(), table.priority());
    }

    private static Map<PlayerId, Hand> with(Map<PlayerId, Hand> hands, PlayerId player, Hand hand) {
        Map<PlayerId, Hand> changed = new HashMap<>(hands);
        changed.put(player, hand);
        return changed;
    }

    private static List<PlayerId> turnOrder(GameState table) {
        PlayerId first = table.activePlayerId();
        return table.players().keySet().stream()
                .sorted(Comparator.comparing((PlayerId id) -> !id.equals(first))).toList();
    }
}
