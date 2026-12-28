package org.osswe.mtg.network;

import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.game.PlayerStopPreferences;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.DecisionView;
import org.osswe.mtg.network.GameView.PlayerInfo;
import org.osswe.mtg.network.GameView.StackView;
import org.osswe.mtg.network.PlayerDecision.Action;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Joukainen's advice for Dimir Parfait. The heart of it: Relic Barrier taps the own Winter Orb in the opponent's end step, so that everything
 * of its own untaps, while the opponent only gets one land each turn. Meanwhile Sinkhole keeps the opponent on few lands, and Underworld Dreams
 * and Black Vise do the damage.
 */
final class DimirParfaitAdvice implements DeckAdvice {
    private static final String BARRIER = "Relic Barrier", ORB = "Winter Orb", MINE = "Howling Mine", DREAMS = "Underworld Dreams", VISE = "Black Vise", ABYSS = "The Abyss", BALANCE = "Balance";
    /** The opponent should never get past this much mana while the own side develops. */
    private static final int FEW_LANDS = 4;
    private static final int LARGE = 6;
    /** The fourth turn of each player. */
    private static final int LAST_EARLY_TURN = 8;
    private static final int CLEARLY_MORE = 3, COST_OF_BALANCE = 2;
    private static final int LOW_LIFE = 10;
    /** What is worth a counterspell although it is cheap. */
    private static final Set<String> STRONG = Set.of("Ancestral Recall", "Time Walk", "Timetwister", "Wheel of Fortune", "Balance", "Mind Twist", "Demonic Tutor", "Disenchant", "Shatter",
            "Shatterstorm", "Divine Offering", "Crumble", "Hymn to Tourach", "Channel", "Energy Flux", "Chaos Orb", "Regrowth", "Recall");
    /** The cards of its own that City in a Bottle would destroy, and what other decks often have from the same set. */
    private static final Set<String> ARABIAN_NIGHTS = Set.of("City of Brass", "Library of Alexandria", "Juzám Djinn", "Erhnam Djinn", "Serendib Efreet", "Serendib Djinn", "Kird Ape",
            "Bazaar of Baghdad", "Desert", "Ali from Cairo", "Flying Men", "King Suleiman", "Old Man of the Sea", "Guardian Beast", "Island Fish Jasconius", "Oubliette", "Drop of Honey");

