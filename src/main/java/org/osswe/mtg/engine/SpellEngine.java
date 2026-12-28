package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.Fact;
import org.osswe.mtg.game.Scheduled.PauseReason;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Casting spells and activating abilities: timing, targets and costs. {@link PausedEffects} resolves them.
 *
 * <p>A card whose rules text is not covered by ability keys cannot be cast, so a missing implementation is visible instead
 * of silently playing as a blank card. Ability keys of a spell, besides {@link SpellAbility}: {@code cast_only=<conditions>}
 * as in {@link ActivatedAbility}, {@code cast_only_without_namesake}, {@code cast_cost:<cost>} for an additional cost, and {@code x_only:<color>} for mana that X
 * must be paid with. {@link Casting} has the other ways to cast a card. On permanents: {@code spell_cost:<change>:<filter>}, where the change is a number or mana symbols, {@code ability_cost:<change>:<filter>} and
 * {@code mana_as:<color>><color>} to spend mana of the first color as though it were the second.
 */
public final class SpellEngine {
    /**
     * @param targetId    a permanent, player or stack object; null for a spell without a target
     * @param payment     the exact mana to spend; see {@link RulesSequencer#suggestPayment}
     * @param moreTargets targets after the first, for a spell that can have several
     * @param mode        which of its effects a "choose one" spell has, as an ability key, or another way to cast it, as {@link Casting#mode} says;
     *                    null for other spells
     */
    public record CastRequest(UUID cardId, UUID targetId, int chosenX, ManaPool payment, List<UUID> moreTargets, String mode) {
        public CastRequest(UUID cardId, UUID targetId, int chosenX, ManaPool payment, List<UUID> moreTargets) {
            this(cardId, targetId, chosenX, payment, moreTargets, null);
        }

        public CastRequest(UUID cardId, UUID targetId, int chosenX, ManaPool payment) {
            this(cardId, targetId, chosenX, payment, List.of());
        }

        public CastRequest {
            Objects.requireNonNull(cardId, "cardId is required");
            Objects.requireNonNull(payment, "payment is required");
            moreTargets = List.copyOf(moreTargets);
        }

        private List<UUID> targets() { return SpellEngine.targets(targetId, moreTargets); }
    }

    static List<UUID> targets(UUID first, List<UUID> more) {
        List<UUID> all = new ArrayList<>(more);
        if (first != null) all.addFirst(first);
        return all;
    }

    /** "You may have this enter as a copy of any" permanent of the type that follows. */
    static final String ENTERS_AS_COPY = "enters_as_copy_of_";
    /** "... except it's an enchantment in addition." */
    static final String ENTERS_AS_COPY_OF_ARTIFACT = "enters_as_copy_of_artifact";
    static final String CAST_COST = "cast_cost:";
    private static final String CAST_ONLY = "cast_only=", X_ONLY = "x_only:";
    /** {@code costs_less:<number>:<condition>} on a spell, and {@code flash} for casting it as if it were an instant (CR 702.8). */
    static final String COSTS_LESS = "costs_less:", FLASH = "flash";

    /** Whether the engine implements everything this card does as a spell and as a permanent. */
    public static boolean isSupported(CardDefinition card) {
        if (card.isLand() || card.abilities().contains(Deck.ONLY_FOR_ANTE)) return false;
        if (isInstantOrSorcery(card)) return !SpellAbility.keys(card.abilities()).isEmpty() || Casting.isSplit(card);
        String enchant = card.oracleText().lines().filter(line -> line.startsWith("Enchant ")).findFirst().orElse("");
        String remaining = card.oracleText().replaceAll("\\([^)]*\\)", "").replace(enchant, "");
        return remaining.isBlank() || card.abilities().stream().anyMatch(key -> !key.startsWith("originally_"));
    }

    // Costs

    /** A mana cost without X, after everything that changes it. The first way is the printed one; others come from effects. */
    private static List<ManaCost> ways(GameState state, DerivedGameState derived, PlayerId actor, ManaCost cost, int x, int change, boolean spell, String xColor) {
        int generic = Math.max(0, cost.generic() + (xColor.isEmpty() ? cost.xSymbols() * x : 0) + change);
        int[] c = {cost.white(), cost.blue(), cost.black(), cost.red(), cost.green()};
        if (!xColor.isEmpty()) c["WUBRG".indexOf(xColor)] += cost.xSymbols() * x;
        List<ManaCost> ways = new ArrayList<>();
        ways.add(new ManaCost(generic, c[0], c[1], c[2], c[3], c[4], cost.colorless(), 0));
        for (UUID id : state.players().get(actor).battlefield()) {
            for (String key : derived.characteristics(id).abilities()) {
                if (!key.startsWith("mana_as:")) continue;
                String[] colors = key.substring("mana_as:".length()).split(">");
                int spent = TextChange.COLORS.indexOf(colors[0]), asked = TextChange.COLORS.indexOf(colors[1]);
                for (int count = 1; spent != asked && count <= c[asked]; count++) {
                    int[] other = c.clone();
                    other[spent] += count;
                    other[asked] -= count;
                    ways.add(new ManaCost(generic, other[0], other[1], other[2], other[3], other[4], cost.colorless(), 0));
                }
            }
        }
        if (spell && state.scheduled().facts("any_type_mana").stream().anyMatch(fact -> fact.player().equals(actor))) {
            ways.add(new ManaCost(ways.getFirst().manaValue(), 0, 0, 0, 0, 0, 0, 0));
        }
        return ways;
    }

    /** How much more, or less if negative, something costs because of permanents with these keys. */
    private static int change(GameState state, DerivedGameState derived, String prefix, UUID card) {
        int change = 0;
        for (PlayerState player : state.players().values()) {
            for (UUID id : player.battlefield()) {
                for (String key : derived.characteristics(id).abilities()) {
                    if (!key.startsWith(prefix) || key.startsWith("{", prefix.length())) continue;
                    String[] parts = key.substring(prefix.length()).split(":", 2);
                    if (Targets.matches(parts[1], player.id(), id, state, card, derived.characteristics(card))) change += Integer.parseInt(parts[0]);
                }
            }
        }
        return change;
    }

