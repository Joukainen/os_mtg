package org.osswe.mtg.card;

import java.util.List;
import java.util.Set;

/**
 * The cards that a deck can be made of. Many cards are in both.
 *
 * <p>What a {@link Ruleset} bans is another matter: such a card is still in the pool.
 */
public enum CardPool {
    /** Everything in {@link CardCatalog#load} but Fallen Empires. */
    OLD_SCHOOL,
    /** The cards of the 29 sets on https://premodernmagic.com/rules that this game has. */
    PREMODERN,
    /** The cards of Old School and those of Fallen Empires, which all the rules for Old School but the Swedish allow. It is the last one, because games remember a pool by its place. */
    WITH_FALLEN_EMPIRES;

    /** Read the first time somebody asks. */
    private static final class Lists {
        private static final Set<String> ONLY_PREMODERN = CardCatalog.namesOnlyInPremodern();
        private static final Set<String> IN_BOTH = CardCatalog.namesInBoth();
        private static final Set<String> FALLEN_EMPIRES = CardCatalog.namesInFallenEmpires();
        private static final List<String> WITH_FALLEN_EMPIRES = CardCatalog.load().all().stream().map(CardDefinition::name).toList();
        private static final List<String> OLD_SCHOOL = WITH_FALLEN_EMPIRES.stream().filter(name -> !FALLEN_EMPIRES.contains(name)).toList();
        private static final List<String> PREMODERN = java.util.stream.Stream.concat(ONLY_PREMODERN.stream(), IN_BOTH.stream()).sorted().toList();
        private static final Set<String> LANDS = CardCatalog.load(true).all().stream().filter(CardDefinition::isLand).map(CardDefinition::name).collect(java.util.stream.Collectors.toUnmodifiableSet());
        private static final java.util.Map<CardPool, List<String>> SPELLS = java.util.Arrays.stream(values()).collect(java.util.stream.Collectors.toUnmodifiableMap(pool -> pool,
                pool -> pool.names().stream().filter(name -> !LANDS.contains(name)).toList()));
    }

    /** Whether the card belongs here. A card that the files do not know, as in a test, is taken for an old one. */
    public boolean contains(String card) {
        return switch (this) {
            case OLD_SCHOOL -> !Lists.ONLY_PREMODERN.contains(card) && !Lists.FALLEN_EMPIRES.contains(card);
            case WITH_FALLEN_EMPIRES -> !Lists.ONLY_PREMODERN.contains(card);
            case PREMODERN -> Lists.ONLY_PREMODERN.contains(card) || Lists.IN_BOTH.contains(card);
        };
    }

    /** The same without the lands, in alphabetical order. */
    public List<String> spells() { return Lists.SPELLS.get(this); }

    /** The names of all the cards, in alphabetical order. */
    public List<String> names() {
        return switch (this) {
            case OLD_SCHOOL -> Lists.OLD_SCHOOL;
            case WITH_FALLEN_EMPIRES -> Lists.WITH_FALLEN_EMPIRES;
            case PREMODERN -> Lists.PREMODERN;
        };
    }
}
