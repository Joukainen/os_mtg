package org.osswe.mtg.engine;

import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Numbers that a spell or ability works out while it resolves.
 *
 * <p>An amount is a number or one of these:
 * <ul>
 * <li>{@code X}, the chosen value
 * <li>{@code mv}, {@code power} and {@code toughness} of the target, or of the event if there is no target, with
 *     {@code this_} in front for the source
 * <li>{@code hand} or {@code library}, the cards of the player the step is about; {@code life} for their life
 * <li>{@code count=<filter>}, the permanents that match, where "you" is the controller
 * <li>{@code theirs=<filter>}, the same where "you" is the player the step is about
 * <li>{@code grave=<filter>}, matching cards in the controller's graveyard
 * <li>{@code graves=<filter>}, matching cards in every graveyard, and {@code chosen=<filter>}, matching ones among the cards that were chosen
 * <li>{@code my_dead}, the cards that went from the battlefield to the controller's graveyard this turn as creatures, and {@code directly_above}, 1 if
 *     the card that lies on the source in the graveyard is a creature card, and otherwise 0
 * <li>{@code counters=<kind>} on the source, or {@code target_counters=<kind>} on the target
 * <li>{@code fact=<key>}, the total of what the player the step is about has had happen this turn
 * <li>{@code hand=<filter>}, only the matching cards, and {@code opponent_life}
 * <li>{@code died}, how many creatures died this turn, and {@code uses}, how often this ability has been activated this turn
 * <li>{@code damage_from=<filter>}, the damage dealt to the source this turn by matching sources
 * <li>{@code least_power}, the least power among creatures
 * <li>any other word is a number that the object remembers
 * </ul>
 * <li>{@code above}, how many creature cards lie above the source in its owner's graveyard, {@code fours}, a quarter of the
 *     player's life, and {@code against_you=<color>} for Nameless Race
 * They can be combined as {@code 3+<amount>}, {@code 2*<amount>}, {@code 4-<amount>}, {@code <amount>-1}, {@code <amount>%2} for
 * half of it rounded down, and {@code <amount>%2up}.
 */
final class Amounts {
    /** Numbers that are zero until something sets them. */
    private static final Set<String> FROM_ZERO = Set.of("yes", "chosen", "destroyed", "moved", "dealt", "paid_power", "paid_thrull", "noted", "noted_mv", "aura", "moves",
            "price", "able", "left", "took", "number", "option");

    private Amounts() {}

