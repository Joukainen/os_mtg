package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.StackObject;
import org.osswe.mtg.game.Zone;

import java.util.*;
import java.util.stream.Stream;

/**
 * One way to cast a card: which of the effects of a "choose one" spell, and what is different from what is printed in its corner.
 *
 * <p>These ability keys give a card more ways. The cost is written as in {@link ActivatedAbility}, but only with mana, with life and with what is chosen:
 * <ul>
 * <li>{@code alternative:<cost>}, "you may" do something "rather than pay this spell's mana cost" (CR 118.9)
 * <li>{@code buyback:<cost>}, an additional cost that brings the card back to the hand as it resolves (CR 702.27)
 * <li>{@code kicker:<cost>}, an optional additional cost; {@code [kicked]} in the steps asks whether it was paid (CR 702.33)
 * <li>{@code flashback:<cost>}, the cost for casting it from the graveyard, and then it is exiled (CR 702.34)
 * <li>{@code madness:<cost>}, the cost for casting it when it has been discarded into exile; see {@link Madness} (CR 702.35)
 * <li>{@code half:<name>:<cost>:<steps>}, one half of a split card. It is cast as a card with only what that half has, and there is no printed way (CR 709.3)
 * </ul>
 *
 * @param way    one of those keys; null for the printed way
 * @param effect the {@code spell:} key that was chosen; null if there is only one
 */
record Casting(String way, String effect) {
    private static final String ALTERNATIVE = "alternative:", BUYBACK = "buyback:", FLASHBACK = "flashback:", KICKER = "kicker:", MADNESS = "madness:", HALF = "half:";
    /** In front of the way, among the numbers that a spell on the stack remembers. */
    private static final String REMEMBERED = "way ";
    /** What stands between the halves in the name and the type line of a split card. */
    private static final String BETWEEN = " // ";
    private static final Casting PRINTED = new Casting(null, null);

    /** Every way to cast the card, whether it can be done now or not. The printed way is first. */
    static List<Casting> all(CardDefinition card) {
        if (isSplit(card)) {
            return card.abilities().stream().filter(key -> key.startsWith(HALF)).sorted(Comparator.comparing((String key) -> card.name().indexOf(key.split(":")[1])))
                    .map(key -> new Casting(key, SpellAbility.PREFIX + key.split(":", 4)[3])).toList();
        }
        List<String> effects = SpellEngine.isInstantOrSorcery(card) ? SpellAbility.keys(card.abilities()) : List.of();
        List<String> chosen = effects.size() < 2 ? Collections.singletonList(null) : effects;
        return Stream.concat(Stream.of((String) null), card.abilities().stream().filter(Casting::isKey).sorted())
                .flatMap(way -> chosen.stream().map(effect -> new Casting(way, effect))).toList();
    }

    static boolean isSplit(CardDefinition card) { return card.abilities().stream().anyMatch(key -> key.startsWith(HALF)); }

    /** The half of a split card that this casts, as a card of its own; the same card for all others. */
    CardDefinition shown(CardDefinition card) {
        if (!is(HALF) || !card.name().contains(BETWEEN)) return card;
        String name = way.split(":")[1], heading = heading();
        int index = List.of(card.name().split(BETWEEN)).indexOf(name);
        List<String> lines = card.oracleText().lines().toList();
        int from = lines.indexOf(heading) + 1, to = from;
        while (to < lines.size() && card.abilities().stream().noneMatch(isHeading(lines.get(to)))) to++;
        ManaCost cost = manaCost(card);
        Set<String> colors = new HashSet<>();
        if (cost.white() > 0) colors.add("W");
        if (cost.blue() > 0) colors.add("U");
        if (cost.black() > 0) colors.add("B");
        if (cost.red() > 0) colors.add("R");
        if (cost.green() > 0) colors.add("G");
        return new CardDefinition(UUID.nameUUIDFromBytes((card.oracleId() + name).getBytes(java.nio.charset.StandardCharsets.UTF_8)), name, cost, card.typeLine().split(BETWEEN)[index],
                String.join("\n", lines.subList(from, to)), colors, null, null, Set.of(way, effect));
    }

    private static java.util.function.Predicate<String> isHeading(String line) { return key -> key.startsWith(HALF) && new Casting(key, null).heading().equals(line); }

    /** The line above the text of a half: its name and its cost. */
    private String heading() { return way.split(":")[1] + " " + way.split(":")[2]; }

    static boolean isKey(String key) { return key.startsWith(MADNESS) || key.startsWith(ALTERNATIVE) || key.startsWith(BUYBACK) || key.startsWith(FLASHBACK) || key.startsWith(KICKER); }

