package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.PauseReason;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Stream;

/**
 * Spells and abilities that need a choice while they resolve. The object stays on top of the stack, and
 * {@link Scheduled#paused} says what the game waits for.
 */
final class PausedEffects {
    /** The rounds of Balance. The choice is what to lose, which is the same as choosing what to keep. */
    private static final List<ChoiceKind> BALANCE = List.of(ChoiceKind.SACRIFICE_LANDS, ChoiceKind.DISCARD_CARDS, ChoiceKind.SACRIFICE_CREATURES);

    private final SpellEngine spells;
    private final RandomGenerator random;
    private final Function<GameState, DerivedGameState> project;

    PausedEffects(SpellEngine spells, RandomGenerator random, Function<GameState, DerivedGameState> project) {
        this.spells = spells;
        this.random = random;
        this.project = project;
    }

    /** The choice a paused game waits for. */
    PendingChoice pending(GameState state) {
        Scheduled.Pause paused = state.scheduled().paused();
        PlayerId player = paused.playerId();
        PlayerState chooser = state.players().get(player);
        return switch (paused.reason()) {
            // Sorted, so that the order of the library stays unknown. "A card" has no stated quality, so one must be found (CR 701, Search).
            case SEARCH_LIBRARY -> new PendingChoice(ChoiceKind.SEARCH_LIBRARY, player, chooser.library().stream()
                    .sorted(Comparator.comparing((UUID id) -> definition(state, id).name()).thenComparing(Comparator.naturalOrder()))
                    .toList(), 1, 1);
            case PAY -> new PendingChoice(ChoiceKind.PAY_COST, player, waysToPay(state, player), 0, 1);
            case COPY_ARTIFACT -> new PendingChoice(ChoiceKind.COPY_ARTIFACT, player, artifacts(state), 0, 1);
            case CHOOSE_UPKEEP_TARGET -> new PendingChoice(ChoiceKind.CHOOSE_UPKEEP_TARGET, player,
                    TriggeredAbilities.upkeepTargets(state, project.apply(state)), 1, 1);
            case BALANCE -> {
                List<UUID> group = balanced(state, player, paused.number());
                int surplus = group.size() - balanced(state, opponentOf(state, player), paused.number()).size();
                yield new PendingChoice(BALANCE.get(paused.number()), player, group, surplus, surplus);
            }
            case ORB_GENTLEMAN -> new PendingChoice(ChoiceKind.ORB_GENTLEMAN, player, List.of(orb(state)), 0, 1);
            case ORB_DRAW -> new PendingChoice(ChoiceKind.ORB_DRAW, player, List.of(orb(state)), 0, 1);
            case ORB_HIT -> new PendingChoice(ChoiceKind.ORB_HIT, player, canBeHit(state), 1, 1);
            case RECALL_DISCARD -> new PendingChoice(ChoiceKind.DISCARD_CARDS, player, chooser.hand(), paused.number(), paused.number());
            case RECALL_RETURN -> new PendingChoice(ChoiceKind.RETURN_TO_HAND, player, chooser.graveyard(), paused.number(), paused.number());
        };
    }

