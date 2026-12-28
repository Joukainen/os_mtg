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
 * </ul>
 *
 * @param way    one of those keys; null for the printed way
 * @param effect the {@code spell:} key that was chosen; null if there is only one
 */
record Casting(String way, String effect) {
    private static final String ALTERNATIVE = "alternative:", BUYBACK = "buyback:", FLASHBACK = "flashback:", KICKER = "kicker:";
    /** In front of the way, among the numbers that a spell on the stack remembers. */
    private static final String REMEMBERED = "way ";
    private static final Casting PRINTED = new Casting(null, null);

    /** Every way to cast the card, whether it can be done now or not. The printed way is first. */
    static List<Casting> all(CardDefinition card) {
        List<String> effects = SpellEngine.isInstantOrSorcery(card) ? SpellAbility.keys(card.abilities()) : List.of();
        List<String> chosen = effects.size() < 2 ? Collections.singletonList(null) : effects;
        return Stream.concat(Stream.of((String) null), card.abilities().stream().filter(Casting::isKey).sorted())
                .flatMap(way -> chosen.stream().map(effect -> new Casting(way, effect))).toList();
    }

    static boolean isKey(String key) { return key.startsWith(ALTERNATIVE) || key.startsWith(BUYBACK) || key.startsWith(FLASHBACK) || key.startsWith(KICKER); }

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
    String mode() { return way == null ? effect : effect == null ? way : way + " " + effect; }

    /** The zone that the card is cast from. */
    Zone from() { return is(FLASHBACK) ? Zone.GRAVEYARD : Zone.HAND; }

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

    private String ownCost() { return way.substring(way.indexOf(':') + 1); }

    private ActivatedAbility cost() {
        ActivatedAbility cost = parse(ownCost());
        if (cost.tap() || cost.sacrifice() || cost.returnSelf() || cost.mill() > 0 || cost.gained() != null || cost.counters() != null || cost.exileSelf() || cost.discardSelf() || cost.discardRandom()) {
            throw new IllegalStateException("A spell cannot have this cost yet: " + way);
        }
        return cost;
    }

    private static ActivatedAbility parse(String cost) { return ActivatedAbility.parse("activated:" + cost + "::draw:0:"); }

    /** The spell with this way remembered. */
    StackObject remembered(StackObject spell) { return way == null ? spell : spell.withMemory(spell.memory().with(REMEMBERED + way, 1)); }

    /** What a player reads when there is something to choose between; null for a card with one effect that is cast in the printed way. */
    String text(CardDefinition card) {
        String chosen = effect == null ? null : SpellAbility.text(card.oracleText(), effect, card.abilities());
        if (way == null) return chosen;
        String line = card.oracleText().lines().filter(one -> is(ALTERNATIVE) ? one.contains("rather than pay this spell's mana cost")
                : one.startsWith(is(BUYBACK) ? "Buyback" : is(KICKER) ? "Kicker" : "Flashback")).findFirst().orElse(way).replaceAll(" \\(.*\\)$", "");
        return chosen == null ? line : line + ". " + chosen;
    }
}
