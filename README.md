# Typedash

Typing speed test with live friend races. Spring Boot 4.2.0 (Java 25), plain WebSocket, no front-end build step.

## Run

    mvn spring-boot:run

Open http://localhost:8080.

To race friends on the same Wi-Fi, give them `http://<your-LAN-IP>:8080/room/<id>`.
Over the internet, deploy it (or use a tunnel such as ngrok). Your proxy must pass WebSocket upgrades on `/ws`.

## How it works

- **Typing rule**: the cursor sits at the first character that differs from what you typed. A wrong key leaves the
  cursor where it is (and highlights it); Backspace removes it. Paste, cut and drop are blocked.
- **WPM** = (correct characters / 5) / minutes elapsed.
- **Rooms**: `POST /api/rooms` creates a room, the invite link is `/room/{id}`, max 5 players. The first player to join
  is the host (if the host leaves, the next player becomes host). The host presses Start, a 3 second countdown
  runs on the server clock, then everyone types the same random paragraph.
- Clients send `{type:"progress", correct, accuracy}`; the server computes WPM from its own clock and pushes a room
  snapshot about 3 times a second. A leaver can go at any time; the others carry on. When everyone still present
  has finished (or after 10 minutes), results with positions are shown and the host can start another round.
- **Paragraphs**: `src/main/resources/paragraphs.txt`, separated by `---` lines. Each is about 110 words (3 to 4 minutes
  at 30 to 40 WPM). Add more freely.

## Layout

    room/Room.java            race state machine (synchronized)
    room/RoomService.java     room registry, broadcasting, 300 ms scheduler
    ws/RaceWebSocketHandler   WebSocket protocol
    web/ApiController         /api/paragraph, /api/rooms
    static/                   index.html, css/app.css, js/app.js