    private static final List<Concept> CONCEPTS = List.of(
            new Concept("dimir-lock", "The lock: Winter Orb and Relic Barrier", List.of(
                    "Relic Barrier comes down before almost everything else, until there are two.",
                    "Winter Orb comes down when there is a Relic Barrier, when the opponent has at least three tapped lands, or when you have more mana artifacts than they do. Only one of them.",
                    "In the opponent's end step, Relic Barrier taps your own Winter Orb, so that all your lands untap. It is kept for that when you have at least two tapped lands.",
                    "In the opponent's upkeep, a free Relic Barrier taps their Moxen and other mana artifacts, or your own Howling Mine when it would only help them.",
                    "With one Relic Barrier for both, it weighs them: when the mana it has without untapping is enough for each card in its hand, it leaves Winter Orb on and taps Howling Mine instead.",
                    "Before their attack, a free Relic Barrier taps an artifact creature, such as Mishra's Factory. With 10 life or less, that is more important than the Orb."),
                    Set.of("Winter Orb", "Relic Barrier")),
            new Concept("dimir-dreams", "Underworld Dreams and seven new cards", List.of(
                    "Wheel of Fortune and Timetwister are cast after the rest of the hand, with at most three cards left, or at most five when Underworld Dreams is out. They come first when the damage wins the game.",
                    "When Winter Orb and Relic Barrier are out, but not Underworld Dreams, the opponent only gets new cards if they hold at least three cards more than you.",
                    "Howling Mine waits for Relic Barrier, or until drawing hurts the opponent: with Underworld Dreams, or with Black Vise when Winter Orb is out or they have at most two lands. At most two.",
                    "Ancestral Recall and Braingeyser are aimed at the opponent when the damage wins the game."),
                    Set.of("Underworld Dreams", "Wheel of Fortune", "Timetwister", "Howling Mine", "Ancestral Recall", "Braingeyser")),
            new Concept("dimir-lands", "Few lands for the opponent", List.of(
                    "Sinkhole comes early while the opponent has at most four lands.",
                    "Strip Mine is used while they have at most four lands, or Winter Orb is out, when you have at least three lands.",
                    "Both take the only source of a color first, and Library of Alexandria before that. A Mishra's Factory is left alone unless you have 10 life or less, or they have at most two lands.",
                    "In the first four turns, Boomerang returns what makes mana: lands, Sol Ring, and creatures such as Llanowar Elves. Later it returns a large creature, or a land when they have one or two.",
                    "Under Winter Orb, Boomerang returns their untapped land in their upkeep.",
                    "It returns their Ankh of Mishra when you hold a land, so that you can play it without damage."),
                    Set.of("Sinkhole", "Strip Mine", "Boomerang")),
            new Concept("dimir-balance", "Balance", List.of(
                    "It counts the cards in both hands, the lands and the creatures. Balance is cast when the opponent would lose at least three more than you, even in the first turn.",
                    "Moxen, Black Vise and other cheap artifacts go first, since Balance does not touch them, but always so that Balance can still be paid for."),
                    Set.of("Balance")),
            new Concept("dimir-counters", "What is worth a counterspell", List.of(
                    "The strongest cards however cheap, what is aimed at a permanent of yours that matters, and everything that costs three or more.",
                    "Not a creature that costs four or more when you hold Boomerang."),
                    Set.of("Counterspell", "Mana Drain")),
            new Concept("dimir-search", "What it looks for", List.of(
                    "Demonic Tutor, Copy Artifact and Recall take what is missing now: lands first with fewer than three, The Abyss against a large creature, then Relic Barrier, and Winter Orb when there is a Barrier.",
                    "Balance when the opponent has clearly more, Wheel of Fortune and Timetwister with an empty hand or with Underworld Dreams out, and Underworld Dreams when there is none.",
                    "Recall is cast with at least three cards in the hand, when something that matters is in the graveyard. It takes one card back."),
                    Set.of("Demonic Tutor", "Copy Artifact", "Recall", Concept.SEARCH)),
            new Concept("dimir-rest", "The other cards", List.of(
                    "The Abyss when the opponent has a creature that matters and is not an artifact. Only one.",
                    "Black Vise early when the opponent holds at least five cards.",
                    "City in a Bottle when it hurts the opponent more than you.",
                    "Chaos Orb when they have at most four sources of mana, or a permanent that matters.",
                    "Time Walk after the lock, Underworld Dreams and Demonic Tutor."),
                    Set.of("The Abyss", "Black Vise", "City in a Bottle", "Chaos Orb", "Time Walk")));

    @Override
    public List<Concept> concepts() { return CONCEPTS; }

    @Override
    public PlayerStopPreferences stops() { return new PlayerStopPreferences(Set.of(), Set.of(GameStep.UPKEEP, GameStep.BEGIN_COMBAT, GameStep.END_STEP), false); }

