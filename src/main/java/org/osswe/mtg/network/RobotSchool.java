package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.engine.GameRuleViolation;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.PlayerInfo;
import org.osswe.mtg.network.Lesson.Act;
import org.osswe.mtg.network.Lesson.Condition;
import org.osswe.mtg.network.Lesson.Deed;
import org.osswe.mtg.network.Lesson.Verdict;
import org.osswe.mtg.network.Lesson.What;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Where the owner of a robot teaches it. While they play against it, the owner can look at what it chose and what else it could have done, and say
 * what it should do or not do, and when. It follows that from its next decision, in every later game too.
 *
 * <p>Looking shows cards in the hand of the robot. That is only for the owner, and only against their own robot, whose games never count for a rating.
 */
@Component
class RobotSchool {
    private static final Logger LOG = LoggerFactory.getLogger(RobotSchool.class);
    static final int MOST_LESSONS = 300, MOST_NOTES = 500, MOST_LETTERS = 1_000;
    private static final int MOST_MOMENTS = 30, MOST_DEEDS = 80, MOST_RESULTS = 1_000;
    /** The robot does nothing while its owner is looking, but not forever. */
    static final Duration WAITS = Duration.ofMinutes(5);
    /** For servers and tests without robots of their own. */
    static final RobotSchool NONE = new RobotSchool(Path.of(""), InstantSource.system());

    /**
     * A decision of the robot.
     *
     * @param hand       the cards it held
     * @param asked      the kind of the decision
     * @param did        what it did; empty if it passed or chose nothing
     * @param could      what else it could have done
     * @param conditions what was true then, to choose from when a lesson is made
     */
    record Moment(UUID id, int turn, String step, boolean ownTurn, List<String> hand, String asked, List<Deed> did, List<Deed> could, List<Condition> conditions) {}

    record Result(UUID game, Instant at, String deck, boolean won, int turns, int lessons) {}

    /** What is kept in the file of a robot. The newest lesson is first. */
    record Kept(String deck, List<Lesson> lessons, List<Result> results, int notes) {}

    /** The payload of {@code MY_ROBOT}. @param moments the newest first; empty unless the owner is looking during a game against it */
    record SchoolView(String robot, List<String> decks, String deck, List<Lesson> lessons, List<Result> results, int notes, List<Moment> moments) {}

    private static final class Pupil {
        private final OwnRobot robot;
        private Kept kept = new Kept(null, List.of(), List.of(), 0);
        private final Deque<Moment> moments = new ArrayDeque<>();
        /** What the robot saw in each of them, for the notes. */
        private final Map<UUID, ObjectNode> seen = new HashMap<>();
        private UUID game;
        private Instant waitsUntil = Instant.EPOCH;

        private Pupil(OwnRobot robot) { this.robot = robot; }
    }

    private final Path folder;
    private final InstantSource time;
    private final Map<String, Pupil> pupils = new HashMap<>();

    @Autowired
    RobotSchool(@Value("${os-swe.robot-school-folder}") String folder) { this(Path.of(folder), InstantSource.system()); }

    RobotSchool(Path folder, InstantSource time) {
        this.folder = folder;
        this.time = time;
    }

    synchronized void enrol(OwnRobot robot) {
        Pupil pupil = new Pupil(robot);
        Path file = file(robot);
        if (Files.exists(file)) {
            try {
                pupil.kept = SavedGame.JSON.readValue(Files.readAllBytes(file), Kept.class);
            } catch (IOException | RuntimeException failure) {
                // It must not be overwritten by the next lesson.
                throw new IllegalStateException("The lessons of " + robot.name() + " cannot be read from " + file, failure);
            }
        }
        pupils.put(robot.name(), pupil);
    }

    // For the robot

    /** What the robot plays by: the advice for its deck, and what it has been taught. */
    DeckAdvice taught(String robot, DeckAdvice deck) { return new TaughtAdvice(deck, () -> lessons(robot)); }

    private synchronized List<Lesson> lessons(String robot) { return pupils.containsKey(robot) ? pupils.get(robot).kept.lessons() : List.of(); }

    /** The deck its owner wants it to play; empty to take them in turn. */
    synchronized Optional<String> deckOf(String robot) { return Optional.ofNullable(pupils.get(robot)).map(pupil -> pupil.kept.deck()); }

    synchronized boolean waits(String robot) { return pupils.containsKey(robot) && time.instant().isBefore(pupils.get(robot).waitsUntil); }

