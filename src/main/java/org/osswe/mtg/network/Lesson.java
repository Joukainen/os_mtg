package org.osswe.mtg.network;

import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.PlayerInfo;

import java.util.List;
import java.util.UUID;

/**
 * One thing that the owner of a robot has taught it: to do something, or not to do it, whenever all of the conditions hold.
 *
 * @param on whether the robot follows it now
 */
record Lesson(UUID id, boolean on, Verdict verdict, Deed deed, List<Condition> when) {
    static final int MOST_CONDITIONS = 12;

    enum Verdict { DO, DONT }

    /** {@code TAKE} is to choose a card when something else than an attack or a block is asked. */
    enum Act { PLAY_LAND, CAST, USE, ATTACK, BLOCK, TAKE, KEEP, MULLIGAN }

    /**
     * Something the robot did or could do, described so that it can be recognized in another game.
     *
     * @param card    the name of the card; null for {@code KEEP} and {@code MULLIGAN}
     * @param ability which ability or effect of the card; null if there is only one
     * @param text    the rules text of that ability; only to be read
     * @param target  the name of the card it is aimed at, or {@link #PLAYER}; null for no target, and for any target in a {@code DONT}
     * @param theirs  whether the target belongs to the opponent of the robot
     * @param asked   for {@code TAKE}, the kind of the decision, since the best card to find is not the best one to discard
     */
    record Deed(Act act, String card, String ability, String text, String target, Boolean theirs, String asked) {
        static final String PLAYER = "PLAYER";

        Deed(Act act, String card) { this(act, card, null, null, null, null, null); }

        boolean fits(LegalAction action, CardView source) {
            return source != null && source.name().equals(card) && act == actOf(action.kind()) && java.util.Objects.equals(ability, action.ability());
        }

        /** What something is aimed at. */
        record Aim(String name, boolean theirs) {}

        /** Null for something the robot cannot see. */
        static Aim aim(RobotPlayer robot, UUID target) {
            if (target.equals(robot.me.id()) || target.equals(robot.opponent.id())) return new Aim(PLAYER, target.equals(robot.opponent.id()));
            CardView card = robot.card(target);
            if (card != null) return new Aim(card.name(), card.controllerId().equals(robot.opponent.id()));
            return robot.view.stack().stream().filter(object -> object.id().equals(target) && object.card() != null).findFirst()
                    .map(object -> new Aim(object.card().name(), object.controllerId().equals(robot.opponent.id()))).orElse(null);
        }

        static Act actOf(ActionKind kind) {
            return switch (kind) {
                case PLAY_LAND -> Act.PLAY_LAND;
                case CAST -> Act.CAST;
                case USE_ABILITY -> Act.USE;
                default -> null;
            };
        }
    }

    /** What a condition looks at. "Their" is the opponent of the robot. The first ones have a text, and the others a number. */
    enum What {
        OWN_TURN, THEIR_TURN, STEP, OUT, NOT_OUT, THEY_HAVE, THEY_LACK, IN_HAND, NOT_IN_HAND,
        LANDS, THEIR_LANDS, HAND, THEIR_HAND, LIFE, THEIR_LIFE, LANDS_IN_HAND, TURN;

        boolean hasNumber() { return compareTo(LANDS) >= 0; }

        boolean hasText() { return this != OWN_TURN && this != THEIR_TURN && !hasNumber(); }
    }

    enum Compare { AT_MOST, AT_LEAST }

    /** @param text the name of a card, or of a step for {@code STEP} */
    record Condition(What what, String text, Compare compare, Integer number) {
        Condition {
            if (what == null) throw new IllegalArgumentException("A condition must say what it looks at");
            if (what.hasText() != (text != null) || what.hasNumber() != (number != null && compare != null)) throw new IllegalArgumentException("The condition " + what + " is not complete");
            if (text != null && text.length() > 60 || number != null && (number < -999 || number > 999)) throw new IllegalArgumentException("The condition " + what + " is not possible");
        }

        Condition(What what) { this(what, null, null, null); }

        Condition(What what, String text) { this(what, text, null, null); }

        boolean holds(RobotPlayer robot) {
            return switch (what) {
                case OWN_TURN -> robot.isMyTurn();
                case THEIR_TURN -> !robot.isMyTurn();
                case STEP -> robot.view.step() != null && robot.view.step().name().equals(text);
                case OUT -> has(robot.me, text);
                case NOT_OUT -> !has(robot.me, text);
                case THEY_HAVE -> has(robot.opponent, text);
                case THEY_LACK -> !has(robot.opponent, text);
                case IN_HAND -> robot.view.hand().stream().anyMatch(card -> card.name().equals(text));
                case NOT_IN_HAND -> robot.view.hand().stream().noneMatch(card -> card.name().equals(text));
                default -> compare == Compare.AT_MOST ? count(robot, what) <= number : count(robot, what) >= number;
            };
        }

        static int count(RobotPlayer robot, What what) {
            return switch (what) {
                case LANDS -> lands(robot.me);
                case THEIR_LANDS -> lands(robot.opponent);
                case HAND -> robot.me.handSize();
                case THEIR_HAND -> robot.opponent.handSize();
                case LIFE -> robot.me.life();
                case THEIR_LIFE -> robot.opponent.life();
                case LANDS_IN_HAND -> (int) robot.view.hand().stream().filter(RobotPlayer::isLand).count();
                case TURN -> robot.view.turn();
                default -> throw new IllegalArgumentException(what + " has no number");
            };
        }

        private static boolean has(PlayerInfo player, String name) { return player.battlefield().stream().anyMatch(card -> card.name().equals(name)); }

        private static int lands(PlayerInfo player) { return (int) player.battlefield().stream().filter(RobotPlayer::isLand).count(); }
    }

    Lesson {
        if (id == null || verdict == null || deed == null || deed.act() == null) throw new IllegalArgumentException("The lesson is not complete");
        when = when == null ? List.of() : List.copyOf(when);
        if (when.size() > MOST_CONDITIONS) throw new IllegalArgumentException("A lesson has at most " + MOST_CONDITIONS + " conditions");
    }

    Lesson turned(boolean on) { return new Lesson(id, on, verdict, deed, when); }

    boolean applies(RobotPlayer robot) { return on && when.stream().allMatch(condition -> condition.holds(robot)); }
}
