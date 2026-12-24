package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The open connections of each logged-in player. A player may have several, for example two browser tabs. */
@Component
public class PlayerConnections {
    private static final Logger LOG = LoggerFactory.getLogger(PlayerConnections.class);
    private static final int SEND_TIME_LIMIT_MILLIS = 5_000;
    private static final int BUFFER_LIMIT_BYTES = 1_000_000;

    /** The most connections of one player. */
    static final int MOST = 10;

    /** A browser answers every ping, so a connection that has been silent this long is lost even if nobody closed it. */
    private static final Duration SILENCE_LIMIT = Duration.ofSeconds(60);

    private static final class Connection {
        private final String player;
        private final WebSocketSession session;
        private volatile Instant heard = Instant.now();

        private Connection(String player, WebSocketSession session) {
            this.player = player;
            this.session = session;
        }
    }

    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    private final JsonMapper jsonMapper;

    public PlayerConnections(JsonMapper jsonMapper) { this.jsonMapper = jsonMapper; }

    void open(String player, WebSocketSession session) {
        // The decorator lets several threads send to the same connection.
        connections.put(session.getId(), new Connection(player,
                new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MILLIS, BUFFER_LIMIT_BYTES)));
    }

    void close(WebSocketSession session) { connections.remove(session.getId()); }

    /** Closes every connection of the player. The handler is told about each of them as usual. */
    void closeAll(String player) {
        for (Connection connection : connections.values()) {
            if (!connection.player.equals(player)) continue;
            try {
                connection.session.close(CloseStatus.POLICY_VIOLATION.withReason("The login has ended"));
            } catch (Exception alreadyGone) {
                LOG.debug("Could not close connection {}", connection.session.getId(), alreadyGone);
            }
        }
    }

    long count(String player) { return connections.values().stream().filter(connection -> connection.player.equals(player)).count(); }

    boolean isConnected(String player) { return connections.values().stream().anyMatch(connection -> connection.player.equals(player)); }

    /** The connection still works. */
    void heardFrom(WebSocketSession session) {
        Connection connection = connections.get(session.getId());
        if (connection != null) connection.heard = Instant.now();
    }

    /** Asks every connection for a sign of life, and returns those that have been silent for too long. */
    List<WebSocketSession> pingAll() {
        Instant limit = Instant.now().minus(SILENCE_LIMIT);
        List<WebSocketSession> silent = new ArrayList<>();
        for (Connection connection : connections.values()) {
            if (connection.heard.isBefore(limit)) silent.add(connection.session);
            else send(connection.session, new PingMessage());
        }
        return silent;
    }

    void sendToPlayer(String player, ServerMessage message) {
        connections.values().stream().filter(connection -> connection.player.equals(player))
                .forEach(connection -> send(connection.session, text(message)));
    }

    void reply(WebSocketSession session, ServerMessage message) {
        Connection connection = connections.get(session.getId());
        if (connection != null) send(connection.session, text(message));
    }

    private TextMessage text(ServerMessage message) { return new TextMessage(jsonMapper.writeValueAsString(message)); }

    /** A broken connection must never stop the game for the other player; the client can ask for the state again. */
    private void send(WebSocketSession session, WebSocketMessage<?> message) {
        try {
            session.sendMessage(message);
        } catch (Exception e) {
            LOG.warn("Could not send to connection {}: {}", session.getId(), e.toString());
        }
    }
}
