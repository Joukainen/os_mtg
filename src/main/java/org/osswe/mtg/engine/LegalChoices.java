package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.stream.Stream;

/**
 * Lists what a player may do, so that a client never has to know the rules.
 *
 * <p>Every action is tried on the immutable state with the same code that performs it. The list therefore
 * cannot disagree with the engine.
 */
public final class LegalChoices {
    public enum ActionKind { PLAY_LAND, CAST, ADD_MANA, USE_ABILITY }

    /**
     * One thing a player with priority may do, besides passing.
     *
     * @param targets  the legal targets; empty if the action has no target
     * @param maximumX the highest X the mana in the pool can pay for; null if the cost has no X
     * @param mana     for {@code ADD_MANA}, the mana this adds, one letter per mana; otherwise null
     * @param sacrifice whether the permanent is sacrificed as a cost
     * @param maximumTargets how many of the targets may be chosen. Each target after the first makes X one lower at most
     * @param ability  for {@code USE_ABILITY}, which of the permanent's abilities this is; for {@code CAST}, which of the
     *                 effects of a "choose one" spell
     * @param text     the rules text of that ability or effect
     * @param minimumTargets how many targets must be chosen at least
     * @param divided        damage that the player divides as they choose among the targets, by naming a target once for each; 0 for anything else
     * @param taps     what would be tapped automatically for the lowest cost; empty if the mana pool is enough
     * @param changedCost what it costs now, such as {@code {1}}, when other cards have changed the printed cost; otherwise null.
     *                    Always null for a cost with X
     */
    public record LegalAction(ActionKind kind, UUID cardId, List<UUID> targets, Integer maximumX, String mana, boolean sacrifice,
                              int maximumTargets, String ability, String text, int minimumTargets, List<UUID> taps, int divided, String changedCost) {
        LegalAction(ActionKind kind, UUID cardId, List<UUID> targets, Integer maximumX, String mana, boolean sacrifice,
                    int maximumTargets, String ability, String text) {
            this(kind, cardId, targets, maximumX, mana, sacrifice, maximumTargets, ability, text, Math.min(1, maximumTargets), List.of(), 0, null);
        }

        LegalAction(ActionKind kind, UUID cardId, List<UUID> targets, Integer maximumX, String mana, boolean sacrifice) {
            this(kind, cardId, targets, maximumX, mana, sacrifice, targets.isEmpty() ? 0 : 1, null, null);
        }

        public LegalAction {
            targets = List.copyOf(targets);
            taps = List.copyOf(taps);
        }
    }

    /**
     * Damage a player must divide. {@code attackerId} is the creature that deals it, which can also be a blocker, and
     * {@code lethal} has the damage each creature needs before the player can get any.
     */
    public record DamageDivision(UUID attackerId, int power, Map<UUID, Integer> lethal, UUID tramplesOver) {
        public DamageDivision { lethal = Map.copyOf(lethal); }
    }

    /** So that nobody can keep the server busy with a deck of lands that make several colors. */
    static final int MOST_POOLS = 20_000;

    private final RulesSequencer sequencer;
    private final GameEngine lands = new GameEngine();
    private final SpellEngine spells = new SpellEngine();
    private final ArtifactRulesEngine artifacts = new ArtifactRulesEngine();
    private final CombatEngine combat = new CombatEngine();

    public LegalChoices(RulesSequencer sequencer) { this.sequencer = Objects.requireNonNull(sequencer); }

    /** The actions of the player who has priority; empty for anyone else. Only mana already in the pool counts. */
    public List<LegalAction> actions(GameState state, PlayerId actor) { return actions(state, actor, false); }

    /** The same, but also with mana that {@link AutoTap} can make. */
    public List<LegalAction> actionsWithAutoTap(GameState state, PlayerId actor) { return actions(state, actor, true); }

