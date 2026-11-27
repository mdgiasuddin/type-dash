package com.typedash.room;

import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A race room. All state changes go through synchronized methods, so a room can be
 * used safely from WebSocket threads and the scheduler at the same time.
 * <p>
 * Lifecycle: WAITING -> COUNTDOWN -> RUNNING -> FINISHED -> (rematch) WAITING
 */
public class Room {

    public enum Status {WAITING, COUNTDOWN, RUNNING, FINISHED}

    public record PlayerView(String id, String name, int correct, double wpm, int accuracy,
                             boolean finished, int rank, long finishedMs, boolean left, boolean host) {
    }

    public record RoomView(String id, String status, String hostId, int maxPlayers, String text,
                           int textLength, long startAt, long serverTime, List<PlayerView> players) {
    }

    public static final int MAX_PLAYERS = 5;
    private static final long COUNTDOWN_MS = 3_000;
    private static final long MAX_RACE_MS = 10 * 60_000L;
    private static final double MAX_CHARS_PER_SECOND = 30; // ~360 wpm, a cheap sanity cap

    private static final Comparator<Player> RANKING = Comparator.<Player>comparingInt(Room::group)
            .thenComparing((a, b) -> group(a) == 0
                    ? Integer.compare(a.position, b.position)
                    : Integer.compare(b.correct, a.correct));

    private final String id;
    private final Map<String, Player> players = new LinkedHashMap<>();
    private Status status = Status.WAITING;
    private String hostId;
    private String text;
    private long startAt;
    private long endedAt;
    private int finishCounter;
    private long lastActive = System.currentTimeMillis();

    public Room(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }

    public synchronized String getText() {
        return text;
    }

    // ---------------------------------------------------------------- membership

    public synchronized Player join(String name, WebSocketSession session) {
        if (status != Status.WAITING) {
            throw new RaceException("This race has already started. Ask the host to create a new round.");
        }
        if (players.size() >= MAX_PLAYERS) {
            throw new RaceException("This room is full. A race holds " + MAX_PLAYERS + " players at most.");
        }
        Player p = new Player(name, session);
        players.put(p.getId(), p);
        if (hostId == null) hostId = p.getId();
        lastActive = System.currentTimeMillis();
        return p;
    }

    public synchronized void leave(String playerId) {
        Player p = players.get(playerId);
        if (p == null) return;
        lastActive = System.currentTimeMillis();

        if (status == Status.WAITING || status == Status.COUNTDOWN) {
            players.remove(playerId);
        } else {
            p.left = true; // keep the row so results stay complete
        }

        if (playerId.equals(hostId)) {
            hostId = players.values().stream().filter(x -> !x.left).map(Player::getId).findFirst().orElse(null);
        }
        if (isEmpty()) {
            players.clear();
            status = Status.WAITING;
            hostId = null;
        } else if (status == Status.RUNNING) {
            finishIfAllDone();
        }
    }

    public synchronized boolean isEmpty() {
        return players.values().stream().allMatch(p -> p.left);
    }

    public synchronized boolean isIdleEmpty(long now, long idleMs) {
        return isEmpty() && now - lastActive > idleMs;
    }

    public synchronized boolean isLive() {
        return status == Status.COUNTDOWN || status == Status.RUNNING;
    }

    public synchronized List<WebSocketSession> sessions() {
        return players.values().stream().filter(p -> !p.left).map(Player::getSession).toList();
    }

    // ---------------------------------------------------------------- game flow

    public synchronized void start(String playerId, String newText) {
        requireHost(playerId);
        if (status != Status.WAITING) throw new RaceException("The race has already started.");
        text = newText;
        status = Status.COUNTDOWN;
        startAt = System.currentTimeMillis() + COUNTDOWN_MS;
        finishCounter = 0;
        players.values().forEach(Player::reset);
    }

