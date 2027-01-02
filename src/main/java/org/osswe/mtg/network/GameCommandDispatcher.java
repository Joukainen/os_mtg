package org.osswe.mtg.network;

import org.osswe.mtg.account.AttemptLimiter;
import org.osswe.mtg.account.Guest;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.CubeLibrary;
import org.osswe.mtg.deck.DeckLibrary;
import org.osswe.mtg.deck.LimitedLibrary;
import org.osswe.mtg.draft.DraftTable;
import org.osswe.mtg.engine.GameRuleViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Carries out client commands. The messages are described in {@code docs/PROTOCOL.md}. */
@Component
public class GameCommandDispatcher {
    private static final Logger LOG = LoggerFactory.getLogger(GameCommandDispatcher.class);
    private static final Set<String> GAME_COMMANDS = Set.of("PING", "SYNC", "ADDS_NUMBERS", "LOCK_NUMBER", "SHOW_NUMBER", "SHUFFLE_PROOF", "DECIDE", "SET_AUTOMATION", "CONCEDE", "CLAIM_WIN",
            "MY_ROBOT", "TEACH_ROBOT", "CHANGE_LESSON", "ROBOT_DECK", "NOTE_ROBOT", "CHANGE_NOTE", "TURN_CONCEPT", "SET_HABIT");

    /** All that somebody without an account can do. */
    private static final Set<String> GUEST_COMMANDS = Set.of("PING", "SYNC", "ADDS_NUMBERS", "LOCK_NUMBER", "SHOW_NUMBER", "SHUFFLE_PROOF", "DECIDE", "SET_AUTOMATION", "CONCEDE", "CLAIM_WIN", "TRY_ROBOT");

    /**
     * The payload of {@code CREATE_GAME}, {@code JOIN_GAME} and {@code CHOOSE_DECK}: the number of copies by card name.
     *
     * @param sideboard may be left out
     * @param bestOf    1 or 3 games; only for {@code CREATE_GAME}, and 1 if it is left out
     * @param ruleset   only for {@code CREATE_GAME} and {@code JOIN_GAME}, and {@code SWEDISH} if it is left out
     * @param limited   only for {@code CHOOSE_DECK}: the deck from a draft that {@code deck} is a part of
     */
    record DeckPayload(Map<String, Integer> deck, Map<String, Integer> sideboard, Integer bestOf, Ruleset ruleset, UUID limited) {
        DeckPayload {
            requireCards(deck, sideboard);
            if (ruleset == null) ruleset = Ruleset.SWEDISH;
            bestOf = checkedBestOf(bestOf);
        }
    }

    private static void requireCards(Map<String, Integer> deck, Map<String, Integer> sideboard) {
        if (deck == null || deck.containsValue(null)) throw new IllegalArgumentException("A deck is required");
        if (sideboard != null && sideboard.containsValue(null)) throw new IllegalArgumentException("The sideboard must say how many of each card");
    }

    private static int checkedBestOf(Integer bestOf) {
        if (bestOf == null) return 1;
        if (bestOf != 1 && bestOf != BestOfThree.GAMES) throw new IllegalArgumentException("bestOf must be 1 or " + BestOfThree.GAMES);
        return bestOf;
    }

    /**
     * The payload of {@code SIDEBOARD}.
     *
     * @param begin whether you begin the next game; only for the player who chooses, and may be left out
     */
    record SideboardPayload(Map<String, Integer> deck, Map<String, Integer> sideboard, Boolean begin) {
        SideboardPayload { requireCards(deck, sideboard); }
    }

    /** The payload of {@code CHALLENGE}. {@code bestOf} is 1 and {@code ruleset} is {@code SWEDISH} if they are left out, and {@code limited} is for decks from drafts. */
    record ChallengePayload(String player, Integer bestOf, Ruleset ruleset, Boolean limited) {
        ChallengePayload {
            if (player == null) throw new IllegalArgumentException("A player is required");
            if (ruleset == null) ruleset = Ruleset.SWEDISH;
            bestOf = checkedBestOf(bestOf);
        }
    }

