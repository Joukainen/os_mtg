package org.osswe.mtg.network;

import org.osswe.mtg.engine.GameRuleViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** Carries out client commands. The messages are described in {@code docs/PROTOCOL.md}. */
@Component
public class GameCommandDispatcher {
    private static final Logger LOG = LoggerFactory.getLogger(GameCommandDispatcher.class);
    private static final Set<String> GAME_COMMANDS = Set.of("PING", "SYNC", "DECIDE", "SET_AUTOMATION", "CONCEDE", "CLAIM_WIN");

    /** The payload of {@code CREATE_GAME} and {@code JOIN_GAME}: the number of copies by card name. */
    record DeckPayload(Map<String, Integer> deck) {
        DeckPayload {
            if (deck == null || deck.containsValue(null)) throw new IllegalArgumentException("A deck is required");
        }
    }

    /** The payload of commands about another player. */
    record PlayerPayload(String player) {
        PlayerPayload {
            if (player == null) throw new IllegalArgumentException("A player is required");
        }
    }

    /** The payload of {@code SET_PROFILE}. */
    record ProfilePayload(String affiliation, Boolean hidden) {
        ProfilePayload {
            if (hidden == null) throw new IllegalArgumentException("hidden is required");
        }
    }

    private final GameLobby lobby;
    private final JsonMapper jsonMapper;

    public GameCommandDispatcher(GameLobby lobby, JsonMapper jsonMapper) {
        this.lobby = lobby;
        this.jsonMapper = jsonMapper;
    }

    /**
     * @param push delivers a message to all connections of a player
     * @return the direct answer to the sender, if there is one; accepted game commands are answered by a push
     */
    public Optional<ServerMessage> dispatch(String authenticatedPlayer, ClientCommand command, BiConsumer<String, ServerMessage> push) {
        Optional<ServerMessage> answer = carryOut(authenticatedPlayer, command, push);
        // The others see it when a player becomes free or busy. During a game nothing can change in the lobby.
        if (authenticatedPlayer != null && command != null && command.type() != null
                && (!GAME_COMMANDS.contains(command.type()) || lobby.roomOf(authenticatedPlayer).map(GameRoom::isFinished).orElse(true))) tellNews(push);
        return answer;
    }

    private Optional<ServerMessage> carryOut(String authenticatedPlayer, ClientCommand command, BiConsumer<String, ServerMessage> push) {
        if (command == null || command.commandId() == null || command.type() == null || command.type().isBlank()) {
            return error(command, "INVALID_COMMAND", "Command type and commandId are required");
        }
        if (authenticatedPlayer == null || authenticatedPlayer.isBlank()) {
            return error(command, "UNAUTHENTICATED", "An authenticated player session is required");
        }
        try {
            return switch (command.type()) {
                case "PING" -> Optional.of(ServerMessage.pong(command.commandId()));
                case "CREATE_GAME" -> Optional.of(ServerMessage.game("GAME_CREATED", command.commandId(),
                        lobby.create(authenticatedPlayer, payload(command, DeckPayload.class).deck()), null, null));
                case "JOIN_GAME" -> {
                    if (command.gameId() == null) throw new IllegalArgumentException("gameId is required");
                    lobby.join(authenticatedPlayer, command.gameId(), payload(command, DeckPayload.class).deck())
                            .begin(publisher(authenticatedPlayer, command, push));
                    yield Optional.empty();
                }
                case "SYNC" -> {
                    send(lobby.newsFor(authenticatedPlayer), push);
                    yield Optional.of(sync(authenticatedPlayer, command));
                }
                case "CHALLENGE" -> {
                    lobby.challenge(authenticatedPlayer, payload(command, PlayerPayload.class).player());
                    yield Optional.empty();
                }
                case "WITHDRAW_CHALLENGE" -> {
                    lobby.withdrawChallenge(authenticatedPlayer);
                    yield Optional.empty();
                }
                case "ACCEPT_CHALLENGE" -> {
                    lobby.accept(authenticatedPlayer, payload(command, PlayerPayload.class).player());
                    yield Optional.empty();
                }
                case "DECLINE_CHALLENGE" -> {
                    lobby.decline(authenticatedPlayer, payload(command, PlayerPayload.class).player());
                    yield Optional.empty();
                }
                case "CHOOSE_DECK" -> {
                    lobby.chooseDeck(authenticatedPlayer, payload(command, DeckPayload.class).deck())
                            .ifPresent(room -> room.begin(publisher(authenticatedPlayer, command, push)));
                    yield Optional.empty();
                }
                case "LEAVE_MATCH" -> {
                    lobby.leaveMatch(authenticatedPlayer);
                    yield Optional.empty();
                }
                case "SET_PROFILE" -> {
                    ProfilePayload profile = payload(command, ProfilePayload.class);
                    lobby.changeProfile(authenticatedPlayer, new Profiles.Profile(profile.affiliation(), profile.hidden()));
                    yield Optional.empty();
                }
                case "DECIDE" -> {
                    if (command.expectedRevision() == null) throw new IllegalArgumentException("expectedRevision is required");
                    room(authenticatedPlayer, command).decide(authenticatedPlayer, command.expectedRevision(),
                            payload(command, PlayerDecision.class), publisher(authenticatedPlayer, command, push));
                    yield Optional.empty();
                }
                case "SET_AUTOMATION" -> {
                    room(authenticatedPlayer, command).automate(authenticatedPlayer, payload(command, GameView.Automation.class),
                            view -> push.accept(authenticatedPlayer, snapshot(command, view)));
                    yield Optional.empty();
                }
                case "CONCEDE" -> {
                    room(authenticatedPlayer, command).concede(authenticatedPlayer, publisher(authenticatedPlayer, command, push));
                    yield Optional.empty();
                }
                case "CLAIM_WIN" -> {
                    room(authenticatedPlayer, command).claimWin(authenticatedPlayer, publisher(authenticatedPlayer, command, push));
                    yield Optional.empty();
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

    /** Tells the opponent when a player loses their last connection or comes back. */
    void connectionChanged(String player, BooleanSupplier connected, BiConsumer<String, ServerMessage> push) {
        lobby.connectionChanged(player, connected).ifPresent(room -> room.connected(player, connected,
                (opponent, clock) -> push.accept(opponent, ServerMessage.game("CLOCK", null, room.gameId(), null, jsonMapper.valueToTree(clock)))));
        tellNews(push);
    }

    /** Tells the players what has changed outside the games. Call it now and then, since challenges run out by themselves. */
    void tellNews(BiConsumer<String, ServerMessage> push) { send(lobby.news(), push); }

    private void send(GameLobby.News news, BiConsumer<String, ServerMessage> push) {
        news.views().forEach((player, view) -> push.accept(player, ServerMessage.game("LOBBY", null, null, news.number(), jsonMapper.valueToTree(view))));
    }

    private ServerMessage sync(String player, ClientCommand command) {
        // The game that has been agreed matters more than the last one.
        if (lobby.isChoosingDeck(player)) return ServerMessage.game("NO_GAME", command.commandId(), null, null, null);
        Optional<UUID> invitation = lobby.invitationOf(player);
        if (invitation.isPresent()) return ServerMessage.game("GAME_CREATED", command.commandId(), invitation.get(), null, null);
        return lobby.roomOf(player).map(room -> snapshot(command, room.view(player))).orElseGet(() -> ServerMessage.game("NO_GAME", command.commandId(), null, null, null));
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
