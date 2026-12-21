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
     * @param ability  for {@code USE_ABILITY}, which of the permanent's abilities this is
     * @param text     for {@code USE_ABILITY}, the rules text of that ability
     */
    public record LegalAction(ActionKind kind, UUID cardId, List<UUID> targets, Integer maximumX, String mana, boolean sacrifice,
                              int maximumTargets, String ability, String text) {
        LegalAction(ActionKind kind, UUID cardId, List<UUID> targets, Integer maximumX, String mana, boolean sacrifice) {
            this(kind, cardId, targets, maximumX, mana, sacrifice, targets.isEmpty() ? 0 : 1, null, null);
        }

        public LegalAction { targets = List.copyOf(targets); }
    }

    /** Damage an attacker's controller must divide. {@code lethal} has the damage each blocker needs before the player can get any. */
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
            cast(state, derived, player, card).ifPresent(result::add);
        }
        for (UUID permanent : player.battlefield()) {
            for (ManaAbility ability : spells.manaAbilities(state, derived, permanent)) {
                if (isLegal(() -> spells.activateManaAbility(state, derived, actor, permanent, ability))) {
                    result.add(new LegalAction(ActionKind.ADD_MANA, permanent, List.of(), null, ability.mana(), ability.sacrifice()));
                }
            }
            if (definition(state, permanent).abilities().contains(ArtifactRulesEngine.RELIC_BARRIER_TAP_ARTIFACT)) {
                List<UUID> targets = targetsOnTable(state).stream()
                        .filter(target -> isLegal(() -> artifacts.activateRelicBarrier(state, derived, actor, permanent, target))).toList();
                if (!targets.isEmpty()) result.add(new LegalAction(ActionKind.USE_ABILITY, permanent, targets, null, null, false));
            }
            for (ActivatedAbility ability : ActivatedAbility.all(derived.characteristics(permanent).abilities())) {
                List<UUID> targets = !ability.effect().targeted() ? List.of() : targetsOnTable(state).stream()
                        .filter(target -> isLegal(() -> spells.activateAbility(state, derived, actor, permanent, ability.key(), target))).toList();
                if (!targets.isEmpty() || isLegal(() -> spells.activateAbility(state, derived, actor, permanent, ability.key(), null))) {
                    result.add(new LegalAction(ActionKind.USE_ABILITY, permanent, targets, null, null, ability.sacrifice(),
                            targets.isEmpty() ? 0 : 1, ability.key(), ability.text(definition(state, permanent).oracleText())));
                }
            }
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
        Stream.concat(player.hand().stream().map(card -> definition(state, card)).filter(card -> !card.isLand()).map(CardDefinition::manaCost),
                        player.battlefield().stream().flatMap(id -> ActivatedAbility.all(derived.characteristics(id).abilities()).stream())
                                .map(ActivatedAbility::manaCost)).distinct()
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
                    .map(ability -> ManaPool.of(ability.mana())).toList();
            if (added.isEmpty()) continue;
            Set<ManaPool> next = new HashSet<>();
            for (ManaPool pool : pools) added.forEach(mana -> next.add(pool.plus(mana)));
            pools = next;
        }
        return pools;
    }

    /** The attackers each creature may block, while blockers are being declared. */
    public Map<UUID, List<UUID>> blocks(GameState state) {
        DerivedGameState derived = sequencer.project(state);
        Map<UUID, List<UUID>> result = new HashMap<>();
        for (UUID blocker : combat.possibleBlockers(state, derived)) {
            result.put(blocker, state.combat().attackers().stream()
                    .filter(attacker -> CombatEngine.canBlock(state, derived, state.cardInstances().get(blocker), attacker))
                    .map(CardObjectReference::instanceId).toList());
        }
        return result;
    }

    /** The divisions to make while combat damage is being assigned. */
    public List<DamageDivision> divisions(GameState state) {
        DerivedGameState derived = sequencer.project(state);
        List<UUID> dividing = combat.attackersNeedingDivision(state, derived);
        return state.combat().attackers().stream().filter(attacker -> dividing.contains(attacker.instanceId())).map(attacker -> {
            Map<UUID, Integer> lethal = new HashMap<>();
            for (CardObjectReference blocker : state.combat().blockersOf(attacker)) {
                lethal.put(blocker.instanceId(), Math.max(0, CombatEngine.lethalDamage(state, derived, blocker)));
            }
            return new DamageDivision(attacker.instanceId(), CombatEngine.power(derived, attacker), lethal,
                    CombatEngine.tramples(state, derived, attacker) ? CombatEngine.defender(state).value() : null);
        }).toList();
    }

    private Optional<LegalAction> cast(GameState state, DerivedGameState derived, PlayerState player, UUID card) {
        CardDefinition definition = definition(state, card);
        Optional<ManaPool> payment = player.manaPool().suggestPayment(definition.manaCost(), 0);
        if (payment.isEmpty()) return Optional.empty();
        Integer maximumX = null;
        if (definition.manaCost().xSymbols() > 0) {
            maximumX = 0;
            while (player.manaPool().suggestPayment(definition.manaCost(), maximumX + 1).isPresent()) maximumX++;
        }
        LegalAction withoutTarget = new LegalAction(ActionKind.CAST, card, List.of(), maximumX, null, false);
        if (canCast(state, derived, player, card, null, payment.get())) return Optional.of(withoutTarget);
        List<UUID> targets = targetsOnTable(state).stream()
                .filter(target -> canCast(state, derived, player, card, target, payment.get())).toList();
        return targets.isEmpty() ? Optional.empty()
                : Optional.of(new LegalAction(ActionKind.CAST, card, targets, maximumX, null, false,
                        !SpellEngine.dividesDamage(definition) ? 1
                                : Math.min(targets.size(), 1 + player.manaPool().total() - definition.manaCost().manaValue()), null, null));
    }

    private boolean canCast(GameState state, DerivedGameState derived, PlayerState player, UUID card, UUID target, ManaPool payment) {
        return isLegal(() -> spells.cast(state, derived, player.id(), new SpellEngine.CastRequest(card, target, 0, payment)));
    }

    /** Everything that can be a target at all: stack objects, players, permanents and cards in graveyards. */
    private static List<UUID> targetsOnTable(GameState state) {
        List<UUID> targets = new ArrayList<>();
        state.stack().forEach(object -> targets.add(object.objectId()));
        state.players().values().forEach(player -> {
            targets.add(player.id().value());
            targets.addAll(player.battlefield());
            targets.addAll(player.graveyard());
        });
        return targets;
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