    /**
     * The payload of {@code FIND_MATCH}. Ranked is always best of three by the Swedish rules, so that everybody has played the same game.
     *
     * @param bestOf  1 if it is left out, and 3 in ranked
     * @param ruleset {@code SWEDISH} if it is left out
     */
    record FindPayload(Rating.Kind kind, Map<String, Integer> deck, Map<String, Integer> sideboard, Integer bestOf, Ruleset ruleset) {
        FindPayload {
            requireCards(deck, sideboard);
            if (kind == null) throw new IllegalArgumentException("A kind is required");
            if (ruleset == null) ruleset = Ruleset.SWEDISH;
            bestOf = bestOf == null && kind == Rating.Kind.RANKED ? BestOfThree.GAMES : checkedBestOf(bestOf);
            if (kind == Rating.Kind.RANKED && (bestOf != BestOfThree.GAMES || ruleset != Ruleset.SWEDISH)) {
                throw new IllegalArgumentException("Ranked is best of three by the Swedish rules");
            }
        }
    }

    /** The payload of {@code TRY_ROBOT}. @param deck the id of one of the shared decks; null for the one that new players get */
    record TryPayload(UUID deck) {}

    /** The payload of commands about another player. */
    record PlayerPayload(String player) {
        PlayerPayload {
            if (player == null) throw new IllegalArgumentException("A player is required");
        }
    }

    /**
     * The payload of {@code OPEN_DRAFT}. {@code strong} is false and {@code bestOf} is 1 if they are left out.
     *
     * @param cube one that the player has saved. The cards in it then decide instead of {@code withPower} and {@code strong}
     * @param open whether two players choose rows and columns of open cards; false if it is left out
     */
    record OpenDraftPayload(Integer seats, Boolean withPower, Boolean strong, Integer bestOf, UUID cube, Boolean open) {
        OpenDraftPayload {
            if (seats == null || withPower == null && cube == null) throw new IllegalArgumentException("seats, and withPower or a cube, are required");
            if (strong == null) strong = false;
            if (open == null) open = false;
            bestOf = checkedBestOf(bestOf);
        }
    }

    /** The payload of {@code START_DRAFT}, which can be left out. */
    record StartDraftPayload(Boolean ownRobot) {}

    /** The payload of {@code JOIN_DRAFT} and {@code DECLINE_DRAFT}. */
    record JoinDraftPayload(UUID draft) {
        JoinDraftPayload {
            if (draft == null) throw new IllegalArgumentException("A draft is required");
        }
    }

    /** The payload of {@code PICK}. */
    record PickPayload(String card) {
        PickPayload {
            if (card == null) throw new IllegalArgumentException("A card is required");
        }
    }

    /** The payload of {@code TAKE_LINE}, in a draft of open cards. {@code line} is 0 to 2 for a row from the top, and 3 to 5 for a column from the left. */
    record TakeLinePayload(Integer grid, Integer line) {
        TakeLinePayload {
            if (grid == null || line == null) throw new IllegalArgumentException("A grid and a line are required");
        }
    }

    /** The payload of {@code BUILD_DECK}. */
    record BuildPayload(Map<String, Integer> deck, Boolean ready) {
        BuildPayload {
            requireCards(deck, null);
            if (ready == null) throw new IllegalArgumentException("ready is required");
        }
    }

    /** The payload of {@code LOCK_NUMBER}: the hash of the number that the player adds to the shuffle. */
    record LockPayload(String lock) {}

    /** The payload of {@code SHOW_NUMBER}. */
    record NumberPayload(String number) {}

    /** The payload of {@code TRAIN_ROBOTS}. */
    record LearningPayload(Boolean allowed) {
        LearningPayload {
            if (allowed == null) throw new IllegalArgumentException("allowed is required");
        }
    }

    /** The payload of {@code SET_PROFILE}. The avatar and the sleeves stay as they are if they are left out. */
    record ProfilePayload(String affiliation, String avatar, String sleeve, Boolean hidden) {
        ProfilePayload {
            if (hidden == null) throw new IllegalArgumentException("hidden is required");
        }
    }

    /** The payload of {@code UNLOCK_SLEEVE}. */
    record CodePayload(String code) {
        CodePayload {
            if (code == null || code.isBlank() || code.length() > 40) throw new IllegalArgumentException("code is required, with at most 40 characters");
        }
    }

    /** The payload of {@code MY_ROBOT}. */
    record LookPayload(Boolean looking) {}

