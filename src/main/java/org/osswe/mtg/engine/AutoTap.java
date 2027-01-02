package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.util.*;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * Works out what a player should tap for a cost that the mana pool cannot pay.
 *
 * <p>This is a convenience, not a rule: it uses the same mana abilities as the player could. In this order, it avoids
 * sacrificing, permanents with a price for being tapped, making more mana than needed, and tapping what the player may
 * need for something else: colors that the other cards in the hand need, creatures, and permanents with other abilities.
 * When the best way is a matter of opinion, {@link Plan#doubts} says so, and the player should see the plan first.
 *
 * <p>One object is for one player and one state of the game.
 */
public final class AutoTap {
    /** Use this mana ability of the permanent, with the mana as in {@link ManaAbility#mana}. */
    public record Tap(UUID cardId, String mana) {
        public Tap {
            if (cardId == null || mana == null) throw new IllegalArgumentException("A card and its mana are required");
        }
    }

    /** A permanent that could be used, and the mana to choose from. */
    public record Source(UUID cardId, List<String> mana) {}

    /** Why a player should look at the plan first. */
    public enum Doubt {
        /** Another way leaves more of a color that the player may need this turn. */
        COLORS,
        /** Another way leaves a creature, or a permanent with another ability, untapped, or a land that has become a creature is tapped. */
        OTHER_USE,
        /** Something happens because a permanent is tapped, such as damage, or it does not untap. */
        CONSEQUENCE,
        SACRIFICE,
        /** Mana that was in the pool already would be spent although another card in the hand or an ability could use it, and something else could pay. */
        FLOATING,
        /** Some mana is left over, and by the rules of this game it costs life if it is not spent. */
        MANA_BURN
    }

    /**
     * @param taps    what to use; empty if the mana pool is enough
     * @param sources everything the player could use instead
     * @param cost    what is paid, such as {@code {2}{R}}
     * @param keep    the mana in the pool that would not be spent, one letter for each
     * @param choice  whether other mana in the pool could have been kept instead
     */
    public record Plan(List<Tap> taps, Set<Doubt> doubts, List<Source> sources, String cost, String keep, boolean choice) {
        static final Plan NONE = new Plan(List.of(), Set.of(), List.of(), "", "", false);
    }

    /** The game after the permanents have been tapped. */
    record Paid(GameState state, DerivedGameState derived, List<EngineEvent> events) {}

    /** One mana ability, and what it really makes. {@code otherUse} is higher the more likely the player wants the permanent for something else. */
    private record Option(UUID permanent, ManaAbility ability, ManaPool mana, Set<Character> colors, int otherUse, boolean consequence) {
        boolean special() { return otherUse > 0; }


        /** What must be avoided before anything else is considered. */
        long base() { return (ability.sacrifice() ? 100_000_000L : 0) + (consequence ? 1_000_000L : 0) + 1_000L * mana.total(); }
    }

    /** The cheapest way to have paid so much of the cost: the last option, and what was used before it. */
    private record Node(long price, Option option, Node before) {}

    private record Solution(ManaCost cost, long price, List<Option> options) {}

    private static final String COLORS = "WUBRG";
    private static final int ANIMATED = 20;

    private final SpellEngine spells;
    private final Function<GameState, DerivedGameState> project;
    private final GameState state;
    private final DerivedGameState derived;
    private final PlayerId player;
    private final List<List<Option>> sources = new ArrayList<>();
    private final Map<List<Tap>, Paid> paid = new HashMap<>();

    AutoTap(SpellEngine spells, Function<GameState, DerivedGameState> project, GameState state, DerivedGameState derived, PlayerId player) {
        this.spells = spells;
        this.project = project;
        this.state = state;
        this.derived = derived;
        this.player = player;
        for (UUID id : state.players().get(player).battlefield()) {
            List<ManaAbility> abilities = spells.manaAbilities(state, derived, id).stream().filter(ability -> spells.canMakeMana(state, derived, player, id, ability)).toList();
            if (abilities.isEmpty()) continue;
            DerivedCharacteristics c = derived.characteristics(id);
            List<ActivatedAbility> others = ActivatedAbility.all(c.abilities());
            // The player has paid to make it a creature, and it could not attack or block if it were tapped.
            boolean makesCreature = others.stream().anyMatch(ActivatedAbility::makesCreature);
            // One that came this turn could not attack, so it is tapped before the others.
            boolean isNew = makesCreature && player.equals(state.activePlayerId()) && !state.presentSinceControllersTurnBegan(state.cardInstances().get(id));
            int otherUse = makesCreature && c.isCreature() ? ANIMATED : isNew ? 3 : c.isCreature() || !others.isEmpty() ? 4 : 0;
            boolean consequence = c.abilities().contains(ArtifactRulesEngine.STAYS_TAPPED) || TriggeredAbilities.triggersWhenTappedForMana(state, derived, id);
            Set<Character> colors = new HashSet<>();
            abilities.forEach(ability -> letters(spells.producedMana(state, derived, id, ability)).forEach((letter, count) -> colors.add(letter)));
            sources.add(abilities.stream().map(ability -> new Option(id, ability, spells.producedMana(state, derived, id, ability), colors, otherUse,
                    consequence || ability.damage() > 0)).toList());
        }
    }

    /** With Illusionary Mask, the colors that are spent on X decide which creatures can be cast, so only the player can choose them. */
    static boolean isLeftToThePlayer(ActivatedAbility ability) { return ability.key().contains("unique:mask_cards"); }

    /** Whether the player can sacrifice this permanent for mana. */
    boolean sacrifices(UUID permanent) {
        return sources.stream().flatMap(List::stream).anyMatch(option -> option.permanent().equals(permanent) && option.ability().sacrifice());
    }

    /** The most mana that could be added by tapping everything. */
    int most() { return sources.stream().mapToInt(options -> options.stream().mapToInt(option -> option.mana().total()).max().orElse(0)).sum(); }

    /**
     * Everything that can be tapped for mana without anything else happening, so that it can be undone. A permanent with several colors
     * makes the one that the hand and the player's own permanents ask most for, after what the others make.
     */
    List<Tap> everything() {
        Map<Character, Integer> missing = demand(null);
        List<Tap> taps = new ArrayList<>();
        sources.stream().map(options -> options.stream().filter(option -> !option.ability().sacrifice() && option.ability().damage() == 0).toList())
                .filter(options -> !options.isEmpty() && !TriggeredAbilities.triggersWhenTappedForMana(state, derived, options.getFirst().permanent()))
                .sorted(Comparator.comparing(options -> options.getFirst().colors().size())).forEach(options -> {
                    Option chosen = options.stream().max(Comparator.comparingInt(option -> letters(option.mana()).entrySet().stream()
                            .mapToInt(made -> Math.min(made.getValue(), missing.getOrDefault(made.getKey(), 0))).sum())).orElseThrow();
                    letters(chosen.mana()).forEach((color, count) -> missing.merge(color, -count, Integer::sum));
                    taps.add(new Tap(chosen.permanent(), chosen.ability().mana()));
                });
        return taps;
    }

    /**
     * What to tap for a spell or an ability, or empty if the cost cannot be paid.
     *
     * @param card  the spell, or null for an ability; some mana can only be spent on certain spells
     * @param never the permanent whose ability is paid for, or null for a spell. Often it is needed untapped, such as Mishra's Factory, which
     *              could not attack or block. The player can still tap it first.
     * @param avoid permanents that are targets
     */
    Optional<List<Tap>> taps(List<ManaCost> ways, UUID card, UUID never, Collection<UUID> avoid) {
        return best(ways, card, never, avoid).map(AutoTap::taps);
    }

    Optional<Plan> plan(List<ManaCost> ways, UUID card, UUID never, Collection<UUID> avoid) {
        Optional<Solution> best = best(ways, card, never, avoid);
        if (best.isEmpty()) return Optional.empty();
        List<List<Option>> usable = usable(card, never);
        Set<Doubt> doubts = EnumSet.noneOf(Doubt.class);
        List<Option> used = best.get().options();
        if (used.stream().anyMatch(option -> option.ability().sacrifice())) doubts.add(Doubt.SACRIFICE);
        if (used.stream().anyMatch(Option::consequence)) doubts.add(Doubt.CONSEQUENCE);
        if (used.stream().anyMatch(option -> option.otherUse() == ANIMATED)
                || isMoreThanNeeded(best.get(), ways, card, usable, option -> option.special() || avoid.contains(option.permanent()))) doubts.add(Doubt.OTHER_USE);
        demand(card).forEach((color, wanted) -> {
            long left = usable.stream().filter(options -> options.getFirst().colors().contains(color)
                    && used.stream().noneMatch(option -> option.permanent().equals(options.getFirst().permanent()))).count();
            if (left < wanted && isMoreThanNeeded(best.get(), ways, card, usable, option -> option.colors().contains(color))) doubts.add(Doubt.COLORS);
        });
        if (ManaBurn.applies(state) && SpellEngine.available(state, player, card, derived).total() + used.stream().mapToInt(option -> option.mana().total()).sum()
                > best.get().cost().manaValue()) doubts.add(Doubt.MANA_BURN);
        Floating floating = floating(best.get(), card, usable);
        if (floating.replaceable().stream().anyMatch(type -> couldUse(type, card))) doubts.add(Doubt.FLOATING);
        return Optional.of(new Plan(taps(best.get()), doubts, usable.stream().map(options -> new Source(options.getFirst().permanent(),
                options.stream().map(option -> option.ability().mana()).distinct().toList())).toList(), text(best.get().cost()),
                floating.keep(), !floating.replaceable().isEmpty()));
    }

    /**
     * What happens to the mana that was in the pool before anything was tapped.
     *
     * @param keep        what is not spent, one letter for each
     * @param replaceable the types that pay for mana of any type, although something else could have done it
     */
    private record Floating(String keep, Set<Character> replaceable) {}

    private Floating floating(Solution best, UUID card, List<List<Option>> usable) {
        ManaPool before = SpellEngine.available(state, player, card, derived), all = before;
        for (Option option : best.options()) all = all.plus(option.mana());
        ManaPool payment = SpellEngine.suggest(all, List.of(best.cost())).orElseThrow();
        ManaPool left = all.minus(payment);
        boolean unused = usable.stream().anyMatch(options -> isUnused(options, best.options()));
        Set<Character> replaceable = new TreeSet<>();
        // A pool with exactly the right mana is what the player has made for this.
        if (left.total() > 0 || !best.options().isEmpty()) {
            Map<Character, Integer> typed = letters(new ManaPool(best.cost().white(), best.cost().blue(), best.cost().black(), best.cost().red(), best.cost().green(), best.cost().colorless()));
            letters(payment.atMost(before)).forEach((color, count) -> {
                if (letters(payment).get(color) > typed.getOrDefault(color, 0) && (unused || letters(left).keySet().stream().anyMatch(other -> !other.equals(color)))) replaceable.add(color);
            });
        }
        return new Floating(symbols(left.atMost(before)), replaceable);
    }

    /** Whether another card in the hand, or an ability of the player's own permanents, could be paid for with this type of mana. */
    private boolean couldUse(char type, UUID card) {
        return demand(card).containsKey(type) || state.players().get(player).hand().stream().filter(id -> !id.equals(card)).map(id -> Effects.definition(state, id))
                .anyMatch(other -> !other.isLand() && (other.manaCost().generic() > 0 || other.manaCost().xSymbols() > 0));
    }

    private static boolean isUnused(List<Option> options, List<Option> used) {
        return used.stream().noneMatch(option -> option.permanent().equals(options.getFirst().permanent()));
    }

    private static String symbols(ManaPool pool) {
        StringBuilder symbols = new StringBuilder();
        letters(pool).forEach((letter, count) -> symbols.append(String.valueOf(letter).repeat(count)));
        return symbols.toString();
    }

    /** Taps the permanents. The mana stays in the pool, ready to be spent. */
    Paid tap(List<Tap> taps) {
        Paid known = paid.get(taps);
        if (known != null) return known;
        GameState next = state;
        List<EngineEvent> events = new ArrayList<>();
        for (Tap tap : taps) {
            GameState now = next;
            DerivedGameState current = now == state ? derived : project.apply(now);
            ManaAbility ability = spells.manaAbilities(now, current, tap.cardId()).stream().filter(one -> one.mana().equals(tap.mana()))
                    .min(Comparator.comparing(ManaAbility::sacrifice)).orElseThrow(() -> new GameRuleViolation("The permanent cannot add this mana"));
            EngineResult made = spells.makeMana(now, current, player, tap.cardId(), ability);
            events.addAll(made.events());
            next = made.state();
        }
        Paid result = new Paid(next, taps.isEmpty() ? derived : project.apply(next), events);
        paid.put(List.copyOf(taps), result);
        return result;
    }

    // Finding the best way

    private static List<Tap> taps(Solution solution) {
        return solution.options().stream().map(option -> new Tap(option.permanent(), option.ability().mana())).toList();
    }

    private List<List<Option>> usable(UUID card, UUID never) {
        return sources.stream().map(options -> options.stream().filter(option -> !option.permanent().equals(never) && (option.ability().restriction().isEmpty()
                || card != null && Targets.matches(option.ability().restriction(), player, card, state, card, derived.characteristics(card)))).toList())
                .filter(options -> !options.isEmpty()).toList();
    }

    private Optional<Solution> best(List<ManaCost> ways, UUID card, UUID never, Collection<UUID> avoid) {
        Map<Character, Integer> demand = demand(card);
        return solve(ways, card, usable(card, never), option -> {
            int colors = option.colors().stream().filter(color -> COLORS.indexOf(color) >= 0).mapToInt(color -> 1 + Math.min(3, demand.getOrDefault(color, 0))).sum();
            return option.base() + colors + option.otherUse() + (avoid.contains(option.permanent()) ? 30 : 0);
        });
    }

    /** Whether another way, which is as good in what matters most, uses fewer of these permanents. */
    private boolean isMoreThanNeeded(Solution chosen, List<ManaCost> ways, UUID card, List<List<Option>> usable, java.util.function.Predicate<Option> kind) {
        long used = chosen.options().stream().filter(kind).count();
        if (used == 0) return false;
        Solution other = solve(ways, card, usable, option -> option.base() + (kind.test(option) ? 1 : 0)).orElseThrow();
        return other.options().stream().filter(kind).count() < used
                && other.options().stream().mapToLong(Option::base).sum() <= chosen.options().stream().mapToLong(Option::base).sum();
    }

    private Optional<Solution> solve(List<ManaCost> ways, UUID card, List<List<Option>> usable, ToLongFunction<Option> price) {
        ManaPool pool = SpellEngine.available(state, player, card, derived);
        Solution best = null;
        for (ManaCost way : ways) {
            Solution found = solve(way, pool, usable, price);
            if (found != null && (best == null || found.price() < best.price())) best = found;
        }
        return Optional.ofNullable(best);
    }

    /**
     * Goes through the permanents one by one, and keeps the cheapest way to each amount of the cost that can be paid so far.
     * Mana of a type that the cost asks for is always spent on that first, because anything can pay the rest.
     */
    private static Solution solve(ManaCost cost, ManaPool pool, List<List<Option>> sources, ToLongFunction<Option> price) {
        int[] need = {cost.white(), cost.blue(), cost.black(), cost.red(), cost.green(), cost.colorless(), cost.generic()};
        spend(amounts(pool), need);
        int missing = Arrays.stream(need).sum();
        if (missing > sources.stream().mapToInt(options -> options.stream().mapToInt(option -> option.mana().total()).max().orElse(0)).sum()) return null;
        int size = 1;
        for (int each : need) size *= each + 1;
        // The index says how much is still missing.
        Node[] nodes = new Node[size];
        nodes[size - 1] = new Node(0, null, null);
        for (List<Option> options : sources) {
            Node[] next = nodes.clone();
            for (int index = 1; index < size; index++) {
                if (nodes[index] == null) continue;
                for (Option option : options) {
                    int[] left = new int[7];
                    for (int i = 6, rest = index; i >= 0; i--) {
                        left[i] = rest % (need[i] + 1);
                        rest /= need[i] + 1;
                    }
                    spend(amounts(option.mana()), left);
                    int reached = 0;
                    for (int i = 0; i < 7; i++) reached = reached * (need[i] + 1) + left[i];
                    long total = nodes[index].price() + price.applyAsLong(option);
                    if (reached != index && (next[reached] == null || total < next[reached].price())) next[reached] = new Node(total, option, nodes[index]);
                }
            }
            nodes = next;
        }
        if (nodes[0] == null) return null;
        LinkedList<Option> used = new LinkedList<>();
        for (Node node = nodes[0]; node.option() != null; node = node.before()) used.addFirst(node.option());
        return new Solution(cost, nodes[0].price(), used);
    }

    private static int[] amounts(ManaPool pool) { return new int[]{pool.white(), pool.blue(), pool.black(), pool.red(), pool.green(), pool.colorless()}; }

    /** Takes the mana from what is needed. The last number is for mana of any type. */
    private static void spend(int[] mana, int[] need) {
        for (int i = 0; i < mana.length; i++) {
            int typed = Math.min(mana[i], need[i]), rest = Math.min(mana[i] - typed, need[6]);
            need[i] -= typed;
            need[6] -= rest;
        }
    }

    // What else the player may want to do

    /** How much of each color the other cards in the hand and the player's own permanents ask for. */
    private Map<Character, Integer> demand(UUID card) {
        Map<Character, Integer> demand = new TreeMap<>();
        for (UUID id : state.players().get(player).hand()) {
            CardDefinition definition = Effects.definition(state, id);
            if (!id.equals(card) && !definition.isLand()) colors(definition.manaCost()).forEach((color, count) -> demand.merge(color, count, Integer::sum));
        }
        for (UUID id : state.players().get(player).battlefield()) {
            for (ActivatedAbility ability : ActivatedAbility.all(derived.characteristics(id).abilities())) {
                if (SpellEngine.mayUse(state, derived, player, id, ability)) colors(ability.manaCost()).forEach((color, count) -> demand.merge(color, count, Integer::sum));
            }
        }
        return demand;
    }

    private static Map<Character, Integer> colors(ManaCost cost) {
        return letters(new ManaPool(cost.white(), cost.blue(), cost.black(), cost.red(), cost.green(), 0));
    }

    private static Map<Character, Integer> letters(ManaPool pool) {
        Map<Character, Integer> letters = new TreeMap<>();
        int[] amounts = amounts(pool);
        for (int i = 0; i < amounts.length; i++) if (amounts[i] > 0) letters.put("WUBRGC".charAt(i), amounts[i]);
        return letters;
    }

    static String text(ManaCost cost) {
        StringBuilder text = new StringBuilder(cost.generic() > 0 ? "{" + cost.generic() + "}" : "");
        letters(new ManaPool(cost.white(), cost.blue(), cost.black(), cost.red(), cost.green(), cost.colorless()))
                .entrySet().stream().sorted(Comparator.comparing(entry -> "CWUBRG".indexOf(entry.getKey())))
                .forEach(entry -> text.append(("{" + entry.getKey() + "}").repeat(entry.getValue())));
        return text.isEmpty() ? "{0}" : text.toString();
    }
}