    /** Continues with a legal answer to {@link #pending}. The result may be paused again. */
    GameState answer(GameState state, List<UUID> chosen, List<EngineEvent> events) {
        Scheduled.Pause paused = state.scheduled().paused();
        PlayerId player = paused.playerId();
        StackObject top = state.stack().getLast();
        return switch (paused.reason()) {
            case SEARCH_LIBRARY -> {
                GameState found = Zones.move(state, chosen.getFirst(), Zone.HAND, null, state.stack());
                events.add(EngineEvent.of(EventType.LIBRARY_SHUFFLED, player.value(), null));
                yield finishSpell(Zones.shuffleIntoLibrary(found, player, List.of(), random), Zone.GRAVEYARD, events);
            }
            case PAY -> chosen.isEmpty() ? finishPayment(state, false, events) : payWith(state, player, chosen.getFirst(), events);
            case COPY_ARTIFACT -> {
                GameState entered = finishSpell(state, Zone.BATTLEFIELD, events);
                yield chosen.isEmpty() ? entered : copy(entered, top.cardInstanceId(), chosen.getFirst());
            }
            case CHOOSE_UPKEEP_TARGET -> throw new IllegalStateException("Nothing is resolving");
            case BALANCE -> advance(lose(state, player, paused.number(), chosen, events)
                    .withScheduled(state.scheduled().pause(PauseReason.BALANCE, player, paused.number() + 1)), events);
            case ORB_GENTLEMAN -> {
                PlayerId flipper = top.controllerId();
                if (!chosen.isEmpty() && player.equals(flipper)) {
                    yield state.withScheduled(state.scheduled().pause(PauseReason.ORB_GENTLEMAN, opponentOf(state, flipper), 0));
                }
                yield advance(state.withScheduled(state.scheduled().withBlackjack(Blackjack.start(flipper, !chosen.isEmpty()))
                        .pause(PauseReason.ORB_DRAW, flipper, 0)), events);
            }
            case ORB_DRAW -> chosen.isEmpty() ? stand(state, events)
                    : advance(state.withScheduled(state.scheduled().withBlackjack(state.scheduled().blackjack().draw(player, random))), events);
            case ORB_HIT -> finishFlip(Zones.move(state, chosen.getFirst(), Zone.GRAVEYARD, null, state.stack()), events);
            case RECALL_DISCARD -> Zones.discard(state, player, chosen, events)
                    .withScheduled(state.scheduled().pause(PauseReason.RECALL_RETURN, player, chosen.size()));
            case RECALL_RETURN -> {
                GameState next = state;
                for (UUID card : chosen) next = Zones.move(next, card, Zone.HAND, null, next.stack());
                yield finishSpell(next, Zone.EXILE, events);
            }
        };
    }

    /** Goes on until a player really has something to choose. The result is only paused if they do. */
    GameState advance(GameState state, List<EngineEvent> events) {
        Scheduled.Pause paused = state.scheduled().paused();
        return switch (paused.reason()) {
            case PAY -> canPay(state, paused.playerId()) ? state : finishPayment(state, false, events);
            case COPY_ARTIFACT -> artifacts(state).isEmpty() ? finishSpell(state, Zone.BATTLEFIELD, events) : state;
            case RECALL_DISCARD -> {
                int discarded = Math.min(paused.number(), state.players().get(paused.playerId()).hand().size());
                yield discarded == 0 ? finishSpell(state, Zone.EXILE, events)
                        : state.withScheduled(state.scheduled().pause(PauseReason.RECALL_DISCARD, paused.playerId(), discarded));
            }
            case BALANCE -> {
                GameState next = state;
                for (int round = paused.number(); round < BALANCE.size(); round++) {
                    PlayerId one = next.activePlayerId(), two = opponentOf(next, one);
                    int difference = balanced(next, one, round).size() - balanced(next, two, round).size();
                    if (difference == 0) continue;
                    // Only the player with more has anything to choose.
                    PlayerId loser = difference > 0 ? one : two;
                    List<UUID> group = balanced(next, loser, round);
                    if (group.size() > Math.abs(difference)) {
                        yield next.withScheduled(next.scheduled().pause(PauseReason.BALANCE, loser, round));
                    }
                    next = lose(next, loser, round, group, events);
                }
                yield finishSpell(next, Zone.GRAVEYARD, events);
            }
            case ORB_DRAW -> {
                Blackjack round = state.scheduled().blackjack();
                PlayerId player = paused.playerId();
                if (!round.hands().containsKey(player)) round = round.draw(player, random).draw(player, random);
                GameState next = state.withScheduled(state.scheduled().withBlackjack(round));
                // The opponent wins a tie, so they never need to draw past the other total.
                boolean done = round.total(player) >= (player.equals(round.flipper()) ? 21 : round.total(round.flipper()));
                yield done ? stand(next, events) : next;
            }
            case SEARCH_LIBRARY, CHOOSE_UPKEEP_TARGET, RECALL_RETURN, ORB_GENTLEMAN, ORB_HIT -> state;
        };
    }

    private GameState finishSpell(GameState state, Zone destination, List<EngineEvent> events) {
        StackObject spell = state.stack().getLast();
        events.add(EngineEvent.of(EventType.SPELL_RESOLVED, spell.controllerId().value(), spell.cardInstanceId()));
        return SpellEngine.leaveStack(resume(state), spell, destination);
    }

    static GameState resume(GameState state) { return state.withScheduled(state.scheduled().resume()); }

    // Chaos Orb

    /** Whether the ability is a Chaos Orb that is still there to be flipped. */
    static boolean flips(GameState state, StackObject ability) {
        return ActivatedAbility.isKey(ability.abilityKey())
                && ActivatedAbility.parse(ability.abilityKey()).effect().operation() == SpellAbility.Operation.FLIP_ORB
                && state.cardInstances().get(ability.sourceCardInstanceId()).matches(ability.source().object());
    }