    @Override
    public Optional<PlayerDecision> choose(RobotPlayer robot, LegalAction action, CardView card, Supplier<Optional<PlayerDecision>> usual) {
        boolean cast = action.kind() == ActionKind.CAST, main = robot.isMyMain();
        return switch (card.name()) {
            case BARRIER -> cast ? usual.get() : tap(robot, action);
            case ORB -> main && !isOut(robot.me, ORB) && wantsOrb(robot) ? Optional.of(RobotPlayer.plain(Action.CAST, action)) : Optional.empty();
            // Not the first card: it helps the opponent just as much until something stops it or makes it hurt.
            case MINE -> main && count(robot.me, MINE) < 2 && (isOut(robot.me, BARRIER) || hurtsToDraw(robot)) ? usual.get() : Optional.empty();
            case ABYSS -> main && !isOut(robot.me, ABYSS) && creatures(robot).anyMatch(creature -> !creature.typeLine().contains("Artifact") && RobotPlayer.worth(creature) >= 3)
                    ? Optional.of(RobotPlayer.plain(Action.CAST, action)) : Optional.empty();
            case "City in a Bottle" -> main && arabian(robot.opponent) > arabian(robot.me) ? usual.get() : Optional.empty();
            case "Copy Artifact" -> main && Stream.concat(robot.me.battlefield().stream(), robot.opponent.battlefield().stream())
                    .anyMatch(artifact -> artifact.typeLine().contains("Artifact") && wish(robot, artifact) >= 60) ? usual.get() : Optional.empty();
            case "Sinkhole" -> main ? land(robot, action) : Optional.empty();
            case "Strip Mine" -> action.targets().isEmpty() ? usual.get()
                    : main && (lands(robot.opponent) <= FEW_LANDS || isOut(robot.me, ORB)) && lands(robot.me) > 2 ? land(robot, action) : Optional.empty();
            case "Boomerang" -> boomerang(robot, action);
            case BALANCE -> main && gainOfBalance(robot) >= CLEARLY_MORE ? Optional.of(RobotPlayer.plain(Action.CAST, action)) : Optional.empty();
            case "Counterspell", "Mana Drain" -> isWorthCountering(robot) ? usual.get() : Optional.empty();
            case "Chaos Orb" -> cast ? usual.get() : main && isWorthAFlip(robot) ? Optional.of(RobotPlayer.plain(Action.USE_ABILITY, action)) : Optional.empty();
            case "Timetwister", "Wheel of Fortune" -> main && wantsNewHands(robot) ? Optional.of(RobotPlayer.plain(Action.CAST, action)) : Optional.empty();
            case "Ancestral Recall" -> action.targets().contains(robot.opponent.id()) && 3 * dreams(robot) >= robot.opponent.life()
                    ? Optional.of(RobotPlayer.aimedAt(action, robot.opponent.id(), null)) : usual.get();
            case "Braingeyser" -> main && action.maximumX() != null && dreams(robot) * action.maximumX() >= robot.opponent.life()
                    ? Optional.of(RobotPlayer.aimedAt(action, robot.opponent.id(), action.maximumX())) : action.maximumX() != null && action.maximumX() >= 3 ? usual.get() : Optional.empty();
            // One card back for the worst one in the hand.
            case "Recall" -> main && robot.me.handSize() >= 3 && robot.me.graveyard().stream().anyMatch(lost -> wish(robot, lost) >= 80)
                    ? Optional.of(RobotPlayer.plain(Action.CAST, action, 1)) : Optional.empty();
            default -> usual.get();
        };
    }

    @Override
    public int castOrder(RobotPlayer robot, CardView card, int usual) {
        // What costs nothing or little is put on the table before Balance, where it is safe, as long as Balance can still be paid for.
        if (inHand(robot, BALANCE) && gainOfBalance(robot) >= CLEARLY_MORE) {
            if (card.name().equals(BALANCE)) return 94;
            if (!RobotPlayer.isManaArtifact(card) && RobotPlayer.manaValue(card) > untapped(robot.me) - COST_OF_BALANCE) return Math.min(93, usual);
        }
        return switch (card.name()) {
            case BARRIER -> count(robot.me, BARRIER) < 2 ? 97 : 40;
            case VISE -> robot.opponent.handSize() >= 5 ? 96 : robot.opponent.handSize() >= 3 ? 50 : 5;
            case "Ancestral Recall" -> 98;
            case "Time Walk" -> 60;
            case "Sinkhole" -> lands(robot.opponent) <= FEW_LANDS ? 90 : 45;
            case ABYSS -> 92;
            case ORB -> 91;
            case DREAMS -> 86;
            case "Demonic Tutor" -> 80;
            case MINE -> 70;
            case "Copy Artifact" -> 65;
            // After everything else in the hand, unless it wins.
            case "Timetwister", "Wheel of Fortune" -> 7 * dreams(robot) >= robot.opponent.life() ? 200 : -1;
            case "Recall" -> 3;
            default -> usual;
        };
    }