    private List<LegalAction> actions(GameState state, PlayerId actor, boolean tapping) {
        if (state.status() != GameStatus.ACTIVE || state.priority().playerWithPriority().filter(actor::equals).isEmpty()) {
            return List.of();
        }
        DerivedGameState derived = sequencer.project(state);
        PlayerState player = state.players().get(actor);
        AutoTap tapper = tapping ? new AutoTap(spells, sequencer::project, state, derived, actor) : null;
        List<LegalAction> result = new ArrayList<>();
        for (UUID card : player.hand()) {
            if (isLegal(() -> lands.playLand(state, actor, card))) {
                result.add(new LegalAction(ActionKind.PLAY_LAND, card, List.of(), null, null, false));
            }
            result.addAll(casts(state, derived, player, card, tapper));
        }
        for (UUID card : player.graveyard()) result.addAll(casts(state, derived, player, card, tapper));
        for (UUID permanent : player.battlefield()) {
            for (ManaAbility ability : spells.manaAbilities(state, derived, permanent)) {
                if (isLegal(() -> spells.activateManaAbility(state, derived, actor, permanent, ability))) {
                    result.add(new LegalAction(ActionKind.ADD_MANA, permanent, List.of(), null, ability.mana(), ability.sacrifice()));
                }
            }
            if (definition(state, permanent).abilities().contains(ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT)) {
                List<UUID> targets = SpellEngine.targetsOnTable(state).stream()
                        .filter(target -> isLegal(() -> artifacts.activateRelicBarrier(state, derived, actor, permanent, target))).toList();
                if (!targets.isEmpty()) result.add(new LegalAction(ActionKind.USE_ABILITY, permanent, targets, null, null, false));
            }
        }
        for (UUID card : player.hand()) {
            for (ActivatedAbility ability : SpellEngine.abilities(state, derived, actor, card)) ability(state, derived, player, card, ability, tapper).ifPresent(result::add);
        }
        for (UUID permanent : onBattlefield(state, actor)) {
            for (ActivatedAbility ability : ActivatedAbility.all(derived.characteristics(permanent).abilities())) {
                if (SpellEngine.mayUse(state, derived, actor, permanent, ability)) ability(state, derived, player, permanent, ability, tapper).ifPresent(result::add);
            }
        }
        for (Scheduled.Fact fact : state.scheduled().facts()) {
            if (!fact.key().startsWith("granted ") || !fact.player().equals(actor)) continue;
            ability(state, derived, player, fact.card().instanceId(), ActivatedAbility.parse(fact.key().substring("granted ".length())), tapper).ifPresent(result::add);
        }
        return result;
    }

    /**
     * True if the player could play a land, use an ability or cast a spell now, also with mana they have not
     * made yet. Making mana does not count as doing something.
     */
    public boolean canAct(GameState state, PlayerId actor) { return canAct(state, actor, action -> true); }

    /** The same, but without what a player would hardly want to do at this moment, so that they need not be asked. */
    boolean canActUsefully(GameState state, PlayerId actor) {
        DerivedGameState derived = sequencer.project(state);
        return canAct(state, actor, action -> action.ability() == null || !ActivatedAbility.isKey(action.ability())
                || !ActivatedAbility.parse(action.ability()).makesCreature() || isTimeToMakeCreature(state, derived, actor, action));
    }

    /**
     * Whether the triggered ability on top of the stack makes its controller sacrifice something, and they can counter it or let its source
     * phase out: Phyrexian Dreadnought with Stifle or Vision Charm. The game must not go past that, although the ability is their own.
     */
    boolean canAnswerOwnSacrifice(GameState state, PlayerId actor) {
        StackObject top = state.stack().getLast();
        if (top.kind() != StackObjectKind.TRIGGERED_ABILITY || !top.controllerId().equals(actor)
                || top.sourceCardInstanceId() == null || state.cardInstances().get(top.sourceCardInstanceId()).zone() != Zone.BATTLEFIELD
                || Effects.steps(state, top).stream().noneMatch(step -> step.operation() == SpellAbility.Operation.SACRIFICE)) return false;
        return canAct(state, actor, action -> action.targets().contains(top.objectId())
                || action.ability() != null && action.ability().contains(UniqueEffects.PHASE_OUT_ARTIFACT) && action.targets().contains(top.sourceCardInstanceId()));
    }