    /** The payload of {@code TEACH_ROBOT}. */
    record TeachPayload(UUID moment, Lesson.Verdict verdict, Lesson.Deed deed, List<Lesson.Condition> when) {
        TeachPayload {
            if (moment == null || verdict == null || deed == null) throw new IllegalArgumentException("moment, verdict and deed are required");
            if (when != null && when.stream().anyMatch(java.util.Objects::isNull)) throw new IllegalArgumentException("A condition is missing");
        }
    }

    /** The payload of {@code CHANGE_LESSON}. @param on null to take it away */
    record LessonPayload(UUID lesson, Boolean on) {}

    /** The payload of {@code ROBOT_DECK}. @param deck null to take them in turn */
    record RobotDeckPayload(String deck) {}

    /** The payload of {@code NOTE_ROBOT}. @param moment may be null */
    record NotePayload(UUID moment, String text) {}
    /** The payload of {@code CHANGE_NOTE}. @param text null to take the note away */
    record ChangeNotePayload(UUID note, String text) {}
    /** The payload of {@code TURN_CONCEPT}. */
    record ConceptPayload(String concept, Boolean on) {}
    /** The payload of {@code SET_HABIT}. */
    record HabitPayload(String deck, Habit habit, Habit.Way way) {}

    private final GameLobby lobby;
    private final JsonMapper jsonMapper;
    private final TrainingGames training;
    private final RobotSchool school;
    /** The cubes that a player has saved. */
    private final BiFunction<String, UUID, Optional<DraftTable.OwnCube>> cubes;
    /** The decks from drafts that a player has kept. */
    private final BiFunction<String, UUID, Optional<DeckList>> limited;
    /** Whether everybody is told at once about what this player did. Otherwise only the player is, and the others within a second, together with all other news. */
    private final Predicate<String> toldAtOnce;
    /** The decks for everybody. */
    private List<DeckLibrary.SharedDeck> decks = List.of();

    @Autowired
    GameCommandDispatcher(GameLobby lobby, JsonMapper jsonMapper, TrainingGames training, RobotSchool school, CubeLibrary cubes, LimitedLibrary limited, DeckLibrary decks) {
        this(lobby, jsonMapper, training, school, fewAtOnce(Clock.systemUTC()), (player, id) -> cubes.find(player, id).map(cube -> new DraftTable.OwnCube(cube.name(), cube.cards())), limited::find);
        decks(decks.sharedDecks());
    }

    void decks(List<DeckLibrary.SharedDeck> decks) { this.decks = List.copyOf(decks); }

    /** Nobody who plays does so many things in the lobby. Somebody who does it on purpose would otherwise make work for the server for everybody who is online. */
    static Predicate<String> fewAtOnce(Clock clock) { return new AttemptLimiter(20, Duration.ofSeconds(10), clock)::allow; }

    GameCommandDispatcher(GameLobby lobby, JsonMapper jsonMapper, TrainingGames training, RobotSchool school, Predicate<String> toldAtOnce) {
        this(lobby, jsonMapper, training, school, toldAtOnce, (player, id) -> Optional.empty(), (player, id) -> Optional.empty());
    }

    GameCommandDispatcher(GameLobby lobby, JsonMapper jsonMapper, TrainingGames training, RobotSchool school, Predicate<String> toldAtOnce,
                          BiFunction<String, UUID, Optional<DraftTable.OwnCube>> cubes, BiFunction<String, UUID, Optional<DeckList>> limited) {
        this.cubes = cubes;
        this.limited = limited;
        this.toldAtOnce = toldAtOnce;
        this.school = school;
        this.lobby = lobby;
        this.jsonMapper = jsonMapper;
        this.training = training;
    }

    GameCommandDispatcher(GameLobby lobby, JsonMapper jsonMapper, TrainingGames training) { this(lobby, jsonMapper, training, RobotSchool.NONE, player -> true); }

    public GameCommandDispatcher(GameLobby lobby, JsonMapper jsonMapper) { this(lobby, jsonMapper, TrainingGames.NONE); }

