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
 * @param regeneration   one entry for each regeneration shield; a creature can have several (CR 701.15)
 * @param noRegeneration permanents that cannot be regenerated this turn
 * @param noCombat       whether all combat damage is prevented this turn
 * @param blackjack      the latest Chaos Orb flip of this turn, or null; it stays so that both players can see the result
 * @param paused         the choice a player must make before something can go on; otherwise null
 */
public record Scheduled(List<PlayerId> extraTurns, List<DelayedMana> delayedMana, Set<CardObjectReference> noCombatDamage,
                        List<CardObjectReference> regeneration, Set<CardObjectReference> noRegeneration, boolean noCombat,
                        Pause paused, Blackjack blackjack) {
    private static final Scheduled NOTHING = new Scheduled(List.of(), List.of(), Set.of(), List.of(), Set.of(), false, null, null);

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
        regeneration = List.copyOf(regeneration);
        noRegeneration = Set.copyOf(noRegeneration);
    }

    public static Scheduled nothing() { return NOTHING; }

    public Scheduled addExtraTurn(PlayerId player) {
        List<PlayerId> turns = new ArrayList<>(extraTurns);
        turns.addFirst(player);
        return with(turns, delayedMana);
    }

    public Scheduled withoutNextExtraTurn() { return with(extraTurns.subList(1, extraTurns.size()), delayedMana); }

    public Scheduled addMana(DelayedMana mana) {
        List<DelayedMana> all = new ArrayList<>(delayedMana);
        all.add(mana);
        return with(extraTurns, all);
    }

    public Scheduled withoutManaFor(PlayerId player) {
        return with(extraTurns, delayedMana.stream().filter(mana -> !mana.controllerId().equals(player)).toList());
    }

    private Scheduled with(List<PlayerId> turns, List<DelayedMana> mana) {
        return new Scheduled(turns, mana, noCombatDamage, regeneration, noRegeneration, noCombat, paused, blackjack);
    }

    public Scheduled preventCombatDamage(CardObjectReference creature) {
        return new Scheduled(extraTurns, delayedMana, plus(noCombatDamage, creature), regeneration, noRegeneration, noCombat, paused, blackjack);
    }

    public Scheduled preventAllCombatDamage() {
        return new Scheduled(extraTurns, delayedMana, noCombatDamage, regeneration, noRegeneration, true, paused, blackjack);
    }

    public Scheduled addRegeneration(CardObjectReference permanent) {
        List<CardObjectReference> all = new ArrayList<>(regeneration);
        all.add(permanent);
        return new Scheduled(extraTurns, delayedMana, noCombatDamage, all, noRegeneration, noCombat, paused, blackjack);
    }

    /** Uses up one regeneration shield. */
    public Scheduled useRegeneration(CardObjectReference permanent) {
        List<CardObjectReference> all = new ArrayList<>(regeneration);
        all.remove(permanent);
        return new Scheduled(extraTurns, delayedMana, noCombatDamage, all, noRegeneration, noCombat, paused, blackjack);
    }

    public Scheduled forbidRegeneration(CardObjectReference permanent) {
        return new Scheduled(extraTurns, delayedMana, noCombatDamage, regeneration, plus(noRegeneration, permanent), noCombat, paused, blackjack);
    }

    private static Set<CardObjectReference> plus(Set<CardObjectReference> set, CardObjectReference added) {
        Set<CardObjectReference> all = new HashSet<>(set);
        all.add(added);
        return all;
    }

    /** Without what only lasts for this turn. */
    public Scheduled endOfTurn() {
        return new Scheduled(extraTurns, delayedMana, Set.of(), List.of(), Set.of(), false, paused, null);
    }

    public Scheduled pause(PauseReason reason, PlayerId player, int number) { return with(new Pause(reason, player, number), blackjack); }

    public Scheduled resume() { return with(null, blackjack); }

    public Scheduled withBlackjack(Blackjack round) { return with(paused, round); }

    private Scheduled with(Pause pause, Blackjack round) {
        return new Scheduled(extraTurns, delayedMana, noCombatDamage, regeneration, noRegeneration, noCombat, pause, round);
    }
}