    /**
     * Whether what is on top of the stack is about something the player can still tap for mana, as when Relic Barrier targets a Mox. They may want
     * the mana before it is too late, also if there is nothing to spend it on yet. Hurkyl's Recall and Mana Short target the player instead.
     */
    boolean canSaveMana(GameState state, PlayerId actor) {
        DerivedGameState derived = sequencer.project(state);
        StackObject top = state.stack().getLast();
        List<UUID> targets = top.targets().stream().map(StackObject.TargetReference::targetId).toList();
        boolean allArtifacts = false, allLands = false;
        if (targets.contains(actor.value())) {
            for (SpellAbility step : Effects.steps(state, top)) {
                if (step.operation() != SpellAbility.Operation.RETURN_TO_HAND && step.operation() != SpellAbility.Operation.TAP_ALL) continue;
                allArtifacts |= step.filter().contains("artifact");
                allLands |= step.filter().contains("land");
            }
        }
        for (UUID permanent : onBattlefield(state, actor)) {
            DerivedCharacteristics card = derived.characteristics(permanent);
            if (!targets.contains(permanent) && !(allArtifacts && card.cardTypes().contains("Artifact")) && !(allLands && card.isLand())) continue;
            if (spells.manaAbilities(state, derived, permanent).stream().anyMatch(ability -> isLegal(() -> spells.activateManaAbility(state, derived, actor, permanent, ability)))) return true;
        }
        return false;
    }

    /** Whether the player has something that is no creature yet, such as Mishra's Factory, and could make it one and attack with it this turn. */
    boolean canMakeAttacker(GameState state, PlayerId actor) {
        if (!actor.equals(state.activePlayerId())) return false;
        DerivedGameState derived = sequencer.project(state);
        return canAct(state, actor, action -> action.ability() != null && ActivatedAbility.isKey(action.ability())
                && ActivatedAbility.parse(action.ability()).makesCreature() && isTimeToMakeCreature(state, derived, actor, action));
    }

    /** A land becomes a creature to attack or to block. It must be able to, and something else must pay for it. */
    private boolean isTimeToMakeCreature(GameState state, DerivedGameState derived, PlayerId actor, LegalAction action) {
        CardInstance permanent = state.cardInstances().get(action.cardId());
        if (!state.stack().isEmpty() || permanent.tapped() || derived.characteristics(action.cardId()).isCreature()) return false;
        boolean ownTurn = actor.equals(state.activePlayerId());
        if (ownTurn ? state.step().compareTo(GameStep.DECLARE_ATTACKERS) >= 0 || !state.presentSinceControllersTurnBegan(permanent)
                : state.step().compareTo(GameStep.DECLARE_BLOCKERS) >= 0) return false;
        return new AutoTap(spells, sequencer::project, state, derived, actor)
                .taps(SpellEngine.abilityCosts(state, derived, actor, action.cardId(), ActivatedAbility.parse(action.ability()), 0), null, action.cardId(), List.of()).isPresent();
    }

    private boolean canAct(GameState state, PlayerId actor, java.util.function.Predicate<LegalAction> counts) {
        // One pool that can pay for each cost is enough, because nothing else depends on which mana it is.
        Set<ManaPool> pools = possiblePools(state, actor), useful = new LinkedHashSet<>();
        // With this many ways to make mana, there is nearly always something to do, and asking once too often does no harm.
        if (pools.isEmpty()) return true;
        useful.add(pools.iterator().next());
        DerivedGameState derived = sequencer.project(state);
        PlayerState player = state.players().get(actor);
        Stream.concat(Stream.concat(player.hand().stream(), player.graveyard().stream()).flatMap(card -> costsOf(state, derived, actor, card)),
                        onBattlefield(state, actor).stream().flatMap(id -> ActivatedAbility.all(derived.characteristics(id).abilities()).stream()
                                .filter(ability -> SpellEngine.mayUse(state, derived, actor, id, ability))
                                .flatMap(ability -> SpellEngine.abilityCosts(state, derived, actor, id, ability, 0).stream()))).distinct()
                .forEach(cost -> pools.stream().filter(pool -> pool.suggestPayment(cost, 0).isPresent()).findFirst().ifPresent(useful::add));
        return useful.stream().anyMatch(pool -> {
            Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
            players.put(actor, players.get(actor).withManaPool(pool));
            GameState paid = state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
            return actions(paid, actor).stream().anyMatch(action -> action.kind() != ActionKind.ADD_MANA && counts.test(action));
        });
    }

