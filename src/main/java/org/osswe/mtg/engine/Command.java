package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.function.Function;

/**
 * Word of Command: one player plays a card from the hand of another, who pays for it with their own lands (CR 608.2g, 723).
 *
 * <p>The spell is put below Word of Command, because that is still resolving. Whoever cast Word of Command chooses which lands
 * are tapped, and no more of them than the spell needs. A fact says who makes the choices for the spell while it is paid for and while it resolves.
 */
final class Command {
    /** {@code player} makes the choices for the spell {@code target}, which was cast from {@code card}. */
    static final String COMMANDED = "commanded";
    /** How many lands may be chosen to pay for the spell. */
    static final String LANDS = "command_lands";
    private static final String AIM = "aim ";
    private static final SpellEngine SPELLS = new SpellEngine();

    private Command() {}

    private static PlayerId victim(StackObject word) { return new PlayerId(Effects.firstTarget(word)); }

    static GameState showHand(GameState state, StackObject word) {
        List<UUID> hand = state.players().get(victim(word)).hand();
        return Effects.remember(state, memory -> memory.withChosen(hand).with("able", hand.size()).with("command_min", 0).with("command_max", 0).with("command_x", 0));
    }

    // What the card can do

    /** The effects of a "choose one" spell that can be chosen now; null stands for a spell without such a choice. */
    private static List<String> modes(GameState state, DerivedGameState derived, PlayerId victim, UUID card) {
        CardDefinition definition = Effects.definition(state, card);
        if (!SpellEngine.isSupported(definition)) return List.of();
        if (Casting.isSplit(definition)) return Casting.all(definition).stream().map(Casting::mode).filter(half -> find(state, derived, victim, card, half).isPresent()).toList();
        List<String> keys = SpellEngine.isInstantOrSorcery(definition) ? SpellAbility.keys(definition.abilities()) : List.of(), result = new ArrayList<>();
        for (String mode : keys.size() < 2 ? Collections.<String>singletonList(null) : keys) if (find(state, derived, victim, card, mode).isPresent()) result.add(mode);
        return result;
    }

    /** What the player is asked before the targets; nothing if there is only one way. */
    static List<String> modeLabels(GameState state, DerivedGameState derived, StackObject word) {
        UUID card = Effects.noted(word);
        if (card == null) return List.of();
        List<String> modes = modes(state, derived, victim(word), card);
        CardDefinition definition = Effects.definition(state, card);
        return modes.size() < 2 ? List.of() : modes.stream().map(mode -> Casting.orPrinted(definition, mode).text(definition)).toList();
    }

    private static Optional<LegalChoices.Found> find(GameState state, DerivedGameState derived, PlayerId victim, UUID card, String mode) {
        CardDefinition definition = Effects.definition(state, card);
        Collection<ManaPool> pools = payments(state, derived, victim, card).keySet();
        return LegalChoices.action(SPELLS, state, derived, SpellEngine.targetStep(definition, mode), SpellEngine.isAura(definition), definition.manaCost().xSymbols() > 0,
                x -> StackObject.spell(victim, card, mode, List.of(), x), (targets, x) -> attempt(state, derived, victim, card, mode, targets, x, pools), highest(pools));
    }

    private static int highest(Collection<ManaPool> pools) { return pools.stream().mapToInt(ManaPool::total).max().orElse(0); }

    /** Throws if the spell cannot be cast like this. */
    private static void attempt(GameState state, DerivedGameState derived, PlayerId victim, UUID card, String mode, List<UUID> targets, int x, Collection<ManaPool> pools) {
        List<ManaCost> costs = SpellEngine.spellCosts(state, derived, victim, card, mode, targets.size(), x);
        ManaPool held = unusable(state, derived, victim, card);
        ManaPool pool = pools.stream().filter(one -> SpellEngine.suggest(one.minus(held), costs).isPresent()).findFirst()
                .orElseThrow(() -> new GameRuleViolation("There is not enough mana"));
        GameState paid = Zones.withPlayer(state, state.players().get(victim).withManaPool(pool));
        SPELLS.castNow(paid, derived, victim, request(card, mode, targets, x, SpellEngine.suggest(pool.minus(held), costs).orElseThrow()), true);
    }

    private static boolean isPossible(GameState state, DerivedGameState derived, PlayerId victim, UUID card, String mode, List<UUID> targets, int x) {
        try {
            attempt(state, derived, victim, card, mode, targets, x, payments(state, derived, victim, card).keySet());
            return true;
        } catch (GameRuleViolation impossible) {
            return false;
        }
    }

