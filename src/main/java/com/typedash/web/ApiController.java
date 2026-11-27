package com.typedash.web;

import com.typedash.room.ParagraphService;
import com.typedash.room.Room;
import com.typedash.room.RoomService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final ParagraphService paragraphs;
    private final RoomService rooms;

    public ApiController(ParagraphService paragraphs, RoomService rooms) {
        this.paragraphs = paragraphs;
        this.rooms = rooms;
    }

    /**
     * Solo mode: a random paragraph.
     */
    @GetMapping("/paragraph")
    public Map<String, String> paragraph() {
        return Map.of("text", paragraphs.random());
    }

    @PostMapping("/rooms")
    public Map<String, String> createRoom() {
        return Map.of("id", rooms.createRoom());
    }

    /**
     * Lets the invite page show a friendly message before asking for a name.
     */
    @GetMapping("/rooms/{id}")
    public ResponseEntity<Map<String, Object>> roomInfo(@PathVariable String id) {
        return rooms.find(id)
                .map(Room::snapshot)
                .map(v -> ResponseEntity.ok(Map.<String, Object>of(
                        "id", v.id(),
                        "status", v.status(),
                        "players", v.players().size(),
                        "maxPlayers", v.maxPlayers())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