    /** What a card in the hand or the graveyard can cost, for each way to use it there. */
    private static Stream<ManaCost> costsOf(GameState state, DerivedGameState derived, PlayerId actor, UUID card) {
        CardDefinition definition = definition(state, card);
        Zone zone = state.cardInstances().get(card).zone();
        Stream<ManaCost> abilities = SpellEngine.abilities(state, derived, actor, card).stream().filter(ability -> zone == Zone.HAND)
                .flatMap(ability -> SpellEngine.abilityCosts(state, derived, actor, card, ability, 0).stream());
        return definition.isLand() ? abilities : Stream.concat(Casting.all(definition).stream().filter(casting -> casting.from() == zone).map(Casting::mode).distinct()
                .flatMap(mode -> SpellEngine.spellCosts(state, derived, actor, card, mode, 1, 0).stream()), abilities);
    }

    /** What the mana pool can hold after using every mana source once, for each way to choose colors. Empty if there are more than {@link #MOST_POOLS}. */
    Set<ManaPool> possiblePools(GameState state, PlayerId actor) {
        DerivedGameState derived = sequencer.project(state);
        Set<ManaPool> pools = Set.of(state.players().get(actor).manaPool());
        for (UUID permanent : state.players().get(actor).battlefield()) {
            List<ManaPool> added = spells.manaAbilities(state, derived, permanent).stream()
                    .filter(ability -> isLegal(() -> spells.activateManaAbility(state, derived, actor, permanent, ability)))
                    .map(ability -> spells.producedMana(state, derived, permanent, ability)).toList();
            if (added.isEmpty()) continue;
            Set<ManaPool> next = new HashSet<>();
            for (ManaPool pool : pools) added.forEach(mana -> next.add(pool.plus(mana)));
            if (next.size() > MOST_POOLS) return Set.of();
            pools = next;
        }
        return pools;
    }

    /** The attackers each creature may block, while blockers are being declared. One that must block has only those that make it. */
    public Map<UUID, List<UUID>> blocks(GameState state) {
        DerivedGameState derived = sequencer.project(state);
        Map<UUID, List<UUID>> result = new HashMap<>();
        Map<UUID, List<UUID>> forcing = CombatEngine.isCamouflaged(state) ? Map.of() : combat.mustBlock(state, derived);
        for (UUID blocker : combat.possibleBlockers(state, derived)) {
            List<UUID> forced = forcing.get(blocker);
            result.put(blocker, forced != null && CombatEngine.blocksEach(derived, blocker) == 1 ? forced : combat.blockable(state, derived, blocker));
        }
        return result;
    }

    /** How many attackers each creature may block, for those that may block more than one. */
    public Map<UUID, Integer> blocksEach(GameState state) {
        DerivedGameState derived = sequencer.project(state);
        Map<UUID, Integer> result = new HashMap<>();
        for (UUID blocker : combat.possibleBlockers(state, derived)) {
            int most = Math.min(CombatEngine.blocksEach(derived, blocker), state.combat().attackers().size());
            if (most > 1) result.put(blocker, most);
        }
        return result;
    }

    /** The creatures that can attack if the player goes on now, in their own turn before the attack. */
    public List<UUID> attackersNext(GameState state, PlayerId actor) {
        boolean beforeAttack = state.step() == GameStep.PRECOMBAT_MAIN || state.step() == GameStep.BEGIN_COMBAT;
        return beforeAttack && actor.equals(state.activePlayerId()) && state.stack().isEmpty() ? combat.possibleAttackers(state, sequencer.project(state)) : List.of();
    }

    /** The opponent's cards that trigger at the beginning of the next step, when that is a draw step or an end step. This is the last chance to do something before them. */
    public List<UUID> triggersNext(GameState state, PlayerId actor) {
        if (!state.stack().isEmpty()) return List.of();
        return sequencer.triggersNext(state).stream().filter(trigger -> !trigger.controllerId().equals(actor))
                .map(StackObject::sourceCardInstanceId).filter(Objects::nonNull).distinct().toList();
    }