    /**
     * @param push delivers a message to all connections of a player
     * @return the direct answer to the sender, if there is one; accepted game commands are answered by a push
     */
    public Optional<ServerMessage> dispatch(String authenticatedPlayer, ClientCommand command, BiConsumer<String, ServerMessage> push) {
        Optional<ServerMessage> answer = carryOut(authenticatedPlayer, command, push);
        // The others see it when a player becomes free or busy. During a game nothing can change in the lobby.
        // Something that was refused, or only a sign of life, has changed nothing, and telling everybody takes time.
        boolean changed = answer.map(ServerMessage::type).filter(type -> type.equals("ERROR") || type.equals("PONG")).isEmpty();
        if (changed && authenticatedPlayer != null && command != null && command.type() != null
                && (!GAME_COMMANDS.contains(command.type()) || lobby.roomOf(authenticatedPlayer).map(GameRoom::isFinished).orElse(true))) {
            if (toldAtOnce.test(authenticatedPlayer)) tellNews(push);
            else send(lobby.newsFor(authenticatedPlayer), push);
        }
        return answer;
    }

    private Optional<ServerMessage> carryOut(String authenticatedPlayer, ClientCommand command, BiConsumer<String, ServerMessage> push) {
        if (command == null || command.commandId() == null || command.type() == null || command.type().isBlank()) {
            return error(command, "INVALID_COMMAND", "Command type and commandId are required");
        }
        if (authenticatedPlayer == null || authenticatedPlayer.isBlank()) {
            return error(command, "UNAUTHENTICATED", "An authenticated player session is required");
        }
        if (Guest.isGuest(authenticatedPlayer) && !GUEST_COMMANDS.contains(command.type())) {
            return error(command, "NEEDS_ACCOUNT", "You need an account for this. It is free");
        }
        try {
            return switch (command.type()) {
                case "PING" -> Optional.of(ServerMessage.pong(command.commandId()));
                case "CREATE_GAME" -> {
                    DeckPayload cards = payload(command, DeckPayload.class);
                    yield Optional.of(ServerMessage.game("GAME_CREATED", command.commandId(),
                            lobby.create(authenticatedPlayer, cards.deck(), cards.sideboard(), new Terms(cards.bestOf(), cards.ruleset())), null, null));
                }
                case "JOIN_GAME" -> {
                    if (command.gameId() == null) throw new IllegalArgumentException("gameId is required");
                    DeckPayload cards = payload(command, DeckPayload.class);
                    prepare(lobby.join(authenticatedPlayer, command.gameId(), cards.deck(), cards.sideboard(), cards.ruleset()),
                            publisher(authenticatedPlayer, command, push), push);
                    yield Optional.empty();
                }
                case "SYNC" -> {
                    send(lobby.newsFor(authenticatedPlayer), push);
                    lobby.roomOf(authenticatedPlayer).ifPresent(room -> room.remind(authenticatedPlayer, asker(room, push)));
                    yield Optional.of(sync(authenticatedPlayer, command));
                }
                case "ADDS_NUMBERS" -> {
                    lobby.addsNumbers(authenticatedPlayer);
                    yield Optional.empty();
                }
                case "LOCK_NUMBER" -> {
                    GameRoom room = room(authenticatedPlayer, command);
                    room.lockNumber(authenticatedPlayer, payload(command, LockPayload.class).lock(), lobby.now(), asker(room, push), publisher(null, null, push));
                    yield Optional.empty();
                }
                case "SHOW_NUMBER" -> {
                    GameRoom room = room(authenticatedPlayer, command);
                    room.showNumber(authenticatedPlayer, payload(command, NumberPayload.class).number(), lobby.now(), asker(room, push), publisher(null, null, push));
                    yield Optional.empty();
                }
                case "SHUFFLE_PROOF" -> {
                    GameRoom room = room(authenticatedPlayer, command);
                    yield Optional.of(ServerMessage.game("SHUFFLE_PROOF", command.commandId(), room.gameId(), null, jsonMapper.valueToTree(room.proof())));
                }
                case "CHALLENGE" -> {
                    ChallengePayload challenge = payload(command, ChallengePayload.class);
                    lobby.challenge(authenticatedPlayer, challenge.player(), new Terms(challenge.bestOf(), challenge.ruleset(), Boolean.TRUE.equals(challenge.limited()) ? Terms.Format.LIMITED : Terms.Format.CONSTRUCTED));
                    yield Optional.empty();
                }
                case "CHALLENGE_IN_LEAGUE" -> {
                    lobby.challengeInLeague(authenticatedPlayer, payload(command, PlayerPayload.class).player())
                            .ifPresent(room -> prepare(room, publisher(authenticatedPlayer, command, push), push));
                    yield Optional.empty();
                }
                case "TRY_ROBOT" -> {
                    UUID deck = payload(command, TryPayload.class).deck();
                    prepare(lobby.tryRobot(authenticatedPlayer, deck, decks), publisher(authenticatedPlayer, command, push), push);
                    yield Optional.empty();
                }
                case "WITHDRAW_CHALLENGE" -> {
                    lobby.withdrawChallenge(authenticatedPlayer);
                    yield Optional.empty();
                }
                case "ACCEPT_CHALLENGE" -> {
                    lobby.accept(authenticatedPlayer, payload(command, PlayerPayload.class).player())
                            .ifPresent(room -> prepare(room, publisher(authenticatedPlayer, command, push), push));
                    yield Optional.empty();
                }
                case "PLAY_DRAFT_AGAIN" -> {
                    lobby.playDraftAgain(authenticatedPlayer, payload(command, PlayerPayload.class).player())
                            .ifPresent(room -> prepare(room, publisher(authenticatedPlayer, command, push), push));
                    yield Optional.empty();
                }
                case "DECLINE_CHALLENGE" -> {
                    lobby.decline(authenticatedPlayer, payload(command, PlayerPayload.class).player());
                    yield Optional.empty();
                }
                case "FIND_MATCH" -> {
                    FindPayload search = payload(command, FindPayload.class);
                    lobby.findMatch(authenticatedPlayer, search.deck(), search.sideboard(), search.kind(), new Terms(search.bestOf(), search.ruleset()));
                    yield Optional.empty();
                }
                case "STOP_SEARCH" -> {
                    lobby.stopSearch(authenticatedPlayer);
                    yield Optional.empty();
                }
                case "CHOOSE_DECK" -> {
                    DeckPayload cards = payload(command, DeckPayload.class);
                    Optional<GameRoom> agreed = cards.limited() == null ? lobby.chooseDeck(authenticatedPlayer, cards.deck(), cards.sideboard())
                            : lobby.chooseLimitedDeck(authenticatedPlayer, limited.apply(authenticatedPlayer, cards.limited()).orElseThrow(() -> new GameRuleViolation("You have no such deck")), cards.deck());
                    agreed.ifPresent(room -> prepare(room, publisher(authenticatedPlayer, command, push), push));
                    yield Optional.empty();
                }
                case "LEAVE_MATCH" -> {
                    lobby.leaveMatch(authenticatedPlayer);
                    lobby.roomOf(authenticatedPlayer).ifPresent(room -> room.leaveMatch(authenticatedPlayer, matchPublisher(room, push)));
                    yield Optional.empty();
                }
                case "SIDEBOARD" -> {
                    SideboardPayload cards = payload(command, SideboardPayload.class);
                    GameRoom room = room(authenticatedPlayer, command);
                    // The next game starts when the news are told, right after this.
                    room.sideboard(authenticatedPlayer, cards.deck(), cards.sideboard(), cards.begin(), matchPublisher(room, push));
                    yield Optional.empty();
                }
                case "OPEN_DRAFT" -> {
                    OpenDraftPayload draft = payload(command, OpenDraftPayload.class);
                    DraftTable.Options options = draft.cube() == null ? new DraftTable.Options(draft.seats(), draft.withPower(), draft.strong(), draft.bestOf())
                            : new DraftTable.Options(draft.seats(), draft.bestOf(), cubes.apply(authenticatedPlayer, draft.cube()).orElseThrow(() -> new GameRuleViolation("You have no such cube")));
                    lobby.openDraft(authenticatedPlayer, draft.open() ? options.asGrid() : options);
                    yield Optional.empty();
                }
                case "JOIN_DRAFT" -> {
                    lobby.joinDraft(authenticatedPlayer, payload(command, JoinDraftPayload.class).draft());
                    yield Optional.empty();
                }
                case "INVITE_TO_DRAFT" -> {
                    lobby.inviteToDraft(authenticatedPlayer, payload(command, PlayerPayload.class).player());
                    yield Optional.empty();
                }
                case "DECLINE_DRAFT" -> {
                    lobby.declineDraft(authenticatedPlayer, payload(command, JoinDraftPayload.class).draft());
                    yield Optional.empty();
                }
                case "LEAVE_DRAFT" -> {
                    lobby.leaveDraft(authenticatedPlayer);
                    yield Optional.empty();
                }
                case "START_DRAFT" -> {
                    StartDraftPayload wanted = command.payload() == null || command.payload().isNull() ? null : payload(command, StartDraftPayload.class);
                    lobby.startDraft(authenticatedPlayer, wanted != null && Boolean.TRUE.equals(wanted.ownRobot()));
                    yield Optional.empty();
                }
                case "PICK" -> {
                    lobby.pick(authenticatedPlayer, payload(command, PickPayload.class).card());
                    yield Optional.empty();
                }
                case "TAKE_LINE" -> {
                    TakeLinePayload chosen = payload(command, TakeLinePayload.class);
                    lobby.takeLine(authenticatedPlayer, chosen.grid(), chosen.line());
                    yield Optional.empty();
                }
                case "BUILD_DECK" -> {
                    BuildPayload cards = payload(command, BuildPayload.class);
                    lobby.buildDeck(authenticatedPlayer, cards.deck(), cards.ready());
                    yield Optional.empty();
                }
                case "TRAIN_ROBOTS" -> {
                    lobby.allowLearning(authenticatedPlayer, payload(command, LearningPayload.class).allowed());
                    yield Optional.empty();
                }
                case "READY_FOR_MATCH" -> {
                    lobby.readyForDraftMatch(authenticatedPlayer);
                    yield Optional.empty();
                }
                case "SET_PROFILE" -> {
                    ProfilePayload profile = payload(command, ProfilePayload.class);
                    lobby.changeProfile(authenticatedPlayer, profile.affiliation(), profile.avatar(), profile.sleeve(), profile.hidden());
                    yield Optional.empty();
                }
                case "UNLOCK_SLEEVE" -> {
                    lobby.unlockSleeve(authenticatedPlayer, payload(command, CodePayload.class).code());
                    yield Optional.empty();
                }
                case "DECIDE" -> {
                    if (command.expectedRevision() == null) throw new IllegalArgumentException("expectedRevision is required");
                    GameRoom room = room(authenticatedPlayer, command);
                    PlayerDecision decision = payload(command, PlayerDecision.class);
                    GameView seen = training.keeps(authenticatedPlayer) ? room.view(authenticatedPlayer) : null;
                    room.decide(authenticatedPlayer, command.expectedRevision(), decision, publisher(authenticatedPlayer, command, push));
                    // An accepted decision is about the revision that the player expected.
                    if (seen != null && seen.revision() == command.expectedRevision()) {
                        training.decided(authenticatedPlayer, room.gameId(), jsonMapper.valueToTree(seen), command.payload());
                    }
                    keepResult(room);
                    yield Optional.empty();
                }
                case "SET_AUTOMATION" -> {
                    room(authenticatedPlayer, command).automate(authenticatedPlayer, payload(command, GameView.Automation.class),
                            view -> push.accept(authenticatedPlayer, snapshot(command, view)));
                    yield Optional.empty();
                }
                case "CONCEDE" -> {
                    GameRoom room = room(authenticatedPlayer, command);
                    room.concede(authenticatedPlayer, publisher(authenticatedPlayer, command, push));
                    keepResult(room);
                    yield Optional.empty();
                }
                case "CLAIM_WIN" -> {
                    GameRoom room = room(authenticatedPlayer, command);
                    room.claimWin(authenticatedPlayer, publisher(authenticatedPlayer, command, push));
                    keepResult(room);
                    yield Optional.empty();
                }
                case "MY_ROBOT" -> Optional.of(myRobot(authenticatedPlayer, command, Boolean.TRUE.equals(payload(command, LookPayload.class).looking())));
                case "TEACH_ROBOT" -> {
                    TeachPayload lesson = payload(command, TeachPayload.class);
                    school.teach(authenticatedPlayer, gameOf(authenticatedPlayer), lesson.moment(), lesson.verdict(), lesson.deed(), lesson.when());
                    yield Optional.of(myRobot(authenticatedPlayer, command, school.isLooking(authenticatedPlayer)));
                }
                case "CHANGE_LESSON" -> {
                    LessonPayload lesson = payload(command, LessonPayload.class);
                    school.change(authenticatedPlayer, lesson.lesson(), lesson.on());
                    yield Optional.of(myRobot(authenticatedPlayer, command, school.isLooking(authenticatedPlayer)));
                }
                case "ROBOT_DECK" -> {
                    school.choose(authenticatedPlayer, payload(command, RobotDeckPayload.class).deck());
                    yield Optional.of(myRobot(authenticatedPlayer, command, false));
                }
                case "NOTE_ROBOT" -> {
                    NotePayload note = payload(command, NotePayload.class);
                    school.note(authenticatedPlayer, gameOf(authenticatedPlayer), note.moment(), note.text());
                    yield Optional.of(myRobot(authenticatedPlayer, command, school.isLooking(authenticatedPlayer)));
                }
                case "TURN_CONCEPT" -> {
                    ConceptPayload concept = payload(command, ConceptPayload.class);
                    school.turn(authenticatedPlayer, concept.concept(), Boolean.TRUE.equals(concept.on()));
                    yield Optional.of(myRobot(authenticatedPlayer, command, school.isLooking(authenticatedPlayer)));
                }
                case "SET_HABIT" -> {
                    HabitPayload set = payload(command, HabitPayload.class);
                    school.set(authenticatedPlayer, set.deck(), set.habit(), set.way());
                    yield Optional.of(myRobot(authenticatedPlayer, command, school.isLooking(authenticatedPlayer)));
                }
                case "CHANGE_NOTE" -> {
                    ChangeNotePayload note = payload(command, ChangeNotePayload.class);
                    school.changeNote(authenticatedPlayer, note.note(), note.text());
                    yield Optional.of(myRobot(authenticatedPlayer, command, school.isLooking(authenticatedPlayer)));
                }
                default -> error(command, "UNKNOWN_COMMAND", "Unknown command type");
            };
        } catch (GameRoom.StaleRevision stale) {
            return error(command, "STALE_REVISION", stale.getMessage());
        } catch (GameRoom.ConfirmPayment ask) {
            return Optional.of(ServerMessage.game("CONFIRM_PAYMENT", command.commandId(), command.gameId(), command.expectedRevision(), jsonMapper.valueToTree(ask.payment())));
        } catch (GameRuleViolation illegal) {
            return error(command, "ILLEGAL_ACTION", illegal.getMessage());
        } catch (JacksonException malformed) {
            return error(command, "INVALID_PAYLOAD", "The payload does not match the command");
        } catch (IllegalArgumentException invalid) {
            return error(command, "INVALID_PAYLOAD", invalid.getMessage());
        } catch (RuntimeException unexpected) {
            LOG.error("Command {} failed", command.type(), unexpected);
            return error(command, "INTERNAL_ERROR", "The server could not carry out the command");
        }
    }

