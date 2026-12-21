package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.util.*;
import java.util.stream.Stream;

/** Triggered abilities, except Howling Mine, which {@link ArtifactRulesEngine} handles. */
final class TriggeredAbilities {
    /** "Whenever an opponent draws a card, this deals 1 damage to that player." */
    static final String DAMAGE_WHEN_OPPONENT_DRAWS = "damage_when_opponent_draws";
    /** "Whenever this becomes tapped, it deals 1 damage to you." */
    static final String DAMAGE_WHEN_TAPPED = "damage_when_tapped";
    /** "At the beginning of the chosen player's upkeep, this deals damage equal to the cards in their hand minus 4." */
    static final String UPKEEP_DAMAGE_ABOVE_FOUR_CARDS = "upkeep_damage_above_four_cards";
    /** "At the beginning of each player's upkeep, destroy target nonartifact creature that player controls of their choice." */
    static final String UPKEEP_DESTROY_CHOSEN_CREATURE = "upkeep_destroy_chosen_creature";
    /** "At the beginning of your upkeep, sacrifice this unless you pay" the cost after the colon. */
    static final String UPKEEP_PAY_OR_SACRIFICE = "upkeep_pay_or_sacrifice:";
    /** "At the beginning of the upkeep of enchanted creature's controller, that player may pay" the cost to untap it. */
    static final String UPKEEP_PAY_TO_UNTAP_ENCHANTED = "upkeep_pay_to_untap_enchanted:";
    /** "When this Aura enters, tap enchanted creature." */
    static final String ENTERS_TAP_ENCHANTED = "enters_tap_enchanted";
    /** City in a Bottle: sacrifices permanents with {@link #ARABIAN_NIGHTS}, and forbids casting or playing such cards. */
    static final String AGAINST_ARABIAN_NIGHTS = "against_arabian_nights";
    /** Not an ability: marks a card with a name originally printed in the Arabian Nights expansion. */
    static final String ARABIAN_NIGHTS = "originally_arabian_nights";
    /**
     * {@code upkeep:<whose>:<damage or gain>:<amount>}: something happens to the player whose upkeep it is. Whose is
     * {@code you}, {@code opponent}, {@code each} or {@code enchanted}, the controller of the enchanted permanent. The amount is
     * a number, {@code above<number>} or {@code below<number>} for the difference from the cards in their hand, or
     * {@code count=<filter>} for the permanents they control.
     */
    private static final String UPKEEP = "upkeep:";
    /** "When you control no" permanent that matches the filter after the colon, "sacrifice this." */
    private static final String SACRIFICE_WITHOUT = "sacrifice_without:";
    /** "When you control a" permanent that matches the filter after the colon, "sacrifice this." */
    private static final String SACRIFICE_WITH = "sacrifice_with:";
    /** With a number after it: "Whenever this becomes blocked, it gets +N/+N for each creature blocking it beyond the first." */
    private static final String RAMPAGE = "rampage_";
    private static final String DELAYED_MANA = "delayed_mana:";

    private TriggeredAbilities() {}

    /** Triggers caused by what just happened, such as one for each card drawn. */
    static List<StackObject> forEvents(GameState state, List<EngineEvent> events) {
        List<StackObject> triggers = new ArrayList<>();
        for (EngineEvent event : events) {
            switch (event.type()) {
                case CARD_DRAWN -> withAbility(state, DAMAGE_WHEN_OPPONENT_DRAWS)
                        .filter(card -> !card.controllerId().value().equals(event.playerId()))
                        .forEach(card -> triggers.add(trigger(card, DAMAGE_WHEN_OPPONENT_DRAWS, List.of())));
                // No card in the catalog can tap a land in another way.
                case MANA_ADDED -> withAbility(state, DAMAGE_WHEN_TAPPED)
                        .filter(card -> card.instanceId().equals(event.cardInstanceId()))
                        .forEach(card -> triggers.add(trigger(card, DAMAGE_WHEN_TAPPED, List.of())));
                // Permanents can only enter the battlefield as spells or as lands.
                case SPELL_RESOLVED -> withAbility(state, ENTERS_TAP_ENCHANTED)
                        .filter(card -> card.instanceId().equals(event.cardInstanceId()))
                        .forEach(card -> triggers.add(trigger(card, ENTERS_TAP_ENCHANTED, List.of())));
                // Only the first of several blockers is counted here, because the attacker becomes blocked once.
                case BLOCKER_DECLARED -> {
                    if (events.stream().filter(other -> other.type() == EventType.BLOCKER_DECLARED
                            && other.targetId().equals(event.targetId())).findFirst().orElseThrow() == event) {
                        CardInstance attacker = state.cardInstances().get(event.targetId());
                        definition(state, attacker).abilities().stream().filter(key -> key.startsWith(RAMPAGE))
                                .forEach(key -> triggers.add(trigger(attacker, key, List.of())));
                    }
                }
                default -> { }
            }
        }
        return triggers;
    }