    @Override
    public Optional<List<UUID>> pick(RobotPlayer robot, DecisionView asked) {
        return switch (asked.kind()) {
            case "SEARCH_LIBRARY", "COPY_ARTIFACT" -> wished(robot, asked);
            case "RETURN_TO_HAND" -> asked.options().stream().allMatch(id -> robot.me.graveyard().stream().anyMatch(card -> card.id().equals(id))) ? wished(robot, asked) : Optional.empty();
            default -> Optional.empty();
        };
    }

    private static Optional<List<UUID>> wished(RobotPlayer robot, DecisionView asked) {
        return Optional.of(asked.options().stream().filter(id -> robot.card(id) != null).sorted(Comparator.comparingInt((UUID id) -> wish(robot, robot.card(id))).reversed())
                .limit(Math.max(1, asked.minimum())).toList()).filter(cards -> !cards.isEmpty());
    }

    /** How much it wants one more of a card, from 0 to 100. */
    private static int wish(RobotPlayer robot, CardView card) {
        boolean barrier = isOut(robot.me, BARRIER) || inHand(robot, BARRIER);
        if (RobotPlayer.isLand(card)) {
            boolean needed = lands(robot.me) + robot.view.hand().stream().filter(RobotPlayer::isLand).count() < 3;
            return needed ? 90 + RobotPlayer.colorsOf(card).size() : card.name().equals("Library of Alexandria") ? 50 : 5;
        }
        return switch (card.name()) {
            case ABYSS -> !isOut(robot.me, ABYSS) && creatures(robot).anyMatch(creature -> RobotPlayer.worth(creature) >= LARGE - 1) ? 97 : 10;
            case BARRIER -> !barrier ? 96 : count(robot.me, BARRIER) < 2 && isOut(robot.me, ORB) ? 75 : 30;
            case BALANCE -> gainOfBalance(robot) >= CLEARLY_MORE ? 95 : 30;
            case "Ancestral Recall" -> 89;
            case ORB -> isOut(robot.me, ORB) || inHand(robot, ORB) ? 5 : barrier ? 88 : 60;
            case "Sol Ring" -> 84;
            case "Time Walk" -> 83;
            case "Wheel of Fortune", "Timetwister" -> robot.me.handSize() <= 2 || dreams(robot) > 0 ? 87 : 40;
            case DREAMS -> dreams(robot) == 0 && !inHand(robot, DREAMS) ? 82 : 55;
            case "Demonic Tutor" -> 81;
            case "Black Lotus" -> 70;
            case "Mox Pearl", "Mox Sapphire", "Mox Jet", "Mox Ruby", "Mox Emerald" -> 68;
            case "Chaos Orb" -> 65;
            case VISE -> robot.opponent.handSize() >= 5 ? 72 : 25;
            case MINE -> hurtsToDraw(robot) && !isOut(robot.me, MINE) ? 66 : 20;
            case "Sinkhole" -> lands(robot.opponent) <= FEW_LANDS ? 67 : 30;
            default -> Math.min(50, 5 * RobotPlayer.worth(card));
        };
    }

