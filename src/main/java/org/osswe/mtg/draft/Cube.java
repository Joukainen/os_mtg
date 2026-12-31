package org.osswe.mtg.draft;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.CardPool;
import org.osswe.mtg.card.Deck;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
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
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The cards that are drafted. There is one of each, so that every card can be picked by one player only.
 *
 * @param byRarity whether the packs are like those in a shop. Otherwise somebody has chosen the cards, and each of them is as likely as the others
 */
public record Cube(List<CardDefinition> cards, boolean byRarity) {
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
            if (!CardPool.OLD_SCHOOL.contains(card.name())) throw new IllegalArgumentException(card.name() + " is not an Old School card");
        }
    }

    public Cube(List<CardDefinition> cards) { this(cards, true); }

    /** A cube of these cards, by name. */
    public static Cube of(CardCatalog catalog, Collection<String> names) {
        return new Cube(names.stream().map(name -> catalog.find(name).orElseThrow(() -> new IllegalArgumentException("Unknown card: " + name))).toList());
    }

    /** A cube that somebody has made. */
    public static Cube chosen(CardCatalog catalog, Collection<String> names) { return new Cube(of(catalog, names).cards(), false); }

    /** Every Old School card that can be played, until there is a list of chosen ones. */
    public static Cube ofAll(CardCatalog catalog, boolean withPower) {
        return new Cube(catalog.all().stream().filter(card -> !isBasicLand(card) && !card.abilities().contains(Deck.ONLY_FOR_ANTE))
                .filter(card -> CardPool.OLD_SCHOOL.contains(card.name()) && (withPower || !POWER.contains(card.name()))).toList());
    }

    /** What a place in a pack is for. */
    private enum Slot { STRONG, RARE, UNCOMMON, COMMON, STRONG_LAND, LAND }

    private record StrongCards(String about, String playedSource, List<String> played, String cubeSource, List<String> cube,
                               String proposedSource, List<String> proposed) {}

    /** The cards that are more common in strong packs, from {@code /cards/strong-cards.json}, which also says why each is there. */
    public static final Set<String> STRONG = strongCards();

    private static Set<String> strongCards() {
        try (InputStream file = Cube.class.getResourceAsStream("/cards/strong-cards.json")) {
            if (file == null) throw new IllegalStateException("strong-cards.json is missing");
            StrongCards read = JsonMapper.builder().build().readValue(file, StrongCards.class);
            return Stream.of(read.played(), read.cube(), read.proposed()).flatMap(List::stream).collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Shuffles the cards and makes packs of them, which are like the packs in a shop: two rares lie first, then uncommons and
     * commons, twice as many of the last, and one land that is not basic lies last. With 15 cards there are 2, 4, 8 and 1.
     * Strong packs have four {@linkplain #STRONG strong cards} instead of the rares, and a strong land as long as there are any;
     * with 15 cards there are 4, 3, 7 and 1. If the cube runs out of one kind, the place is filled with the kind it has the most of.
     * The cards of a cube that is not made {@linkplain #byRarity by rarity} are only shuffled and dealt.
     */
    List<List<CardDefinition>> packs(int packs, int size, boolean strong, RandomGenerator random) {
        if (cards.size() < packs * size) throw new IllegalArgumentException("The cube has " + cards.size() + " cards; this draft needs " + packs * size);
        List<CardDefinition> shuffled = new ArrayList<>(cards);
        Collections.shuffle(shuffled, java.util.Random.from(random));
        if (!byRarity) return java.util.stream.IntStream.range(0, packs).mapToObj(pack -> List.copyOf(shuffled.subList(pack * size, (pack + 1) * size))).toList();
        Map<Slot, Deque<CardDefinition>> left = new EnumMap<>(Slot.class);
        for (Slot slot : Slot.values()) left.put(slot, new ArrayDeque<>());
        for (CardDefinition card : shuffled) left.get(slotFor(card, strong)).add(card);

        int best = Math.min(strong ? 4 : 2, size), lands = size > best + 1 ? 1 : 0, uncommons = (size - best - lands) / 3;
        List<Slot> slots = new ArrayList<>(Collections.nCopies(best, strong ? Slot.STRONG : Slot.RARE));
        slots.addAll(Collections.nCopies(uncommons, Slot.UNCOMMON));
        slots.addAll(Collections.nCopies(size - best - lands - uncommons, Slot.COMMON));
        slots.addAll(Collections.nCopies(lands, strong ? Slot.STRONG_LAND : Slot.LAND));
        List<List<CardDefinition>> made = new ArrayList<>();
        for (int pack = 0; pack < packs; pack++) {
            made.add(slots.stream().map(slot -> {
                if (slot == Slot.STRONG_LAND && left.get(slot).isEmpty()) slot = Slot.LAND;
                Deque<CardDefinition> cards = left.get(slot);
                return (cards.isEmpty() ? left.values().stream().max(Comparator.comparingInt(Deque::size)).orElseThrow() : cards).remove();
            }).toList());
        }
        return made;
    }

    private static Slot slotFor(CardDefinition card, boolean strong) {
        boolean chosen = strong && STRONG.contains(card.name());
        if (card.isLand()) return chosen ? Slot.STRONG_LAND : Slot.LAND;
        return chosen ? Slot.STRONG : Slot.valueOf(Rarity.of(card).name());
    }

    static boolean isBasicLand(CardDefinition card) { return card.typeLine().startsWith("Basic Land"); }
}
