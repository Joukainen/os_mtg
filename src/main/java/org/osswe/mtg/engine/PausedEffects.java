package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.PauseReason;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * Resolves the object on top of the stack, and waits for the choices players make on the way. The object stays on the
 * stack until it is finished, and {@link Scheduled#paused} says what the game waits for.
 */
final class PausedEffects {
    /** The rounds of Balance. The choice is what to lose, which is the same as choosing what to keep. */
    private static final List<ChoiceKind> BALANCE = List.of(ChoiceKind.SACRIFICE_LANDS, ChoiceKind.DISCARD_CARDS, ChoiceKind.SACRIFICE_CREATURES);

    private final SpellEngine spells;
    private final Effects effects;
    private final RandomGenerator random;
    private final Function<GameState, DerivedGameState> project;

    PausedEffects(SpellEngine spells, RandomGenerator random, Function<GameState, DerivedGameState> project) {
        this.spells = spells;
        this.random = random;
        this.project = project;
        effects = new Effects(random, project);
    }

    // Resolving

    /** Resolves the spell or ability with steps on top of the stack. The result is paused if a player has to choose. */
    GameState resolve(GameState state, List<EngineEvent> events) {
        StackObject top = Effects.top(state);
        DerivedGameState derived = project.apply(state);
        boolean spell = isSpell(top);
        // Only targets that are still legal are affected; without any, it does not resolve (CR 608.2b).
        List<TargetReference> legal = top.targets().stream()
                .filter(target -> Targets.unchanged(target, spells.findTarget(state, derived, top, target.targetId()))).toList();
        boolean later = !spell && top.abilityKey().startsWith(Effects.LATER);
        if (legal.isEmpty() && !top.targets().isEmpty() && !later) {
            if (!spell) return finishAbility(state, events);
            events.add(EngineEvent.of(EventType.SPELL_DID_NOT_RESOLVE, top.controllerId().value(), Amounts.source(top)));
            return SpellEngine.leaveStack(state, top, Zone.GRAVEYARD);
        }
        GameState next = legal.equals(top.targets()) || later ? state : Effects.withTop(state, top.withTargets(legal));
        if (spell && !SpellEngine.isInstantOrSorcery(Effects.definition(state, Amounts.source(top)))) return enter(next, events);
        if (top.kind() == StackObjectKind.TRIGGERED_ABILITY && !Amounts.holds(TriggeredAbilities.conditionWhenResolving(top.abilityKey()), next, derived, top,
                top.memory().event() == null ? null : top.memory().event().targetId(), top.memory().player())) {
            return finishAbility(next, events);
        }
        List<SpellAbility> steps = Effects.steps(next, top);
        SpellAbility first = steps.isEmpty() ? null : steps.getFirst();
        PauseReason special = first == null ? null : switch (first.operation()) {
            case SEARCH_LIBRARY -> next.players().get(top.controllerId()).library().isEmpty() ? null : PauseReason.SEARCH_LIBRARY;
            case BALANCE -> PauseReason.BALANCE;
            case RECALL -> PauseReason.RECALL_DISCARD;
            case FLIP_ORB -> spell || state.cardInstances().get(top.sourceCardInstanceId()).matches(top.source().object()) ? PauseReason.ORB_AIM : null;
            default -> null;
        };
        // For Balance the number is the first round, so it starts at zero; for Recall it is X.
        if (special != null) return advance(next.withScheduled(next.scheduled().pause(special, top.controllerId(), top.chosenX())), events);
        return afterSteps(effects.run(next, 0, events), events);
    }

    /** Carries out steps at once for a permanent or card, without waiting on the stack for a player to respond. */
    GameState now(GameState state, UUID card, String steps, PlayerId player, List<EngineEvent> events) {
        return atOnce(state, StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, player, state.cardInstances().get(card), Effects.AS_ENTERS + steps, List.of()), events);
    }

    private GameState atOnce(GameState state, StackObject object, List<EngineEvent> events) {
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(object);
        return afterSteps(effects.run(Zones.withStack(state, stack), 0, events), events);
    }

    /** Draws because of the rules of the game or another ability than those with steps. Paused if something about a draw is asked. */
    GameState draw(GameState state, PlayerId player, int count, List<EngineEvent> events) {
        return !effects.replacesDraw(state, player) && count == 1 ? effects.draw(state, player, 1, events)
                : atOnce(state, new StackObject(UUID.randomUUID(), StackObjectKind.TRIGGERED_ABILITY, player, null, null,
                        Effects.AS_ENTERS + "draw:" + count + ":", List.of(), null, null, 0), events);
    }

    /** Permanents that make the player sacrifice a land when they play one now: Land Equilibrium. */
    List<UUID> landLimits(GameState state, PlayerId player) {
        PlayerId opponent = Effects.opponentOf(state, player);
        if (state.players().get(opponent).battlefield().stream().noneMatch(id -> Effects.definition(state, id).abilities().contains("land_equilibrium"))) return List.of();
        DerivedGameState derived = project.apply(state);
        if (lands(state, derived, player) < lands(state, derived, opponent)) return List.of();
        return state.players().get(opponent).battlefield().stream().filter(id -> derived.characteristics(id).abilities().contains("land_equilibrium")).toList();
    }

    private static long lands(GameState state, DerivedGameState derived, PlayerId player) {
        return state.players().get(player).battlefield().stream().filter(id -> derived.characteristics(id).isLand()).count();
    }

    GameState sacrificeForLand(GameState state, PlayerId player, UUID source, List<EngineEvent> events) {
        return now(state, source, "choose:1:land you_control&sacrifice::@chosen", player, events);
    }

    /** Finishes the object if its steps are done, after everything that must happen in the middle of it. */
    private GameState afterSteps(GameState given, List<EngineEvent> events) {
        GameState state = given;
        while (true) {
            if (state.scheduled().paused() != null) return advance(state, events);
            Map<String, Integer> numbers = Effects.top(state).memory().numbers();
            if (Effects.queued(state)) {
                state = effects.startQueued(state, events);
            } else if (numbers.getOrDefault("resume_at", -1) >= 0) {
                state = effects.run(Effects.remember(state, memory -> memory.with("resume_at", -1)), numbers.get("resume_at"), events);
            } else if (numbers.getOrDefault("then", -1) >= 0) {
                PlayerId player = Effects.top(state).memory().player();
                state = Effects.remember(state, memory -> memory.with("then", -1));
                state = state.withScheduled(state.scheduled().pause(PauseReason.values()[numbers.get("then")], player, numbers.get("then_number")));
            } else if (Effects.top(state).kind() == StackObjectKind.TRIGGERED_ABILITY && Effects.top(state).abilityKey().startsWith(Effects.NESTED)) {
                state = Zones.withStack(state, state.stack().subList(0, state.stack().size() - 1));
            } else {
                break;
            }
        }
        StackObject top = Effects.top(state);
        if (!isSpell(top)) return finishAbility(state, events);
        return finishSpell(state, top.memory().numbers().containsKey("exiled") ? Zone.EXILE
                : top.kind() == StackObjectKind.SPELL && Casting.of(top).returnsToHand() ? Zone.HAND : Zone.GRAVEYARD, events);
    }

    /** Goes on with Word of Command after the choices for the cost of a spell it made somebody cast. */
    GameState afterCosts(GameState state, List<EngineEvent> events) {
        GameState next = Command.paid(state);
        return next == state ? state : afterSteps(next, events);
    }

    /** Goes on with Shahrazad when the subgame is over. */
    GameState afterSubgame(GameState state, List<EngineEvent> events) { return afterSteps(resume(state), events); }

    /** A permanent spell becomes a permanent. */
    private GameState enter(GameState state, List<EngineEvent> events) {
        StackObject spell = Effects.top(state);
        if (copies(state, spell.cardInstanceId()).isPresent()) {
            return advance(state.withScheduled(state.scheduled().pause(PauseReason.COPY_ARTIFACT, spell.controllerId(), 0)), events);
        }
        return asEnters(finishSpell(state, Zone.BATTLEFIELD, events), spell, events);
    }

    /** "As this enters": nothing can happen before these steps are done. */
    private GameState asEnters(GameState entered, StackObject spell, List<EngineEvent> events) {
        CardInstance permanent = entered.cardInstances().get(spell.cardInstanceId());
        GameState state = spell.targets().isEmpty() ? entered : Zones.withCard(entered, permanent.attachTo(
                entered.cardInstances().get(spell.targets().getFirst().targetId()).objectReference()));
        Optional<String> key = Effects.definition(state, permanent.instanceId()).abilities().stream().filter(one -> one.startsWith(Effects.AS_ENTERS)).findFirst();
        if (key.isEmpty()) return state;
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, permanent.controllerId(), permanent, key.get(), List.of()).withChosenX(spell.chosenX()));
        return afterSteps(effects.run(Zones.withStack(state, stack), 0, events), events);
    }

    private GameState finishSpell(GameState state, Zone destination, List<EngineEvent> events) {
        StackObject spell = Effects.top(state);
        events.add(EngineEvent.of(EventType.SPELL_RESOLVED, spell.controllerId().value(), Amounts.source(spell)));
        GameState left = SpellEngine.leaveStack(resume(state), spell, destination);
        int counters = destination == Zone.EXILE && spell.cardInstanceId() != null ? spell.memory().numbers().getOrDefault("scream", 0) : 0;
        return counters == 0 ? left : Zones.withCard(left, left.cardInstances().get(spell.cardInstanceId()).withCounters("scream", counters));
    }

    private static GameState finishAbility(GameState state, List<EngineEvent> events) {
        StackObject ability = Effects.top(state);
        if (!ability.abilityKey().startsWith(Effects.AS_ENTERS)) {
            events.add(EngineEvent.of(EventType.ABILITY_RESOLVED, ability.controllerId().value(), ability.sourceCardInstanceId()));
        }
        return Zones.withStack(resume(state), state.stack().subList(0, state.stack().size() - 1));
    }

    static GameState resume(GameState state) {
        return state.scheduled().paused() == null ? state : state.withScheduled(state.scheduled().resume());
    }

    // Choices

    /** The choice a paused game waits for. */
    PendingChoice pending(GameState state) {
        Scheduled.Pause paused = state.scheduled().paused();
        PlayerId player = paused.playerId();
        PlayerState chooser = state.players().get(player);
        return switch (paused.reason()) {
            // In the order they lie, as when a player looks through a real library. It is shuffled afterwards.
            // "A card" has no stated quality, so one must be found (CR 701, Search).
            case SEARCH_LIBRARY -> new PendingChoice(ChoiceKind.SEARCH_LIBRARY, player, chooser.library(), 1, 1);
            case STEP -> {
                SpellAbility.Operation asked = Effects.pausedStep(state).operation();
                if (asked == SpellAbility.Operation.PAY) yield new PendingChoice(ChoiceKind.PAY_COST, player, waysToPay(state, player), 0, 1);
                Effects.Question question = effects.question(state);
                yield new PendingChoice(switch (asked) {
                    case MAY -> ChoiceKind.MAY;
                    case CHOOSE -> ChoiceKind.CHOOSE_PERMANENTS;
                    case CHOOSE_TOP -> ChoiceKind.ORDER_CARDS;
                    case LOOK -> ChoiceKind.LOOK_AT_CARDS;
                    case CHOOSE_OPTION, CHOOSE_NUMBER, CHOOSE_NAME -> ChoiceKind.CHOOSE_OPTION;
                    case ORDER -> ChoiceKind.ORDER_CARDS;
                    case NEW_TARGETS -> ChoiceKind.NEW_TARGETS;
                    case SCRY -> ChoiceKind.SCRY;
                    case CHOOSE_SOURCE -> ChoiceKind.CHOOSE_SOURCE;
                    default -> ChoiceKind.CHOOSE_CARDS;
                }, player, question.options(), question.minimum(), question.maximum(), question.labels());
            }
            case COST -> {
                ActivatedAbility.Choice cost = spells.costChoice(state);
                List<UUID> options = spells.costOptions(state, project.apply(state), Effects.top(state), cost);
                yield new PendingChoice(ChoiceKind.CHOOSE_COST, player, options, Math.max(0, cost.count()), cost.count() < 0 ? options.size() : cost.count());
            }
            case TRIGGER_TARGET -> {
                List<UUID> targets = spells.triggerTargets(state, project.apply(state), state.scheduled().waiting().getFirst());
                yield new PendingChoice(ChoiceKind.CHOOSE_TARGET, player, targets, 1, 1);
            }
            case UNTAP, SUBGAME, ORDER_TRIGGERS -> throw new IllegalStateException("Answered by RulesSequencer");
            case COPY_ARTIFACT -> new PendingChoice(ChoiceKind.COPY_ARTIFACT, player, copies(state, Effects.top(state).cardInstanceId()).orElse(List.of()), 0, 1);
            case CHOOSE_UPKEEP_TARGET -> new PendingChoice(ChoiceKind.CHOOSE_UPKEEP_TARGET, player,
                    TriggeredAbilities.upkeepTargets(state, project.apply(state)), 1, 1);
            case BALANCE -> {
                List<UUID> group = balanced(state, player, paused.number());
                int surplus = group.size() - balanced(state, Effects.opponentOf(state, player), paused.number()).size();
                yield new PendingChoice(BALANCE.get(paused.number()), player, group, surplus, surplus);
            }
            case ORB_GENTLEMAN -> new PendingChoice(ChoiceKind.ORB_GENTLEMAN, player, paused.number() == REFUSED ? List.of(orb(state)) : List.of(orb(state), player.value()), 0, 1);
            case ORB_REAL -> new PendingChoice(ChoiceKind.ORB_REAL, player, List.of(orb(state)), 0, 1);
            case ORB_HIT -> new PendingChoice(ChoiceKind.ORB_HIT, player, List.of(orb(state)), 0, 1);
            case ORB_DRAW -> new PendingChoice(ChoiceKind.ORB_DRAW, player, List.of(orb(state)), 0, 1);
            case ORB_AIM -> new PendingChoice(ChoiceKind.ORB_AIM, player, canBeHit(state), 1,
                    isSpell(Effects.top(state)) ? Math.min(Blackjack.MOST_AIMS, canBeHit(state).size()) : 1);
            case RECALL_DISCARD -> new PendingChoice(ChoiceKind.DISCARD_CARDS, player, chooser.hand(), paused.number(), paused.number());
            case RECALL_RETURN -> new PendingChoice(ChoiceKind.RETURN_TO_HAND, player, chooser.graveyard(),
                    Math.min(paused.number(), chooser.graveyard().size()), Math.min(paused.number(), chooser.graveyard().size()));
        };
    }

    /** Continues with a legal answer to {@link #pending}. The result may be paused again. */
    GameState answer(GameState state, List<UUID> chosen, List<EngineEvent> events) {
        Scheduled.Pause paused = state.scheduled().paused();
        PlayerId player = paused.playerId();
        StackObject top = Effects.top(state);
        return switch (paused.reason()) {
            case SEARCH_LIBRARY -> {
                GameState found = Zones.move(state, chosen.getFirst(), Zone.HAND, null, state.stack());
                events.add(EngineEvent.of(EventType.LIBRARY_SHUFFLED, player.value(), null));
                yield finishSpell(Zones.shuffleIntoLibrary(found, player, List.of(), random), Zone.GRAVEYARD, events);
            }
            case STEP -> Effects.pausedStep(state).operation() == SpellAbility.Operation.PAY && !chosen.isEmpty()
                    ? payWith(state, player, chosen.getFirst(), events) : afterSteps(effects.resume(state, chosen, events), events);
            case COPY_ARTIFACT -> {
                GameState entered = finishSpell(state, Zone.BATTLEFIELD, events);
                yield asEnters(chosen.isEmpty() ? entered : copy(entered, top.cardInstanceId(), chosen.getFirst(), true), top, events);
            }
            case COST, TRIGGER_TARGET, ORDER_TRIGGERS, UNTAP, CHOOSE_UPKEEP_TARGET, SUBGAME -> throw new IllegalStateException("Nothing is resolving");
            case BALANCE -> advance(pause(lose(state, player, paused.number(), chosen, events), PauseReason.BALANCE, player, paused.number() + 1), events);
            case ORB_AIM -> state.withScheduled(state.scheduled().withBlackjack(Blackjack.start(Effects.definition(state, orb(state)).name(), player, chosen))
                    .pause(PauseReason.ORB_GENTLEMAN, player, 0));
            case ORB_GENTLEMAN -> {
                // The player who flips decides. The opponent plays along without being asked.
                PlayerId flipper = top.controllerId();
                if (chosen.contains(flipper.value())) yield state.withScheduled(state.scheduled().pause(PauseReason.ORB_REAL, Effects.opponentOf(state, flipper), 0));
                yield advance(state.withScheduled(state.scheduled().withBlackjack(state.scheduled().blackjack().withGentleman(!chosen.isEmpty()))
                        .pause(PauseReason.ORB_DRAW, flipper, 0)), events);
            }
            case ORB_REAL -> state.withScheduled(chosen.isEmpty() ? state.scheduled().pause(PauseReason.ORB_GENTLEMAN, top.controllerId(), REFUSED)
                    : state.scheduled().pause(PauseReason.ORB_HIT, top.controllerId(), 0));
            case ORB_HIT -> settle(state, state.scheduled().blackjack().said(!chosen.isEmpty()), events);
            case ORB_DRAW -> chosen.isEmpty() ? stand(state, events)
                    : advance(state.withScheduled(state.scheduled().withBlackjack(state.scheduled().blackjack().draw(player, random))), events);
            case RECALL_DISCARD -> advance(pause(effects.discard(state, player, chosen, events), PauseReason.RECALL_RETURN, player, chosen.size()), events);
            case RECALL_RETURN -> {
                GameState next = state;
                for (UUID card : chosen) next = Zones.move(next, card, Zone.HAND, null, next.stack());
                yield finishSpell(next, Zone.EXILE, events);
            }
        };
    }

    private static GameState pause(GameState state, PauseReason reason, PlayerId player, int number) {
        return state.withScheduled(state.scheduled().pause(reason, player, number));
    }

    /** Goes on until a player really has something to choose. The result is only paused if they do. */
    private GameState advance(GameState state, List<EngineEvent> events) {
        Scheduled.Pause paused = state.scheduled().paused();
        if (Effects.queued(state)) {
            // Something must happen first, and then the game pauses for the same reason again.
            return afterSteps(Effects.remember(resume(state), memory -> new StackObject.Memory(memory.numbers(), memory.chosen(), memory.event(), paused.playerId())
                    .with("then", paused.reason().ordinal()).with("then_number", paused.number())), events);
        }
        return switch (paused.reason()) {
            case STEP -> Effects.pausedStep(state).operation() != SpellAbility.Operation.PAY || canPay(state, paused.playerId()) ? state
                    : afterSteps(effects.resume(state, List.of(), events), events);
            case COPY_ARTIFACT -> {
                StackObject spell = Effects.top(state);
                yield copies(state, spell.cardInstanceId()).orElse(List.of()).isEmpty() ? asEnters(finishSpell(state, Zone.BATTLEFIELD, events), spell, events) : state;
            }
            case RECALL_DISCARD -> {
                int discarded = Math.min(paused.number(), state.players().get(paused.playerId()).hand().size());
                yield discarded == 0 ? finishSpell(state, Zone.EXILE, events)
                        : state.withScheduled(state.scheduled().pause(PauseReason.RECALL_DISCARD, paused.playerId(), discarded));
            }
            case BALANCE -> {
                GameState next = state;
                for (int round = paused.number(); round < BALANCE.size(); round++) {
                    PlayerId one = next.activePlayerId(), two = Effects.opponentOf(next, one);
                    int difference = balanced(next, one, round).size() - balanced(next, two, round).size();
                    if (difference == 0) continue;
                    // Only the player with more has anything to choose.
                    PlayerId loser = difference > 0 ? one : two;
                    List<UUID> group = balanced(next, loser, round);
                    if (group.size() > Math.abs(difference)) {
                        yield next.withScheduled(next.scheduled().pause(PauseReason.BALANCE, loser, round));
                    }
                    next = lose(next, loser, round, group, events);
                    if (Effects.queued(next)) yield advance(pause(next, PauseReason.BALANCE, loser, round + 1), events);
                }
                yield finishSpell(next, Zone.GRAVEYARD, events);
            }
            case ORB_DRAW -> {
                Blackjack round = state.scheduled().blackjack();
                PlayerId player = paused.playerId();
                if (!round.hands().containsKey(player)) round = round.draw(player, random).draw(player, random);
                GameState next = state.withScheduled(state.scheduled().withBlackjack(round));
                // A tie hits, so the opponent goes on until they have more than the flipper.
                boolean done = player.equals(round.flipper()) ? round.total(player) >= 21 : round.total(player) > round.total(round.flipper());
                yield done ? stand(next, events) : next;
            }
            case ORB_AIM -> canBeHit(state).isEmpty() ? finishFlip(state, events) : state;
            case SEARCH_LIBRARY, CHOOSE_UPKEEP_TARGET, RECALL_RETURN, ORB_GENTLEMAN, ORB_REAL, ORB_HIT, COST, TRIGGER_TARGET, ORDER_TRIGGERS, UNTAP, SUBGAME -> state;
        };
    }

    // Chaos Orb and Falling Star

    /** The number of the pause when the opponent has said no to a real card. */
    private static final int REFUSED = 1;

    private static UUID orb(GameState state) { return Amounts.source(Effects.top(state)); }

    private static boolean isSpell(StackObject object) { return object.kind() == StackObjectKind.SPELL || object.kind() == StackObjectKind.SPELL_COPY; }

    /** Falling Star hits a creature. Chaos Orb hits a permanent that is not a token, and is itself destroyed anyway. */
    private List<UUID> canBeHit(GameState state) {
        if (isSpell(Effects.top(state))) {
            DerivedGameState derived = project.apply(state);
            return state.players().values().stream().flatMap(player -> player.battlefield().stream()).filter(id -> derived.characteristics(id).isCreature()).toList();
        }
        return state.players().values().stream().flatMap(player -> player.battlefield().stream())
                .filter(id -> !state.cardInstances().get(id).token() && !id.equals(orb(state))).toList();
    }

    /** The player has finished drawing: the opponent is next in gentleman blackjack if they can still win, otherwise the round is over. */
    private GameState stand(GameState state, List<EngineEvent> events) {
        Blackjack round = state.scheduled().blackjack();
        PlayerId flipper = round.flipper();
        if (state.scheduled().paused().playerId().equals(flipper) && round.canBeStopped()) {
            return advance(state.withScheduled(state.scheduled().pause(PauseReason.ORB_DRAW, Effects.opponentOf(state, flipper), 0)), events);
        }
        return settle(state, round.finish(), events);
    }

    /** The flip is over: what it hit is destroyed or damaged. */
    private GameState settle(GameState state, Blackjack finished, List<EngineEvent> events) {
        GameState next = state.withScheduled(state.scheduled().withBlackjack(finished));
        List<UUID> hit = finished.aims().stream().filter(canBeHit(next)::contains).toList();
        if (finished.result() == Blackjack.Result.MISS || hit.isEmpty()) return finishFlip(next, events);
        // The other steps of Falling Star say what happens to the creatures it hits.
        return isSpell(Effects.top(next)) ? afterSteps(effects.run(Effects.remember(resume(next), memory -> memory.withChosen(hit)), 1, events), events)
                : finishFlip(Destruction.destroy(next, project.apply(next), hit.getFirst()), events);
    }

    private GameState finishFlip(GameState paused, List<EngineEvent> events) {
        if (isSpell(Effects.top(paused))) return finishSpell(paused, Zone.GRAVEYARD, events);
        GameState state = resume(paused);
        UUID orb = orb(state);
        return Destruction.destroy(finishAbility(state, events), project.apply(state), orb);
    }

    // Balance

    private List<UUID> balanced(GameState state, PlayerId player, int round) {
        PlayerState owner = state.players().get(player);
        DerivedGameState derived = project.apply(state);
        return switch (BALANCE.get(round)) {
            case SACRIFICE_LANDS -> owner.battlefield().stream().filter(id -> derived.characteristics(id).isLand()).toList();
            case DISCARD_CARDS -> owner.hand();
            default -> owner.battlefield().stream().filter(id -> derived.characteristics(id).isCreature()).toList();
        };
    }

    private GameState lose(GameState state, PlayerId player, int round, List<UUID> cards, List<EngineEvent> events) {
        if (BALANCE.get(round) == ChoiceKind.DISCARD_CARDS) return effects.discard(state, player, cards, events);
        DerivedGameState derived = project.apply(state);
        GameState next = state;
        for (UUID card : cards) next = Effects.sacrifice(next, derived, card);
        return next;
    }

    // Copies

    /** What the permanent spell can enter as a copy of; empty if it does not enter as a copy at all. */
    private Optional<List<UUID>> copies(GameState state, UUID cardId) {
        Optional<String> key = Effects.definition(state, cardId).abilities().stream().filter(one -> one.startsWith(SpellEngine.ENTERS_AS_COPY)).findFirst();
        if (key.isEmpty()) return Optional.empty();
        String type = key.get().substring(SpellEngine.ENTERS_AS_COPY.length()).split("_")[0];
        DerivedGameState derived = project.apply(state);
        return Optional.of(state.players().values().stream().flatMap(player -> player.battlefield().stream())
                .filter(id -> derived.characteristics(id).cardTypes().stream().anyMatch(type::equalsIgnoreCase)).toList());
    }

    /**
     * Gives the permanent the copiable values of the other one. Effects that change the original, or being tapped, are
     * not copied (CR 707.2). With {@code entering}, it also enters the way the original would. Copy Artifact is an enchantment in addition, and Vesuvan Doppelganger keeps its color and ability.
     */
    static GameState copy(GameState state, UUID copyId, UUID originalId, boolean entering) {
        CardInstance permanent = state.cardInstances().get(copyId);
        CardDefinition own = state.cardDefinitions().get(permanent.ownDefinitionId() == null ? permanent.cardDefinitionId() : permanent.ownDefinitionId());
        CardDefinition original = TextChange.original(state, originalId);
        boolean artifact = own.abilities().contains(SpellEngine.ENTERS_AS_COPY_OF_ARTIFACT);
        Optional<String> again = own.abilities().stream().filter(key -> key.endsWith("unique:copy_again:creature another")).findFirst();
        // The same card always gives the same definition, so that a game cannot fill up with them.
        UUID id = UUID.nameUUIDFromBytes(((artifact ? "enchantment copy of " : again.isPresent() ? "doppelganger of " : "copy of ") + original.oracleId())
                .getBytes(StandardCharsets.UTF_8));
        String type = !artifact || original.typeLine().contains("Enchantment") ? original.typeLine() : "Enchantment " + original.typeLine();
        Set<String> abilities = new HashSet<>(original.abilities());
        again.ifPresent(abilities::add);
        CardDefinition copied = new CardDefinition(id, original.name(), original.manaCost(), type, original.oracleText(),
                again.isPresent() ? own.colors() : original.colors(), original.power(), original.toughness(), abilities);
        GameState next = TextChange.again(state.withCopy(copyId, copied), copyId);
        return entering ? Zones.withCard(next, Zones.entering(next, next.cardInstances().get(copyId))) : next;
    }

    // Payments

    /** The mana pool if it is enough, written as the id of the source that asks; otherwise permanents that make useful mana. */
    private List<UUID> waysToPay(GameState state, PlayerId player) {
        if (payment(state, player).isPresent()) return List.of(Amounts.source(Effects.top(state)));
        return state.players().get(player).battlefield().stream().filter(id -> usefulMana(state, player, id).isPresent()).toList();
    }

    private Optional<ManaPool> payment(GameState state, PlayerId player) {
        return SpellEngine.available(state, player, null, project.apply(state)).suggestPayment(effects.cost(state), 0);
    }

    /** Whether the pool and one ability of each permanent can cover the cost. */
    private boolean canPay(GameState state, PlayerId player) {
        DerivedGameState derived = project.apply(state);
        ManaPool pool = SpellEngine.available(state, player, null, derived);
        ManaCost cost = effects.cost(state);
        for (UUID id : state.players().get(player).battlefield()) {
            if (pool.suggestPayment(cost, 0).isPresent()) return true;
            pool = pool.plus(usefulMana(state, player, id).map(ability -> spells.producedMana(state, derived, id, ability)).orElse(ManaPool.empty()));
        }
        return pool.suggestPayment(cost, 0).isPresent();
    }

    /** The ability of a permanent that helps most: any mana for a generic cost, otherwise a color the cost asks for. */
    private Optional<ManaAbility> usefulMana(GameState state, PlayerId player, UUID permanent) {
        ManaCost cost = effects.cost(state);
        DerivedGameState derived = project.apply(state);
        ManaPool needed = new ManaPool(cost.white(), cost.blue(), cost.black(), cost.red(), cost.green(), cost.colorless());
        return spells.manaAbilities(state, derived, permanent).stream().filter(ability -> ability.restriction().isEmpty())
                .filter(ability -> cost.generic() > 0 || overlaps(needed, ManaPool.of(ability.mana())))
                .filter(ability -> spells.canMakeMana(state, derived, player, permanent, ability)).findFirst();
    }

    private static boolean overlaps(ManaPool one, ManaPool two) {
        return one.white() > 0 && two.white() > 0 || one.blue() > 0 && two.blue() > 0 || one.black() > 0 && two.black() > 0
                || one.red() > 0 && two.red() > 0 || one.green() > 0 && two.green() > 0 || one.colorless() > 0 && two.colorless() > 0;
    }

    private GameState payWith(GameState state, PlayerId player, UUID way, List<EngineEvent> events) {
        GameState next = state;
        if (payment(state, player).isEmpty()) {
            EngineResult mana = spells.makeMana(state, project.apply(state), player, way, usefulMana(state, player, way).orElseThrow());
            events.addAll(mana.events());
            next = mana.state();
        }
        Optional<ManaPool> payment = payment(next, player);
        // Abilities that trigger now wait until everything is finished.
        if (payment.isEmpty()) return advance(next, events);
        PlayerState payer = next.players().get(player);
        next = Zones.withPlayer(next, payer.withManaPool(payer.manaPool().minus(payment.get())));
        return afterSteps(effects.resume(next, List.of(way), events), events);
    }
}
