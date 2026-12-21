package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.PauseReason;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.util.*;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * Casting spells, resolving them, and activating abilities.
 *
 * <p>Supported: permanents, Auras that enchant permanents, and instants and sorceries with one
 * {@link SpellAbility}. A card whose rules text is not covered by ability keys cannot be cast, so a missing
 * implementation is visible instead of silently playing as a blank card.
 */
public final class SpellEngine {
    /**
     * @param targetId    a permanent, player or stack object; null for a spell without a target
     * @param payment     the exact mana to spend; see {@link ManaPool#suggestPayment} and {@link #totalCost}
     * @param moreTargets targets after the first, for a spell that can have several
     */
    public record CastRequest(UUID cardId, UUID targetId, int chosenX, ManaPool payment, List<UUID> moreTargets) {
        public CastRequest(UUID cardId, UUID targetId, int chosenX, ManaPool payment) {
            this(cardId, targetId, chosenX, payment, List.of());
        }

        public CastRequest {
            Objects.requireNonNull(cardId, "cardId is required");
            Objects.requireNonNull(payment, "payment is required");
            moreTargets = List.copyOf(moreTargets);
        }

        private List<UUID> targets() {
            List<UUID> all = new ArrayList<>(moreTargets);
            if (targetId != null) all.addFirst(targetId);
            return all;
        }
    }

    /** What a spell costs with this many targets. */
    public static ManaCost totalCost(CardDefinition card, int targets) {
        ManaCost cost = card.manaCost();
        return !dividesDamage(card) || targets < 2 ? cost : new ManaCost(cost.generic() + targets - 1, cost.white(), cost.blue(),
                cost.black(), cost.red(), cost.green(), cost.colorless(), cost.xSymbols());
    }

    static boolean dividesDamage(CardDefinition card) {
        return SpellAbility.of(card.abilities()).filter(SpellAbility::dividesDamage).isPresent();
    }

    /** "You may have this enter as a copy of any artifact on the battlefield, except it's an enchantment in addition." */
    static final String ENTERS_AS_COPY_OF_ARTIFACT = "enters_as_copy_of_artifact";

    private final GameEngine actions = new GameEngine();

    /** Whether the engine implements everything this card does as a spell and as a permanent. */
    public static boolean isSupported(CardDefinition card) {
        if (card.isLand()) return false;
        if (isInstantOrSorcery(card)) return SpellAbility.of(card.abilities()).isPresent();
        String enchant = card.oracleText().lines().filter(line -> line.startsWith("Enchant ")).findFirst().orElse("");
        if (enchant.contains("graveyard") || enchant.contains("player")) return false;
        String remaining = card.oracleText().replaceAll("\\([^)]*\\)", "").replace(enchant, "");
        return remaining.isBlank() || card.abilities().stream().anyMatch(key -> !key.equals(TriggeredAbilities.ARABIAN_NIGHTS));
    }

    EngineResult cast(GameState state, DerivedGameState derived, PlayerId actor, CastRequest request) {
        requirePriority(state, actor);
        PlayerState player = state.players().get(actor);
        if (!player.hand().contains(request.cardId())) throw new GameRuleViolation("The card must be in the player's hand");
        CardDefinition card = definition(state, request.cardId());
        if (card.isLand()) throw new GameRuleViolation("A land cannot be cast");
        if (!isSupported(card)) throw new GameRuleViolation("This card is not supported yet: " + card.name());
        if (TriggeredAbilities.isForbidden(state, card)) throw new GameRuleViolation("City in a Bottle keeps this spell from being cast");
        // CR 117.1a
        boolean sorceryTiming = actor.equals(state.activePlayerId()) && state.stack().isEmpty()
                && (state.step() == GameStep.PRECOMBAT_MAIN || state.step() == GameStep.POSTCOMBAT_MAIN);
        if (!hasType(card, "Instant") && !sorceryTiming) {
            throw new GameRuleViolation("This spell can only be cast in your main phase while the stack is empty");
        }

        int x = request.chosenX();
        if (x < 0 || x > 0 && card.manaCost().xSymbols() == 0) throw new GameRuleViolation("Invalid value for X");
        List<TargetReference> targets = List.of();
        List<UUID> chosen = request.targets();
        if (needsTarget(card)) {
            if (chosen.isEmpty()) throw new GameRuleViolation("This spell requires a target");
            if (chosen.size() > 1 && !dividesDamage(card)) throw new GameRuleViolation("This spell has only one target");
            if (new HashSet<>(chosen).size() != chosen.size()) throw new GameRuleViolation("The targets must be different");
            targets = chosen.stream().map(id -> findTarget(card, request.cardId(), actor, state, derived, id)
                    .orElseThrow(() -> new GameRuleViolation("Illegal target"))).toList();
        } else if (!chosen.isEmpty()) {
            throw new GameRuleViolation("This spell has no target");
        }

        ManaPool payment = request.payment();
        // Comparing X with the payment first keeps an absurd X from overflowing the cost calculation.
        if (!player.manaPool().contains(payment) || x > payment.total() || !payment.paysExactly(totalCost(card, targets.size()), x)) {
            throw new GameRuleViolation("The payment does not match the cost or the available mana");
        }

        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(StackObject.spell(actor, request.cardId(), targets, x));
        GameState paid = withPlayer(state, player.withManaPool(player.manaPool().minus(payment)));
        GameState onStack = Zones.move(paid, request.cardId(), Zone.STACK, actor, stack);
        return new EngineResult(keepPriority(onStack, actor), List.of(EngineEvent.aimed(EventType.SPELL_CAST,
                actor.value(), request.cardId(), request.targetId())));
    }

