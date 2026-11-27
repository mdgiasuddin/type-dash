(() => {
    'use strict';

    const MAX_WRONG = 8; // how many wrong characters can pile up before typing is blocked
    const COLORS = ['#2D5BFF', '#0E9F6E', '#E39B00', '#8B4DFF', '#E5447F'];

    const ids = ['home', 'gate', 'game', 'soloBtn', 'raceBtn', 'gateMsg', 'gateForm', 'nameInput', 'gateBack',
        'roomTag', 'leaveBtn', 'stats', 'wpm', 'acc', 'time', 'bar', 'lanes', 'lobby', 'linkInput', 'copyBtn',
        'roomCount', 'roster', 'startBtn', 'lobbyNote', 'stage', 'passage', 'countdown', 'typer', 'note', 'newBtn',
        'results', 'resultsTitle', 'resultsBody', 'againBtn', 'resultsNote', 'toast'];
    const ui = {};
    ids.forEach((id) => {
        ui[id] = document.getElementById(id);
    });

    const el = (tag, cls, text) => {
        const e = document.createElement(tag);
        if (cls) e.className = cls;
        if (text !== undefined) e.textContent = text;
        return e;
    };

    // ------------------------------------------------------------------ state
    let mode = 'home';            // home | solo | room
    let clockOffset = 0;          // server time minus local time (room mode)
    let offsetSeeded = false;
    let ws = null, me = null, room = null, roomId = null, playerName = '';
    let leaving = false, roundKey = null, lastStatus = null;

    const t = {                   // typing engine state
        text: '', spans: [], pos: 0, typedLen: 0, keys: 0, errors: 0,
        active: false, finished: false, startMs: null, endMs: null,
        onProgress: null, onFinish: null,
    };

    const nowMs = () => Date.now() + clockOffset;
    const fmtTime = (ms) => {
        const s = Math.floor(ms / 1000);
        return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
    };

    function show(view) {
        ui.home.hidden = view !== 'home';
        ui.gate.hidden = view !== 'gate';
        ui.game.hidden = view !== 'game';
    }

    let toastTimer = null;

    function toast(message, sticky = false) {
        ui.toast.textContent = message;
        ui.toast.hidden = false;
        clearTimeout(toastTimer);
        if (!sticky) toastTimer = setTimeout(() => {
            ui.toast.hidden = true;
        }, 3500);
    }

    // ------------------------------------------------------------------ accidental-click guard
    // Ask before anything that would abandon the current practice run or race.
    // A solo run that is already finished has nothing left to lose, so it skips the prompt.
    function confirmAbandon(message) {
        const inProgress = mode === 'room' || (mode === 'solo' && !t.finished);
        return !inProgress || window.confirm(message);
    }

    // ------------------------------------------------------------------ typing engine
    function loadText(text) {
        Object.assign(t, {
            text, spans: [], pos: 0, typedLen: 0, keys: 0, errors: 0,
            active: false, finished: false, startMs: null, endMs: null,
        });
        ui.typer.value = '';
        ui.typer.maxLength = text.length + MAX_WRONG;
        ui.typer.classList.remove('err');
        ui.passage.textContent = '';
        const frag = document.createDocumentFragment();
        for (const m of text.matchAll(/\S+\s*/g)) {   // one inline-block per word keeps wrapping natural
            const word = el('span', 'w');
            for (const ch of m[0]) {
                const s = el('span', '', ch);
                word.appendChild(s);
                t.spans.push(s);
            }
            frag.appendChild(word);
        }
        ui.passage.appendChild(frag);
        paint();
        renderStats();
    }

    const prefixLen = (typed, text) => {
        const n = Math.min(typed.length, text.length);
        let i = 0;
        while (i < n && typed[i] === text[i]) i++;
        return i;
    };

    // The cursor sits at the first character that does not match what was typed.
    function paint() {
        const {pos, typedLen, spans} = t;
        for (let i = 0; i < spans.length; i++) {
            const c = i < pos ? 'done'
                : i === pos ? (typedLen > pos ? 'cur bad' : 'cur')
                    : i < typedLen ? 'bad' : '';
            if (spans[i]._c !== c) {
                spans[i]._c = c;
                spans[i].className = c;
            }
        }
        ui.typer.classList.toggle('err', typedLen > pos);
    }

    function elapsedMs() {
        if (t.startMs === null) return 0;
        return Math.max(0, (t.endMs ?? nowMs()) - t.startMs);
    }

    function currentWpm() {
        if (t.pos <= 0) return 0;
        return (t.pos / 5) / (Math.max(elapsedMs(), 1000) / 60000);
    }

    const accuracyNum = () => (t.keys ? Math.round(((t.keys - t.errors) / t.keys) * 100) : 100);

    function renderStats() {
        ui.wpm.textContent = Math.round(currentWpm());
        ui.acc.textContent = accuracyNum() + '%';
        ui.time.textContent = fmtTime(elapsedMs());
        ui.bar.style.width = (t.text ? (t.pos / t.text.length) * 100 : 0) + '%';
    }

    ui.typer.addEventListener('input', () => {
        if (!t.active) {
            ui.typer.value = '';
            return;
        }
        let typed = ui.typer.value;
        const p = prefixLen(typed, t.text);
        if (typed.length - p > MAX_WRONG) {
            typed = typed.slice(0, p + MAX_WRONG);
            ui.typer.value = typed;
        }
        if (t.startMs === null) t.startMs = nowMs();          // solo: the clock starts on the first key
        if (typed.length > t.typedLen) {
            t.keys += typed.length - t.typedLen;
            t.errors += Math.max(0, typed.length - Math.max(p, t.typedLen));
        }
        t.typedLen = typed.length;
        t.pos = p;
        paint();
        if (p >= t.text.length) {
            t.finished = true;
            t.active = false;
            t.endMs = nowMs();
            ui.typer.disabled = true;
            renderStats();
            if (t.onFinish) t.onFinish();
        } else {
            renderStats();
            if (t.onProgress) t.onProgress();
        }
    });

    // No pasting, cutting, dropping or moving the caret around: only typing and backspace.
    ['paste', 'cut', 'drop'].forEach((evt) => ui.typer.addEventListener(evt, (e) => e.preventDefault()));
    ui.typer.addEventListener('keydown', (e) => {
        if (['ArrowLeft', 'ArrowUp', 'ArrowDown', 'Home', 'PageUp'].includes(e.key)) e.preventDefault();
    });
    const caretToEnd = () => {
        const n = ui.typer.value.length;
        ui.typer.setSelectionRange(n, n);
    };
    ui.typer.addEventListener('click', caretToEnd);
    ui.typer.addEventListener('select', caretToEnd);
    ui.passage.addEventListener('click', () => {
        if (!ui.typer.disabled) ui.typer.focus();
    });

    // ------------------------------------------------------------------ solo mode
    async function startSolo() {
        mode = 'solo';
        clockOffset = 0;
        show('game');
        ui.roomTag.textContent = 'Practice';
        ui.leaveBtn.hidden = true;
        ui.lanes.hidden = true;
        ui.lobby.hidden = true;
        ui.results.hidden = true;
        ui.stage.hidden = false;
        ui.stats.hidden = false;
        ui.newBtn.hidden = false;
        ui.countdown.hidden = true;
        ui.note.textContent = 'The timer starts with your first key.';
        try {
            const res = await fetch('/api/paragraph');
            const {text} = await res.json();
            loadText(text);
        } catch (e) {
            toast('Could not load a paragraph. Check that the server is running.');
            return;
        }
        t.onProgress = null;
        t.onFinish = showSoloResult;
        t.active = true;
        ui.typer.disabled = false;
        ui.typer.focus();
    }

    function summaryBlock(label, value) {
        const d = el('div', 'stat');
        d.append(el('span', 'stat-num', value), el('span', 'stat-label', label));
        return d;
    }

    function showSoloResult() {
        ui.resultsTitle.textContent = 'Finished';
        const box = el('div', 'summary');
        box.append(
            summaryBlock('Words per minute', String(Math.round(currentWpm()))),
            summaryBlock('Accuracy', accuracyNum() + '%'),
            summaryBlock('Time', fmtTime(elapsedMs())));
        ui.resultsBody.replaceChildren(box);
        ui.againBtn.textContent = 'Next paragraph';
        ui.againBtn.hidden = false;
        ui.resultsNote.textContent = '';
        ui.results.hidden = false;
        ui.note.textContent = '';
    }

    ui.newBtn.addEventListener('click', () => {
        if (confirmAbandon('Load a new paragraph? Your current progress will be lost.')) startSolo();
    });

    // ------------------------------------------------------------------ room mode
    async function enterRoomPage(id) {
        roomId = id;
        show('gate');
        try {
            const res = await fetch('/api/rooms/' + encodeURIComponent(id));
            if (!res.ok) return gateError('This room does not exist or has closed. Ask your friend for a new link.');
            const info = await res.json();
            if (info.status !== 'WAITING') return gateError('This race has already started. Ask the host for a new link after it ends.');
            if (info.players >= info.maxPlayers) return gateError('This room is full. A race holds ' + info.maxPlayers + ' players at most.');
        } catch (e) {
            return gateError('Could not reach the server.');
        }
        ui.gateMsg.textContent = 'Pick a name so your friends know who is who.';
        ui.nameInput.value = localStorage.getItem('typedash.name') || '';
        ui.gateForm.hidden = false;
        ui.nameInput.focus();
    }

    function gateError(message) {
        ui.gateMsg.textContent = message;
        ui.gateForm.hidden = true;
        ui.gateBack.hidden = false;
    }

    ui.gateForm.addEventListener('submit', (e) => {
        e.preventDefault();
        playerName = ui.nameInput.value.trim();
        if (!playerName) return;
        try {
            localStorage.setItem('typedash.name', playerName);
        } catch (err) { /* storage may be blocked */
        }
        connect();
    });

    function connect() {
        const proto = location.protocol === 'https:' ? 'wss' : 'ws';
        const url = `${proto}://${location.host}/ws?room=${encodeURIComponent(roomId)}&name=${encodeURIComponent(playerName)}`;
        let rejected = false;
        ws = new WebSocket(url);
        ws.onmessage = (ev) => {
            const msg = JSON.parse(ev.data);
            if (msg.type === 'welcome') {
                me = msg.playerId;
                enterGame();
            } else if (msg.type === 'state') onState(msg.room);
            else if (msg.type === 'error') {
                if (me === null) {
                    rejected = true;
                    show('gate');
                    gateError(msg.message);
                } else toast(msg.message);
            }
        };
        ws.onclose = () => {
            if (leaving || rejected) return;
            toast('Connection lost. Reload the page to rejoin.', true);
            t.active = false;
            ui.typer.disabled = true;
        };
    }

    function enterGame() {
        mode = 'room';
        show('game');
        ui.leaveBtn.hidden = false;
        ui.newBtn.hidden = true;
        ui.roomTag.textContent = 'Room ' + roomId;
    }

    const send = (obj) => {
        if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(obj));
    };

    let sendTimer = null;

    function sendProgress() {
        clearTimeout(sendTimer);
        sendTimer = null;
        send({type: 'progress', correct: t.pos, accuracy: accuracyNum()});
    }

    function sendProgressSoon() {          // at most ~7 messages per second
        if (!sendTimer) sendTimer = setTimeout(sendProgress, 150);
    }

    function onState(r) {
        room = r;
        const sample = r.serverTime - Date.now();
        clockOffset = offsetSeeded ? Math.max(clockOffset, sample) : sample; // the smallest-latency sample wins
        offsetSeeded = true;

        if (r.status === 'WAITING' && lastStatus !== 'WAITING') {
            Object.assign(t, {text: '', active: false, finished: false, startMs: null, endMs: null});
            roundKey = null;
            ui.typer.value = '';
            ui.typer.disabled = true;
        }
        if ((r.status === 'COUNTDOWN' || r.status === 'RUNNING') && roundKey !== r.startAt && r.text) {
            roundKey = r.startAt;
            loadText(r.text);
            t.startMs = r.startAt;
            t.onProgress = sendProgressSoon;
            t.onFinish = sendProgress;
        }
        if (r.status === 'FINISHED') {
            t.active = false;
            ui.typer.disabled = true;
            if (!t.finished && t.startMs !== null) t.endMs = nowMs();
        }
        lastStatus = r.status;
        renderRoom();
        maybeActivate();
    }

    // Typing unlocks the moment the (server-based) start time passes, without waiting for a message.
    function maybeActivate() {
        if (mode !== 'room' || !room) return;
        const live = room.status === 'COUNTDOWN' || room.status === 'RUNNING';
        if (live && !t.active && !t.finished && roundKey === room.startAt && nowMs() >= room.startAt) {
            t.active = true;
            ui.typer.disabled = false;
            ui.typer.focus();
            ui.countdown.hidden = true;
        }
    }

    function colorOf(id) {
        if (!colorOf.map.has(id)) {
            const used = new Set(room.players.filter((p) => colorOf.map.has(p.id)).map((p) => colorOf.map.get(p.id)));
            colorOf.map.set(id, COLORS.find((c) => !used.has(c)) || COLORS[colorOf.map.size % COLORS.length]);
        }
        return colorOf.map.get(id);
    }

    colorOf.map = new Map();

    function renderRoom() {
        const r = room;
        const lobby = r.status === 'WAITING';
        ui.lobby.hidden = !lobby;
        ui.stage.hidden = lobby;
        ui.stats.hidden = lobby;
        ui.lanes.hidden = lobby;
        ui.results.hidden = r.status !== 'FINISHED';
        ui.note.textContent = t.finished && r.status === 'RUNNING' ? 'You finished. Waiting for the others to finish.' : '';
        if (lobby) renderLobby(); else renderLanes();
        if (r.status === 'FINISHED') renderRoomResults();
        renderStats();
    }

    function renderLobby() {
        ui.linkInput.value = `${location.origin}/room/${room.id}`;
        ui.roomCount.textContent = `Players (${room.players.length} of ${room.maxPlayers})`;
        ui.roster.replaceChildren(...room.players.map((p) => {
            const li = el('li');
            const dot = el('span', 'dot sm', p.name.charAt(0).toUpperCase());
            dot.style.background = colorOf(p.id);
            li.append(dot, el('span', '', p.name + (p.id === me ? ' (you)' : '')));
            if (p.id === room.hostId) li.append(el('span', 'badge', 'host'));
            return li;
        }));
        const host = me === room.hostId;
        ui.startBtn.hidden = !host;
        ui.lobbyNote.textContent = host
            ? 'Start when your friends have joined. Nobody can join once the race begins.'
            : 'Waiting for the host to start the race.';
    }

    function renderLanes() {
        const rows = room.players.map((p) => {
            const mine = p.id === me;
            const useLocal = mine && t.startMs !== null && !p.left;
            const correct = useLocal ? t.pos : p.correct;
            const wpm = useLocal && !t.finished ? currentWpm() : p.wpm;
            const pct = room.textLength ? Math.min(100, (correct / room.textLength) * 100) : 0;
            const color = colorOf(p.id);

            const row = el('div', 'lane' + (mine ? ' me' : '') + (p.left ? ' left' : ''));
            const name = el('div', 'lane-name', p.name + (mine ? ' (you)' : ''));
            if (p.id === room.hostId) name.append(el('span', 'badge', 'host'));
            const track = el('div', 'track');
            const fill = el('div', 'fill');
            fill.style.width = pct + '%';
            fill.style.background = color;
            const dot = el('div', 'dot', p.name.charAt(0).toUpperCase());
            dot.style.left = pct + '%';
            dot.style.background = color;
            track.append(fill, dot);
            const stat = el('div', 'lane-stat',
                p.left ? 'Left' : p.finished ? `Done, ${Math.round(p.wpm)} wpm` : `${Math.round(wpm)} wpm`);
            row.append(name, track, stat);
            return row;
        });
        ui.lanes.replaceChildren(...rows);
    }

    function renderRoomResults() {
        ui.resultsTitle.textContent = 'Results';
        const rows = [...room.players].sort((a, b) => (a.rank || 99) - (b.rank || 99));
        const table = el('table');
        const head = el('tr');
        ['Position', 'Player', 'WPM', 'Accuracy', 'Time'].forEach((h) => head.append(el('th', '', h)));
        const thead = el('thead');
        thead.append(head);
        table.append(thead);
        const body = el('tbody');
        rows.forEach((p) => {
            const tr = el('tr', p.id === me ? 'me' : '');
            const gone = p.left && !p.finished;
            tr.append(
                el('td', 'rank', p.rank ? String(p.rank) : '-'),
                el('td', '', p.name + (p.id === me ? ' (you)' : '')),
                el('td', '', gone ? '-' : String(Math.round(p.wpm))),
                el('td', '', gone ? '-' : p.accuracy + '%'),
                el('td', '', p.finished ? fmtTime(p.finishedMs) : gone ? 'Left the race' : 'Did not finish'));
            body.append(tr);
        });
        table.append(body);
        ui.resultsBody.replaceChildren(table);

        const host = me === room.hostId;
        ui.againBtn.textContent = 'Play again';
        ui.againBtn.hidden = !host;
        ui.resultsNote.textContent = host ? 'Everyone still here returns to the lobby.' : 'Waiting for the host to start another round.';
    }

    ui.startBtn.addEventListener('click', () => send({type: 'start'}));
    ui.againBtn.addEventListener('click', () => {
        if (mode === 'solo') startSolo(); else send({type: 'rematch'});
    });
    ui.copyBtn.addEventListener('click', async () => {
        try {
            await navigator.clipboard.writeText(ui.linkInput.value);
            toast('Link copied');
        } catch (e) {
            ui.linkInput.select();
            toast('Press Ctrl+C to copy the link');
        }
    });
    ui.leaveBtn.addEventListener('click', () => {
        if (!confirmAbandon('Leave this race? The other players can carry on without you.')) return;
        leaving = true;
        if (ws) ws.close();
        location.href = '/';
    });

    // ------------------------------------------------------------------ home
    document.querySelector('.brand').addEventListener('click', (e) => {
        if (!confirmAbandon(mode === 'room'
            ? 'Go back to the home page? You will leave this race.'
            : 'Go back to the home page? Your current progress will be lost.')) {
            e.preventDefault();
        }
    });
    ui.soloBtn.addEventListener('click', startSolo);
    ui.raceBtn.addEventListener('click', async () => {
        ui.raceBtn.disabled = true;
        try {
            const res = await fetch('/api/rooms', {method: 'POST'});
            const {id} = await res.json();
            location.href = '/room/' + id;
        } catch (e) {
            ui.raceBtn.disabled = false;
            toast('Could not create a room.');
        }
    });

    // ------------------------------------------------------------------ clock: countdown + live numbers
    setInterval(() => {
        if (mode === 'room' && room) {
            const remaining = room.startAt - nowMs();
            if (room.status === 'COUNTDOWN' && remaining > 0 && roundKey === room.startAt) {
                ui.countdown.hidden = false;
                ui.countdown.textContent = String(Math.ceil(remaining / 1000));
            }
            maybeActivate();
            if (room.status === 'RUNNING') renderLanes();
        }
        if (t.startMs !== null && !t.finished) renderStats();
    }, 100);

    // ------------------------------------------------------------------ boot
    const match = location.pathname.match(/^\/room\/([a-z0-9]+)/i);
    if (match) enterRoomPage(match[1]); else show('home');
})();