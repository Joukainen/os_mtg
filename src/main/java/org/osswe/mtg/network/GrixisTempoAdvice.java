package org.osswe.mtg.network;

import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.game.PlayerStopPreferences;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.PlayerDecision.Action;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * Joukainen's advice for Grixis Tempo Flying: deny mana early, tap the Moxes with Relic Barrier in the opponent's upkeep, let Ankh of Mishra
 * and Black Vise do damage meanwhile, and attack with Ball Lightning when the opponent is tapped out, with Boomerang to take it back.
 */
final class GrixisTempoAdvice implements DeckAdvice {
    /** With more lands than this, one land less does not stop the opponent. */
    private static final int FEW_LANDS = 4;
    private static final int LARGE = 6;
    /** With more life than this, it can take the damage from a Mishra's Factory and spend its cards on lands of the colors that matter. */
    private static final int ENOUGH_LIFE = 10;
    private static final int COST_OF_BOOMERANG = 2;
    /** The fourth turn of each player. */
    private static final int LAST_EARLY_TURN = 8;

    private static final List<Concept> CONCEPTS = List.of(
            new Concept("grixis-lands", "Few lands for the opponent", List.of(
                    "Sinkhole comes early while the opponent has at most four lands, and Strip Mine is used while they have at most five and you have at least three.",
                    "In the first four turns, Boomerang returns what makes mana: lands, Sol Ring, and creatures such as Llanowar Elves. A large creature comes before that.",
                    "Later it returns a large creature, or a land while they have at most four, or six with Ankh of Mishra out. It returns their Ankh of Mishra when you hold a land. One Boomerang is kept for each Ball Lightning in the hand.",
                    "They take the only source of a color first. A Mishra's Factory is left alone while you have more than 10 life."),
                    Set.of("Sinkhole", "Strip Mine", "Boomerang")),
            new Concept("grixis-barrier", "Relic Barrier in their upkeep", List.of(
                    "Relic Barrier comes down early when the opponent has a mana artifact.",
                    "Each one taps another artifact in the opponent's upkeep: their mana artifacts while they have at most four lands, and later the creatures."),
                    Set.of("Relic Barrier")),
            new Concept("grixis-ball", "Ball Lightning", List.of(
                    "It attacks when the opponent has at most one untapped source of mana, or at most 12 life.",
                    "Boomerang takes it back in your end step, and two mana are kept for that."),
                    Set.of("Ball Lightning")),
            new Concept("grixis-damage", "Ankh of Mishra and Black Vise", List.of(
                    "Ankh of Mishra comes down first of all, before Boomerang and Sinkhole. Then Black Vise, when the opponent holds at least four cards.",
                    "With your own Ankh out, you play no more lands when you have five."),
                    Set.of("Ankh of Mishra", "Black Vise", Concept.LAND)),
            new Concept("grixis-rest", "The other cards", List.of(
                    "Wheel of Fortune and Timetwister after the rest of the hand, with at most three cards left, or four with Black Vise out.",
                    "Lightning Bolt on an attacking Mishra's Factory.",
                    "Chaos Orb when they have at most four sources of mana, or a permanent that matters."),
                    Set.of("Wheel of Fortune", "Timetwister", "Lightning Bolt", "Chaos Orb")));

    @Override
    public List<Concept> concepts() { return CONCEPTS; }

    /** The upkeep of the opponent is for Relic Barrier. It holds priority to answer the trigger that sacrifices its own Ball Lightning. */
    @Override
    public PlayerStopPreferences stops() { return new PlayerStopPreferences(Set.of(), Set.of(GameStep.UPKEEP), true); }

    @Override
    public Optional<PlayerDecision> choose(RobotPlayer robot, LegalAction action, CardView card, Supplier<Optional<PlayerDecision>> usual) {
        boolean cast = action.kind() == ActionKind.CAST;
        if (cast && !card.name().equals("Boomerang") && needsManaForBoomerang(robot, card)) return Optional.empty();
        return switch (card.name()) {
            case "Relic Barrier" -> cast ? usual.get() : tap(robot, action);
            case "Boomerang" -> boomerang(robot, action);
            case "Ball Lightning" -> robot.view.step() == GameStep.PRECOMBAT_MAIN && canStrike(robot) ? usual.get() : Optional.empty();
            case "Sinkhole" -> robot.isMyMain() ? land(robot, action) : Optional.empty();
            case "Strip Mine" -> action.targets().isEmpty() ? usual.get()
                    : robot.isMyMain() && lands(robot.opponent) <= FEW_LANDS + 1 && lands(robot.me) > 2 ? land(robot, action) : Optional.empty();
            case "Lightning Bolt" -> attackingFactory(robot, action).or(usual);
            case "Chaos Orb" -> cast ? usual.get() : robot.isMyMain() && isWorthAFlip(robot) ? Optional.of(RobotPlayer.plain(Action.USE_ABILITY, action)) : Optional.empty();
            case "Timetwister", "Wheel of Fortune" -> robot.isMyMain() && wantsNewHands(robot) ? Optional.of(RobotPlayer.plain(Action.CAST, action)) : Optional.empty();
            // The own Ankh hurts too.
            default -> action.kind() == ActionKind.PLAY_LAND && has(robot.me, "Ankh of Mishra") && lands(robot.me) > FEW_LANDS ? Optional.empty() : usual.get();
        };
    }