    /** The colored mana that a spell costs more because of permanents such as Derelor. */
    private static ManaCost withColors(ManaCost cost, GameState state, DerivedGameState derived, UUID card) {
        ManaCost all = cost;
        for (PlayerState player : state.players().values()) {
            for (UUID id : player.battlefield()) {
                for (String key : derived.characteristics(id).abilities()) {
                    if (!key.startsWith("spell_cost:{")) continue;
                    String[] parts = key.split(":", 3);
                    if (!Targets.matches(parts[2], player.id(), id, state, card, derived.characteristics(card))) continue;
                    ManaCost more = ManaCost.parse(parts[1]);
                    all = new ManaCost(all.generic() + more.generic(), all.white() + more.white(), all.blue() + more.blue(), all.black() + more.black(),
                            all.red() + more.red(), all.green() + more.green(), all.colorless() + more.colorless(), all.xSymbols());
                }
            }
        }
        return all;
    }

    static List<ManaCost> spellCosts(GameState state, DerivedGameState derived, PlayerId actor, UUID cardId, String mode, int targets, int x) {
        CardDefinition card = definition(state, cardId);
        // Each target after the first costs {1} more for divided damage such as Fireball.
        SpellAbility step = targetStep(card, mode);
        int more = step != null && step.dividesDamage() && targets > 1 ? targets - 1 : 0;
        String xColor = argument(card, X_ONLY);
        // "If ..., this spell costs {6} less to cast."
        String[] less = argument(card, COSTS_LESS).split(":", 2);
        if (less.length == 2 && Amounts.holds(less[1], state, derived, StackObject.spell(actor, cardId, null, List.of(), x), null, actor)) more -= Integer.parseInt(less[0]);
        return ways(state, derived, actor, withColors(Casting.orPrinted(card, mode).manaCost(card), state, derived, cardId), x, more + change(state, derived, "spell_cost:", cardId), true, xColor);
    }

    static List<ManaCost> abilityCosts(GameState state, DerivedGameState derived, PlayerId actor, UUID permanent, ActivatedAbility ability, int x) {
        ManaCost cost = ability.costsLikeHost() ? hostCost(state, derived, permanent) : ability.manaCost();
        // What has no mana cost cannot be paid for (CR 118.6).
        if (cost == null) return List.of();
        int change = change(state, derived, "ability_cost:", permanent), value = cost.manaValueOnStack(x);
        // "This effect can't reduce the mana in that cost to less than one mana."
        if (change < 0) change = value <= 1 ? 0 : Math.max(change, 1 - value);
        return ways(state, derived, actor, cost, x, change, false, "");
    }

    /** The mana cost of the permanent that this one is attached to, where X is 0; null if it has none, as a land or a token. */
    private static ManaCost hostCost(GameState state, DerivedGameState derived, UUID aura) {
        CardObjectReference host = state.cardInstances().get(aura).attachedTo();
        if (host == null || state.cardInstances().get(host.instanceId()).token() || derived.characteristics(host.instanceId()).isLand()) return null;
        ManaCost cost = derived.characteristics(host.instanceId()).manaCost();
        return new ManaCost(cost.generic(), cost.white(), cost.blue(), cost.black(), cost.red(), cost.green(), cost.colorless(), 0);
    }

    /** The mana in the pool that may be spent on this card; some mana can only be spent on certain spells. */
    static ManaPool available(GameState state, PlayerId actor, UUID cardId, DerivedGameState derived) {
        ManaPool pool = state.players().get(actor).manaPool();
        for (Fact fact : restricted(state, actor)) {
            String[] parts = fact.key().split(":", 3);
            ManaPool mana = ManaPool.of(parts[1]);
            if ((cardId == null || !Targets.matches(parts[2], actor, cardId, state, cardId, derived.characteristics(cardId))) && pool.contains(mana)) pool = pool.minus(mana);
        }
        return pool;
    }

    /** The mana that can be spent on anything. */
    static ManaPool unrestricted(GameState state, PlayerId actor) {
        ManaPool pool = state.players().get(actor).manaPool();
        for (Fact fact : restricted(state, actor)) {
            ManaPool mana = ManaPool.of(fact.key().split(":", 3)[1]);
            if (pool.contains(mana)) pool = pool.minus(mana);
        }
        return pool;
    }

    static List<Fact> restricted(GameState state, PlayerId actor) {
        return state.scheduled().facts().stream().filter(fact -> fact.key().startsWith("restricted:") && fact.player().equals(actor)).toList();
    }

    static Optional<ManaPool> suggest(ManaPool pool, List<ManaCost> ways) {
        return ways.stream().map(cost -> pool.suggestPayment(cost, 0)).flatMap(Optional::stream).findFirst();
    }

    /** Takes the mana out of the pool. Mana that can only be spent on certain spells is spent on them first. */
    private static GameState pay(GameState state, DerivedGameState derived, PlayerId actor, ManaPool payment, UUID cardId) {
        PlayerState player = state.players().get(actor);
        GameState next = Zones.withPlayer(state, player.withManaPool(player.manaPool().minus(payment)));
        if (cardId == null || restricted(state, actor).isEmpty()) return next;
        return next.withScheduled(next.scheduled().with(edit -> {
            StringBuilder paid = new StringBuilder("W".repeat(payment.white()) + "U".repeat(payment.blue()) + "B".repeat(payment.black())
                    + "R".repeat(payment.red()) + "G".repeat(payment.green()) + "C".repeat(payment.colorless()));
            for (Fact fact : restricted(state, actor)) {
                String[] parts = fact.key().split(":", 3);
                if (!Targets.matches(parts[2], actor, cardId, state, cardId, derived.characteristics(cardId))) continue;
                StringBuilder left = new StringBuilder();
                for (String letter : parts[1].split("")) {
                    int at = paid.indexOf(letter);
                    if (at < 0) left.append(letter);
                    else paid.deleteCharAt(at);
                }
                edit.facts.remove(fact);
                if (!left.isEmpty()) edit.facts.add(new Fact("restricted:" + left + ":" + parts[2], actor, null, null, 1));
            }
        }));
    }

