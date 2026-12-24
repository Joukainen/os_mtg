package org.osswe.mtg.game;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The current combat phase, from the declaration of attackers until the end of combat step ends.
 *
 * @param attackers        creatures that are still attacking
 * @param attackDeclared   whether any creature was declared as an attacker, even if none remain (CR 508.8)
 * @param blockersDeclared whether blockers have been declared, possibly none
 * @param blocks           the attackers each creature that is still blocking blocks. A creature that blocks one member of a
 *                         band blocks all of them (CR 702.22h)
 * @param blocked          attackers that became blocked; they stay blocked if their blockers leave (CR 509.1h)
 * @param damageStep       which combat damage step has begun
 * @param damageDealt      whether the damage of that step has been dealt
 * @param firstStrikers    creatures that had first strike as the first combat damage step began (CR 510.4)
 * @param bands            groups of attackers that attack together (CR 702.22)
 * @param divisions        damage that has been divided so far in this step, by the creature that deals it and the recipient
 */
public record CombatState(List<CardObjectReference> attackers, boolean attackDeclared, boolean blockersDeclared,
                          Map<CardObjectReference, List<CardObjectReference>> blocks, Set<CardObjectReference> blocked,
                          DamageStep damageStep, boolean damageDealt, Set<CardObjectReference> firstStrikers,
                          List<Set<CardObjectReference>> bands, Map<UUID, Map<UUID, Integer>> divisions) {

    public enum DamageStep { NONE, FIRST_STRIKE, REGULAR }

    public CombatState {
        attackers = List.copyOf(attackers);
        Map<CardObjectReference, List<CardObjectReference>> copied = new HashMap<>();
        blocks.forEach((blocker, attacked) -> copied.put(blocker, List.copyOf(attacked)));
        blocks = Map.copyOf(copied);
        blocked = Set.copyOf(blocked);
        firstStrikers = Set.copyOf(firstStrikers);
        bands = bands.stream().map(Set::copyOf).toList();
        divisions = Map.copyOf(divisions);
    }

    public static CombatState attack(List<CardObjectReference> attackers) { return attack(attackers, List.of()); }

    public static CombatState attack(List<CardObjectReference> attackers, List<Set<CardObjectReference>> bands) {
        return new CombatState(attackers, !attackers.isEmpty(), false, Map.of(), Set.of(), DamageStep.NONE, false, Set.of(), bands, Map.of());
    }

    public CombatState withBlocks(Map<CardObjectReference, List<CardObjectReference>> newBlocks) {
        Set<CardObjectReference> nowBlocked = new HashSet<>(blocked);
        newBlocks.values().forEach(nowBlocked::addAll);
        return new CombatState(attackers, attackDeclared, true, newBlocks, nowBlocked, damageStep, damageDealt, firstStrikers, bands, divisions);
    }

    public CombatState beginDamage(DamageStep step, Set<CardObjectReference> newFirstStrikers) {
        return new CombatState(attackers, attackDeclared, blockersDeclared, blocks, blocked, step, false, newFirstStrikers, bands, Map.of());
    }

    public CombatState withDamageDealt() {
        return new CombatState(attackers, attackDeclared, blockersDeclared, blocks, blocked, damageStep, true, firstStrikers, bands, Map.of());
    }

    public CombatState withDivisions(Map<UUID, Map<UUID, Integer>> newDivisions) {
        return new CombatState(attackers, attackDeclared, blockersDeclared, blocks, blocked, damageStep, damageDealt, firstStrikers, bands, newDivisions);
    }

    /** Removes creatures from combat (CR 506.4). */
    public CombatState retain(Set<CardObjectReference> remaining) {
        Map<CardObjectReference, List<CardObjectReference>> remainingBlocks = new HashMap<>(blocks);
        remainingBlocks.keySet().retainAll(remaining);
        List<Set<CardObjectReference>> remainingBands = new ArrayList<>();
        for (Set<CardObjectReference> band : bands) {
            Set<CardObjectReference> left = new HashSet<>(band);
            left.retainAll(remaining);
            if (left.size() > 1) remainingBands.add(left);
        }
        return new CombatState(attackers.stream().filter(remaining::contains).toList(), attackDeclared, blockersDeclared,
                remainingBlocks, blocked, damageStep, damageDealt, firstStrikers, remainingBands, divisions);
    }

    /** Attackers that lost all their blockers since {@code before} are unblocked again, which only some old cards say. */
    public CombatState withoutEmptyBlocks(CombatState before) {
        Set<CardObjectReference> stillBlocked = new HashSet<>(blocked);
        stillBlocked.removeIf(attacker -> !before.blockersOf(attacker).isEmpty() && blockersOf(attacker).isEmpty());
        return new CombatState(attackers, attackDeclared, blockersDeclared, blocks, stillBlocked, damageStep, damageDealt, firstStrikers, bands, divisions);
    }

    /** Always in the same order, also after the game has been saved and read back. */
    public List<CardObjectReference> blockersOf(CardObjectReference attacker) {
        return blocks.entrySet().stream().filter(entry -> entry.getValue().contains(attacker)).map(Map.Entry::getKey)
                .sorted(Comparator.comparing(CardObjectReference::instanceId)).toList();
    }

    /** The attackers that this creature blocks and that are still attacking. */
    public List<CardObjectReference> attackersBlockedBy(CardObjectReference blocker) {
        return blocks.getOrDefault(blocker, List.of()).stream().filter(attackers::contains).toList();
    }

    public boolean isBlocking(UUID blocker, UUID attacker) {
        return blocks.entrySet().stream().anyMatch(entry -> entry.getKey().instanceId().equals(blocker)
                && entry.getValue().stream().anyMatch(ref -> ref.instanceId().equals(attacker)));
    }

    /** The band of an attacker, or only the attacker itself. */
    public Set<CardObjectReference> bandOf(CardObjectReference attacker) {
        return bands.stream().filter(band -> band.contains(attacker)).findFirst().orElse(Set.of(attacker));
    }
}
