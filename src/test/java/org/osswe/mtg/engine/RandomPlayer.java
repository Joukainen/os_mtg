package org.osswe.mtg.engine;

import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/** Makes random legal decisions for both players, using only the engine's public commands. */
final class RandomPlayer {
    private static final int ATTEMPTS = 6;

    private final RulesSequencer sequencer;
    private final Random random;

    RandomPlayer(RulesSequencer sequencer, Random random) {
        this.sequencer = sequencer;
        this.random = random;
    }

    /** Everything a spell could try to target; null means no target. */
    static List<UUID> possibleTargets(GameState state) {
        List<UUID> targets = new ArrayList<>();
        targets.add(null);
        state.stack().forEach(object -> targets.add(object.objectId()));
        state.players().values().forEach(player -> {
            targets.add(player.id().value());
            targets.addAll(player.battlefield());
            targets.addAll(player.graveyard());
        });
        return targets;
    }

    EngineResult act(GameState state) {
        var choice = sequencer.pendingChoice(state);
        if (choice.isPresent()) return choose(state, choice.get());
        PlayerId actor = state.priority().playerWithPriority().orElseThrow();
        PlayerState player = state.players().get(actor);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            Optional<EngineResult> action = random.nextInt(8) == 0
                    ? useRandomPermanent(state, player) : playRandomCard(state, player);
            if (action.isPresent()) return action.get();
        }
        return sequencer.pass(state, actor);
    }

    private Optional<EngineResult> useRandomPermanent(GameState state, PlayerState player) {
        if (player.battlefield().isEmpty()) return Optional.empty();
        UUID source = pick(player.battlefield());
        List<ManaAbility> mana = sequencer.manaAbilities(state, source);
        if (!mana.isEmpty() && random.nextBoolean()) return attempt(() -> sequencer.activateManaAbility(state, player.id(), source, pick(mana)));
        List<ActivatedAbility> abilities = ActivatedAbility.all(sequencer.project(state).characteristics(source).abilities());
        String ability = abilities.isEmpty() ? null : pick(abilities).key();
        return withSomeTarget(state, target -> sequencer.activateAbility(state, player.id(), source, ability, target));
    }

    private Optional<EngineResult> playRandomCard(GameState state, PlayerState player) {
        if (player.hand().isEmpty()) return Optional.empty();
        UUID card = pick(player.hand());
        var definition = state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId());
        if (definition.isLand()) return attempt(() -> sequencer.playLand(state, player.id(), card));
        boolean mainPhase = state.step() == GameStep.PRECOMBAT_MAIN || state.step() == GameStep.POSTCOMBAT_MAIN;
        if (!definition.typeLine().startsWith("Instant") && !(mainPhase && player.id().equals(state.activePlayerId()))) {
            return Optional.empty();
        }
        int x = definition.manaCost().xSymbols() > 0 ? random.nextInt(3) : 0;
        List<String> modes = SpellAbility.keys(definition.abilities());
        String mode = modes.size() < 2 ? null : pick(modes);
        var payment = sequencer.suggestPayment(state, player.id(), card, mode, 1, x);
        // Without enough mana, tap one more source and decide again.
        if (payment.isEmpty()) return player.battlefield().isEmpty() ? Optional.empty() : tapForMana(state, player);
        return withSomeTarget(state, target -> sequencer.castSpell(state, player.id(),
                new CastRequest(card, target, x, payment.get(), List.of(), mode)));
    }

    private Optional<EngineResult> tapForMana(GameState state, PlayerState player) {
        UUID source = pick(player.battlefield());
        List<ManaAbility> mana = sequencer.manaAbilities(state, source);
        return mana.isEmpty() ? Optional.empty()
                : attempt(() -> sequencer.activateManaAbility(state, player.id(), source, pick(mana)));
    }

    /** Tries every target in random order until the engine accepts one. */
    private Optional<EngineResult> withSomeTarget(GameState state, Function<UUID, EngineResult> action) {
        List<UUID> targets = possibleTargets(state);
        Collections.shuffle(targets, random);
        return targets.stream().map(target -> attempt(() -> action.apply(target))).flatMap(Optional::stream).findFirst();
    }

    private static Optional<EngineResult> attempt(Supplier<EngineResult> action) {
        try {
            return Optional.of(action.get());
        } catch (GameRuleViolation illegal) {
            return Optional.empty();
        }
    }

    private EngineResult choose(GameState state, RulesSequencer.PendingChoice choice) {
        List<UUID> options = new ArrayList<>(choice.options());
        Collections.shuffle(options, random);
        return switch (choice.kind()) {
            case DECLARE_BLOCKERS -> block(state, choice.playerId(), options);
            case ASSIGN_COMBAT_DAMAGE -> sequencer.assignCombatDamage(state, choice.playerId(), divide(state, options));
            case DECLARE_ATTACKERS -> {
                try {
                    yield sequencer.choose(state, choice.playerId(), options.subList(0, random.nextInt(options.size() + 1)));
                } catch (GameRuleViolation mustAttack) {
                    List<UUID> required = new LegalChoices(sequencer).mustAttack(state);
                    yield sequencer.choose(state, choice.playerId(), required.subList(0, Math.min(required.size(), choice.maximum())));
                }
            }
            default -> sequencer.choose(state, choice.playerId(),
                    options.subList(0, random.nextInt(choice.minimum(), choice.maximum() + 1)));
        };
    }

    private EngineResult block(GameState state, PlayerId chooser, List<UUID> blockers) {
        Map<UUID, UUID> blocks = new HashMap<>();
        for (UUID blocker : blockers) {
            if (random.nextBoolean()) blocks.put(blocker, pick(state.combat().attackers()).instanceId());
        }
        try {
            return sequencer.declareBlockers(state, chooser, blocks);
        } catch (GameRuleViolation illegal) {
            Map<UUID, UUID> required = new HashMap<>();
            new CombatEngine().mustBlock(state, sequencer.project(state)).forEach((blocker, attackers) -> required.put(blocker, attackers.getFirst()));
            return sequencer.declareBlockers(state, chooser, required);
        }
    }

    /** Puts all damage on one blocker, which is always a legal division. */
    private Map<UUID, Map<UUID, Integer>> divide(GameState state, List<UUID> attackers) {
        DerivedGameState derived = sequencer.project(state);
        Map<UUID, Map<UUID, Integer>> divisions = new HashMap<>();
        for (UUID attacker : attackers) {
            var blockers = state.combat().blockersOf(state.cardInstances().get(attacker).objectReference());
            divisions.put(attacker, Map.of(pick(blockers).instanceId(), derived.characteristics(attacker).power()));
        }
        return divisions;
    }

    private <T> T pick(List<T> values) { return values.get(random.nextInt(values.size())); }
}