    /** Abeyance: "can't cast instant or sorcery spells, and can't activate abilities that aren't mana abilities." */
    private static boolean isSilenced(GameState state, PlayerId player) { return state.scheduled().facts("silenced").stream().anyMatch(fact -> fact.player().equals(player)); }

    // Targets

    /** The step of the spell that has a target; null if it has none, or for an Aura. */
    static SpellAbility targetStep(CardDefinition card, String mode) {
        if (!isInstantOrSorcery(card)) return null;
        List<String> keys = SpellAbility.keys(card.abilities());
        String effect = Casting.orPrinted(card, mode).effect();
        // A split card has no effect until one half is chosen.
        if (effect == null && keys.isEmpty()) return null;
        SpellAbility step = SpellAbility.target(SpellAbility.steps((effect != null ? effect : keys.getFirst()).substring(SpellAbility.PREFIX.length())));
        return step.targeted() ? step : null;
    }

    /** The value X must have because of the targets, or null if the player decides. */
    static Integer impliedX(GameState state, DerivedGameState derived, SpellAbility step, List<UUID> targets) {
        if (step == null) return null;
        if (step.targetCount().equals("X") || UniqueEffects.dividesLife(step)) return targets.size();
        if (!step.targetFilter().contains("mv=X") || targets.isEmpty()) return null;
        UUID id = targets.getFirst();
        StackObject spell = state.stack().stream().filter(object -> object.objectId().equals(id)).findFirst().orElse(null);
        int times = step.targetFilter().contains("half_mv=X") ? 2 : 1;
        if (spell != null) return times * definition(state, Amounts.source(spell)).manaCost().manaValueOnStack(spell.chosenX());
        return state.cardInstances().containsKey(id) ? derived.characteristics(id).manaCost().manaValue() : null;
    }

    private List<TargetReference> chooseTargets(GameState state, DerivedGameState derived, StackObject object, SpellAbility step, List<UUID> chosen) {
        boolean aura = step == null && isAuraSpell(state, object);
        if (step == null && !aura) {
            if (!chosen.isEmpty()) throw new GameRuleViolation("This has no target");
            return List.of();
        }
        String count = aura ? "1" : step.targetCount();
        boolean any = !aura && step.dividesDamage() || count.equals("+") || !aura && step.upTo();
        int needed = count.equals("X") ? object.chosenX() : !aura && step.upTo() ? 0 : any ? 1 : Integer.parseInt(count);
        if (chosen.size() < needed) throw new GameRuleViolation(needed == 1 ? "This requires a target" : "This requires " + needed + " targets");
        if (chosen.size() > needed && !any) throw new GameRuleViolation(needed == 1 ? "This has only one target" : "This has only " + needed + " targets");
        if (!aura && step.upTo() && chosen.size() > step.most()) throw new GameRuleViolation("There can be at most " + step.most() + " targets");
        if (!aura && step.operation() == SpellAbility.Operation.UNIQUE) UniqueEffects.requireTogether(step.amount(), state, derived, object.controllerId(), chosen);
        if (!aura && step.operation() == SpellAbility.Operation.PUT_ON_TOP && chosen.stream().map(state.cardInstances()::get).filter(Objects::nonNull)
                .map(CardInstance::ownerId).distinct().count() > 1) throw new GameRuleViolation("The cards must be in the same graveyard");
        // Naming a target more than once is how the damage of Pyrotechnics is divided.
        if (!aura && UniqueEffects.divided(step.amount()) > 0) return UniqueEffects.divide(chosen, UniqueEffects.divided(step.amount())).stream().map(id -> findTarget(state, derived, object, id)
                .orElseThrow(() -> new GameRuleViolation("Illegal target"))).toList();
        if (new HashSet<>(chosen).size() != chosen.size() && (aura || !UniqueEffects.dividesLife(step))) throw new GameRuleViolation("The targets must be different");
        return chosen.stream().map(id -> findTarget(state, derived, object, id).orElseThrow(() -> new GameRuleViolation("Illegal target"))).toList();
    }

    private static boolean isAuraSpell(GameState state, StackObject object) {
        return object.kind() == StackObjectKind.SPELL && isAura(definition(state, object.cardInstanceId()));
    }

    /** Whether the object can have this target now. Used both when it is chosen and when the object resolves. */
    Optional<TargetReference> findTarget(GameState state, DerivedGameState derived, StackObject object, UUID id) {
        UUID source = Amounts.source(object);
        if (isAuraSpell(state, object)) {
            return Targets.findEnchantable(definition(state, source).oracleText(), object.controllerId(), source, state, derived, id);
        }
        SpellAbility step = SpellAbility.target(Effects.steps(state, object));
        // Wall of Shadows cannot be the target of what can only target Walls.
        if (state.cardInstances().containsKey(id) && derived.characteristics(id).abilities().contains("no_wall_targets")
                && Arrays.stream(step.filter().split("\\|")).allMatch(option -> Arrays.asList(option.split(" ")).contains("wall"))) return Optional.empty();
        return !step.targeted() ? Optional.empty()
                : Targets.find(Effects.fill(step.filter(), state, derived, object), object.controllerId(), source, state, derived, id);
    }

    /** Everything a triggered ability can target. */
    List<UUID> triggerTargets(GameState state, DerivedGameState derived, StackObject trigger) {
        return targetsOnTable(state).stream().filter(id -> findTarget(state, derived, trigger, id).isPresent()).toList();
    }

