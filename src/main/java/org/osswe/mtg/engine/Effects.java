package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.PauseReason;
import org.osswe.mtg.game.Scheduled.Shield;
import org.osswe.mtg.game.StackObject.Memory;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * Carries out the steps of the object on top of the stack, one after another. A step that asks a player something pauses
 * the game, and {@link #resume} goes on with the next step after the answer. See {@link SpellAbility} for how steps are
 * written.
 */
final class Effects {
    static final String LATER = "later:";
    /** Steps that are carried out as the permanent enters the battlefield; they never wait on the stack. */
    static final String AS_ENTERS = "as_enters:";
    private static final Map<String, String> COLORS = Map.of("white", "W", "blue", "U", "black", "B", "red", "R", "green", "G");

    private final GameEngine actions = new GameEngine();
    private final RandomGenerator random;
    private final Function<GameState, DerivedGameState> project;

    Effects(RandomGenerator random, Function<GameState, DerivedGameState> project) {
        this.random = random;
        this.project = project;
    }

    /** The question a step asks. An option can have a label when it is not a card. */
    record Question(PlayerId player, List<UUID> options, int minimum, int maximum, Map<UUID, String> labels) {}

    // Which steps an object has

    /** The steps of a spell, an activated ability or a triggered ability. */
    static List<SpellAbility> steps(GameState state, StackObject object) {
        String key = object.abilityKey();
        if (object.kind() == StackObjectKind.SPELL || object.kind() == StackObjectKind.SPELL_COPY) {
            List<String> keys = SpellAbility.keys(definition(state, Amounts.source(object)).abilities());
            String mode = key != null ? key : keys.isEmpty() ? null : keys.getFirst();
            return mode == null ? List.of() : SpellAbility.steps(mode.substring(SpellAbility.PREFIX.length()));
        }
        if (key.startsWith(LATER)) return SpellAbility.steps(key.substring(LATER.length()));
        if (key.startsWith(AS_ENTERS)) return SpellAbility.steps(key.substring(AS_ENTERS.length()));
        if (ActivatedAbility.isKey(key)) return ActivatedAbility.parse(key).steps();
        return TriggeredAbilities.steps(key);
    }

    static StackObject top(GameState state) { return state.stack().getLast(); }

    static GameState withTop(GameState state, StackObject object) {
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.set(stack.size() - 1, object);
        return Zones.withStack(state, stack);
    }

    private static GameState remember(GameState state, java.util.function.UnaryOperator<Memory> change) {
        StackObject top = top(state);
        return withTop(state, top.withMemory(change.apply(top.memory())));
    }

    // Carrying them out

    /** Carries out the steps from this one. The state is paused if a player has to answer something. */
    GameState run(GameState state, int from, List<EngineEvent> events) {
        List<SpellAbility> steps = steps(state, top(state));
        GameState next = state;
        for (int i = from; i < steps.size(); i++) {
            SpellAbility step = steps.get(i);
            DerivedGameState derived = project.apply(next);
            StackObject object = top(next);
            if (!Amounts.holds(step.condition(), next, derived, object, firstTarget(object), object.controllerId())) continue;
            if (step.interactive()) {
                next = ask(next, derived, object, step, i);
                if (next.scheduled().paused() != null) return next;
            } else {
                next = apply(next, derived, object, step, events);
            }
        }
        return next;
    }

    /** Goes on after a player has answered the step that paused the game. */
    GameState resume(GameState paused, List<UUID> chosen, List<EngineEvent> events) {
        int index = paused.scheduled().paused().number();
        GameState state = paused.withScheduled(paused.scheduled().resume());
        SpellAbility step = steps(state, top(state)).get(index);
        return run(answered(state, step, chosen), index + 1, events);
    }

    private GameState answered(GameState state, SpellAbility step, List<UUID> chosen) {
        GameState next = remember(state, memory -> memory.with("yes", chosen.isEmpty() ? 0 : 1));
        if (step.operation() == SpellAbility.Operation.LOOK) return state;
        if (step.operation() == SpellAbility.Operation.MAY || step.operation() == SpellAbility.Operation.PAY) return next;
        if (step.operation() == SpellAbility.Operation.CHOOSE_OPTION) {
            List<String> labels = List.of(step.amount().split("\\|"));
            int option = 0;
            for (int i = 0; i < labels.size(); i++) if (!chosen.isEmpty() && optionId(labels.get(i)).equals(chosen.getFirst())) option = i;
            int answer = option;
            return remember(next, memory -> memory.with("option", answer));
        }
        return remember(next, memory -> memory.withChosen(chosen).with("chosen", chosen.size()));
    }

    static UUID optionId(String label) { return UUID.nameUUIDFromBytes(("option " + label).getBytes(StandardCharsets.UTF_8)); }

    /** Pauses the game with the question of this step, or answers it when there is nothing to decide. */
    private GameState ask(GameState state, DerivedGameState derived, StackObject object, SpellAbility step, int index) {
        if (step.operation() == SpellAbility.Operation.PAY) {
            PlayerId payer = who(state, derived, object, step).stream().map(PlayerId::new).findFirst().orElse(null);
            return payer == null ? remember(state, memory -> memory.with("yes", 0))
                    : state.withScheduled(state.scheduled().pause(PauseReason.STEP, payer, index));
        }
        Question question = question(state, derived, object, step);
        boolean shows = step.operation() == SpellAbility.Operation.CHOOSE_TOP || step.operation() == SpellAbility.Operation.LOOK;
        if (question.options().isEmpty() || question.options().size() <= question.minimum() && !shows) {
            return answered(state, step, question.options());
        }
        if (question.maximum() == 0 && !shows) return answered(state, step, List.of());
        return state.withScheduled(state.scheduled().pause(PauseReason.STEP, question.player(), index));
    }

    /** The step that the game waits for an answer to. */
    static SpellAbility pausedStep(GameState state) { return steps(state, top(state)).get(state.scheduled().paused().number()); }

    ManaCost cost(GameState state) {
        StackObject object = top(state);
        PlayerId payer = state.scheduled().paused().playerId();
        return Amounts.cost(pausedStep(state).amount(), state, project.apply(state), object, firstTarget(object), payer);
    }

    Question question(GameState state) { return question(state, project.apply(state), top(state), pausedStep(state)); }

    private Question question(GameState state, DerivedGameState derived, StackObject object, SpellAbility step) {
        String filter = step.targetFilter(), whoWord = filter.startsWith("@") ? SpellAbility.words(filter).getFirst() : "";
        String rest = filter.substring(whoWord.length()).trim();
        PlayerId player = whoWord.isEmpty() ? object.controllerId()
                : who(state, derived, object, new SpellAbility(SpellAbility.Operation.DRAW, "", whoWord)).stream().map(PlayerId::new).findFirst().orElse(object.controllerId());
        PlayerState chooser = state.players().get(player);
        if (step.operation() == SpellAbility.Operation.MAY) {
            return new Question(player, List.of(Amounts.source(object)), 0, 1, Map.of());
        }
        if (step.operation() == SpellAbility.Operation.LOOK) {
            UUID target = firstTarget(object);
            PlayerState shown = target != null && state.players().containsKey(new PlayerId(target)) ? state.players().get(new PlayerId(target)) : chooser;
            return new Question(player, step.amount().equals("hand") ? shown.hand()
                    : shown.library().subList(0, Math.min(shown.library().size(), amount(step.amount(), state, derived, object, player))), 0, 0, Map.of());
        }
        if (step.operation() == SpellAbility.Operation.CHOOSE_OPTION) {
            Map<UUID, String> labels = new LinkedHashMap<>();
            for (String label : step.amount().split("\\|")) labels.put(optionId(label), label);
            return new Question(player, List.copyOf(labels.keySet()), 1, 1, labels);
        }
        UUID source = Amounts.source(object);
        String described = fill(rest, state, derived, object);
        List<UUID> options = switch (step.operation()) {
            case CHOOSE -> {
                List<UUID> found = new ArrayList<>(Targets.all(described, player, source, state, derived).stream().map(CardObjectReference::instanceId).sorted().toList());
                if (described.equals("any")) turnOrder(state).forEach(id -> found.add(id.value()));
                yield found;
            }
            case CHOOSE_HAND -> matching(state, derived, player, source, chooser.hand(), described);
            case CHOOSE_GRAVEYARD -> matching(state, derived, player, source, chooser.graveyard(), described);
            // Sorted, so that the order of the library stays unknown.
            case CHOOSE_LIBRARY -> matching(state, derived, player, source, chooser.library(), described).stream()
                    .sorted(Comparator.comparing((UUID id) -> definition(state, id).name()).thenComparing(Comparator.naturalOrder())).toList();
            case CHOOSE_TOP -> {
                List<UUID> library = state.players().get(firstTarget(object) != null && state.players().containsKey(new PlayerId(firstTarget(object)))
                        ? new PlayerId(firstTarget(object)) : player).library();
                yield library.subList(0, Math.min(library.size(), amount(step.amount().split("-")[0], state, derived, object, player)));
            }
            case CHOOSE_SOURCE -> {
                Set<UUID> sources = new LinkedHashSet<>();
                state.stack().stream().filter(one -> one != object).map(Amounts::source).filter(Objects::nonNull).forEach(sources::add);
                state.players().values().forEach(owner -> sources.addAll(owner.battlefield()));
                yield sources.stream().filter(id -> described.isEmpty() || Targets.matches(described, player, source, state, id, derived.characteristics(id))).toList();
            }
            default -> throw new IllegalStateException("Not a question: " + step.operation());
        };
        if (step.operation() == SpellAbility.Operation.CHOOSE_TOP) return new Question(player, options, options.size(), options.size(), Map.of());
        // "1" exactly one, "0-3" up to three, "0-*" any number.
        String[] range = step.amount().isEmpty() ? new String[] {"1"} : step.amount().split("(?<=\\w)-(?=[\\w*])", 2);
        int most = range[range.length - 1].equals("*") ? options.size() : Math.min(options.size(), amount(range[range.length - 1], state, derived, object, player));
        return new Question(player, options, Math.min(most, amount(range[0], state, derived, object, player)), Math.max(0, most), Map.of());
    }

    private static List<UUID> matching(GameState state, DerivedGameState derived, PlayerId player, UUID source, List<UUID> cards, String filter) {
        return cards.stream().filter(id -> filter.isEmpty() || Targets.matches(filter, player, source, state, id, derived.characteristics(id))).toList();
    }

    // What a step is about

    static UUID firstTarget(StackObject object) { return object.targets().isEmpty() ? null : object.targets().getFirst().targetId(); }

    /**
     * Replaces what a filter gets from the object, such as {@code mv=X} and {@code power<=this_power}, and {@code target_id} and
     * {@code target_controller} in words like {@code blocking=target_id}.
     */
    static String fill(String text, GameState state, DerivedGameState derived, StackObject object) {
        String filter = text;
        if (filter.contains("target_")) {
            UUID target = firstTarget(object);
            filter = filter.replace("target_id", String.valueOf(target))
                    .replace("target_controller", target == null ? "null" : controllerOf(state, derived, target).value().toString());
        }
        if (!filter.matches(".*[<>=](X|this_[a-z]+|least_power)\\b.*")) return filter;
        return Arrays.stream(filter.split(" ")).map(word -> {
            int at = word.lastIndexOf('=');
            String number = at < 0 ? "" : word.substring(at + 1);
            return !number.matches("(X|this_[a-z]+|least_power)(-\\d+)?") ? word
                    : word.substring(0, at + 1) + Amounts.value(number, state, derived, object, null, object.controllerId());
        }).collect(Collectors.joining(" "));
    }

    /** The objects and players a step is about. A permanent that is no longer the same object is left out. */
    private List<UUID> who(GameState state, DerivedGameState derived, StackObject object, SpellAbility step) {
        String word = step.targetFilter();
        if (step.targeted() || word.equals("@target")) return object.targets().stream().filter(target -> unchanged(state, target)).map(TargetReference::targetId).toList();
        PlayerId you = object.controllerId(), opponent = opponentOf(state, you);
        if (word.startsWith("@target ")) {
            return object.targets().stream().filter(target -> unchanged(state, target)).map(TargetReference::targetId).filter(state.cardInstances()::containsKey)
                    .filter(id -> Targets.matches(fill(word.substring(8), state, derived, object), you, Amounts.source(object), state, id, derived.characteristics(id))).toList();
        }
        if (step.affectsAll()) {
            return Targets.all(fill(step.filter(), state, derived, object), you, Amounts.source(object), state, derived).stream()
                    .map(CardObjectReference::instanceId).sorted().toList();
        }
        return switch (word) {
            case "" -> aboutPlayers(step) ? List.of(you.value()) : itself(state, object);
            case "@this" -> itself(state, object);
            case "@this_card" -> {
                CardInstance card = state.cardInstances().get(Amounts.source(object));
                yield card != null && card.zone() == Zone.GRAVEYARD && card.zoneChangeCount() == object.source().object().zoneChangeCount() + 1
                        ? List.of(card.instanceId()) : List.of();
            }
            case "@chosen" -> object.memory().chosen().stream().filter(id -> state.cardInstances().containsKey(id) || state.players().containsKey(new PlayerId(id))).toList();
            case "@enchanted" -> enchanted(state, object);
            case "@event" -> object.memory().event() == null || !unchanged(state, object.memory().event()) ? List.of() : List.of(object.memory().event().targetId());
            case "@you" -> List.of(you.value());
            case "@opponent" -> List.of(opponent.value());
            case "@each" -> turnOrder(state).stream().map(PlayerId::value).toList();
            case "@active" -> List.of(state.activePlayerId().value());
            case "@nonactive" -> List.of(opponentOf(state, state.activePlayerId()).value());
            case "@that_player" -> List.of(object.memory().player().value());
            case "@controller" -> {
                UUID subject = firstTarget(object) != null ? firstTarget(object) : object.memory().event() != null ? object.memory().event().targetId() : Amounts.source(object);
                yield List.of(controllerOf(state, derived, subject).value());
            }
            case "@owner" -> List.of(state.cardInstances().get(firstTarget(object) != null ? firstTarget(object) : Amounts.source(object)).ownerId().value());
            case "@chosen_controller" -> object.memory().chosen().stream().map(id -> controllerOf(state, derived, id).value()).toList();
            case "@enchanted_controller" -> enchanted(state, object).stream().map(id -> controllerOf(state, derived, id).value()).toList();
            default -> throw new IllegalStateException("Unknown word: " + word);
        };
    }

    private static PlayerId controllerOf(GameState state, DerivedGameState derived, UUID id) {
        if (state.players().containsKey(new PlayerId(id))) return new PlayerId(id);
        return state.stack().stream().filter(one -> one.objectId().equals(id) || id.equals(one.cardInstanceId())).findFirst().map(StackObject::controllerId)
                .orElseGet(() -> Amounts.characteristics(state, derived, id).controllerId());
    }

    private static List<UUID> itself(GameState state, StackObject object) {
        if (object.source() == null) return object.cardInstanceId() == null ? List.of() : List.of(object.cardInstanceId());
        CardInstance source = state.cardInstances().get(object.source().object().instanceId());
        return source != null && source.matches(object.source().object()) ? List.of(source.instanceId()) : List.of();
    }

    /** What the source is attached to, or was attached to when it left the battlefield. */
    private static List<UUID> enchanted(GameState state, StackObject object) {
        CardInstance aura = state.cardInstances().get(object.source().object().instanceId());
        if (aura == null || !aura.matches(object.source().object())) {
            Scheduled.LastSeen last = state.scheduled().lastSeen(object.source().object().instanceId());
            if (last == null) return List.of();
            aura = last.card();
        }
        return TriggeredAbilities.enchanted(state, aura).map(CardInstance::instanceId).map(List::of).orElse(List.of());
    }

    private static boolean unchanged(GameState state, TargetReference target) {
        return state.players().containsKey(new PlayerId(target.targetId()))
                || state.stack().stream().anyMatch(object -> object.objectId().equals(target.targetId()))
                || target.stillIdentifies(state.cardInstances().get(target.targetId()));
    }

    private static boolean aboutPlayers(SpellAbility step) {
        return switch (step.operation()) {
            case DAMAGE, DRAW, GAIN_LIFE, LOSE_LIFE, ADD_MANA, DISCARD_AT_RANDOM, DISCARD_HAND, MILL, EXILE_GRAVEYARD, SHUFFLE, POISON, EMPTY_MANA_POOL,
                 REVEAL_HAND, LOSE_GAME, WHEEL_HAND, PAY, PREVENT_DAMAGE_FROM, SHIELD_FROM_CHOSEN, CREATE_TOKEN, EXTRA_TURN, FACT -> true;
            default -> false;
        };
    }

    private int amount(String text, GameState state, DerivedGameState derived, StackObject object, PlayerId player) {
        return Amounts.value(text, state, derived, object, firstTarget(object), player);
    }

    // The steps

    private GameState apply(GameState state, DerivedGameState derived, StackObject object, SpellAbility step, List<EngineEvent> events) {
        PlayerId you = object.controllerId();
        List<UUID> about = Set.of(SpellAbility.Operation.LATER, SpellAbility.Operation.REMEMBER, SpellAbility.Operation.UNIQUE).contains(step.operation())
                && !step.targeted() ? List.of() : who(state, derived, object, step);
        UUID source = Amounts.source(object);
        Set<CardObjectReference> permanents = about.stream().map(state.cardInstances()::get).filter(card -> card != null && card.zone() == Zone.BATTLEFIELD)
                .map(CardInstance::objectReference).collect(Collectors.toCollection(LinkedHashSet::new));
        GameState next = state;
        switch (step.operation()) {
            case DAMAGE, DAMAGE_ALL, DAMAGE_ALL_AND_PLAYERS -> {
                List<UUID> recipients = new ArrayList<>(about);
                if (step.operation() == SpellAbility.Operation.DAMAGE_ALL_AND_PLAYERS) turnOrder(state).forEach(id -> recipients.add(id.value()));
                for (UUID id : recipients) {
                    PlayerId player = state.players().containsKey(new PlayerId(id)) ? new PlayerId(id) : derived.characteristics(id).controllerId();
                    // "Its power" in the amount is about the target or the event, not about whom the damage hits.
                    int amount = Amounts.value(step.amount(), state, derived, object, firstTarget(object), player);
                    next = Damage.deal(next, derived, source, you, id, amount, false, events);
                }
            }
            case DIVIDED_DAMAGE -> {
                int each = amount(step.amount(), state, derived, object, you) / Math.max(1, about.size());
                for (UUID id : about) next = Damage.deal(next, derived, source, you, id, each, false, events);
            }
            case DAMAGE_AND_YOU -> {
                String[] amounts = step.amount().split("/");
                for (UUID id : about) next = Damage.deal(next, derived, source, you, id, amount(amounts[0], state, derived, object, you), false, events);
                next = Damage.deal(next, derived, source, you, you.value(), amount(amounts[1], state, derived, object, you), false, events);
            }
            case DRAIN_OPPONENT -> {
                int amount = amount(step.amount(), state, derived, object, you);
                next = Damage.deal(next, derived, source, you, opponentOf(state, you).value(), amount, false, events);
                next = gainLife(next, derived, you, amount, events);
            }
            case DESTROY, DESTROY_ALL, BURY, BURY_ALL -> {
                boolean regenerate = Set.of(SpellAbility.Operation.DESTROY, SpellAbility.Operation.DESTROY_ALL).contains(step.operation());
                GameState after = Destruction.destroyAll(next, derived, permanents, regenerate);
                int destroyed = (int) permanents.stream().filter(one -> !after.cardInstances().containsKey(one.instanceId())
                        || !after.cardInstances().get(one.instanceId()).matches(one)).count();
                next = remember(after, memory -> memory.with("destroyed", destroyed));
            }
            case DESTROY_AND_GAIN_MANA_VALUE, BURY_CONTROLLER_GAINS_MANA_VALUE -> {
                boolean bury = step.operation() == SpellAbility.Operation.BURY_CONTROLLER_GAINS_MANA_VALUE;
                for (CardObjectReference one : permanents) {
                    DerivedCharacteristics c = derived.characteristics(one.instanceId());
                    next = bury ? Destruction.bury(next, derived, one.instanceId()) : Destruction.destroy(next, derived, one.instanceId());
                    next = gainLife(next, derived, bury ? c.controllerId() : you, c.manaCost().manaValue(), events);
                }
            }
            case SACRIFICE -> {
                for (CardObjectReference one : permanents) next = sacrifice(next, derived, one.instanceId());
            }
            case EXILE -> {
                for (UUID id : about) next = Zones.move(next, id, Zone.EXILE, null, next.stack());
            }
            case EXILE_IF_DIES -> next = next.withScheduled(next.scheduled().with(edit -> edit.exileIfDies.addAll(permanents)));
            case RETURN_TO_HAND -> {
                for (UUID id : about) next = Zones.move(next, id, Zone.HAND, null, next.stack());
                next = remember(next, memory -> memory.with("moved", about.size()));
            }
            case PUT_ON_TOP -> {
                // The first one that was chosen ends up on top.
                for (UUID id : about.reversed()) next = Zones.toLibrary(next, id, !step.amount().equals("bottom"));
            }
            case PUT_ONTO_BATTLEFIELD -> {
                for (UUID id : about) {
                    PlayerId controller = step.amount().contains("owner") ? next.cardInstances().get(id).ownerId() : you;
                    next = Zones.move(next, id, Zone.BATTLEFIELD, controller, next.stack());
                    if (step.amount().contains("tapped")) next = Zones.withCard(next, next.cardInstances().get(id).withTapped(true));
                }
            }
            case EXILE_CONTROLLER_GAINS_POWER -> {
                for (CardObjectReference one : permanents) {
                    DerivedCharacteristics creature = derived.characteristics(one.instanceId());
                    next = Zones.move(next, one.instanceId(), Zone.EXILE, null, next.stack());
                    next = gainLife(next, derived, creature.controllerId(), creature.power() == null ? 0 : creature.power(), events);
                }
            }
            case TAP, TAP_ALL, UNTAP, UNTAP_ALL, TAP_OR_UNTAP, UNTAP_AND_PREVENT_COMBAT_DAMAGE -> {
                for (CardObjectReference one : permanents) {
                    CardInstance card = next.cardInstances().get(one.instanceId());
                    boolean tap = step.operation() == SpellAbility.Operation.TAP_OR_UNTAP ? !card.tapped()
                            : Set.of(SpellAbility.Operation.TAP, SpellAbility.Operation.TAP_ALL).contains(step.operation());
                    next = Zones.withCard(next, card.withTapped(tap));
                    if (step.operation() == SpellAbility.Operation.UNTAP_AND_PREVENT_COMBAT_DAMAGE) {
                        next = next.withScheduled(next.scheduled().preventCombatDamage(one));
                    }
                }
            }
            case REGENERATE -> {
                for (CardObjectReference one : permanents) next = next.withScheduled(next.scheduled().addRegeneration(one));
            }
            case FORBID_REGENERATION -> {
                for (CardObjectReference one : permanents) next = next.withScheduled(next.scheduled().forbidRegeneration(one));
            }
            case PREVENT_ALL_COMBAT_DAMAGE -> next = next.withScheduled(next.scheduled().preventAllCombatDamage());
            case PREVENT_COMBAT_DAMAGE_BY -> next = next.withScheduled(next.scheduled().with(edit -> edit.noDamageBy.addAll(permanents)));
            case PREVENT_DAMAGE -> {
                int amount = step.amount().equals("all") ? -1 : amount(step.amount(), state, derived, object, you);
                if (amount != 0) {
                    for (UUID id : about) next = shield(next, new Shield(id, reference(state, id), amount, false, "", null, "", null));
                }
            }
            case PREVENT_DAMAGE_FROM -> {
                for (UUID id : about) next = shield(next, new Shield(id, reference(state, id), -1, false, step.amount(), null, "", null));
            }
            case SHIELD_FROM_CHOSEN -> {
                for (UUID chosen : object.memory().chosen()) {
                    // The recipient is the target if there is one, and damage can then be moved to the controller.
                    boolean moves = step.amount().equals("redirect");
                    UUID recipient = moves ? firstTarget(object) : you.value();
                    if (recipient != null) {
                        next = shield(next, new Shield(recipient, reference(state, recipient), -1, true, "", chosen, step.amount(),
                                moves ? you.value() : step.amount().equals("reflect") ? source : null));
                    }
                }
            }
            case UNTIL_END_OF_TURN, UNTIL_END_OF_TURN_ALL -> next = change(next, derived, object, step.amount(), permanents, null, null);
            case LASTING -> {
                String[] parts = step.amount().split(" ", 2);
                Set<CardObjectReference> changed = new LinkedHashSet<>(permanents);
                // An effect on a spell continues to apply to the permanent it becomes (CR 400.7a).
                state.stack().stream().filter(one -> about.contains(one.objectId()) && one.cardInstanceId() != null).forEach(one -> {
                    CardObjectReference card = reference(state, one.cardInstanceId());
                    changed.add(card);
                    changed.add(new CardObjectReference(card.instanceId(), card.zoneChangeCount() + 1));
                });
                next = change(next, derived, object, parts[1], changed, object.source() == null ? null : object.source().object(), parts[0]);
            }
            case BECOME_CREATURE -> {
                for (CardObjectReference one : permanents) next = TemporaryEffects.becomeCreature(next, step.amount(), one);
            }
            case ADD_COUNTERS, REMOVE_COUNTERS -> {
                // "max=" is how many counters of the kind there can be.
                String[] parts = step.amount().split(" (max=)?");
                for (CardObjectReference one : permanents) {
                    CardInstance card = next.cardInstances().get(one.instanceId());
                    int count = Amounts.value(parts[0], state, derived, object, one.instanceId(), you), now = card.counters(parts[1]);
                    int after = step.operation() == SpellAbility.Operation.ADD_COUNTERS ? now + Math.max(0, count) : now - count;
                    if (parts.length > 2) after = Math.max(now, Math.min(after, Integer.parseInt(parts[2])));
                    next = Zones.withCard(next, card.withCounters(parts[1], after));
                }
            }
            case GAIN_CONTROL -> {
                for (CardObjectReference one : permanents) {
                    next = Control.gain(next, one.instanceId(), you, object.source() == null ? null : object.source().object(), step.amount());
                }
            }
            case GIVE_CONTROL -> {
                for (CardObjectReference one : permanents) {
                    PlayerId receiver = object.memory().player() != null && step.amount().equals("that_player") ? object.memory().player() : opponentOf(state, you);
                    next = Control.gain(next, one.instanceId(), receiver, null, "forever");
                }
            }
            case REMOVE_FROM_COMBAT -> {
                if (next.combat() != null) {
                    Set<CardObjectReference> remaining = new HashSet<>(next.combat().attackers());
                    remaining.addAll(next.combat().blocks().keySet());
                    remaining.removeAll(permanents);
                    CombatState combat = next.combat().retain(remaining);
                    next = next.withCombat(step.amount().equals("unblock") ? combat.withoutEmptyBlocks(next.combat()) : combat);
                }
            }
            case GAIN_LIFE -> {
                for (UUID id : about) next = gainLife(next, derived, new PlayerId(id), Amounts.value(step.amount(), state, derived, object, firstTarget(object), new PlayerId(id)), events);
            }
            case LOSE_LIFE -> {
                for (UUID id : about) {
                    PlayerState player = next.players().get(new PlayerId(id));
                    next = Zones.withPlayer(next, player.withLifeTotal(player.lifeTotal() - Math.max(0, Amounts.value(step.amount(), state, derived, object, firstTarget(object), player.id()))));
                }
            }
            case POISON -> {
                for (UUID id : about) {
                    PlayerState player = next.players().get(new PlayerId(id));
                    next = Zones.withPlayer(next, player.withPoisonCounters(player.poisonCounters() + amount(step.amount(), state, derived, object, player.id())));
                }
            }
            case ADD_MANA -> {
                // What comes after ">" says which spells the mana can be spent on.
                String[] parts = step.amount().split(">");
                String mana = mana(parts[0], state, derived, object);
                if (parts.length > 1 && !mana.isEmpty()) {
                    next = next.withScheduled(next.scheduled().with(edit -> edit.facts.add(
                            new Scheduled.Fact("restricted:" + mana + ":" + parts[1], you, null, null, 1))));
                }
                for (UUID id : about) {
                    PlayerState player = next.players().get(new PlayerId(id));
                    next = Zones.withPlayer(next, player.withManaPool(player.manaPool().plus(ManaPool.of(mana))));
                }
                if (object.source() != null) events.add(event(EventType.MANA_ADDED, you, source));
            }
            case EMPTY_MANA_POOL -> {
                for (UUID id : about) next = Zones.withPlayer(next, next.players().get(new PlayerId(id)).withManaPool(ManaPool.empty()));
            }
            case DRAW -> {
                for (UUID id : about) next = draw(next, new PlayerId(id), Amounts.value(step.amount(), state, derived, object, firstTarget(object), new PlayerId(id)), events);
            }
            case DISCARD -> {
                for (UUID id : about) next = Zones.discard(next, next.cardInstances().get(id).ownerId(), List.of(id), events);
            }
            case DISCARD_HAND -> {
                // The amount is a filter if only some of the cards are discarded.
                for (UUID id : about) next = Zones.discard(next, new PlayerId(id), matching(state, derived, new PlayerId(id), source, next.players().get(new PlayerId(id)).hand(), step.amount()), events);
            }
            case DISCARD_AT_RANDOM -> {
                for (UUID id : about) {
                    PlayerId player = new PlayerId(id);
                    String[] parts = step.amount().split(" ", 2);
                    List<UUID> hand = new ArrayList<>(matching(state, derived, player, source, next.players().get(player).hand(), parts.length > 1 ? parts[1] : ""));
                    Collections.shuffle(hand, random);
                    next = Zones.discard(next, player, hand.subList(0, Math.min(hand.size(), amount(parts[0], state, derived, object, player))), events);
                }
            }
            case WHEEL_HAND -> {
                List<Integer> sizes = about.stream().map(id -> state.players().get(new PlayerId(id)).hand().size()).toList();
                for (UUID id : about) next = Zones.shuffleIntoLibrary(next, new PlayerId(id), next.players().get(new PlayerId(id)).hand(), random);
                for (int i = 0; i < about.size(); i++) {
                    events.add(event(EventType.LIBRARY_SHUFFLED, new PlayerId(about.get(i)), null));
                    next = draw(next, new PlayerId(about.get(i)), sizes.get(i), events);
                }
            }
            case DISCARD_THEN_DRAW -> {
                List<PlayerId> order = turnOrder(state);
                for (PlayerId id : order) next = Zones.discard(next, id, next.players().get(id).hand(), events);
                for (PlayerId id : order) next = draw(next, id, amount(step.amount(), state, derived, object, id), events);
            }
            case SHUFFLE_THEN_DRAW -> {
                List<PlayerId> order = turnOrder(state);
                for (PlayerId id : order) {
                    List<UUID> returning = new ArrayList<>(next.players().get(id).hand());
                    returning.addAll(next.players().get(id).graveyard());
                    next = Zones.shuffleIntoLibrary(next, id, returning, random);
                    events.add(event(EventType.HAND_AND_GRAVEYARD_SHUFFLED, id, null));
                }
                // The active player draws first (CR 121.2).
                for (PlayerId id : order) next = draw(next, id, amount(step.amount(), state, derived, object, id), events);
            }
            case MILL -> {
                for (UUID id : about) {
                    List<UUID> library = next.players().get(new PlayerId(id)).library();
                    for (UUID card : List.copyOf(library.subList(0, Math.min(library.size(), amount(step.amount(), state, derived, object, new PlayerId(id)))))) {
                        next = Zones.move(next, card, Zone.GRAVEYARD, null, next.stack());
                    }
                }
            }
            case EXILE_GRAVEYARD -> {
                for (UUID id : about) for (UUID card : next.players().get(new PlayerId(id)).graveyard()) next = Zones.move(next, card, Zone.EXILE, null, next.stack());
            }
            case SHUFFLE -> {
                for (UUID id : about) {
                    PlayerState player = next.players().get(new PlayerId(id));
                    next = Zones.shuffleIntoLibrary(next, player.id(), step.amount().equals("graveyard") ? player.graveyard() : List.of(), random);
                    events.add(event(EventType.LIBRARY_SHUFFLED, player.id(), null));
                }
            }
            // Only reached with an empty library; otherwise the player chooses a card first.
            case SEARCH_LIBRARY -> events.add(event(EventType.LIBRARY_SHUFFLED, you, null));
            case REVEAL_HAND -> {
                for (UUID id : about) {
                    for (UUID card : next.players().get(new PlayerId(id)).hand()) events.add(event(EventType.CARD_REVEALED, new PlayerId(id), card));
                }
            }
            case COUNTER, COUNTER_THEN_MANA, COUNTER_OR_DESTROY -> {
                for (UUID id : about) {
                    if (state.cardInstances().containsKey(id)) {
                        next = Destruction.destroy(next, derived, id);
                        continue;
                    }
                    StackObject countered = next.stack().stream().filter(one -> one.objectId().equals(id)).findFirst().orElseThrow();
                    if (Amounts.source(countered) != null) events.add(event(EventType.SPELL_COUNTERED, countered.controllerId(), Amounts.source(countered)));
                    next = SpellEngine.leaveStack(next, countered, Zone.GRAVEYARD);
                    if (step.operation() == SpellAbility.Operation.COUNTER_THEN_MANA) {
                        int value = definition(state, Amounts.source(countered)).manaCost().manaValueOnStack(countered.chosenX());
                        next = next.withScheduled(next.scheduled().addMana(new Scheduled.DelayedMana(you, source, value)));
                    }
                }
            }
            case CREATE_TOKEN -> {
                int space = step.amount().indexOf(' ');
                boolean counted = space > 0 && !step.amount().substring(0, space).matches("[A-Z][a-z']+.*");
                int count = counted ? amount(step.amount().substring(0, space), state, derived, object, you) : 1;
                String name = counted ? step.amount().substring(space + 1) : step.amount();
                for (int i = 0; i < count; i++) next = createToken(next, name, you, object);
            }
            case EXTRA_TURN -> next = next.withScheduled(next.scheduled().addExtraTurn(you));
            case LATER -> next = later(next, object, step);
            case REMEMBER -> {
                if (step.targetFilter().startsWith("note:")) {
                    int option = object.memory().numbers().getOrDefault("option", 0);
                    String label = step.amount().split("\\|")[Math.min(option, step.amount().split("\\|").length - 1)];
                    for (UUID id : itself(state, object)) {
                        CardInstance card = next.cardInstances().get(id);
                        for (String kind : card.counters().keySet()) if (kind.startsWith(step.targetFilter())) card = card.withCounters(kind, 0);
                        next = Zones.withCard(next, card.withCounters(step.targetFilter() + COLORS.getOrDefault(label, label), 1));
                    }
                } else {
                    int number = amount(step.amount(), state, derived, object, you);
                    next = remember(next, memory -> memory.with(step.targetFilter(), number));
                }
            }
            case TARGET -> { }
            case FACT -> {
                for (UUID id : about) {
                    PlayerId player = state.players().containsKey(new PlayerId(id)) ? new PlayerId(id) : you;
                    next = next.withScheduled(next.scheduled().with(edit -> edit.facts.add(new Scheduled.Fact(step.amount(), player, reference(state, id), id, 1))));
                }
            }
            case REVEAL -> about.forEach(id -> events.add(event(EventType.CARD_REVEALED, state.cardInstances().get(id).ownerId(), id)));
            case DRAIN -> {
                for (UUID id : about) {
                    int before = events.size();
                    PlayerState player = state.players().get(new PlayerId(id));
                    Integer most = player != null ? Integer.valueOf(player.lifeTotal()) : derived.characteristics(id).toughness();
                    next = Damage.deal(next, derived, source, you, id, amount(step.amount(), state, derived, object, you), false, events);
                    int dealt = events.subList(before, events.size()).stream().filter(event -> event.type() == EventType.DAMAGE_DEALT).mapToInt(EngineEvent::amount).sum();
                    next = gainLife(next, derived, you, Math.min(dealt, most == null ? 0 : most), events);
                }
            }
            case FLIP_COIN -> {
                boolean heads = random.nextBoolean();
                events.add(new EngineEvent(EventType.COIN_FLIPPED, you.value(), source, null, heads ? 1 : 0, null));
                next = remember(next, memory -> memory.with("yes", heads ? 1 : 0));
            }
            case LOSE_GAME -> next = next.withScheduled(next.scheduled().with(edit ->
                    about.forEach(id -> edit.facts.add(new Scheduled.Fact("loses", new PlayerId(id), null, null, 1)))));
            case GAME_IS_A_DRAW -> next = next.withScheduled(next.scheduled().with(edit ->
                    turnOrder(state).forEach(id -> edit.facts.add(new Scheduled.Fact("loses", id, null, null, 1)))));
            // Only reached when Chaos Orb has left the battlefield, and then nothing is flipped.
            case FLIP_ORB -> { }
            case UNIQUE -> next = new UniqueEffects(this, random, project).apply(next, derived, object, step, about, events);
            default -> throw new IllegalStateException("This step needs choices: " + step.operation());
        }
        return next;
    }

    /** The letters of the mana: {@code BBB}, {@code <amount>*C}, or with {@code chosen} the color of the latest option. */
    private String mana(String text, GameState state, DerivedGameState derived, StackObject object) {
        int star = text.indexOf('*');
        String letters = star < 0 ? text : text.substring(star + 1);
        if (letters.equals("chosen")) letters = "WUBRG".substring(object.memory().numbers().get("option"), object.memory().numbers().get("option") + 1);
        return letters.repeat(star < 0 ? 1 : Math.max(0, amount(text.substring(0, star), state, derived, object, object.controllerId())));
    }

    /** An effect on these permanents until end of turn, or with another duration. */
    private static GameState change(GameState state, DerivedGameState derived, StackObject object, String change, Set<CardObjectReference> permanents,
                                    CardObjectReference source, String duration) {
        int option = object.memory().numbers().getOrDefault("option", 0);
        // The change can have a choice in it, such as <flying|trample>.
        String text = change;
        while (text.contains("<")) {
            String[] options = text.substring(text.indexOf('<') + 1, text.indexOf('>')).split("\\|");
            text = text.substring(0, text.indexOf('<')) + options[Math.min(option, options.length - 1)] + text.substring(text.indexOf('>') + 1);
        }
        GameState next = state;
        for (CardObjectReference one : permanents) {
            java.util.function.ToIntFunction<String> number = amount -> Amounts.value(amount, state, derived, object, one.instanceId(), object.controllerId());
            next = duration == null ? TemporaryEffects.add(next, text, number, Set.of(one))
                    : TemporaryEffects.addLasting(next, text, number, Set.of(one), source, duration, object.controllerId());
        }
        return next;
    }

    private static GameState shield(GameState state, Shield shield) {
        return state.withScheduled(state.scheduled().with(edit -> edit.shields.add(shield)));
    }

    private static CardObjectReference reference(GameState state, UUID id) {
        return state.cardInstances().containsKey(id) ? state.cardInstances().get(id).objectReference() : null;
    }

    static GameState sacrifice(GameState state, DerivedGameState derived, UUID permanent) {
        CardObjectReference ref = state.cardInstances().get(permanent).objectReference();
        return Zones.bury(state.withScheduled(state.scheduled().with(edit ->
                edit.facts.add(new Scheduled.Fact("sacrificed", state.cardInstances().get(permanent).controllerId(), ref, null, 1)))), derived, permanent);
    }

    /** "If you would gain life, draw that many cards instead" is {@code draws_instead_of_life}. */
    GameState gainLife(GameState state, DerivedGameState derived, PlayerId id, int amount, List<EngineEvent> events) {
        if (amount <= 0) return state;
        PlayerState player = state.players().get(id);
        return Damage.has(derived, player, "draws_instead_of_life") ? draw(state, id, amount, events)
                : Zones.withPlayer(state, player.withLifeTotal(player.lifeTotal() + amount));
    }

    GameState draw(GameState state, PlayerId player, int count, List<EngineEvent> events) {
        GameState next = state;
        for (int i = 0; i < count; i++) {
            EngineResult draw = actions.drawCard(next, player);
            events.addAll(draw.events());
            next = draw.state();
        }
        return next;
    }

    /**
     * Sets up steps for later. The amount says when: {@code end_step}, {@code end_of_combat}, or {@code upkeep},
     * {@code draw_step} and {@code upkeep_after_next} of the controller; with {@code target_} in front, of the target's controller.
     */
    private GameState later(GameState state, StackObject object, SpellAbility step) {
        String moment = step.amount();
        PlayerId player = moment.startsWith("target_") ? controllerOf(state, project.apply(state), firstTarget(object)) : moment.startsWith("event_") ? object.memory().player()
                : object.controllerId();
        moment = moment.replaceFirst("^(target|event)_", "");
        GameStep when = switch (moment) {
            case "end_step" -> GameStep.END_STEP;
            case "end_of_combat" -> GameStep.END_COMBAT;
            case "upkeep" -> GameStep.UPKEEP;
            case "draw_step" -> GameStep.DRAW;
            default -> throw new IllegalStateException("Unknown moment: " + moment);
        };
        boolean anyone = when == GameStep.END_STEP || when == GameStep.END_COMBAT;
        StackObject ability = new StackObject(UUID.randomUUID(), StackObjectKind.TRIGGERED_ABILITY, object.controllerId(), null, Amounts.source(object),
                LATER + step.targetFilter().replace("+++", "&"), object.targets(), null,
                object.source() != null ? object.source() : new StackObject.SourceSnapshot(state.cardInstances().get(Amounts.source(object)).objectReference(), false),
                object.chosenX(), object.memory());
        // "The next end step" is the one of a later turn if this turn's has already begun.
        boolean passed = state.step().ordinal() >= when.ordinal() && (anyone || state.activePlayerId().equals(player));
        return state.withScheduled(state.scheduled().with(edit -> edit.delayed.add(new Scheduled.Delayed(when, anyone ? null : player, ability, state.turnNumber(), passed))));
    }

    /** Adds a trigger below the resolving object, so that the top of the stack stays the same. */
    static GameState addBelowTop(GameState state, StackObject added) {
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(stack.size() - 1, added);
        return Zones.withStack(state, stack);
    }

    static GameState createToken(GameState state, String name, PlayerId controller, StackObject by) {
        CardDefinition definition = CardCatalog.token(name);
        CardInstance token = CardInstance.token(UUID.randomUUID(), definition.oracleId(), controller, controller, state.revision() + 1);
        if (by != null && Amounts.source(by) != null) token = token.withCounters("note:created_by=" + Amounts.source(by), 1);
        return state.withToken(definition, token);
    }

    // Small helpers

    static PlayerId opponentOf(GameState state, PlayerId player) {
        return state.players().keySet().stream().filter(id -> !id.equals(player)).findFirst().orElseThrow();
    }

    /** The active player first (CR 101.4). */
    static List<PlayerId> turnOrder(GameState state) { return List.of(state.activePlayerId(), opponentOf(state, state.activePlayerId())); }

    static CardDefinition definition(GameState state, UUID card) {
        return state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId());
    }

    private static EngineEvent event(EventType type, PlayerId player, UUID card) { return EngineEvent.of(type, player.value(), card); }
}
