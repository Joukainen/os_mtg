package org.osswe.mtg.game;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The current combat phase, from the declaration of attackers until the end of combat step ends.
 *
 * @param attackers        creatures that are still attacking
 * @param attackDeclared   whether any creature was declared as an attacker, even if none remain (CR 508.8)
 * @param blockersDeclared whether blockers have been declared, possibly none
 * @param blocks           the attacker each creature that is still blocking blocks
 * @param blocked          attackers that became blocked; they stay blocked if their blockers leave (CR 509.1h)
 * @param damageStep       which combat damage step has begun
 * @param damageDealt      whether the damage of that step has been dealt
 * @param firstStrikers    creatures that had first strike as the first combat damage step began (CR 510.4)
 */
public record CombatState(List<CardObjectReference> attackers, boolean attackDeclared, boolean blockersDeclared,
                          Map<CardObjectReference, CardObjectReference> blocks, Set<CardObjectReference> blocked,
                          DamageStep damageStep, boolean damageDealt, Set<CardObjectReference> firstStrikers) {

    public enum DamageStep { NONE, FIRST_STRIKE, REGULAR }

    public CombatState {
        attackers = List.copyOf(attackers);
        blocks = Map.copyOf(blocks);
        blocked = Set.copyOf(blocked);
        firstStrikers = Set.copyOf(firstStrikers);
    }

    public static CombatState attack(List<CardObjectReference> attackers) {
        return new CombatState(attackers, !attackers.isEmpty(), false, Map.of(), Set.of(), DamageStep.NONE, false, Set.of());
    }

    public CombatState withBlocks(Map<CardObjectReference, CardObjectReference> newBlocks) {
        return new CombatState(attackers, attackDeclared, true, newBlocks, Set.copyOf(newBlocks.values()),
                damageStep, damageDealt, firstStrikers);
    }

    public CombatState beginDamage(DamageStep step, Set<CardObjectReference> newFirstStrikers) {
        return new CombatState(attackers, attackDeclared, blockersDeclared, blocks, blocked, step, false, newFirstStrikers);
    }

    public CombatState withDamageDealt() {
        return new CombatState(attackers, attackDeclared, blockersDeclared, blocks, blocked, damageStep, true, firstStrikers);
    }

    /** Removes creatures from combat (CR 506.4). */
    public CombatState retain(Set<CardObjectReference> remaining) {
        Map<CardObjectReference, CardObjectReference> remainingBlocks = new HashMap<>(blocks);
        remainingBlocks.keySet().retainAll(remaining);
        return new CombatState(attackers.stream().filter(remaining::contains).toList(), attackDeclared, blockersDeclared,
                remainingBlocks, blocked, damageStep, damageDealt, firstStrikers);
    }

    /** Attackers that lost all their blockers since {@code before} are unblocked again, which only some old cards say. */
    public CombatState withoutEmptyBlocks(CombatState before) {
        Set<CardObjectReference> stillBlocked = new java.util.HashSet<>(blocked);
        stillBlocked.removeIf(attacker -> !before.blockersOf(attacker).isEmpty() && blockersOf(attacker).isEmpty());
        return new CombatState(attackers, attackDeclared, blockersDeclared, blocks, stillBlocked, damageStep, damageDealt, firstStrikers);
    }

    public List<CardObjectReference> blockersOf(CardObjectReference attacker) {
        return blocks.entrySet().stream().filter(e -> e.getValue().equals(attacker)).map(Map.Entry::getKey).toList();
    }
}
