package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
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
     */
    public record LegalAction(ActionKind kind, UUID cardId, List<UUID> targets, Integer maximumX, String mana, boolean sacrifice,
                              int maximumTargets, String ability, String text, int minimumTargets) {
        LegalAction(ActionKind kind, UUID cardId, List<UUID> targets, Integer maximumX, String mana, boolean sacrifice,
                    int maximumTargets, String ability, String text) {
            this(kind, cardId, targets, maximumX, mana, sacrifice, maximumTargets, ability, text, Math.min(1, maximumTargets));
        }

        LegalAction(ActionKind kind, UUID cardId, List<UUID> targets, Integer maximumX, String mana, boolean sacrifice) {
            this(kind, cardId, targets, maximumX, mana, sacrifice, targets.isEmpty() ? 0 : 1, null, null);
        }

        public LegalAction { targets = List.copyOf(targets); }
    }

    /**
     * Damage a player must divide. {@code attackerId} is the creature that deals it, which can also be a blocker, and
     * {@code lethal} has the damage each creature needs before the player can get any.
     */
    public record DamageDivision(UUID attackerId, int power, Map<UUID, Integer> lethal, UUID tramplesOver) {
        public DamageDivision { lethal = Map.copyOf(lethal); }
    }

    private final RulesSequencer sequencer;
    private final GameEngine lands = new GameEngine();
    private final SpellEngine spells = new SpellEngine();
    private final ArtifactRulesEngine artifacts = new ArtifactRulesEngine();
    private final CombatEngine combat = new CombatEngine();

    public LegalChoices(RulesSequencer sequencer) { this.sequencer = Objects.requireNonNull(sequencer); }

    /** The actions of the player who has priority; empty for anyone else. Only mana already in the pool counts. */
    public List<LegalAction> actions(GameState state, PlayerId actor) {
        if (state.status() != GameStatus.ACTIVE || state.priority().playerWithPriority().filter(actor::equals).isEmpty()) {
            return List.of();
        }
        DerivedGameState derived = sequencer.project(state);
        PlayerState player = state.players().get(actor);
        List<LegalAction> result = new ArrayList<>();
        for (UUID card : player.hand()) {
            if (isLegal(() -> lands.playLand(state, actor, card))) {
                result.add(new LegalAction(ActionKind.PLAY_LAND, card, List.of(), null, null, false));
            }
            result.addAll(casts(state, derived, player, card));
        }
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
        for (UUID permanent : onBattlefield(state, actor)) {
            for (ActivatedAbility ability : ActivatedAbility.all(derived.characteristics(permanent).abilities())) {
                if (SpellEngine.mayUse(derived, actor, permanent, ability)) ability(state, derived, player, permanent, ability).ifPresent(result::add);
            }
        }
        for (Scheduled.Fact fact : state.scheduled().facts()) {
            if (!fact.key().startsWith("granted ") || !fact.player().equals(actor)) continue;
            ability(state, derived, player, fact.card().instanceId(), ActivatedAbility.parse(fact.key().substring("granted ".length()))).ifPresent(result::add);
        }
        return result;
    }

    /**
     * True if the player could play a land, use an ability or cast a spell now, also with mana they have not
     * made yet. Making mana does not count as doing something.
     */
    public boolean canAct(GameState state, PlayerId actor) {
        // One pool that can pay for each cost is enough, because nothing else depends on which mana it is.
        Set<ManaPool> pools = possiblePools(state, actor), useful = new LinkedHashSet<>();
        useful.add(pools.iterator().next());
        DerivedGameState derived = sequencer.project(state);
        PlayerState player = state.players().get(actor);
        Stream.concat(player.hand().stream().filter(card -> !definition(state, card).isLand())
                                .flatMap(card -> SpellEngine.spellCosts(state, derived, actor, card, null, 1, 0).stream()),
                        onBattlefield(state, actor).stream().flatMap(id -> ActivatedAbility.all(derived.characteristics(id).abilities()).stream()
                                .filter(ability -> SpellEngine.mayUse(derived, actor, id, ability))
                                .flatMap(ability -> SpellEngine.abilityCosts(state, derived, actor, id, ability, 0).stream()))).distinct()
                .forEach(cost -> pools.stream().filter(pool -> pool.suggestPayment(cost, 0).isPresent()).findFirst().ifPresent(useful::add));
        return useful.stream().anyMatch(pool -> {
            Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
            players.put(actor, players.get(actor).withManaPool(pool));
            GameState paid = state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
            return actions(paid, actor).stream().anyMatch(action -> action.kind() != ActionKind.ADD_MANA);
        });
    }

    /** What the mana pool can hold after using every mana source once, for each way to choose colors. */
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

    private List<LegalAction> casts(GameState state, DerivedGameState derived, PlayerState player, UUID card) {
        CardDefinition definition = definition(state, card);
        if (definition.isLand() || !SpellEngine.isSupported(definition)) return List.of();
        List<String> modes = SpellEngine.isInstantOrSorcery(definition) ? SpellAbility.keys(definition.abilities()) : List.of();
        List<LegalAction> result = new ArrayList<>();
        for (String mode : modes.size() < 2 ? java.util.Collections.<String>singletonList(null) : modes) cast(state, derived, player, card, mode).ifPresent(result::add);
        return result;
    }

    private Optional<LegalAction> cast(GameState state, DerivedGameState derived, PlayerState player, UUID card, String mode) {
        CardDefinition definition = definition(state, card);
        SpellAbility step = SpellEngine.targetStep(definition, mode);
        String text = mode == null ? null : SpellAbility.text(definition.oracleText(), mode, definition.abilities());
        return action(spells, state, derived, step, SpellEngine.isAura(definition), definition.manaCost().xSymbols() > 0,
                x -> StackObject.spell(player.id(), card, mode, List.of(), x),
                (targets, x) -> {
                    ManaPool payment = SpellEngine.suggest(SpellEngine.available(state, player.id(), card, derived),
                            SpellEngine.spellCosts(state, derived, player.id(), card, mode, targets.size(), x)).orElseThrow(() -> new GameRuleViolation("Not enough mana"));
                    spells.cast(state, derived, player.id(), new SpellEngine.CastRequest(card, targets.isEmpty() ? null : targets.getFirst(), x, payment,
                            targets.isEmpty() ? List.of() : targets.subList(1, targets.size()), mode));
                }, player.manaPool().total())
                .map(found -> new LegalAction(ActionKind.CAST, card, found.targets(), found.maximumX(), null, false, found.maximum(), mode, text, found.minimum()));
    }

    private Optional<LegalAction> ability(GameState state, DerivedGameState derived, PlayerState player, UUID permanent, ActivatedAbility ability) {
        CardInstance card = state.cardInstances().get(permanent);
        boolean counters = ability.counters() != null && ability.counters().startsWith("X ");
        return action(spells, state, derived, ability.effect().targeted() ? ability.effect() : null, false, counters || ability.manaCost().xSymbols() > 0 && !ability.fixedX(),
                x -> StackObject.ability(StackObjectKind.ACTIVATED_ABILITY, player.id(), card, ability.key(), List.of()).withChosenX(x),
                (targets, x) -> spells.activateAbility(state, derived, player.id(), permanent, ability.key(), targets, x, TRIAL),
                counters ? card.counters(ability.counters().substring(2)) : player.manaPool().total())
                .map(found -> new LegalAction(ActionKind.USE_ABILITY, permanent, found.targets(), found.maximumX(), null, ability.sacrifice(),
                        found.maximum(), ability.key(), ability.text(definition(state, permanent).oracleText(), derived.characteristics(permanent).abilities()), found.minimum()));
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
        boolean perX = !aura && step.targetCount().equals("X"), decided = !aura && step.targetFilter().contains("mv=X");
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
        int x = 0;
        while (x < highest) {
            int next = x + 1;
            if (!isLegal(() -> trial.accept(next))) break;
            x = next;
        }
        return x;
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
