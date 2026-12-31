package org.osswe.mtg.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * What spells and abilities have set up for later, and what the game must remember. Change it with {@link #with}.
 *
 * @param extraTurns      the players who take an extra turn after this one; the most recently created turn is taken
 *                        first (CR 500.7)
 * @param delayedMana     mana to add at the beginning of a player's next main phase
 * @param noCombatDamage  creatures whose combat damage is prevented this turn, both dealt to and dealt by them
 * @param noDamageBy      creatures that deal no combat damage this turn
 * @param regeneration    one entry for each regeneration shield; a creature can have several (CR 701.15)
 * @param noRegeneration  permanents that cannot be regenerated this turn
 * @param exileIfDies     permanents that are exiled instead if they would die this turn
 * @param noCombat        whether all combat damage is prevented this turn
 * @param shields         damage prevention and redirection for this turn
 * @param facts           what has happened this turn, for cards that ask about it
 * @param delayed         abilities that trigger at a later time
 * @param control         effects that change who controls a permanent, except those of Auras
 * @param baseControllers who controls a permanent when no effect changes it; only for permanents with such an effect
 * @param lasting         continuous effects with another duration than "until end of turn"
 * @param waiting         triggered abilities that have not been put on the stack yet
 * @param seen            the battlefield as it was when triggered abilities were last looked for; null before the game starts
 * @param paused          the choice a player must make before something can go on; otherwise null
 * @param outer           the game that waits while this one is played because of Shahrazad; otherwise null
 * @param blackjack       the latest flip of Chaos Orb or Falling Star of this turn, or null; it stays so that both players can see the result
 */
public record Scheduled(List<PlayerId> extraTurns, List<DelayedMana> delayedMana, Set<CardObjectReference> noCombatDamage,
                        Set<CardObjectReference> noDamageBy, List<CardObjectReference> regeneration,
                        Set<CardObjectReference> noRegeneration, Set<CardObjectReference> exileIfDies, boolean noCombat,
                        List<Shield> shields, List<Fact> facts, List<Delayed> delayed, List<ControlEffect> control,
                        Map<CardObjectReference, PlayerId> baseControllers, List<Lasting> lasting,
                        List<StackObject> waiting, Seen seen, Pause paused, Blackjack blackjack, GameState outer) {
    private static final Scheduled NOTHING = new Scheduled(List.of(), List.of(), Set.of(), Set.of(), List.of(), Set.of(), Set.of(),
            false, List.of(), List.of(), List.of(), List.of(), Map.of(), List.of(), List.of(), null, null, null, null);

    /** @param sourceId the card that created the delayed ability */
    public record DelayedMana(PlayerId controllerId, UUID sourceId, int amount) {}

    /**
     * Prevents or changes damage.
     *
     * @param recipient    the player or permanent that is protected
     * @param card         the permanent, so that a new object with the same card is not protected; null for a player
     * @param amount       how much damage is left to prevent; negative for all of it
     * @param once         whether it is used up by the first damage it applies to
     * @param sourceFilter what the source must be; empty for any source
     * @param source       the chosen source; null for any
     * @param result       what happens besides preventing: empty, {@code gain}, {@code reflect}, {@code half}, {@code all_but_1},
     *                     or {@code redirect} to {@code other}
     */
    public record Shield(UUID recipient, CardObjectReference card, int amount, boolean once, String sourceFilter, UUID source,
                         String result, UUID other) {
        public Shield withAmount(int left) { return new Shield(recipient, card, left, once, sourceFilter, source, result, other); }
    }

    /**
     * @param key what happened, such as {@code damage} or {@code attacked}; {@code card} and {@code target} may be null. A key
     *            that begins with {@code kept:} is not forgotten at the end of the turn
     */
    public record Fact(String key, PlayerId player, CardObjectReference card, UUID target, int amount) {}

    /**
     * An ability that triggers once at the beginning of a step.
     *
     * @param player  whose step it must be; null for the next one of any player
     * @param created the turn in which it was created
     * @param notThisTurn whether it waits for a later turn
     * @param event   what it waits for instead of a step, only this turn: {@code dies}, {@code leaves} or
     *                {@code damaged_by_attacker}; null for a step
     * @param about   the permanent the event must happen to
     */
    public record Delayed(GameStep step, PlayerId player, StackObject ability, int created, boolean notThisTurn, String event, CardObjectReference about) {
        public Delayed(GameStep step, PlayerId player, StackObject ability, int created, boolean notThisTurn) {
            this(step, player, ability, created, notThisTurn, null, null);
        }
    }

    /**
     * @param source   the permanent whose ability this is; null if the effect does not depend on one
     * @param duration {@code source} while its controller controls the source, {@code source_tapped} while it is also
     *                 tapped, {@code weaker} while its power is also no greater, {@code turn} until end of turn, or {@code forever}
     */
    public record ControlEffect(CardObjectReference permanent, PlayerId controller, CardObjectReference source, String duration, long timestamp) {}

    /**
     * @param source   the permanent the effect depends on; null if it does not depend on one
     * @param duration {@code source} while the source is on the battlefield, {@code source_tapped} while it is also tapped,
     *                 {@code upkeep} until the player's next upkeep, {@code next_upkeep_end} until the end of it, which becomes
     *                 {@code upkeep_end} when the present upkeep ends, {@code combat} until end of combat, or {@code forever}
     */
    public record Lasting(ContinuousEffect effect, CardObjectReference source, String duration, PlayerId player) {}

    /** @param gone permanents that have left the battlefield this turn, as they were just before (CR 608.2h) */
    public record Seen(Map<UUID, LastSeen> permanents, CombatState combat, Map<UUID, LastSeen> gone) {
        public Seen {
            permanents = Map.copyOf(permanents);
            gone = Map.copyOf(gone);
        }
    }

    public record LastSeen(CardInstance card, DerivedCharacteristics characteristics) {}

    public enum PauseReason {
        /** The spell on top of the stack is resolving, and its controller searches their library. */
        SEARCH_LIBRARY,
        /** Copy Artifact is resolving, and its controller chooses what it becomes. */
        COPY_ARTIFACT,
        /** Balance is resolving; the number is the round: lands, cards in hand or creatures. */
        BALANCE,
        /** Recall is resolving; the number is how many cards to discard, and then to return. */
        RECALL_DISCARD, RECALL_RETURN,
        /** Chaos Orb or Falling Star is resolving: the players agree on how to play, draw cards, and choose what is hit. */
        ORB_GENTLEMAN, ORB_DRAW, ORB_AIM, ORB_REAL, ORB_HIT,
        /** The upkeep has begun, and the active player chooses the target of a triggered ability. */
        CHOOSE_UPKEEP_TARGET,
        /** The object on top of the stack is resolving; the number is which of its steps asks for a choice. */
        STEP,
        /** The object on top of the stack is not finished, because its cost needs a choice. */
        COST,
        /** The first waiting triggered ability needs a target. The number is 1 if the other player gets priority afterwards. */
        TRIGGER_TARGET,
        /** The untap step: the active player chooses what stays tapped. The number is which rule asks. */
        UNTAP,
        /** Shahrazad is resolving, and goes on when the subgame is over. */
        SUBGAME,
        /** The player chooses the order of their waiting triggered abilities. The number is as for {@code TRIGGER_TARGET}. */
        ORDER_TRIGGERS
    }

    /** @param number what it means depends on the reason */
    public record Pause(PauseReason reason, PlayerId playerId, int number) {}

    public Scheduled {
        extraTurns = List.copyOf(extraTurns);
        delayedMana = List.copyOf(delayedMana);
        noCombatDamage = Set.copyOf(noCombatDamage);
        noDamageBy = Set.copyOf(noDamageBy);
        regeneration = List.copyOf(regeneration);
        noRegeneration = Set.copyOf(noRegeneration);
        exileIfDies = Set.copyOf(exileIfDies);
        shields = List.copyOf(shields);
        facts = List.copyOf(facts);
        delayed = List.copyOf(delayed);
        control = List.copyOf(control);
        baseControllers = Map.copyOf(baseControllers);
        lasting = List.copyOf(lasting);
        waiting = List.copyOf(waiting);
    }

    public static Scheduled nothing() { return NOTHING; }

    /** A changed copy. The change works on collections that can be modified. */
    public Scheduled with(Consumer<Edit> change) {
        Edit edit = new Edit(this);
        change.accept(edit);
        return new Scheduled(edit.extraTurns, edit.delayedMana, edit.noCombatDamage, edit.noDamageBy, edit.regeneration, edit.noRegeneration,
                edit.exileIfDies, edit.noCombat, edit.shields, edit.facts, edit.delayed, edit.control, edit.baseControllers, edit.lasting,
                edit.waiting, edit.seen, edit.paused, edit.blackjack, edit.outer);
    }

    /** The parts of a copy that is being made. */
    public static final class Edit {
        public final List<PlayerId> extraTurns;
        public final List<DelayedMana> delayedMana;
        public final Set<CardObjectReference> noCombatDamage, noDamageBy, noRegeneration, exileIfDies;
        public final List<CardObjectReference> regeneration;
        public boolean noCombat;
        public final List<Shield> shields;
        public final List<Fact> facts;
        public final List<Delayed> delayed;
        public final List<ControlEffect> control;
        public final Map<CardObjectReference, PlayerId> baseControllers;
        public final List<Lasting> lasting;
        public final List<StackObject> waiting;
        public Seen seen;
        public Pause paused;
        public Blackjack blackjack;
        public GameState outer;

        private Edit(Scheduled from) {
            extraTurns = new ArrayList<>(from.extraTurns);
            delayedMana = new ArrayList<>(from.delayedMana);
            noCombatDamage = new HashSet<>(from.noCombatDamage);
            noDamageBy = new HashSet<>(from.noDamageBy);
            noRegeneration = new HashSet<>(from.noRegeneration);
            exileIfDies = new HashSet<>(from.exileIfDies);
            regeneration = new ArrayList<>(from.regeneration);
            noCombat = from.noCombat;
            shields = new ArrayList<>(from.shields);
            facts = new ArrayList<>(from.facts);
            delayed = new ArrayList<>(from.delayed);
            control = new ArrayList<>(from.control);
            baseControllers = new HashMap<>(from.baseControllers);
            lasting = new ArrayList<>(from.lasting);
            waiting = new ArrayList<>(from.waiting);
            seen = from.seen;
            paused = from.paused;
            blackjack = from.blackjack;
            outer = from.outer;
        }
    }

    public Scheduled addExtraTurn(PlayerId player) { return with(e -> e.extraTurns.addFirst(player)); }

    public Scheduled withoutNextExtraTurn() { return with(e -> e.extraTurns.removeFirst()); }

    public Scheduled addMana(DelayedMana mana) { return with(e -> e.delayedMana.add(mana)); }

    public Scheduled withoutManaFor(PlayerId player) {
        return with(e -> e.delayedMana.removeIf(mana -> mana.controllerId().equals(player)));
    }

    public Scheduled preventCombatDamage(CardObjectReference creature) { return with(e -> e.noCombatDamage.add(creature)); }

    public Scheduled preventAllCombatDamage() { return with(e -> e.noCombat = true); }

    public Scheduled addRegeneration(CardObjectReference permanent) { return with(e -> e.regeneration.add(permanent)); }

    /** Uses up one regeneration shield. */
    public Scheduled useRegeneration(CardObjectReference permanent) { return with(e -> e.regeneration.remove(permanent)); }

    public Scheduled forbidRegeneration(CardObjectReference permanent) { return with(e -> e.noRegeneration.add(permanent)); }

    /** Without what only lasts for this turn. */
    public Scheduled endOfTurn() {
        return with(e -> {
            for (var perTurn : List.of(e.noCombatDamage, e.noDamageBy, e.regeneration, e.noRegeneration, e.exileIfDies, e.shields)) perTurn.clear();
            e.facts.removeIf(fact -> !fact.key().startsWith("kept:"));
            e.delayed.removeIf(waiting -> waiting.event() != null);
            e.noCombat = false;
            e.control.removeIf(effect -> effect.duration().equals("turn"));
            e.blackjack = null;
            if (e.seen != null) e.seen = new Seen(e.seen.permanents(), e.seen.combat(), Map.of());
        });
    }

    public Scheduled pause(PauseReason reason, PlayerId player, int number) { return with(e -> e.paused = new Pause(reason, player, number)); }

    public Scheduled resume() { return with(e -> e.paused = null); }

    public Scheduled withBlackjack(Blackjack round) { return with(e -> e.blackjack = round); }

    /** A permanent as it last was on the battlefield; null if that is not known. */
    public LastSeen lastSeen(UUID id) {
        if (seen == null) return null;
        LastSeen there = seen.permanents().get(id);
        return there != null ? there : seen.gone().get(id);
    }

    /** The facts with this key, in the order they happened. */
    public List<Fact> facts(String key) { return facts.stream().filter(fact -> fact.key().equals(key)).toList(); }
}
