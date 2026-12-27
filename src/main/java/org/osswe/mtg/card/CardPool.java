package org.osswe.mtg.card;

import java.util.List;
import java.util.Set;

/**
 * The cards that a deck can be made of. Many cards are in both.
 *
 * <p>What a {@link Ruleset} bans is another matter: such a card is still in the pool.
 */
public enum CardPool {
    /** Everything in {@link CardCatalog#load}. */
    OLD_SCHOOL,
    /** The cards of the 29 sets on https://premodernmagic.com/rules that this game has. */
    PREMODERN;

    /** Read the first time somebody asks. */
    private static final class Lists {
        private static final Set<String> ONLY_PREMODERN = CardCatalog.namesOnlyInPremodern();
        private static final Set<String> IN_BOTH = CardCatalog.namesInBoth();
        private static final List<String> OLD_SCHOOL = CardCatalog.load().all().stream().map(CardDefinition::name).toList();
        private static final List<String> PREMODERN = java.util.stream.Stream.concat(ONLY_PREMODERN.stream(), IN_BOTH.stream()).sorted().toList();
    }

    /** Whether the card belongs here. A card that the files do not know, as in a test, is taken for an old one. */
    public boolean contains(String card) {
        return this == OLD_SCHOOL ? !Lists.ONLY_PREMODERN.contains(card) : Lists.ONLY_PREMODERN.contains(card) || Lists.IN_BOTH.contains(card);
    }

    /** The names of all the cards, in alphabetical order. */
    public List<String> names() { return this == OLD_SCHOOL ? Lists.OLD_SCHOOL : Lists.PREMODERN; }
}