    /** Everything that can be a target at all: stack objects, players, permanents and cards in graveyards. */
    static List<UUID> targetsOnTable(GameState state) {
        List<UUID> targets = new ArrayList<>();
        state.stack().forEach(object -> targets.add(object.objectId()));
        state.players().values().forEach(player -> {
            targets.add(player.id().value());
            targets.addAll(player.battlefield());
            targets.addAll(player.graveyard());
        });
        return targets;
    }

    // Casting

    EngineResult cast(GameState state, DerivedGameState derived, PlayerId actor, CastRequest request) {
        requirePriority(state, actor);
        return castNow(state, derived, actor, request, false);
    }

    /** The game as it is while the player casts this half of a split card (CR 709.3b); the same for all other cards. */
    static GameState asCast(GameState state, UUID cardId, String mode) {
        if (mode == null || !state.cardInstances().containsKey(cardId)) return state;
        CardDefinition card = definition(state, cardId), shown = Casting.of(card, mode).map(casting -> casting.shown(card)).orElse(card);
        return shown == card ? state : state.withCardAs(cardId, shown);
    }

    /** @param commanded whether an effect that is resolving makes the player cast it, so that the type of the spell decides nothing (CR 608.2g) */
    EngineResult castNow(GameState given, DerivedGameState before, PlayerId actor, CastRequest request, boolean commanded) {
        GameState state = asCast(given, request.cardId(), request.mode());
        DerivedGameState derived = state == given ? before : new RulesSequencer().project(state);
        PlayerState player = state.players().get(actor);
        // Only madness casts from exile, and only while it resolves.
        Zone zone = player.hand().contains(request.cardId()) ? Zone.HAND : player.graveyard().contains(request.cardId()) ? Zone.GRAVEYARD
                : commanded && player.exile().contains(request.cardId()) ? Zone.EXILE : null;
        if (zone == null) throw new GameRuleViolation("The card must be in the player's hand");
        CardDefinition card = definition(state, request.cardId());
        Casting casting = Casting.orPrinted(card, request.mode());
        if (zone != casting.from()) throw new GameRuleViolation("The card must be in the player's " + casting.from().name().toLowerCase(Locale.ROOT));
        if (card.isLand()) throw new GameRuleViolation("A land cannot be cast");
        if (!isSupported(card)) throw new GameRuleViolation("This card is not supported yet: " + card.name());
        if (TriggeredAbilities.isForbidden(state, card)) throw new GameRuleViolation("City in a Bottle keeps this spell from being cast");
        // CR 117.1a
        boolean sorceryTiming = actor.equals(state.activePlayerId()) && state.stack().isEmpty()
                && (state.step() == GameStep.PRECOMBAT_MAIN || state.step() == GameStep.POSTCOMBAT_MAIN);
        if (!hasType(card, "Instant") && !card.abilities().contains(FLASH) && !sorceryTiming && !commanded) {
            throw new GameRuleViolation("This spell can only be cast in your main phase while the stack is empty");
        }
        if (state.cardInstances().get(request.cardId()).counters("note:locked") > 0) throw new GameRuleViolation("This card cannot be played yet");
        // Tidal Influence: "Cast this spell only if no permanents named Tidal Influence are on the battlefield."
        if (card.abilities().contains("cast_only_without_namesake") && state.players().values().stream().flatMap(each -> each.battlefield().stream())
                .anyMatch(id -> derived.characteristics(id).name().equals(card.name()))) throw new GameRuleViolation("There is already a " + card.name() + " on the battlefield");
        if (!commanded && isInstantOrSorcery(card) && isSilenced(state, actor)) throw new GameRuleViolation("You cannot cast instants or sorceries this turn");
        String only = argument(card, CAST_ONLY);
        if (!only.isEmpty()) {
            for (String condition : only.split(",")) {
                String unmet = ActivatedAbility.unmet(condition, state, actor);
                if (unmet != null) throw new GameRuleViolation(unmet);
            }
        }
        int x = request.chosenX();
        boolean paysLife = UniqueEffects.dividesLife(targetStep(card, request.mode()));
        if (x < 0 || (paysLife ? x != request.targets().size() : x > 0 && casting.manaCost(card).xSymbols() == 0)) throw new GameRuleViolation("Invalid value for X");
        if (paysLife && !canPayLife(player, x)) throw new GameRuleViolation("There is not enough life to pay");
        if (Casting.of(card, request.mode()).isEmpty()) throw new GameRuleViolation("Choose one of the spell's effects");

        StackObject unaimed = casting.remembered(StackObject.spell(actor, request.cardId(), casting.effect(), List.of(), x));
        // It is on the stack while its targets are chosen, and no longer in the graveyard (CR 601.2a).
        if (request.targets().contains(request.cardId())) throw new GameRuleViolation("Illegal target");
        List<TargetReference> targets = chooseTargets(state, derived, unaimed, targetStep(card, request.mode()), request.targets());
        ManaPool payment = request.payment();
        // Comparing X with the payment first keeps an absurd X from overflowing the cost calculation.
        if (!available(state, actor, request.cardId(), derived).contains(payment) || !paysLife && x > payment.total()
                || spellCosts(state, derived, actor, request.cardId(), request.mode(), targets.size(), x).stream().noneMatch(cost -> payment.paysExactly(cost, 0))) {
            throw new GameRuleViolation("The payment does not match the cost or the available mana");
        }
        ActivatedAbility cost = casting.extraCost(card);
        if (cost != null) requireCostOptions(state, derived, unaimed, cost);
        if (cost != null && !canPayLife(player, cost.life())) throw new GameRuleViolation("There is not enough life to pay");

        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(unaimed.withTargets(targets));
        GameState onStack = Zones.move(pay(state, derived, actor, payment, request.cardId()), request.cardId(), Zone.STACK, actor, stack);
        // The other half is not a part of the spell either.
        onStack = asCast(onStack, request.cardId(), request.mode());
        if (paysLife) onStack = Zones.withPlayer(onStack, onStack.players().get(actor).withLifeTotal(player.lifeTotal() - x));
        // Necromancy asks whether a sorcery could have been cast.
        if (card.abilities().contains(FLASH) && !sorceryTiming && !commanded) {
            CardObjectReference late = onStack.cardInstances().get(request.cardId()).objectReference();
            onStack = onStack.withScheduled(onStack.scheduled().with(edit -> edit.facts.add(new Fact("cast_late", actor, late, null, 1))));
        }
        if (cost != null && cost.life() > 0) onStack = Zones.withPlayer(onStack, onStack.players().get(actor).withLifeTotal(player.lifeTotal() - cost.life()));
        if (!onStack.scheduled().facts("any_type_mana").isEmpty()) {
            onStack = onStack.withScheduled(onStack.scheduled().with(edit -> edit.facts.remove(edit.facts.stream()
                    .filter(fact -> fact.key().equals("any_type_mana") && fact.player().equals(actor)).findFirst().orElse(null))));
        }
        List<EngineEvent> events = new ArrayList<>();
        events.add(EngineEvent.aimed(EventType.SPELL_CAST, actor.value(), request.cardId(), request.targetId()));
        return new EngineResult(payChoices(commanded ? onStack : keepPriority(onStack, actor), derived, 0, events), events);
    }

