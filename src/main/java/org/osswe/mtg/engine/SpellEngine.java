package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.util.*;

/**
 * Casting spells, resolving them, and activating mana abilities.
 *
 * <p>Supported: permanents, Auras that enchant permanents, and instants and sorceries with one
 * {@link SpellAbility}. A card whose rules text is not covered by ability keys cannot be cast, so a missing
 * implementation is visible instead of silently playing as a blank card.
 */
public final class SpellEngine {
    /**
     * @param targetId a permanent, player or stack object; null for a spell without a target
     * @param payment  the exact mana to spend; see {@link ManaPool#suggestPayment}
     */
    public record CastRequest(UUID cardId, UUID targetId, int chosenX, ManaPool payment) {
        public CastRequest {
            Objects.requireNonNull(cardId, "cardId is required");
            Objects.requireNonNull(payment, "payment is required");
        }
    }

    private final GameEngine actions = new GameEngine();

    /** Whether the engine implements everything this card does as a spell and as a permanent. */
    public static boolean isSupported(CardDefinition card) {
        if (card.isLand()) return false;
        if (isInstantOrSorcery(card)) return SpellAbility.of(card.abilities()).isPresent();
        String enchant = card.oracleText().lines().filter(line -> line.startsWith("Enchant ")).findFirst().orElse("");
        if (enchant.contains("graveyard") || enchant.contains("player")) return false;
        String remaining = card.oracleText().replaceAll("\\([^)]*\\)", "").replace(enchant, "");
        return remaining.isBlank() || !card.abilities().isEmpty();
    }

    EngineResult cast(GameState state, DerivedGameState derived, PlayerId actor, CastRequest request) {
        requirePriority(state, actor);
        PlayerState player = state.players().get(actor);
        if (!player.hand().contains(request.cardId())) throw new GameRuleViolation("The card must be in the player's hand");
        CardDefinition card = definition(state, request.cardId());
        if (card.isLand()) throw new GameRuleViolation("A land cannot be cast");
        if (!isSupported(card)) throw new GameRuleViolation("This card is not supported yet: " + card.name());
        // CR 117.1a
        boolean sorceryTiming = actor.equals(state.activePlayerId()) && state.stack().isEmpty()
                && (state.step() == GameStep.PRECOMBAT_MAIN || state.step() == GameStep.POSTCOMBAT_MAIN);
        if (!hasType(card, "Instant") && !sorceryTiming) {
            throw new GameRuleViolation("This spell can only be cast in your main phase while the stack is empty");
        }

        int x = request.chosenX();
        if (x < 0 || x > 0 && card.manaCost().xSymbols() == 0) throw new GameRuleViolation("Invalid value for X");
        List<TargetReference> targets = List.of();
        if (needsTarget(card)) {
            if (request.targetId() == null) throw new GameRuleViolation("This spell requires a target");
            targets = List.of(findTarget(card, actor, state, derived, request.targetId())
                    .orElseThrow(() -> new GameRuleViolation("Illegal target")));
        } else if (request.targetId() != null) {
            throw new GameRuleViolation("This spell has no target");
        }

        ManaPool payment = request.payment();
        // Comparing X with the payment first keeps an absurd X from overflowing the cost calculation.
        if (!player.manaPool().contains(payment) || x > payment.total() || !payment.paysExactly(card.manaCost(), x)) {
            throw new GameRuleViolation("The payment does not match the cost or the available mana");
        }

        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(StackObject.spell(actor, request.cardId(), targets, x));
        GameState paid = withPlayer(state, player.withManaPool(player.manaPool().minus(payment)));
        GameState onStack = Zones.move(paid, request.cardId(), Zone.STACK, actor, stack);
        return new EngineResult(keepPriority(onStack, actor), List.of(EngineEvent.aimed(EventType.SPELL_CAST,
                actor.value(), request.cardId(), request.targetId())));
    }

    /** Resolves a spell that is on top of the stack. */
    EngineResult resolve(GameState state, DerivedGameState derived, StackObject spell) {
        UUID cardId = spell.cardInstanceId();
        PlayerId controller = spell.controllerId();
        CardDefinition card = definition(state, cardId);
        if (!spell.targets().isEmpty()) {
            TargetReference target = spell.targets().getFirst();
            if (!Targets.unchanged(target, findTarget(card, controller, state, derived, target.targetId()))) {
                return new EngineResult(leaveStack(state, spell, Zone.GRAVEYARD),
                        List.of(event(EventType.SPELL_DID_NOT_RESOLVE, controller, cardId)));
            }
        }
        List<EngineEvent> events = new ArrayList<>();
        GameState next;
        if (isInstantOrSorcery(card)) {
            SpellAbility ability = SpellAbility.of(card.abilities()).orElseThrow();
            // The spell stays on the stack until its instructions are done (CR 608.2n).
            next = leaveStack(applyEffect(state, derived, spell, ability, events), spell, Zone.GRAVEYARD);
        } else {
            next = leaveStack(state, spell, Zone.BATTLEFIELD);
            if (!spell.targets().isEmpty()) next = attach(next, cardId, spell.targets().getFirst());
        }
        events.add(event(EventType.SPELL_RESOLVED, controller, cardId));
        return new EngineResult(next, events);
    }