    private UUID gameOf(String player) { return lobby.roomOf(player).map(GameRoom::gameId).orElse(null); }

    private ServerMessage myRobot(String owner, ClientCommand command, boolean looking) {
        ObjectNode view = jsonMapper.valueToTree(school.view(owner, gameOf(owner), looking));
        return ServerMessage.game("MY_ROBOT", command.commandId(), null, null, view.put("drafts", training.draftsOf(owner)));
    }

    private void keepResult(GameRoom room) {
        if (!room.isFinished()) return;
        for (String player : room.players()) {
            if (training.keeps(player)) training.finished(player, room.gameId(), jsonMapper.valueToTree(room.view(player)));
            // Its next match in a draft can begin before it has seen the end of this one.
            if (school.isLesson(player, room.players())) school.finished(player, room.view(player));
        }
    }

    /** Tells the opponent when a player loses their last connection or comes back. */
    void connectionChanged(String player, BooleanSupplier connected, BiConsumer<String, ServerMessage> push) {
        lobby.connectionChanged(player, connected).ifPresent(room -> room.connected(player, connected,
                (opponent, clock) -> push.accept(opponent, ServerMessage.game("CLOCK", null, room.gameId(), null, jsonMapper.valueToTree(clock)))));
        if (toldAtOnce.test(player)) tellNews(push);
    }