    /** Attackers that must be declared, while attackers are being declared. */
    public List<UUID> mustAttack(GameState state) { return combat.mustAttack(state, sequencer.project(state)); }

    /** Creatures that must block, while blockers are being declared. */
    public List<UUID> mustBlock(GameState state) {
        return CombatEngine.isCamouflaged(state) ? List.of() : List.copyOf(combat.requiredBlocks(state, sequencer.project(state)).keySet());
    }

    /** The divisions to make while combat damage is being assigned. */
    public List<DamageDivision> divisions(GameState state) {
        DerivedGameState derived = sequencer.project(state);
        return combat.divisions(state, derived).stream().map(division -> {
            Map<UUID, Integer> lethal = new HashMap<>();
            for (CardObjectReference recipient : division.recipients()) {
                lethal.put(recipient.instanceId(), Math.max(0, CombatEngine.lethalDamage(state, derived, recipient)));
            }
            return new DamageDivision(division.creature().instanceId(), CombatEngine.power(derived, division.creature()), lethal,
                    division.tramples() ? CombatEngine.defender(state).value() : null);
        }).toList();
    }

    /** The player's own permanents first, and then those of the opponent, because anyone can use some abilities. */
    private static List<UUID> onBattlefield(GameState state, PlayerId actor) {
        return Stream.concat(state.players().get(actor).battlefield().stream(),
                state.players().get(Effects.opponentOf(state, actor)).battlefield().stream()).toList();
    }

    private List<LegalAction> casts(GameState state, DerivedGameState derived, PlayerState player, UUID card, AutoTap tapper) {
        CardDefinition definition = definition(state, card);
        if (definition.isLand() || !SpellEngine.isSupported(definition)) return List.of();
        Zone zone = state.cardInstances().get(card).zone();
        List<LegalAction> result = new ArrayList<>();
        for (Casting casting : Casting.all(definition)) if (casting.from() == zone) cast(state, derived, player, card, casting, tapper).ifPresent(result::add);
        return result;
    }

    private Optional<LegalAction> cast(GameState state, DerivedGameState derived, PlayerState player, UUID card, Casting casting, AutoTap tapper) {
        String mode = casting.mode();
        CardDefinition definition = definition(state, card);
        SpellAbility step = SpellEngine.targetStep(definition, mode);
        ManaCost cost = casting.manaCost(definition);
        Trial trial = (targets, x) -> {
            List<ManaCost> costs = SpellEngine.spellCosts(state, derived, player.id(), card, mode, targets.size(), x);
            AutoTap.Paid paid = tapped(state, derived, tapper, costs, card, null, targets);
            ManaPool payment = SpellEngine.suggest(SpellEngine.available(paid.state(), player.id(), card, paid.derived()), costs)
                    .orElseThrow(() -> new GameRuleViolation("Not enough mana"));
            spells.cast(paid.state(), paid.derived(), player.id(), new SpellEngine.CastRequest(card, targets.isEmpty() ? null : targets.getFirst(), x, payment,
                    targets.isEmpty() ? List.of() : targets.subList(1, targets.size()), mode));
        };
        return action(spells, state, derived, step, SpellEngine.isAura(definition), casting.choosesX(definition),
                x -> StackObject.spell(player.id(), card, casting.effect(), List.of(), x), trial,
                cost.xSymbols() > 0 ? player.manaPool().total() + (tapper == null ? 0 : tapper.most()) : player.graveyard().size())
                .flatMap(found -> stillThere(found, tapper, trial))
                .map(found -> new LegalAction(ActionKind.CAST, card, found.targets(), found.maximumX(), null, casting.sacrifices(), found.maximum(), mode, casting.text(definition), found.minimum(),
                        taps(tapper, found, SpellEngine.impliedX(state, derived, step, first(found)),
                                x -> SpellEngine.spellCosts(state, derived, player.id(), card, mode, found.minimum(), x), card, null),
                        step != null && step.amount().equals("divide_four") ? found.maximum() : 0,
                        changed(cost, SpellEngine.spellCosts(state, derived, player.id(), card, mode, Math.min(1, found.minimum()), 0))));
    }