    /** Triggers caused by how the table looks. Such an ability does not trigger again while it is on the stack (CR 603.8). */
    static List<StackObject> forState(GameState state, DerivedGameState derived) {
        List<StackObject> triggers = new ArrayList<>(againstArabianNights(state));
        onBattlefield(state).forEach(card -> definition(state, card).abilities().stream()
                .filter(key -> key.startsWith(SACRIFICE_WITHOUT) || key.startsWith(SACRIFICE_WITH))
                .filter(key -> CombatEngine.controls(state, derived, card.controllerId(), key.substring(key.indexOf(':') + 1))
                        == key.startsWith(SACRIFICE_WITH))
                .filter(key -> state.stack().stream().noneMatch(object -> key.equals(object.abilityKey()) && card.matches(object.source().object())))
                .forEach(key -> triggers.add(trigger(card, key, List.of()))));
        return triggers;
    }

    private static List<StackObject> againstArabianNights(GameState state) {
        return withAbility(state, AGAINST_ARABIAN_NIGHTS)
                .filter(bottle -> withAbility(state, ARABIAN_NIGHTS).anyMatch(card -> isOther(card, bottle.instanceId())))
                .filter(bottle -> state.stack().stream().noneMatch(object -> AGAINST_ARABIAN_NIGHTS.equals(object.abilityKey())
                        && bottle.matches(object.source().object())))
                .map(bottle -> trigger(bottle, AGAINST_ARABIAN_NIGHTS, List.of())).toList();
    }

    static boolean isStateTrigger(StackObject trigger) {
        String key = trigger.abilityKey();
        return AGAINST_ARABIAN_NIGHTS.equals(key) || key.startsWith(SACRIFICE_WITHOUT) || key.startsWith(SACRIFICE_WITH);
    }

    /** Whether City in a Bottle keeps this card from being cast or played. */
    static boolean isForbidden(GameState state, CardDefinition card) {
        return card.abilities().contains(ARABIAN_NIGHTS) && withAbility(state, AGAINST_ARABIAN_NIGHTS).findAny().isPresent();
    }

    private static boolean isOther(CardInstance card, UUID source) { return !card.token() && !card.instanceId().equals(source); }