    /**
     * Resolves a spell that is on top of the stack. A spell that needs a choice stays there, and the state is then
     * paused; {@link PausedEffects} completes it.
     */
    EngineResult resolve(GameState state, DerivedGameState derived, StackObject onStack, RandomGenerator random) {
        UUID cardId = onStack.cardInstanceId();
        PlayerId controller = onStack.controllerId();
        CardDefinition card = definition(state, cardId);
        // Only targets that are still legal are affected; without any, the spell does not resolve (CR 608.2b).
        StackObject spell = onStack.withTargets(onStack.targets().stream()
                .filter(target -> Targets.unchanged(target, findTarget(card, cardId, controller, state, derived, target.targetId()))).toList());
        if (spell.targets().isEmpty() && !onStack.targets().isEmpty()) {
            return new EngineResult(leaveStack(state, spell, Zone.GRAVEYARD),
                    List.of(event(EventType.SPELL_DID_NOT_RESOLVE, controller, cardId)));
        }
        List<EngineEvent> events = new ArrayList<>();
        GameState next;
        if (isInstantOrSorcery(card)) {
            SpellAbility ability = SpellAbility.of(card.abilities()).orElseThrow();
            PauseReason pause = switch (ability.operation()) {
                case SEARCH_LIBRARY -> state.players().get(controller).library().isEmpty() ? null : PauseReason.SEARCH_LIBRARY;
                case BALANCE -> PauseReason.BALANCE;
                case RECALL -> PauseReason.RECALL_DISCARD;
                default -> null;
            };
            if (pause != null) return pause(state, pause, controller, spell.chosenX());
            // The spell stays on the stack until its instructions are done (CR 608.2n).
            next = leaveStack(applyEffect(state, derived, spell, ability, random, events), spell, Zone.GRAVEYARD);
        } else {
            if (card.abilities().contains(ENTERS_AS_COPY_OF_ARTIFACT)) return pause(state, PauseReason.COPY_ARTIFACT, controller, 0);
            next = leaveStack(state, spell, Zone.BATTLEFIELD);
            if (!spell.targets().isEmpty()) next = attach(next, cardId, spell.targets().getFirst());
        }
        events.add(event(EventType.SPELL_RESOLVED, controller, cardId));
        return new EngineResult(next, events);
    }

    /** For Balance the number is the first round, so it starts at zero; for Recall it is X. */
    private static EngineResult pause(GameState state, PauseReason reason, PlayerId player, int number) {
        return new EngineResult(state.withScheduled(state.scheduled().pause(reason, player, number)), List.of());
    }