    /** Who can see what the camera of this player shows now. Nobody can, except while a real card is flipped. */
    Optional<String> seesFlipOf(String player) { return lobby.roomOf(player).flatMap(room -> room.seesFlipOf(player)); }

    /**
     * Tells the players what has changed outside the games, goes on with the drafts, and starts the games that are ready.
     * Call it often, since the time for picks, sideboards and challenges runs out by itself.
     */
    void tellNews(BiConsumer<String, ServerMessage> push) {
        lobby.startNextGames().forEach(room -> prepare(room, publisher(null, null, push), push));
        lobby.notDealt().forEach(room -> room.goOn(lobby.now(), asker(room, push), publisher(null, null, push)));
        send(lobby.news(), push);
    }

    /** Deals the cards, after the players have added their numbers. */
    private void prepare(GameRoom room, BiConsumer<String, GameRoom.Update> publish, BiConsumer<String, ServerMessage> push) {
        room.prepare(lobby.addingNumbers(room), lobby.now(), asker(room, push), publish);
    }

    private BiConsumer<String, GameRoom.AddNumber> asker(GameRoom room, BiConsumer<String, ServerMessage> push) {
        return (player, asked) -> push.accept(player, ServerMessage.game("ADD_NUMBER", null, room.gameId(), null, jsonMapper.valueToTree(asked)));
    }

