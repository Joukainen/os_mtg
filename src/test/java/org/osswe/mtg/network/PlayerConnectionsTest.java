package org.osswe.mtg.network;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Messages to clients, some of which have stopped reading. */
class PlayerConnectionsTest {
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final PlayerConnections connections = new PlayerConnections(JsonMapper.shared(), threads);

    @AfterEach
    void stop() { threads.shutdownNow(); }

    /** A client that reads nothing until the gate opens. */
    private static final class Client {
        private final String id = UUID.randomUUID().toString();
        private final BlockingQueue<String> read = new LinkedBlockingQueue<>();
        private final BlockingQueue<CloseStatus> closed = new LinkedBlockingQueue<>();
        private final CountDownLatch gate;
        private final WebSocketSession session = (WebSocketSession) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{WebSocketSession.class}, (proxy, method, arguments) -> switch (method.getName()) {
            case "getId" -> id;
            case "sendMessage" -> {
                gate().await();
                read.add(((WebSocketMessage<?>) arguments[0]).getPayload().toString());
                yield null;
            }
            case "close" -> {
                closed.add(arguments == null ? CloseStatus.NORMAL : (CloseStatus) arguments[0]);
                yield null;
            }
            default -> null;
        });

        private Client(boolean reads) { gate = new CountDownLatch(reads ? 0 : 1); }

        private CountDownLatch gate() { return gate; }
    }

    private static ServerMessage message(String text) { return ServerMessage.error(null, "TEST", text); }

    @Test
    void aClientThatDoesNotReadDelaysNobodyElse() throws Exception {
        Client slow = new Client(false), quick = new Client(true);
        connections.open("Bo", slow.session);
        connections.open("Anna", quick.session);
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            for (int i = 0; i < 50; i++) {
                connections.sendToPlayer("Bo", message("" + i));
                connections.sendToPlayer("Anna", message("" + i));
            }
        });
        for (int i = 0; i < 50; i++) assertTrue(quick.read.poll(5, TimeUnit.SECONDS).contains("\"" + i + "\""), "In the right order");
        assertTrue(slow.read.isEmpty());
        slow.gate.countDown();
        for (int i = 0; i < 50; i++) assertTrue(slow.read.poll(5, TimeUnit.SECONDS).contains("\"" + i + "\""), "Nothing is lost when it reads again");
        assertTrue(slow.closed.isEmpty());
    }

    @Test
    void aClientThatNeverReadsIsClosedBeforeItTakesMuchMemory() throws Exception {
        Client slow = new Client(false);
        connections.open("Bo", slow.session);
        String large = "x".repeat(100_000);
        for (int i = 0; i < 20; i++) connections.sendToPlayer("Bo", message(large));
        assertEquals(CloseStatus.SESSION_NOT_RELIABLE, slow.closed.poll(5, TimeUnit.SECONDS));
        slow.gate.countDown();
    }

    /** Pictures from a camera never fill the line of a slow client, and never take the place of a message. */
    @Test
    void aPictureIsDroppedWhenSomethingElseIsOnItsWay() throws Exception {
        Client slow = new Client(false), quick = new Client(true);
        connections.open("Bo", slow.session);
        connections.open("Anna", quick.session);
        BinaryMessage picture = new BinaryMessage(new byte[60_000]);
        connections.sendPicture("Anna", picture);
        assertNotNull(quick.read.poll(5, TimeUnit.SECONDS));
        connections.sendToPlayer("Bo", message("first"));
        for (int i = 0; i < 100; i++) connections.sendPicture("Bo", picture);
        connections.sendToPlayer("Bo", message("last"));
        slow.gate.countDown();
        assertTrue(slow.read.poll(5, TimeUnit.SECONDS).contains("first"));
        assertTrue(slow.read.poll(5, TimeUnit.SECONDS).contains("last"));
        assertTrue(slow.closed.isEmpty());
    }

    @Test
    void aPlayerHasAFewWindows() {
        List<Client> clients = IntStream.rangeClosed(0, PlayerConnections.MOST).mapToObj(number -> new Client(true)).toList();
        for (Client client : clients.subList(0, PlayerConnections.MOST)) assertTrue(connections.open("Anna", client.session));
        assertFalse(connections.open("Anna", clients.getLast().session));
        assertEquals(PlayerConnections.MOST, connections.count("Anna"));
        assertTrue(connections.open("Bo", new Client(true).session));
    }
}