    /**
     * Activates an ability of a permanent that uses the stack. Its costs are paid now (CR 602.2).
     *
     * @param key the ability; may be null if the permanent has only one
     */
    EngineResult activateAbility(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId, String key, UUID targetId) {
        requirePriority(state, actor);
        CardInstance permanent = state.cardInstances().get(permanentId);
        if (permanent == null || permanent.zone() != Zone.BATTLEFIELD) throw new GameRuleViolation("The permanent is not on the battlefield");
        List<ActivatedAbility> abilities = ActivatedAbility.all(derived.characteristics(permanentId).abilities()).stream()
                .filter(ability -> key == null || ability.key().equals(key)).toList();
        if (abilities.isEmpty()) throw new GameRuleViolation("The permanent does not have such an ability");
        if (abilities.size() > 1) throw new GameRuleViolation("Say which ability to use");
        ActivatedAbility ability = abilities.getFirst();
        requireController(derived, actor, permanent);
        if (ability.tap()) requireCanTap(state, derived, actor, permanent);
        PlayerState player = state.players().get(actor);
        ManaPool payment = player.manaPool().suggestPayment(ability.manaCost(), 0)
                .orElseThrow(() -> new GameRuleViolation("There is not enough mana in the mana pool"));
        String unmet = ability.unmetCondition(state, actor);
        if (unmet != null) throw new GameRuleViolation(unmet);
        if (player.lifeTotal() < ability.life()) throw new GameRuleViolation("There is not enough life to pay");
        if (!ability.effect().targeted() && targetId != null) throw new GameRuleViolation("This ability has no target");
        if (ability.effect().targeted() && targetId == null) throw new GameRuleViolation("This ability requires a target");
        List<TargetReference> targets = !ability.effect().targeted() ? List.of()
                : List.of(Targets.find(ability.effect().targetFilter(), actor, permanentId, state, derived, targetId)
                        .orElseThrow(() -> new GameRuleViolation("Illegal target")));
        CardInstance source = ability.tap() ? permanent.withTapped(true) : permanent;
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(StackObject.ability(StackObjectKind.ACTIVATED_ABILITY, actor, source, ability.key(), targets));
        GameState next = withCard(withPlayer(state, player.withManaPool(player.manaPool().minus(payment))
                .withLifeTotal(player.lifeTotal() - ability.life())), source);
        next = ability.sacrifice() ? Zones.move(next, permanentId, Zone.GRAVEYARD, null, stack)
                : next.next(next.players(), next.cardInstances(), stack, next.step(), next.priority());
        return new EngineResult(keepPriority(next, actor),
                List.of(EngineEvent.aimed(EventType.ABILITY_ACTIVATED, actor.value(), permanentId, targetId)));
    }

    /** Resolves an activated ability that has been taken off the stack; nothing happens if its target is gone (CR 608.2b). */
    EngineResult resolveAbility(GameState state, DerivedGameState derived, StackObject object, RandomGenerator random) {
        SpellAbility effect = ActivatedAbility.parse(object.abilityKey()).effect();
        if (effect.targeted()) {
            TargetReference target = object.targets().getFirst();
            if (!Targets.unchanged(target, Targets.find(effect.targetFilter(), object.controllerId(), object.sourceCardInstanceId(), state, derived, target.targetId()))) {
                return new EngineResult(state, List.of());
            }
        }
        List<EngineEvent> events = new ArrayList<>();
        return new EngineResult(applyEffect(state, derived, object, effect, random, events), events);
    }

    List<ManaAbility> manaAbilities(GameState state, DerivedGameState derived, UUID permanentId) {
        CardInstance permanent = state.cardInstances().get(permanentId);
        if (permanent == null || permanent.zone() != Zone.BATTLEFIELD) return List.of();
        DerivedCharacteristics characteristics = derived.characteristics(permanentId);
        List<ManaAbility> abilities = new ArrayList<>(ManaAbility.of(characteristics));
        if (characteristics.abilities().contains(ManaAbility.LIKE_OPPONENTS_LANDS)) {
            // What a land could produce does not depend on whether it is tapped (CR 106.7).
            String colors = state.cardInstances().values().stream().filter(card -> card.zone() == Zone.BATTLEFIELD)
                    .map(card -> derived.characteristics(card.instanceId()))
                    .filter(land -> land.isLand() && !land.controllerId().equals(characteristics.controllerId()))
                    .flatMap(land -> ManaAbility.of(land).stream()).map(ManaAbility::mana).collect(Collectors.joining());
            for (String color : List.of("W", "U", "B", "R", "G")) {
                if (colors.contains(color)) abilities.add(new ManaAbility(color, false));
            }
        }
        return abilities;
    }