    static String argument(CardDefinition card, String prefix) {
        return card.abilities().stream().filter(key -> key.startsWith(prefix)).map(key -> key.substring(prefix.length())).findFirst().orElse("");
    }

    // Costs with a choice

    private ActivatedAbility costOf(GameState state, StackObject object) {
        return object.kind() == StackObjectKind.SPELL ? Casting.of(object).extraCost(definition(state, object.cardInstanceId())) : ActivatedAbility.parse(object.abilityKey());
    }

    /** The part of the cost that a paused game waits for. */
    ActivatedAbility.Choice costChoice(GameState state) {
        return costOf(state, state.stack().getLast()).choices().get(state.scheduled().paused().number());
    }

    List<UUID> costOptions(GameState state, DerivedGameState derived, StackObject object, ActivatedAbility.Choice choice) {
        PlayerState player = state.players().get(object.controllerId());
        List<UUID> from = switch (choice.how()) {
            case "discard", "hand" -> player.hand();
            case "grave" -> player.graveyard();
            case "graves" -> state.players().values().stream().map(PlayerState::graveyard).filter(cards -> cards.stream()
                    .filter(id -> Targets.matches(choice.filter(), player.id(), Amounts.source(object), state, id, derived.characteristics(id))).count() > 1).flatMap(List::stream).toList();
            // Before the first card is chosen, this only asks whether there can be a second one.
            case "same" -> object.memory().chosen().isEmpty() ? costOptions(state, derived, object, new ActivatedAbility.Choice("graves", 1, choice.filter())).stream().skip(1).toList()
                    : state.players().get(state.cardInstances().get(object.memory().chosen().getFirst()).ownerId()).graveyard();
            default -> player.battlefield();
        };
        if (choice.filter().equals("last_drawn")) {
            List<Fact> drawn = state.scheduled().facts("drawn").stream().filter(fact -> fact.player().equals(player.id())).toList();
            return drawn.isEmpty() || !state.cardInstances().get(drawn.getLast().card().instanceId()).matches(drawn.getLast().card())
                    || !player.hand().contains(drawn.getLast().card().instanceId()) ? List.of() : List.of(drawn.getLast().card().instanceId());
        }
        UUID source = Amounts.source(object);
        // A spell cannot pay for itself: it is on the stack by then, but this is also asked before it is moved there.
        boolean tapsItself = choice.how().equals("tap") && object.kind() != StackObjectKind.SPELL && ActivatedAbility.parse(object.abilityKey()).tap();
        return from.stream().filter(id -> object.kind() != StackObjectKind.SPELL && !tapsItself || !id.equals(source)).filter(id -> choice.filter().isEmpty()
                || Targets.matches(choice.filter(), player.id(), source, state, id, derived.characteristics(id))).toList();
    }

    private void requireCostOptions(GameState state, DerivedGameState derived, StackObject object, ActivatedAbility cost) {
        for (ActivatedAbility.Choice choice : cost.choices()) {
            if (costOptions(state, derived, object, choice).size() < choice.count()) throw new GameRuleViolation("The cost cannot be paid");
        }
    }

    /** Pays the parts of the cost of the top object that need a choice, and pauses when there really is one. */
    private GameState payChoices(GameState state, DerivedGameState derived, int from, List<EngineEvent> events) {
        ActivatedAbility cost = costOf(state, state.stack().getLast());
        GameState next = state;
        for (int i = from; cost != null && i < cost.choices().size(); i++) {
            StackObject object = next.stack().getLast();
            ActivatedAbility.Choice choice = cost.choices().get(i);
            List<UUID> options = costOptions(next, derived, object, choice);
            if (choice.count() < 0 ? !options.isEmpty() : options.size() > choice.count()) {
                return closed(next.withScheduled(next.scheduled().pause(PauseReason.COST, object.controllerId(), i)));
            }
            next = payWith(next, derived, choice, options, events);
        }
        return next;
    }

    GameState answerCost(GameState state, DerivedGameState derived, List<UUID> chosen, List<EngineEvent> events) {
        int index = state.scheduled().paused().number();
        ActivatedAbility.Choice choice = costChoice(state);
        return payChoices(payWith(PausedEffects.resume(state), derived, choice, chosen, events), derived, index + 1, events);
    }