    /**
     * The upkeep is for what makes mana, and for the own Howling Mine, so that only the robot gets its extra card. When creatures are about to attack, it
     * stops one that is an artifact. The end step is for Winter Orb, and that Barrier is kept until then.
     */
    private static Optional<PlayerDecision> tap(RobotPlayer robot, LegalAction action) {
        if (robot.isMyTurn()) return Optional.empty();
        List<CardView> orbs = targets(robot, action).filter(artifact -> artifact.name().equals(ORB)).toList();
        // The last Barrier does one or the other: open the Orb, or keep a card from the opponent.
        Optional<CardView> mine = orbs.isEmpty() || robot.view.step() != GameStep.UPKEEP || orbs.size() < barriers(robot) || hurtsToDraw(robot) || !isHeldBack(robot) || !canStayLocked(robot)
                ? Optional.empty() : targets(robot, action).filter(artifact -> artifact.name().equals(MINE)).findFirst();
        if (mine.isPresent()) return mine.map(target -> RobotPlayer.aimedAt(action, target));
        boolean opens = !orbs.isEmpty() && orbs.size() <= barriers(robot) && isHeldBack(robot);
        int free = barriers(robot) - (opens ? orbs.size() : 0);
        return switch (robot.view.step()) {
            case END_STEP -> opens ? Optional.of(RobotPlayer.aimedAt(action, orbs.getFirst())) : Optional.empty();
            case UPKEEP -> free <= 0 ? Optional.empty() : best(action, targets(robot, action).filter(artifact -> worthOfTapping(robot, artifact) > 0), artifact -> worthOfTapping(robot, artifact));
            case BEGIN_COMBAT -> free <= 0 && robot.me.life() > LOW_LIFE ? Optional.empty()
                    : best(action, targets(robot, action).filter(artifact -> isTheirs(robot, artifact) && RobotPlayer.isCreature(artifact) && RobotPlayer.power(artifact) > 0), RobotPlayer::power);
            default -> Optional.empty();
        };
    }

    private static boolean canStayLocked(RobotPlayer robot) {
        long free = robot.me.battlefield().stream().filter(card -> RobotPlayer.isLand(card) && !card.tapped()).count();
        return canStayLocked((int) free, lands(robot.me), rocks(robot.me), robot.view.hand().stream().filter(card -> !RobotPlayer.isLand(card)).map(RobotPlayer::manaValue).toList());
    }

    /** Whether everything in the hand that all of its mana could pay for can also be paid for, one card at a time, when only one more land untaps. */
    static boolean canStayLocked(int freeLands, int lands, int rocks, List<Integer> costs) {
        int left = Math.min(lands, freeLands + 1) + rocks;
        return left >= 2 && costs.stream().filter(cost -> cost <= lands + rocks).allMatch(cost -> cost <= left);
    }

    private static int worthOfTapping(RobotPlayer robot, CardView artifact) {
        if (artifact.name().equals(MINE)) return hurtsToDraw(robot) ? 0 : 40;
        if (!isTheirs(robot, artifact) || !RobotPlayer.isManaArtifact(artifact)) return 0;
        // With Winter Orb out, this is most of the mana they have.
        return (isOut(robot.me, ORB) || lands(robot.opponent) <= FEW_LANDS ? 50 : 20) + RobotPlayer.worth(artifact);
    }

    /** What can still be tapped, and is not waiting for another Barrier. */
    private static Stream<CardView> targets(RobotPlayer robot, LegalAction action) {
        return action.targets().stream().map(robot::card).filter(card -> card != null && !card.tapped() && !isAimedAt(robot, card));
    }

    private static boolean isAimedAt(RobotPlayer robot, CardView card) { return robot.view.stack().stream().anyMatch(object -> object.targets().contains(card.id())); }

    /** Whether an own untap step with Winter Orb would leave more than one land tapped. Moxen are not held back. */
    private static boolean isHeldBack(RobotPlayer robot) { return robot.me.battlefield().stream().filter(card -> RobotPlayer.isLand(card) && card.tapped()).count() >= 2; }

    /** It comes down when a Barrier can open it, when the opponent has just tapped out, or when the own Moxen make the difference. */
    private static boolean wantsOrb(RobotPlayer robot) {
        long tapped = robot.opponent.battlefield().stream().filter(card -> RobotPlayer.isLand(card) && card.tapped()).count();
        return isOut(robot.me, BARRIER) || tapped >= 3 || rocks(robot.me) >= rocks(robot.opponent) + 1 && lands(robot.opponent) >= 2;
    }

