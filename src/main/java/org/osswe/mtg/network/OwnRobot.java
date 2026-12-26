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
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A robot that plays the decks of one player as that player has told it to.
 *
 * @param owner the only player who can teach it, see {@link RobotSchool}
 * @param name  begins with {@link Robots#NAME}
 * @param decks it takes them in turn, beginning with the first
 */
record OwnRobot(String name, String owner, List<Known> decks) {
    record Known(SharedDeck deck, DeckAdvice advice) {}

    private static final Pattern LINE = Pattern.compile("(\\d{1,2}) (.+)");

    /** Joukainen's own robot. The list of Dimir Parfait is in a file of its own, since it is not one of the decks that everybody can use. */
    static OwnRobot proxy13(Path dimir, List<SharedDeck> shared) {
        return new OwnRobot(Robots.NAME + "Proxy13", "Joukainen", Stream.concat(Stream.of(new Known(read("Dimir Parfait", dimir), new DimirParfaitAdvice())),
                shared.stream().filter(deck -> deck.name().equals("Grixis Tempo Flying")).map(deck -> new Known(deck, new GrixisTempoAdvice()))).toList());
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
        List<Ruleset> rulesets = Stream.of(Ruleset.values()).filter(ruleset -> isLegal(catalog, ruleset, main, side)).toList();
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

    /** Which of its decks the most of these cards are in, if that is at least two thirds of them. Then it is played by the same concepts. */
    Optional<Known> alike(Map<String, Integer> main) {
        int size = main.values().stream().mapToInt(Integer::intValue).sum();
        java.util.function.ToIntFunction<Known> shared = known -> main.entrySet().stream().mapToInt(card -> Math.min(card.getValue(), known.deck().main().getOrDefault(card.getKey(), 0))).sum();
        return decks.stream().max(java.util.Comparator.comparingInt(shared)).filter(known -> 3 * shared.applyAsInt(known) >= 2 * size);
    }

    /** The same robot with more decks. */
    OwnRobot with(List<Known> more) { return new OwnRobot(name, owner, Stream.concat(decks.stream(), more.stream()).toList()); }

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
