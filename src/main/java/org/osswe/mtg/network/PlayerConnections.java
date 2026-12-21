package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The open connections of each logged-in player. A player may have several, for example two browser tabs. */
@Component
public class PlayerConnections {
    private static final Logger LOG = LoggerFactory.getLogger(PlayerConnections.class);
    private static final int SEND_TIME_LIMIT_MILLIS = 5_000;
    private static final int BUFFER_LIMIT_BYTES = 1_000_000;

    private record Connection(String player, WebSocketSession session) {}

    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    private final JsonMapper jsonMapper;

    public PlayerConnections(JsonMapper jsonMapper) { this.jsonMapper = jsonMapper; }

    void open(String player, WebSocketSession session) {
        // The decorator lets several threads send to the same connection.
        connections.put(session.getId(), new Connection(player,
                new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MILLIS, BUFFER_LIMIT_BYTES)));
    }

    void close(WebSocketSession session) { connections.remove(session.getId()); }

    void sendToPlayer(String player, ServerMessage message) {
        connections.values().stream().filter(connection -> connection.player().equals(player))
                .forEach(connection -> send(connection.session(), message));
    }

    void reply(WebSocketSession session, ServerMessage message) {
        Connection connection = connections.get(session.getId());
        if (connection != null) send(connection.session(), message);
    }

    /** A broken connection must never stop the game for the other player; the client can ask for the state again. */
    private void send(WebSocketSession session, ServerMessage message) {
        try {
            session.sendMessage(new TextMessage(jsonMapper.writeValueAsString(message)));
        } catch (Exception e) {
            LOG.warn("Could not send to connection {}: {}", session.getId(), e.toString());
        }
    }
}