    private static Optional<PlayerDecision> boomerang(RobotPlayer robot, LegalAction action) {
        boolean orb = Stream.concat(robot.me.battlefield().stream(), robot.opponent.battlefield().stream()).anyMatch(card -> card.name().equals(ORB) && !card.tapped());
        // Nobody can act in the untap step, so this is the earliest moment to take the one land they have untapped.
        if (!robot.isMyTurn() && robot.view.step() == GameStep.UPKEEP && orb && robot.view.stack().isEmpty()) {
            return best(action, targets(robot, action).filter(land -> isTheirs(robot, land) && RobotPlayer.isLand(land)), land -> manaWorth(robot, land));
        }
        if (!robot.isMyMain()) return Optional.empty();
        if (robot.view.hand().stream().anyMatch(RobotPlayer::isLand)) {
            Optional<PlayerDecision> ankh = best(action, robot.theirs(action.targets()).filter(card -> card.name().equals("Ankh of Mishra")), RobotPlayer::worth);
            if (ankh.isPresent()) return ankh;
        }
        // Under Winter Orb, their one untapped land is worth waiting for.
        if (robot.view.turn() <= LAST_EARLY_TURN && !orb) {
            Optional<PlayerDecision> source = best(action, robot.theirs(action.targets()).filter(card -> worthOfReturning(robot, card) > 0), card -> worthOfReturning(robot, card));
            if (source.isPresent()) return source;
        }
        // Casting it twice costs them ten mana, against two.
        Optional<PlayerDecision> large = best(action, robot.theirs(action.targets()).filter(creature -> RobotPlayer.isCreature(creature) && RobotPlayer.worth(creature) >= LARGE), RobotPlayer::worth);
        return large.isPresent() || orb || lands(robot.opponent) > 2 || lands(robot.opponent) == 0 ? large : land(robot, action);
    }

    /** A land costs them the land of a whole turn, and Sol Ring two mana. A Mox comes back for nothing. */
    private static int worthOfReturning(RobotPlayer robot, CardView card) {
        if (card.name().equals("Mishra's Factory")) return 0;
        if (RobotPlayer.isLand(card)) return 10 + manaWorth(robot, card);
        if (card.name().equals("Sol Ring")) return 14;
        if (RobotPlayer.isManaArtifact(card)) return RobotPlayer.manaValue(card) == 0 ? 0 : 9;
        return RobotPlayer.isCreature(card) && RobotPlayer.lower(card).contains("{t}: add") ? 8 : 0;
    }

    private static boolean isWorthCountering(RobotPlayer robot) {
        Optional<StackView> last = robot.view.stack().stream().filter(object -> !object.controllerId().equals(robot.me.id()) && object.card() != null).reduce((first, next) -> next);
        if (last.isEmpty()) return false;
        CardView card = last.get().card();
        boolean canReturnIt = RobotPlayer.isCreature(card) && inHand(robot, "Boomerang") && RobotPlayer.manaValue(card) >= 4;
        if (canReturnIt) return false;
        boolean atMine = last.get().targets().stream().map(robot::card).anyMatch(target -> target != null && target.controllerId().equals(robot.me.id()) && RobotPlayer.worth(target) >= 2);
        return atMine || STRONG.contains(card.name()) || RobotPlayer.manaValue(card) + last.get().x() >= 3;
    }

    /** What is untapped first with Winter Orb on the table, and then what the opponent needs the most. */
    private static Optional<PlayerDecision> land(RobotPlayer robot, LegalAction action) {
        return best(action, robot.theirs(action.targets()).filter(RobotPlayer::isLand).filter(land -> !land.name().equals("Mishra's Factory") || robot.me.life() <= LOW_LIFE || lands(robot.opponent) <= 2),
                land -> manaWorth(robot, land) + (isOut(robot.me, ORB) && !land.tapped() ? 3 : 0));
    }

    /** The only source of a color first. */
    private static int manaWorth(RobotPlayer robot, CardView land) {
        List<CardView> others = robot.opponent.battlefield().stream().filter(card -> (RobotPlayer.isLand(card) || RobotPlayer.isManaArtifact(card)) && !card.id().equals(land.id())).toList();
        List<String> colors = RobotPlayer.colorsOf(land);
        long only = colors.stream().filter(color -> others.stream().noneMatch(other -> RobotPlayer.colorsOf(other).contains(color))).count();
        return 4 * (int) only + colors.size() + (land.name().equals("Library of Alexandria") ? 9 : 0);
    }