    /** The way that a player names, as in {@link #mode}. Empty if the card cannot be cast like that. */
    static Optional<Casting> of(CardDefinition card, String mode) {
        // The only effect of a spell can be named too.
        if (mode != null && SpellEngine.isInstantOrSorcery(card) && SpellAbility.keys(card.abilities()).contains(mode)) return Optional.of(new Casting(null, mode));
        return all(card).stream().filter(casting -> Objects.equals(casting.mode(), mode)).findFirst();
    }

    /** The same, or the printed way as long as no effect has been chosen. */
    static Casting orPrinted(CardDefinition card, String mode) { return of(card, mode).orElse(PRINTED); }

    /** How a spell on the stack was cast. */
    static Casting of(StackObject spell) {
        return new Casting(spell.memory().numbers().keySet().stream().filter(name -> name.startsWith(REMEMBERED)).map(name -> name.substring(REMEMBERED.length())).findFirst().orElse(null),
                spell.abilityKey());
    }

    /** How the choices of a player name it: null for a card that has only the printed way. */
    String mode() { return is(HALF) ? way : way == null ? effect : effect == null ? way : way + " " + effect; }

    /** The zone that the card is cast from. */
    Zone from() { return is(FLASHBACK) ? Zone.GRAVEYARD : is(MADNESS) ? Zone.EXILE : Zone.HAND; }

    boolean isKicked() { return is(KICKER); }

    boolean returnsToHand() { return is(BUYBACK); }

    /** Whether the card is exiled instead of going anywhere else from the stack. */
    boolean isExiled() { return is(FLASHBACK); }

    /** Whether something is sacrificed instead of paying mana. */
    boolean sacrifices() { return way != null && cost().choices().stream().anyMatch(choice -> choice.how().equals("sac")); }

    private boolean is(String kind) { return way != null && way.startsWith(kind); }

    /** The mana, before what other cards change. */
    ManaCost manaCost(CardDefinition card) {
        if (way == null) return card.manaCost();
        ManaCost own = cost().manaCost(), printed = card.manaCost();
        return !is(BUYBACK) && !is(KICKER) ? own : new ManaCost(printed.generic() + own.generic(), printed.white() + own.white(), printed.blue() + own.blue(), printed.black() + own.black(),
                printed.red() + own.red(), printed.green() + own.green(), printed.colorless() + own.colorless(), printed.xSymbols() + own.xSymbols());
    }

    /** What is paid besides mana, read as the cost of an ability; null if nothing is. */
    ActivatedAbility extraCost(CardDefinition card) {
        String additional = SpellEngine.isInstantOrSorcery(card) ? SpellEngine.argument(card, SpellEngine.CAST_COST) : "";
        if (way == null) return additional.isEmpty() ? null : parse(additional);
        return parse(additional.isEmpty() ? ownCost() : additional + "_" + ownCost());
    }

    private String ownCost() { return is(HALF) ? way.split(":")[2] : way.substring(way.indexOf(':') + 1); }

    private ActivatedAbility cost() {
        ActivatedAbility cost = parse(ownCost());
        if (cost.tap() || cost.sacrifice() || cost.returnSelf() || cost.mill() > 0 || cost.gained() != null || cost.counters() != null || cost.exileSelf() || cost.discardSelf() || cost.discardRandom()) {
            throw new IllegalStateException("A spell cannot have this cost yet: " + way);
        }
        return cost;
    }

    private static ActivatedAbility parse(String cost) { return ActivatedAbility.parse("activated:" + cost + "::draw:0:"); }

    /** The spell with this way remembered. */
    StackObject remembered(StackObject spell) { return way == null || is(HALF) ? spell : spell.withMemory(spell.memory().with(REMEMBERED + way, 1)); }

    /** What a player reads when there is something to choose between; null for a card with one effect that is cast in the printed way. */
    String text(CardDefinition card) {
        if (is(HALF)) return heading() + ". " + String.join(" ", shown(card).oracleText().lines().toList());
        String chosen = effect == null ? null : SpellAbility.text(card.oracleText(), effect, card.abilities());
        if (way == null) return chosen;
        String line = card.oracleText().lines().filter(one -> is(ALTERNATIVE) ? one.contains("rather than pay this spell's mana cost")
                : one.startsWith(is(BUYBACK) ? "Buyback" : is(KICKER) ? "Kicker" : is(MADNESS) ? "Madness" : "Flashback")).findFirst().orElse(way).replaceAll(" \\(.*\\)$", "");
        return chosen == null ? line : line + ". " + chosen;
    }
}