    /** The active player's delayed mana. It is not a mana ability, so it uses the stack (CR 605.1b). */
    static List<StackObject> forMainPhase(GameState state) {
        return state.scheduled().delayedMana().stream().filter(mana -> mana.controllerId().equals(state.activePlayerId()))
                .map(mana -> StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, mana.controllerId(),
                        state.cardInstances().get(mana.sourceId()), DELAYED_MANA + mana.amount(), List.of())).toList();
    }

    /** The creatures the active player must choose between; empty when nothing asks for it. */
    static List<UUID> upkeepTargets(GameState state, DerivedGameState derived) {
        return withAbility(state, UPKEEP_DESTROY_CHOSEN_CREATURE).findAny().isEmpty() ? List.of()
                : state.players().get(state.activePlayerId()).battlefield().stream()
                        .filter(id -> upkeepTarget(state, derived, id).isPresent()).toList();
    }

    /** @param chosen the creature chosen from {@link #upkeepTargets}; null if there was none (CR 603.3d) */
    static List<StackObject> forUpkeep(GameState state, DerivedGameState derived, UUID chosen) {
        PlayerId active = state.activePlayerId();
        List<StackObject> triggers = new ArrayList<>();
        onBattlefield(state).forEach(card -> {
            boolean own = card.controllerId().equals(active);
            for (String key : definition(state, card).abilities()) {
                // With two players, the opponent chosen as Black Vise entered is always the other player.
                if (key.equals(UPKEEP_DAMAGE_ABOVE_FOUR_CARDS) && !own || key.startsWith(UPKEEP_PAY_OR_SACRIFICE) && own
                        || key.startsWith(UPKEEP_PAY_TO_UNTAP_ENCHANTED) && enchanted(state, card)
                                .filter(creature -> creature.controllerId().equals(active)).isPresent()) {
                    triggers.add(trigger(card, key, List.of()));
                }
                if (key.startsWith(UPKEEP) && switch (key.split(":")[1]) {
                    case "you" -> own;
                    case "opponent" -> !own;
                    case "enchanted" -> enchanted(state, card).filter(permanent -> permanent.controllerId().equals(active)).isPresent();
                    default -> true;
                }) {
                    triggers.add(trigger(card, key, List.of()));
                }
                if (key.equals(UPKEEP_DESTROY_CHOSEN_CREATURE) && chosen != null) {
                    triggers.add(trigger(card, key, List.of(upkeepTarget(state, derived, chosen).orElseThrow())));
                }
            }
        });
        return triggers;
    }

    private static Optional<TargetReference> upkeepTarget(GameState state, DerivedGameState derived, UUID id) {
        UUID source = withAbility(state, UPKEEP_DESTROY_CHOSEN_CREATURE).findFirst().map(CardInstance::instanceId).orElse(id);
        return Targets.find("creature nonartifact you_control", state.activePlayerId(), source, state, derived, id);
    }

    /** The permanent an Aura is attached to now, if both are still there. */
    static Optional<CardInstance> enchanted(GameState state, CardInstance aura) {
        CardObjectReference reference = aura.attachedTo();
        return reference == null ? Optional.empty()
                : Optional.of(state.cardInstances().get(reference.instanceId())).filter(card -> card.matches(reference));
    }

    static boolean asksForPayment(String key) {
        return key.startsWith(UPKEEP_PAY_OR_SACRIFICE) || key.startsWith(UPKEEP_PAY_TO_UNTAP_ENCHANTED);
    }

    static boolean resolves(String key) {
        return Set.of(DAMAGE_WHEN_OPPONENT_DRAWS, DAMAGE_WHEN_TAPPED, UPKEEP_DAMAGE_ABOVE_FOUR_CARDS, UPKEEP_DESTROY_CHOSEN_CREATURE,
                ENTERS_TAP_ENCHANTED, AGAINST_ARABIAN_NIGHTS).contains(key)
                || Stream.of(DELAYED_MANA, UPKEEP, SACRIFICE_WITHOUT, SACRIFICE_WITH, RAMPAGE).anyMatch(key::startsWith);
    }

    static GameState resolve(GameState state, DerivedGameState derived, StackObject trigger, List<EngineEvent> events) {
        PlayerId controller = trigger.controllerId();
        // With two players, the opponent who drew is always the other player.
        PlayerId opponent = state.players().keySet().stream().filter(id -> !id.equals(controller)).findFirst().orElseThrow();
        CardInstance source = state.cardInstances().get(trigger.sourceCardInstanceId());
        String key = trigger.abilityKey();
        boolean present = source.matches(trigger.source().object());
        if (key.startsWith(UPKEEP)) return upkeep(state, derived, trigger, key.split(":", 4), events);
        if (key.startsWith(SACRIFICE_WITHOUT) || key.startsWith(SACRIFICE_WITH)) {
            return present ? Zones.move(state, source.instanceId(), Zone.GRAVEYARD, null, state.stack()) : state;
        }
        if (key.startsWith(RAMPAGE)) {
            int beyondFirst = state.combat() == null ? 0 : state.combat().blockersOf(source.objectReference()).size() - 1;
            int bonus = Integer.parseInt(key.substring(RAMPAGE.length())) * beyondFirst;
            return !present || bonus <= 0 ? state
                    : TemporaryEffects.add(state, "+" + bonus + "/+" + bonus, 0, Set.of(source.objectReference()));
        }
        return switch (trigger.abilityKey()) {
            case DAMAGE_WHEN_OPPONENT_DRAWS -> damage(state, trigger, opponent, 1, events);
            case DAMAGE_WHEN_TAPPED -> damage(state, trigger, controller, 1, events);
            case UPKEEP_DAMAGE_ABOVE_FOUR_CARDS ->
                    damage(state, trigger, opponent, state.players().get(opponent).hand().size() - 4, events);
            case UPKEEP_DESTROY_CHOSEN_CREATURE -> {
                TargetReference target = trigger.targets().getFirst();
                yield Targets.unchanged(target, upkeepTarget(state, derived, target.targetId()))
                        ? Destruction.destroy(state, target.targetId()) : state;
            }
            case ENTERS_TAP_ENCHANTED -> source.matches(trigger.source().object())
                    ? enchanted(state, source).map(creature -> withCard(state, creature.withTapped(true))).orElse(state) : state;
            case AGAINST_ARABIAN_NIGHTS -> {
                GameState next = state;
                for (CardInstance card : withAbility(state, ARABIAN_NIGHTS).filter(card -> isOther(card, source.instanceId())).toList()) {
                    next = Zones.move(next, card.instanceId(), Zone.GRAVEYARD, null, next.stack());
                }
                yield next;
            }
            default -> {
                int amount = Integer.parseInt(trigger.abilityKey().substring(DELAYED_MANA.length()));
                events.add(EngineEvent.of(EventType.MANA_ADDED, controller.value(), trigger.sourceCardInstanceId()));
                PlayerState player = state.players().get(controller);
                yield withPlayer(state, player.withManaPool(player.manaPool().plus(ManaPool.of("C".repeat(amount)))));
            }
        };
    }

    private static GameState upkeep(GameState state, DerivedGameState derived, StackObject trigger, String[] parts, List<EngineEvent> events) {
        PlayerState player = state.players().get(state.activePlayerId());
        String text = parts[3];
        int amount = text.startsWith("above") ? player.hand().size() - Integer.parseInt(text.substring(5))
                : text.startsWith("below") ? Integer.parseInt(text.substring(5)) - player.hand().size()
                : text.startsWith("count=") ? (int) player.battlefield().stream().filter(id -> Targets.matches(text.substring(6),
                        player.id(), trigger.sourceCardInstanceId(), state, id, derived.characteristics(id))).count()
                : Integer.parseInt(text);
        if (parts[2].equals("damage")) return damage(state, trigger, player.id(), amount, events);
        return amount <= 0 ? state : withPlayer(state, player.withLifeTotal(player.lifeTotal() + amount));
    }

    private static GameState damage(GameState state, StackObject trigger, PlayerId recipient, int amount, List<EngineEvent> events) {
        if (amount <= 0) return state;
        events.add(EngineEvent.damage(trigger.controllerId().value(), trigger.sourceCardInstanceId(), recipient.value(), amount));
        PlayerState player = state.players().get(recipient);
        return withPlayer(state, player.withLifeTotal(player.lifeTotal() - amount));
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

    private static StackObject trigger(CardInstance source, String key, List<TargetReference> targets) {
        return StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, source.controllerId(), source, key, targets);
    }

    private static Stream<CardInstance> withAbility(GameState state, String key) {
        return onBattlefield(state).filter(card -> definition(state, card).abilities().contains(key));
    }

    private static Stream<CardInstance> onBattlefield(GameState state) {
        return state.cardInstances().values().stream().filter(card -> card.zone() == Zone.BATTLEFIELD)
                .sorted(Comparator.comparing(CardInstance::instanceId));
    }

    private static CardDefinition definition(GameState state, CardInstance card) {
        return state.cardDefinitions().get(card.cardDefinitionId());
    }
}