    private static GameState payWith(GameState state, DerivedGameState derived, ActivatedAbility.Choice choice, List<UUID> chosen, List<EngineEvent> events) {
        StackObject object = state.stack().getLast();
        StackObject.Memory memory = object.memory();
        for (UUID id : chosen) {
            DerivedCharacteristics c = derived.characteristics(id);
            memory = memory.with("paid_mv", c.manaCost().manaValue()).with("paid_power", memory.numbers().getOrDefault("paid_power", 0) + (c.power() == null ? 0 : c.power()))
                    .with("paid_toughness", c.toughness() == null ? 0 : c.toughness()).with("paid_land", c.isLand() ? 1 : 0)
                    .with("paid_thrull", c.subtypes().contains("Thrull") ? 1 : 0);
        }
        GameState next = Effects.withTop(state, object.withMemory(memory.withChosen(chosen)));
        if (choice.how().equals("discard")) return Zones.discard(next, object.controllerId(), chosen, events);
        if (choice.how().equals("tap")) {
            for (UUID id : chosen) {
                CardObjectReference tapped = next.cardInstances().get(id).objectReference();
                next = Zones.withCard(next, next.cardInstances().get(id).withTapped(true));
                next = next.withScheduled(next.scheduled().with(edit -> edit.facts.add(new Fact("tapped_to_pay", object.controllerId(), tapped, Amounts.source(object), 1))));
            }
            return next;
        }
        if (choice.how().equals("return")) {
            for (UUID id : chosen) next = Zones.move(next, id, Zone.HAND, null, next.stack());
            return next;
        }
        for (UUID id : chosen) next = choice.how().equals("sac") ? Effects.sacrifice(next, derived, id) : Zones.move(next, id, Zone.EXILE, null, next.stack());
        return next;
    }

    // Activated abilities

    /**
     * Activates an ability of a permanent, or of a card in the hand, that uses the stack, or that makes mana after a choice. Its costs are paid now (CR 602.2).
     *
     * @param key the ability; may be null if the permanent has only one
     */
    EngineResult activateAbility(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId, String key, List<UUID> chosen, int wantedX,
                                 java.util.random.RandomGenerator random) {
        requirePriority(state, actor);
        CardInstance permanent = state.cardInstances().get(permanentId);
        List<ActivatedAbility> granted = granted(state, actor, permanentId), all = abilities(state, derived, actor, permanentId);
        if (permanent == null || permanent.zone() != Zone.BATTLEFIELD && all.isEmpty()) throw new GameRuleViolation("The permanent is not on the battlefield");
        List<ActivatedAbility> abilities = all.stream().filter(ability -> key == null || ability.key().equals(key)).toList();
        if (abilities.isEmpty()) throw new GameRuleViolation("The permanent does not have such an ability");
        if (abilities.size() > 1) throw new GameRuleViolation("Say which ability to use");
        ActivatedAbility ability = abilities.getFirst();
        if (granted.isEmpty() && !mayUse(state, derived, actor, permanentId, ability)) throw new GameRuleViolation("Only its controller may activate this ability");
        if (ability.tap()) requireReady(state, derived, permanent);
        if (!ability.makesMana() && isSilenced(state, actor)) throw new GameRuleViolation("You cannot activate abilities this turn");
        // Voodoo Doll: "X is the number of pin counters on this."
        int x = ability.fixedX() ? permanent.counters("pin") : wantedX;
        if (ability.has("x_not_zero") && x == 0) throw new GameRuleViolation("X cannot be 0");
        PlayerState player = state.players().get(actor);
        boolean choosesX = ability.manaCost().xSymbols() > 0 || ability.counters() != null && ability.counters().startsWith("X ")
                || ability.effect().targetCount().equals("X");
        if (x < 0 || x > 0 && !choosesX || x > 1000) throw new GameRuleViolation("Invalid value for X");
        ManaPool payment = suggest(available(state, actor, null, derived), abilityCosts(state, derived, actor, permanentId, ability, x))
                .orElseThrow(() -> new GameRuleViolation("There is not enough mana in the mana pool"));
        if (ability.key().contains("unique:mask_cards:")) payment = FaceDown.payment(state, actor, available(state, actor, null, derived), payment);
        String unmet = ability.unmetCondition(state, derived, actor, permanent);
        if (unmet != null) throw new GameRuleViolation(unmet);
        if (!canPayLife(player, ability.life())) throw new GameRuleViolation("There is not enough life to pay");
        if (player.library().size() < ability.mill()) throw new GameRuleViolation("There are not enough cards to mill");
        if (ability.discardRandom() && player.hand().isEmpty()) throw new GameRuleViolation("There is no card to discard");
        CardInstance source = ability.tap() ? permanent.withTapped(true) : permanent;
        if (ability.counters() != null) {
            String[] parts = ability.counters().split(" ", 2);
            int count = parts[0].equals("X") ? x : Integer.parseInt(parts[0]);
            if (permanent.counters(parts[1]) < count) throw new GameRuleViolation("There are not enough counters");
            source = source.withCounters(parts[1], permanent.counters(parts[1]) - count);
        }
        if (ability.gained() != null) source = source.withCounters(ability.gained(), source.counters(ability.gained()) + 1);
        StackObject unaimed = StackObject.ability(StackObjectKind.ACTIVATED_ABILITY, actor, source, ability.key(), List.of()).withChosenX(x);
        if (ability.manaCost().xSymbols() > 0) unaimed = unaimed.withMemory(FaceDown.spent(unaimed.memory(), payment));
        List<TargetReference> targets = chooseTargets(state, derived, unaimed, ability.effect().targeted() ? ability.effect() : null, chosen);
        requireCostOptions(state, derived, unaimed, ability);

        List<EngineEvent> events = new ArrayList<>();
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(unaimed.withTargets(targets));
        GameState next = pay(Zones.withCard(state, source), derived, actor, payment, null);
        if (ability.life() > 0) {
            PlayerState payer = next.players().get(actor);
            next = Zones.withPlayer(next, payer.withLifeTotal(payer.lifeTotal() - ability.life()));
        }
        next = Zones.withStack(next, stack);
        if (ability.discardRandom()) {
            next = Zones.discard(next, actor, List.of(player.hand().get(random.nextInt(player.hand().size()))), events);
        }
        if (ability.sacrifice()) next = Effects.sacrifice(next, derived, permanentId);
        if (ability.discardSelf()) next = Zones.discard(next, actor, List.of(permanentId), events);
        for (int i = 0; i < ability.mill(); i++) next = Zones.move(next, next.players().get(actor).library().getFirst(), Zone.GRAVEYARD, null, next.stack());
        if (ability.returnSelf()) next = Zones.move(next, permanentId, Zone.HAND, null, next.stack());
        if (ability.exileSelf()) next = Zones.move(next, permanentId, Zone.EXILE, null, next.stack());
        CardObjectReference used = permanent.objectReference();
        next = next.withScheduled(next.scheduled().with(edit -> edit.facts.add(new Fact("activated " + ability.key(), actor, used, null, 1))));
        events.add(EngineEvent.aimed(EventType.ABILITY_ACTIVATED, actor.value(), permanentId, chosen.isEmpty() ? null : chosen.getFirst()));
        return new EngineResult(payChoices(keepPriority(next, actor), derived, 0, events), events);
    }

