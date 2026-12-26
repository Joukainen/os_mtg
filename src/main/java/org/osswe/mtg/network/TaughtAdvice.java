package org.osswe.mtg.network;

import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.PlayerStopPreferences;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.DecisionView;
import org.osswe.mtg.network.Lesson.Act;
import org.osswe.mtg.network.Lesson.Deed;
import org.osswe.mtg.network.Lesson.Verdict;
import org.osswe.mtg.network.PlayerDecision.Action;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The advice for a deck, corrected by what the owner has taught the robot since. The newest lesson counts the most, and a lesson not to do something
 * is stronger than one to do it. The lessons are read again for every decision, so a new one is followed at once.
 *
 * @param lessons the newest first
 * @param off     the ids of the concepts that the owner has turned off
 * @param ways    what the owner has set for this deck; without those that are as usual
 */
record TaughtAdvice(DeckAdvice deck, Supplier<List<Lesson>> lessons, Supplier<Set<String>> off, Supplier<Map<Habit, Habit.Way>> ways) implements DeckAdvice {
    private static final int LARGE = 3;

    TaughtAdvice(DeckAdvice deck, Supplier<List<Lesson>> lessons, Supplier<Set<String>> off) { this(deck, lessons, off, Map::of); }

    @Override
    public Habit.Way way(Habit habit) { return ways.get().getOrDefault(habit, Habit.Way.USUAL); }

    private boolean isOff(Predicate<Concept> which) {
        Set<String> turnedOff = off.get();
        return !turnedOff.isEmpty() && deck.concepts().stream().anyMatch(concept -> turnedOff.contains(concept.id()) && which.test(concept));
    }

    @Override
    public List<Concept> concepts() { return deck.concepts(); }

    private Stream<Lesson> that(RobotPlayer robot, Verdict verdict) { return lessons.get().stream().filter(lesson -> lesson.verdict() == verdict && lesson.applies(robot)); }

    @Override
    public Optional<LegalAction> allowed(RobotPlayer robot, LegalAction action) {
        CardView card = robot.card(action.cardId());
        if (way(Habit.COUNTERS) == Habit.Way.LESS && card != null && RobotPlayer.isCounterspell(action, card)) {
            boolean large = robot.view.stack().stream().anyMatch(object -> action.targets().contains(object.id()) && object.card() != null && isLarge(object.card()));
            if (!large) return Optional.empty();
        }
        List<Deed> forbidden = that(robot, Verdict.DONT).map(Lesson::deed).filter(deed -> deed.fits(action, card)).toList();
        if (forbidden.stream().anyMatch(deed -> deed.target() == null)) return Optional.empty();
        if (forbidden.isEmpty()) return Optional.of(action);
        List<UUID> left = action.targets().stream().filter(target -> forbidden.stream().noneMatch(deed -> isAt(robot, deed, target))).toList();
        return left.size() < Math.max(1, action.minimumTargets()) ? Optional.empty() : Optional.of(new LegalAction(action.kind(), action.cardId(), left, action.maximumX(), action.mana(), action.sacrifice(),
                action.maximumTargets(), action.ability(), action.text(), action.minimumTargets(), action.taps(), action.divided(), action.changedCost()));
    }

    /** With X in its cost, a spell is as large as somebody wants. */
    private static boolean isLarge(CardView card) { return RobotPlayer.manaValue(card) >= LARGE || card.manaCost() != null && card.manaCost().contains("{X}"); }

    @Override
    public Stream<PlayerDecision> first(RobotPlayer robot, List<LegalAction> actions) {
        return that(robot, Verdict.DO).flatMap(lesson -> actions.stream().filter(action -> lesson.deed().fits(action, robot.card(action.cardId())))
                .filter(action -> !isUnderWay(robot, action)).flatMap(action -> done(robot, lesson.deed(), action).stream()));
    }

    /** What is waiting on the stack, or has already become a creature, is not done once more. */
    private static boolean isUnderWay(RobotPlayer robot, LegalAction action) {
        boolean waits = robot.view.stack().stream().anyMatch(object -> object.controllerId().equals(robot.me.id()) && object.card() != null && object.card().id().equals(action.cardId()));
        return waits || action.ability() != null && action.ability().contains("::become_creature:") && RobotPlayer.isCreature(robot.card(action.cardId()));
    }

    private static Optional<PlayerDecision> done(RobotPlayer robot, Deed deed, LegalAction action) {
        Action kind = switch (deed.act()) {
            case PLAY_LAND -> Action.PLAY_LAND;
            case CAST -> Action.CAST;
            default -> Action.USE_ABILITY;
        };
        if (action.maximumX() != null && action.maximumX() < 1) return Optional.empty();
        if (action.targets().isEmpty()) return Optional.of(RobotPlayer.plain(kind, action));
        if (action.minimumTargets() > 1) return Optional.empty();
        String text = action.text() == null ? RobotPlayer.lower(robot.card(action.cardId())) : action.text().toLowerCase(java.util.Locale.ROOT);
        // Tapping something that is tapped does nothing.
        boolean taps = text.contains("tap target") && !text.contains("untap target");
        return action.targets().stream().filter(target -> isAt(robot, deed, target)).filter(target -> !taps || robot.card(target) == null || !robot.card(target).tapped())
                .filter(target -> robot.view.stack().stream().noneMatch(object -> object.controllerId().equals(robot.me.id()) && object.targets().contains(target))).findFirst()
                .map(target -> RobotPlayer.aimedAt(action, Collections.nCopies(Math.max(1, action.divided()), target), action.maximumX()));
    }