    private static int gainOfBalance(RobotPlayer robot) {
        return gainOfBalance(robot.me.handSize() - (inHand(robot, BALANCE) ? 1 : 0), lands(robot.me), creatures(robot.me), robot.opponent.handSize(), lands(robot.opponent), creatures(robot.opponent));
    }

    /**
     * How many more cards the opponent loses than the robot.
     *
     * @param hand without Balance itself
     */
    static int gainOfBalance(int hand, int lands, int creatures, int theirHand, int theirLands, int theirCreatures) { return theirHand - hand + theirLands - lands + theirCreatures - creatures; }

    private static int creatures(PlayerInfo player) { return (int) player.battlefield().stream().filter(RobotPlayer::isCreature).count(); }

    private static int untapped(PlayerInfo player) {
        return (int) player.battlefield().stream().filter(card -> !card.tapped() && (RobotPlayer.isLand(card) || RobotPlayer.isManaArtifact(card))).count();
    }

    private static boolean isWorthAFlip(RobotPlayer robot) {
        int mana = lands(robot.opponent) + rocks(robot.opponent);
        return mana > 0 && mana <= FEW_LANDS || robot.opponent.battlefield().stream().anyMatch(card -> RobotPlayer.worth(card) >= LARGE - 1);
    }

    private static boolean wantsNewHands(RobotPlayer robot) {
        return wantsNewHands(isOut(robot.me, ORB) && isOut(robot.me, BARRIER), dreams(robot), robot.me.handSize(), robot.opponent.handSize(), robot.opponent.life());
    }

    /**
     * Without Underworld Dreams, seven new cards are what an opponent under Winter Orb and Relic Barrier needs the most. Then it must gain clearly more
     * from them than they do.
     */
    static boolean wantsNewHands(boolean locked, int dreams, int hand, int theirHand, int theirLife) {
        if (locked && dreams == 0) return theirHand - hand >= CLEARLY_MORE;
        return hand <= 3 || 7 * dreams >= theirLife || dreams > 0 && hand <= 5;
    }

    /** Then Howling Mine works against the opponent, who also lacks the mana to use the cards. */
    private static boolean hurtsToDraw(RobotPlayer robot) { return dreams(robot) > 0 || isOut(robot.me, VISE) && (isOut(robot.me, ORB) || lands(robot.opponent) <= 2) && robot.opponent.handSize() >= 3; }

    private static int dreams(RobotPlayer robot) { return count(robot.me, DREAMS); }

    private static int barriers(RobotPlayer robot) { return (int) robot.me.battlefield().stream().filter(card -> card.name().equals(BARRIER) && !card.tapped()).count(); }

    private static Optional<PlayerDecision> best(LegalAction action, Stream<CardView> cards, java.util.function.ToIntFunction<CardView> worth) {
        return cards.max(Comparator.comparingInt(worth)).map(target -> RobotPlayer.aimedAt(action, target));
    }

    private static boolean isTheirs(RobotPlayer robot, CardView card) { return card.controllerId().equals(robot.opponent.id()); }

    private static Stream<CardView> creatures(RobotPlayer robot) { return robot.opponent.battlefield().stream().filter(RobotPlayer::isCreature); }

    private static int arabian(PlayerInfo player) { return player.battlefield().stream().filter(card -> ARABIAN_NIGHTS.contains(card.name())).mapToInt(RobotPlayer::worth).sum(); }

    private static int rocks(PlayerInfo player) { return (int) player.battlefield().stream().filter(RobotPlayer::isManaArtifact).count(); }

    private static int lands(PlayerInfo player) { return (int) player.battlefield().stream().filter(RobotPlayer::isLand).count(); }

    private static int count(PlayerInfo player, String name) { return (int) player.battlefield().stream().filter(card -> card.name().equals(name)).count(); }

    private static boolean isOut(PlayerInfo player, String name) { return count(player, name) > 0; }

    private static boolean inHand(RobotPlayer robot, String name) { return robot.view.hand().stream().anyMatch(card -> card.name().equals(name)); }
}