    private Optional<LegalAction> ability(GameState state, DerivedGameState derived, PlayerState player, UUID permanent, ActivatedAbility ability, AutoTap given) {
        CardInstance card = state.cardInstances().get(permanent);
        AutoTap tapper = AutoTap.isLeftToThePlayer(ability) ? null : given;
        boolean counters = ability.counters() != null && ability.counters().startsWith("X ");
        UUID never = permanent;
        Trial trial = (targets, x) -> {
            AutoTap.Paid paid = tapped(state, derived, tapper, SpellEngine.abilityCosts(state, derived, player.id(), permanent, ability, ability.fixedX() ? card.counters("pin") : x),
                    null, never, targets);
            spells.activateAbility(paid.state(), paid.derived(), player.id(), permanent, ability.key(), targets, x, TRIAL);
        };
        return action(spells, state, derived, ability.effect().targeted() ? ability.effect() : null, false, counters || ability.manaCost().xSymbols() > 0 && !ability.fixedX(),
                x -> StackObject.ability(StackObjectKind.ACTIVATED_ABILITY, player.id(), card, ability.key(), List.of()).withChosenX(x), trial,
                counters ? card.counters(ability.counters().substring(2)) : player.manaPool().total() + (tapper == null ? 0 : tapper.most()))
                .flatMap(found -> stillThere(found, tapper, trial))
                .map(found -> new LegalAction(ActionKind.USE_ABILITY, permanent, found.targets(), found.maximumX(), null, ability.sacrifice(),
                        found.maximum(), ability.key(), ability.text(definition(state, permanent).oracleText(), derived.characteristics(permanent).abilities()), found.minimum(),
                        taps(tapper, found, ability.fixedX() ? Integer.valueOf(card.counters("pin")) : SpellEngine.impliedX(state, derived, ability.effect(), first(found)),
                                x -> SpellEngine.abilityCosts(state, derived, player.id(), permanent, ability, x), null, never), 0,
                        changed(ability.manaCost(), SpellEngine.abilityCosts(state, derived, player.id(), permanent, ability, 0))));
    }

    /** The first of the ways to pay as text, if it is not the printed cost. With X the cost is not known before X is chosen. */
    private static String changed(ManaCost printed, List<ManaCost> now) {
        return printed.xSymbols() > 0 || now.getFirst().equals(printed) ? null : AutoTap.text(now.getFirst());
    }

    /** The game after enough has been tapped for the cost; the same game if only the mana pool counts. */
    private static AutoTap.Paid tapped(GameState state, DerivedGameState derived, AutoTap tapper, List<ManaCost> costs, UUID card, UUID never, List<UUID> targets) {
        return tapper == null ? new AutoTap.Paid(state, derived, List.of())
                : tapper.tap(tapper.taps(costs, card, never, targets).orElseThrow(() -> new GameRuleViolation("Not enough mana")));
    }

    /** Without a single target that would have to be sacrificed for mana to pay the cost. */
    private static Optional<Found> stillThere(Found found, AutoTap tapper, Trial trial) {
        if (tapper == null || found.maximum() != 1) return Optional.of(found);
        List<UUID> targets = found.targets().stream().filter(target -> !tapper.sacrifices(target) || isLegal(() -> trial.perform(List.of(target), 0))).toList();
        return targets.isEmpty() ? Optional.empty() : Optional.of(new Found(targets, found.maximumX(), found.minimum(), found.maximum()));
    }

    private static List<UUID> first(Found found) { return found.targets().subList(0, Math.min(found.minimum(), found.targets().size())); }

    private static List<UUID> taps(AutoTap tapper, Found found, Integer impliedX, java.util.function.IntFunction<List<ManaCost>> costs, UUID card, UUID never) {
        if (tapper == null) return List.of();
        return tapper.taps(costs.apply(impliedX == null ? 0 : impliedX), card, never, first(found)).orElse(List.of()).stream().map(AutoTap.Tap::cardId).toList();
    }

    /** Trying an action must not use up random numbers of the game. */
    private static final java.util.Random TRIAL = new java.util.Random(0);

    record Found(List<UUID> targets, Integer maximumX, int minimum, int maximum) {}

    interface Trial { void perform(List<UUID> targets, int x); }

