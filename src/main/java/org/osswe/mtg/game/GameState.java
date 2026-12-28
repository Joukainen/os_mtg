package org.osswe.mtg.game;

import org.osswe.mtg.card.CardDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Immutable aggregate snapshot. Zone lists are indexes; CardInstance.zone is authoritative. */
public record GameState(
        UUID gameId, long revision, int turnNumber, PlayerId activePlayerId,
        GameStep step, GameStatus status, Map<PlayerId, PlayerState> players,
        Map<UUID, CardDefinition> cardDefinitions, Map<UUID, CardInstance> cardInstances,
        List<StackObject> stack, PriorityState priority, boolean normalDrawPerformedThisTurn,
        Map<PlayerId, Long> turnStartRevisions, CombatState combat, List<ContinuousEffect> untilEndOfTurn,
        Scheduled scheduled) {

    public GameState {
        Objects.requireNonNull(gameId, "gameId is required");
        if (revision < 0 || turnNumber < 1) throw new IllegalArgumentException("Invalid revision or turn number");
        Objects.requireNonNull(activePlayerId, "activePlayerId is required");
        Objects.requireNonNull(step, "step is required");
        Objects.requireNonNull(status, "status is required");
        Objects.requireNonNull(priority, "priority is required");
        Objects.requireNonNull(scheduled, "scheduled is required");
        // Always in the same order. The order of Map.copyOf can depend on the order the players were put in, and that
        // changes when a saved game is read again; the choices offered and the order of triggers must not.
        Map<PlayerId, PlayerState> sorted = new LinkedHashMap<>();
        Map.copyOf(players == null ? Map.of() : players).entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(PlayerId::value)))
                .forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
        players = Collections.unmodifiableMap(sorted);
        cardDefinitions = Map.copyOf(cardDefinitions == null ? Map.of() : cardDefinitions);
        cardInstances = Map.copyOf(cardInstances == null ? Map.of() : cardInstances);
        stack = List.copyOf(stack == null ? List.of() : stack);
        turnStartRevisions = Map.copyOf(turnStartRevisions == null ? Map.of() : turnStartRevisions);
        untilEndOfTurn = List.copyOf(untilEndOfTurn == null ? List.of() : untilEndOfTurn);
        if (players.size() != 2) throw new IllegalArgumentException("A game must contain exactly two players");
        if (!players.containsKey(activePlayerId)) throw new IllegalArgumentException("Active player is not in this game");
        for (Map.Entry<PlayerId, PlayerState> entry : players.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().id())) {
                throw new IllegalArgumentException("Player map key does not match player id");
            }
        }
        if (priority.playerWithPriority().isPresent()
                && !players.containsKey(priority.playerWithPriority().orElseThrow())) {
            throw new IllegalArgumentException("Priority holder is not in this game");
        }
        for (Map.Entry<UUID, CardInstance> entry : cardInstances.entrySet()) {
            CardInstance card = entry.getValue();
            if (!entry.getKey().equals(card.instanceId())) {
                throw new IllegalArgumentException("Card map key does not match instance id");
            }
            if (!players.containsKey(card.ownerId()) || !players.containsKey(card.controllerId())) {
                throw new IllegalArgumentException("Card owner and controller must belong to the game");
            }
            if (!cardDefinitions.containsKey(card.cardDefinitionId())) {
                throw new IllegalArgumentException("Card instance references a missing card definition");
            }
        }
        validateZoneIndexes(players, cardInstances, stack);
    }

    /** Constructor for a state in which no turn start has been recorded. */
    public GameState(UUID gameId, long revision, int turnNumber, PlayerId activePlayerId,
                     GameStep step, GameStatus status, Map<PlayerId, PlayerState> players,
                     Map<UUID, CardDefinition> cardDefinitions, Map<UUID, CardInstance> cardInstances,
                     List<StackObject> stack, PriorityState priority, boolean normalDrawPerformedThisTurn) {
        this(gameId, revision, turnNumber, activePlayerId, step, status, players,
                cardDefinitions, cardInstances, stack, priority, normalDrawPerformedThisTurn, Map.of(), null, List.of(), Scheduled.nothing());
    }

    /** Convenience constructor for a newly created game before the normal draw. */
    public GameState(UUID gameId, long revision, int turnNumber, PlayerId activePlayerId,
                     GameStep step, GameStatus status, Map<PlayerId, PlayerState> players,
                     Map<UUID, CardDefinition> cardDefinitions, Map<UUID, CardInstance> cardInstances,
                     List<StackObject> stack, PriorityState priority) {
        this(gameId, revision, turnNumber, activePlayerId, step, status, players,
                cardDefinitions, cardInstances, stack, priority, false);
    }

    public GameState next(Map<PlayerId, PlayerState> newPlayers, Map<UUID, CardInstance> newCardInstances,
                          List<StackObject> newStack, GameStep newStep, PriorityState newPriority) {
        return new GameState(gameId, revision + 1, turnNumber, activePlayerId, newStep,
                status, newPlayers, cardDefinitions, newCardInstances, newStack, newPriority,
                normalDrawPerformedThisTurn, turnStartRevisions, combat, untilEndOfTurn, scheduled);
    }

    /** Records the normal draw action, including an unsuccessful attempt with an empty library. */
    public GameState afterNormalDraw(Map<PlayerId, PlayerState> newPlayers,
                                     Map<UUID, CardInstance> newCardInstances) {
        if (normalDrawPerformedThisTurn) throw new IllegalStateException("The normal draw was already performed this turn");
        return new GameState(gameId, revision + 1, turnNumber, activePlayerId, step, status,
                newPlayers, cardDefinitions, newCardInstances, stack, priority, true, turnStartRevisions, combat, untilEndOfTurn, scheduled);
    }

    /** Begins the given player's turn in the untap step and resets per-turn bookkeeping. */
    public GameState startNextTurn(PlayerId nextActivePlayer, Map<PlayerId, PlayerState> newPlayers) {
        return new GameState(gameId, revision + 1, turnNumber + 1, nextActivePlayer, GameStep.UNTAP, status,
                newPlayers, cardDefinitions, cardInstances, stack, PriorityState.closed(), false, turnStartRevisions, null, List.of(), scheduled)
                .recordTurnStart();
    }

    /** Before the first turn, when it is known who begins. */
    public GameState withFirstPlayer(PlayerId first) {
        return new GameState(gameId, revision + 1, turnNumber, first, step, status, players,
                cardDefinitions, cardInstances, stack, priority, normalDrawPerformedThisTurn, turnStartRevisions, combat, untilEndOfTurn, scheduled);
    }

    /** Marks this moment as the start of the active player's turn, for the summoning sickness rule (CR 302.6). */
    public GameState recordTurnStart() {
        Map<PlayerId, Long> starts = new HashMap<>(turnStartRevisions);
        starts.put(activePlayerId, revision);
        return new GameState(gameId, revision, turnNumber, activePlayerId, step, status, players,
                cardDefinitions, cardInstances, stack, priority, normalDrawPerformedThisTurn, starts, combat, untilEndOfTurn, scheduled);
    }

    /** Replaces the combat information; null outside combat. */
    public GameState withCombat(CombatState newCombat) {
        return new GameState(gameId, revision, turnNumber, activePlayerId, step, status, players,
                cardDefinitions, cardInstances, stack, priority, normalDrawPerformedThisTurn, turnStartRevisions, newCombat, untilEndOfTurn, scheduled);
    }

    /** Makes a permanent a copy with the given characteristics. */
    public GameState withCopy(UUID permanent, CardDefinition copied) {
        Map<UUID, CardDefinition> definitions = new HashMap<>(cardDefinitions);
        definitions.put(copied.oracleId(), copied);
        Map<UUID, CardInstance> cards = new HashMap<>(cardInstances);
        cards.put(permanent, cards.get(permanent).asCopy(copied.oracleId()));
        return new GameState(gameId, revision + 1, turnNumber, activePlayerId, step, status, players,
                definitions, cards, stack, priority, normalDrawPerformedThisTurn, turnStartRevisions, combat,
                untilEndOfTurn, scheduled);
    }

    /** Puts a new token on the battlefield of its controller. */
    public GameState withToken(CardDefinition definition, CardInstance token) {
        Map<UUID, CardDefinition> definitions = new HashMap<>(cardDefinitions);
        definitions.put(definition.oracleId(), definition);
        Map<UUID, CardInstance> cards = new HashMap<>(cardInstances);
        cards.put(token.instanceId(), token);
        Map<PlayerId, PlayerState> owners = new HashMap<>(players);
        PlayerState p = players.get(token.controllerId());
        List<UUID> battlefield = new ArrayList<>(p.battlefield());
        battlefield.add(token.instanceId());
        owners.put(p.id(), p.withZones(p.library(), p.hand(), battlefield, p.graveyard(), p.exile(), p.landPlaysThisTurn()));
        return new GameState(gameId, revision + 1, turnNumber, activePlayerId, step, status, owners,
                definitions, cards, stack, priority, normalDrawPerformedThisTurn, turnStartRevisions, combat,
                untilEndOfTurn, scheduled);
    }

    /** Shows a card as another one from now on, such as one half of a split card. It becomes itself again when it leaves its zone. */
    public GameState withCardAs(UUID cardId, CardDefinition definition) {
        Map<UUID, CardDefinition> definitions = new HashMap<>(cardDefinitions);
        definitions.put(definition.oracleId(), definition);
        Map<UUID, CardInstance> cards = new HashMap<>(cardInstances);
        cards.put(cardId, cards.get(cardId).showing(definition.oracleId()));
        return new GameState(gameId, revision + 1, turnNumber, activePlayerId, step, status, players,
                definitions, cards, stack, priority, normalDrawPerformedThisTurn, turnStartRevisions, combat,
                untilEndOfTurn, scheduled);
    }

    /** Adds a copy of a spell; its card is a token in the STACK zone, and the new stack must contain the copy. */
    public GameState withSpellCopy(CardDefinition definition, CardInstance card, List<StackObject> newStack) {
        Map<UUID, CardDefinition> definitions = new HashMap<>(cardDefinitions);
        definitions.put(card.cardDefinitionId(), definition);
        Map<UUID, CardInstance> cards = new HashMap<>(cardInstances);
        cards.put(card.instanceId(), card);
        return new GameState(gameId, revision + 1, turnNumber, activePlayerId, step, status, players,
                definitions, cards, newStack, priority, normalDrawPerformedThisTurn, turnStartRevisions, combat,
                untilEndOfTurn, scheduled);
    }

    /** Replaces what spells have set up for later. */
    /** The same game with a later revision, for a state that is used again after something has been undone. */
    public GameState withRevision(long newRevision) {
        return new GameState(gameId, newRevision, turnNumber, activePlayerId, step, status, players,
                cardDefinitions, cardInstances, stack, priority, normalDrawPerformedThisTurn, turnStartRevisions, combat,
                untilEndOfTurn, scheduled);
    }

    public GameState withScheduled(Scheduled newScheduled) {
        return new GameState(gameId, revision + 1, turnNumber, activePlayerId, step, status, players,
                cardDefinitions, cardInstances, stack, priority, normalDrawPerformedThisTurn, turnStartRevisions, combat,
                untilEndOfTurn, newScheduled);
    }

    /** Adds a continuous effect that lasts until end of turn. */
    public GameState addUntilEndOfTurn(ContinuousEffect effect) {
        List<ContinuousEffect> effects = new ArrayList<>(untilEndOfTurn);
        effects.add(effect);
        return withUntilEndOfTurn(effects);
    }

    /** Ends all "until end of turn" effects (CR 514.2). */
    public GameState endUntilEndOfTurn() {
        return untilEndOfTurn.isEmpty() ? this : withUntilEndOfTurn(List.of());
    }

    private GameState withUntilEndOfTurn(List<ContinuousEffect> effects) {
        return new GameState(gameId, revision + 1, turnNumber, activePlayerId, step, status, players,
                cardDefinitions, cardInstances, stack, priority, normalDrawPerformedThisTurn, turnStartRevisions, combat, effects, scheduled);
    }

    /** True if the permanent has been on the battlefield since its controller's most recent turn began. */
    public boolean presentSinceControllersTurnBegan(CardInstance permanent) {
        Long start = turnStartRevisions.get(permanent.controllerId());
        return start != null && permanent.battlefieldTimestamp() <= start;
    }

    private static void validateZoneIndexes(Map<PlayerId, PlayerState> players,
                                            Map<UUID, CardInstance> cards,
                                            List<StackObject> stack) {
        Map<UUID, Zone> indexed = new HashMap<>();
        for (PlayerState player : players.values()) {
            index(player.library(), Zone.LIBRARY, player.id(), cards, indexed, false);
            index(player.hand(), Zone.HAND, player.id(), cards, indexed, false);
            index(player.battlefield(), Zone.BATTLEFIELD, player.id(), cards, indexed, true);
            index(player.graveyard(), Zone.GRAVEYARD, player.id(), cards, indexed, false);
            index(player.exile(), Zone.EXILE, player.id(), cards, indexed, false);
        }
        Set<UUID> stackCardIds = new HashSet<>();
        for (StackObject object : stack) {
            if (!players.containsKey(object.controllerId())) {
                throw new IllegalArgumentException("Stack object controller is not in this game");
            }
            if (object.sourceCardInstanceId() != null && !cards.containsKey(object.sourceCardInstanceId())) {
                throw new IllegalArgumentException("Stack object references an unknown source card instance");
            }
            if (object.kind() == StackObjectKind.SPELL) {
                if (!stackCardIds.add(object.cardInstanceId())) {
                    throw new IllegalArgumentException("A card instance cannot appear twice on the stack");
                }
                CardInstance card = cards.get(object.cardInstanceId());
                if (card == null || card.zone() != Zone.STACK) {
                    throw new IllegalArgumentException("Spell stack object must reference a card in the STACK zone");
                }
            }
            // The characteristics of a copy are those of a token that only exists on the stack.
            if (object.kind() == StackObjectKind.SPELL_COPY && object.sourceCardInstanceId() != null && cards.get(object.sourceCardInstanceId()).token()
                    && cards.get(object.sourceCardInstanceId()).zone() == Zone.STACK) stackCardIds.add(object.sourceCardInstanceId());
        }
        for (CardInstance card : cards.values()) {
            if (card.zone() == Zone.STACK) {
                if (!stackCardIds.contains(card.instanceId())) {
                    throw new IllegalArgumentException("A card in STACK must have one spell stack object");
                }
                if (indexed.containsKey(card.instanceId())) {
                    throw new IllegalArgumentException("A stack card cannot also be indexed in a player zone");
                }
            } else if (indexed.get(card.instanceId()) != card.zone()) {
                throw new IllegalArgumentException("Card instance is missing from its matching zone index: " + card.instanceId());
            }
        }
        if (indexed.size() + stackCardIds.size() != cards.size()) {
            throw new IllegalArgumentException("Every card instance must occur in exactly one zone");
        }
    }

    private static void index(List<UUID> ids, Zone expectedZone, PlayerId playerId,
                              Map<UUID, CardInstance> cards, Map<UUID, Zone> indexed,
                              boolean byController) {
        for (UUID id : ids) {
            CardInstance card = cards.get(id);
            if (card == null) throw new IllegalArgumentException("Zone index references an unknown card instance");
            PlayerId expectedPlayer = byController ? card.controllerId() : card.ownerId();
            if (!playerId.equals(expectedPlayer) || card.zone() != expectedZone) {
                throw new IllegalArgumentException("Zone index does not match card owner/controller or zone");
            }
            if (indexed.putIfAbsent(id, expectedZone) != null) {
                throw new IllegalArgumentException("Card instance appears in more than one player zone");
            }
        }
    }
}