    private static SpellEngine.CastRequest request(UUID card, String mode, List<UUID> targets, int x, ManaPool payment) {
        return new SpellEngine.CastRequest(card, targets.isEmpty() ? null : targets.getFirst(), x, payment, targets.isEmpty() ? List.of() : targets.subList(1, targets.size()), mode);
    }

    // Mana

    private record Tap(UUID land, ManaAbility ability) {}

    /** The mana the player can have by using every land once, for each way to choose colors. Only lands count. */
    private static Map<ManaPool, List<Tap>> payments(GameState state, DerivedGameState derived, PlayerId victim, UUID card) {
        Map<ManaPool, List<Tap>> pools = Map.of(state.players().get(victim).manaPool(), List.of());
        for (UUID land : state.players().get(victim).battlefield()) {
            if (!derived.characteristics(land).isLand()) continue;
            List<ManaAbility> abilities = SPELLS.manaAbilities(state, derived, land).stream().filter(ability -> SPELLS.canMakeMana(state, derived, victim, land, ability)
                    && (ability.restriction().isEmpty() || Targets.matches(ability.restriction(), victim, card, state, card, derived.characteristics(card)))).toList();
            if (abilities.isEmpty()) continue;
            Map<ManaPool, List<Tap>> next = new LinkedHashMap<>();
            pools.forEach((pool, taps) -> abilities.forEach(ability -> {
                List<Tap> more = new ArrayList<>(taps);
                more.add(new Tap(land, ability));
                next.putIfAbsent(pool.plus(SPELLS.producedMana(state, derived, land, ability)), more);
            }));
            pools = next;
        }
        return pools;
    }

    /** Mana in the pool that cannot be spent on this card. */
    private static ManaPool unusable(GameState state, DerivedGameState derived, PlayerId victim, UUID card) {
        return state.players().get(victim).manaPool().minus(SpellEngine.available(state, victim, card, derived));
    }

    // Playing it

    /** Offers the targets, before {@code choose_among}. */
    static GameState offerTargets(GameState state, DerivedGameState derived, StackObject word) {
        UUID card = Effects.noted(word);
        Optional<LegalChoices.Found> found = card == null || modes(state, derived, victim(word), card).isEmpty() ? Optional.empty()
                : find(state, derived, victim(word), card, mode(state, derived, word, card));
        return Effects.remember(state, memory -> memory.withChosen(found.map(LegalChoices.Found::targets).orElse(List.of()))
                .with("command_min", found.map(LegalChoices.Found::minimum).orElse(0)).with("command_max", found.map(LegalChoices.Found::maximum).orElse(0)));
    }

    private static String mode(GameState state, DerivedGameState derived, StackObject word, UUID card) {
        List<String> modes = modes(state, derived, victim(word), card);
        return modes.size() < 2 ? modes.getFirst() : modes.get(Math.min(word.memory().numbers().getOrDefault("option", 0), modes.size() - 1));
    }

    /** Sets {@code able} to 0 if the targets do not go together, so that everything is asked again, and works out the highest X. */
    static GameState aim(GameState state, DerivedGameState derived, StackObject word) {
        UUID card = Effects.noted(word);
        List<UUID> targets = word.memory().chosen();
        PlayerId victim = victim(word);
        if (card == null || modes(state, derived, victim, card).isEmpty()) return Effects.remember(state, memory -> memory.with("able", 1));
        String mode = mode(state, derived, word, card);
        CardDefinition definition = Effects.definition(state, card);
        Integer fixed = SpellEngine.impliedX(state, derived, SpellEngine.targetStep(definition, mode), targets);
        int most = -1, limit = fixed != null || definition.manaCost().xSymbols() == 0 ? 0 : highest(payments(state, derived, victim, card).keySet());
        for (int x = 0; x <= limit; x++) if (isPossible(state, derived, victim, card, mode, targets, fixed != null ? fixed : x)) most = x;
        int highest = most;
        return Effects.remember(state, memory -> memory.with("able", highest < 0 ? 0 : 1).with("command_x", Math.max(0, highest)));
    }

    /** X, once it has been chosen. */
    private static int chosenX(GameState state, DerivedGameState derived, StackObject word, UUID card, String mode, List<UUID> targets) {
        Integer fixed = SpellEngine.impliedX(state, derived, SpellEngine.targetStep(Effects.definition(state, card), mode), targets);
        int x = fixed != null ? fixed : word.memory().numbers().getOrDefault("number", 0);
        // Some spells need an X that is not zero.
        while (x < word.memory().numbers().get("command_x") && !isPossible(state, derived, victim(word), card, mode, targets, x)) x++;
        return x;
    }

