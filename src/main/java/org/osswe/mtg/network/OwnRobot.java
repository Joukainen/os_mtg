package org.osswe.mtg.network;

import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import org.osswe.mtg.network.GameView.CardView;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A robot that plays the decks of one player as that player has told it to.
 *
 * @param key   names the files with what it has learned. It stays the same when the robot gets another name
 * @param name  begins with {@link Robots#NAME}
 * @param owner the only player who can teach it, see {@link RobotSchool}
 * @param decks it takes them in turn, beginning with the first
 */
record OwnRobot(String key, String name, String owner, List<Known> decks, List<Concept> drafting) {
    record Known(SharedDeck deck, DeckAdvice advice) {}

    /** Where the page shows what it knows about drafting, among the names of the decks. */
    static final String IN_A_DRAFT = "In a draft";
    static final String DRAFT_PLAN = "draft-plan";
    /** The same as {@code DraftPlan} does. */
    private static final Concept PLAN = new Concept(DRAFT_PLAN, "How it drafts and builds a deck", List.of(
            "Cards that make mana count for more, such as Llanowar Elves and Fellwar Stone.",
            "Control of the board counts for more: what destroys, damages or takes creatures.",
            "It looks for at least two cards that can win the game alone: large creatures, large flyers, or a Fireball.",
            "A card counts for more when it makes something it already has better, such as Howling Mine and Underworld Dreams. Pairs with cards it cannot play yet, such as Stasis and Channel, do not count.",
            "Animate Dead, Resurrection, All Hallow's Eve and Eureka count for more when it has something very large, and the other way around."), Set.of());

    /** Its picture, which the owner can use too; null if it has none of its own. */
    String avatar() { return key.equals("Robot-Proxy13") ? Profiles.SPELLSLINGER : null; }

    /** A robot without a plan for drafts. */
    OwnRobot(String key, String name, String owner, List<Known> decks) { this(key, name, owner, decks, List.of()); }

    private static final Pattern LINE = Pattern.compile("(\\d{1,2}) (.+)");

    /** Joukainen's own robot, which was called Proxy13 until 2026-12-27. The list of Dimir Parfait is in a file of its own, since it is not one of the decks that everybody can use. */
    static OwnRobot proxy13(Path dimir, List<SharedDeck> shared) {
        return new OwnRobot("Robot-Proxy13", Robots.NAME + "Spellslingerx13", "Joukainen", Stream.concat(Stream.of(new Known(read("Dimir Parfait", dimir), new DimirParfaitAdvice())),
                shared.stream().filter(deck -> deck.name().equals("Grixis Tempo Flying")).map(deck -> new Known(deck, new GrixisTempoAdvice()))).toList(), List.of(PLAN));
    }

    /** Lines such as {@code 4 Relic Barrier}, and the sideboard after the line {@code SIDEBOARD:}. */
    static SharedDeck read(String name, Path file) {
        Map<String, Integer> main = new HashMap<>(), sideboard = new HashMap<>(), reading = main;
        try {
            for (String line : Files.readAllLines(file)) {
                Matcher card = LINE.matcher(line.strip());
                if (line.strip().equalsIgnoreCase("SIDEBOARD:")) reading = sideboard;
                else if (card.matches()) reading.merge(card.group(2), Integer.valueOf(card.group(1)), Integer::sum);
                else if (!line.isBlank()) throw new IllegalArgumentException("Cannot read the line '" + line + "' in " + file);
            }
        } catch (IOException missing) {
            throw new IllegalArgumentException("Cannot read the deck in " + file, missing);
        }
        Map<String, Integer> side = Map.copyOf(sideboard);
        CardCatalog catalog = CardCatalog.load();
        List<Ruleset> rulesets = catalog.rulesets().stream().filter(ruleset -> isLegal(catalog, ruleset, main, side)).toList();
        if (rulesets.isEmpty()) DeckList.of(catalog, Ruleset.SWEDISH, main, side);
        return new SharedDeck(UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)), name, null, Map.copyOf(main), side, rulesets);
    }

    private static boolean isLegal(CardCatalog catalog, Ruleset ruleset, Map<String, Integer> main, Map<String, Integer> sideboard) {
        try {
            DeckList.of(catalog, ruleset, main, sideboard);
            return true;
        } catch (RuntimeException illegal) {
            return false;
        }
    }

    /** The same robot with more decks. */
    OwnRobot with(List<Known> more) { return new OwnRobot(key, name, owner, Stream.concat(decks.stream(), more.stream()).toList(), drafting); }

    /** It finds out from its own cards which deck it is playing. Empty when that is a deck from a draft. */
    Optional<Known> known(GameView view) {
        GameView.PlayerInfo me = view.players().getFirst();
        List<String> own = Stream.of(view.hand(), me.battlefield(), me.graveyard()).flatMap(List::stream).filter(card -> card.ownerId().equals(me.id())).map(CardView::name).toList();
        // A drafted deck has 40 cards, and the others at least 60.
        if (own.size() + me.librarySize() + me.exile().size() < 50) return Optional.empty();
        return decks.stream().filter(known -> own.stream().allMatch(name -> known.deck().main().containsKey(name) || known.deck().sideboard().containsKey(name)))
                .findFirst();
    }
}