    EngineResult activateManaAbility(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId,
                                     ManaAbility ability) {
        requirePriority(state, actor);
        EngineResult made = makeMana(state, derived, actor, permanentId, ability);
        return new EngineResult(keepPriority(made.state(), actor), made.events());
    }

    /** Uses a mana ability without checking priority, because it can also be used while paying (CR 605.3a). */
    EngineResult makeMana(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId, ManaAbility ability) {
        if (!manaAbilities(state, derived, permanentId).contains(ability)) {
            throw new GameRuleViolation("The permanent does not have this mana ability");
        }
        CardInstance permanent = state.cardInstances().get(permanentId);
        requireCanTap(state, derived, actor, permanent);
        PlayerState player = state.players().get(actor);
        GameState next = withCard(state, permanent.withTapped(true));
        next = withPlayer(next, player.withManaPool(player.manaPool().plus(ManaPool.of(ability.mana()))));
        if (ability.sacrifice()) next = Zones.move(next, permanentId, Zone.GRAVEYARD, null, next.stack());
        return new EngineResult(next, List.of(event(EventType.MANA_ADDED, actor, permanentId)));
    }

    boolean canMakeMana(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId, ManaAbility ability) {
        try {
            makeMana(state, derived, actor, permanentId, ability);
            return true;
        } catch (GameRuleViolation cannotBeUsed) {
            return false;
        }
    }

    private static void requireController(DerivedGameState derived, PlayerId actor, CardInstance permanent) {
        if (!derived.characteristics(permanent.instanceId()).controllerId().equals(actor)) {
            throw new GameRuleViolation("Only its controller may activate this ability");
        }
    }

    private static void requireCanTap(GameState state, DerivedGameState derived, PlayerId actor, CardInstance permanent) {
        requireController(derived, actor, permanent);
        DerivedCharacteristics characteristics = derived.characteristics(permanent.instanceId());
        if (permanent.tapped()) throw new GameRuleViolation("The permanent is already tapped");
        if (characteristics.isCreature() && !characteristics.abilities().contains(CombatEngine.HASTE)
                && !state.presentSinceControllersTurnBegan(permanent)) {
            throw new GameRuleViolation("This creature has not been under its controller's control since their turn began");
        }
    }