    /** @param target what the step is about; may be null  @param player the player the step is about */
    static int value(String text, GameState state, DerivedGameState derived, StackObject object, UUID target, PlayerId player) {
        if (text.isEmpty()) return 1;
        if (text.matches("-?\\d+")) return Integer.parseInt(text);
        if (text.endsWith("%2up")) return Math.ceilDiv(value(text.substring(0, text.length() - 4), state, derived, object, target, player), 2);
        if (text.endsWith("%2")) return Math.floorDiv(value(text.substring(0, text.length() - 2), state, derived, object, target, player), 2);
        if (text.matches("[a-zX_]+-\\d+")) {
            int minus = text.indexOf('-');
            return value(text.substring(0, minus), state, derived, object, target, player) - Integer.parseInt(text.substring(minus + 1));
        }
        if (text.matches("[a-zX_]+-[a-zX_]+")) {
            int minus = text.indexOf('-');
            return value(text.substring(0, minus), state, derived, object, target, player) - value(text.substring(minus + 1), state, derived, object, target, player);
        }
        if (text.matches("\\d+[-+*].+")) {
            int at = text.replaceAll("^(\\d+).*", "$1").length();
            int first = Integer.parseInt(text.substring(0, at));
            int second = value(text.substring(at + 1), state, derived, object, target, player);
            return switch (text.charAt(at)) {
                case '+' -> first + second;
                case '-' -> first - second;
                default -> first * second;
            };
        }
        int equals = text.indexOf('=');
        String word = equals < 0 ? text : text.substring(0, equals), rest = equals < 0 ? "" : text.substring(equals + 1);
        UUID source = source(object);
        UUID subject = target != null ? target : object.memory().event() != null ? object.memory().event().targetId() : null;
        return switch (word) {
            case "X" -> object.chosenX();
            case "mv" -> manaValue(state, derived, subject);
            case "power" -> number(characteristics(state, derived, subject).power());
            case "toughness" -> number(characteristics(state, derived, subject).toughness());
            case "this_mv" -> manaValue(state, derived, source);
            case "this_power" -> number(characteristics(state, derived, source).power());
            case "this_toughness" -> number(characteristics(state, derived, source).toughness());
            case "hand" -> (int) state.players().get(player).hand().stream().filter(id -> rest.isEmpty()
                    || Targets.matches(rest, player, source, state, id, derived.characteristics(id))).count();
            case "opponent_life" -> state.players().get(Effects.opponentOf(state, player)).lifeTotal();
            case "above" -> {
                List<UUID> graveyard = state.players().get(state.cardInstances().get(source).ownerId()).graveyard();
                yield (int) graveyard.stream().skip(graveyard.indexOf(source) + 1L).filter(id -> derived.characteristics(id).isCreature()).count();
            }
            case "fours" -> Math.max(0, state.players().get(player).lifeTotal()) / 4;
            // "You may pay any amount of life", so no more than there is.
            case "against_you" -> Math.min(Math.max(0, state.players().get(player).lifeTotal()), Targets.all(rest + " nontoken opponent_controls", player, source, state, derived).size() + (int) state.players()
                    .get(Effects.opponentOf(state, player)).graveyard().stream().filter(id -> derived.characteristics(id).colors().contains(TextChange.letter(rest))).count());
            case "died" -> state.scheduled().facts("died").size();
            case "uses" -> (int) state.scheduled().facts("activated " + object.abilityKey()).stream().filter(fact -> object.source().object().equals(fact.card())).count();
            case "damage_from" -> state.scheduled().facts("damage").stream().filter(fact -> source.equals(fact.target())
                    && Targets.matches(rest, object.controllerId(), source, state, fact.card().instanceId(), characteristics(state, derived, fact.card().instanceId())))
                    .mapToInt(Scheduled.Fact::amount).sum();
            case "least_power" -> state.players().values().stream().flatMap(owner -> owner.battlefield().stream()).map(derived::characteristics)
                    .filter(DerivedCharacteristics::isCreature).mapToInt(c -> number(c.power())).min().orElse(0);
            // About what a player can pay: the mana in the pool, and the most that each untapped permanent makes. It is only a limit for the question.
            case "payable" -> state.players().get(player).manaPool().total() + state.players().get(player).battlefield().stream().filter(id -> !state.cardInstances().get(id).tapped())
                    .mapToInt(id -> ManaAbility.of(derived.characteristics(id)).stream().mapToInt(ability -> ability.mana().length()).max().orElse(0)).sum()
                    // Some make mana for what is on the battlefield, or add to what lands make.
                    + (int) state.players().values().stream().flatMap(owner -> owner.battlefield().stream()).filter(id -> derived.characteristics(id).abilities().stream().anyMatch(key -> key.contains("add_mana")))
                            .mapToLong(id -> state.players().values().stream().mapToInt(owner -> owner.battlefield().size()).sum()).sum();
            case "library" -> state.players().get(player).library().size();
            case "life" -> state.players().get(player).lifeTotal();
            case "count" -> Targets.all(rest, object.controllerId(), source, state, derived).size();
            case "theirs" -> Targets.all(rest, player, source, state, derived).size();
            case "grave" -> (int) state.players().get(object.controllerId()).graveyard().stream()
                    .filter(id -> Targets.matches(rest, object.controllerId(), source, state, id, derived.characteristics(id))).count();
            case "graves" -> (int) state.players().values().stream().flatMap(owner -> owner.graveyard().stream())
                    .filter(id -> Targets.matches(rest, object.controllerId(), source, state, id, derived.characteristics(id))).count();
            case "my_dead" -> (int) state.scheduled().facts("died").stream().map(fact -> state.cardInstances().get(fact.card().instanceId()))
                    .filter(card -> card != null && !card.token() && card.ownerId().equals(object.controllerId())).count();
            case "directly_above" -> {
                List<UUID> graveyard = state.players().get(state.cardInstances().get(source).ownerId()).graveyard();
                int above = graveyard.indexOf(source) + 1;
                yield above > 0 && above < graveyard.size() && derived.characteristics(graveyard.get(above)).isCreature() ? 1 : 0;
            }
            case "counters" -> counters(state, source, rest);
            case "target_counters" -> counters(state, subject, rest);
            case "fact" -> state.scheduled().facts(rest).stream().filter(fact -> fact.player().equals(player)).mapToInt(Scheduled.Fact::amount).sum();
            case "chosen" -> rest.isEmpty() ? object.memory().numbers().getOrDefault("chosen", 0) : (int) object.memory().chosen().stream()
                    .filter(id -> state.cardInstances().containsKey(id) && Targets.matches(rest, object.controllerId(), source, state, id, derived.characteristics(id))).count();
            default -> {
                Integer remembered = object.memory().numbers().get(word);
                if (remembered == null && FROM_ZERO.contains(word)) yield 0;
                if (remembered == null) throw new IllegalStateException("Unknown amount: " + text);
                yield remembered;
            }
        };
    }

