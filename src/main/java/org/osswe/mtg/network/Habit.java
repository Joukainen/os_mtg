package org.osswe.mtg.network;

import java.util.List;
import java.util.stream.Stream;

/** What the owner of a robot can set for each of its decks. Without a choice, it is {@link Way#USUAL}, which leaves it to the concepts and the rules of thumb. */
enum Habit {
    START("When it may choose", null, "It plays first", "It draws first"),
    HANDS("Opening hands", "Keeps almost everything", "Keeps a hand with mana", "Only keeps good hands"),
    ATTACKS("Attacks", "Careful", "Normal", "Bold"),
    BLOCKS("Blocks", "Only when it must", "When it gains by it", "Every trade it can get"),
    DAMAGE("Damage spells", "Saved for creatures", "As it was built", "Always at the player"),
    COUNTERS("Counterspells", "Only for spells that cost three or more", "As it was built", null),
    PACE("Pace", "Slow", "Normal", "Quick");

    enum Way { LESS, USUAL, MORE }

    record Choice(Way way, String text) {}

    private final String title, less, usual, more;

    Habit(String title, String less, String usual, String more) {
        this.title = title;
        this.less = less;
        this.usual = usual;
        this.more = more;
    }

    String title() { return title; }

    /** In words, for the owner. */
    List<Choice> choices() { return Stream.of(new Choice(Way.LESS, less), new Choice(Way.USUAL, usual), new Choice(Way.MORE, more)).filter(choice -> choice.text() != null).toList(); }
}