    private static boolean isAt(RobotPlayer robot, Deed deed, UUID target) {
        Deed.Aim aim = Deed.aim(robot, target);
        return aim != null && aim.name().equals(deed.target()) && (deed.theirs() == null || deed.theirs() == aim.theirs());
    }

    @Override
    public PlayerDecision corrected(RobotPlayer robot, DecisionView asked, PlayerDecision usual) {
        return switch (asked.kind()) {
            case "KEEP_OR_MULLIGAN" -> lessons.get().stream().filter(lesson -> lesson.applies(robot) && (lesson.deed().act() == Act.KEEP || lesson.deed().act() == Act.MULLIGAN)).findFirst()
                    // Never down to nothing.
                    .filter(lesson -> robot.me.mulligans() < 3)
                    .map(lesson -> RobotPlayer.of((lesson.deed().act() == Act.KEEP) == (lesson.verdict() == Verdict.DO) ? Action.KEEP : Action.MULLIGAN)).orElse(usual);
            case "DECLARE_ATTACKERS" -> {
                List<UUID> attackers = new ArrayList<>(usual.cards());
                asked.options().stream().filter(id -> !attackers.contains(id) && attackers.size() < asked.maximum() && says(robot, Verdict.DO, Act.ATTACK, id, null)).forEach(attackers::add);
                attackers.removeIf(id -> !asked.required().contains(id) && says(robot, Verdict.DONT, Act.ATTACK, id, null));
                yield RobotPlayer.chosen(attackers);
            }
            case "DECLARE_BLOCKERS" -> {
                Map<UUID, UUID> blocks = new LinkedHashMap<>(usual.blocks());
                blocks.keySet().removeIf(id -> !asked.required().contains(id) && says(robot, Verdict.DONT, Act.BLOCK, id, null));
                yield usual.withBlocks(blocks);
            }
            default -> usual.action() == Action.CHOOSE ? RobotPlayer.chosen(taken(robot, asked, usual.cards())) : usual;
        };
    }

    /** What it was taught to take comes first, then what it would have taken, and what it should not take only when nothing else is left. */
    private List<UUID> taken(RobotPlayer robot, DecisionView asked, List<UUID> usual) {
        List<UUID> wanted = asked.options().stream().filter(id -> says(robot, Verdict.DO, Act.TAKE, id, asked.kind())).toList();
        List<UUID> unwanted = asked.options().stream().filter(id -> says(robot, Verdict.DONT, Act.TAKE, id, asked.kind())).toList();
        if (wanted.isEmpty() && unwanted.isEmpty() || asked.kind().startsWith("ORDER_")) return usual;
        List<UUID> order = Stream.of(wanted, usual, asked.options()).flatMap(List::stream).distinct().filter(id -> !unwanted.contains(id)).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        long keeps = usual.stream().filter(id -> !unwanted.contains(id)).count();
        int count = Math.min(asked.maximum(), Math.max(Math.max(asked.minimum(), wanted.isEmpty() ? 0 : 1), (int) Math.max(keeps, wanted.isEmpty() ? 0 : usual.size())));
        order.addAll(unwanted);
        return List.copyOf(order.subList(0, Math.min(count, order.size())));
    }

    private boolean says(RobotPlayer robot, Verdict verdict, Act act, UUID id, String asked) {
        CardView card = robot.card(id);
        return card != null && that(robot, verdict).map(Lesson::deed).anyMatch(deed -> deed.act() == act && card.name().equals(deed.card()) && java.util.Objects.equals(asked, deed.asked()));
    }

    @Override
    public Optional<PlayerDecision> choose(RobotPlayer robot, LegalAction action, CardView card, Supplier<Optional<PlayerDecision>> usual) {
        // Where the damage goes is one of the habits, so the concept does not decide it when the owner has.
        boolean set = way(Habit.DAMAGE) != Habit.Way.USUAL && RobotPlayer.isDamageSpell(action, card);
        return set || isOff(concept -> concept.isAbout(action, card)) ? usual.get() : deck.choose(robot, action, card, usual);
    }

    @Override
    public int castOrder(RobotPlayer robot, CardView card, int usual) { return isOff(concept -> concept.cards().contains(card.name())) ? usual : deck.castOrder(robot, card, usual); }

    @Override
    public Optional<List<UUID>> pick(RobotPlayer robot, DecisionView asked) { return isOff(concept -> concept.cards().contains(Concept.SEARCH)) ? Optional.empty() : deck.pick(robot, asked); }

    @Override
    public PlayerStopPreferences stops() { return deck.stops(); }
}