    private BiConsumer<String, GameView.MatchView> matchPublisher(GameRoom room, BiConsumer<String, ServerMessage> push) {
        return (player, match) -> push.accept(player, ServerMessage.game("MATCH", null, room.gameId(), null, jsonMapper.valueToTree(match)));
    }

    private void send(GameLobby.News news, BiConsumer<String, ServerMessage> push) {
        news.views().forEach((player, view) -> push.accept(player, ServerMessage.game("LOBBY", null, null, news.number(), jsonMapper.valueToTree(view))));
        news.drafts().forEach((player, view) -> push.accept(player, ServerMessage.game("DRAFT", null, null, news.number(), jsonMapper.valueToTree(view))));
    }

    private ServerMessage sync(String player, ClientCommand command) {
        // The game that has been agreed matters more than the last one.
        if (lobby.isChoosingDeck(player)) return ServerMessage.game("NO_GAME", command.commandId(), null, null, null);
        Optional<UUID> invitation = lobby.invitationOf(player);
        if (invitation.isPresent()) return ServerMessage.game("GAME_CREATED", command.commandId(), invitation.get(), null, null);
        // A game that is over is only shown again to somebody who was looking at it when the connection was lost.
        return lobby.roomOf(player).filter(GameRoom::isDealt).filter(room -> !room.isOver() || room.gameId().equals(command.gameId())).map(room -> snapshot(command, room.view(player))).orElseGet(() -> ServerMessage.game("NO_GAME", command.commandId(), null, null, null));
    }

