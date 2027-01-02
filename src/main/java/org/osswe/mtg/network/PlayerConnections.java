package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** The open connections of each logged-in player. A player may have several, for example two browser tabs. */
@Component
public class PlayerConnections {
    private static final Logger LOG = LoggerFactory.getLogger(PlayerConnections.class);
    private static final long SEND_TIME_LIMIT_MILLIS = 5_000;
    private static final int BUFFER_LIMIT_LETTERS = 1_000_000;

    /** The most connections of one player. */
    static final int MOST = 10;

    /** A browser answers every ping, so a connection that has been silent this long is lost even if nobody closed it. */
    private static final Duration SILENCE_LIMIT = Duration.ofSeconds(60);

    /** Messages wait in a line of their own, so a client that stops reading only delays itself, and neither its opponent nor the game. */
    private final class Connection {
        private final String player;
        private final WebSocketSession session;
        private volatile Instant heard = Instant.now();
        private final Deque<WebSocketMessage<?>> waiting = new ArrayDeque<>();
        private long letters;
        private boolean sending, lost;

        private Connection(String player, WebSocketSession session) {
            this.player = player;
            this.session = session;
        }

        /** The messages come in the order they were given. */
        private void send(WebSocketMessage<?> message) {
            synchronized (waiting) {
                if (lost) return;
                waiting.add(message);
                letters += message.getPayloadLength();
                if (letters > BUFFER_LIMIT_LETTERS) lost = true;
                if (sending && !lost) return;
                if (!sending) sending = true;
                else waiting.clear();
            }
            sender.execute(this::sendWaiting);
        }

        /** Only the newest picture is of interest, so it is dropped when something else is on its way. */
        private void sendIfNothingWaits(WebSocketMessage<?> message) {
            synchronized (waiting) { if (!sending) send(message); }
        }

        private void sendWaiting() {
            for (;;) {
                WebSocketMessage<?> next;
                synchronized (waiting) {
                    next = lost ? null : waiting.poll();
                    if (next == null) sending = false;
                    else letters -= next.getPayloadLength();
                    if (next == null && !lost) return;
                }
                try {
                    if (next == null) {
                        session.close(CloseStatus.SESSION_NOT_RELIABLE);
                        return;
                    }
                    session.sendMessage(next);
                } catch (Exception failure) {
                    // The client can connect again and ask for the state.
                    LOG.warn("Could not send to connection {}: {}", session.getId(), failure.toString());
                    synchronized (waiting) {
                        lost = true;
                        waiting.clear();
                        if (next == null) return;
                    }
                }
            }
        }
    }

    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    private final JsonMapper jsonMapper;

    private final Executor sender;

    @Autowired
    public PlayerConnections(JsonMapper jsonMapper) { this(jsonMapper, Executors.newCachedThreadPool(Thread.ofPlatform().name("sender-", 0).daemon().factory())); }

    PlayerConnections(JsonMapper jsonMapper, Executor sender) {
        this.jsonMapper = jsonMapper;
        this.sender = sender;
    }

    /** Returns false if the player has too many already. */
    synchronized boolean open(String player, WebSocketSession session) {
        if (count(player) >= MOST) return false;
        // How long Tomcat waits for a client that does not read. After that, the connection is lost.
        if (session instanceof NativeWebSocketSession own && own.getNativeSession() instanceof jakarta.websocket.Session tomcat) {
            tomcat.getUserProperties().put("org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT", SEND_TIME_LIMIT_MILLIS);
        }
        connections.put(session.getId(), new Connection(player, session));
        return true;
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
            else connection.send(new PingMessage());
        }
        return silent;
    }

    void sendToPlayer(String player, ServerMessage message) {
        List<Connection> own = connections.values().stream().filter(connection -> connection.player.equals(player)).toList();
        if (own.isEmpty()) return;
        TextMessage text = text(message);
        own.forEach(connection -> connection.send(text));
    }

    /** A picture from a camera, which can be lost without harm. */
    void sendPicture(String player, BinaryMessage picture) {
        for (Connection connection : connections.values()) if (connection.player.equals(player)) connection.sendIfNothingWaits(picture);
    }

    void reply(WebSocketSession session, ServerMessage message) {
        Connection connection = connections.get(session.getId());
        if (connection != null) connection.send(text(message));
    }

    private TextMessage text(ServerMessage message) { return new TextMessage(jsonMapper.writeValueAsString(message)); }
}
