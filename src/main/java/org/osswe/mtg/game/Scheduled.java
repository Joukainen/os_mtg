package org.osswe.mtg.game;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * What spells and abilities have set up for later.
 *
 * @param extraTurns     the players who take an extra turn after this one; the most recently created turn is taken
 *                       first (CR 500.7)
 * @param delayedMana    mana to add at the beginning of a player's next main phase
 * @param noCombatDamage creatures whose combat damage is prevented this turn, both dealt to and dealt by them
 * @param blackjack      the latest Chaos Orb flip of this turn, or null; it stays so that both players can see the result
 * @param paused         the choice a player must make before something can go on; otherwise null
 */
public record Scheduled(List<PlayerId> extraTurns, List<DelayedMana> delayedMana, Set<CardObjectReference> noCombatDamage,
                        Pause paused, Blackjack blackjack) {
    private static final Scheduled NOTHING = new Scheduled(List.of(), List.of(), Set.of(), null, null);

    /** @param sourceId the card that created the delayed ability */
    public record DelayedMana(PlayerId controllerId, UUID sourceId, int amount) {}

    public enum PauseReason {
        /** The spell on top of the stack is resolving, and its controller searches their library. */
        SEARCH_LIBRARY,
        /** The ability on top of the stack is resolving, and the player may pay for it. */
        PAY,
        /** Copy Artifact is resolving, and its controller chooses what it becomes. */
        COPY_ARTIFACT,
        /** Balance is resolving; the number is the round: lands, cards in hand or creatures. */
        BALANCE,
        /** Recall is resolving; the number is how many cards to discard, and then to return. */
        RECALL_DISCARD, RECALL_RETURN,
        /** Chaos Orb is resolving: the players agree on how to play, draw cards, and choose what is hit. */
        ORB_GENTLEMAN, ORB_DRAW, ORB_HIT,
        /** The upkeep has begun, and the active player chooses the target of a triggered ability. */
        CHOOSE_UPKEEP_TARGET
    }

    /** @param number what it means depends on the reason */
    public record Pause(PauseReason reason, PlayerId playerId, int number) {}

    public Scheduled {
        extraTurns = List.copyOf(extraTurns);
        delayedMana = List.copyOf(delayedMana);
        noCombatDamage = Set.copyOf(noCombatDamage);
    }

    public static Scheduled nothing() { return NOTHING; }

    public Scheduled addExtraTurn(PlayerId player) {
        List<PlayerId> turns = new ArrayList<>(extraTurns);
        turns.addFirst(player);
        return new Scheduled(turns, delayedMana, noCombatDamage, paused, blackjack);
    }

    public Scheduled withoutNextExtraTurn() {
        return new Scheduled(extraTurns.subList(1, extraTurns.size()), delayedMana, noCombatDamage, paused, blackjack);
    }

    public Scheduled addMana(DelayedMana mana) {
        List<DelayedMana> all = new ArrayList<>(delayedMana);
        all.add(mana);
        return new Scheduled(extraTurns, all, noCombatDamage, paused, blackjack);
    }

    public Scheduled withoutManaFor(PlayerId player) {
        return new Scheduled(extraTurns, delayedMana.stream().filter(mana -> !mana.controllerId().equals(player)).toList(),
                noCombatDamage, paused, blackjack);
    }

    public Scheduled preventCombatDamage(CardObjectReference creature) {
        Set<CardObjectReference> all = new HashSet<>(noCombatDamage);
        all.add(creature);
        return new Scheduled(extraTurns, delayedMana, all, paused, blackjack);
    }

    public Scheduled endOfTurn() { return new Scheduled(extraTurns, delayedMana, Set.of(), paused, null); }

    public Scheduled pause(PauseReason reason, PlayerId player, int number) {
        return new Scheduled(extraTurns, delayedMana, noCombatDamage, new Pause(reason, player, number), blackjack);
    }

    public Scheduled resume() { return new Scheduled(extraTurns, delayedMana, noCombatDamage, null, blackjack); }

    public Scheduled withBlackjack(Blackjack round) { return new Scheduled(extraTurns, delayedMana, noCombatDamage, paused, round); }
}
