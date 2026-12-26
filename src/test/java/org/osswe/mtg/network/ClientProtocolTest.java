package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ClientProtocolTest {
    private static URI address(String query) { return URI.create("ws://localhost/ws/games" + query); }

    private static int codeOf(String query) { return ClientProtocol.refusal(address(query), 3, 5).map(CloseStatus::getCode).orElse(0); }

    @Test
    void everyVersionFromTheOldestToTheNewestWorks() {
        for (int version = 3; version <= 5; version++) assertEquals(0, codeOf("?protocol=" + version));
        assertEquals(0, codeOf("?other=1&protocol=4"));
    }

    @Test
    void aClientThatIsTooOldOrTooNewIsToldSo() {
        assertEquals(ClientProtocol.TOO_OLD, codeOf("?protocol=2"));
        assertEquals(ClientProtocol.TOO_NEW, codeOf("?protocol=6"));
    }

    @Test
    void aClientFromBeforeThereWereVersionsCountsAsTheFirst() {
        assertEquals(Optional.empty(), ClientProtocol.refusal(address(""), 1, 2));
        assertEquals(Optional.empty(), ClientProtocol.refusal(null, 1, 2));
        assertEquals(ClientProtocol.TOO_OLD, codeOf(""));
    }

    /** Code 1008 would send the player to the login page. */
    @Test
    void somethingElseThanANumberIsRefused() {
        for (String said : List.of("", "new", "1.5", "99999999999")) assertEquals(CloseStatus.BAD_DATA.getCode(), codeOf("?protocol=" + said), said);
    }

    @Test
    void theServerClosesTheConnectionAndDoesNotCountIt() throws Exception {
        List<Integer> closed = new ArrayList<>();
        PlayerConnections connections = new PlayerConnections(JsonMapper.builder().build(), Runnable::run);
        // It must be refused before the lobby hears of it, so there is no lobby here.
        GameWebSocketHandler handler = new GameWebSocketHandler(null, null, connections);
        handler.afterConnectionEstablished(session("?protocol=" + (ClientProtocol.VERSION + 1), closed));
        handler.afterConnectionEstablished(session("?protocol=" + (ClientProtocol.OLDEST - 1), closed));
        assertEquals(List.of(ClientProtocol.TOO_NEW, ClientProtocol.TOO_OLD), closed);
        assertEquals(0, connections.count("anna"));
    }

    @Test
    void theDocumentTellsAboutTheVersionOfTheServer() throws Exception {
        assertTrue(Files.readString(Path.of("docs/PROTOCOL.md")).contains("This is version " + ClientProtocol.VERSION + "."));
    }

    private static WebSocketSession session(String query, List<Integer> closed) {
        Principal anna = () -> "anna";
        return (WebSocketSession) Proxy.newProxyInstance(WebSocketSession.class.getClassLoader(), new Class<?>[]{WebSocketSession.class}, (session, method, arguments) ->
                switch (method.getName()) {
                    case "getPrincipal" -> anna;
                    case "getUri" -> address(query);
                    case "close" -> { closed.add(((CloseStatus) arguments[0]).getCode()); yield null; }
                    default -> throw new AssertionError(method.getName());
                });
    }
}