    private static UUID orb(GameState state) { return state.stack().getLast().sourceCardInstanceId(); }

    /** The orb itself is destroyed anyway. */
    private static List<UUID> canBeHit(GameState state) {
        return state.players().values().stream().flatMap(player -> player.battlefield().stream())
                .filter(id -> !state.cardInstances().get(id).token() && !id.equals(orb(state))).toList();
    }

    /** The player has finished drawing: the opponent is next in gentleman blackjack, otherwise the round is over. */
    private GameState stand(GameState state, List<EngineEvent> events) {
        Blackjack round = state.scheduled().blackjack();
        PlayerId flipper = round.flipper();
        if (round.gentleman() && state.scheduled().paused().playerId().equals(flipper) && round.total(flipper) <= 21) {
            return advance(state.withScheduled(state.scheduled().pause(PauseReason.ORB_DRAW, opponentOf(state, flipper), 0)), events);
        }
        Blackjack finished = round.finish();
        GameState next = state.withScheduled(state.scheduled().withBlackjack(finished).pause(PauseReason.ORB_HIT, flipper, 0));
        return finished.result() == Blackjack.Result.HIT && !canBeHit(next).isEmpty() ? next : finishFlip(next, events);
    }

    private static GameState finishFlip(GameState paused, List<EngineEvent> events) {
        GameState state = resume(paused);
        events.add(EngineEvent.of(EventType.ABILITY_RESOLVED, state.stack().getLast().controllerId().value(), orb(state)));
        return Zones.move(state, orb(state), Zone.GRAVEYARD, null, state.stack().subList(0, state.stack().size() - 1));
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

    private static GameState lose(GameState state, PlayerId player, int round, List<UUID> cards, List<EngineEvent> events) {
        if (BALANCE.get(round) == ChoiceKind.DISCARD_CARDS) return Zones.discard(state, player, cards, events);
        GameState next = state;
        for (UUID card : cards) next = Zones.move(next, card, Zone.GRAVEYARD, null, next.stack());
        return next;
    }

    // Copy Artifact

    private List<UUID> artifacts(GameState state) {
        DerivedGameState derived = project.apply(state);
        return state.players().values().stream().flatMap(player -> player.battlefield().stream())
                .filter(id -> derived.characteristics(id).cardTypes().contains("Artifact")).toList();
    }

    /**
     * Gives the permanent the copiable values of the artifact, and the type enchantment in addition. Effects that
     * change the artifact, or being tapped, are not copied (CR 707.2).
     */
    private static GameState copy(GameState state, UUID copyId, UUID artifactId) {
        CardDefinition original = definition(state, artifactId);
        // The same card always gives the same definition, so that a game cannot fill up with them.
        UUID id = UUID.nameUUIDFromBytes(("enchantment copy of " + original.oracleId()).getBytes(StandardCharsets.UTF_8));
        String type = original.typeLine().contains("Enchantment") ? original.typeLine() : "Enchantment " + original.typeLine();
        CardDefinition copied = new CardDefinition(id, original.name(), original.manaCost(), type, original.oracleText(),
                original.colors(), original.power(), original.toughness(), original.abilities());
        return state.withCopy(copyId, copied);
    }

    // Payments

    private static ManaCost cost(StackObject trigger) {
        return ManaCost.parse(trigger.abilityKey().substring(trigger.abilityKey().indexOf(':') + 1));
    }

    /** The mana pool if it is enough, written as the id of the permanent that asks; otherwise permanents that make useful mana. */
    private List<UUID> waysToPay(GameState state, PlayerId player) {
        StackObject trigger = state.stack().getLast();
        PlayerState payer = state.players().get(player);
        if (payer.manaPool().suggestPayment(cost(trigger), 0).isPresent()) return List.of(trigger.sourceCardInstanceId());
        return payer.battlefield().stream().filter(id -> usefulMana(state, player, id).isPresent()).toList();
    }

    /** Whether the pool and one ability of each permanent can cover the cost. */
    private boolean canPay(GameState state, PlayerId player) {
        ManaPool pool = state.players().get(player).manaPool();
        ManaCost cost = cost(state.stack().getLast());
        for (UUID id : state.players().get(player).battlefield()) {
            pool = pool.plus(usefulMana(state, player, id).map(ability -> ManaPool.of(ability.mana())).orElse(ManaPool.empty()));
        }
        return pool.suggestPayment(cost, 0).isPresent();
    }

    /** The ability of a permanent that helps most: any mana for a generic cost, otherwise a color the cost asks for. */
    private Optional<ManaAbility> usefulMana(GameState state, PlayerId player, UUID permanent) {
        ManaCost cost = cost(state.stack().getLast());
        DerivedGameState derived = project.apply(state);
        return spells.manaAbilities(state, derived, permanent).stream()
                .filter(ability -> cost.generic() > 0 || ManaPool.of(ability.mana()).suggestPayment(cost, 0).isPresent())
                .filter(ability -> spells.canMakeMana(state, derived, player, permanent, ability)).findFirst();
    }

    private GameState payWith(GameState state, PlayerId player, UUID way, List<EngineEvent> events) {
        StackObject trigger = state.stack().getLast();
        GameState next = state;
        List<EngineEvent> made = List.of();
        if (!way.equals(trigger.sourceCardInstanceId())) {
            EngineResult mana = spells.makeMana(state, project.apply(state), player, way, usefulMana(state, player, way).orElseThrow());
            made = mana.events();
            events.addAll(made);
            next = mana.state();
        }
        PlayerState payer = next.players().get(player);
        Optional<ManaPool> payment = payer.manaPool().suggestPayment(cost(trigger), 0);
        if (payment.isPresent()) {
            Map<PlayerId, PlayerState> players = new HashMap<>(next.players());
            players.put(player, payer.withManaPool(payer.manaPool().minus(payment.get())));
            return finishPayment(next.next(players, next.cardInstances(), next.stack(), next.step(), next.priority()), true, events);
        }
        // Abilities that trigger now wait until the payment is finished. Below the resolving ability they are next in line.
        List<StackObject> waiting = TriggeredAbilities.forEvents(next, made);
        waiting.forEach(t -> events.add(EngineEvent.of(EventType.ABILITY_TRIGGERED, t.controllerId().value(), t.sourceCardInstanceId())));
        List<StackObject> stack = new ArrayList<>(next.stack());
        stack.addAll(stack.size() - 1, waiting);
        next = next.next(next.players(), next.cardInstances(), stack, next.step(), next.priority());
        return advance(next, events);
    }

    /** "Sacrifice this unless you pay", or "you may pay; if you do, untap enchanted creature". */
    private static GameState finishPayment(GameState paused, boolean paid, List<EngineEvent> events) {
        GameState state = resume(paused);
        StackObject trigger = state.stack().getLast();
        CardInstance source = state.cardInstances().get(trigger.sourceCardInstanceId());
        List<StackObject> stack = state.stack().subList(0, state.stack().size() - 1);
        events.add(EngineEvent.of(EventType.ABILITY_RESOLVED, trigger.controllerId().value(), source.instanceId()));
        boolean present = source.matches(trigger.source().object());
        if (trigger.abilityKey().startsWith(TriggeredAbilities.UPKEEP_PAY_OR_SACRIFICE)) {
            if (!paid && present) return Zones.move(state, source.instanceId(), Zone.GRAVEYARD, null, stack);
        }
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        if (paid && present && trigger.abilityKey().startsWith(TriggeredAbilities.UPKEEP_PAY_TO_UNTAP_ENCHANTED)) {
            TriggeredAbilities.enchanted(state, source).ifPresent(creature -> cards.put(creature.instanceId(), creature.withTapped(false)));
        }
        return state.next(state.players(), cards, stack, state.step(), state.priority());
    }

    /** Who may pay for the ability on top of the stack; empty if paying would do nothing. */
    static Optional<PlayerId> payer(GameState state, StackObject trigger) {
        CardInstance source = state.cardInstances().get(trigger.sourceCardInstanceId());
        return Stream.of(source).filter(card -> card.matches(trigger.source().object()))
                .flatMap(card -> trigger.abilityKey().startsWith(TriggeredAbilities.UPKEEP_PAY_OR_SACRIFICE) ? Stream.of(card.controllerId())
                        : TriggeredAbilities.enchanted(state, card).map(CardInstance::controllerId).stream()).findFirst();
    }

    private static PlayerId opponentOf(GameState state, PlayerId player) {
        return state.players().keySet().stream().filter(id -> !id.equals(player)).findFirst().orElseThrow();
    }

    private static CardDefinition definition(GameState state, UUID card) {
        return state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId());
    }
}