    /** The lands to choose between, and how many of them the spell needs. */
    private record Offer(List<UUID> lands, int needed) { static final Offer NONE = new Offer(List.of(), 0); }

    /** Remembers the targets, and offers the lands before {@code choose_among} if it matters which of them are tapped. */
    static GameState offerLands(GameState state, DerivedGameState derived, StackObject word) {
        UUID card = Effects.noted(word);
        List<UUID> targets = word.memory().chosen();
        Offer offer = card == null ? Offer.NONE : lands(state, derived, word, card, targets);
        return Effects.remember(state, memory -> {
            StackObject.Memory next = memory.withChosen(offer.lands()).with(LANDS, offer.needed());
            for (int i = 0; i < targets.size(); i++) next = next.with(AIM + targets.get(i), i + 1);
            return next;
        });
    }

    private static Offer lands(GameState state, DerivedGameState derived, StackObject word, UUID card, List<UUID> targets) {
        PlayerId victim = victim(word);
        if (Effects.definition(state, card).isLand() || modes(state, derived, victim, card).isEmpty()) return Offer.NONE;
        String mode = mode(state, derived, word, card);
        int x = chosenX(state, derived, word, card, mode, targets);
        List<ManaCost> costs = SpellEngine.spellCosts(state, derived, victim, card, mode, targets.size(), x);
        List<UUID> usable = payments(state, derived, victim, card).values().stream().flatMap(List::stream).map(Tap::land).distinct().toList();
        try {
            int needed = taps(state, derived, victim, card, costs, List.of()).size();
            // Two untapped Mountains are the same.
            return needed == 0 || needed == usable.size() || usable.stream().map(id -> Effects.definition(state, id).name()).distinct().count() < 2 ? Offer.NONE : new Offer(usable, needed);
        } catch (GameRuleViolation impossible) {
            return Offer.NONE;
        }
    }

    /** "The player plays that card if able." */
    static GameState play(GameState state, StackObject word, Function<GameState, DerivedGameState> project, List<EngineEvent> events) {
        UUID card = Effects.noted(word);
        if (card == null) return state;
        PlayerId victim = victim(word);
        if (Effects.definition(state, card).isLand()) return playLand(state, victim, card, events);
        DerivedGameState derived = project.apply(state);
        if (modes(state, derived, victim, card).isEmpty()) return state;
        String mode = mode(state, derived, word, card);
        Map<String, Integer> numbers = word.memory().numbers();
        // A game that was saved by an older version has not asked about lands.
        boolean asked = numbers.containsKey(LANDS);
        List<UUID> targets = !asked ? word.memory().chosen() : Effects.held(word, AIM).stream().sorted(Comparator.comparing(id -> numbers.get(AIM + id))).toList();
        int x = chosenX(state, derived, word, card, mode, targets);
        List<ManaCost> costs = SpellEngine.spellCosts(state, derived, victim, card, mode, targets.size(), x);
        List<EngineEvent> happened = new ArrayList<>();
        try {
            GameState next = state;
            for (Tap tap : taps(state, derived, victim, card, costs, asked ? word.memory().chosen() : List.of())) {
                EngineResult made = SPELLS.makeMana(next, project.apply(next), victim, tap.land(), tap.ability());
                happened.addAll(made.events());
                next = made.state();
            }
            derived = project.apply(next);
            ManaPool payment = SpellEngine.suggest(SpellEngine.available(next, victim, card, derived), costs).orElseThrow(() -> new GameRuleViolation("There is not enough mana"));
            EngineResult cast = SPELLS.castNow(next, derived, victim, request(card, mode, targets, x, payment), true);
            happened.addAll(cast.events());
            StackObject spell = Effects.top(cast.state());
            CardObjectReference reference = cast.state().cardInstances().get(card).objectReference();
            next = cast.state().withScheduled(cast.state().scheduled().with(edit -> edit.facts.add(new Scheduled.Fact(COMMANDED, word.controllerId(), reference, spell.objectId(), 1))));
            events.addAll(happened);
            return next.scheduled().paused() == null ? below(next) : next;
        } catch (GameRuleViolation impossible) {
            return state;
        }
    }