    /** Whether they are the two players of a game where the robot can be taught. */
    synchronized boolean isLesson(String robot, Collection<String> players) {
        return pupils.containsKey(robot) && players.stream().anyMatch(player -> isOwner(pupils.get(robot), player));
    }

    /** Remembers a decision that the server has accepted. */
    synchronized void decided(String robot, GameView view, PlayerDecision decision) {
        Pupil pupil = pupils.get(robot);
        if (pupil == null) return;
        if (!view.gameId().equals(pupil.game)) {
            pupil.game = view.gameId();
            pupil.moments.clear();
            pupil.seen.clear();
        }
        RobotPlayer player = new RobotPlayer(view, new Random(0));
        List<Deed> did = did(player, view, decision), could = could(player, view, did);
        if (did.isEmpty() && could.isEmpty()) return;
        Moment last = pupil.moments.peekFirst();
        // Passing again in the same step says nothing new.
        if (did.isEmpty() && last != null && last.did().isEmpty() && last.turn() == view.turn() && last.step().equals(stepOf(view)) && last.asked().equals(view.decision().kind())) {
            pupil.moments.removeFirst();
            pupil.seen.remove(last.id());
        }
        Moment moment = new Moment(UUID.randomUUID(), view.turn(), stepOf(view), player.isMyTurn(), view.hand().stream().map(CardView::name).sorted().toList(), view.decision().kind(), did, could, conditions(player, pupil.robot));
        pupil.moments.addFirst(moment);
        ObjectNode seen = SavedGame.JSON.createObjectNode();
        seen.set("view", SavedGame.JSON.valueToTree(view));
        seen.set("decision", SavedGame.JSON.valueToTree(decision));
        pupil.seen.put(moment.id(), seen);
        while (pupil.moments.size() > MOST_MOMENTS) pupil.seen.remove(pupil.moments.removeLast().id());
    }

    /** Keeps how a game against the owner ended. Safe to call again for the same game. */
    synchronized void finished(String robot, GameView view) {
        Pupil pupil = pupils.get(robot);
        if (pupil == null || view.winner() == null || pupil.kept.results().stream().anyMatch(result -> result.game().equals(view.gameId()))) return;
        List<Result> results = new ArrayList<>(pupil.kept.results());
        results.addFirst(new Result(view.gameId(), time.instant(), pupil.robot.deckOf(view).deck().name(), view.winner().equals(view.you()), view.turn(), (int) pupil.kept.lessons().stream().filter(Lesson::on).count()));
        keep(pupil, new Kept(pupil.kept.deck(), pupil.kept.lessons(), results.stream().limit(MOST_RESULTS).toList(), pupil.kept.notes()));
    }

    private static String stepOf(GameView view) { return view.step() == null ? view.phase().name() : view.step().name(); }

    private static List<Deed> did(RobotPlayer robot, GameView view, PlayerDecision decision) {
        return switch (decision.action()) {
            case KEEP -> List.of(new Deed(Act.KEEP, null));
            case MULLIGAN -> List.of(new Deed(Act.MULLIGAN, null));
            case PLAY_LAND, CAST, USE_ABILITY -> view.decision().actions().stream()
                    .filter(action -> action.cardId().equals(decision.cardId()) && java.util.Objects.equals(action.ability(), decision.ability())).findFirst()
                    .map(action -> List.of(deed(robot, action, decision.targetId()))).orElse(List.of());
            case BLOCK -> named(robot, Act.BLOCK, decision.blocks().keySet(), null);
            case CHOOSE -> view.decision().kind().equals("DECLARE_ATTACKERS") ? named(robot, Act.ATTACK, decision.cards(), null) : named(robot, Act.TAKE, decision.cards(), view.decision().kind());
            default -> List.of();
        };
    }

    private static List<Deed> could(RobotPlayer robot, GameView view, List<Deed> did) {
        GameView.DecisionView asked = view.decision();
        Set<Deed> could = new LinkedHashSet<>(switch (asked.kind()) {
            case "PRIORITY" -> asked.actions().stream().filter(action -> Deed.actOf(action.kind()) != null)
                    .flatMap(action -> action.targets().isEmpty() ? Stream.of(deed(robot, action, null)) : action.targets().stream().map(target -> deed(robot, action, target)))
                    .filter(deed -> deed.card() != null).toList();
            case "KEEP_OR_MULLIGAN" -> List.of(new Deed(Act.KEEP, null), new Deed(Act.MULLIGAN, null));
            case "DECLARE_ATTACKERS" -> named(robot, Act.ATTACK, asked.options(), null);
            // Whom to block is not something to say once and for all.
            case "PLAY_OR_DRAW", "DECLARE_BLOCKERS", "ASSIGN_COMBAT_DAMAGE", "PUT_ON_BOTTOM", "ORDER_CARDS", "ORDER_TRIGGERS" -> List.of();
            default -> named(robot, Act.TAKE, asked.options(), asked.kind());
        });
        could.removeAll(did);
        return could.stream().limit(MOST_DEEDS).toList();
    }

