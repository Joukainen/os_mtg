package org.osswe.mtg.engine;

import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.CombatState.DamageStep;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Turn-based actions of the combat phase for a two-player game.
 *
 * <p>Combat abilities are ability keys: {@code flying}, {@code reach}, {@code first_strike}, {@code trample},
 * {@code vigilance}, {@code defender}, {@code haste}, {@code fear}, {@code unblockable} and {@code landwalk_<land type>}.
 * With a filter as in {@link Targets}: {@code blocked_only_by=}, {@code not_blocked_by=} and {@code cannot_block=}.
 * {@code attack_needs=} is what the defending player must control, {@code cannot_attack=} is on a permanent that stops
 * all matching creatures, and {@code landwalk_can_be_blocked_<land type>} on one that makes landwalk useless.
 * {@code cannot_attack}, {@code cannot_block}, {@code must_attack} and {@code no_attack_tap} need no filter, and
 * {@code lure=<filter>} is on an attacker that all matching creatures must block if they can.
 * {@code attack_limit=} and {@code block_limit=} say how many creatures can attack or block, and {@code attacks_with_haste} is
 * haste only for attacking. Banding, and costs to attack or block, are not supported.
 */
final class CombatEngine {
    static final String FLYING = "flying";
    static final String REACH = "reach";
    static final String FIRST_STRIKE = "first_strike";
    static final String TRAMPLE = "trample";
    static final String VIGILANCE = "vigilance";
    static final String DEFENDER = "defender";
    static final String HASTE = "haste";

    /** CR 508.1a, 702.3b, 702.10b. */
    List<UUID> possibleAttackers(GameState state, DerivedGameState derived) {
        return creaturesOf(state, derived, state.activePlayerId())
                .filter(card -> !card.tapped() && (!has(derived, card, DEFENDER) || has(derived, card, "attacks_despite_defender")))
                .filter(card -> mayAttack(state, derived, card))
                .filter(card -> has(derived, card, HASTE) || has(derived, card, "attacks_with_haste") || state.presentSinceControllersTurnBegan(card))
                .map(CardInstance::instanceId).toList();
    }

    private static boolean mayAttack(GameState state, DerivedGameState derived, CardInstance creature) {
        DerivedCharacteristics c = derived.characteristics(creature.instanceId());
        if (c.abilities().contains("cannot_attack") || creature.counters("note:held") > 0 || state.scheduled().facts("no_attacks").size() > 0) return false;
        return arguments(c, "attack_needs=").allMatch(land -> controls(state, derived, defender(state), land))
                && onBattlefield(state).noneMatch(other -> arguments(derived.characteristics(other.instanceId()), "cannot_attack=")
                        .anyMatch(filter -> Targets.matches(filter, other.controllerId(), other.instanceId(), state, creature.instanceId(), c)));
    }

    private static Stream<String> arguments(DerivedCharacteristics c, String prefix) {
        return c.abilities().stream().filter(key -> key.startsWith(prefix)).map(key -> key.substring(prefix.length()));
    }

    private static Stream<CardInstance> onBattlefield(GameState state) {
        return state.cardInstances().values().stream().filter(card -> card.zone() == Zone.BATTLEFIELD);
    }

    /** Whether the player controls a permanent that matches the filter. */
    static boolean controls(GameState state, DerivedGameState derived, PlayerId player, String filter) {
        return state.players().get(player).battlefield().stream()
                .anyMatch(id -> Targets.matches(filter, player, id, state, id, derived.characteristics(id)));
    }

    EngineResult declareAttackers(GameState state, DerivedGameState derived, List<UUID> chosen) {
        if (!possibleAttackers(state, derived).containsAll(chosen)) throw new GameRuleViolation("A chosen creature cannot attack");
        int limit = attackLimit(state, derived);
        if (chosen.size() > limit) throw new GameRuleViolation("No more than " + limit + " creatures can attack");
        List<UUID> required = mustAttack(state, derived);
        if (chosen.stream().filter(required::contains).count() < Math.min(limit, required.size())) throw new GameRuleViolation("A creature that must attack was not chosen");
        Map<UUID, CardInstance> cards = new HashMap<>(state.cardInstances());
        List<EngineEvent> events = new ArrayList<>();
        for (UUID id : chosen) {
            CardInstance attacker = cards.get(id);
            boolean taps = !has(derived, attacker, VIGILANCE) && !has(derived, attacker, "no_attack_tap");
            cards.put(id, attacker.withTapped(taps).withCounters("note:attacked", 1));
            events.add(EngineEvent.of(EventType.ATTACKER_DECLARED, state.activePlayerId().value(), id));
        }
        CombatState combat = CombatState.attack(chosen.stream().map(id -> cards.get(id).objectReference()).toList());
        return new EngineResult(state.next(state.players(), cards, state.stack(), state.step(), state.priority())
                .withCombat(combat), events);
    }