    static boolean mayUse(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId, ActivatedAbility ability) {
        if (ability.has("host_controller_only")) {
            CardObjectReference host = state.cardInstances().get(permanentId).attachedTo();
            return host != null && derived.characteristics(host.instanceId()).controllerId().equals(actor);
        }
        boolean controls = derived.characteristics(permanentId).controllerId().equals(actor);
        return ability.onlyOpponents() ? !controls : controls || ability.anyPlayer() || ability.has("owner_only");
    }

    /** What the player could activate of this card where it is now, if everything else is right. */
    static List<ActivatedAbility> abilities(GameState state, DerivedGameState derived, PlayerId actor, UUID cardId) {
        CardInstance card = state.cardInstances().get(cardId);
        List<ActivatedAbility> granted = card == null ? List.of() : granted(state, actor, cardId);
        if (card == null || !granted.isEmpty()) return granted;
        return card.zone() == Zone.BATTLEFIELD ? ActivatedAbility.all(derived.characteristics(cardId).abilities())
                : state.players().get(actor).hand().contains(cardId) ? ActivatedAbility.inHand(definition(state, cardId).abilities())
                : state.players().get(actor).graveyard().contains(cardId) ? ActivatedAbility.inGraveyard(definition(state, cardId).abilities()) : List.of();
    }

    /** What a spell lets the player do for the rest of the turn, such as Channel. The card is the one that gave it. */
    static List<ActivatedAbility> granted(GameState state, PlayerId player, UUID card) {
        return state.scheduled().facts().stream().filter(fact -> fact.key().startsWith("granted ") && fact.player().equals(player) && fact.card().instanceId().equals(card))
                .map(fact -> ActivatedAbility.parse(fact.key().substring("granted ".length()))).distinct().toList();
    }

    // Mana

    List<ManaAbility> manaAbilities(GameState state, DerivedGameState derived, UUID permanentId) {
        CardInstance permanent = state.cardInstances().get(permanentId);
        if (permanent == null || permanent.zone() != Zone.BATTLEFIELD) return List.of();
        DerivedCharacteristics characteristics = derived.characteristics(permanentId);
        List<ManaAbility> abilities = new ArrayList<>(ManaAbility.of(characteristics));
        for (String key : characteristics.abilities()) {
            // "If ..., add this instead": the condition has no colon, but the filters in it can have spaces.
            if (!key.startsWith("mana_instead:")) continue;
            String[] parts = key.split(":", 3);
            StackObject source = StackObject.ability(StackObjectKind.ACTIVATED_ABILITY, characteristics.controllerId(), permanent, key, List.of());
            if (Amounts.holds(parts[1], state, derived, source, null, characteristics.controllerId())) return List.of(new ManaAbility(parts[2], false));
        }
        if (characteristics.abilities().contains(ManaAbility.LIKE_OPPONENTS_LANDS)) {
            // What a land could produce does not depend on whether it is tapped (CR 106.7).
            String colors = state.cardInstances().values().stream().filter(card -> card.zone() == Zone.BATTLEFIELD)
                    .map(card -> derived.characteristics(card.instanceId()))
                    .filter(land -> land.isLand() && !land.controllerId().equals(characteristics.controllerId()))
                    .flatMap(land -> ManaAbility.of(land).stream()).map(ManaAbility::mana).collect(Collectors.joining());
            for (String color : List.of("W", "U", "B", "R", "G")) {
                if (colors.contains(color)) abilities.add(new ManaAbility(color, false));
            }
        }
        for (String key : characteristics.abilities()) {
            if (!key.startsWith("mana_tap_counters:")) continue;
            String[] parts = key.split(":", 3);
            int count = permanent.counters(parts[2]);
            if (count > 0) abilities.add(new ManaAbility(parts[1].repeat(count), false));
        }
        return abilities;
    }

    EngineResult activateManaAbility(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId,
                                     ManaAbility ability) {
        requirePriority(state, actor);
        EngineResult made = makeMana(state, derived, actor, permanentId, ability);
        return new EngineResult(keepPriority(made.state(), actor), made.events());
    }

