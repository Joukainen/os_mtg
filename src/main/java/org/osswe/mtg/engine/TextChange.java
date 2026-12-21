package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.game.*;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Text-changing effects (CR 612): Magical Hack for basic land types and Sleight of Mind for color words.
 *
 * <p>The object gets a definition with the words replaced in its rules text, type line and ability keys, but never in its
 * name (CR 612.2). The card remembers the changes and its unchanged definition as counters that begin with {@code note:text},
 * because a copy does not get the changes (CR 707.2). A spell takes them with it to the battlefield.
 */
final class TextChange {
    static final List<String> COLORS = List.of("white", "blue", "black", "red", "green");
    static final List<String> LANDS = List.of("Plains", "Island", "Swamp", "Mountain", "Forest");
    /** What {@code unique:} steps have after their name when their text has a word that can be changed, such as {@code fork_red}. */
    static final Pattern WORD_LAST = Pattern.compile("_(" + String.join("|", COLORS) + "|" + String.join("|", LANDS) + ")$");
    private static final String CHANGE = "note:text ", ORIGINAL = "note:text_of=", ARROW = " → ";

    private TextChange() {}

    static String letter(String color) { return "WUBRG".substring(COLORS.indexOf(color), COLORS.indexOf(color) + 1); }

    /** Every change the spell or permanent can get, such as {@code Island → Swamp}. Words it does not contain are left out. */
    static List<String> options(GameState state, UUID target, String effect) {
        UUID card = card(state, target);
        if (card == null) return List.of();
        CardDefinition now = Effects.definition(state, card);
        List<String> words = effect.equals("hack") ? LANDS : COLORS, options = new ArrayList<>();
        for (String from : words) {
            if (contains(now, from)) for (String to : words) if (!to.equals(from)) options.add(from + ARROW + to);
        }
        return options;
    }

    static GameState apply(GameState state, UUID target, String option) {
        UUID id = card(state, target);
        String from = option.split(ARROW)[0], to = option.split(ARROW)[1];
        CardInstance card = state.cardInstances().get(id);
        CardDefinition now = Effects.definition(state, id);
        List<String> earlier = changes(card);
        if (earlier.isEmpty()) card = card.withCounters(ORIGINAL + now.oracleId(), 1);
        card = card.withCounters(CHANGE + "%04d ".formatted(earlier.size()) + from + ">" + to, 1);
        // The effect that was chosen for a "choose one" spell is named by its key.
        List<StackObject> stack = state.stack().stream().map(object -> id.equals(Amounts.source(object)) && object.abilityKey() != null
                && object.abilityKey().startsWith(SpellAbility.PREFIX) ? object.withAbilityKey(key(object.abilityKey(), from, to)) : object).toList();
        return Zones.withStack(Zones.withCard(state, card), stack).withCopy(id, changed(now, from, to));
    }

    /** The definition without changed text, which is what a copy gets. */
    static CardDefinition original(GameState state, UUID id) {
        String original = StaticEffects.note(state.cardInstances().get(id), ORIGINAL);
        return original.isEmpty() ? Effects.definition(state, id) : state.cardDefinitions().get(UUID.fromString(original));
    }

    /** Changes the text again when a permanent has become a copy of something else. */
    static GameState again(GameState state, UUID id) {
        CardInstance card = state.cardInstances().get(id);
        if (changes(card).isEmpty()) return state;
        CardDefinition definition = Effects.definition(state, id);
        card = card.withCounters(ORIGINAL + StaticEffects.note(card, ORIGINAL), 0).withCounters(ORIGINAL + definition.oracleId(), 1);
        for (String change : changes(card)) definition = changed(definition, change.split(">")[0], change.split(">")[1]);
        return Zones.withCard(state, card).withCopy(id, definition);
    }

    private static List<String> changes(CardInstance card) {
        return card.counters().keySet().stream().filter(kind -> kind.startsWith(CHANGE)).sorted().map(kind -> kind.substring(CHANGE.length() + 5)).toList();
    }

    /** The card of a permanent, or of a spell that is named by its stack object. */
    private static UUID card(GameState state, UUID target) {
        return target == null || state.cardInstances().containsKey(target) ? target
                : state.stack().stream().filter(object -> object.objectId().equals(target)).map(Amounts::source).findFirst().orElse(null);
    }

    // Words

    private static Pattern word(String word) { return Pattern.compile("(?i)(?<![a-z])(non-?)?(" + word + ")(s?)(?=walk|home|(?![a-z]))"); }

