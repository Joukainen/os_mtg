package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.security.SecureRandom;
import java.util.*;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * Drives a two-player game from one player decision to the next.
 *
 * <p>Every command returns a state in which exactly one of these holds: a player has priority,
 * {@link #pendingChoice} names a required choice, or the game is over. Pending choices are derived
 * from the state itself, so a saved state can always be resumed.
 *
 * <p>Spells are limited to what {@link SpellEngine} supports, and combat to what {@link CombatEngine} supports.
 */
public final class RulesSequencer {
    public static final int MAXIMUM_HAND_SIZE = 7;

    public enum ChoiceKind { UNTAP_ONE_LAND, DISCARD_TO_HAND_SIZE, LEGEND_RULE,
        DECLARE_ATTACKERS, DECLARE_BLOCKERS, ASSIGN_COMBAT_DAMAGE,
        SEARCH_LIBRARY,
        /**
         * Pay for the ability on top of the stack, or choose none to refuse. An option is a permanent to tap for mana,
         * or the ability's source to pay from the mana pool. The question is asked again until the cost is covered.
         */
        PAY_COST,
        /** The artifact that Copy Artifact becomes, or none. */
        COPY_ARTIFACT,
        /** What to lose to Balance; {@code DISCARD_CARDS} is also for Recall. */
        SACRIFICE_LANDS, DISCARD_CARDS, SACRIFICE_CREATURES,
        /** Cards in your graveyard to return with Recall. */
        RETURN_TO_HAND,
        /**
         * Chaos Orb and Falling Star: choose the card itself to play blackjack against the opponent, or none to play alone. The other option is
         * the player who flips: they would like to flip a real card on their own table. It is missing when the opponent has said no.
         */
        ORB_GENTLEMAN,
        /** Chaos Orb and Falling Star: choose the card itself to draw another card, or none to stand. */
        ORB_DRAW,
        /** Asks the opponent of the player who would like to flip a real card: choose the card itself to agree, or none to have a blackjack instead. */
        ORB_REAL,
        /** After flipping a real card: choose the card itself if it hit, or none if it missed. */
        ORB_HIT,
        /** Before the blackjack: the permanent that Chaos Orb is to hit, or the creatures that Falling Star is to hit. */
        ORB_AIM,
        /** The creature that a triggered ability will destroy. */
        CHOOSE_UPKEEP_TARGET,
        /** "You may": choose the source of the ability to do it, or none. */
        MAY,
        /** The target of a triggered ability of yours. */
        CHOOSE_TARGET,
        /**
         * Your triggered abilities that go on the stack at the same time, in the order they are to happen: the first one resolves first.
         * An option is the ability and not its card. Only asked if they are different.
         */
        ORDER_TRIGGERS,
        /** What to sacrifice, discard or exile as a cost. */
        CHOOSE_COST,
        /** Permanents, or cards from the zone they are listed in, for the object on top of the stack. */
        CHOOSE_PERMANENTS, CHOOSE_CARDS,
        /** All the cards, with the one that ends up on top first. */
        ORDER_CARDS,
        /** Cards that are shown to you. There is nothing to choose; answer with none to go on. */
        LOOK_AT_CARDS,
        /** One of the labels. */
        CHOOSE_OPTION,
        /** New targets for a copy of a spell, in the order of the old ones; none to keep them. */
        NEW_TARGETS,
        /** The top card of your library, to put it on the bottom, or none to leave it. */
        SCRY,
        /** A source of damage: a permanent, or a card on the stack. */
        CHOOSE_SOURCE,
        /** In the untap step: permanents that you want to stay tapped. */
        KEEP_TAPPED,
        /** In the untap step: the one permanent of this kind that untaps. */
        UNTAP_ONLY_ONE,
        /** The opening hand of a subgame. */
        KEEP_OR_MULLIGAN,
        /** After a mulligan in a subgame. The last card ends up lowest. */
        PUT_ON_BOTTOM }

    /** Ability key for "Players skip their untap steps." */
    static final String SKIP_UNTAP_STEPS = "skip_untap_steps";

    /**
     * A choice the player must make before the game continues: pick {@code minimum} to {@code maximum} of the
     * options with {@link #choose}. Two kinds need more detail and have their own command: blockers use
     * {@link #declareBlockers}, and dividing damage among several recipients uses {@link #assignCombatDamage}.
     *
     * @param labels what an option means when it is not a card
     */
    public record PendingChoice(ChoiceKind kind, PlayerId playerId, List<UUID> options, int minimum, int maximum, Map<UUID, String> labels) {
        public PendingChoice(ChoiceKind kind, PlayerId playerId, List<UUID> options, int minimum, int maximum) {
            this(kind, playerId, options, minimum, maximum, Map.of());
        }

        public PendingChoice {
            options = List.copyOf(options);
            labels = Map.copyOf(labels);
        }
    }

    /** The events of one command. Each is only looked at once when triggered abilities are found. */
    private static final class EventLog extends ArrayList<EngineEvent> {
        private static final long serialVersionUID = 1L;
        private int seen;

        private List<EngineEvent> fresh() {
            List<EngineEvent> fresh = List.copyOf(subList(seen, size()));
            seen = size();
            return fresh;
        }
    }

    private final GameEngine actions = new GameEngine();
    private final ArtifactRulesEngine artifacts = new ArtifactRulesEngine();
    private final SpellEngine spells = new SpellEngine();
    private final CombatEngine combat = new CombatEngine();
    private final PriorityRulesEngine priority = new PriorityRulesEngine();
    private final ContinuousEffectEngine layers = new ContinuousEffectEngine();
    private final StateBasedActionEngine sbas = new StateBasedActionEngine();
    private final GameSettler settler = new GameSettler(layers, sbas);
    private final Function<GameState, List<ContinuousEffect>> effects;
    private final RandomGenerator random;
    private final PausedEffects pausedEffects;
    /** Only for subgames. */
    private final GameSetup openings;

    public RulesSequencer() { this(new SecureRandom()); }

    /** @param random shuffles libraries during the game */
    public RulesSequencer(RandomGenerator random) { this(StaticEffects::collect, random); }

    public RulesSequencer(Function<GameState, List<ContinuousEffect>> effects) { this(effects, new SecureRandom()); }

    private RulesSequencer(Function<GameState, List<ContinuousEffect>> effects, RandomGenerator random) {
        this.random = Objects.requireNonNull(random, "random is required");
        pausedEffects = new PausedEffects(spells, random, this::project);
        openings = new GameSetup(random);
        Objects.requireNonNull(effects, "effects are required");
        this.effects = state -> {
            List<ContinuousEffect> all = new ArrayList<>(effects.apply(state));
            all.addAll(state.untilEndOfTurn());
            return all;
        };
    }

    /** Starts the turn sequence of a game that is waiting at the beginning of an untap step. */
    public EngineResult start(GameState state) {
        requireActive(state);
        if (state.step() != GameStep.UNTAP || state.priority().isOpen() || !state.stack().isEmpty()) {
            throw new GameRuleViolation("The sequence starts in an untap step with an empty stack and no priority");
        }
        EventLog events = new EventLog();
        return result(beginStep(state.recordTurnStart(), GameStep.UNTAP, events), events);
    }

    public EngineResult pass(GameState given, PlayerId actor) {
        GameState state = looked(given);
        PriorityRulesEngine.PassResult passed = priority.pass(state, actor);
        EventLog events = new EventLog();
        GameState next = switch (passed.outcome()) {
            case OPPONENT_RECEIVES_PRIORITY -> passed.state();
            case RESOLVE_TOP_OF_STACK -> resolveTop(passed.state(), events);
            case ADVANCE_TURN_SEQUENCE -> endStep(passed.state(), events);
        };
        return result(next, events);
    }

    /** Gives up the game at any time, or only the subgame if one is being played (CR 104.3a). */
    public EngineResult concede(GameState now, PlayerId actor) {
        requireActive(now);
        EventLog events = new EventLog();
        events.add(EngineEvent.of(EngineEvent.EventType.PLAYER_LOST, actor.value(), null));
        return result(new GameState(now.gameId(), now.revision() + 1, now.turnNumber(), now.activePlayerId(), now.step(), GameStatus.COMPLETED, now.players(),
                now.cardDefinitions(), now.cardInstances(), now.stack(), PriorityState.closed(), now.normalDrawPerformedThisTurn(), now.turnStartRevisions(),
                now.combat(), now.untilEndOfTurn(), now.scheduled()), events);
    }

    /** How many games wait for this one to finish; zero for an ordinary game. */
    public static int subgames(GameState state) { return Subgame.depth(state); }

    /** Whether the opening hands of a subgame are being settled. */
    public static boolean isOpeningSubgame(GameState state) { return Subgame.isOpening(state); }

    /** How many mulligans the player has taken while the opening hands of a subgame are being settled. */
    public static int subgameMulligans(GameState state, PlayerId player) { return Subgame.mulligans(state, player); }

    public EngineResult playLand(GameState given, PlayerId actor, UUID cardId) {
        GameState state = looked(given);
        List<UUID> limiting = pausedEffects.landLimits(state, actor);
        EngineResult played = actions.playLand(state, actor, cardId);
        if (limiting.isEmpty()) return afterAction(played, actor);
        EventLog events = new EventLog();
        events.addAll(played.events());
        return result(unlessPaused(pausedEffects.sacrificeForLand(played.state(), actor, limiting.getFirst(), events), actor, events), events);
    }

    public EngineResult activateRelicBarrier(GameState given, PlayerId actor, UUID barrierId, UUID targetId) {
        GameState state = looked(given);
        return afterAction(artifacts.activateRelicBarrier(state, project(state), actor, barrierId, targetId), actor);
    }

    /** Uses the only ability of a permanent that uses the stack; {@code targetId} is null if it has no target. */
    public EngineResult activateAbility(GameState state, PlayerId actor, UUID permanentId, UUID targetId) {
        return activateAbility(state, actor, permanentId, null, targetId);
    }

    /** @param ability the ability key; may be null if the permanent has only one such ability */
    public EngineResult activateAbility(GameState state, PlayerId actor, UUID permanentId, String ability, UUID targetId) {
        return activateAbility(state, actor, permanentId, ability, targetId == null ? List.of() : List.of(targetId), 0);
    }

    /** @param chosenX the value of X, or zero */
    public EngineResult activateAbility(GameState given, PlayerId actor, UUID permanentId, String ability, List<UUID> targets, int chosenX) {
        GameState state = looked(given);
        CardInstance permanent = state.cardInstances().get(permanentId);
        return permanent != null && state.cardDefinitions().get(permanent.cardDefinitionId()).abilities()
                .contains(ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT)
                ? activateRelicBarrier(state, actor, permanentId, targets.isEmpty() ? null : targets.getFirst())
                : afterCosts(spells.activateAbility(state, project(state), actor, permanentId, ability, targets, chosenX, random), actor);
    }

    /** An ability that makes mana resolves at once, as soon as its cost is paid (CR 605.3b). */
    private EngineResult afterCosts(EngineResult action, PlayerId actor) {
        EventLog events = new EventLog();
        events.addAll(action.events());
        GameState state = action.state();
        if (state.scheduled().paused() == null && isManaAbility(state.stack().getLast())) state = pausedEffects.resolve(state, events);
        return result(unlessPaused(state, actor, events), events);
    }

    /** Also what Guardian Angel lets a player do, which is a special action. */
    private static boolean isManaAbility(StackObject object) {
        return object.kind() == StackObjectKind.ACTIVATED_ABILITY && ActivatedAbility.isKey(object.abilityKey())
                && (ActivatedAbility.parse(object.abilityKey()).makesMana() || object.abilityKey().endsWith("@granted_target"));
    }

    /** Mana in the pool that can only be spent on some spells, such as {@code CCC} for {@code artifact}. */
    public record LimitedMana(String mana, String use) {}

    /** It is also part of the mana pool. */
    public static List<LimitedMana> limitedMana(GameState state, PlayerId player) {
        return SpellEngine.restricted(state, player).stream().map(fact -> fact.key().split(":", 3)).map(parts -> new LimitedMana(parts[1], parts[2])).toList();
    }

    /** Mana abilities of a permanent, whether or not they can be activated right now. */
    public List<ManaAbility> manaAbilities(GameState state, UUID permanentId) {
        return spells.manaAbilities(state, project(state), permanentId);
    }

    /** Mana abilities resolve immediately without using the stack (CR 605.3b). */
    public EngineResult activateManaAbility(GameState given, PlayerId actor, UUID permanentId, ManaAbility ability) {
        GameState state = looked(given);
        return afterAction(spells.activateManaAbility(state, project(state), actor, permanentId, ability), actor);
    }

    /** Everything the player with priority can tap for mana without anything else happening. Empty for anyone else. */
    public List<AutoTap.Tap> allMana(GameState state, PlayerId actor) {
        return state.status() != GameStatus.ACTIVE || state.priority().playerWithPriority().filter(actor::equals).isEmpty() ? List.of()
                : new AutoTap(spells, this::project, state, project(state), actor).everything();
    }

    /** Uses these mana abilities one after the other. */
    public EngineResult tapForMana(GameState given, PlayerId actor, List<AutoTap.Tap> taps) {
        GameState state = given;
        List<EngineEvent> events = new ArrayList<>();
        for (AutoTap.Tap tap : taps) {
            ManaAbility ability = manaAbilities(state, tap.cardId()).stream().filter(one -> one.mana().equals(tap.mana()))
                    .min(Comparator.comparing(ManaAbility::sacrifice)).orElseThrow(() -> new GameRuleViolation("The permanent cannot add this mana"));
            EngineResult made = activateManaAbility(state, actor, tap.cardId(), ability);
            events.addAll(made.events());
            state = made.state();
        }
        return new EngineResult(state, events);
    }

    /** Whether nothing has happened except that untapped permanents were tapped for mana. Only then can it be undone after something else has been done. */
    public static boolean onlyMadeMana(GameState before, EngineResult result) {
        return result.events().stream().allMatch(event -> event.type() == EngineEvent.EventType.MANA_ADDED) && result.state().stack().equals(before.stack())
                && result.state().scheduled().waiting().equals(before.scheduled().waiting()) && before.players().values().stream()
                .allMatch(player -> result.state().players().get(player.id()).battlefield().equals(player.battlefield()));
    }

    /**
     * Takes back mana that has not been spent. It is a convenience and not a rule, and nothing but the mana may have happened since.
     *
     * @param start the game before the mana was made
     * @param kept  the mana that is still made
     */
    public EngineResult undoMana(GameState state, PlayerId actor, GameState start, List<AutoTap.Tap> kept) {
        return new EngineResult(tapForMana(start, actor, kept).state().withRevision(state.revision() + 1), List.of());
    }

    /** How this permanent can make as much mana as the player with priority likes, if it can. */
    public Optional<ManaLoop> manaLoop(GameState state, PlayerId actor, UUID permanentId) { return ManaLoop.find(this, looked(state), actor, permanentId); }

    /** Plays one round of the loop until the opponent can respond. */
    public EngineResult beginRound(ManaLoop loop, GameState state, PlayerId actor) { return loop.round(this, state, actor); }

    /**
     * Repeats a round that has been played to its end.
     *
     * @param before the game before that round
     * @param after  the game after it
     * @param rounds how many more rounds to play. None are if anything but the amount of mana has changed
     */
    public GameState repeat(ManaLoop loop, GameState before, GameState after, PlayerId actor, int rounds) {
        return rounds < 1 || !loop.isSame(looked(before), after, actor) ? after : loop.repeated(after, actor, rounds);
    }

    /** What the player can take back after tapping these for mana. */
    public UndoableMana tapped(UndoableMana known, PlayerId actor, GameState before, List<AutoTap.Tap> taps, GameState after) {
        return known.tapped(actor, before, taps, after);
    }

    /** What can still be taken back after the game has gone on. */
    public UndoableMana goOn(UndoableMana known, GameState next) { return known.goOn(this, next); }

    /** Takes back the unused mana of one permanent, or of all of them if {@code cardId} is null. */
    public UndoableMana.Undone undoMana(UndoableMana known, GameState state, PlayerId actor, UUID cardId) { return known.undo(this, state, actor, cardId); }

    public EngineResult castSpell(GameState given, PlayerId actor, SpellEngine.CastRequest request) {
        GameState state = looked(given);
        EngineResult cast = spells.cast(state, project(state), actor, request);
        EventLog events = new EventLog();
        events.addAll(cast.events());
        return result(unlessPaused(cast.state(), actor, events), events);
    }

    /** One way to pay for a spell with the mana in the pool, after everything that changes its cost. */
    public Optional<ManaPool> suggestPayment(GameState state, PlayerId actor, UUID cardId, String mode, int targets, int chosenX) {
        DerivedGameState derived = project(state);
        return chosenX < 0 || chosenX > state.players().get(actor).manaPool().total() ? Optional.empty()
                : SpellEngine.suggest(SpellEngine.available(state, actor, cardId, derived),
                        SpellEngine.spellCosts(state, derived, actor, cardId, mode, targets, chosenX));
    }

    /**
     * What to tap for a spell or an ability before it is cast or activated. Nothing if the mana pool is enough, or if it cannot be paid.
     *
     * @param key the effect of a "choose one" spell or null, or the ability of a permanent
     */
    public AutoTap.Plan planPayment(GameState state, PlayerId actor, UUID cardId, String key, List<UUID> targets, int x) {
        DerivedGameState derived = project(state);
        if (x < 0 || x > 1000 || !state.cardInstances().containsKey(cardId)) return AutoTap.Plan.NONE;
        AutoTap tapper = new AutoTap(spells, this::project, state, derived, actor);
        if (isSpell(state, actor, cardId, key)) {
            return Effects.definition(state, cardId).isLand() ? AutoTap.Plan.NONE
                    : tapper.plan(SpellEngine.spellCosts(state, derived, actor, cardId, key, targets.size(), x), cardId, null, targets).orElse(AutoTap.Plan.NONE);
        }
        List<ActivatedAbility> abilities = SpellEngine.abilities(state, derived, actor, cardId).stream().filter(ability -> key == null || ability.key().equals(key)).toList();
        if (abilities.size() != 1 || AutoTap.isLeftToThePlayer(abilities.getFirst())) return AutoTap.Plan.NONE;
        ActivatedAbility ability = abilities.getFirst();
        int paidX = ability.fixedX() ? state.cardInstances().get(cardId).counters("pin") : x;
        return tapper.plan(SpellEngine.abilityCosts(state, derived, actor, cardId, ability, paidX), null, cardId, targets).orElse(AutoTap.Plan.NONE);
    }

    /** Whether the key says how the player casts a card, and not which ability of it they use. */
    private static boolean isSpell(GameState state, PlayerId actor, UUID cardId, String key) {
        PlayerState player = state.players().get(actor);
        return player.hand().contains(cardId) ? key == null || !ActivatedAbility.isKey(key)
                : player.graveyard().contains(cardId) && Casting.of(Effects.definition(state, cardId), key).filter(casting -> casting.from() == Zone.GRAVEYARD).isPresent();
    }

    /** Uses mana abilities and casts a spell with the mana. Abilities that trigger go on the stack above the spell (CR 601.2g, 603.3). */
    public EngineResult castSpell(GameState given, PlayerId actor, UUID cardId, String mode, List<UUID> targets, int x, List<AutoTap.Tap> taps) {
        return castSpell(given, actor, cardId, mode, targets, x, taps, ManaPool.empty());
    }

    /** @param keep mana in the pool that the player does not spend on this. The player decides how a cost is paid (CR 601.2h) */
    public EngineResult castSpell(GameState given, PlayerId actor, UUID cardId, String mode, List<UUID> targets, int x, List<AutoTap.Tap> taps, ManaPool keep) {
        GameState state = looked(given);
        if (state.priority().playerWithPriority().filter(actor::equals).isEmpty()) throw new GameRuleViolation("The player does not have priority");
        if (x < 0 || x > 1000) throw new GameRuleViolation("Invalid value for X");
        AutoTap.Paid paid = new AutoTap(spells, this::project, state, project(state), actor).tap(taps);
        GameState ready = setAside(paid, actor, cardId, keep);
        ManaPool payment = suggestPayment(ready, actor, cardId, mode, targets.size(), x)
                .orElseThrow(() -> new GameRuleViolation("There is not enough mana"));
        EngineResult cast = spells.cast(ready, paid.derived(), actor, new SpellEngine.CastRequest(cardId, targets.isEmpty() ? null : targets.getFirst(), x, payment,
                targets.isEmpty() ? List.of() : targets.subList(1, targets.size()), mode));
        EventLog events = new EventLog();
        events.addAll(paid.events());
        events.addAll(cast.events());
        return result(unlessPaused(putBack(cast.state(), actor, keep), actor, events), events);
    }

    /** Takes the mana that the player keeps out of the pool while something else is paid for. */
    private static GameState setAside(AutoTap.Paid paid, PlayerId actor, UUID spell, ManaPool keep) {
        if (keep.total() == 0) return paid.state();
        if (!SpellEngine.available(paid.state(), actor, spell, paid.derived()).contains(keep)) throw new GameRuleViolation("That mana is not in the mana pool");
        PlayerState player = paid.state().players().get(actor);
        return Zones.withPlayer(paid.state(), player.withManaPool(player.manaPool().minus(keep)));
    }

    private static GameState putBack(GameState state, PlayerId actor, ManaPool keep) {
        PlayerState player = state.players().get(actor);
        return keep.total() == 0 ? state : Zones.withPlayer(state, player.withManaPool(player.manaPool().plus(keep)));
    }

    /** Uses mana abilities and activates another ability with the mana. */
    public EngineResult activateAbility(GameState given, PlayerId actor, UUID permanentId, String ability, List<UUID> targets, int x, List<AutoTap.Tap> taps) {
        return activateAbility(given, actor, permanentId, ability, targets, x, taps, ManaPool.empty());
    }

    /** @param keep as for {@link #castSpell(GameState, PlayerId, UUID, String, List, int, List, ManaPool)} */
    public EngineResult activateAbility(GameState given, PlayerId actor, UUID permanentId, String ability, List<UUID> targets, int x, List<AutoTap.Tap> taps, ManaPool keep) {
        if (taps.isEmpty() && keep.total() == 0) return activateAbility(given, actor, permanentId, ability, targets, x);
        GameState state = looked(given);
        if (state.priority().playerWithPriority().filter(actor::equals).isEmpty()) throw new GameRuleViolation("The player does not have priority");
        AutoTap.Paid paid = new AutoTap(spells, this::project, state, project(state), actor).tap(taps);
        EngineResult used = spells.activateAbility(setAside(paid, actor, null, keep), paid.derived(), actor, permanentId, ability, targets, x, random);
        List<EngineEvent> events = new ArrayList<>(paid.events());
        events.addAll(used.events());
        return afterCosts(new EngineResult(putBack(used.state(), actor, keep), events), actor);
    }

    /**
     * Whether a card has the ability or the effect that a player names. Ask this before anything else is done with a name from a player, since the
     * abilities that have been read are remembered as long as the program runs.
     */
    public boolean hasAbility(GameState state, PlayerId actor, UUID cardId, String key) {
        if (!state.cardInstances().containsKey(cardId)) return false;
        Zone zone = state.players().get(actor).hand().contains(cardId) ? Zone.HAND : state.players().get(actor).graveyard().contains(cardId) ? Zone.GRAVEYARD : null;
        if (key != null && zone != null && Casting.of(Effects.definition(state, cardId), key).filter(casting -> casting.from() == zone).isPresent()) return true;
        return SpellEngine.abilities(state, project(state), actor, cardId).stream().anyMatch(ability -> ability.key().equals(key));
    }

    /** The value X must have because of the targets of a spell or ability, if they decide it. */
    public OptionalInt impliedX(GameState state, UUID cardId, String key, List<UUID> targets) {
        SpellAbility step = key != null && ActivatedAbility.isKey(key) ? ActivatedAbility.parse(key).effect()
                : SpellEngine.targetStep(Effects.definition(state, cardId), key);
        Integer x = SpellEngine.impliedX(state, project(state), step, targets);
        return x == null ? OptionalInt.empty() : OptionalInt.of(x);
    }

    /** The current characteristics of every object, with all continuous effects applied. */
    public DerivedGameState project(GameState state) {
        return layers.project(state, effects.apply(state));
    }

    /** The choice blocking the game, if any. */
    public Optional<PendingChoice> pendingChoice(GameState state) {
        if (state.status() != GameStatus.ACTIVE || state.priority().isOpen()) return Optional.empty();
        PlayerId active = state.activePlayerId();
        if (Subgame.isOpening(state)) return Optional.of(Subgame.pending(state, openings));
        if (state.scheduled().paused() != null) {
            return Optional.of(switch (state.scheduled().paused().reason()) {
                case UNTAP -> untapChoice(state);
                case ORDER_TRIGGERS -> triggerOrder(state);
                case TRIGGER_TARGET, CHOOSE_UPKEEP_TARGET -> pausedEffects.pending(state);
                default -> commanded(state, pausedEffects.pending(state));
            });
        }
        if (state.step() == GameStep.UNTAP) {
            List<UUID> lands = artifacts.tappedLands(state, active);
            return artifacts.winterOrbRestricts(state) && lands.size() > 1
                    ? Optional.of(new PendingChoice(ChoiceKind.UNTAP_ONE_LAND, active, lands, 1, 1))
                    : Optional.empty();
        }
        List<UUID> hand = state.players().get(active).hand();
        int maximum = maximumHandSize(state, active);
        if (state.step() == GameStep.CLEANUP && hand.size() > maximum) {
            return Optional.of(new PendingChoice(ChoiceKind.DISCARD_TO_HAND_SIZE, active, hand,
                    hand.size() - maximum, hand.size() - maximum));
        }
        if (state.step() == GameStep.DECLARE_ATTACKERS && state.combat() == null) {
            List<UUID> attackers = combat.possibleAttackers(state, project(state));
            return Optional.of(new PendingChoice(ChoiceKind.DECLARE_ATTACKERS, active, attackers, 0, Math.min(attackers.size(), CombatEngine.attackLimit(state, project(state)))));
        }
        if (state.step() == GameStep.DECLARE_BLOCKERS && !state.combat().blockersDeclared()) {
            List<UUID> blockers = combat.possibleBlockers(state, project(state));
            return Optional.of(new PendingChoice(ChoiceKind.DECLARE_BLOCKERS, opponentOf(state, active), blockers, 0, Math.min(blockers.size(), CombatEngine.blockLimit(state, project(state)))));
        }
        if (state.step() == GameStep.COMBAT_DAMAGE && !state.combat().damageDealt()) {
            List<CombatEngine.Division> divisions = combat.divisions(state, project(state));
            return Optional.of(new PendingChoice(ChoiceKind.ASSIGN_COMBAT_DAMAGE, divisions.getFirst().by(),
                    divisions.stream().map(division -> division.creature().instanceId()).toList(), divisions.size(), divisions.size()));
        }
        // The active player chooses first when both players have a legend-rule choice (CR 101.4).
        return legendChoices(state).stream()
                .min(Comparator.comparing((StateBasedAction.LegendRuleChoiceRequired c) -> !c.controllerId().equals(active))
                        .thenComparing(StateBasedAction.LegendRuleChoiceRequired::name))
                .map(c -> new PendingChoice(ChoiceKind.LEGEND_RULE, c.controllerId(),
                        c.permanents().stream().map(CardObjectReference::instanceId).toList(), 1, 1));
    }

    /** Word of Command: its controller also makes the choices of the other player for that spell. */
    private static PendingChoice commanded(GameState state, PendingChoice choice) {
        PlayerId controller = Command.controller(state);
        return controller == null ? choice : new PendingChoice(choice.kind(), controller, choice.options(), choice.minimum(), choice.maximum(), choice.labels());
    }

    /** Declares blockers as a map from each blocking creature to the attacker it blocks; empty for no blocks. */
    public EngineResult declareBlockers(GameState given, PlayerId actor, Map<UUID, UUID> attackerByBlocker) {
        Map<UUID, List<UUID>> blocks = new HashMap<>();
        attackerByBlocker.forEach((blocker, attacker) -> blocks.put(blocker, List.of(attacker)));
        return declareBlocks(given, actor, blocks);
    }

    /** Declares blockers when some of them may block several attackers. Naming one member of a band is enough. */
    public EngineResult declareBlocks(GameState given, PlayerId actor, Map<UUID, List<UUID>> blocks) {
        GameState state = looked(given);
        requireChoice(state, actor, ChoiceKind.DECLARE_BLOCKERS);
        return afterCombatAction(combat.declareBlockers(state, project(state), blocks, random));
    }

    /** Declares attackers, some of them in bands (CR 702.22). {@link #choose} is enough without bands. */
    public EngineResult declareAttackers(GameState given, PlayerId actor, List<UUID> attackers, List<List<UUID>> bands) {
        GameState state = looked(given);
        requireChoice(state, actor, ChoiceKind.DECLARE_ATTACKERS);
        return afterCombatAction(combat.declareAttackers(state, project(state), attackers, bands));
    }

    /** Divides the damage of each creature listed in the pending choice, as a map from recipient to amount. */
    public EngineResult assignCombatDamage(GameState given, PlayerId actor, Map<UUID, Map<UUID, Integer>> divisions) {
        GameState state = looked(given);
        requireChoice(state, actor, ChoiceKind.ASSIGN_COMBAT_DAMAGE);
        EngineResult dealt = combat.dealDamage(state, project(state), divisions);
        // The other player may have damage to divide too.
        return dealt.state().combat().damageDealt() ? afterCombatAction(dealt) : dealt;
    }

    private void requireChoice(GameState state, PlayerId actor, ChoiceKind kind) {
        PendingChoice choice = pendingChoice(state).orElseThrow(() -> new GameRuleViolation("No choice is pending"));
        if (choice.kind() != kind) throw new GameRuleViolation("The pending choice is " + choice.kind());
        if (!choice.playerId().equals(actor)) throw new GameRuleViolation("Another player must make this choice");
    }

    private EngineResult afterCombatAction(EngineResult action) {
        return afterAction(action, action.state().activePlayerId());
    }

    /** What triggers is found by comparing with how the table looked before, also for a state that did not come from {@link #start}. */
    private GameState looked(GameState state) {
        return state.scheduled().seen() != null || state.status() != GameStatus.ACTIVE ? state : TriggeredAbilities.observe(state, this::project, List.of());
    }

    /** Answers a pending choice with some of its options. */
    public EngineResult choose(GameState given, PlayerId actor, List<UUID> chosen) {
        GameState state = looked(given);
        PendingChoice choice = pendingChoice(state)
                .orElseThrow(() -> new GameRuleViolation("No choice is pending"));
        requireChoice(state, actor, choice.kind());
        if (chosen == null || chosen.size() < choice.minimum() || chosen.size() > choice.maximum() || new HashSet<>(chosen).size() != chosen.size()
                || !choice.options().containsAll(chosen)) {
            throw new GameRuleViolation("Choose " + choice.minimum() + " to " + choice.maximum() + " of the listed objects");
        }
        EventLog events = new EventLog();
        GameState next = switch (choice.kind()) {
            case SEARCH_LIBRARY, PAY_COST, COPY_ARTIFACT, SACRIFICE_LANDS, DISCARD_CARDS, SACRIFICE_CREATURES, RETURN_TO_HAND,
                 ORB_GENTLEMAN, ORB_DRAW, ORB_AIM, ORB_REAL, ORB_HIT, MAY, CHOOSE_PERMANENTS, CHOOSE_CARDS, ORDER_CARDS, LOOK_AT_CARDS, CHOOSE_OPTION, NEW_TARGETS, SCRY, CHOOSE_SOURCE ->
                    // Whoever makes mana keeps priority.
                    proceed(pausedEffects.answer(state, chosen, events), isManaAbility(state.stack().getLast()) ? actor : state.activePlayerId(), events);
            case CHOOSE_COST -> {
                GameState paid = spells.answerCost(state, project(state), chosen, events);
                if (paid.scheduled().paused() == null && isManaAbility(paid.stack().getLast())) paid = pausedEffects.resolve(paid, events);
                if (paid.scheduled().paused() == null && Command.controller(state) != null) yield proceed(pausedEffects.afterCosts(paid, events), state.activePlayerId(), events);
                yield unlessPaused(paid, actor, events);
            }
            case CHOOSE_TARGET -> {
                PlayerId receiver = state.scheduled().paused().number() == 0 ? state.activePlayerId() : opponentOf(state, state.activePlayerId());
                yield givePriority(aim(PausedEffects.resume(state), chosen.getFirst(), events), receiver, List.of(), events);
            }
            case ORDER_TRIGGERS -> {
                PlayerId receiver = state.scheduled().paused().number() == 0 ? state.activePlayerId() : opponentOf(state, state.activePlayerId());
                yield givePriority(ordered(PausedEffects.resume(state), chosen), receiver, List.of(), events);
            }
            case KEEP_OR_MULLIGAN, PUT_ON_BOTTOM -> {
                GameState dealt = Subgame.answer(state, actor, choice.kind(), chosen, openings, events);
                events.fresh();
                yield Subgame.isOpening(dealt) ? dealt : beginStep(dealt.recordTurnStart(), GameStep.UNTAP, events);
            }
            case KEEP_TAPPED, UNTAP_ONLY_ONE -> untap(keepTapped(PausedEffects.resume(state), choice, chosen), state.scheduled().paused().number() + 1, events);
            case CHOOSE_UPKEEP_TARGET -> beginUpkeep(PausedEffects.resume(state), chosen.getFirst(), events);
            case UNTAP_ONE_LAND -> beginStep(artifacts.performUntapStep(state, project(state), actor, chosen.getFirst()), GameStep.UPKEEP, events);
            case DISCARD_TO_HAND_SIZE -> finishCleanup(Zones.discard(state, actor, chosen, events), events);
            case LEGEND_RULE -> givePriority(keepLegend(state, choice, chosen.getFirst()),
                    state.activePlayerId(), List.of(), events);
            case DECLARE_ATTACKERS -> continueWith(combat.declareAttackers(state, project(state), chosen, List.of()), events);
            case DECLARE_BLOCKERS, ASSIGN_COMBAT_DAMAGE ->
                    throw new GameRuleViolation("This choice needs its own command: " + choice.kind());
        };
        return result(next, events);
    }

    /** Gives priority after something has resolved, or leaves the game waiting for the next choice. */
    private GameState unlessPaused(GameState state, PlayerId receiver, EventLog events) {
        return state.scheduled().paused() == null ? givePriority(state, receiver, List.of(), events)
                : state.next(state.players(), state.cardInstances(), state.stack(), state.step(), PriorityState.closed());
    }

    /** Goes on after an answer, also when what asked was not on the stack but part of the turn itself. */
    private GameState proceed(GameState state, PlayerId receiver, EventLog events) {
        if (state.scheduled().paused() != null) return unlessPaused(state, receiver, events);
        if (!state.scheduled().facts(TURN_IS_OVER).isEmpty()) return nextTurn(state, events);
        if (state.step() == GameStep.DECLARE_ATTACKERS && state.combat() == null) return beginAttack(state, events);
        if (state.step() == GameStep.DRAW && !state.normalDrawPerformedThisTurn()) return beginDrawStep(state, events);
        if (state.step() == GameStep.COMBAT_DAMAGE && state.combat() != null && !state.combat().damageDealt()) return beginDamage(state, events);
        return unlessPaused(state, receiver, events);
    }

    private static final String TURN_IS_OVER = "turn_is_over", SKIPS_TURN = "skips_turn", REGULAR_TURN = "kept:regular_turn";

    /**
     * Asks what permanents of the player say with an ability key that starts with the prefix, once for each. What follows the
     * prefix is steps, which are carried out at once and never wait on the stack.
     *
     * @return paused if the player has to answer something
     */
    private GameState askFirst(GameState given, String prefix, List<UUID> permanents, PlayerId player, EventLog events) {
        GameState state = given;
        for (UUID id : permanents) {
            if (state.cardInstances().get(id).zone() != Zone.BATTLEFIELD) continue;
            CardObjectReference card = state.cardInstances().get(id).objectReference();
            for (String key : project(state).characteristics(id).abilities().stream().filter(one -> one.startsWith(prefix)).sorted().toList()) {
                if (state.scheduled().facts("asked " + key).stream().anyMatch(fact -> card.equals(fact.card()))) continue;
                state = state.withScheduled(state.scheduled().with(edit -> edit.facts.add(new Scheduled.Fact("asked " + key, player, card, null, 1))));
                state = pausedEffects.now(state, id, key.substring(prefix.length()), player, events);
                if (state.scheduled().paused() != null) return state;
            }
        }
        return state;
    }

    private static GameState closed(GameState state) {
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(), PriorityState.closed());
    }

    private GameState beginAttack(GameState given, EventLog events) {
        GameState state = askFirst(given, "attack_cost:", combat.ableToAttack(given, project(given)), given.activePlayerId(), events);
        if (state.scheduled().paused() != null) return closed(state);
        return combat.possibleAttackers(state, project(state)).isEmpty()
                ? continueWith(combat.declareAttackers(state, project(state), List.of(), List.of()), events) : closed(state);
    }

    private GameState beginDrawStep(GameState given, EventLog events) {
        PlayerId active = given.activePlayerId();
        GameState state = askFirst(given, "before_draw_step:", given.players().get(active).battlefield(), active, events);
        if (state.scheduled().paused() != null) return closed(state);
        if (!state.scheduled().facts("skips_draw_step").isEmpty()) return beginStep(state, GameStep.PRECOMBAT_MAIN, events);
        events.add(EngineEvent.stepBegan(active.value(), GameStep.DRAW));
        // The trigger condition is checked as the step begins; the turn draw still happens first (CR 504.1).
        List<StackObject> triggers = artifacts.howlingMineTriggers(state, active);
        state = state.afterNormalDraw(state.players(), state.cardInstances());
        if (!triggers.isEmpty()) state = state.withScheduled(state.scheduled().with(edit -> edit.waiting.addAll(triggers)));
        return unlessPaused(pausedEffects.draw(state, active, 1, events), active, events);
    }

    private GameState beginDamage(GameState given, EventLog events) {
        GameState state = given;
        for (Scheduled.Fact martyr : given.scheduled().facts("martyr")) {
            String asked = "asked martyr " + martyr.card().instanceId() + " " + given.combat().damageStep();
            if (!state.scheduled().facts(asked).isEmpty()) continue;
            if (state.scheduled().facts().stream().noneMatch(fact -> fact.key().startsWith("asked martyr"))) state = Effects.forgetMartyred(state);
            state = state.withScheduled(state.scheduled().with(edit -> edit.facts.add(new Scheduled.Fact(asked, martyr.player(), null, null, 1))));
            state = pausedEffects.now(state, martyr.card().instanceId(), Effects.MARTYR, martyr.player(), events);
            if (state.scheduled().paused() != null) return closed(state);
        }
        return combat.divisions(state, project(state)).isEmpty() ? continueWith(combat.dealDamage(state, project(state), Map.of()), events) : closed(state);
    }

    /** Begins the next turn. A player can have a permanent that lets them skip it (Time Vault). */
    private GameState nextTurn(GameState given, EventLog events) {
        GameState state = !given.scheduled().facts(TURN_IS_OVER).isEmpty() ? given : given.withScheduled(given.scheduled().with(edit ->
                edit.facts.add(new Scheduled.Fact(TURN_IS_OVER, given.activePlayerId(), null, null, 1))));
        while (true) {
            List<PlayerId> extraTurns = state.scheduled().extraTurns();
            // Whose regular turn it was last, if that is not the turn that ends now. An extra turn does not change whose turn comes after it: a player who
            // takes one after a turn of the opponent then has the regular turn too.
            List<Scheduled.Fact> regular = state.scheduled().facts(REGULAR_TURN);
            PlayerId last = regular.isEmpty() ? state.activePlayerId() : regular.getLast().player();
            boolean extra = !extraTurns.isEmpty();
            PlayerId next = extra ? extraTurns.getFirst() : opponentOf(state, last);
            state = askFirst(state, "before_turn:", state.players().get(next).battlefield(), next, events);
            if (state.scheduled().paused() != null) return closed(state);
            boolean skips = !state.scheduled().facts(SKIPS_TURN).isEmpty();
            state = state.withScheduled(state.scheduled().with(edit -> {
                if (extra) edit.extraTurns.removeFirst();
                edit.facts.removeIf(fact -> fact.key().equals(REGULAR_TURN) || (skips ? fact.key().equals(SKIPS_TURN) : !fact.key().startsWith("kept:")));
                if (extra || skips) edit.facts.add(new Scheduled.Fact(REGULAR_TURN, extra ? last : next, null, null, 1));
            }));
            if (!skips) return beginStep(state.startNextTurn(next, state.players()), GameStep.UNTAP, events);
        }
    }

    // The untap step

    /** What must be decided before anything untaps: first what may stay tapped, and then each "can't untap more than one". */
    private List<String> untapRules(GameState state) {
        DerivedGameState derived = project(state);
        return onBattlefield(state).flatMap(card -> derived.characteristics(card.instanceId()).abilities().stream())
                .filter(key -> key.startsWith("untap_limit=")).map(key -> key.substring("untap_limit=".length())).distinct().sorted().toList();
    }

    private PendingChoice untapChoice(GameState state) {
        DerivedGameState derived = project(state);
        int rule = state.scheduled().paused().number();
        PlayerId active = state.activePlayerId();
        List<UUID> untapping = artifacts.untapping(state, derived, active);
        if (rule == 0) {
            List<UUID> options = untapping.stream().filter(id -> derived.characteristics(id).abilities().contains("may_stay_tapped")).toList();
            return new PendingChoice(ChoiceKind.KEEP_TAPPED, active, options, 0, options.size());
        }
        String filter = untapRules(state).get(rule - 1);
        List<UUID> options = untapping.stream().filter(id -> Targets.matches(filter, active, id, state, id, derived.characteristics(id))).toList();
        return new PendingChoice(ChoiceKind.UNTAP_ONLY_ONE, active, options, 1, 1);
    }

    private static GameState keepTapped(GameState state, PendingChoice choice, List<UUID> chosen) {
        GameState next = state;
        for (UUID id : choice.options()) {
            if (chosen.contains(id) == (choice.kind() == ChoiceKind.KEEP_TAPPED)) {
                next = Zones.withCard(next, next.cardInstances().get(id).withCounters(ArtifactRulesEngine.KEPT_TAPPED, 1));
            }
        }
        return next;
    }

    /** Asks the questions of the untap step from this one, and untaps when there are none left. */
    private GameState untap(GameState state, int from, EventLog events) {
        PlayerId active = state.activePlayerId();
        for (int rule = from; rule <= untapRules(state).size(); rule++) {
            GameState asking = state.withScheduled(state.scheduled().pause(Scheduled.PauseReason.UNTAP, active, rule));
            if (untapChoice(asking).options().size() > (rule == 0 ? 0 : 1)) return asking;
        }
        // Winter Orb asks last.
        if (pendingChoice(state).isPresent()) return state;
        List<UUID> lands = artifacts.tappedLands(state, active);
        UUID onlyLand = artifacts.winterOrbRestricts(state) && !lands.isEmpty() ? lands.getFirst() : null;
        return beginStep(artifacts.performUntapStep(state, project(state), active, onlyLand), GameStep.UPKEEP, events);
    }

    private static java.util.stream.Stream<CardInstance> onBattlefield(GameState state) {
        return state.cardInstances().values().stream().filter(card -> card.zone() == Zone.BATTLEFIELD);
    }

    /** Seven, unless a permanent of the player has {@code no_maximum_hand_size}, or {@code opponents_hand_size=<number>} on one that was chosen for them. That stays so when it is stolen. */
    private int maximumHandSize(GameState state, PlayerId player) {
        DerivedGameState derived = project(state);
        if (Damage.has(derived, state.players().get(player), "no_maximum_hand_size")) return Integer.MAX_VALUE;
        return onBattlefield(state).filter(card -> !card.ownerId().equals(player)).map(CardInstance::instanceId).flatMap(id -> derived.characteristics(id).abilities().stream())
                .filter(key -> key.startsWith("opponents_hand_size=")).mapToInt(key -> Integer.parseInt(key.substring("opponents_hand_size=".length())))
                .min().orElse(MAXIMUM_HAND_SIZE);
    }

    private GameState beginUpkeep(GameState state, UUID chosenCreature, EventLog events) {
        return givePriority(state, state.activePlayerId(), TriggeredAbilities.forUpkeep(state, project(state), chosenCreature), events);
    }

    private GameState continueWith(EngineResult action, EventLog events) {
        events.addAll(action.events());
        return givePriority(action.state(), action.state().activePlayerId(), List.of(), events);
    }

    private EngineResult afterAction(EngineResult action, PlayerId actor) {
        EventLog events = new EventLog();
        events.addAll(action.events());
        return result(givePriority(action.state(), actor, List.of(), events), events);
    }

    /** Enters a step, performs its turn-based actions, and stops at the next player decision. */
    private GameState beginStep(GameState before, GameStep step, EventLog events) {
        GameState previous = step == GameStep.UNTAP ? turnBegins(before) : before;
        if (step == GameStep.UNTAP && skipsUntapSteps(previous)) return beginStep(previous, GameStep.UPKEEP, events);
        GameState state = previous.next(previous.players(), previous.cardInstances(), previous.stack(), step,
                PriorityState.closed());
        PlayerId active = state.activePlayerId();
        if (step == GameStep.DRAW) return beginDrawStep(state, events);
        events.add(EngineEvent.stepBegan(active.value(), step));
        switch (step) {
            case UNTAP -> {
                return untap(UniqueEffects.phaseInBeforeUntap(state), 0, events);
            }
            case UPKEEP -> {
                state = without(state, "upkeep", active);
                List<UUID> targets = TriggeredAbilities.upkeepTargets(state, project(state));
                return targets.size() > 1
                        ? state.withScheduled(state.scheduled().pause(Scheduled.PauseReason.CHOOSE_UPKEEP_TARGET, active, 0))
                        : beginUpkeep(state, targets.isEmpty() ? null : targets.getFirst(), events);
            }
            // Combat choices with only one possible answer are made automatically.
            case DECLARE_ATTACKERS -> {
                return beginAttack(state, events);
            }
            case DECLARE_BLOCKERS -> {
                GameState fighting = combat.removeFromCombat(state, project(state));
                return combat.possibleBlockers(fighting, project(fighting)).isEmpty()
                        ? continueWith(combat.declareBlockers(fighting, project(fighting), Map.of(), random), events) : fighting;
            }
            case COMBAT_DAMAGE -> {
                GameState fighting = combat.removeFromCombat(state, project(state));
                GameState dealing = combat.beginDamageStep(fighting, project(fighting));
                return beginDamage(combat.turnUpFighters(dealing, project(dealing)), events);
            }
            case PRECOMBAT_MAIN, POSTCOMBAT_MAIN -> {
                List<StackObject> triggers = TriggeredAbilities.forMainPhase(state);
                return givePriority(state.withScheduled(state.scheduled().withoutManaFor(active)), active, triggers, events);
            }
            case CLEANUP -> {
                return pendingChoice(state).isPresent() ? state : finishCleanup(state, events);
            }
            default -> {
                return givePriority(state, active, List.of(), events);
            }
        }
    }

    /** Ends effects with this duration; {@code player} is null if it does not matter whose they are. */
    private static GameState without(GameState state, String duration, PlayerId player) {
        java.util.function.Predicate<Scheduled.Lasting> ends = effect -> effect.duration().equals(duration) && (player == null || player.equals(effect.player()));
        return state.scheduled().lasting().stream().noneMatch(ends) ? state
                : state.withScheduled(state.scheduled().with(edit -> edit.lasting.removeIf(ends)));
    }

    /** Remembers what cards ask about later: which creatures attacked last turn, and what was untapped as the turn began. */
    private GameState turnBegins(GameState state) {
        PlayerId active = state.activePlayerId();
        DerivedGameState derived = project(state);
        GameState next = state;
        List<Scheduled.Fact> facts = new ArrayList<>();
        int untappedLands = 0;
        for (UUID id : state.players().get(active).battlefield()) {
            CardInstance card = state.cardInstances().get(id);
            CardInstance shifted = card.withCounters("note:attacked_last_turn", card.counters("note:attacked")).withCounters("note:attacked", 0)
                    .withCounters("note:held", card.counters("note:held_next_turn")).withCounters("note:held_next_turn", 0);
            if (!shifted.equals(card)) next = Zones.withCard(next, shifted);
            if (card.tapped()) continue;
            if (derived.characteristics(id).isLand()) untappedLands++;
            if (derived.characteristics(id).abilities().stream().anyMatch(key -> key.contains("started_untapped"))) {
                facts.add(new Scheduled.Fact("started_untapped", active, card.objectReference(), null, 1));
            }
        }
        next = next.withScheduled(next.scheduled().with(edit -> edit.facts.removeIf(fact -> fact.key().startsWith("kept:until_turn:") && fact.player().equals(active))));
        for (UUID id : state.players().get(active).hand()) {
            CardInstance card = next.cardInstances().get(id);
            if (card.counters("note:locked") > 0) next = Zones.withCard(next, card.withCounters("note:locked", 0));
        }
        if (untappedLands > 0) facts.add(new Scheduled.Fact("untapped_lands", active, null, null, untappedLands));
        return facts.isEmpty() ? next : next.withScheduled(next.scheduled().with(edit -> edit.facts.addAll(facts)));
    }

    private static boolean skipsUntapSteps(GameState state) {
        return state.cardInstances().values().stream().anyMatch(card -> card.zone() == Zone.BATTLEFIELD
                && state.cardDefinitions().get(card.cardDefinitionId()).abilities().contains(SKIP_UNTAP_STEPS));
    }

    private GameState endStep(GameState state, EventLog events) {
        GameState ended = emptyManaPools(ManaBurn.burn(state, events));
        // After a cleanup step in which players had priority, another cleanup step begins (CR 514.3a).
        if (state.step() == GameStep.CLEANUP) return beginStep(ended, GameStep.CLEANUP, events);
        if (state.step() == GameStep.END_COMBAT) ended = without(ended.withCombat(null), "combat", null);
        if (state.step() == GameStep.UPKEEP) {
            PlayerId active = state.activePlayerId();
            ended = without(ended, "upkeep_end", active);
            if (ended.scheduled().lasting().stream().anyMatch(effect -> effect.duration().equals("next_upkeep_end") && active.equals(effect.player()))) {
                ended = ended.withScheduled(ended.scheduled().with(edit -> edit.lasting.replaceAll(effect -> !effect.duration().equals("next_upkeep_end")
                        || !active.equals(effect.player()) ? effect : new Scheduled.Lasting(effect.effect(), effect.source(), "upkeep_end", active))));
            }
        }
        return beginStep(ended, stepAfter(state), events);
    }

    /**
     * What would trigger at the beginning of the coming draw step or end step, if nothing changes before that. Empty in
     * the steps that do not come right before one of those.
     */
    List<StackObject> triggersNext(GameState state) {
        if (state.status() != GameStatus.ACTIVE || state.step() != GameStep.UPKEEP && state.step() != GameStep.POSTCOMBAT_MAIN) return List.of();
        GameStep step = stepAfter(state);
        if (step != GameStep.DRAW && step != GameStep.END_STEP) return List.of();
        GameState then = state.next(state.players(), state.cardInstances(), state.stack(), step, PriorityState.closed());
        List<StackObject> triggers = new ArrayList<>(TriggeredAbilities.atBeginningOfStep(then, project(then)));
        if (step == GameStep.DRAW) triggers.addAll(artifacts.howlingMineTriggers(then, then.activePlayerId()));
        return triggers;
    }

    private static GameStep stepAfter(GameState state) {
        // CR 103.8a: the player who plays first skips the draw step of their first turn.
        if (state.step() == GameStep.UPKEEP && state.turnNumber() == 1) return GameStep.PRECOMBAT_MAIN;
        // CR 508.8: with no attackers, the declare blockers and combat damage steps are skipped.
        if (state.step() == GameStep.DECLARE_ATTACKERS && !state.combat().attackDeclared()) return GameStep.END_COMBAT;
        // CR 510.4: first strike adds a second combat damage step.
        if (state.step() == GameStep.COMBAT_DAMAGE && state.combat().damageStep() == CombatState.DamageStep.FIRST_STRIKE) {
            return GameStep.COMBAT_DAMAGE;
        }
        return GameStep.values()[state.step().ordinal() + 1];
    }

    /** CR 514.2-514.3a. Players only get priority if a state-based action was performed or is awaiting a choice. */
    private GameState finishCleanup(GameState state, EventLog events) {
        // Damage and "until end of turn" effects end simultaneously, before state-based actions (CR 514.2).
        GameState healed = rememberActivity(removeDamage(state).endUntilEndOfTurn());
        if (!healed.scheduled().equals(healed.scheduled().endOfTurn())) healed = healed.withScheduled(healed.scheduled().endOfTurn());
        GameState observed = TriggeredAbilities.observe(healed, this::project, events.fresh());
        Settlement settlement = settle(observed, events);
        if (settlement.awaitingChoice() || settlement.state() != observed) {
            return openPriority(settlement, state.activePlayerId(), events);
        }
        GameState ended = emptyManaPools(ManaBurn.burn(observed, events));
        Map<PlayerId, PlayerState> players = new HashMap<>();
        ended.players().forEach((id, player) -> players.put(id, player.withLandPlays(0)));
        return nextTurn(ended.next(players, ended.cardInstances(), ended.stack(), ended.step(), ended.priority()), events);
    }

    /** Arboria asks what a player did in their last turn, so that is kept until their next turn ends. */
    private static GameState rememberActivity(GameState state) {
        PlayerId active = state.activePlayerId();
        boolean busy = java.util.stream.Stream.concat(state.scheduled().facts("cast").stream(), state.scheduled().facts("entered").stream())
                .anyMatch(fact -> active.equals(fact.player()));
        if (busy == state.scheduled().facts(CombatEngine.BUSY).stream().anyMatch(fact -> fact.player().equals(active))) return state;
        return state.withScheduled(state.scheduled().with(edit -> {
            edit.facts.removeIf(fact -> fact.key().equals(CombatEngine.BUSY) && fact.player().equals(active));
            if (busy) edit.facts.add(new Scheduled.Fact(CombatEngine.BUSY, active, null, null, 1));
        }));
    }

    private GameState resolveTop(GameState state, EventLog events) {
        StackObject top = state.stack().getLast();
        PlayerId active = state.activePlayerId();
        boolean ownRules = top.kind() == StackObjectKind.TRIGGERED_ABILITY && (TriggeredAbilities.resolves(top.abilityKey())
                || ArtifactRulesEngine.HOWLING_MINE.equals(top.abilityKey()))
                || ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT.equals(top.abilityKey());
        if (!ownRules) return proceed(pausedEffects.resolve(state, events), active, events);
        GameState popped = Zones.withStack(state, state.stack().subList(0, state.stack().size() - 1));
        GameState resolved;
        if (ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT.equals(top.abilityKey())) {
            resolved = artifacts.resolveTapArtifact(popped, project(popped), top);
        } else if (ArtifactRulesEngine.HOWLING_MINE.equals(top.abilityKey())) {
            resolved = popped;
            if (artifacts.howlingMineStillDraws(popped, top)) {
                // "That player" is the player whose draw step it is.
                resolved = pausedEffects.draw(popped, active, 1, events);
            }
        } else {
            resolved = TriggeredAbilities.resolve(popped, project(popped), top, events);
        }
        events.add(EngineEvent.of(EngineEvent.EventType.ABILITY_RESOLVED, top.controllerId().value(), top.sourceCardInstanceId()));
        return unlessPaused(resolved, active, events);
    }

    private record Settlement(GameState state, boolean awaitingChoice) {}

    /** Unwinds settlement when the legend rule needs an answer; it never leaves this class. */
    private static final class LegendChoicePending extends RuntimeException {
        LegendChoicePending() { super(null, null, false, false); }
    }

    /** CR 117.5: state-based actions until stable, then waiting triggers, repeated. The state must have been observed. */
    private Settlement settle(GameState state, List<EngineEvent> events) {
        List<CardObjectReference> regenerated = new ArrayList<>();
        try {
            GameState settled = settler.settle(state, effects, new StateBasedActionContext(losing(state)),
                    Destruction.replacement(regenerated),
                    choice -> { throw new LegendChoicePending(); },
                    current -> {
                        GameState healed = Destruction.used(current, regenerated);
                        regenerated.clear();
                        return TriggeredAbilities.observe(healed, this::project, List.of());
                    },
                    current -> placeTriggers(current, events));
            return new Settlement(settled, false);
        } catch (LegendChoicePending pending) {
            // The triggers still wait in the state, and are put on the stack after the choice.
            return new Settlement(state, true);
        }
    }

    /** Players who tried to draw from an empty library, or lose for another reason than life or poison. */
    private static Set<PlayerId> losing(GameState state) {
        Set<PlayerId> losing = new HashSet<>();
        state.scheduled().facts("failed_draw").forEach(fact -> losing.add(fact.player()));
        state.scheduled().facts("loses").forEach(fact -> losing.add(fact.player()));
        return losing;
    }

    /**
     * Puts waiting triggers on the stack. The active player's triggers go first, and each player chooses the order of their own (CR 603.3b).
     *
     * @return the same state if there is nothing to do; paused if a player must choose the order, or a target
     */
    private GameState placeTriggers(GameState state, List<EngineEvent> events) {
        if (state.scheduled().paused() != null) return state;
        DerivedGameState derived = project(state);
        List<StackObject> found = TriggeredAbilities.forState(state, derived);
        if (found.isEmpty() && state.scheduled().waiting().isEmpty()) return state;
        List<StackObject> waiting = new ArrayList<>(state.scheduled().waiting());
        waiting.addAll(found);
        waiting.sort(Comparator.comparing(trigger -> !trigger.controllerId().equals(state.activePlayerId())));
        GameState next = state.withScheduled(state.scheduled().with(edit -> {
            edit.waiting.clear();
            edit.waiting.addAll(waiting);
        }));
        while (!next.scheduled().waiting().isEmpty()) {
            StackObject trigger = next.scheduled().waiting().getFirst();
            if (needsOrder(next, derived)) return next.withScheduled(next.scheduled().pause(Scheduled.PauseReason.ORDER_TRIGGERS, trigger.controllerId(), 0));
            List<SpellAbility> steps = Effects.steps(next, trigger);
            if (steps.isEmpty() || !trigger.targets().isEmpty() || !SpellAbility.target(steps).targeted()) {
                next = place(next, trigger, events);
                continue;
            }
            List<UUID> targets = spells.triggerTargets(next, derived, trigger);
            if (targets.size() > 1) return next.withScheduled(next.scheduled().pause(Scheduled.PauseReason.TRIGGER_TARGET, trigger.controllerId(), 0));
            // Without a legal target the ability is removed (CR 603.3d).
            next = targets.isEmpty() ? next.withScheduled(next.scheduled().with(edit -> edit.waiting.removeFirst())) : aim(next, targets.getFirst(), events);
        }
        return next;
    }

    /** On a trigger whose place among the others has been chosen. */
    private static final String ORDERED = "ordered";

    /** The waiting triggers of the player whose turn it is to put theirs on the stack, without those that have no legal target (CR 603.3d). */
    private List<StackObject> together(GameState state, DerivedGameState derived) {
        PlayerId player = state.scheduled().waiting().getFirst().controllerId();
        return state.scheduled().waiting().stream().filter(trigger -> trigger.controllerId().equals(player)).filter(trigger -> {
            List<SpellAbility> steps = Effects.steps(state, trigger);
            return steps.isEmpty() || !trigger.targets().isEmpty() || !SpellAbility.target(steps).targeted() || !spells.triggerTargets(state, derived, trigger).isEmpty();
        }).toList();
    }

    /** The same ability of two cards with the same name does the same in any order. */
    private boolean needsOrder(GameState state, DerivedGameState derived) {
        List<StackObject> triggers = together(state, derived);
        return triggers.stream().anyMatch(trigger -> !trigger.memory().numbers().containsKey(ORDERED))
                && triggers.stream().map(trigger -> List.of(sourceName(state, trigger), trigger.abilityKey())).distinct().count() > 1;
    }

    private static String sourceName(GameState state, StackObject trigger) {
        UUID source = Amounts.source(trigger);
        return source == null || !state.cardInstances().containsKey(source) ? "" : Effects.definition(state, source).name();
    }

    private PendingChoice triggerOrder(GameState state) {
        // What is placed last resolves first.
        List<StackObject> triggers = together(state, project(state)).reversed();
        Map<UUID, String> labels = new HashMap<>();
        for (StackObject trigger : triggers) labels.put(trigger.objectId(), TriggeredAbilities.text(state, trigger));
        return new PendingChoice(ChoiceKind.ORDER_TRIGGERS, state.scheduled().paused().playerId(), triggers.stream().map(StackObject::objectId).toList(),
                triggers.size(), triggers.size(), labels);
    }

    /** @param chosen the triggers in the order they are to resolve */
    private static GameState ordered(GameState state, List<UUID> chosen) {
        return state.withScheduled(state.scheduled().with(edit -> {
            List<StackObject> placed = new ArrayList<>();
            for (UUID id : chosen.reversed()) {
                StackObject trigger = edit.waiting.stream().filter(one -> one.objectId().equals(id)).findFirst().orElseThrow();
                edit.waiting.remove(trigger);
                placed.add(trigger.withMemory(trigger.memory().with(ORDERED, 1)));
            }
            edit.waiting.addAll(0, placed);
        }));
    }

    /** Gives the first waiting trigger its target. */
    private GameState aim(GameState state, UUID target, List<EngineEvent> events) {
        StackObject trigger = state.scheduled().waiting().getFirst();
        return place(state, trigger.withTargets(List.of(spells.findTarget(state, project(state), trigger, target).orElseThrow())), events);
    }

    private static GameState place(GameState state, StackObject trigger, List<EngineEvent> events) {
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(trigger);
        events.add(EngineEvent.of(EngineEvent.EventType.ABILITY_TRIGGERED, trigger.controllerId().value(), Amounts.source(trigger)));
        return Zones.withStack(state.withScheduled(state.scheduled().with(edit -> edit.waiting.removeFirst())), stack);
    }

    /** Puts waiting triggers on the stack and gives priority. */
    private GameState givePriority(GameState state, PlayerId receiver, List<StackObject> stepTriggers, EventLog events) {
        GameState next = TriggeredAbilities.observe(state, this::project, events.fresh());
        if (!stepTriggers.isEmpty()) next = next.withScheduled(next.scheduled().with(edit -> edit.waiting.addAll(stepTriggers)));
        return openPriority(settle(rememberSources(next), events), receiver, events);
    }

    private GameState openPriority(Settlement settlement, PlayerId receiver, List<EngineEvent> events) {
        GameState state = settlement.state();
        boolean over = state.status() != GameStatus.ACTIVE;
        if (over) {
            Set<PlayerId> losing = losing(state);
            state.players().values().stream()
                    .filter(p -> p.lifeTotal() <= 0 && !StateBasedActionEngine.survivesWithoutLife(state, p) || p.poisonCounters() >= 10 || losing.contains(p.id()))
                    .forEach(p -> events.add(EngineEvent.of(EngineEvent.EventType.PLAYER_LOST, p.id().value(), null)));
        }
        Scheduled.Pause paused = state.scheduled().paused();
        GameState next = paused == null || over ? state : state.withScheduled(state.scheduled()
                .pause(paused.reason(), paused.playerId(), receiver.equals(state.activePlayerId()) ? 0 : 1));
        return next.next(next.players(), next.cardInstances(), next.stack(), next.step(),
                over || paused != null || settlement.awaitingChoice() ? PriorityState.closed() : PriorityState.forPlayer(receiver));
    }

    /** Records each source's current state so it survives as last known information (CR 608.2h). */
    private static GameState rememberSources(GameState state) {
        List<StackObject> stack = state.stack().stream().map(object -> {
            if (object.source() == null) return object;
            CardInstance source = state.cardInstances().get(object.source().object().instanceId());
            boolean present = source != null && source.matches(object.source().object());
            return !present || source.tapped() == object.source().tapped() ? object
                    : object.withSource(new StackObject.SourceSnapshot(source.objectReference(), source.tapped()));
        }).toList();
        return stack.equals(state.stack()) ? state
                : state.next(state.players(), state.cardInstances(), stack, state.step(), state.priority());
    }

    private List<StateBasedAction.LegendRuleChoiceRequired> legendChoices(GameState state) {
        return sbas.evaluate(state, project(state), StateBasedActionContext.empty()).stream()
                .filter(StateBasedAction.LegendRuleChoiceRequired.class::isInstance)
                .map(StateBasedAction.LegendRuleChoiceRequired.class::cast)
                .toList();
    }

    private GameState keepLegend(GameState state, PendingChoice choice, UUID kept) {
        List<StateBasedAction> batch = choice.options().stream()
                .filter(id -> !id.equals(kept))
                .<StateBasedAction>map(id -> new StateBasedAction.PutPermanentIntoGraveyard(
                        state.cardInstances().get(id).objectReference(), "704.5j"))
                .toList();
        return sbas.apply(state, batch, null);
    }

    private static GameState removeDamage(GameState state) {
        if (state.cardInstances().values().stream().allMatch(c -> c.markedDamage() == 0)) return state;
        Map<UUID, CardInstance> cards = new HashMap<>();
        state.cardInstances().forEach((id, card) -> cards.put(id, card.withMarkedDamage(0)));
        return state.next(state.players(), cards, state.stack(), state.step(), state.priority());
    }

    private static GameState emptyManaPools(GameState state) {
        Map<PlayerId, PlayerState> players = new HashMap<>();
        state.players().forEach((id, player) -> players.put(id, player.withManaPool(ManaPool.empty())));
        GameState empty = state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
        return state.scheduled().facts().stream().noneMatch(fact -> fact.key().startsWith("restricted:")) ? empty
                : empty.withScheduled(empty.scheduled().with(edit -> edit.facts.removeIf(fact -> fact.key().startsWith("restricted:"))));
    }

    private static PlayerId opponentOf(GameState state, PlayerId player) {
        return state.players().keySet().stream().filter(id -> !id.equals(player)).findFirst().orElseThrow();
    }

    private static void requireActive(GameState state) {
        if (state.status() != GameStatus.ACTIVE) throw new GameRuleViolation("The game is not active");
    }

    private EngineResult result(GameState state, EventLog events) {
        // Something can happen before a choice in the middle of an effect. What triggers then waits until it is finished.
        List<EngineEvent> fresh = events.fresh();
        if (state.status() != GameStatus.ACTIVE && state.scheduled().outer() != null) {
            GameState outer = Subgame.end(state, random, events);
            // Nothing that happened in the subgame triggers anything outside it.
            events.fresh();
            return result(proceed(pausedEffects.afterSubgame(outer, events), outer.activePlayerId(), events), events);
        }
        if (state.status() != GameStatus.ACTIVE || state.priority().isOpen()) return new EngineResult(state, events);
        GameState waiting = TriggeredAbilities.observe(state, this::project, fresh);
        if (waiting.scheduled().paused() == null || waiting.scheduled().paused().reason() != Scheduled.PauseReason.SUBGAME) return new EngineResult(waiting, events);
        return new EngineResult(Subgame.begin(waiting, openings, events), events);
    }
}