    List<ManaAbility> manaAbilities(GameState state, DerivedGameState derived, UUID permanentId) {
        CardInstance permanent = state.cardInstances().get(permanentId);
        return permanent == null || permanent.zone() != Zone.BATTLEFIELD ? List.of()
                : ManaAbility.of(derived.characteristics(permanentId));
    }

    EngineResult activateManaAbility(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId,
                                     ManaAbility ability) {
        requirePriority(state, actor);
        if (!manaAbilities(state, derived, permanentId).contains(ability)) {
            throw new GameRuleViolation("The permanent does not have this mana ability");
        }
        CardInstance permanent = state.cardInstances().get(permanentId);
        DerivedCharacteristics characteristics = derived.characteristics(permanentId);
        if (!characteristics.controllerId().equals(actor)) throw new GameRuleViolation("Only its controller may activate this ability");
        if (permanent.tapped()) throw new GameRuleViolation("The permanent is already tapped");
        if (characteristics.isCreature() && !characteristics.abilities().contains(CombatEngine.HASTE)
                && !state.presentSinceControllersTurnBegan(permanent)) {
            throw new GameRuleViolation("This creature has not been under its controller's control since their turn began");
        }
        PlayerState player = state.players().get(actor);
        GameState next = withCard(state, permanent.withTapped(true));
        next = withPlayer(next, player.withManaPool(player.manaPool().plus(ManaPool.of(ability.mana()))));
        if (ability.sacrifice()) next = Zones.move(next, permanentId, Zone.GRAVEYARD, null, next.stack());
        return new EngineResult(keepPriority(next, actor), List.of(event(EventType.MANA_ADDED, actor, permanentId)));
    }

    private GameState applyEffect(GameState state, DerivedGameState derived, StackObject spell, SpellAbility ability,
                                  List<EngineEvent> events) {
        TargetReference target = ability.targeted() ? spell.targets().getFirst() : null;
        UUID targetId = target == null ? null : target.targetId();
        boolean playerTarget = target == null || target.targetType().equals("player");
        PlayerState player = !playerTarget ? null
                : state.players().get(target == null ? spell.controllerId() : new PlayerId(targetId));
        return switch (ability.operation()) {
            case DAMAGE -> {
                int damage = ability.amount(spell.chosenX());
                if (damage > 0) events.add(EngineEvent.damage(spell.controllerId().value(), spell.cardInstanceId(),
                        playerTarget ? player.id().value() : targetId, damage));
                if (playerTarget) yield withPlayer(state, player.withLifeTotal(player.lifeTotal() - damage));
                CardInstance creature = state.cardInstances().get(targetId);
                yield withCard(state, creature.withMarkedDamage(creature.markedDamage() + damage));
            }
            case GAIN_LIFE -> withPlayer(state, player.withLifeTotal(player.lifeTotal() + ability.amount(spell.chosenX())));
            case ADD_MANA -> withPlayer(state, player.withManaPool(player.manaPool().plus(ManaPool.of(ability.amount()))));
            case DRAW -> {
                GameState next = state;
                for (int i = 0; i < ability.amount(spell.chosenX()); i++) {
                    EngineResult draw = actions.drawCard(next, player.id());
                    events.addAll(draw.events());
                    next = draw.state();
                }
                yield next;
            }
            case DESTROY -> Zones.move(state, targetId, Zone.GRAVEYARD, null, state.stack());
            case RETURN_TO_HAND -> Zones.move(state, targetId, Zone.HAND, null, state.stack());
            case EXILE_CONTROLLER_GAINS_POWER -> {
                DerivedCharacteristics creature = derived.characteristics(targetId);
                GameState exiled = Zones.move(state, targetId, Zone.EXILE, null, state.stack());
                PlayerState gains = exiled.players().get(creature.controllerId());
                int power = creature.power() == null ? 0 : Math.max(0, creature.power());
                yield withPlayer(exiled, gains.withLifeTotal(gains.lifeTotal() + power));
            }
            case UNTIL_END_OF_TURN -> TemporaryEffects.add(state, ability.amount(), spell.chosenX(),
                    Set.of(state.cardInstances().get(targetId).objectReference()));
            case UNTIL_END_OF_TURN_ALL -> TemporaryEffects.add(state, ability.amount(), spell.chosenX(),
                    Targets.all(ability.targetFilter(), spell.controllerId(), state, derived));
            case COUNTER -> {
                StackObject countered = state.stack().stream().filter(o -> o.objectId().equals(targetId)).findFirst().orElseThrow();
                events.add(event(EventType.SPELL_COUNTERED, countered.controllerId(), countered.cardInstanceId()));
                yield leaveStack(state, countered, Zone.GRAVEYARD);
            }
        };
    }

    private static GameState leaveStack(GameState state, StackObject object, Zone destination) {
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

    private static Optional<TargetReference> findTarget(CardDefinition card, PlayerId controller, GameState state,
                                                        DerivedGameState derived, UUID id) {
        return isAura(card)
                ? Targets.findEnchantable(card.oracleText(), controller, state, derived, id)
                : Targets.find(SpellAbility.of(card.abilities()).orElseThrow().targetFilter(), controller, state, derived, id);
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
