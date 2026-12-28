package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.Fact;
import org.osswe.mtg.game.Scheduled.LastSeen;
import org.osswe.mtg.game.StackObject.Memory;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Triggered abilities, except Howling Mine, which {@link ArtifactRulesEngine} handles.
 *
 * <p>The general ability key is {@code when:<event>:<condition>:<steps>}, with the condition as in {@link Amounts#holds} and
 * the steps as in {@link SpellAbility}. The condition is checked when the ability triggers and again when it resolves
 * (CR 603.4). The event is a word and what it must be about:
 * <ul>
 * <li>{@code upkeep}, {@code draw_step}, {@code combat}, {@code end_of_combat} and {@code end_step} with whose it is:
 *     {@code you}, {@code opponent}, {@code each} or {@code enchanted} for the controller of the enchanted permanent
 * <li>{@code enters}, {@code leaves}, {@code dies}, {@code to_graveyard}, {@code tapped}, {@code cast}, {@code attacks},
 *     {@code unblocked}, {@code becomes_blocked}, {@code begins_blocking}, which happens once however many creatures it blocks, {@code tapped_for_mana} and {@code activated_without_tap} with a filter as in
 *     {@link Targets}
 * <li>{@code targeted}, when something on the battlefield becomes the target of a spell or ability, and {@code cycles each}, whoever cycles a card
 * <li>{@code you_cast this}, when the spell itself is cast, and {@code cycled this} when the card is
 * <li>{@code attack}, once however many creatures attack, {@code draws}, {@code discards} and {@code plays_land} with {@code you}, {@code opponent} or {@code each}
 * <li>{@code damages <source> > <recipient>}, {@code blocks <blocker> > <attacker>} and {@code fights <one> > <other>}, where
 *     {@code fights} is blocking or being blocked. {@code combat_damages <source> > <player>} is only about combat damage from attackers. A recipient can also be {@code you}, {@code opponent} or {@code player}
 * <li>{@code state}, which triggers whenever the condition holds and the ability is not already on the stack (CR 603.8)
 * </ul>
 * {@code from_graveyard:} or {@code from_exile:} in front of the key is for a card that has the ability in that zone. It only
 * works for the beginning of steps. {@code discarded_by_opponent this} is found by {@link Effects#discarded}.
 *
 * <p>In the steps, {@code @event} is what the event was about, the second one if there are two, {@code @chosen} the first of
 * two, {@code @that_player} the player it concerns, and the amount {@code amount} how much damage it was.
 */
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
     * {@code upkeep:<whose>:<damage or gain>:<amount>}: something happens to the player whose upkeep it is. The amount is
     * a number, {@code above<number>} or {@code below<number>} for the difference from the cards in their hand, or
     * {@code count=<filter>} for the permanents they control. {@code opponent} is the one who was chosen as the permanent entered.
     */
    private static final String UPKEEP = "upkeep:";
    /** "When you control no" permanent that matches the filter after the colon, "sacrifice this." */
    private static final String SACRIFICE_WITHOUT = "sacrifice_without:";
    /** "When you control a" permanent that matches the filter after the colon, "sacrifice this." */
    private static final String SACRIFICE_WITH = "sacrifice_with:";
    /** With a number after it: "Whenever this becomes blocked, it gets +N/+N for each creature blocking it beyond the first." */
    private static final String RAMPAGE = "rampage_";
    /** The cost after the colon is paid in the first upkeep, or the permanent is sacrificed (CR 702.30). */
    private static final String ECHO = "echo:";
    /** When the player's last upkeep began, as a revision of the game. It is only kept in games with {@link #ECHO}. */
    static final String LAST_UPKEEP = "kept:last_upkeep";
    /**
     * "As this enters, choose an opponent." That stays the same player when somebody else gains control of the permanent. No card puts
     * such a permanent onto the battlefield under another player's control, so with two players it is always the opponent of its owner.
     */
    private static final String CHOSEN_OPPONENT = "chosen_opponent";
    private static final String DELAYED_MANA = "delayed_mana:";
    static final String WHEN = "when:";
    /** This happens to a card in the hand, which has just been discarded. */
    private static final String CYCLED = "cycled";
    private static final String FROM_GRAVEYARD = "from_graveyard:", FROM_EXILE = "from_exile:";

    /** The zone a card must be in for the ability to work. */
    private static boolean worksIn(String key, Zone zone) {
        return key.startsWith(FROM_GRAVEYARD) ? zone == Zone.GRAVEYARD : key.startsWith(FROM_EXILE) ? zone == Zone.EXILE : zone != Zone.GRAVEYARD && zone != Zone.EXILE;
    }
    private static final Map<String, When> PARSED = new ConcurrentHashMap<>();

    private TriggeredAbilities() {}

    /** @param about the filter for what the event is about, and {@code other} for the second object; both can be empty */
    private record When(String event, String about, String other, String condition, List<SpellAbility> steps) {}

    /** Whether a key is a triggered ability that this class can read. */
    static boolean isKey(String key) { return when(key) != null; }

    /** The general form of an ability; null if the key is something else. The shorter keys are other ways to write common ones. */
    private static When when(String key) {
        When known = PARSED.get(key);
        if (known != null) return known;
        String text = longForm(key);
        if (text == null) return null;
        String[] parts = text.substring(WHEN.length()).split(":", 3);
        if (parts.length != 3) throw new IllegalStateException("Malformed trigger: " + key);
        String event = parts[0].split(" ")[0], rest = parts[0].substring(event.length()).trim();
        int arrow = rest.indexOf(" > ");
        When read = new When(event, arrow < 0 ? rest : rest.substring(0, arrow), arrow < 0 ? "" : rest.substring(arrow + 3), parts[1], SpellAbility.steps(parts[2]));
        PARSED.put(key, read);
        return read;
    }

    private static String longForm(String key) {
        if (key.startsWith(WHEN)) return key;
        if (key.startsWith(FROM_GRAVEYARD) || key.startsWith(FROM_EXILE)) return key.substring(key.indexOf(':') + 1);
        String argument = key.substring(key.indexOf(':') + 1);
        if (key.startsWith(UPKEEP_PAY_OR_SACRIFICE)) return "when:upkeep you::[present]pay:" + argument + ":@you&[no]sacrifice::@this";
        // The condition is not checked again: a permanent that was new when this triggered still is when it resolves.
        if (key.startsWith(ECHO)) return "when:upkeep you:~new_since_upkeep:[present]pay:" + argument + ":@you&[no]sacrifice::@this";
        if (key.startsWith(UPKEEP_PAY_TO_UNTAP_ENCHANTED)) {
            return "when:upkeep enchanted::[present]pay:" + argument + ":@enchanted_controller&[yes]untap::@enchanted";
        }
        if (key.startsWith(UPKEEP)) {
            String[] parts = argument.split(":", 3);
            String amount = parts[2].startsWith("above") ? "hand-" + parts[2].substring(5) : parts[2].startsWith("below") ? parts[2].substring(5) + "-hand"
                    : parts[2].startsWith("count=") ? "theirs=" + parts[2].substring(6) + " you_control" : parts[2];
            return "when:upkeep " + (parts[0].equals("opponent") ? CHOSEN_OPPONENT : parts[0]) + "::" + (parts[1].equals("damage") ? "damage:" : "gain_life:") + amount + ":@active";
        }
        if (key.startsWith(SACRIFICE_WITHOUT)) return "when:state:none=" + argument + " you_control:sacrifice::@this";
        if (key.startsWith(SACRIFICE_WITH)) return "when:state:any=" + argument + " you_control:sacrifice::@this";
        if (key.startsWith(RAMPAGE)) {
            return "when:becomes_blocked this::remember:count=creature blocking_this:beyond&remember:beyond-1:beyond&[beyond>0]"
                    + "until_end_of_turn:+" + key.substring(RAMPAGE.length()) + "*beyond/+" + key.substring(RAMPAGE.length()) + "*beyond:@this";
        }
        return switch (key) {
            case DAMAGE_WHEN_OPPONENT_DRAWS -> "when:draws opponent::damage:1:@that_player";
            case DAMAGE_WHEN_TAPPED -> "when:tapped this::damage:1:@you";
            case UPKEEP_DAMAGE_ABOVE_FOUR_CARDS -> "when:upkeep " + CHOSEN_OPPONENT + "::damage:hand-4:@active";
            case ENTERS_TAP_ENCHANTED -> "when:enters this::tap::@enchanted";
            default -> null;
        };
    }

    static List<SpellAbility> steps(String key) {
        When when = when(key);
        return when == null ? List.of() : when.steps();
    }

    /** The condition is checked again when the ability resolves, except for one that triggers on the state of the game. */
    static String conditionWhenResolving(String key) {
        When when = when(key);
        return when == null || when.event().equals("state") || when.condition().startsWith("~") ? "" : when.condition();
    }

    // Noticing what happened

    /**
     * Finds abilities that trigger because of what has happened since the last time, and lets them wait in
     * {@link Scheduled#waiting}. Also updates who controls what, and remembers what happened this turn.
     *
     * @param events what happened; only those after the ones already looked at
     */
    static GameState observe(GameState before, Function<GameState, DerivedGameState> project, List<EngineEvent> events) {
        GameState state = Control.update(before, project);
        DerivedGameState derived = project.apply(state);
        Map<UUID, LastSeen> now = new HashMap<>();
        for (PlayerState player : state.players().values()) {
            for (UUID id : player.battlefield()) now.put(id, new LastSeen(state.cardInstances().get(id), derived.characteristics(id)));
        }
        Scheduled.Seen seen = state.scheduled().seen();
        Map<UUID, LastSeen> gone = new HashMap<>();
        if (seen != null) {
            gone.putAll(seen.gone());
            seen.permanents().forEach((id, last) -> {
                if (!now.containsKey(id) || !now.get(id).card().matches(last.card().objectReference())) gone.put(id, last);
            });
        }
        Scheduled.Seen current = new Scheduled.Seen(now, state.combat(), gone);
        List<Fact> aimed = newlyTargeted(state, derived, now.keySet());
        if (events.isEmpty() && aimed.isEmpty() && current.equals(seen)) return state;
        Observer observer = new Observer(state, derived, seen == null ? now : seen.permanents(), now);
        for (Fact one : aimed) {
            observer.facts.add(one);
            observer.fire("targeted", one.target(), null, null, 0);
        }
        if (seen != null) observer.compare();
        events.forEach(observer::happened);
        if (seen != null && state.combat() != null && state.combat().blockersDeclared() && (seen.combat() == null || !seen.combat().blockersDeclared())) {
            for (CardObjectReference attacker : state.combat().attackers()) {
                if (!state.combat().blocked().contains(attacker)) {
                    observer.fire("unblocked", attacker.instanceId(), null, null, 0);
                    observer.watched("unblocked", attacker.instanceId(), null, 0);
                }
            }
        }
        observer.triggers.sort(Comparator.comparing(trigger -> !trigger.controllerId().equals(state.activePlayerId())));
        return state.withScheduled(state.scheduled().with(edit -> {
            edit.seen = current;
            edit.waiting.addAll(observer.triggers);
            observer.facts.stream().filter(fact -> fact.key().equals(LAST_UPKEEP)).forEach(latest -> edit.facts.removeIf(old -> old.key().equals(LAST_UPKEEP) && old.player().equals(latest.player())));
            edit.facts.addAll(observer.facts);
            edit.delayed.removeAll(observer.begun);
            edit.lasting.removeIf(effect -> !TemporaryEffects.lasts(state, effect));
        }));
    }

    private static final String AIMED = "aimed ";

    /** Which permanents have become the target of which object on the stack. It is only kept track of while a permanent asks. */
    private static List<Fact> newlyTargeted(GameState state, DerivedGameState derived, Set<UUID> permanents) {
        if (state.stack().isEmpty() || permanents.stream().noneMatch(id -> derived.characteristics(id).abilities().stream().anyMatch(key -> key.startsWith("when:targeted ")))) return List.of();
        return state.stack().stream().flatMap(object -> object.targets().stream().filter(target -> permanents.contains(target.targetId())
                        && state.scheduled().facts(AIMED + object.objectId()).stream().noneMatch(fact -> fact.target().equals(target.targetId())))
                .map(TargetReference::targetId).distinct().map(id -> new Fact(AIMED + object.objectId(), object.controllerId(), null, id, 1))).toList();
    }

    /** What would trigger if the step of this state began now. */
    static List<StackObject> atBeginningOfStep(GameState state, DerivedGameState derived) {
        Map<UUID, LastSeen> now = new HashMap<>();
        for (PlayerState player : state.players().values()) {
            for (UUID each : player.battlefield()) now.put(each, new LastSeen(state.cardInstances().get(each), derived.characteristics(each)));
        }
        Observer observer = new Observer(state, derived, now, now);
        observer.begins(state.step());
        return observer.triggers;
    }

    /** Whether an ability would trigger if this permanent was tapped for mana now. */
    static boolean triggersWhenTappedForMana(GameState state, DerivedGameState derived, UUID id) {
        Map<UUID, LastSeen> now = new HashMap<>();
        for (PlayerState player : state.players().values()) {
            for (UUID each : player.battlefield()) now.put(each, new LastSeen(state.cardInstances().get(each), derived.characteristics(each)));
        }
        Observer observer = new Observer(state, derived, now, now);
        observer.fire("tapped", id, null, null, 0);
        observer.fire("tapped_for_mana", id, null, derived.characteristics(id).controllerId(), 0);
        return !observer.triggers.isEmpty();
    }

    /** On a card in exile that is phased out, and on a permanent that has phased in again. */
    static final String PHASED = StateBasedActionEngine.PHASED, PHASED_IN = "note:phased_in";
    /** A Cyclopean Tomb that has gone to a graveyard. */
    private static final String TOMB = "kept:tomb";

    private static final class Observer {
        private final GameState state;
        private final DerivedGameState derived;
        private final Map<UUID, LastSeen> before, now;
        private final List<StackObject> triggers = new ArrayList<>();
        private final List<Fact> facts = new ArrayList<>();
        private final List<Scheduled.Delayed> begun = new ArrayList<>();

        private Observer(GameState state, DerivedGameState derived, Map<UUID, LastSeen> before, Map<UUID, LastSeen> now) {
            this.state = state;
            this.derived = derived;
            this.before = before;
            this.now = now;
        }

        /** What entered, left, died or became tapped. */
        void compare() {
            for (LastSeen gone : sorted(before)) {
                UUID id = gone.card().instanceId();
                LastSeen still = now.get(id);
                if (still != null && still.card().matches(gone.card().objectReference())) {
                    if (still.card().tapped() && !gone.card().tapped()) fire("tapped", id, null, null, 0);
                    if (!still.card().tapped() && gone.card().tapped()) fire("untapped", id, null, null, 0);
                    continue;
                }
                CardInstance after = state.cardInstances().get(id);
                // Phasing out is not leaving the battlefield (CR 702.26d).
                if (after == null || after.counters(PHASED) > 0) continue;
                watched("leaves", id, null, 0);
                fireBefore("leaves", id);
                if (after.zone() != Zone.GRAVEYARD) continue;
                fireBefore("to_graveyard", id);
                if (!gone.characteristics().isCreature()) continue;
                facts.add(new Fact("died", gone.characteristics().controllerId(), gone.card().objectReference(), null, 1));
                fireBefore("dies", id);
                watched("dies", id, null, 0);
            }
            for (LastSeen here : sorted(now)) {
                LastSeen old = before.get(here.card().instanceId());
                if (old != null && old.card().matches(here.card().objectReference()) || here.card().counters(PHASED_IN) > 0) continue;
                if (!here.card().token()) facts.add(new Fact("entered", here.characteristics().controllerId(), here.card().objectReference(), null, 1));
                fire("enters", here.card().instanceId(), null, null, 0);
            }
        }

        /** What a spell or ability has said will happen when something happens to this permanent this turn. */
        private void watched(String event, UUID id, UUID second, int amount) {
            for (Scheduled.Delayed waiting : state.scheduled().delayed()) {
                LastSeen last = before.get(id);
                if (!event.equals(waiting.event()) || begun.contains(waiting) || !waiting.about().instanceId().equals(id)
                        || last != null && !last.card().matches(waiting.about())) continue;
                if (!event.startsWith("damaged")) begun.add(waiting);
                Memory memory = waiting.ability().memory();
                triggers.add(new StackObject(UUID.randomUUID(), waiting.ability().kind(), waiting.ability().controllerId(), null, waiting.ability().sourceCardInstanceId(),
                        waiting.ability().abilityKey(), waiting.ability().targets(), null, waiting.ability().source(), waiting.ability().chosenX(),
                        new Memory(memory.with("amount", amount).numbers(), second == null ? memory.chosen() : List.of(second), new TargetReference("permanent", id),
                                last == null ? memory.player() : last.characteristics().controllerId())));
            }
        }

        void happened(EngineEvent event) {
            PlayerId player = event.playerId() == null ? null : new PlayerId(event.playerId());
            UUID card = event.cardInstanceId();
            switch (event.type()) {
                case STEP_BEGAN -> begins(event.step());
                case CARD_DRAWN -> {
                    facts.add(new Fact("drawn", player, reference(card), null, 1));
                    fire("draws", null, null, player, 0);
                }
                case DRAW_FAILED_FROM_EMPTY_LIBRARY -> facts.add(new Fact("failed_draw", player, null, null, 1));
                case CARD_DISCARDED -> fire("discards", null, null, player, 0);
                case LAND_PLAYED -> {
                    facts.add(new Fact("played_land", player, reference(card), null, 1));
                    fire("plays_land", card, null, player, 0);
                }
                case SPELL_CAST -> {
                    facts.add(new Fact("cast", player, reference(card), null, 1));
                    derived.characteristics(card).cardTypes().forEach(type -> facts.add(new Fact("cast_" + type.toLowerCase(Locale.ROOT), player, reference(card), null, 1)));
                    state.stack().stream().filter(object -> card.equals(object.cardInstanceId())).findFirst().ifPresent(spell -> {
                        int value = derived.characteristics(card).manaCost().manaValueOnStack(spell.chosenX());
                        fire("cast", card, spell.objectId(), player, value);
                        // "When you cast this spell" is the only kind of ability here that works on the stack.
                        fire(Map.of(card, new LastSeen(state.cardInstances().get(card), derived.characteristics(card))), "you_cast", card, spell.objectId(), player, value);
                    });
                }
                case ATTACKER_DECLARED -> {
                    if (facts.stream().noneMatch(fact -> fact.key().equals("attacked"))) fire("attack", null, null, player, 0);
                    facts.add(new Fact("attacked", player, reference(card), null, 1));
                    fire("attacks", card, null, player, 0);
                }
                case BLOCKER_DECLARED -> {
                    boolean first = Stream.concat(facts.stream(), state.scheduled().facts().stream()).noneMatch(fact -> fact.key().equals("blocked") && event.targetId().equals(fact.target()));
                    boolean begins = Stream.concat(facts.stream(), state.scheduled().facts().stream()).noneMatch(fact -> fact.key().equals("blocked") && reference(card).equals(fact.card()));
                    facts.add(new Fact("blocked", player, reference(card), event.targetId(), 1));
                    if (begins) fire("begins_blocking", card, null, player, 0);
                    fire("blocks", event.targetId(), card, player, 0);
                    fire("fights", event.targetId(), card, player, 0);
                    fire("fights", card, event.targetId(), player, 0);
                    if (first) fire("becomes_blocked", event.targetId(), null, player, 0);
                }
                case DAMAGE_DEALT -> {
                    boolean toPlayer = state.players().containsKey(new PlayerId(event.targetId()));
                    if (!toPlayer && state.combat() != null && state.combat().attackers().stream().anyMatch(attacker -> attacker.instanceId().equals(card))) {
                        watched("damaged_by_attacker", event.targetId(), card, event.amount());
                    }
                    facts.add(new Fact("damage", player, reference(card), event.targetId(), event.amount()));
                    if (toPlayer) {
                        PlayerId hurt = new PlayerId(event.targetId());
                        facts.add(new Fact("damaged", hurt, reference(card), null, event.amount()));
                        if (Amounts.characteristics(state, derived, card).cardTypes().contains("Artifact")) {
                            facts.add(new Fact("damaged_by_artifacts", hurt, reference(card), null, event.amount()));
                        }
                    }
                    if (toPlayer && state.step() == GameStep.COMBAT_DAMAGE && state.combat() != null && state.combat().attackers().stream().anyMatch(attacker -> attacker.instanceId().equals(card))) {
                        fire("combat_damages", event.targetId(), card, new PlayerId(event.targetId()), event.amount());
                    }
                    fire("damages", event.targetId(), card, toPlayer ? new PlayerId(event.targetId()) : player, event.amount());
                }
                case MANA_ADDED -> {
                    CardInstance source = state.cardInstances().get(card);
                    if (source.zone() == Zone.BATTLEFIELD && source.tapped()) fire("tapped_for_mana", card, null, player, 0);
                }
                case ABILITY_ACTIVATED -> state.stack().stream().filter(object -> object.kind() == StackObjectKind.ACTIVATED_ABILITY
                                && card.equals(object.sourceCardInstanceId())).reduce((a, b) -> b)
                        .ifPresent(ability -> {
                            if (ActivatedAbility.isKey(ability.abilityKey())) {
                                if (ActivatedAbility.parse(ability.abilityKey()).discardSelf()) {
                                    fire(Map.of(card, new LastSeen(state.cardInstances().get(card), derived.characteristics(card))), CYCLED, card, null, player, 0);
                                    fire("cycles", null, null, player, 0);
                                    return;
                                }
                                boolean tap = ActivatedAbility.parse(ability.abilityKey()).tap();
                                fire(tap ? "activated_with_tap" : "activated_without_tap", card, ability.objectId(), player, 0);
                            }
                        });
                default -> { }
            }
        }

        private void begins(GameStep step) {
            for (Scheduled.Delayed delayed : state.scheduled().delayed()) {
                if (delayed.step() != step || delayed.player() != null && !delayed.player().equals(state.activePlayerId())
                        || delayed.notThisTurn() && delayed.created() == state.turnNumber()) continue;
                begun.add(delayed);
                triggers.add(delayed.ability());
            }
            String event = switch (step) {
                case UPKEEP -> "upkeep";
                case DRAW -> "draw_step";
                case BEGIN_COMBAT -> "combat";
                case END_COMBAT -> "end_of_combat";
                case END_STEP -> "end_step";
                default -> null;
            };
            if (event == null) return;
            fire(event, null, null, state.activePlayerId(), 0);
            Map<UUID, LastSeen> elsewhere = new HashMap<>();
            for (PlayerState player : state.players().values()) {
                Stream.concat(player.graveyard().stream(), player.exile().stream()).filter(id -> definition(state, state.cardInstances().get(id)).abilities().stream()
                        .anyMatch(key -> key.startsWith("from_"))).forEach(id -> elsewhere.put(id, new LastSeen(state.cardInstances().get(id), derived.characteristics(id))));
            }
            if (!elsewhere.isEmpty()) fire(elsewhere, event, null, null, state.activePlayerId(), 0);
            if (step == GameStep.UPKEEP) cyclopeanTombs();
            if (step == GameStep.UPKEEP && state.cardDefinitions().values().stream().flatMap(card -> card.abilities().stream()).anyMatch(key -> key.startsWith(ECHO))) {
                facts.add(new Fact(LAST_UPKEEP, state.activePlayerId(), null, null, (int) state.revision()));
            }
        }

        /** For the rest of the game after a Cyclopean Tomb went to a graveyard, its owner cleans one of the lands in each upkeep. */
        private void cyclopeanTombs() {
            for (Fact tomb : state.scheduled().facts(TOMB)) {
                UUID id = tomb.card().instanceId();
                if (!tomb.player().equals(state.activePlayerId()) || Targets.all("land mired_by_this", tomb.player(), id, state, derived).isEmpty()) continue;
                triggers.add(StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, tomb.player(), state.cardInstances().get(id),
                        Effects.LATER + "choose:1:land mired_by_this&remove_counters:999 mire:@chosen&unique:unmire:@chosen", List.of()));
            }
        }

        private CardObjectReference reference(UUID id) {
            CardInstance card = id == null ? null : state.cardInstances().get(id);
            return card == null ? null : card.objectReference();
        }

        private void fire(String event, UUID about, UUID second, PlayerId player, int amount) { fire(now, event, about, second, player, amount); }

        /** Abilities look back in time for what left the battlefield (CR 603.10a). */
        private void fireBefore(String event, UUID about) { fire(before, event, about, null, null, 0); }

        private void fire(Map<UUID, LastSeen> sources, String event, UUID about, UUID second, PlayerId player, int amount) {
            for (LastSeen source : sorted(sources)) {
                for (String key : source.characteristics().abilities().stream().sorted().toList()) {
                    When when = when(key);
                    if (when == null || !when.event().equals(event) || !event.equals(CYCLED) && !worksIn(key, source.card().zone()) || !concerns(when, source, about, second, player)) continue;
                    PlayerId controller = source.characteristics().controllerId();
                    CardObjectReference aboutCard = reference(about);
                    // A spell or ability on the stack is what the event is about, and not the card.
                    boolean stackObject = event.endsWith("cast") || event.startsWith("activated");
                    TargetReference subject = stackObject ? new TargetReference("spell", second)
                            : about == null ? null : aboutCard == null ? new TargetReference("player", about)
                            : new TargetReference("permanent", about, aboutCard.zoneChangeCount());
                    PlayerId concerned = player != null ? player : about == null ? null : Amounts.characteristics(state, derived, about).controllerId();
                    UUID other = stackObject ? about : second;
                    Memory memory = new Memory(Map.of("amount", amount), other == null ? List.of() : List.of(other), subject, concerned);
                    StackObject trigger = StackObject.ability(StackObjectKind.TRIGGERED_ABILITY, controller, source.card(), key, List.of()).withMemory(memory);
                    UUID object = about != null ? about : null;
                    if (Amounts.holds(when.condition(), state, derived, trigger, object, concerned) && !(when.about().equals("anything") && joined(trigger))) triggers.add(trigger);
                }
            }
        }

        /** Damage from several sources at once is one event for "whenever this is dealt damage". */
        private boolean joined(StackObject trigger) {
            for (int i = 0; i < triggers.size(); i++) {
                StackObject one = triggers.get(i);
                if (!trigger.abilityKey().equals(one.abilityKey()) || !trigger.source().equals(one.source()) || !Objects.equals(trigger.memory().event(), one.memory().event())) continue;
                triggers.set(i, one.withMemory(one.memory().with("amount", one.memory().numbers().get("amount") + trigger.memory().numbers().get("amount"))));
                return true;
            }
            return false;
        }

        /** With two objects, the first filter is for the second argument: {@code damages <source> > <recipient>}. */
        private boolean concerns(When when, LastSeen source, UUID about, UUID second, PlayerId player) {
            PlayerId controller = source.characteristics().controllerId();
            String filter = when.other().isEmpty() ? when.about() : when.other();
            if (Set.of("you", "opponent", CHOSEN_OPPONENT, "each", "player").contains(filter)) {
                if (about != null && !state.players().containsKey(new PlayerId(about)) && !when.event().equals("plays_land")) return false;
                if (!switch (filter) {
                    case "you" -> controller.equals(player);
                    case "opponent" -> !controller.equals(player);
                    case CHOSEN_OPPONENT -> !source.card().ownerId().equals(player);
                    default -> true;
                }) return false;
            } else if (filter.equals("enchanted")) {
                if (enchanted(state, source.card()).filter(host -> host.controllerId().equals(player)).isEmpty()) return false;
            } else if (!filter.equals("anything") && !fits(filter, source, about)) {
                return false;
            }
            return when.other().isEmpty() || when.about().equals("anything") || fits(when.about(), source, second);
        }

        private boolean fits(String filter, LastSeen source, UUID id) {
            if (id == null || state.players().containsKey(new PlayerId(id))) return false;
            UUID sourceId = source.card().instanceId();
            if (filter.equals("this")) return id.equals(sourceId);
            // The Aura may have left together with the permanent it was on, so its last known information is used.
            if (filter.startsWith("enchanted_by_this")) return source.card().attachedTo() != null && source.card().attachedTo().instanceId().equals(id);
            LastSeen last = before.get(id);
            DerivedCharacteristics c = last != null && state.cardInstances().get(id).zone() != Zone.BATTLEFIELD
                    && state.cardInstances().get(id).zone() != Zone.STACK ? last.characteristics() : derived.characteristics(id);
            return Targets.matches(filter, source.characteristics().controllerId(), sourceId, state, id, c);
        }

        private static List<LastSeen> sorted(Map<UUID, LastSeen> permanents) {
            return permanents.values().stream().sorted(Comparator.comparing(one -> one.card().instanceId())).toList();
        }
    }

    /** Triggers caused by how the table looks. Such an ability does not trigger again while it is on the stack (CR 603.8). */
    static List<StackObject> forState(GameState state, DerivedGameState derived) {
        List<StackObject> triggers = new ArrayList<>(againstArabianNights(state));
        onBattlefield(state).forEach(card -> {
            for (String key : derived.characteristics(card.instanceId()).abilities()) {
                When when = when(key);
                if (when == null || !when.event().equals("state") || Stream.concat(state.stack().stream(), state.scheduled().waiting().stream())
                        .anyMatch(object -> key.equals(object.abilityKey()) && card.matches(object.source().object()))) continue;
                StackObject trigger = trigger(card, key, List.of());
                if (Amounts.holds(when.condition(), state, derived, trigger, null, card.controllerId())) triggers.add(trigger);
            }
        });
        return triggers;
    }

    private static List<StackObject> againstArabianNights(GameState state) {
        return withAbility(state, AGAINST_ARABIAN_NIGHTS)
                .filter(bottle -> withAbility(state, ARABIAN_NIGHTS).anyMatch(card -> isOther(card, bottle.instanceId())))
                .filter(bottle -> Stream.concat(state.stack().stream(), state.scheduled().waiting().stream())
                        .noneMatch(object -> AGAINST_ARABIAN_NIGHTS.equals(object.abilityKey()) && bottle.matches(object.source().object())))
                .map(bottle -> trigger(bottle, AGAINST_ARABIAN_NIGHTS, List.of())).toList();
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
        return chosen == null ? List.of() : withAbility(state, UPKEEP_DESTROY_CHOSEN_CREATURE)
                .map(card -> trigger(card, UPKEEP_DESTROY_CHOSEN_CREATURE, List.of(upkeepTarget(state, derived, chosen).orElseThrow()))).toList();
    }

    private static Optional<TargetReference> upkeepTarget(GameState state, DerivedGameState derived, UUID id) {
        UUID source = withAbility(state, UPKEEP_DESTROY_CHOSEN_CREATURE).findFirst().map(CardInstance::instanceId).orElse(id);
        return Targets.find("creature nonartifact you_control", state.activePlayerId(), source, state, derived, id);
    }

    /** The permanent an Aura is attached to now, if both are still there. */
    static Optional<CardInstance> enchanted(GameState state, CardInstance aura) {
        CardObjectReference reference = aura.attachedTo();
        return reference == null ? Optional.empty()
                : Optional.ofNullable(state.cardInstances().get(reference.instanceId())).filter(card -> card.matches(reference));
    }

    /** Whether {@link #resolve} carries out the ability; the others have steps. */
    static boolean resolves(String key) {
        return Set.of(UPKEEP_DESTROY_CHOSEN_CREATURE, AGAINST_ARABIAN_NIGHTS).contains(key) || key.startsWith(DELAYED_MANA);
    }

    static GameState resolve(GameState state, DerivedGameState derived, StackObject trigger, List<EngineEvent> events) {
        PlayerId controller = trigger.controllerId();
        CardInstance source = state.cardInstances().get(trigger.sourceCardInstanceId());
        return switch (trigger.abilityKey()) {
            case UPKEEP_DESTROY_CHOSEN_CREATURE -> {
                TargetReference target = trigger.targets().getFirst();
                yield Targets.unchanged(target, upkeepTarget(state, derived, target.targetId()))
                        ? Destruction.destroy(state, derived, target.targetId()) : state;
            }
            case AGAINST_ARABIAN_NIGHTS -> {
                GameState next = state;
                for (CardInstance card : withAbility(state, ARABIAN_NIGHTS).filter(card -> isOther(card, source.instanceId())).toList()) {
                    next = Effects.sacrifice(next, derived, card.instanceId());
                }
                yield next;
            }
            default -> {
                int amount = Integer.parseInt(trigger.abilityKey().substring(DELAYED_MANA.length()));
                events.add(EngineEvent.of(EventType.MANA_ADDED, controller.value(), trigger.sourceCardInstanceId()));
                PlayerState player = state.players().get(controller);
                yield Zones.withPlayer(state, player.withManaPool(player.manaPool().plus(ManaPool.of("C".repeat(amount)))));
            }
        };
    }

    /** The name of the card and what the triggered ability says, for a player who chooses between triggers. */
    static String text(GameState state, StackObject trigger) {
        UUID source = Amounts.source(trigger);
        if (source == null || !state.cardInstances().containsKey(source)) return "A triggered ability";
        CardDefinition card = definition(state, state.cardInstances().get(source));
        List<String> lines = card.oracleText().lines().filter(line -> line.startsWith("At ") || line.startsWith("When")).toList();
        // The key does not say which line it is, but it uses the same words. If that decides nothing, all of them are shown.
        Set<String> words = Arrays.stream(trigger.abilityKey().toLowerCase(Locale.ROOT).split("[^a-z]+")).filter(word -> word.length() > 3).collect(java.util.stream.Collectors.toSet());
        java.util.function.ToLongFunction<String> shared = line -> Arrays.stream(line.toLowerCase(Locale.ROOT).split("[^a-z]+")).distinct().filter(words::contains).count();
        long most = lines.stream().mapToLong(shared).max().orElse(0);
        List<String> best = lines.stream().filter(line -> shared.applyAsLong(line) == most).toList();
        return lines.isEmpty() ? card.name() : card.name() + ": " + String.join(" ", best);
    }

    static StackObject trigger(CardInstance source, String key, List<TargetReference> targets) {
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