    private ServerMessage snapshot(ClientCommand command, GameView view) {
        return ServerMessage.game("GAME_SNAPSHOT", command.commandId(), view.gameId(), view.revision(),
                jsonMapper.valueToTree(Map.of("view", view)));
    }

    private GameRoom room(String player, ClientCommand command) {
        return lobby.roomOf(player).filter(room -> room.gameId().equals(command.gameId()))
                .orElseThrow(() -> new GameRuleViolation("You are not in this game"));
    }

    private BiConsumer<String, GameRoom.Update> publisher(String sender, ClientCommand command, BiConsumer<String, ServerMessage> push) {
        // Only the sender sees the command id, which tells the client that its command was accepted.
        return (player, update) -> push.accept(player, ServerMessage.game("GAME_UPDATE",
                player.equals(sender) ? command.commandId() : null, update.view().gameId(), update.view().revision(),
                jsonMapper.valueToTree(update)));
    }

    private <T> T payload(ClientCommand command, Class<T> type) {
        if (command.payload() == null || command.payload().isNull()) throw new IllegalArgumentException("A payload is required");
        return jsonMapper.treeToValue(command.payload(), type);
    }

    private static Optional<ServerMessage> error(ClientCommand command, String code, String message) {
        return Optional.of(ServerMessage.error(command == null ? null : command.commandId(), code, message));
    }
}
