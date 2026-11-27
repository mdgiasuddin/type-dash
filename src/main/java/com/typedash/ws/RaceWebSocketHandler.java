package com.typedash.ws;

import com.typedash.room.Player;
import com.typedash.room.RaceException;
import com.typedash.room.RoomService;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Protocol (JSON text frames)
 * client -> server: {type:"progress", correct, accuracy} | {type:"start"} | {type:"rematch"}
 * server -> client: {type:"welcome", playerId} | {type:"state", room:{...}} | {type:"error", message}
 * Connect with /ws?room=ROOMID&name=NAME
 */
@Component
public class RaceWebSocketHandler extends TextWebSocketHandler {

    private static final String ROOM = "roomId";
    private static final String PLAYER = "playerId";
    private static final String SAFE_SESSION = "safeSession";

    private final RoomService rooms;
    private final ObjectMapper mapper;

    public RaceWebSocketHandler(RoomService rooms, ObjectMapper mapper) {
        this.rooms = rooms;
        this.mapper = mapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) throws Exception {
        URI uri = raw.getUri();
        assert uri != null;
        MultiValueMap<String, String> query = UriComponentsBuilder.fromUri(uri).build().getQueryParams();
        String roomId = decode(query.getFirst("room"));
        String name = cleanName(decode(query.getFirst("name")));

        // Sending from several threads (handler + scheduler) needs a thread-safe wrapper.
        WebSocketSession session = new ConcurrentWebSocketSessionDecorator(raw, 10_000, 64 * 1024);
        try {
            Player player = rooms.join(roomId, name, session);
            assert roomId != null;
            raw.getAttributes().put(ROOM, roomId);
            raw.getAttributes().put(PLAYER, player.getId());
            raw.getAttributes().put(SAFE_SESSION, session);
            send(session, Map.of("type", "welcome", "playerId", player.getId()));
            rooms.broadcast(roomId);
        } catch (RaceException e) {
            send(session, Map.of("type", "error", "message", e.getMessage()));
            raw.close(CloseStatus.POLICY_VIOLATION);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, @NonNull TextMessage message) throws Exception {
        String roomId = (String) raw.getAttributes().get(ROOM);
        String playerId = (String) raw.getAttributes().get(PLAYER);
        WebSocketSession session = (WebSocketSession) raw.getAttributes().get(SAFE_SESSION);
        if (roomId == null || playerId == null || session == null) return;

        try {
            JsonNode node = mapper.readTree(message.getPayload());
            switch (node.path("type").asString()) {
                case "progress" -> rooms.progress(roomId, playerId,
                        node.path("correct").asInt(0), node.path("accuracy").asInt(100));
                case "start" -> rooms.start(roomId, playerId);
                case "rematch" -> rooms.rematch(roomId, playerId);
                default -> { /* ignore unknown messages */ }
            }
        } catch (RaceException e) {
            send(session, Map.of("type", "error", "message", e.getMessage()));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, @NonNull CloseStatus status) {
        String roomId = (String) raw.getAttributes().get(ROOM);
        String playerId = (String) raw.getAttributes().get(PLAYER);
        if (roomId != null && playerId != null) rooms.leave(roomId, playerId);
    }

    private void send(WebSocketSession session, Object payload) throws IOException {
        session.sendMessage(new TextMessage(mapper.writeValueAsString(payload)));
    }

    private static String decode(String value) {
        return value == null ? null : UriUtils.decode(value, StandardCharsets.UTF_8);
    }

    private static String cleanName(String raw) {
        String name = raw == null ? "" : raw.replaceAll("\\p{Cntrl}", "").trim();
        if (name.length() > 16) name = name.substring(0, 16).trim();
        return name.isEmpty() ? "Player" : name;
    }
}
