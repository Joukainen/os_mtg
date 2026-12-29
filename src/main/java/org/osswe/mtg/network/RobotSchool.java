package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.deck.DeckLibrary;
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
import java.util.function.Function;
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
    static final int MOST_LESSONS = 300, MOST_NOTES = 1_000, MOST_LETTERS = 3_000;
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

    /** What is kept in the file of a robot. The newest lesson is first. @param off the ids of the concepts that are turned off @param ways what is set for each deck, by its name */
    record Kept(String deck, List<Lesson> lessons, List<Result> results, int notes, Set<String> off, Map<String, Map<Habit, Habit.Way>> ways) {}

    /** One of the habits, in words. */
    record HabitView(Habit id, String title, List<Habit.Choice> choices) {}

    /** What the robot knows about one of its decks, see {@link Concept}. */
    record Known(String id, String deck, String title, List<String> text, boolean on) {}

    /** What the owner has written. @param changed null if it is as it was written first @param built what whoever builds the robot has made of it; null until then
     *  @param deck what the robot played when it was written during a game, in the turn {@code turn}; otherwise both are null */
    record Note(UUID id, Instant at, Instant changed, String text, String built, String deck, Integer turn) {}

    /** The payload of {@code MY_ROBOT}. @param decks those it has concepts for @param savedDecks the others of its owner @param notes the newest first @param moments the newest first; empty unless the owner is looking during a game against it */
    record SchoolView(String robot, List<String> decks, List<String> savedDecks, String deck, List<Known> concepts, List<HabitView> habits,
                      Map<String, Map<Habit, Habit.Way>> ways, List<Lesson> lessons, List<Result> results, List<Note> notes, List<Moment> moments) {}

    private static final class Pupil {
        private final OwnRobot robot;
        private Kept kept = new Kept(null, List.of(), List.of(), 0, Set.of(), Map.of());
        /** The oldest first, as in the file, with what the robot saw. */
        private List<ObjectNode> notes = List.of();
        private final Deque<Moment> moments = new ArrayDeque<>();
        /** What the robot saw in each of them, for the notes. */
        private final Map<UUID, ObjectNode> seen = new HashMap<>();
        private UUID game;
        private Instant waitsUntil = Instant.EPOCH;

        private Pupil(OwnRobot robot) { this.robot = robot; }
    }

    private final Path folder;
    private final InstantSource time;
    private final Function<String, List<DeckLibrary.SavedDeck>> saved;
    private final Map<String, Pupil> pupils = new HashMap<>();

    @Autowired
    RobotSchool(@Value("${os-swe.robot-school-folder}") String folder, DeckLibrary library) { this(Path.of(folder), InstantSource.system(), library::decksOf); }

    RobotSchool(Path folder, InstantSource time) { this(folder, time, owner -> List.of()); }

    /** @param saved the decks a player has saved */
    RobotSchool(Path folder, InstantSource time, Function<String, List<DeckLibrary.SavedDeck>> saved) {
        this.saved = saved;
        this.folder = folder;
        this.time = time;
    }

    synchronized void enrol(OwnRobot robot) {
        Pupil pupil = new Pupil(robot);
        Path file = file(robot);
        if (Files.exists(file)) {
            try {
                ObjectNode read = (ObjectNode) SavedGame.JSON.readTree(Files.readAllBytes(file));
                // The first files were without them.
                if (!read.has("off")) read.putArray("off");
                if (!read.has("ways")) read.putObject("ways");
                pupil.kept = SavedGame.JSON.treeToValue(read, Kept.class);
            } catch (IOException | RuntimeException failure) {
                // It must not be overwritten by the next lesson.
                throw new IllegalStateException("The lessons of " + robot.name() + " cannot be read from " + file, failure);
            }
        }
        if (Files.exists(notes(robot))) {
            try {
                pupil.notes = Files.readAllLines(notes(robot)).stream().filter(line -> !line.isBlank()).map(line -> (ObjectNode) SavedGame.JSON.readTree(line)).toList();
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException("The notes about " + robot.name() + " cannot be read from " + notes(robot), failure);
            }
        }
        pupils.put(robot.name(), pupil);
    }

    // For the robot

    /** What the robot plays by: the advice for its deck, what its owner has set for that deck, and what it has been taught. */
    DeckAdvice taught(String robot, String deck, DeckAdvice advice) { return new TaughtAdvice(advice, () -> lessons(robot), () -> off(robot), () -> ways(robot, deck)); }

    private synchronized Map<Habit, Habit.Way> ways(String robot, String deck) { return deck != null && pupils.containsKey(robot) ? pupils.get(robot).kept.ways().getOrDefault(deck, Map.of()) : Map.of(); }

    private synchronized Set<String> off(String robot) { return pupils.containsKey(robot) ? pupils.get(robot).kept.off() : Set.of(); }

    private synchronized List<Lesson> lessons(String robot) { return pupils.containsKey(robot) ? pupils.get(robot).kept.lessons() : List.of(); }

    /** The deck its owner wants it to play; empty to take them in turn. */
    synchronized Optional<OwnRobot.Known> deckOf(String robot) {
        return Optional.ofNullable(pupils.get(robot)).filter(pupil -> pupil.kept.deck() != null)
                .flatMap(pupil -> withSaved(pupil.robot).decks().stream().filter(known -> known.deck().name().equals(pupil.kept.deck())).findFirst());
    }

    /** Two decks can look the same as far as they have been seen, so the chosen one comes first. */
    private Optional<OwnRobot.Known> playedBy(Pupil pupil, GameView view) {
        return deckOf(pupil.robot.name()).flatMap(chosen -> new OwnRobot(pupil.robot.key(), pupil.robot.name(), pupil.robot.owner(), List.of(chosen)).known(view)).or(() -> withSaved(pupil.robot).known(view));
    }

    /** What it plays by in a game that has begun before the server was started. */
    DeckAdvice adviceFor(String robot, GameView view) {
        Optional<OwnRobot.Known> deck;
        synchronized (this) { deck = playedBy(pupils.get(robot), view); }
        return taught(robot, deck.map(known -> known.deck().name()).orElse(null), deck.map(OwnRobot.Known::advice).orElse(DeckAdvice.NONE));
    }

    /** Every deck has concepts of its own, so those its owner has saved are played by rules of thumb. One with the name of a deck it knows is that deck. */
    private OwnRobot withSaved(OwnRobot robot) {
        return robot.with(saved.apply(robot.owner()).stream().filter(deck -> !deck.rulesets().isEmpty() && robot.decks().stream().noneMatch(known -> known.deck().name().equals(deck.name())))
                .map(deck -> new OwnRobot.Known(new DeckLibrary.SharedDeck(deck.id(), deck.name(), null, deck.main(), deck.sideboard(), deck.rulesets()), DeckAdvice.NONE)).toList());
    }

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
        playedBy(pupil, view).ifPresent(known -> seen.put("deck", known.deck().name()));
        seen.put("turn", view.turn());
        pupil.seen.put(moment.id(), seen);
        while (pupil.moments.size() > MOST_MOMENTS) pupil.seen.remove(pupil.moments.removeLast().id());
    }

    /** Keeps how a game against the owner ended. Safe to call again for the same game. */
    synchronized void finished(String robot, GameView view) {
        Pupil pupil = pupils.get(robot);
        if (pupil == null || view.winner() == null || pupil.kept.results().stream().anyMatch(result -> result.game().equals(view.gameId()))) return;
        List<Result> results = new ArrayList<>(pupil.kept.results());
        results.addFirst(new Result(view.gameId(), time.instant(), playedBy(pupil, view).map(known -> known.deck().name()).orElse("A deck from a draft"), view.winner().equals(view.you()), view.turn(), (int) pupil.kept.lessons().stream().filter(Lesson::on).count()));
        keep(pupil, new Kept(pupil.kept.deck(), pupil.kept.lessons(), results.stream().limit(MOST_RESULTS).toList(), pupil.kept.notes(), pupil.kept.off(), pupil.kept.ways()));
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
        List<String> deck = own.known(robot.view).stream().flatMap(known -> known.deck().main().keySet().stream()).filter(name -> !BASIC.contains(name)).sorted().toList();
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
        return new SchoolView(pupil.robot.name(), names(pupil.robot.decks()), names(withSaved(pupil.robot).decks().stream().skip(pupil.robot.decks().size()).toList()),
                deckOf(pupil.robot.name()).map(known -> known.deck().name()).orElse(null), known(pupil),
                Stream.of(Habit.values()).map(habit -> new HabitView(habit, habit.title(), habit.choices())).toList(), pupil.kept.ways(),
                pupil.kept.lessons(), pupil.kept.results(), pupil.notes.reversed().stream().map(RobotSchool::noteOf).toList(),
                sees ? List.copyOf(pupil.moments) : List.of());
    }

    private static List<String> names(List<OwnRobot.Known> decks) { return decks.stream().map(known -> known.deck().name()).toList(); }

    private static List<Known> known(Pupil pupil) {
        return Stream.concat(pupil.robot.decks().stream().flatMap(known -> known.advice().concepts().stream().map(concept -> known(pupil, known.deck().name(), concept))),
                pupil.robot.drafting().stream().map(concept -> known(pupil, OwnRobot.IN_A_DRAFT, concept))).toList();
    }

    private static Known known(Pupil pupil, String deck, Concept concept) { return new Known(concept.id(), deck, concept.title(), concept.text(), !pupil.kept.off().contains(concept.id())); }

    /** Whether it drafts by the plan it has, which its owner can turn off. */
    synchronized boolean draftsByPlan(String robot) {
        Pupil pupil = pupils.get(robot);
        return pupil != null && known(pupil).stream().anyMatch(known -> known.id().equals(OwnRobot.DRAFT_PLAN) && known.on());
    }

    /** Turns something the robot knew from the beginning off or on. */
    synchronized void turn(String owner, String concept, boolean on) {
        Pupil pupil = pupilOf(owner);
        if (known(pupil).stream().noneMatch(known -> known.id().equals(concept))) throw new GameRuleViolation("The robot does not know that");
        Set<String> off = new java.util.HashSet<>(pupil.kept.off());
        if (on) off.remove(concept);
        else off.add(concept);
        keep(pupil, new Kept(pupil.kept.deck(), pupil.kept.lessons(), pupil.kept.results(), pupil.kept.notes(), off, pupil.kept.ways()));
    }

    /** Sets how the robot plays one of its decks. It holds from its next decision. */
    synchronized void set(String owner, String deck, Habit habit, Habit.Way way) {
        Pupil pupil = pupilOf(owner);
        requireDeck(pupil, deck);
        if (habit == null || habit.choices().stream().noneMatch(choice -> choice.way() == way)) throw new GameRuleViolation("The robot cannot do that");
        Map<String, Map<Habit, Habit.Way>> ways = new java.util.TreeMap<>(pupil.kept.ways());
        Map<Habit, Habit.Way> ofDeck = new java.util.EnumMap<>(Habit.class);
        ofDeck.putAll(ways.getOrDefault(deck, Map.of()));
        if (way == Habit.Way.USUAL) ofDeck.remove(habit);
        else ofDeck.put(habit, way);
        if (ofDeck.isEmpty()) ways.remove(deck);
        else ways.put(deck, ofDeck);
        keep(pupil, new Kept(pupil.kept.deck(), pupil.kept.lessons(), pupil.kept.results(), pupil.kept.notes(), pupil.kept.off(), ways));
    }

    private void requireDeck(Pupil pupil, String deck) {
        if (withSaved(pupil.robot).decks().stream().noneMatch(known -> known.deck().name().equals(deck))) throw new GameRuleViolation("The robot does not have that deck");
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
        if (deck != null) requireDeck(pupil, deck);
        keep(pupil, new Kept(deck, pupil.kept.lessons(), pupil.kept.results(), pupil.kept.notes(), pupil.kept.off(), pupil.kept.ways()));
    }

    /** Words for whoever builds the robot, about what cannot be said as a lesson. They are kept with what the robot saw. @param moment may be null */
    synchronized void note(String owner, UUID playing, UUID moment, String text) {
        Pupil pupil = pupilOf(owner);
        requireWords(text);
        if (pupil.notes.size() >= MOST_NOTES) throw new GameRuleViolation("There are " + MOST_NOTES + " notes already");
        ObjectNode note = moment == null ? SavedGame.JSON.createObjectNode() : pupil.seen.get(momentOf(pupil, playing, moment).id()).deepCopy();
        note.put("id", UUID.randomUUID().toString()).put("at", time.instant().toString()).put("text", text.strip());
        keepNotes(pupil, Stream.concat(pupil.notes.stream(), Stream.of(note)).toList());
    }

    /** @param text null to take the note away */
    synchronized void changeNote(String owner, UUID id, String text) {
        Pupil pupil = pupilOf(owner);
        if (text != null) requireWords(text);
        if (pupil.notes.stream().noneMatch(note -> noteOf(note).id().equals(id))) throw new GameRuleViolation("There is no such note");
        List<ObjectNode> notes = new ArrayList<>();
        for (ObjectNode note : pupil.notes) {
            if (!noteOf(note).id().equals(id)) notes.add(note);
            else if (text != null) {
                ObjectNode changed = note.deepCopy().put("text", text.strip()).put("changed", time.instant().toString());
                // What was built was about the old words.
                changed.remove("built");
                notes.add(changed);
            }
        }
        keepNotes(pupil, notes);
    }

    private static void requireWords(String text) {
        if (text == null || text.isBlank() || text.length() > MOST_LETTERS) throw new GameRuleViolation("Write something, with at most " + MOST_LETTERS + " letters");
    }

    /** The first notes were kept without an id. */
    private static Note noteOf(ObjectNode note) {
        String at = note.get("at").asString();
        return new Note(note.has("id") ? UUID.fromString(note.get("id").asString()) : UUID.nameUUIDFromBytes(at.getBytes(StandardCharsets.UTF_8)), Instant.parse(at),
                note.has("changed") ? Instant.parse(note.get("changed").asString()) : null, note.get("text").asString(), note.has("built") ? note.get("built").asString() : null,
                note.has("deck") ? note.get("deck").asString() : null, note.has("turn") ? note.get("turn").asInt() : null);
    }

    private void keepNotes(Pupil pupil, List<ObjectNode> notes) {
        StringBuilder lines = new StringBuilder();
        for (ObjectNode note : notes) lines.append(SavedGame.JSON.writeValueAsString((JsonNode) note)).append('\n');
        try {
            replace(notes(pupil.robot), lines.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException failure) {
            LOG.error("The notes about {} could not be kept", pupil.robot.name(), failure);
            throw new GameRuleViolation("The note could not be kept");
        }
        pupil.notes = List.copyOf(notes);
        keep(pupil, new Kept(pupil.kept.deck(), pupil.kept.lessons(), pupil.kept.results(), notes.size(), pupil.kept.off(), pupil.kept.ways()));
    }

    private static Moment momentOf(Pupil pupil, UUID playing, UUID moment) {
        return pupil.moments.stream().filter(one -> playing != null && playing.equals(pupil.game) && one.id().equals(moment)).findFirst().orElseThrow(() -> new GameRuleViolation("That is too long ago"));
    }

    private void keep(Pupil pupil, List<Lesson> lessons) { keep(pupil, new Kept(pupil.kept.deck(), List.copyOf(lessons), pupil.kept.results(), pupil.kept.notes(), pupil.kept.off(), pupil.kept.ways())); }

    /** The old file is only replaced by a whole new one. */
    private void replace(Path file, byte[] content) throws IOException {
        Path next = file.resolveSibling(file.getFileName() + ".new");
        Files.createDirectories(folder);
        Files.write(next, content);
        Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private void keep(Pupil pupil, Kept kept) {
        try {
            replace(file(pupil.robot), SavedGame.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(kept));
        } catch (IOException | RuntimeException failure) {
            LOG.error("The lessons of {} could not be kept", pupil.robot.name(), failure);
            throw new GameRuleViolation("The robot could not remember that");
        }
        pupil.kept = kept;
    }

    private Path file(OwnRobot robot) { return folder.resolve(robot.key() + ".json"); }

    private Path notes(OwnRobot robot) { return folder.resolve(robot.key() + "-notes.jsonl"); }
}