    @Override
    public int castOrder(RobotPlayer robot, CardView card, int usual) {
        return switch (card.name()) {
            case "Black Vise" -> robot.opponent.handSize() >= 4 ? 95 : usual;
            case "Sinkhole" -> lands(robot.opponent) <= FEW_LANDS ? 90 : usual;
            // One land less in the first turns can win the game alone.
            case "Boomerang" -> lands(robot.opponent) <= 2 || robot.view.turn() <= LAST_EARLY_TURN ? 89 : usual;
            // Before Boomerang and Sinkhole, so that it hurts to play the land again.
            case "Ankh of Mishra" -> 97;
            case "Relic Barrier" -> robot.opponent.battlefield().stream().anyMatch(RobotPlayer::isManaArtifact) ? 80 : usual;
            case "Ball Lightning" -> 70;
            // After everything else in the hand.
            case "Timetwister", "Wheel of Fortune" -> -1;
            default -> usual;
        };
    }

    /** Each Barrier another artifact: what makes mana while the opponent has few lands, and later what attacks. */
    private static Optional<PlayerDecision> tap(RobotPlayer robot, LegalAction action) {
        if (robot.isMyTurn() || robot.view.step() != GameStep.UPKEEP) return Optional.empty();
        boolean early = lands(robot.opponent) <= FEW_LANDS;
        return best(robot, action, artifact -> !artifact.tapped() && robot.view.stack().stream().noneMatch(object -> object.targets().contains(artifact.id()))
                && (RobotPlayer.isManaArtifact(artifact) || RobotPlayer.isCreature(artifact) || RobotPlayer.lower(artifact).contains("{t}")),
                artifact -> RobotPlayer.isCreature(artifact) ? (early ? 10 : 30) + RobotPlayer.power(artifact) : RobotPlayer.isManaArtifact(artifact) ? 20 + RobotPlayer.worth(artifact) : 1);
    }

    private static Optional<PlayerDecision> boomerang(RobotPlayer robot, LegalAction action) {
        if (robot.isMyTurn() && robot.view.step() == GameStep.END_STEP) {
            return robot.me.battlefield().stream().filter(card -> isBall(card) && action.targets().contains(card.id()))
                    .filter(ball -> robot.view.stack().stream().noneMatch(object -> object.targets().contains(ball.id())))
                    .findFirst().map(ball -> RobotPlayer.aimedAt(action, ball));
        }
        if (!robot.isMyMain() || robot.me.battlefield().stream().anyMatch(GrixisTempoAdvice::isBall)) return Optional.empty();
        Optional<PlayerDecision> large = best(robot, action, creature -> RobotPlayer.isCreature(creature) && RobotPlayer.worth(creature) >= LARGE, RobotPlayer::worth);
        if (large.isPresent()) return large;
        if (robot.view.hand().stream().anyMatch(RobotPlayer::isLand)) {
            Optional<PlayerDecision> ankh = best(robot, action, card -> card.name().equals("Ankh of Mishra"), RobotPlayer::worth);
            if (ankh.isPresent()) return ankh;
        }
        long balls = robot.view.hand().stream().filter(GrixisTempoAdvice::isBall).count(), boomerangs = robot.view.hand().stream().filter(card -> card.name().equals("Boomerang")).count();
        int lands = lands(robot.opponent);
        if (boomerangs > balls && robot.view.turn() <= LAST_EARLY_TURN) {
            Optional<PlayerDecision> source = best(robot, action, card -> worthOfReturning(robot, card) > 0, card -> worthOfReturning(robot, card));
            if (source.isPresent()) return source;
        }
        return boomerangs > balls && lands > 0 && lands <= (has(robot.me, "Ankh of Mishra") ? FEW_LANDS + 2 : FEW_LANDS)
                ? land(robot, action) : Optional.empty();
    }

