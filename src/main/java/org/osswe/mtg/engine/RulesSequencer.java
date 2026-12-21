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
        /** Chaos Orb: choose the orb to play blackjack against the opponent, which both must agree to, or none to play alone. */
        ORB_GENTLEMAN,
        /** Chaos Orb: choose the orb to draw another card, or none to stand. */
        ORB_DRAW,
        /** Chaos Orb: the permanent that is hit. */
        ORB_HIT,
        /** The creature that a triggered ability will destroy. */
        CHOOSE_UPKEEP_TARGET }

    /** Ability key for "Players skip their untap steps." */
    static final String SKIP_UNTAP_STEPS = "skip_untap_steps";

    /**
     * A choice the player must make before the game continues: pick {@code minimum} to {@code maximum} of the
     * options with {@link #choose}. Two kinds need more detail and have their own command: blockers use
     * {@link #declareBlockers}, and dividing damage among several recipients uses {@link #assignCombatDamage}.
     */
    public record PendingChoice(ChoiceKind kind, PlayerId playerId, List<UUID> options, int minimum, int maximum) {
        public PendingChoice { options = List.copyOf(options); }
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

    public RulesSequencer() { this(new SecureRandom()); }

    /** @param random shuffles libraries during the game */
    public RulesSequencer(RandomGenerator random) { this(StaticEffects::collect, random); }

    public RulesSequencer(Function<GameState, List<ContinuousEffect>> effects) { this(effects, new SecureRandom()); }

    private RulesSequencer(Function<GameState, List<ContinuousEffect>> effects, RandomGenerator random) {
        this.random = Objects.requireNonNull(random, "random is required");
        pausedEffects = new PausedEffects(spells, random, this::project);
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
        List<EngineEvent> events = new ArrayList<>();
        return result(beginStep(state.recordTurnStart(), GameStep.UNTAP, events), events);
    }

    public EngineResult pass(GameState state, PlayerId actor) {
        PriorityRulesEngine.PassResult passed = priority.pass(state, actor);
        List<EngineEvent> events = new ArrayList<>();
        GameState next = switch (passed.outcome()) {
            case OPPONENT_RECEIVES_PRIORITY -> passed.state();
            case RESOLVE_TOP_OF_STACK -> resolveTop(passed.state(), events);
            case ADVANCE_TURN_SEQUENCE -> endStep(passed.state(), events);
        };
        return result(next, events);
    }

    public EngineResult playLand(GameState state, PlayerId actor, UUID cardId) {
        return afterAction(actions.playLand(state, actor, cardId), actor);
    }

    public EngineResult activateRelicBarrier(GameState state, PlayerId actor, UUID barrierId, UUID targetId) {
        return afterAction(artifacts.activateRelicBarrier(state, project(state), actor, barrierId, targetId), actor);
    }

    /** Uses the only ability of a permanent that uses the stack; {@code targetId} is null if it has no target. */
    public EngineResult activateAbility(GameState state, PlayerId actor, UUID permanentId, UUID targetId) {
        return activateAbility(state, actor, permanentId, null, targetId);
    }

    /** @param ability the ability key; may be null if the permanent has only one such ability */
    public EngineResult activateAbility(GameState state, PlayerId actor, UUID permanentId, String ability, UUID targetId) {
        CardInstance permanent = state.cardInstances().get(permanentId);
        return permanent != null && state.cardDefinitions().get(permanent.cardDefinitionId()).abilities()
                .contains(ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT)
                ? activateRelicBarrier(state, actor, permanentId, targetId)
                : afterAction(spells.activateAbility(state, project(state), actor, permanentId, ability, targetId), actor);
    }

    /** Mana abilities of a permanent, whether or not they can be activated right now. */
    public List<ManaAbility> manaAbilities(GameState state, UUID permanentId) {
        return spells.manaAbilities(state, project(state), permanentId);
    }

    /** Mana abilities resolve immediately without using the stack (CR 605.3b). */
    public EngineResult activateManaAbility(GameState state, PlayerId actor, UUID permanentId, ManaAbility ability) {
        return afterAction(spells.activateManaAbility(state, project(state), actor, permanentId, ability), actor);
    }

    public EngineResult castSpell(GameState state, PlayerId actor, SpellEngine.CastRequest request) {
        return afterAction(spells.cast(state, project(state), actor, request), actor);
    }

    /** The current characteristics of every object, with all continuous effects applied. */
    public DerivedGameState project(GameState state) {
        return layers.project(state, effects.apply(state));
    }

    /** The choice blocking the game, if any. */
    public Optional<PendingChoice> pendingChoice(GameState state) {
        if (state.status() != GameStatus.ACTIVE || state.priority().isOpen()) return Optional.empty();
        PlayerId active = state.activePlayerId();
        if (state.scheduled().paused() != null) return Optional.of(pausedEffects.pending(state));
        if (state.step() == GameStep.UNTAP) {
            List<UUID> lands = artifacts.tappedLands(state, active);
            return artifacts.winterOrbRestricts(state) && lands.size() > 1
                    ? Optional.of(new PendingChoice(ChoiceKind.UNTAP_ONE_LAND, active, lands, 1, 1))
                    : Optional.empty();
        }
        List<UUID> hand = state.players().get(active).hand();
        if (state.step() == GameStep.CLEANUP && hand.size() > MAXIMUM_HAND_SIZE) {
            return Optional.of(new PendingChoice(ChoiceKind.DISCARD_TO_HAND_SIZE, active, hand,
                    hand.size() - MAXIMUM_HAND_SIZE, hand.size() - MAXIMUM_HAND_SIZE));
        }
        if (state.step() == GameStep.DECLARE_ATTACKERS && state.combat() == null) {
            List<UUID> attackers = combat.possibleAttackers(state, project(state));
            return Optional.of(new PendingChoice(ChoiceKind.DECLARE_ATTACKERS, active, attackers, 0, attackers.size()));
        }
        if (state.step() == GameStep.DECLARE_BLOCKERS && !state.combat().blockersDeclared()) {
            List<UUID> blockers = combat.possibleBlockers(state, project(state));
            return Optional.of(new PendingChoice(ChoiceKind.DECLARE_BLOCKERS, opponentOf(state, active), blockers, 0, blockers.size()));
        }
        if (state.step() == GameStep.COMBAT_DAMAGE && !state.combat().damageDealt()) {
            List<UUID> attackers = combat.attackersNeedingDivision(state, project(state));
            return Optional.of(new PendingChoice(ChoiceKind.ASSIGN_COMBAT_DAMAGE, active, attackers, attackers.size(), attackers.size()));
        }
        // The active player chooses first when both players have a legend-rule choice (CR 101.4).
        return legendChoices(state).stream()
                .min(Comparator.comparing((StateBasedAction.LegendRuleChoiceRequired c) -> !c.controllerId().equals(active))
                        .thenComparing(StateBasedAction.LegendRuleChoiceRequired::name))
                .map(c -> new PendingChoice(ChoiceKind.LEGEND_RULE, c.controllerId(),
                        c.permanents().stream().map(CardObjectReference::instanceId).toList(), 1, 1));
    }

    /** Declares blockers as a map from each blocking creature to the attacker it blocks; empty for no blocks. */
    public EngineResult declareBlockers(GameState state, PlayerId actor, Map<UUID, UUID> attackerByBlocker) {
        requireChoice(state, actor, ChoiceKind.DECLARE_BLOCKERS);
        return afterCombatAction(combat.declareBlockers(state, project(state), attackerByBlocker));
    }

    /** Divides the damage of each attacker listed in the pending choice, as a map from recipient to amount. */
    public EngineResult assignCombatDamage(GameState state, PlayerId actor, Map<UUID, Map<UUID, Integer>> divisions) {
        requireChoice(state, actor, ChoiceKind.ASSIGN_COMBAT_DAMAGE);
        return afterCombatAction(combat.dealDamage(state, project(state), divisions));
    }

    private void requireChoice(GameState state, PlayerId actor, ChoiceKind kind) {
        PendingChoice choice = pendingChoice(state).orElseThrow(() -> new GameRuleViolation("No choice is pending"));
        if (choice.kind() != kind) throw new GameRuleViolation("The pending choice is " + choice.kind());
        if (!choice.playerId().equals(actor)) throw new GameRuleViolation("Another player must make this choice");
    }

    private EngineResult afterCombatAction(EngineResult action) {
        return afterAction(action, action.state().activePlayerId());
    }

    /** Answers a pending choice with some of its options. */
    public EngineResult choose(GameState state, PlayerId actor, List<UUID> chosen) {
        PendingChoice choice = pendingChoice(state)
                .orElseThrow(() -> new GameRuleViolation("No choice is pending"));
        requireChoice(state, actor, choice.kind());
        if (chosen == null || chosen.size() < choice.minimum() || chosen.size() > choice.maximum() || new HashSet<>(chosen).size() != chosen.size()
                || !choice.options().containsAll(chosen)) {
            throw new GameRuleViolation("Choose " + choice.minimum() + " to " + choice.maximum() + " of the listed objects");
        }
        List<EngineEvent> events = new ArrayList<>();
        GameState next = switch (choice.kind()) {
            case SEARCH_LIBRARY, PAY_COST, COPY_ARTIFACT, SACRIFICE_LANDS, DISCARD_CARDS, SACRIFICE_CREATURES, RETURN_TO_HAND,
                 ORB_GENTLEMAN, ORB_DRAW, ORB_HIT ->
                    unlessPaused(pausedEffects.answer(state, chosen, events), events);
            case CHOOSE_UPKEEP_TARGET -> beginUpkeep(PausedEffects.resume(state), chosen.getFirst(), events);
            case UNTAP_ONE_LAND -> beginStep(artifacts.performUntapStep(state, actor, chosen.getFirst()),
                    GameStep.UPKEEP, events);
            case DISCARD_TO_HAND_SIZE -> finishCleanup(Zones.discard(state, actor, chosen, events), events);
            case LEGEND_RULE -> givePriority(keepLegend(state, choice, chosen.getFirst()),
                    state.activePlayerId(), List.of(), Set.of(), events);
            case DECLARE_ATTACKERS -> continueWith(combat.declareAttackers(state, project(state), chosen), events);
            case DECLARE_BLOCKERS, ASSIGN_COMBAT_DAMAGE ->
                    throw new GameRuleViolation("This choice needs its own command: " + choice.kind());
        };
        return result(next, events);
    }

    /** Gives priority after something has resolved, or leaves the game waiting for the next choice. */
    private GameState unlessPaused(GameState state, List<EngineEvent> events) {
        return state.scheduled().paused() != null ? state : givePriority(state, state.activePlayerId(), List.of(), Set.of(), events);
    }

    private GameState beginUpkeep(GameState state, UUID chosenCreature, List<EngineEvent> events) {
        return givePriority(state, state.activePlayerId(), TriggeredAbilities.forUpkeep(state, project(state), chosenCreature),
                Set.of(), events);
    }

    private GameState continueWith(EngineResult action, List<EngineEvent> events) {
        events.addAll(action.events());
        return givePriority(action.state(), action.state().activePlayerId(), List.of(), Set.of(), events);
    }

    private EngineResult afterAction(EngineResult action, PlayerId actor) {
        List<EngineEvent> events = new ArrayList<>(action.events());
        return result(givePriority(action.state(), actor, List.of(), Set.of(), events), events);
    }

    /** Enters a step, performs its turn-based actions, and stops at the next player decision. */
    private GameState beginStep(GameState previous, GameStep step, List<EngineEvent> events) {
        if (step == GameStep.UNTAP && skipsUntapSteps(previous)) return beginStep(previous, GameStep.UPKEEP, events);
        GameState state = previous.next(previous.players(), previous.cardInstances(), previous.stack(), step,
                PriorityState.closed());
        PlayerId active = state.activePlayerId();
        events.add(EngineEvent.stepBegan(active.value(), step));
        switch (step) {
            case UNTAP -> {
                if (pendingChoice(state).isPresent()) return state;
                List<UUID> lands = artifacts.tappedLands(state, active);
                UUID onlyLand = artifacts.winterOrbRestricts(state) && !lands.isEmpty() ? lands.getFirst() : null;
                return beginStep(artifacts.performUntapStep(state, active, onlyLand), GameStep.UPKEEP, events);
            }
            case UPKEEP -> {
                List<UUID> targets = TriggeredAbilities.upkeepTargets(state, project(state));
                return targets.size() > 1
                        ? state.withScheduled(state.scheduled().pause(Scheduled.PauseReason.CHOOSE_UPKEEP_TARGET, active, 0))
                        : beginUpkeep(state, targets.isEmpty() ? null : targets.getFirst(), events);
            }
            case DRAW -> {
                // The trigger condition is checked as the step begins; the turn draw still happens first (CR 504.1).
                List<StackObject> triggers = artifacts.howlingMineTriggers(state, active);
                EngineResult draw = actions.drawForTurn(state, active);
                events.addAll(draw.events());
                return givePriority(draw.state(), active, triggers, failedDraws(draw), events);
            }
            // Combat choices with only one possible answer are made automatically.
            case DECLARE_ATTACKERS -> {
                return combat.possibleAttackers(state, project(state)).isEmpty()
                        ? continueWith(combat.declareAttackers(state, project(state), List.of()), events) : state;
            }
            case DECLARE_BLOCKERS -> {
                GameState fighting = combat.removeFromCombat(state, project(state));
                return combat.possibleBlockers(fighting, project(fighting)).isEmpty()
                        ? continueWith(combat.declareBlockers(fighting, project(fighting), Map.of()), events) : fighting;
            }
            case COMBAT_DAMAGE -> {
                GameState fighting = combat.removeFromCombat(state, project(state));
                GameState begun = combat.beginDamageStep(fighting, project(fighting));
                return combat.attackersNeedingDivision(begun, project(begun)).isEmpty()
                        ? continueWith(combat.dealDamage(begun, project(begun), Map.of()), events) : begun;
            }
            case PRECOMBAT_MAIN, POSTCOMBAT_MAIN -> {
                List<StackObject> triggers = TriggeredAbilities.forMainPhase(state);
                return givePriority(state.withScheduled(state.scheduled().withoutManaFor(active)), active, triggers, Set.of(), events);
            }
            case CLEANUP -> {
                return pendingChoice(state).isPresent() ? state : finishCleanup(state, events);
            }
            default -> {
                return givePriority(state, active, List.of(), Set.of(), events);
            }
        }
    }

    private static boolean skipsUntapSteps(GameState state) {
        return state.cardInstances().values().stream().anyMatch(card -> card.zone() == Zone.BATTLEFIELD
                && state.cardDefinitions().get(card.cardDefinitionId()).abilities().contains(SKIP_UNTAP_STEPS));
    }

    private GameState endStep(GameState state, List<EngineEvent> events) {
        GameState ended = emptyManaPools(state);
        // After a cleanup step in which players had priority, another cleanup step begins (CR 514.3a).
        if (state.step() == GameStep.CLEANUP) return beginStep(ended, GameStep.CLEANUP, events);
        if (state.step() == GameStep.END_COMBAT) ended = ended.withCombat(null);
        return beginStep(ended, stepAfter(state), events);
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
    private GameState finishCleanup(GameState state, List<EngineEvent> events) {
        // Damage and "until end of turn" effects end simultaneously, before state-based actions (CR 514.2).
        GameState healed = removeDamage(state).endUntilEndOfTurn();
        if (!healed.scheduled().equals(healed.scheduled().endOfTurn())) healed = healed.withScheduled(healed.scheduled().endOfTurn());
        Settlement settlement = settle(healed, List.of(), Set.of());
        if (settlement.awaitingChoice() || settlement.state() != healed) {
            return openPriority(settlement, state.activePlayerId(), Set.of(), events);
        }
        GameState ended = emptyManaPools(healed);
        Map<PlayerId, PlayerState> players = new HashMap<>();
        ended.players().forEach((id, player) -> players.put(id, player.withLandPlays(0)));
        List<PlayerId> extraTurns = ended.scheduled().extraTurns();
        if (extraTurns.isEmpty()) return beginStep(ended.startNextTurn(opponentOf(ended, ended.activePlayerId()), players), GameStep.UNTAP, events);
        // Players can only give themselves extra turns in their own turn, so the opponent is still next afterwards.
        return beginStep(ended.withScheduled(ended.scheduled().withoutNextExtraTurn()).startNextTurn(extraTurns.getFirst(), players),
                GameStep.UNTAP, events);
    }

    private GameState resolveTop(GameState state, List<EngineEvent> events) {
        StackObject top = state.stack().getLast();
        if (top.kind() == StackObjectKind.SPELL) {
            EngineResult spell = spells.resolve(state, project(state), top, random);
            events.addAll(spell.events());
            if (spell.state().scheduled().paused() != null) return unlessPaused(pausedEffects.advance(spell.state(), events), events);
            return givePriority(spell.state(), state.activePlayerId(), List.of(), failedDraws(spell), events);
        }
        Optional<PlayerId> payer = TriggeredAbilities.asksForPayment(top.abilityKey()) ? PausedEffects.payer(state, top) : Optional.empty();
        if (payer.isPresent()) {
            GameState paying = state.withScheduled(state.scheduled().pause(Scheduled.PauseReason.PAY, payer.get(), 0));
            return unlessPaused(pausedEffects.advance(paying, events), events);
        }
        if (PausedEffects.flips(state, top)) {
            return state.withScheduled(state.scheduled().pause(Scheduled.PauseReason.ORB_GENTLEMAN, top.controllerId(), 0));
        }
        GameState popped = state.next(state.players(), state.cardInstances(),
                state.stack().subList(0, state.stack().size() - 1), state.step(), state.priority());
        PlayerId active = state.activePlayerId();
        Set<PlayerId> failedDraws = Set.of();
        GameState resolved;
        if (ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT.equals(top.abilityKey())) {
            resolved = artifacts.resolveTapArtifact(popped, project(popped), top);
        } else if (ArtifactRulesEngine.HOWLING_MINE.equals(top.abilityKey()) && top.source() != null) {
            resolved = popped;
            if (artifacts.howlingMineStillDraws(popped, top)) {
                // "That player" is the player whose draw step it is.
                EngineResult draw = actions.drawCard(popped, active);
                events.addAll(draw.events());
                failedDraws = failedDraws(draw);
                resolved = draw.state();
            }
        } else if (ActivatedAbility.isKey(top.abilityKey())) {
            EngineResult ability = spells.resolveAbility(popped, project(popped), top, random);
            events.addAll(ability.events());
            failedDraws = failedDraws(ability);
            resolved = ability.state();
        } else if (TriggeredAbilities.resolves(top.abilityKey())) {
            resolved = TriggeredAbilities.resolve(popped, project(popped), top, events);
        } else if (TriggeredAbilities.asksForPayment(top.abilityKey())) {
            // Its source is gone, so there is nothing to pay for.
            resolved = popped;
        } else {
            throw new GameRuleViolation("Resolving this stack object is not supported yet: " + top.kind());
        }
        events.add(EngineEvent.of(EngineEvent.EventType.ABILITY_RESOLVED, top.controllerId().value(), top.sourceCardInstanceId()));
        return givePriority(resolved, active, List.of(), failedDraws, events);
    }

    private record Settlement(GameState state, boolean awaitingChoice) {}

    /** Unwinds settlement when the legend rule needs an answer; it never leaves this class. */
    private static final class LegendChoicePending extends RuntimeException {
        LegendChoicePending() { super(null, null, false, false); }
    }

    /** CR 117.5: state-based actions until stable, then waiting triggers, repeated. */
    private Settlement settle(GameState state, List<StackObject> waitingTriggers, Set<PlayerId> failedDraws) {
        Deque<StackObject> waiting = new ArrayDeque<>(waitingTriggers);
        List<CardObjectReference> regenerated = new ArrayList<>();
        try {
            GameState settled = settler.settle(state, effects, new StateBasedActionContext(failedDraws),
                    Destruction.replacement(regenerated),
                    choice -> { throw new LegendChoicePending(); },
                    current -> {
                        if (waiting.isEmpty()) return current;
                        List<StackObject> stack = new ArrayList<>(current.stack());
                        stack.addAll(waiting);
                        waiting.clear();
                        return current.next(current.players(), current.cardInstances(), stack, current.step(), current.priority());
                    });
            return new Settlement(Destruction.used(settled, regenerated), false);
        } catch (LegendChoicePending pending) {
            // Triggers come from drawing cards, making mana or a new step, which cannot itself create a legend-rule conflict.
            // Abilities that trigger on the state of the table do so again after the choice.
            if (!waitingTriggers.stream().allMatch(TriggeredAbilities::isStateTrigger)) throw new IllegalStateException("Legend-rule choice would lose waiting triggers");
            return new Settlement(state, true);
        }
    }

    /**
     * Puts waiting triggers on the stack and gives priority. The active player's triggers go first (CR 603.3b).
     * A player with several different triggers at once cannot choose their order yet; the order is always the same.
     */
    private GameState givePriority(GameState state, PlayerId receiver, List<StackObject> stepTriggers,
                                   Set<PlayerId> failedDraws, List<EngineEvent> events) {
        List<StackObject> triggers = new ArrayList<>(stepTriggers);
        triggers.addAll(TriggeredAbilities.forEvents(state, events));
        triggers.addAll(TriggeredAbilities.forState(state, project(state)));
        triggers.sort(Comparator.comparing(trigger -> !trigger.controllerId().equals(state.activePlayerId())));
        Settlement settlement = settle(rememberSources(state), triggers, failedDraws);
        if (settlement.state().status() == GameStatus.ACTIVE) {
            triggers.forEach(t -> events.add(EngineEvent.of(EngineEvent.EventType.ABILITY_TRIGGERED,
                    t.controllerId().value(), t.sourceCardInstanceId())));
        }
        return openPriority(settlement, receiver, failedDraws, events);
    }

    private GameState openPriority(Settlement settlement, PlayerId receiver, Set<PlayerId> failedDraws,
                                   List<EngineEvent> events) {
        GameState state = settlement.state();
        boolean over = state.status() != GameStatus.ACTIVE;
        if (over) {
            state.players().values().stream()
                    .filter(p -> p.lifeTotal() <= 0 || p.poisonCounters() >= 10 || failedDraws.contains(p.id()))
                    .forEach(p -> events.add(EngineEvent.of(EngineEvent.EventType.PLAYER_LOST, p.id().value(), null)));
        }
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(),
                over || settlement.awaitingChoice() ? PriorityState.closed() : PriorityState.forPlayer(receiver));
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
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }

    private static Set<PlayerId> failedDraws(EngineResult draw) {
        Set<PlayerId> failed = new HashSet<>();
        for (EngineEvent event : draw.events()) {
            if (event.type() == EngineEvent.EventType.DRAW_FAILED_FROM_EMPTY_LIBRARY) failed.add(new PlayerId(event.playerId()));
        }
        return failed;
    }

    private static PlayerId opponentOf(GameState state, PlayerId player) {
        return state.players().keySet().stream().filter(id -> !id.equals(player)).findFirst().orElseThrow();
    }

    private static void requireActive(GameState state) {
        if (state.status() != GameStatus.ACTIVE) throw new GameRuleViolation("The game is not active");
    }

    private static EngineResult result(GameState state, List<EngineEvent> events) {
        return new EngineResult(state, events);
    }
}