    /** Whether the word is in the rules text or type line. Reminder text and the name of the card itself do not count. */
    static boolean contains(CardDefinition card, String word) {
        return word(word).matcher(card.typeLine()).find()
                || word(word).matcher(card.oracleText().replaceAll("\\([^)]*\\)", "").replace(card.name(), "~")).find();
    }

    static CardDefinition changed(CardDefinition card, String from, String to) {
        if (!contains(card, from)) return card;
        String type = text(card.typeLine(), from, to);
        String text = Arrays.stream(card.oracleText().split(Pattern.quote(card.name()), -1)).map(part -> text(part, from, to)).collect(Collectors.joining(card.name()));
        // The reminder text of a land says which mana its types give.
        if (card.isLand() && !type.equals(card.typeLine()) && text.startsWith("({T}: Add ")) {
            String mana = LANDS.stream().filter(type::contains).map(land -> "{" + "WUBRG".charAt(LANDS.indexOf(land)) + "}").collect(Collectors.joining(" or "));
            text = "({T}: Add " + mana + ".)" + text.substring(text.indexOf(')') + 1);
        }
        UUID id = UUID.nameUUIDFromBytes((from + " to " + to + " in " + card.oracleId()).getBytes(StandardCharsets.UTF_8));
        return new CardDefinition(id, card.name(), card.manaCost(), type, text, card.colors(), card.power(), card.toughness(),
                card.abilities().stream().map(key -> key(key, from, to)).collect(Collectors.toSet()));
    }

    private static String text(String text, String from, String to) {
        String changed = word(from).matcher(text).replaceAll(found -> {
            String word = Character.isUpperCase(found.group(2).charAt(0)) ? to.substring(0, 1).toUpperCase(Locale.ROOT) + to.substring(1) : to.toLowerCase(Locale.ROOT);
            return Matcher.quoteReplacement(Objects.requireNonNullElse(found.group(1), "") + word + (word.endsWith("s") ? "" : found.group(3)));
        });
        return changed.replaceAll("\\b([Aa]) (?=Island)", "$1n ").replaceAll("\\b([Aa])n (?=Plains|Swamp|Mountain|Forest)", "$1 ");
    }

    /** All five words, as an option for the player. The rules text then says "a color" or "a basic land type", which is not changed. */
    private static final List<String> ALL_WORDS = List.of(String.join("|", COLORS), String.join("|", LANDS), String.join("|", LANDS).toLowerCase(Locale.ROOT));

    static String key(String key, String from, String to) {
        String changed = key;
        for (int i = 0; i < ALL_WORDS.size(); i++) changed = changed.replace(ALL_WORDS.get(i), "\u0001" + i);
        for (boolean capital : new boolean[] {true, false}) {
            String old = capital ? from : from.toLowerCase(Locale.ROOT), next = capital ? to : to.toLowerCase(Locale.ROOT);
            changed = changed.replaceAll("(?<![A-Za-z])((?:non)?)" + old + "(?![A-Za-z])", "$1" + next);
            if (from.equals(from.toLowerCase(Locale.ROOT))) break;
        }
        if (COLORS.contains(from)) {
            // Where a key has the letter of a color, the rules text has its name. Mana symbols are never changed.
            String one = letter(from), other = letter(to);
            changed = changed.replaceAll("(protection_|color=|x_only:|mana_type:)" + one + "(?![A-Za-z])", "$1" + other)
                    .replaceAll("(create_token:[^:]+)", "$1~" + one + ">" + other);
        }
        for (int i = 0; i < ALL_WORDS.size(); i++) changed = changed.replace("\u0001" + i, ALL_WORDS.get(i));
        return changed;
    }

    /** A token whose maker says other colors, written after its name such as {@code Minor Demon~B>U}. */
    static CardDefinition token(CardDefinition printed, List<String> changes) {
        CardDefinition token = printed;
        for (String change : changes) {
            if (!token.colors().contains(change.substring(0, 1))) continue;
            Set<String> colors = new HashSet<>(token.colors());
            colors.remove(change.substring(0, 1));
            colors.add(change.substring(2));
            token = new CardDefinition(UUID.nameUUIDFromBytes((change + " in " + token.oracleId()).getBytes(StandardCharsets.UTF_8)), token.name(), token.manaCost(),
                    token.typeLine(), token.oracleText(), colors, token.power(), token.toughness(), token.abilities());
        }
        return token;
    }
}