    /** Which targets and values of X there are. Every target that fits is as good as another, so only one combination is tried. */
    static Optional<Found> action(SpellEngine spells, GameState state, DerivedGameState derived, SpellAbility step, boolean aura, boolean choosesX,
                                   java.util.function.IntFunction<StackObject> object, Trial trial, int highestX) {
        boolean targeted = step != null || aura;
        if (!targeted) {
            if (!isLegal(() -> trial.perform(List.of(), 0)) && !(choosesX && isLegal(() -> trial.perform(List.of(), 1)))) return Optional.empty();
            return Optional.of(new Found(List.of(), choosesX ? highestX(x -> trial.perform(List.of(), x), highestX) : null, 0, 0));
        }
        boolean perX = !aura && step.targetCount().equals("X"), decided = !aura && SpellEngine.isDecided(step);
        List<UUID> targets = SpellEngine.targetsOnTable(state).stream().filter(id -> {
            Integer x = decided ? SpellEngine.impliedX(state, derived, step, List.of(id)) : Integer.valueOf(0);
            return x != null && spells.findTarget(state, derived, object.apply(x), id).isPresent()
                    && (!decided || isLegal(() -> trial.perform(List.of(id), x)));
        }).toList();
        if (perX) {
            int most = 0;
            while (most < targets.size() && isLegal(most + 1, trial, targets)) most++;
            return most == 0 ? Optional.empty() : Optional.of(new Found(targets, null, 1, most));
        }
        boolean any = !aura && (step.dividesDamage() || step.targetCount().equals("+"));
        int minimum = aura || any ? 1 : Integer.parseInt(step.targetCount());
        if (targets.size() < minimum) return Optional.empty();
        List<UUID> first = minimum == 2 ? legalPair(targets, trial) : targets.subList(0, minimum);
        if (first.isEmpty()) return Optional.empty();
        if (!aura && step.amount().equals("divide_four")) return !isLegal(() -> trial.perform(first, 0)) ? Optional.empty() : Optional.of(new Found(targets, null, 1, 4));
        if (!aura && step.operation() == SpellAbility.Operation.PUT_ON_TOP && any) {
            int most = (int) state.players().values().stream().mapToLong(player -> targets.stream().filter(player.graveyard()::contains).count()).max().orElse(1);
            return !isLegal(() -> trial.perform(first, 0)) ? Optional.empty() : Optional.of(new Found(targets, null, 1, most));
        }
        if (!decided && !isLegal(() -> trial.perform(first, 0))) return Optional.empty();
        int maximum = minimum;
        while (any && maximum < targets.size()) {
            List<UUID> more = targets.subList(0, maximum + 1);
            if (!isLegal(() -> trial.perform(more, 0))) break;
            maximum++;
        }
        return Optional.of(new Found(targets, choosesX && !decided ? highestX(x -> trial.perform(first, x), highestX) : null, minimum, maximum));
    }

    /** Two targets that go together; empty if there are none. */
    private static List<UUID> legalPair(List<UUID> targets, Trial trial) {
        for (UUID one : targets) {
            for (UUID two : targets) if (!one.equals(two) && isLegal(() -> trial.perform(List.of(one, two), 0))) return List.of(one, two);
        }
        return List.of();
    }

    private static boolean isLegal(int x, Trial trial, List<UUID> targets) { return isLegal(() -> trial.perform(targets.subList(0, x), x)); }

    private static int highestX(java.util.function.IntConsumer trial, int highest) {
        if (highest < 1 || !isLegal(() -> trial.accept(1))) return 0;
        // With endless mana there can be thousands to try, so it is done by halves. What is legal for some X is legal for all lower ones.
        int legal = 1, above = highest + 1;
        while (above - legal > 1) {
            int middle = legal + (above - legal) / 2;
            if (isLegal(() -> trial.accept(middle))) legal = middle; else above = middle;
        }
        return legal;
    }

    private static CardDefinition definition(GameState state, UUID card) {
        return state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId());
    }

    private static boolean isLegal(Runnable action) {
        try {
            action.run();
            return true;
        } catch (GameRuleViolation illegal) {
            return false;
        }
    }
}
