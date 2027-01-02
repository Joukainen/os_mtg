package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.InstantSource;
import java.util.Optional;

@Component
public class GameWebSocketHandler extends TextWebSocketHandler {
    private static final Logger LOG = LoggerFactory.getLogger(GameWebSocketHandler.class);

    private final JsonMapper jsonMapper;
    private final GameCommandDispatcher dispatcher;
    private final PlayerConnections connections;
    private final MessageLimiter limiter = new MessageLimiter(InstantSource.system());

    /** The largest picture from a camera, in bytes, and how many of them are passed on. */
    static final int LARGEST_PICTURE = 64_000, PICTURES_AT_ONCE = 20, PICTURES_EACH_SECOND = 15;
    private final MessageLimiter pictures = new MessageLimiter(InstantSource.system(), PICTURES_AT_ONCE, PICTURES_EACH_SECOND);

    public GameWebSocketHandler(JsonMapper jsonMapper, GameCommandDispatcher dispatcher, PlayerConnections connections) {
        this.jsonMapper = jsonMapper;
        this.dispatcher = dispatcher;
        this.connections = connections;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        if (session.getPrincipal() == null) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Authenticated session required"));
            return;
        }
        Optional<CloseStatus> refusal = ClientProtocol.refusal(session.getUri());
        if (refusal.isPresent()) {
            session.close(refusal.get());
            return;
        }
        if (!connections.open(session.getPrincipal().getName(), session)) {
            session.close(CloseStatus.SERVICE_OVERLOAD.withReason("Too many windows are open"));
            return;
        }
        session.setBinaryMessageSizeLimit(LARGEST_PICTURE);
        connectionChanged(session);
    }

    /** The other player is told whether this one is there. */
    private void connectionChanged(WebSocketSession session) {
        if (session.getPrincipal() == null) return;
        String player = session.getPrincipal().getName();
        dispatcher.connectionChanged(player, () -> connections.isConnected(player), connections::sendToPlayer);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connections.close(session);
        connectionChanged(session);
    }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) { connections.heardFrom(session); }

    /** Finds connections that were lost without being closed, for example when a computer goes to sleep. It also keeps a proxy from closing quiet ones. */
    @Scheduled(fixedDelay = 20_000)
    void checkConnections() {
        limiter.removeOld();
        pictures.removeOld();
        for (WebSocketSession silent : connections.pingAll()) {
            connections.close(silent);
            connectionChanged(silent);
            try {
                silent.close(CloseStatus.SESSION_NOT_RELIABLE);
            } catch (IOException | RuntimeException alreadyGone) {
                LOG.debug("Could not close connection {}", silent.getId(), alreadyGone);
            }
        }
    }

    /** The time for picks in a draft, sideboards and challenges runs out by itself. */
    @Scheduled(fixedDelay = 1_000)
    void tellNews() { dispatcher.tellNews(connections::sendToPlayer); }

    /**
     * A picture from the camera of a player who flips a real card. It goes straight on to the opponent, and is kept nowhere. All other
     * pictures are thrown away without an answer, since the last ones are often on their way when the flip is over.
     */
    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage picture) {
        if (session.getPrincipal() == null) {
            close(session, CloseStatus.POLICY_VIOLATION.withReason("Authenticated session required"));
            return;
        }
        String player = session.getPrincipal().getName();
        switch (pictures.next(player)) {
            case ACCEPT -> { if (isJpeg(picture.getPayload())) dispatcher.seesFlipOf(player).ifPresent(opponent -> connections.sendPicture(opponent, picture)); }
            case REFUSE -> { }
            case DISCONNECT -> close(session, CloseStatus.SERVICE_OVERLOAD.withReason("Too many pictures"));
        }
    }

    private static void close(WebSocketSession session, CloseStatus reason) {
        try {
            session.close(reason);
        } catch (IOException alreadyGone) {
            LOG.debug("Could not close connection {}", session.getId(), alreadyGone);
        }
    }

    static boolean isJpeg(ByteBuffer picture) {
        return picture.remaining() > 3 && picture.get(picture.position()) == (byte) 0xFF && picture.get(picture.position() + 1) == (byte) 0xD8 && picture.get(picture.position() + 2) == (byte) 0xFF;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        if (session.getPrincipal() == null) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Authenticated session required"));
            return;
        }
        switch (limiter.next(session.getPrincipal().getName())) {
            case ACCEPT -> { }
            case REFUSE -> {
                connections.reply(session, ServerMessage.error(null, "TOO_MANY_MESSAGES", "Too many messages. Wait a moment"));
                return;
            }
            case DISCONNECT -> {
                session.close(CloseStatus.SERVICE_OVERLOAD.withReason("Too many messages"));
                return;
            }
        }
        try {
            ClientCommand command = jsonMapper.readValue(message.getPayload(), ClientCommand.class);
            dispatcher.dispatch(session.getPrincipal().getName(), command, connections::sendToPlayer)
                    .ifPresent(answer -> connections.reply(session, answer));
        } catch (JacksonException exception) {
            connections.reply(session, ServerMessage.error(null, "INVALID_JSON", "Message must be a valid command envelope"));
        }
    }
}