    static int attackLimit(GameState state, DerivedGameState derived) { return limit(state, derived, "attack_limit="); }

    static int blockLimit(GameState state, DerivedGameState derived) { return limit(state, derived, "block_limit="); }

    private static int limit(GameState state, DerivedGameState derived, String key) {
        return onBattlefield(state).flatMap(card -> arguments(derived.characteristics(card.instanceId()), key)).mapToInt(Integer::parseInt).min().orElse(Integer.MAX_VALUE);
    }

    /** Creatures that attack this combat if able (CR 508.1d). */
    List<UUID> mustAttack(GameState state, DerivedGameState derived) {
        return possibleAttackers(state, derived).stream().filter(id -> derived.characteristics(id).abilities().contains("must_attack")).toList();
    }

    /** For each creature that must block, the attackers it can choose between to do so. */
    Map<UUID, List<UUID>> mustBlock(GameState state, DerivedGameState derived) {
        Map<UUID, List<UUID>> required = new HashMap<>();
        for (UUID blocker : possibleBlockers(state, derived)) {
            List<UUID> lures = state.combat().attackers().stream().filter(attacker -> {
                DerivedCharacteristics a = derived.characteristics(attacker.instanceId());
                return canBlock(state, derived, state.cardInstances().get(blocker), attacker) && arguments(a, "lure=")
                        .anyMatch(filter -> fits(state, filter, attacker.instanceId(), a, blocker, derived.characteristics(blocker)));
            }).map(CardObjectReference::instanceId).toList();
            if (!lures.isEmpty()) required.put(blocker, lures);
        }
        return required;
    }

    /** Creatures that could legally block at least one attacker. */
    List<UUID> possibleBlockers(GameState state, DerivedGameState derived) {
        return creaturesOf(state, derived, defender(state))
                .filter(card -> state.combat().attackers().stream().anyMatch(attacker -> canBlock(state, derived, card, attacker)))
                .map(CardInstance::instanceId).toList();
    }

    EngineResult declareBlockers(GameState state, DerivedGameState derived, Map<UUID, UUID> attackerByBlocker) {
        List<UUID> possible = possibleBlockers(state, derived);
        int limit = blockLimit(state, derived);
        if (attackerByBlocker.size() > limit) throw new GameRuleViolation("No more than " + limit + " creatures can block");
        Map<UUID, List<UUID>> required = mustBlock(state, derived);
        if (required.entrySet().stream().filter(entry -> entry.getValue().contains(attackerByBlocker.get(entry.getKey()))).count() < Math.min(limit, required.size())) {
            throw new GameRuleViolation("A creature that must block was not chosen, or blocks another creature");
        }
        Map<CardObjectReference, CardObjectReference> blocks = new HashMap<>();
        List<EngineEvent> events = new ArrayList<>();
        attackerByBlocker.forEach((blockerId, attackerId) -> {
            CardObjectReference attacker = state.combat().attackers().stream()
                    .filter(ref -> ref.instanceId().equals(attackerId)).findFirst()
                    .orElseThrow(() -> new GameRuleViolation("A creature can only block an attacking creature"));
            if (!possible.contains(blockerId) || !canBlock(state, derived, state.cardInstances().get(blockerId), attacker)) {
                throw new GameRuleViolation("A chosen creature cannot block that attacker");
            }
            blocks.put(state.cardInstances().get(blockerId).objectReference(), attacker);
            events.add(EngineEvent.aimed(EventType.BLOCKER_DECLARED, defender(state).value(), blockerId, attackerId));
        });
        return new EngineResult(advance(state).withCombat(state.combat().withBlocks(blocks)), events);
    }

    /** Removes creatures that left the battlefield, stopped being creatures or changed controller (CR 506.4). */
    GameState removeFromCombat(GameState state, DerivedGameState derived) {
        CombatState combat = state.combat();
        Set<CardObjectReference> remaining = Stream.concat(
                combat.attackers().stream().filter(ref -> stillFights(state, derived, ref, state.activePlayerId())),
                combat.blocks().keySet().stream().filter(ref -> stillFights(state, derived, ref, defender(state))))
                .collect(Collectors.toSet());
        return state.withCombat(combat.retain(remaining));
    }