    private GameState applyEffect(GameState state, DerivedGameState derived, StackObject spell, SpellAbility ability,
                                  RandomGenerator random, List<EngineEvent> events) {
        TargetReference target = ability.targeted() ? spell.targets().getFirst() : null;
        UUID targetId = target == null ? null : target.targetId();
        boolean playerTarget = target == null || target.targetType().equals("player");
        PlayerState player = !playerTarget ? null
                : state.players().get(target == null ? spell.controllerId() : new PlayerId(targetId));
        return switch (ability.operation()) {
            case DAMAGE -> damage(state, derived, spell, playerTarget ? player.id().value() : targetId, ability.amount(spell.chosenX()), events);
            case DIVIDED_DAMAGE -> {
                int each = ability.amount(spell.chosenX()) / spell.targets().size();
                GameState next = state;
                for (TargetReference one : spell.targets()) next = damage(next, derived, spell, one.targetId(), each, events);
                yield next;
            }
            case UNTAP_AND_PREVENT_COMBAT_DAMAGE -> {
                CardInstance creature = state.cardInstances().get(targetId);
                yield withCard(state, creature.withTapped(false))
                        .withScheduled(state.scheduled().preventCombatDamage(creature.objectReference()));
            }
            case BECOME_CREATURE -> {
                CardObjectReference source = spell.source().object();
                CardInstance current = state.cardInstances().get(source.instanceId());
                yield current.matches(source) ? TemporaryEffects.becomeCreature(state, ability.amount(), source) : state;
            }
            case GAIN_LIFE -> withPlayer(state, player.withLifeTotal(player.lifeTotal() + ability.amount(spell.chosenX())));
            case ADD_MANA -> withPlayer(state, player.withManaPool(player.manaPool().plus(ManaPool.of(ability.amount()))));
            case DRAW -> draw(state, player.id(), ability.amount(spell.chosenX()), events);
            case DAMAGE_AND_YOU -> {
                String[] amounts = ability.amount().split("/");
                GameState next = damage(state, derived, spell, targetId, Integer.parseInt(amounts[0]), events);
                yield damage(next, derived, spell, spell.controllerId().value(), Integer.parseInt(amounts[1]), events);
            }
            case DRAIN_OPPONENT -> {
                int amount = ability.amount(spell.chosenX());
                PlayerId opponent = turnOrder(state).stream().filter(id -> !id.equals(spell.controllerId())).findFirst().orElseThrow();
                GameState next = damage(state, derived, spell, opponent.value(), amount, events);
                PlayerState you = next.players().get(spell.controllerId());
                yield withPlayer(next, you.withLifeTotal(you.lifeTotal() + amount));
            }
            case DAMAGE_ALL, DAMAGE_ALL_AND_PLAYERS -> {
                GameState next = state;
                for (CardObjectReference creature : affected(state, derived, spell, ability)) {
                    next = damage(next, derived, spell, creature.instanceId(), ability.amount(spell.chosenX()), events);
                }
                if (ability.operation() == SpellAbility.Operation.DAMAGE_ALL_AND_PLAYERS) {
                    for (PlayerId id : turnOrder(state)) next = damage(next, derived, spell, id.value(), ability.amount(spell.chosenX()), events);
                }
                yield next;
            }
            case DESTROY -> Destruction.destroy(state, targetId);
            case BURY -> Destruction.bury(state, targetId);
            case DESTROY_ALL -> Destruction.destroyAll(state, affected(state, derived, spell, ability), true);
            case BURY_ALL -> Destruction.destroyAll(state, affected(state, derived, spell, ability), false);
            case DESTROY_AND_GAIN_MANA_VALUE, BURY_CONTROLLER_GAINS_MANA_VALUE -> {
                DerivedCharacteristics permanent = derived.characteristics(targetId);
                boolean bury = ability.operation() == SpellAbility.Operation.BURY_CONTROLLER_GAINS_MANA_VALUE;
                GameState next = bury ? Destruction.bury(state, targetId) : Destruction.destroy(state, targetId);
                PlayerState gains = next.players().get(bury ? permanent.controllerId() : spell.controllerId());
                yield withPlayer(next, gains.withLifeTotal(gains.lifeTotal() + permanent.manaCost().manaValue()));
            }
            case TAP, UNTAP, TAP_ALL, UNTAP_ALL -> {
                boolean tap = Set.of(SpellAbility.Operation.TAP, SpellAbility.Operation.TAP_ALL).contains(ability.operation());
                GameState next = state;
                for (CardObjectReference permanent : affected(state, derived, spell, ability)) {
                    next = withCard(next, next.cardInstances().get(permanent.instanceId()).withTapped(tap));
                }
                yield next;
            }
            case REGENERATE -> {
                Scheduled scheduled = state.scheduled();
                for (CardObjectReference permanent : affected(state, derived, spell, ability)) scheduled = scheduled.addRegeneration(permanent);
                yield state.withScheduled(scheduled);
            }
            case FORBID_REGENERATION -> state.withScheduled(state.scheduled()
                    .forbidRegeneration(state.cardInstances().get(targetId).objectReference()));
            case PREVENT_ALL_COMBAT_DAMAGE -> state.withScheduled(state.scheduled().preventAllCombatDamage());
            case DISCARD_AT_RANDOM -> {
                List<UUID> hand = new ArrayList<>(player.hand());
                Collections.shuffle(hand, random);
                yield Zones.discard(state, player.id(), hand.subList(0, Math.min(hand.size(), ability.amount(spell.chosenX()))), events);
            }
            case MILL -> {
                List<UUID> top = player.library().subList(0, Math.min(player.library().size(), ability.amount(spell.chosenX())));
                GameState next = state;
                for (UUID milled : top) next = Zones.move(next, milled, Zone.GRAVEYARD, null, next.stack());
                yield next;
            }
            case EXILE_GRAVEYARD -> {
                GameState next = state;
                for (UUID exiled : player.graveyard()) next = Zones.move(next, exiled, Zone.EXILE, null, next.stack());
                yield next;
            }
            case PUT_ONTO_BATTLEFIELD -> Zones.move(state, targetId, Zone.BATTLEFIELD, spell.controllerId(), state.stack());
            case COUNTER_OR_DESTROY -> target.targetType().equals("spell")
                    ? counter(state, targetId, events) : Destruction.destroy(state, targetId);
            case RETURN_TO_HAND -> Zones.move(state, targetId, Zone.HAND, null, state.stack());
            case EXILE_CONTROLLER_GAINS_POWER -> {
                DerivedCharacteristics creature = derived.characteristics(targetId);
                GameState exiled = Zones.move(state, targetId, Zone.EXILE, null, state.stack());
                PlayerState gains = exiled.players().get(creature.controllerId());
                int power = creature.power() == null ? 0 : Math.max(0, creature.power());
                yield withPlayer(exiled, gains.withLifeTotal(gains.lifeTotal() + power));
            }
            case UNTIL_END_OF_TURN, UNTIL_END_OF_TURN_ALL -> TemporaryEffects.add(state, ability.amount(), spell.chosenX(),
                    affected(state, derived, spell, ability));
            case COUNTER, COUNTER_THEN_MANA -> {
                StackObject countered = onStack(state, targetId);
                GameState next = counter(state, targetId, events);
                if (ability.operation() == SpellAbility.Operation.COUNTER) yield next;
                int value = definition(state, countered.cardInstanceId()).manaCost().manaValueOnStack(countered.chosenX());
                yield next.withScheduled(next.scheduled().addMana(
                        new Scheduled.DelayedMana(spell.controllerId(), spell.cardInstanceId(), value)));
            }
            case BALANCE, RECALL -> throw new IllegalStateException("This spell needs choices");
            // Only reached when Chaos Orb has left the battlefield, and then nothing is flipped.
            case FLIP_ORB -> state;
            case EXTRA_TURN -> state.withScheduled(state.scheduled().addExtraTurn(spell.controllerId()));
            // Only reached with an empty library; otherwise the player chooses a card first.
            case SEARCH_LIBRARY -> {
                events.add(event(EventType.LIBRARY_SHUFFLED, spell.controllerId(), null));
                yield state;
            }
            case DISCARD_THEN_DRAW -> {
                List<PlayerId> order = turnOrder(state);
                GameState next = state;
                for (PlayerId id : order) next = Zones.discard(next, id, next.players().get(id).hand(), events);
                for (PlayerId id : order) next = draw(next, id, ability.amount(spell.chosenX()), events);
                yield next;
            }
            case SHUFFLE_THEN_DRAW -> {
                List<PlayerId> order = turnOrder(state);
                GameState next = state;
                for (PlayerId id : order) {
                    List<UUID> returning = new ArrayList<>(next.players().get(id).hand());
                    returning.addAll(next.players().get(id).graveyard());
                    next = Zones.shuffleIntoLibrary(next, id, returning, random);
                    events.add(event(EventType.HAND_AND_GRAVEYARD_SHUFFLED, id, null));
                }
                // The active player draws first (CR 121.2).
                for (PlayerId id : order) next = draw(next, id, ability.amount(spell.chosenX()), events);
                yield next;
            }
        };
    }

