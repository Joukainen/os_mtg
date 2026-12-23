package org.osswe.mtg.card;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The rules that the players can agree on before a game: which cards are restricted, whether some of them cost points, and mana burn.
 * Every list was read card by card at its source on 2026-12-23.
 *
 * <p>All of them ban the seven ante cards, which {@link Deck#ONLY_FOR_ANTE} refuses. All but the Swedish rules also allow Fallen Empires,
 * which this game does not have yet. Chaos Orb and Falling Star are played by the house rule of this game in all of them.
 */
public enum Ruleset {
    /** The page has no date, and says that the list is reviewed after each World Championship. */
    SWEDISH("Swedish", "http://oldschool-mtg.blogspot.com/p/banrestriction.html", false, List.of("Mishra's Workshop", "Strip Mine"), Map.of(), 0),
    ATLANTIC("Atlantic", "https://sentineloldschoolmtg.com/atlantic-93-94/", true, List.of("Strip Mine"), Map.of(), 0),
    /** The page was last updated on 2019-09-07. */
    ETERNAL_CENTRAL("Eternal Central", "https://www.eternalcentral.com/9394rules/", true, List.of("Recall", "Time Vault"), Map.of(), 0),
    /** Version 1.1 of 2020-03-07. */
    PACIFIC("Pacific", "https://pacoldschool.com/rules/", true, List.of("Time Vault"), Map.of(), 0),
    /**
     * The Atlantic rules, and the points of 2026, which the page shows as a picture. The page does not say so in words, but a report there
     * has two points left after four Hymn to Tourach and four Mishra's Factory at one point each, so every copy costs points.
     */
    X_POINTS("X-points", "https://xpointoldschool.com/rules-points/", true, List.of("Strip Mine"), Map.ofEntries(
            Map.entry(6, List.of("Ancestral Recall")),
            Map.entry(4, List.of("Mind Twist")),
            Map.entry(3, List.of("Black Lotus", "Demonic Tutor", "Library of Alexandria")),
            Map.entry(2, List.of("Balance", "Braingeyser", "Hymn to Tourach", "Land Tax", "Mox Emerald", "Mox Jet", "Mox Pearl", "Mox Ruby", "Mox Sapphire",
                    "Sol Ring", "Time Walk", "Timetwister", "Wheel of Fortune")),
            Map.entry(1, List.of("Armageddon", "Mana Drain", "Maze of Ith", "Mishra's Factory", "Mishra's Workshop", "Moat", "Recall", "Regrowth", "The Abyss"))), 10);

    /** Restricted in all of them. */
    private static final Set<String> COMMON = Set.of("Ancestral Recall", "Balance", "Black Lotus", "Braingeyser", "Channel", "Chaos Orb", "Demonic Tutor",
            "Library of Alexandria", "Mana Drain", "Mind Twist", "Mox Emerald", "Mox Jet", "Mox Pearl", "Mox Ruby", "Mox Sapphire", "Regrowth", "Sol Ring",
            "Time Walk", "Timetwister", "Wheel of Fortune");

    private final String title;
    private final String source;
    private final boolean manaBurn;
    private final List<String> alsoRestricted;
    private final Map<String, Integer> points = new TreeMap<>();
    private final int maximumPoints;

    Ruleset(String title, String source, boolean manaBurn, List<String> alsoRestricted, Map<Integer, List<String>> points, int maximumPoints) {
        this.title = title;
        this.source = source;
        this.manaBurn = manaBurn;
        this.alsoRestricted = alsoRestricted;
        this.maximumPoints = maximumPoints;
        points.forEach((each, cards) -> cards.forEach(card -> this.points.put(card, each)));
    }

    /** The name that players know. */
    public String title() { return title; }

    public String source() { return source; }

    /** Whether a player loses 1 life for each mana that is unspent when a step or phase ends. */
    public boolean manaBurn() { return manaBurn; }

    /** The cards that a deck and its sideboard may have one of, together. */
    public Set<String> restricted() {
        Set<String> all = new TreeSet<>(COMMON);
        all.addAll(alsoRestricted);
        return all;
    }

    /** What each copy of a card costs. Empty for rules without points. */
    public Map<String, Integer> points() { return new TreeMap<>(points); }

    /** How many points the deck and the sideboard may cost together. */
    public int maximumPoints() { return maximumPoints; }

    int copiesAllowed(String card) {
        // The Pacific rules have an old wording for this card: "A deck can have any number of cards named Plague Rats."
        if (this == PACIFIC && card.equals("Plague Rats")) return Integer.MAX_VALUE;
        return COMMON.contains(card) || alsoRestricted.contains(card) ? 1 : Deck.MAXIMUM_COPIES;
    }

    /** What these cards cost. */
    public int pointsOf(Map<String, Integer> cards) {
        return cards.entrySet().stream().mapToInt(card -> points.getOrDefault(card.getKey(), 0) * card.getValue()).sum();
    }
}