    public synchronized void rematch(String playerId) {
        requireHost(playerId);
        if (status != Status.FINISHED) throw new RaceException("The current race is not finished yet.");
        players.values().removeIf(p -> p.left);
        players.values().forEach(Player::reset);
        status = Status.WAITING;
    }

    /**
     * @return true when the room state changed in a way everybody should hear about right away.
     */
    public synchronized boolean progress(String playerId, int correct, int accuracy) {
        long now = System.currentTimeMillis();
        boolean changed = advance(now);
        Player p = players.get(playerId);
        if (p == null || p.left || p.finished || status != Status.RUNNING) return changed;

        long elapsed = Math.max(0, now - startAt);
        int cap = (int) Math.min(text.length(), elapsed / 1000.0 * MAX_CHARS_PER_SECOND + 10);
        p.correct = Math.clamp(correct, 0, cap);
        p.accuracy = Math.clamp(accuracy, 0, 100);

        if (p.correct >= text.length()) {
            p.finished = true;
            p.position = ++finishCounter;
            p.finishedMs = elapsed;
            p.finalWpm = wpm(p.correct, elapsed);
            finishIfAllDone();
            return true;
        }
        return changed;
    }

    /**
     * Called by the scheduler. @return true when the status changed.
     */
    public synchronized boolean tick(long now) {
        boolean changed = advance(now);
        if (status == Status.RUNNING && now - startAt > MAX_RACE_MS) {
            finish();
            changed = true;
        }
        return changed;
    }

    private boolean advance(long now) {
        if (status == Status.COUNTDOWN && now >= startAt) {
            status = Status.RUNNING;
            return true;
        }
        return false;
    }

    private void finishIfAllDone() {
        if (status == Status.RUNNING && players.values().stream().filter(p -> !p.left).allMatch(p -> p.finished)) {
            finish();
        }
    }

    private void finish() {
        status = Status.FINISHED;
        endedAt = System.currentTimeMillis();
    }

    private void requireHost(String playerId) {
        if (!Objects.equals(hostId, playerId)) throw new RaceException("Only the host can do that.");
    }

    // ---------------------------------------------------------------- views

    public synchronized RoomView snapshot() {
        long now = System.currentTimeMillis();

        Map<String, Integer> ranks = new HashMap<>();
        if (status == Status.FINISHED) {
            List<Player> sorted = new ArrayList<>(players.values());
            sorted.sort(RANKING);
            int rank = 0;
            for (Player p : sorted) {
                if (p.finished || !p.left) ranks.put(p.getId(), ++rank);
            }
        }

        long elapsed = elapsedMs(now);
        boolean timed = status == Status.RUNNING || status == Status.FINISHED;
        List<PlayerView> views = new ArrayList<>();
        for (Player p : players.values()) {
            double w = p.finished ? p.finalWpm : timed ? wpm(p.correct, elapsed) : 0;
            views.add(new PlayerView(p.getId(), p.getName(), p.correct, Math.round(w * 10) / 10.0, p.accuracy,
                    p.finished, ranks.getOrDefault(p.getId(), 0), p.finishedMs, p.left, p.getId().equals(hostId)));
        }

        // The paragraph is only revealed once the countdown begins.
        String visibleText = status == Status.WAITING ? null : text;
        return new RoomView(id, status.name(), hostId, MAX_PLAYERS, visibleText,
                text == null ? 0 : text.length(), startAt, now, views);
    }

    private long elapsedMs(long now) {
        if (status == Status.WAITING || status == Status.COUNTDOWN) return 0;
        long end = status == Status.FINISHED ? endedAt : now;
        return Math.max(0, end - startAt);
    }

    private static int group(Player p) {
        return p.finished ? 0 : p.left ? 2 : 1;
    }

    /**
     * Standard typing-test formula: one word = 5 characters.
     */
    static double wpm(int chars, long elapsedMs) {
        if (chars <= 0 || elapsedMs <= 0) return 0;
        return (chars / 5.0) / (Math.max(elapsedMs, 1000) / 60_000.0);
    }
}