    /** A land costs them the land of a whole turn, and Sol Ring two mana. A Mox comes back for nothing. */
    private static int worthOfReturning(RobotPlayer robot, CardView card) {
        if (isFactory(card)) return 0;
        if (RobotPlayer.isLand(card)) return 10 + manaWorth(robot, card);
        if (card.name().equals("Sol Ring")) return 14;
        if (RobotPlayer.isManaArtifact(card)) return RobotPlayer.manaValue(card) == 0 ? 0 : 9;
        return RobotPlayer.isCreature(card) && RobotPlayer.lower(card).contains("{t}: add") ? 8 : 0;
    }

    private static Optional<PlayerDecision> land(RobotPlayer robot, LegalAction action) {
        return best(robot, action, land -> RobotPlayer.isLand(land) && (!isFactory(land) || robot.me.life() <= ENOUGH_LIFE), land -> manaWorth(robot, land));
    }

    /** A Bolt is enough for a Factory that has become a creature. */
    private static Optional<PlayerDecision> attackingFactory(RobotPlayer robot, LegalAction action) {
        if (robot.isMyTurn() || !robot.view.stack().isEmpty()) return Optional.empty();
        return best(robot, action, card -> isFactory(card) && RobotPlayer.isCreature(card) && RobotPlayer.left(card) <= 3
                && robot.view.attacks().stream().anyMatch(attack -> attack.attackerId().equals(card.id())), RobotPlayer::power);
    }

    /** Two blue mana stay, so that Ball Lightning can come back. */
    private static boolean needsManaForBoomerang(RobotPlayer robot, CardView card) {
        return robot.isMyTurn() && robot.me.battlefield().stream().anyMatch(GrixisTempoAdvice::isBall) && robot.view.hand().stream().anyMatch(other -> other.name().equals("Boomerang"))
                && RobotPlayer.manaValue(card) > 0 && untappedMana(robot.me) - RobotPlayer.manaValue(card) < COST_OF_BOOMERANG;
    }

    private static boolean canStrike(RobotPlayer robot) { return untappedMana(robot.opponent) <= 1 || robot.opponent.life() <= 12; }

    private static boolean isWorthAFlip(RobotPlayer robot) {
        long mana = robot.opponent.battlefield().stream().filter(card -> RobotPlayer.isLand(card) || RobotPlayer.isManaArtifact(card)).count();
        return mana > 0 && mana <= FEW_LANDS || robot.opponent.battlefield().stream().anyMatch(card -> RobotPlayer.worth(card) >= LARGE - 1);
    }

    /** Seven new cards for the opponent are good with a Black Vise on the table. */
    private static boolean wantsNewHands(RobotPlayer robot) { return robot.me.handSize() <= (has(robot.me, "Black Vise") ? 4 : 3); }

    /** The only source of a color first. */
    private static int manaWorth(RobotPlayer robot, CardView land) {
        List<CardView> others = robot.opponent.battlefield().stream().filter(card -> (RobotPlayer.isLand(card) || RobotPlayer.isManaArtifact(card)) && !card.id().equals(land.id())).toList();
        List<String> colors = RobotPlayer.colorsOf(land);
        int only = (int) colors.stream().filter(color -> others.stream().noneMatch(other -> RobotPlayer.colorsOf(other).contains(color))).count();
        return 4 * only + colors.size() + (land.name().equals("Library of Alexandria") ? 9 : 0);
    }

    private static Optional<PlayerDecision> best(RobotPlayer robot, LegalAction action, Predicate<CardView> which, ToIntFunction<CardView> worth) {
        return robot.theirs(action.targets()).filter(which).max(Comparator.comparingInt(worth)).map(target -> RobotPlayer.aimedAt(action, target));
    }

    private static boolean isBall(CardView card) { return card.name().equals("Ball Lightning"); }

    private static boolean isFactory(CardView card) { return card.name().equals("Mishra's Factory"); }

    private static int lands(GameView.PlayerInfo player) { return (int) player.battlefield().stream().filter(RobotPlayer::isLand).count(); }

    private static int untappedMana(GameView.PlayerInfo player) {
        return (int) player.battlefield().stream().filter(card -> !card.tapped() && (RobotPlayer.isLand(card) || RobotPlayer.isManaArtifact(card))).count();
    }

    private static boolean has(GameView.PlayerInfo player, String name) { return has(player.battlefield(), name); }

    private static boolean has(List<CardView> permanents, String name) { return permanents.stream().anyMatch(card -> card.name().equals(name)); }
}