    /** The lands to tap. As many as possible of the wanted ones are used, and otherwise those that hurt are spared first. */
    private static List<Tap> taps(GameState state, DerivedGameState derived, PlayerId victim, UUID card, List<ManaCost> costs, List<UUID> wanted) {
        ManaPool held = unusable(state, derived, victim, card);
        // The first way is as good as any other, unless another one makes better use of the wanted lands.
        return payments(state, derived, victim, card).entrySet().stream().filter(entry -> SpellEngine.suggest(entry.getKey().minus(held), costs).isPresent())
                .limit(wanted.isEmpty() ? 1 : Long.MAX_VALUE).map(entry -> needed(state, derived, entry.getKey(), entry.getValue(), held, costs, wanted))
                .min(Comparator.comparing((List<Tap> taps) -> taps.stream().filter(tap -> !wanted.contains(tap.land())).count()))
                .orElseThrow(() -> new GameRuleViolation("There is not enough mana"));
    }

    private static List<Tap> needed(GameState state, DerivedGameState derived, ManaPool all, List<Tap> taps, ManaPool held, List<ManaCost> costs, List<UUID> wanted) {
        ManaPool pool = all;
        List<Tap> needed = new ArrayList<>(taps);
        for (Tap tap : taps.stream().sorted(Comparator.comparing((Tap one) -> wanted.contains(one.land()))
                .thenComparing(one -> one.ability().damage() == 0 && !one.ability().sacrifice())).toList()) {
            ManaPool without = pool.minus(SPELLS.producedMana(state, derived, tap.land(), tap.ability()));
            if (SpellEngine.suggest(without.minus(held), costs).isEmpty()) continue;
            pool = without;
            needed.remove(tap);
        }
        return needed;
    }

    /** A land can only be played in its player's own turn, and only if they still may play one (CR 305.2b, 305.3). */
    private static GameState playLand(GameState state, PlayerId victim, UUID card, List<EngineEvent> events) {
        PlayerState player = state.players().get(victim);
        boolean another = player.landPlaysThisTurn() == 0 || player.battlefield().stream().anyMatch(id -> Effects.definition(state, id).abilities().contains("any_number_of_lands"));
        if (!state.activePlayerId().equals(victim) || !another || Effects.landsAreBarred(state) || TriggeredAbilities.isForbidden(state, Effects.definition(state, card))
                || state.cardInstances().get(card).counters("note:locked") > 0) return state;
        GameState next = Effects.enter(state, card, victim);
        events.add(EngineEvent.of(EngineEvent.EventType.LAND_PLAYED, victim.value(), card));
        return Zones.withPlayer(next, next.players().get(victim).withLandPlays(player.landPlaysThisTurn() + 1));
    }

    /** Word of Command stays on top of the stack until it has resolved. */
    static GameState below(GameState state) {
        List<StackObject> stack = new ArrayList<>(state.stack());
        StackObject spell = stack.removeLast();
        stack.add(stack.size() - 1, spell);
        return Zones.withStack(state, stack);
    }

    /** Goes on with Word of Command when the cost of the spell has been paid; the same state if this was another spell. */
    static GameState paid(GameState state) {
        UUID top = Effects.top(state).objectId();
        return state.stack().size() > 1 && state.scheduled().facts(COMMANDED).stream().anyMatch(fact -> top.equals(fact.target())) ? below(state) : state;
    }

    // Control

    /** Who makes the choices of the other player now, because their spell is paid for or resolves; null if nobody does. */
    static PlayerId controller(GameState state) {
        List<Scheduled.Fact> commanded = state.scheduled().facts(COMMANDED);
        if (commanded.isEmpty()) return null;
        for (StackObject object : state.stack().reversed()) {
            for (Scheduled.Fact fact : commanded) {
                if (object.objectId().equals(fact.target()) || isEntering(state, object, fact.card())) return fact.player();
            }
            // What happens in the middle of a spell lies above it.
            if (object.kind() != StackObjectKind.TRIGGERED_ABILITY || !object.abilityKey().startsWith(Effects.NESTED) && !object.abilityKey().startsWith(Effects.AS_ENTERS)) return null;
        }
        return null;
    }

    private static boolean isEntering(GameState state, StackObject object, CardObjectReference spell) {
        return spell.instanceId().equals(object.sourceCardInstanceId()) && object.abilityKey().startsWith(Effects.AS_ENTERS)
                && state.cardInstances().get(spell.instanceId()).zoneChangeCount() == spell.zoneChangeCount() + 1
                && Effects.definition(state, spell.instanceId()).abilities().contains(object.abilityKey());
    }
}