    /** The permanents an effect changes: its target, everything that matches, the source itself, or what the source is attached to. */
    private static Set<CardObjectReference> affected(GameState state, DerivedGameState derived, StackObject spell, SpellAbility ability) {
        if (ability.targeted()) return Set.of(state.cardInstances().get(spell.targets().getFirst().targetId()).objectReference());
        if (!ability.targetFilter().isEmpty() && !ability.targetFilter().equals(SpellAbility.ENCHANTED)) {
            return Targets.all(ability.targetFilter(), spell.controllerId(), sourceId(spell), state, derived);
        }
        CardInstance source = state.cardInstances().get(spell.source().object().instanceId());
        if (!source.matches(spell.source().object())) return Set.of();
        if (ability.targetFilter().isEmpty()) return Set.of(source.objectReference());
        return TriggeredAbilities.enchanted(state, source).map(CardInstance::objectReference).map(Set::of).orElse(Set.of());
    }

    /** The card that a spell is, or whose ability it is. */
    private static UUID sourceId(StackObject object) {
        return object.cardInstanceId() != null ? object.cardInstanceId() : object.sourceCardInstanceId();
    }

    private static StackObject onStack(GameState state, UUID objectId) {
        return state.stack().stream().filter(object -> object.objectId().equals(objectId)).findFirst().orElseThrow();
    }

    private static GameState counter(GameState state, UUID objectId, List<EngineEvent> events) {
        StackObject countered = onStack(state, objectId);
        events.add(event(EventType.SPELL_COUNTERED, countered.controllerId(), countered.cardInstanceId()));
        return leaveStack(state, countered, Zone.GRAVEYARD);
    }