    /** Begins the first or second combat damage step (CR 510.4). */
    GameState beginDamageStep(GameState state, DerivedGameState derived) {
        CombatState combat = state.combat();
        if (combat.damageStep() == DamageStep.FIRST_STRIKE) {
            return state.withCombat(combat.beginDamage(DamageStep.REGULAR, combat.firstStrikers()));
        }
        Set<CardObjectReference> firstStrikers = fighters(combat)
                .filter(ref -> has(derived, state.cardInstances().get(ref.instanceId()), FIRST_STRIKE))
                .collect(Collectors.toSet());
        return state.withCombat(combat.beginDamage(
                firstStrikers.isEmpty() ? DamageStep.REGULAR : DamageStep.FIRST_STRIKE, firstStrikers));
    }

    /** Attackers whose controller must decide how to divide their damage. */
    List<UUID> attackersNeedingDivision(GameState state, DerivedGameState derived) {
        CombatState combat = state.combat();
        return combat.attackers().stream()
                .filter(ref -> dealsDamageNow(combat, ref) && power(derived, ref) > 0 && !isPrevented(state, ref.instanceId()))
                .filter(ref -> {
                    int blockers = combat.blockersOf(ref).size();
                    return blockers > 1 || blockers == 1 && tramples(state, derived, ref);
                })
                .map(CardObjectReference::instanceId).toList();
    }

    /**
     * Assigns and deals all combat damage of the current step at once (CR 510.1-510.2).
     *
     * @param divisions for each attacker in {@link #attackersNeedingDivision}, the damage by recipient. A
     *                  recipient is a blocker or, with trample, the defending player.
     */
    EngineResult dealDamage(GameState state, DerivedGameState derived, Map<UUID, Map<UUID, Integer>> divisions) {
        CombatState combat = state.combat();
        if (!divisions.keySet().equals(Set.copyOf(attackersNeedingDivision(state, derived)))) {
            throw new GameRuleViolation("Damage must be divided for exactly the attackers that require it");
        }
        UUID defendingPlayer = defender(state).value();
        List<Hit> hits = new ArrayList<>();
        for (CardObjectReference attacker : combat.attackers()) {
            int power = power(derived, attacker);
            if (!dealsDamageNow(combat, attacker) || power <= 0 || isPrevented(state, attacker.instanceId())) continue;
            List<CardObjectReference> blockers = combat.blockersOf(attacker);
            Map<UUID, Integer> division = divisions.get(attacker.instanceId());
            if (division != null) {
                checkDivision(state, derived, attacker, blockers, division);
            } else if (!blockers.isEmpty()) {
                division = Map.of(blockers.getFirst().instanceId(), power);
            } else if (!combat.blocked().contains(attacker) || tramples(state, derived, attacker)) {
                // Unblocked, or trampling over blockers that are gone (CR 702.19d).
                division = Map.of(defendingPlayer, power);
            } else {
                continue;
            }
            hits.add(new Hit(attacker.instanceId(), state.activePlayerId(), division));
        }
        combat.blocks().forEach((blocker, attacker) -> {
            int power = power(derived, blocker);
            if (!dealsDamageNow(combat, blocker) || power <= 0 || !combat.attackers().contains(attacker) || isPrevented(state, blocker.instanceId())) return;
            hits.add(new Hit(blocker.instanceId(), defender(state), Map.of(attacker.instanceId(), power)));
        });
        // All of it is dealt at once: who deals how much was settled above, and state-based actions come afterwards.
        GameState next = state;
        List<EngineEvent> events = new ArrayList<>();
        for (Hit hit : hits) {
            events.add(EngineEvent.of(EventType.COMBAT_DAMAGE_DEALT, hit.controller().value(), hit.source()));
            for (var part : hit.division().entrySet()) {
                next = Damage.deal(next, derived, hit.source(), hit.controller(), part.getKey(), part.getValue(), true, events);
            }
        }
        return new EngineResult(advance(next).withCombat(combat.withDamageDealt()), events);
    }

    private record Hit(UUID source, PlayerId controller, Map<UUID, Integer> division) {}

    private static void checkDivision(GameState state, DerivedGameState derived, CardObjectReference attacker,
                                      List<CardObjectReference> blockers, Map<UUID, Integer> division) {
        UUID defendingPlayer = defender(state).value();
        Set<UUID> recipients = blockers.stream().map(CardObjectReference::instanceId).collect(Collectors.toCollection(HashSet::new));
        if (tramples(state, derived, attacker)) recipients.add(defendingPlayer);
        long total = 0;
        for (Map.Entry<UUID, Integer> entry : division.entrySet()) {
            if (!recipients.contains(entry.getKey()) || entry.getValue() == null || entry.getValue() < 0) {
                throw new GameRuleViolation("Damage was assigned to an illegal recipient or in a negative amount");
            }
            total += entry.getValue();
        }
        if (total != power(derived, attacker)) throw new GameRuleViolation("The divided damage must equal the attacker's power");
        // CR 702.19b. Each blocker blocks a single attacker, so no other attacker adds to its damage.
        if (division.getOrDefault(defendingPlayer, 0) > 0) {
            for (CardObjectReference blocker : blockers) {
                if (division.getOrDefault(blocker.instanceId(), 0) < lethalDamage(state, derived, blocker)) {
                    throw new GameRuleViolation("Every blocker must be assigned lethal damage before the player");
                }
            }
        }
    }

