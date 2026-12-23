package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.Deck;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/** The cards that are drafted. There is one of each, so that every card can be picked by one player only. */
public record Cube(List<CardDefinition> cards) {
    /** The nine cards that are usually called power. */
    public static final Set<String> POWER = Set.of("Black Lotus", "Mox Pearl", "Mox Sapphire", "Mox Jet", "Mox Ruby", "Mox Emerald",
            "Ancestral Recall", "Time Walk", "Timetwister");

    /** In the order of the colors: white, blue, black, red and green. */
    public static final List<String> BASIC_LANDS = List.of("Plains", "Island", "Swamp", "Mountain", "Forest");

    public Cube {
        cards = List.copyOf(cards);
        Set<String> names = new HashSet<>();
        for (CardDefinition card : cards) {
            if (!names.add(card.name())) throw new IllegalArgumentException(card.name() + " is in the cube twice");
            if (isBasicLand(card)) throw new IllegalArgumentException("Everybody gets as many " + card.name() + " as they want after the draft");
            if (card.abilities().contains(Deck.ONLY_FOR_ANTE)) throw new IllegalArgumentException(card.name() + " can only be played for ante");
        }
    }

    /** A cube of these cards, by name. */
    public static Cube of(CardCatalog catalog, Collection<String> names) {
        return new Cube(names.stream().map(name -> catalog.find(name).orElseThrow(() -> new IllegalArgumentException("Unknown card: " + name))).toList());
    }

    /** Every card that can be played, until there is a list of chosen ones. */
    public static Cube ofAll(CardCatalog catalog, boolean withPower) {
        return new Cube(catalog.all().stream().filter(card -> !isBasicLand(card) && !card.abilities().contains(Deck.ONLY_FOR_ANTE))
                .filter(card -> withPower || !POWER.contains(card.name())).toList());
    }

    /** What a place in a pack is for. */
    private enum Slot { RARE, UNCOMMON, COMMON, LAND }

    /**
     * Shuffles the cards and makes packs of them, which are like the packs in a shop: two rares lie first, then uncommons and
     * commons, twice as many of the last, and one land that is not basic lies last. With 15 cards there are 2, 4, 8 and 1.
     * If the cube runs out of one kind, the place is filled with the kind it has the most of.
     */
    List<List<CardDefinition>> packs(int packs, int size, RandomGenerator random) {
        if (cards.size() < packs * size) throw new IllegalArgumentException("The cube has " + cards.size() + " cards; this draft needs " + packs * size);
        List<CardDefinition> shuffled = new ArrayList<>(cards);
        Collections.shuffle(shuffled, java.util.Random.from(random));
        Map<Slot, Deque<CardDefinition>> left = new EnumMap<>(Slot.class);
        for (Slot slot : Slot.values()) left.put(slot, new ArrayDeque<>());
        for (CardDefinition card : shuffled) left.get(card.isLand() ? Slot.LAND : Slot.valueOf(Rarity.of(card).name())).add(card);

        int rares = Math.min(2, size), lands = size > 3 ? 1 : 0, uncommons = (size - rares - lands) / 3;
        List<Slot> slots = new ArrayList<>(Collections.nCopies(rares, Slot.RARE));
        slots.addAll(Collections.nCopies(uncommons, Slot.UNCOMMON));
        slots.addAll(Collections.nCopies(size - rares - lands - uncommons, Slot.COMMON));
        slots.addAll(Collections.nCopies(lands, Slot.LAND));
        List<List<CardDefinition>> made = new ArrayList<>();
        for (int pack = 0; pack < packs; pack++) {
            made.add(slots.stream().map(slot -> left.get(slot).isEmpty() ? left.values().stream().max(Comparator.comparingInt(Deque::size)).orElseThrow().remove()
                    : left.get(slot).remove()).toList());
        }
        return made;
    }

    static boolean isBasicLand(CardDefinition card) { return card.typeLine().startsWith("Basic Land"); }
}