    /** The active player first (CR 101.4). */
    private static List<PlayerId> turnOrder(GameState state) {
        return state.players().keySet().stream().sorted(Comparator.comparing(id -> !id.equals(state.activePlayerId()))).toList();
    }

    /** Deals damage to a player or a creature. */
    private static GameState damage(GameState state, DerivedGameState derived, StackObject spell, UUID recipient, int damage,
                                    List<EngineEvent> events) {
        UUID source = sourceId(spell);
        if (damage <= 0 || state.cardInstances().containsKey(recipient) && Protection.preventsDamage(state, derived, source, recipient)) return state;
        events.add(EngineEvent.damage(spell.controllerId().value(), source, recipient, damage));
        PlayerState player = state.players().get(new PlayerId(recipient));
        if (player != null) return withPlayer(state, player.withLifeTotal(player.lifeTotal() - damage));
        CardInstance creature = state.cardInstances().get(recipient);
        return withCard(state, creature.withMarkedDamage(creature.markedDamage() + damage));
    }

    private GameState draw(GameState state, PlayerId player, int count, List<EngineEvent> events) {
        GameState next = state;
        for (int i = 0; i < count; i++) {
            EngineResult draw = actions.drawCard(next, player);
            events.addAll(draw.events());
            next = draw.state();
        }
        return next;
    }

    static GameState leaveStack(GameState state, StackObject object, Zone destination) {
        List<StackObject> stack = state.stack().stream().filter(o -> !o.objectId().equals(object.objectId())).toList();
        // A copy has no card to move; it simply ceases to exist.
        return object.cardInstanceId() == null
                ? state.next(state.players(), state.cardInstances(), stack, state.step(), state.priority())
                : Zones.move(state, object.cardInstanceId(), destination, object.controllerId(), stack);
    }

    private static GameState attach(GameState state, UUID auraId, TargetReference target) {
        CardObjectReference enchanted = state.cardInstances().get(target.targetId()).objectReference();
        return withCard(state, state.cardInstances().get(auraId).attachTo(enchanted));
    }

    private static Optional<TargetReference> findTarget(CardDefinition card, UUID cardId, PlayerId controller, GameState state,
                                                        DerivedGameState derived, UUID id) {
        return isAura(card)
                ? Targets.findEnchantable(card.oracleText(), controller, cardId, state, derived, id)
                : Targets.find(SpellAbility.of(card.abilities()).orElseThrow().targetFilter(), controller, cardId, state, derived, id);
    }

    private static boolean needsTarget(CardDefinition card) {
        return isAura(card) || isInstantOrSorcery(card) && SpellAbility.of(card.abilities()).orElseThrow().targeted();
    }

    private static boolean isInstantOrSorcery(CardDefinition card) {
        return hasType(card, "Instant") || hasType(card, "Sorcery");
    }

    private static boolean isAura(CardDefinition card) { return hasType(card, "Aura"); }

    private static boolean hasType(CardDefinition card, String type) {
        return Arrays.asList(card.typeLine().split("\\s+")).contains(type);
    }

    private static CardDefinition definition(GameState state, UUID cardId) {
        return state.cardDefinitions().get(state.cardInstances().get(cardId).cardDefinitionId());
    }

    private static void requirePriority(GameState state, PlayerId actor) {
        if (state.status() != GameStatus.ACTIVE) throw new GameRuleViolation("The game is not active");
        if (state.priority().playerWithPriority().filter(actor::equals).isEmpty()) {
            throw new GameRuleViolation("The player must have priority");
        }
    }

    /** CR 117.3c; taking an action also means earlier passes no longer count. */
    private static GameState keepPriority(GameState state, PlayerId actor) {
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(), PriorityState.forPlayer(actor));
    }

    private static GameState withPlayer(GameState state, PlayerState player) {
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(player.id(), player);
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }

    private static GameState withCard(GameState state, CardInstance card) {
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        cards.put(card.instanceId(), card);
        return state.next(state.players(), cards, state.stack(), state.step(), state.priority());
    }

    private static EngineEvent event(EventType type, PlayerId player, UUID cardId) {
        return EngineEvent.of(type, player.value(), cardId);
    }
}