    /**
     * Whether a condition holds: {@code yes}, {@code no}, {@code any=<filter>} or {@code none=<filter>} for the battlefield,
     * {@code this=<filter>} for the source, {@code target=<filter>} for the target, or a comparison of two amounts
     * such as {@code hand>4}. {@code !} in front negates it, and all parts with a comma between them must hold.
     * {@code your_turn} asks whose turn it is, and {@code present} whether the source is still there. {@code enchanted=<filter>} is
     * about what the source is attached to, {@code chosen=<filter>} about what was chosen, {@code by_opponent} about the player of
     * the event, and {@code shares_color} asks whether the spell shares a color with a creature the controller has. {@code ~} in
     * front of a trigger's condition says that it is not checked again when the ability resolves. {@code noted_player} asks
     * whether it is the turn of the player that the source remembers, and {@code new_since_upkeep} whether the source has come under
     * its controller's control since the beginning of their last upkeep.
     */
    static boolean holds(String text, GameState state, DerivedGameState derived, StackObject object, UUID target, PlayerId player) {
        String condition = text.startsWith("~") ? text.substring(1) : text;
        if (condition.isEmpty()) return true;
        if (condition.contains(",")) {
            for (String part : condition.split(",")) if (!holds(part, state, derived, object, target, player)) return false;
            return true;
        }
        if (condition.startsWith("!")) return !holds(condition.substring(1), state, derived, object, target, player);
        if (condition.equals("yes") || condition.equals("no")) {
            return object.memory().numbers().getOrDefault("yes", 0) == (condition.equals("yes") ? 1 : 0);
        }
        // The spell that became the source was cast when a sorcery could not have been.
        if (condition.equals("cast_late")) return object.source() != null && state.scheduled().facts("cast_late").stream()
                .anyMatch(fact -> new CardObjectReference(fact.card().instanceId(), fact.card().zoneChangeCount() + 1).equals(object.source().object()));
        if (condition.equals("kicked")) return Casting.of(object).isKicked();
        if (condition.equals("by_opponent")) return !object.controllerId().equals(player);
        if (condition.equals("shares_color")) return sharesColor(state, derived, object);
        if (condition.equals("noted_player")) return state.cardInstances().get(source(object)).counters("note:player=" + state.activePlayerId().value()) > 0;
        if (condition.equals("new_since_upkeep")) {
            long since = state.cardInstances().get(source(object)).battlefieldTimestamp();
            return state.scheduled().facts(TriggeredAbilities.LAST_UPKEEP).stream().noneMatch(fact -> fact.player().equals(object.controllerId()) && since <= fact.amount());
        }
        if (condition.equals("your_turn")) return state.activePlayerId().equals(object.controllerId());
        UUID source = source(object);
        if (condition.equals("present")) return state.cardInstances().get(source) != null && state.cardInstances().get(source).matches(object.source().object());
        for (String word : new String[] {"any=", "none=", "this=", "target=", "enchanted=", "chosen="}) {
            if (!condition.startsWith(word)) continue;
            String filter = Effects.fill(condition.substring(word.length()), state, derived, object);
            if (word.equals("any=")) return !Targets.all(filter, object.controllerId(), source, state, derived).isEmpty();
            if (word.equals("none=")) return Targets.all(filter, object.controllerId(), source, state, derived).isEmpty();
            CardInstance aura = state.cardInstances().get(source);
            UUID id = word.equals("this=") ? source : word.equals("chosen=") ? object.memory().chosen().stream().findFirst().orElse(null)
                    : word.equals("enchanted=") ? aura == null || aura.attachedTo() == null ? null : aura.attachedTo().instanceId() : target != null ? target : object.memory().event() == null ? null : object.memory().event().targetId();
            if (id == null) return false;
            UUID on = id;
            // A spell is described by its card.
            StackObject spell = state.stack().stream().filter(one -> one.objectId().equals(on) && source(one) != null).findFirst().orElse(null);
            if (spell != null) return Targets.matches(filter, object.controllerId(), source, state, source(spell), derived.characteristics(source(spell)));
            CardInstance card = state.cardInstances().get(id);
            if (card == null || word.equals("this=") && !card.matches(object.source().object())) return false;
            return Targets.matches(filter, object.controllerId(), source, state, id, derived.characteristics(id));
        }
        String[] sides = condition.split("[<>]=?", 2);
        if (sides.length != 2) throw new IllegalStateException("Unknown condition: " + condition);
        int left = value(sides[0], state, derived, object, target, player), right = value(sides[1], state, derived, object, target, player);
        boolean equal = condition.contains(">=") || condition.contains("<=");
        return left == right ? equal : condition.contains(">") == left > right;
    }

