package com.typedash.room;

import org.springframework.web.socket.WebSocketSession;

import java.util.UUID;

/**
 * One participant of a room. Mutable fields are only touched while holding the Room's lock.
 */
public class Player {
    private final String id = UUID.randomUUID().toString().substring(0, 8);
    private final String name;
    private final WebSocketSession session;

    int correct;        // number of correctly typed characters (the cursor position)
    int accuracy = 100; // reported by the client, 0-100
    boolean finished;
    int position;       // finishing order, 1-based
    long finishedMs;
    double finalWpm;
    boolean left;

    Player(String name, WebSocketSession session) {
        this.name = name;
        this.session = session;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public WebSocketSession getSession() {
        return session;
    }

    void reset() {
        correct = 0;
        accuracy = 100;
        finished = false;
        position = 0;
        finishedMs = 0;
        finalWpm = 0;
    }
}