    static int lethalDamage(GameState state, DerivedGameState derived, CardObjectReference creature) {
        Integer toughness = derived.characteristics(creature.instanceId()).toughness();
        return (toughness == null ? 0 : toughness) - state.cardInstances().get(creature.instanceId()).markedDamage();
    }

    private static Stream<CardObjectReference> fighters(CombatState combat) {
        return Stream.concat(combat.attackers().stream(), combat.blocks().keySet().stream());
    }

    /** Whether all combat damage dealt to and by this creature is prevented this turn. */
    private static boolean isPrevented(GameState state, UUID creature) {
        return state.scheduled().noCombat() || state.scheduled().noCombatDamage().stream()
                .anyMatch(ref -> ref.instanceId().equals(creature) && state.cardInstances().get(creature).matches(ref));
    }

    private static boolean dealsDamageNow(CombatState combat, CardObjectReference creature) {
        return (combat.damageStep() == DamageStep.FIRST_STRIKE) == combat.firstStrikers().contains(creature);
    }

    static boolean canBlock(GameState state, DerivedGameState derived, CardInstance blocker, CardObjectReference attacker) {
        DerivedCharacteristics a = derived.characteristics(attacker.instanceId()), b = derived.characteristics(blocker.instanceId());
        if (blocker.tapped() || a.abilities().contains("unblockable") || b.abilities().contains("cannot_block")) return false;
        if (a.abilities().contains(FLYING) && !b.abilities().contains(FLYING) && !b.abilities().contains(REACH)) return false;
        if (a.abilities().contains("fear") && !b.cardTypes().contains("Artifact") && !b.colors().contains("B")) return false;
        if (Protection.isProtected(a, b.colors())) return false;
        return arguments(a, "landwalk_").noneMatch(land -> controls(state, derived, defender(state), "land " + land)
                        && onBattlefield(state).noneMatch(card -> has(derived, card, "landwalk_can_be_blocked_" + land)))
                && arguments(a, "blocked_only_by=").allMatch(filter -> fits(state, filter, attacker.instanceId(), a, blocker.instanceId(), b))
                && arguments(a, "not_blocked_by=").noneMatch(filter -> fits(state, filter, attacker.instanceId(), a, blocker.instanceId(), b))
                && arguments(b, "cannot_block=").noneMatch(filter -> fits(state, filter, blocker.instanceId(), b, attacker.instanceId(), a));
    }

    private static boolean fits(GameState state, String filter, UUID source, DerivedCharacteristics from, UUID other, DerivedCharacteristics c) {
        return Targets.matches(filter, from.controllerId(), source, state, other, c);
    }

    private static boolean stillFights(GameState state, DerivedGameState derived, CardObjectReference ref, PlayerId controller) {
        CardInstance card = state.cardInstances().get(ref.instanceId());
        if (card == null || !card.matches(ref) || card.zone() != Zone.BATTLEFIELD) return false;
        DerivedCharacteristics characteristics = derived.characteristics(ref.instanceId());
        return characteristics.isCreature() && characteristics.controllerId().equals(controller);
    }

    private static Stream<CardInstance> creaturesOf(GameState state, DerivedGameState derived, PlayerId player) {
        return state.players().get(player).battlefield().stream().map(state.cardInstances()::get)
                .filter(card -> derived.characteristics(card.instanceId()).isCreature());
    }

    private static boolean has(DerivedGameState derived, CardInstance card, String ability) {
        return derived.characteristics(card.instanceId()).abilities().contains(ability);
    }

    static boolean tramples(GameState state, DerivedGameState derived, CardObjectReference ref) {
        return has(derived, state.cardInstances().get(ref.instanceId()), TRAMPLE);
    }

    static int power(DerivedGameState derived, CardObjectReference ref) {
        Integer power = derived.characteristics(ref.instanceId()).power();
        return power == null ? 0 : power;
    }

    static PlayerId defender(GameState state) {
        return state.players().keySet().stream().filter(id -> !id.equals(state.activePlayerId())).findFirst().orElseThrow();
    }

    private static GameState advance(GameState state) {
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(), state.priority());
    }
}
