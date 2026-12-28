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
 * haste only for attacking.
 *
 * <p>{@code banding} and {@code bands_with=<filter>} are the two kinds of banding. {@code blocks_more=<number>} is how many
 * additional creatures a creature can block, and {@code blocks_all} says that it must block every attacker it can.
 * {@code menace} is that at least two creatures must block it, and {@code attack_barred_by=<filter>} that it cannot attack while the
 * defending player controls such a permanent.
 * {@code attack_cost:<steps>} is asked before attackers are declared; the creature can attack if the steps leave the fact
 * {@code attack_paid} on it. {@code attack_needs_activity} is Arboria.
 */
final class CombatEngine {
    static final String FLYING = "flying";
    static final String REACH = "reach";
    static final String FIRST_STRIKE = "first_strike";
    static final String TRAMPLE = "trample";
    static final String VIGILANCE = "vigilance";
    static final String DEFENDER = "defender";
    static final String HASTE = "haste";

    /** The player skipped a draw because of Island Sanctuary; it lasts until their next turn. A land type follows: creatures with that landwalk can attack. */
    static final String SANCTUARY = "kept:until_turn:sanctuary_";
    /** The player cast a spell or put a nontoken permanent onto the battlefield during their last turn. */
    static final String BUSY = "kept:busy";
    /** Camouflage was cast this turn. */
    static final String CAMOUFLAGE = "camouflage";

    /** CR 508.1a, 702.3b, 702.10b. */
    List<UUID> possibleAttackers(GameState state, DerivedGameState derived) {
        return ableToAttack(state, derived).stream().filter(id -> arguments(derived.characteristics(id), "attack_cost:").findAny().isEmpty()
                || state.scheduled().facts("attack_paid").stream().anyMatch(fact -> state.cardInstances().get(id).matches(fact.card()))).toList();
    }

    /** Creatures that can attack if everything that must be paid for it is paid. */
    List<UUID> ableToAttack(GameState state, DerivedGameState derived) {
        return creaturesOf(state, derived, state.activePlayerId())
                .filter(card -> !card.tapped() && (!has(derived, card, DEFENDER) || has(derived, card, "attacks_despite_defender")))
                .filter(card -> mayAttack(state, derived, card))
                .filter(card -> has(derived, card, HASTE) || has(derived, card, "attacks_with_haste") || state.presentSinceControllersTurnBegan(card))
                .map(CardInstance::instanceId).toList();
    }