    /**
     * The mana that is really added. {@code mana_type:<from>><to>} on the permanent changes its type, Deep Water changes that of
     * lands, High Tide adds blue mana to Islands, and {@code mana_bonus:<filter>:<mana>} on any permanent adds more, where {@code same} is one of the same type.
     */
    ManaPool producedMana(GameState state, DerivedGameState derived, UUID permanentId, ManaAbility ability) {
        DerivedCharacteristics c = derived.characteristics(permanentId);
        String mana = ability.mana();
        for (String key : c.abilities()) {
            if (key.startsWith("mana_type:")) mana = mana.replace(key.charAt(10), key.charAt(12));
        }
        if (c.isLand() && state.scheduled().facts("lands_make_blue").stream().anyMatch(fact -> fact.player().equals(c.controllerId()))) mana = "U".repeat(mana.length());
        StringBuilder all = new StringBuilder(mana);
        for (Fact fact : state.scheduled().facts()) {
            if (fact.key().startsWith("extra_blue_") && c.isLand() && c.subtypes().stream().anyMatch(fact.key().substring("extra_blue_".length())::equalsIgnoreCase)) all.append("U");
        }
        for (PlayerState player : state.players().values()) {
            for (UUID id : player.battlefield()) {
                for (String key : derived.characteristics(id).abilities()) {
                    if (!key.startsWith("mana_bonus:")) continue;
                    String[] parts = key.split(":", 3);
                    if (Targets.matches(parts[1], player.id(), id, state, permanentId, c)) all.append(parts[2].equals("same") ? mana.substring(0, 1) : parts[2]);
                }
            }
        }
        return ManaPool.of(all.toString());
    }

    /** Uses a mana ability without checking priority, because it can also be used while paying (CR 605.3a). */
    EngineResult makeMana(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId, ManaAbility ability) {
        if (!manaAbilities(state, derived, permanentId).contains(ability)) {
            throw new GameRuleViolation("The permanent does not have this mana ability");
        }
        CardInstance permanent = state.cardInstances().get(permanentId);
        if (!derived.characteristics(permanentId).controllerId().equals(actor)) throw new GameRuleViolation("Only its controller may activate this ability");
        requireReady(state, derived, permanent);
        PlayerState player = state.players().get(actor);
        List<EngineEvent> events = new ArrayList<>();
        GameState next = Zones.withCard(state, permanent.withTapped(true));
        next = Zones.withPlayer(next, player.withManaPool(player.manaPool().plus(producedMana(state, derived, permanentId, ability))));
        if (!ability.restriction().isEmpty()) {
            next = next.withScheduled(next.scheduled().with(edit -> edit.facts.add(
                    new Fact("restricted:" + ability.mana() + ":" + ability.restriction(), actor, null, null, 1))));
        }
        if (ability.sacrifice()) next = Effects.sacrifice(next, derived, permanentId);
        events.add(EngineEvent.of(EventType.MANA_ADDED, actor.value(), permanentId));
        if (ability.damage() > 0) next = Damage.deal(next, derived, permanentId, actor, actor.value(), ability.damage(), false, events);
        return new EngineResult(next, events);
    }

    boolean canMakeMana(GameState state, DerivedGameState derived, PlayerId actor, UUID permanentId, ManaAbility ability) {
        try {
            makeMana(state, derived, actor, permanentId, ability);
            return true;
        } catch (GameRuleViolation cannotBeUsed) {
            return false;
        }
    }

    private static void requireReady(GameState state, DerivedGameState derived, CardInstance permanent) {
        DerivedCharacteristics characteristics = derived.characteristics(permanent.instanceId());
        if (permanent.tapped()) throw new GameRuleViolation("The permanent is already tapped");
        if (characteristics.isCreature() && !characteristics.abilities().contains(CombatEngine.HASTE)
                && !state.presentSinceControllersTurnBegan(permanent)) {
            throw new GameRuleViolation("This creature has not been under its controller's control since their turn began");
        }
    }

    // Small helpers

    static GameState leaveStack(GameState state, StackObject object, Zone wanted) {
        Zone destination = object.kind() == StackObjectKind.SPELL && Casting.of(object).isExiled() ? Zone.EXILE : wanted;
        List<StackObject> stack = state.stack().stream().filter(o -> !o.objectId().equals(object.objectId())).toList();
        // A copy ceases to exist like a token does, as soon as it is anywhere else than on the stack.
        if (object.kind() == StackObjectKind.SPELL_COPY && object.sourceCardInstanceId() != null && state.cardInstances().get(object.sourceCardInstanceId()).zone() == Zone.STACK
                && state.cardInstances().get(object.sourceCardInstanceId()).token()) {
            return Zones.move(state, object.sourceCardInstanceId(), Zone.EXILE, object.controllerId(), stack);
        }
        return object.cardInstanceId() == null ? Zones.withStack(state, stack)
                : Zones.move(state, object.cardInstanceId(), destination, object.controllerId(), stack);
    }

    static boolean isInstantOrSorcery(CardDefinition card) { return hasType(card, "Instant") || hasType(card, "Sorcery"); }

    /** Everybody can pay 0 life, also a player with Lich who is below zero (CR 119.4b). */
    static boolean canPayLife(PlayerState player, int life) { return life <= 0 || player.lifeTotal() >= life; }

    static boolean isAura(CardDefinition card) { return hasType(card, "Aura"); }

    static boolean hasType(CardDefinition card, String type) {
        return Arrays.asList(card.typeLine().split("\\s+")).contains(type);
    }

    private static CardDefinition definition(GameState state, UUID cardId) { return Effects.definition(state, cardId); }

    private static void requirePriority(GameState state, PlayerId actor) {
        if (state.status() != GameStatus.ACTIVE) throw new GameRuleViolation("The game is not active");
        if (state.priority().playerWithPriority().filter(actor::equals).isEmpty()) {
            throw new GameRuleViolation("The player must have priority");
        }
    }

    /** CR 117.3c; taking an action also means earlier passes no longer count. */
    private static GameState keepPriority(GameState state, PlayerId actor) {
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(), PriorityState.forPlayer(actor));
    }

    private static GameState closed(GameState state) {
        return state.next(state.players(), state.cardInstances(), state.stack(), state.step(), PriorityState.closed());
    }
}