    private static List<Deed> named(RobotPlayer robot, Act act, Collection<UUID> cards, String asked) {
        return cards.stream().map(robot::card).filter(card -> card != null).map(CardView::name).distinct().map(name -> new Deed(act, name, null, null, null, null, asked)).toList();
    }

    private static Deed deed(RobotPlayer robot, LegalAction action, UUID target) {
        CardView card = robot.card(action.cardId());
        Deed.Aim aim = target == null ? null : Deed.aim(robot, target);
        return new Deed(Deed.actOf(action.kind()), card == null ? null : card.name(), action.ability(), action.text(), aim == null ? null : aim.name(), aim == null ? null : aim.theirs(), null);
    }

    /** What was true, as far as it can matter for this deck. */
    private static List<Condition> conditions(RobotPlayer robot, OwnRobot own) {
        List<Condition> all = new ArrayList<>();
        all.add(new Condition(robot.isMyTurn() ? What.OWN_TURN : What.THEIR_TURN));
        if (robot.view.step() != null) all.add(new Condition(What.STEP, robot.view.step().name()));
        for (What what : What.values()) if (what.hasNumber()) all.add(new Condition(what, null, Lesson.Compare.AT_LEAST, Condition.count(robot, what)));
        List<String> mine = permanents(robot.me), theirs = permanents(robot.opponent), hand = robot.view.hand().stream().map(CardView::name).distinct().sorted().toList();
        mine.forEach(name -> all.add(new Condition(What.OUT, name)));
        theirs.forEach(name -> all.add(new Condition(What.THEY_HAVE, name)));
        hand.forEach(name -> all.add(new Condition(What.IN_HAND, name)));
        List<String> deck = own.deckOf(robot.view).deck().main().keySet().stream().filter(name -> !BASIC.contains(name)).sorted().toList();
        deck.stream().filter(name -> !mine.contains(name)).forEach(name -> all.add(new Condition(What.NOT_OUT, name)));
        deck.stream().filter(name -> !hand.contains(name)).forEach(name -> all.add(new Condition(What.NOT_IN_HAND, name)));
        return all;
    }

    private static final Set<String> BASIC = Set.of("Plains", "Island", "Swamp", "Mountain", "Forest");

    private static List<String> permanents(PlayerInfo player) {
        return player.battlefield().stream().filter(card -> !card.typeLine().startsWith("Basic")).map(CardView::name).distinct().sorted().toList();
    }

    // For the owner

    private static boolean isOwner(Pupil pupil, String player) { return AccountService.key(player).equals(AccountService.key(pupil.robot.owner())); }

    private Pupil pupilOf(String owner) {
        return pupils.values().stream().filter(pupil -> isOwner(pupil, owner)).findFirst().orElseThrow(() -> new GameRuleViolation("You have no robot of your own"));
    }

    /**
     * @param playing the game the owner is in; null if there is none
     * @param looking true to see what the robot has decided in that game. It waits until the owner has finished looking
     */
    synchronized SchoolView view(String owner, UUID playing, boolean looking) {
        Pupil pupil = pupilOf(owner);
        boolean sees = looking && playing != null && playing.equals(pupil.game);
        pupil.waitsUntil = sees ? time.instant().plus(WAITS) : Instant.EPOCH;
        return new SchoolView(pupil.robot.name(), pupil.robot.decks().stream().map(known -> known.deck().name()).toList(), pupil.kept.deck(), pupil.kept.lessons(), pupil.kept.results(), pupil.kept.notes(),
                sees ? List.copyOf(pupil.moments) : List.of());
    }

    /** Whether the robot waits because its owner is looking. A lesson can also be changed when they are not. */
    synchronized boolean isLooking(String owner) { return waits(pupilOf(owner).robot.name()); }

