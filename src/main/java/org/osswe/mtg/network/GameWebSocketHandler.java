package org.osswe.mtg.network;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class GameWebSocketHandler extends TextWebSocketHandler {
    private final JsonMapper jsonMapper;
    private final GameCommandDispatcher dispatcher;
    private final PlayerConnections connections;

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
        connections.open(session.getPrincipal().getName(), session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) { connections.close(session); }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        if (session.getPrincipal() == null) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Authenticated session required"));
            return;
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