    private static boolean mayAttack(GameState state, DerivedGameState derived, CardInstance creature) {
        DerivedCharacteristics c = derived.characteristics(creature.instanceId());
        if (c.abilities().contains("cannot_attack") || creature.counters("note:held") > 0 || state.scheduled().facts("no_attacks").size() > 0) return false;
        PlayerId defender = defender(state);
        if (!c.abilities().contains(FLYING) && state.scheduled().facts().stream().anyMatch(fact -> fact.key().startsWith(SANCTUARY) && fact.player().equals(defender)
                && !c.abilities().contains("landwalk_" + fact.key().substring(SANCTUARY.length())))) return false;
        if (onBattlefield(state).anyMatch(card -> has(derived, card, "attack_needs_activity"))
                && state.scheduled().facts(BUSY).stream().noneMatch(fact -> fact.player().equals(defender))) return false;
        return arguments(c, "attack_needs=").allMatch(land -> controls(state, derived, defender(state), land))
                && arguments(c, "attack_barred_by=").noneMatch(filter -> controls(state, derived, defender(state), filter))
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

    EngineResult declareAttackers(GameState state, DerivedGameState derived, List<UUID> chosen, List<List<UUID>> bands) {
        checkBands(state, derived, chosen, bands);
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
        CombatState combat = CombatState.attack(chosen.stream().map(id -> cards.get(id).objectReference()).toList(), bands.stream()
                .map(band -> band.stream().map(id -> cards.get(id).objectReference()).collect(Collectors.toSet())).toList());
        List<Scheduled.Fact> could = possibleAttackers(state, derived).stream()
                .map(id -> new Scheduled.Fact("could_attack", state.activePlayerId(), state.cardInstances().get(id).objectReference(), null, 1)).toList();
        GameState next = state.next(state.players(), cards, state.stack(), state.step(), state.priority()).withCombat(combat);
        return new EngineResult(could.isEmpty() ? next : next.withScheduled(next.scheduled().with(edit -> edit.facts.addAll(could))), events);
    }

    /** CR 702.22c: creatures with banding and up to one without, or creatures of one kind where one bands with that kind. */
    private static void checkBands(GameState state, DerivedGameState derived, List<UUID> attackers, List<List<UUID>> bands) {
        Set<UUID> used = new HashSet<>();
        for (List<UUID> band : bands) {
            if (band.size() < 2 || !attackers.containsAll(band) || !band.stream().allMatch(used::add)) {
                throw new GameRuleViolation("A band has at least two attackers, and an attacker can only be in one band");
            }
            long without = band.stream().filter(id -> !derived.characteristics(id).abilities().contains(BANDING)).count();
            boolean alike = band.stream().flatMap(id -> arguments(derived.characteristics(id), BANDS_WITH))
                    .anyMatch(kind -> band.stream().allMatch(id -> isKind(state, derived, kind, id)));
            if (without > 1 && !alike || without == band.size() && !alike) throw new GameRuleViolation("These creatures cannot attack in a band");
        }
    }

    private static final String BANDING = "banding", BANDS_WITH = "bands_with=";

    private static boolean isKind(GameState state, DerivedGameState derived, String kind, UUID id) {
        return Targets.matches(kind, derived.characteristics(id).controllerId(), id, state, id, derived.characteristics(id));
    }

    /** Whether banding among these creatures lets their controller divide the damage dealt to them (CR 702.22j-k). */
    private static boolean bandTogether(GameState state, DerivedGameState derived, List<CardObjectReference> creatures) {
        List<UUID> ids = creatures.stream().map(CardObjectReference::instanceId).toList();
        return ids.stream().anyMatch(id -> derived.characteristics(id).abilities().contains(BANDING))
                || ids.stream().flatMap(id -> arguments(derived.characteristics(id), BANDS_WITH).filter(kind -> isKind(state, derived, kind, id)))
                        .anyMatch(kind -> ids.stream().filter(id -> isKind(state, derived, kind, id)).count() > 1);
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
                return canBlock(state, derived, state.cardInstances().get(blocker), attacker) && enoughBlockers(state, derived, attacker) && arguments(a, "lure=")
                        .anyMatch(filter -> fits(state, filter, attacker.instanceId(), a, blocker, derived.characteristics(blocker)));
            }).map(CardObjectReference::instanceId).toList();
            if (!lures.isEmpty()) required.put(blocker, lures);
        }
        return required;
    }

    /** How many attackers a creature can block. */
    static int blocksEach(DerivedGameState derived, UUID blocker) {
        return 1 + arguments(derived.characteristics(blocker), "blocks_more=").mapToInt(Integer::parseInt).sum();
    }

    /** The smallest declaration of blocks that is legal. */
    Map<UUID, List<UUID>> requiredBlocks(GameState state, DerivedGameState derived) {
        Map<UUID, List<UUID>> required = new HashMap<>();
        int limit = blockLimit(state, derived);
        for (UUID blocker : possibleBlockers(state, derived)) {
            if (required.size() < limit && has(derived, state.cardInstances().get(blocker), "blocks_all")) required.put(blocker, blockableAlone(state, derived, blocker));
        }
        required.values().removeIf(List::isEmpty);
        // A creature that needs two blockers gets as many as possible, so that it is not left with one.
        Map<UUID, List<UUID>> lured = mustBlock(state, derived);
        for (var entry : lured.entrySet()) {
            if (required.size() < limit) required.putIfAbsent(entry.getKey(), List.of(entry.getValue().stream().max(java.util.Comparator.<UUID, Boolean>comparing(id -> !hasMenace(derived, id))
                    .thenComparing(id -> lured.values().stream().filter(lures -> lures.contains(id)).count())).orElseThrow()));
        }
        return withoutLoneBlockers(derived, required);
    }

    static final String MENACE = "menace";

    private static boolean hasMenace(DerivedGameState derived, UUID attacker) { return derived.characteristics(attacker).abilities().contains(MENACE); }

    /** Whether there are two creatures that can block an attacker that cannot be blocked by only one (CR 702.111b). */
    private static boolean enoughBlockers(GameState state, DerivedGameState derived, CardObjectReference attacker) {
        return !hasMenace(derived, attacker.instanceId()) || creaturesOf(state, derived, defender(state)).filter(card -> canBlock(state, derived, card, attacker)).limit(2).count() == 2;
    }

    /** What a creature can block whatever the others do. */
    private List<UUID> blockableAlone(GameState state, DerivedGameState derived, UUID blocker) {
        return blockable(state, derived, blocker).stream().filter(id -> !hasMenace(derived, id)).toList();
    }

    /** The attackers that need two blockers and have one. */
    private static List<UUID> blockedByOne(DerivedGameState derived, Map<UUID, List<UUID>> blocks) {
        return blocks.values().stream().flatMap(List::stream).distinct().filter(id -> hasMenace(derived, id)
                && blocks.values().stream().filter(attackers -> attackers.contains(id)).count() == 1).toList();
    }

    private static Map<UUID, List<UUID>> withoutLoneBlockers(DerivedGameState derived, Map<UUID, List<UUID>> blocks) {
        List<UUID> free = blockedByOne(derived, blocks);
        if (free.isEmpty()) return blocks;
        Map<UUID, List<UUID>> left = new HashMap<>();
        blocks.forEach((blocker, attackers) -> {
            List<UUID> rest = attackers.stream().filter(id -> !free.contains(id)).toList();
            if (!rest.isEmpty()) left.put(blocker, rest);
        });
        return left;
    }

    List<UUID> blockable(GameState state, DerivedGameState derived, UUID blocker) {
        boolean hidden = isCamouflaged(state);
        return state.combat().attackers().stream().filter(attacker -> hidden || canBlock(state, derived, state.cardInstances().get(blocker), attacker) && enoughBlockers(state, derived, attacker))
                .map(CardObjectReference::instanceId).toList();
    }

    static boolean isCamouflaged(GameState state) { return !state.scheduled().facts(CAMOUFLAGE).isEmpty(); }

    /** Creatures that could legally block at least one attacker. */
    List<UUID> possibleBlockers(GameState state, DerivedGameState derived) {
        if (isCamouflaged(state) && !state.combat().attackers().isEmpty()) {
            return creaturesOf(state, derived, defender(state)).filter(card -> !card.tapped()).map(CardInstance::instanceId).toList();
        }
        return creaturesOf(state, derived, defender(state))
                .filter(card -> state.combat().attackers().stream().anyMatch(attacker -> canBlock(state, derived, card, attacker) && enoughBlockers(state, derived, attacker)))
                .map(CardInstance::instanceId).toList();
    }

    /**
     * @param chosen the attackers each creature blocks. With Camouflage the attackers only stand for piles, and the piles are
     *               then given to the attackers at random
     */
    EngineResult declareBlockers(GameState state, DerivedGameState derived, Map<UUID, List<UUID>> chosen, java.util.random.RandomGenerator random) {
        List<UUID> possible = possibleBlockers(state, derived);
        List<UUID> attacking = state.combat().attackers().stream().map(CardObjectReference::instanceId).toList();
        for (var entry : chosen.entrySet()) {
            List<UUID> attackers = entry.getValue();
            if (attackers.isEmpty() || new HashSet<>(attackers).size() != attackers.size()) throw new GameRuleViolation("Name each attacker once");
            if (!attacking.containsAll(attackers)) throw new GameRuleViolation("A creature can only block an attacking creature");
            if (!possible.contains(entry.getKey()) || !blockable(state, derived, entry.getKey()).containsAll(attackers)) {
                throw new GameRuleViolation("A chosen creature cannot block that attacker");
            }
            if (attackers.size() > blocksEach(derived, entry.getKey())) throw new GameRuleViolation("A creature cannot block that many attackers");
        }
        Map<UUID, List<UUID>> declared = chosen;
        if (isCamouflaged(state)) {
            declared = shuffled(state, derived, chosen, attacking, random);
        } else {
            int limit = blockLimit(state, derived);
            if (chosen.size() > limit) throw new GameRuleViolation("No more than " + limit + " creatures can block");
            if (!blockedByOne(derived, chosen).isEmpty()) throw new GameRuleViolation("A creature with menace must be blocked by two or more creatures, or not at all");
            Map<UUID, List<UUID>> required = mustBlock(state, derived), least = requiredBlocks(state, derived);
            if (required.entrySet().stream().filter(entry -> chosen.getOrDefault(entry.getKey(), List.of()).stream().anyMatch(entry.getValue()::contains)).count()
                    < required.entrySet().stream().filter(entry -> least.getOrDefault(entry.getKey(), List.of()).stream().anyMatch(entry.getValue()::contains)).count()) {
                throw new GameRuleViolation("A creature that must block was not chosen, or blocks another creature");
            }
            if (limit == Integer.MAX_VALUE && possible.stream().filter(id -> has(derived, state.cardInstances().get(id), "blocks_all"))
                    .anyMatch(id -> !chosen.getOrDefault(id, List.of()).containsAll(blockableAlone(state, derived, id)))) {
                throw new GameRuleViolation("A creature must block every attacker it can");
            }
        }
        Map<CardObjectReference, List<CardObjectReference>> blocks = new HashMap<>();
        List<EngineEvent> events = new ArrayList<>();
        declared.forEach((blockerId, attackers) -> {
            Set<CardObjectReference> all = new LinkedHashSet<>();
            for (CardObjectReference attacker : state.combat().attackers()) if (attackers.contains(attacker.instanceId())) all.addAll(state.combat().bandOf(attacker));
            blocks.put(state.cardInstances().get(blockerId).objectReference(), List.copyOf(all));
            all.forEach(attacker -> events.add(EngineEvent.aimed(EventType.BLOCKER_DECLARED, defender(state).value(), blockerId, attacker.instanceId())));
        });
        return new EngineResult(advance(state).withCombat(state.combat().withBlocks(blocks)), events);
    }

    private Map<UUID, List<UUID>> shuffled(GameState state, DerivedGameState derived, Map<UUID, List<UUID>> piles, List<UUID> attacking, java.util.random.RandomGenerator random) {
        List<UUID> order = new ArrayList<>(attacking);
        Collections.shuffle(order, random);
        Map<UUID, List<UUID>> blocks = new HashMap<>();
        piles.forEach((blocker, attackers) -> {
            List<UUID> real = attackers.stream().map(attacker -> order.get(attacking.indexOf(attacker))).filter(attacker -> canBlock(state, derived,
                    state.cardInstances().get(blocker), state.cardInstances().get(attacker).objectReference())).toList();
            if (!real.isEmpty()) blocks.put(blocker, real);
        });
        return withoutLoneBlockers(derived, blocks);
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

    /** Illusionary Mask: a face-down creature that would assign combat damage now is turned face up first. */
    GameState turnUpFighters(GameState state, DerivedGameState derived) {
        CombatState combat = state.combat();
        GameState next = state;
        for (CardObjectReference ref : fighters(combat).toList()) {
            boolean attacks = combat.attackers().contains(ref);
            boolean assigns = !(attacks ? combat.blockersOf(ref) : combat.attackersBlockedBy(ref)).isEmpty() || attacks && !combat.blocked().contains(ref);
            if (assigns && dealsDamageNow(combat, ref) && power(derived, ref) > 0) next = FaceDown.turnUp(next, ref.instanceId());
        }
        return next;
    }

    /**
     * Damage that somebody must divide.
     *
     * @param creature   the creature that deals it
     * @param by         who divides it. Banding gives this to the controller of the creatures that are dealt the damage
     * @param recipients the creatures it can be divided among
     * @param tramples   whether the defending player can also be dealt some of it
     */
    record Division(CardObjectReference creature, PlayerId by, List<CardObjectReference> recipients, boolean tramples) {}

    /** All damage of this step that must be divided, whether it has been done or not. */
    private static List<Division> allDivisions(GameState state, DerivedGameState derived) {
        CombatState combat = state.combat();
        PlayerId active = state.activePlayerId(), defender = defender(state);
        List<Division> divisions = new ArrayList<>();
        fighters(combat).filter(ref -> dealsDamageNow(combat, ref) && power(derived, ref) > 0 && !isPrevented(state, ref.instanceId())).forEach(ref -> {
            boolean attacks = combat.attackers().contains(ref);
            List<CardObjectReference> recipients = attacks ? combat.blockersOf(ref) : combat.attackersBlockedBy(ref);
            boolean banded = bandTogether(state, derived, recipients);
            boolean tramples = attacks && !banded && tramples(state, derived, ref);
            if (recipients.size() > 1 || recipients.size() == 1 && tramples) {
                divisions.add(new Division(ref, attacks == banded ? defender : active, recipients, tramples));
            }
        });
        return divisions;
    }

    /** The damage that one player must divide now. The active player goes first; it is empty when everything is settled. */
    List<Division> divisions(GameState state, DerivedGameState derived) {
        List<Division> left = allDivisions(state, derived).stream()
                .filter(division -> !state.combat().divisions().containsKey(division.creature().instanceId())).toList();
        PlayerId first = left.stream().anyMatch(division -> division.by().equals(state.activePlayerId())) ? state.activePlayerId() : defender(state);
        return left.stream().filter(division -> division.by().equals(first)).toList();
    }

    /**
     * Assigns combat damage, and deals all of it at once when both players have finished (CR 510.1-510.2).
     *
     * @param chosen for each creature in {@link #divisions}, the damage by recipient. A recipient is a creature or, with
     *               trample, the defending player.
     */
    EngineResult dealDamage(GameState state, DerivedGameState derived, Map<UUID, Map<UUID, Integer>> chosen) {
        CombatState combat = state.combat();
        List<Division> asked = divisions(state, derived);
        if (!chosen.keySet().equals(asked.stream().map(division -> division.creature().instanceId()).collect(Collectors.toSet()))) {
            throw new GameRuleViolation("Damage must be divided for exactly the attackers that require it");
        }
        for (Division division : asked) checkDivision(state, derived, division, chosen.get(division.creature().instanceId()));
        if (!asked.isEmpty()) {
            Map<UUID, Map<UUID, Integer>> settled = new HashMap<>(combat.divisions());
            settled.putAll(chosen);
            GameState next = advance(state).withCombat(combat.withDivisions(settled));
            return divisions(next, derived).isEmpty() ? dealDamage(next, derived, Map.of()) : new EngineResult(next, List.of());
        }
        UUID defendingPlayer = defender(state).value();
        List<Hit> hits = new ArrayList<>();
        fighters(combat).forEach(ref -> {
            int power = power(derived, ref);
            if (!dealsDamageNow(combat, ref) || power <= 0 || isPrevented(state, ref.instanceId())) return;
            boolean attacks = combat.attackers().contains(ref);
            List<CardObjectReference> recipients = attacks ? combat.blockersOf(ref) : combat.attackersBlockedBy(ref);
            Map<UUID, Integer> division = combat.divisions().get(ref.instanceId());
            if (division == null) {
                if (!recipients.isEmpty()) division = Map.of(recipients.getFirst().instanceId(), power);
                // Unblocked, or trampling over blockers that are gone (CR 702.19d).
                else if (attacks && (!combat.blocked().contains(ref) || tramples(state, derived, ref))) division = Map.of(defendingPlayer, power);
                else return;
            }
            hits.add(new Hit(ref.instanceId(), attacks ? state.activePlayerId() : defender(state), division));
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

    private static void checkDivision(GameState state, DerivedGameState derived, Division asked, Map<UUID, Integer> division) {
        UUID defendingPlayer = defender(state).value();
        Set<UUID> recipients = asked.recipients().stream().map(CardObjectReference::instanceId).collect(Collectors.toCollection(HashSet::new));
        if (asked.tramples()) recipients.add(defendingPlayer);
        long total = 0;
        for (Map.Entry<UUID, Integer> entry : division.entrySet()) {
            if (!recipients.contains(entry.getKey()) || entry.getValue() == null || entry.getValue() < 0) {
                throw new GameRuleViolation("Damage was assigned to an illegal recipient or in a negative amount");
            }
            total += entry.getValue();
        }
        if (total != power(derived, asked.creature())) throw new GameRuleViolation("The divided damage must equal the attacker's power");
        // CR 702.19b, without counting damage from other attackers to the same blocker.
        if (division.getOrDefault(defendingPlayer, 0) > 0) {
            for (CardObjectReference blocker : asked.recipients()) {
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
        return Damage.canBePrevented(state) && (state.scheduled().noCombat() || state.scheduled().noCombatDamage().stream()
                .anyMatch(ref -> ref.instanceId().equals(creature) && state.cardInstances().get(creature).matches(ref)));
    }

    private static boolean dealsDamageNow(CombatState combat, CardObjectReference creature) {
        return (combat.damageStep() == DamageStep.FIRST_STRIKE) == combat.firstStrikers().contains(creature);
    }

    static boolean canBlock(GameState state, DerivedGameState derived, CardInstance blocker, CardObjectReference attacker) {
        DerivedCharacteristics a = derived.characteristics(attacker.instanceId()), b = derived.characteristics(blocker.instanceId());
        if (blocker.tapped() || a.abilities().contains("unblockable") || b.abilities().contains("cannot_block")) return false;
        if (a.abilities().contains(FLYING) && !b.abilities().contains(FLYING) && !b.abilities().contains(REACH)) return false;
        if (a.abilities().contains("shadow") != b.abilities().contains("shadow")) return false;
        if (a.abilities().contains("fear") && !b.cardTypes().contains("Artifact") && !b.colors().contains("B")) return false;
        if (Protection.isProtected(a, b.colors())) return false;
        // Raging River: only creatures in the pile that was chosen for the attacker, or with flying.
        if (!state.scheduled().facts("river").isEmpty() && !b.abilities().contains(FLYING)
                && Targets.happened(state, "left_pile", blocker.instanceId()) != Targets.happened(state, "left_attacker", attacker.instanceId())) return false;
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