    /** @param deed what the lesson is about, which must be something from that moment */
    synchronized void teach(String owner, UUID playing, UUID moment, Verdict verdict, Deed deed, List<Condition> when) {
        Pupil pupil = pupilOf(owner);
        Moment then = momentOf(pupil, playing, moment);
        // Without the target, it is about the card whatever it is aimed at.
        boolean known = Stream.concat(then.did().stream(), then.could().stream()).anyMatch(one -> one.equals(deed)
                || verdict == Verdict.DONT && deed != null && deed.target() == null && deed.equals(new Deed(one.act(), one.card(), one.ability(), one.text(), null, null, one.asked())));
        if (!known) throw new GameRuleViolation("The robot could not do that then");
        if (pupil.kept.lessons().size() >= MOST_LESSONS) throw new GameRuleViolation("It has " + MOST_LESSONS + " lessons already. Take away some of them first");
        List<Lesson> lessons = new ArrayList<>(pupil.kept.lessons());
        lessons.addFirst(new Lesson(UUID.randomUUID(), true, verdict, deed, when));
        keep(pupil, lessons);
    }

    /** @param on null to take the lesson away */
    synchronized void change(String owner, UUID lesson, Boolean on) {
        Pupil pupil = pupilOf(owner);
        keep(pupil, pupil.kept.lessons().stream().filter(one -> on != null || !one.id().equals(lesson)).map(one -> one.id().equals(lesson) ? one.turned(on) : one).toList());
    }

    /** @param deck null to take them in turn */
    synchronized void choose(String owner, String deck) {
        Pupil pupil = pupilOf(owner);
        if (deck != null && pupil.robot.decks().stream().noneMatch(known -> known.deck().name().equals(deck))) throw new GameRuleViolation("The robot does not have that deck");
        keep(pupil, new Kept(deck, pupil.kept.lessons(), pupil.kept.results(), pupil.kept.notes()));
    }

    /** Words for whoever builds the robot, about what cannot be said as a lesson. They are kept with what the robot saw. @param moment may be null */
    synchronized void note(String owner, UUID playing, UUID moment, String text) {
        Pupil pupil = pupilOf(owner);
        if (text == null || text.isBlank() || text.length() > MOST_LETTERS) throw new GameRuleViolation("Write something, with at most " + MOST_LETTERS + " letters");
        if (pupil.kept.notes() >= MOST_NOTES) throw new GameRuleViolation("There are " + MOST_NOTES + " notes already");
        ObjectNode note = moment == null ? SavedGame.JSON.createObjectNode() : pupil.seen.get(momentOf(pupil, playing, moment).id()).deepCopy();
        note.put("at", time.instant().toString()).put("text", text.strip());
        try {
            Files.createDirectories(folder);
            Files.writeString(notes(pupil.robot), SavedGame.JSON.writeValueAsString((JsonNode) note) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException failure) {
            LOG.error("A note about {} could not be kept", pupil.robot.name(), failure);
            throw new GameRuleViolation("The note could not be kept");
        }
        keep(pupil, new Kept(pupil.kept.deck(), pupil.kept.lessons(), pupil.kept.results(), pupil.kept.notes() + 1));
    }

    private static Moment momentOf(Pupil pupil, UUID playing, UUID moment) {
        return pupil.moments.stream().filter(one -> playing != null && playing.equals(pupil.game) && one.id().equals(moment)).findFirst().orElseThrow(() -> new GameRuleViolation("That is too long ago"));
    }

    private void keep(Pupil pupil, List<Lesson> lessons) { keep(pupil, new Kept(pupil.kept.deck(), List.copyOf(lessons), pupil.kept.results(), pupil.kept.notes())); }

    /** The old file is only replaced by a whole new one. */
    private void keep(Pupil pupil, Kept kept) {
        Path file = file(pupil.robot), next = file.resolveSibling(file.getFileName() + ".new");
        try {
            Files.createDirectories(folder);
            Files.write(next, SavedGame.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(kept));
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException failure) {
            LOG.error("The lessons of {} could not be kept", pupil.robot.name(), failure);
            throw new GameRuleViolation("The robot could not remember that");
        }
        pupil.kept = kept;
    }

    private Path file(OwnRobot robot) { return folder.resolve(robot.name().replaceAll("[^A-Za-z0-9]", "-") + ".json"); }

    private Path notes(OwnRobot robot) { return folder.resolve(robot.name().replaceAll("[^A-Za-z0-9]", "-") + "-notes.jsonl"); }
}