    private static boolean sharesColor(GameState state, DerivedGameState derived, StackObject trigger) {
        return state.stack().stream().filter(object -> object.objectId().equals(trigger.memory().event().targetId()) && source(object) != null).findFirst()
                .filter(spell -> state.players().get(trigger.controllerId()).battlefield().stream().map(derived::characteristics)
                        .anyMatch(c -> c.isCreature() && c.colors().stream().anyMatch(derived.characteristics(source(spell)).colors()::contains))).isPresent();
    }

    /** A mana cost, where {@code {<amount>}} is replaced by that much generic mana and {@code <n>*{G}} repeats a symbol. */
    static ManaCost cost(String text, GameState state, DerivedGameState derived, StackObject object, UUID target, PlayerId player) {
        // Flash: "its mana cost reduced by {2}."
        if (text.equals("chosen_less_2")) {
            ManaCost all = derived.characteristics(object.memory().chosen().getFirst()).manaCost();
            return new ManaCost(Math.max(0, all.generic() - 2), all.white(), all.blue(), all.black(), all.red(), all.green(), all.colorless(), 0);
        }
        if (text.equals("madness")) return Madness.cost(state, derived, object);
        if (text.contains("*{")) {
            int at = text.indexOf("*{");
            return ManaCost.parse(text.substring(at + 1).repeat(Math.max(0, value(text.substring(0, at), state, derived, object, target, player))));
        }
        if (text.startsWith("{") && text.indexOf('}') == text.length() - 1 && !text.matches("\\{(\\d+|[WUBRGC])}")) {
            return new ManaCost(Math.max(0, value(text.substring(1, text.length() - 1), state, derived, object, target, player)), 0, 0, 0, 0, 0, 0, 0);
        }
        return ManaCost.parse(text);
    }

    /** The characteristics now, or as they were last seen if the object has left the battlefield (CR 608.2h). */
    static DerivedCharacteristics characteristics(GameState state, DerivedGameState derived, UUID id) {
        CardInstance card = state.cardInstances().get(id);
        Scheduled.LastSeen seen = state.scheduled().lastSeen(id);
        if (seen != null && (card == null || card.zone() != Zone.BATTLEFIELD && card.zone() != Zone.STACK)) return seen.characteristics();
        DerivedCharacteristics now = derived.characteristics(id);
        return now != null || card != null ? now : GONE;
    }

    /** A copy of a spell that has ceased to exist. */
    private static final DerivedCharacteristics GONE = new DerivedCharacteristics(new PlayerId(new UUID(0, 0)), "", ManaCost.zero(), Set.of(), Set.of(), Set.of(),
            Set.of(), Set.of(), null, null, "");

    /** The card that a spell is, or whose ability it is. */
    static UUID source(StackObject object) {
        return object.cardInstanceId() != null ? object.cardInstanceId() : object.sourceCardInstanceId();
    }

    private static int manaValue(GameState state, DerivedGameState derived, UUID id) {
        StackObject spell = state.stack().stream().filter(object -> object.objectId().equals(id)).findFirst().orElse(null);
        if (spell == null) return characteristics(state, derived, id).manaCost().manaValue();
        return derived.characteristics(source(spell)).manaCost().manaValueOnStack(spell.chosenX());
    }

    private static int counters(GameState state, UUID id, String kind) {
        CardInstance card = state.cardInstances().get(id);
        if (card != null && (card.zone() == Zone.BATTLEFIELD || card.zone() == Zone.EXILE && card.counters(kind) > 0)) return card.counters(kind);
        Scheduled.LastSeen seen = state.scheduled().lastSeen(id);
        return (seen == null ? Map.<String, Integer>of() : seen.card().counters()).getOrDefault(kind, 0);
    }

    private static int number(Integer value) { return value == null ? 0 : value; }
}
