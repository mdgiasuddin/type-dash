package com.typedash.room;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RoomService {

    private static final Logger log = LoggerFactory.getLogger(RoomService.class);
    private static final String ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"; // no look-alike characters
    private static final long EMPTY_ROOM_GRACE_MS = 2 * 60_000L;

    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final ParagraphService paragraphs;
    private final ObjectMapper mapper;

    public RoomService(ParagraphService paragraphs, ObjectMapper mapper) {
        this.paragraphs = paragraphs;
        this.mapper = mapper;
    }

    public String createRoom() {
        while (true) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            String id = sb.toString();
            if (rooms.putIfAbsent(id, new Room(id)) == null) return id;
        }
    }

    public Optional<Room> find(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(rooms.get(id));
    }

    private Room require(String roomId) {
        return find(roomId).orElseThrow(() -> new RaceException("This room does not exist or has closed."));
    }

    // ---------------------------------------------------------------- actions

    public Player join(String roomId, String name, WebSocketSession session) {
        return require(roomId).join(name, session);
    }

    public void leave(String roomId, String playerId) {
        find(roomId).ifPresent(room -> {
            room.leave(playerId);
            if (!room.isEmpty()) broadcast(room);
        });
    }

    public void start(String roomId, String playerId) {
        Room room = require(roomId);
        room.start(playerId, paragraphs.randomExcept(room.getText()));
        broadcast(room);
    }

    public void rematch(String roomId, String playerId) {
        Room room = require(roomId);
        room.rematch(playerId);
        broadcast(room);
    }

    public void progress(String roomId, String playerId, int correct, int accuracy) {
        Room room = require(roomId);
        if (room.progress(playerId, correct, accuracy)) broadcast(room);
    }

    // ---------------------------------------------------------------- broadcasting

    public void broadcast(String roomId) {
        find(roomId).ifPresent(this::broadcast);
    }

    private void broadcast(Room room) {
        String json = mapper.writeValueAsString(Map.of("type", "state", "room", room.snapshot()));

        TextMessage message = new TextMessage(json);
        for (WebSocketSession session : room.sessions()) {
            try {
                if (session.isOpen()) session.sendMessage(message);
            } catch (Exception e) {
                log.debug("Send failed for a session in room {}: {}", room.getId(), e.toString());
            }
        }
    }

    /**
     * Pushes near-real-time speeds (about 3 updates per second) and drives the countdown.
     */
    @Scheduled(fixedRate = 300)
    public void tick() {
        long now = System.currentTimeMillis();
        rooms.forEach((id, room) -> {
            boolean changed = room.tick(now);
            if (room.isIdleEmpty(now, EMPTY_ROOM_GRACE_MS)) {
                rooms.remove(id, room);
            } else if (changed || room.isLive()) {
                broadcast(room);
            }
        });
    }
}
