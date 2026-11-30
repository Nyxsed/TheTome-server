/* The player's WebSocket: hello, snapshots, reconnection. See docs/protocol.md, section 4. */
export const PROTOCOL_VERSION = 1;

const RETRY_DELAYS = [1000, 2000, 4000, 8000, 15000];
const RATE_LIMIT_DELAY = 60000;
// A phone that slept longer than this may hold a socket that is dead without knowing it
const STALE_AFTER_HIDDEN = 15000;

/** Close codes after which reconnecting makes no sense. */
const FINAL_CODES = {
    4001: "unauthorized",
    4002: "outdated",
    4003: "kicked",
    4004: "notFound",
    4008: "replaced",
    4010: "closed",
};

export function openConnection({ code, token, onSnapshot, onStatus, onFinal }) {
    let socket = null;
    let retry = null;
    let attempt = 0;
    let stopped = false;
    let hiddenSince = null;

    function connect() {
        clearTimeout(retry);
        retry = null;
        const scheme = location.protocol === "https:" ? "wss:" : "ws:";
        const current = new WebSocket(`${scheme}//${location.host}/ws`);
        socket = current;

        current.onopen = () => {
            if (current !== socket) return;
            // the token goes in a message, never in the address
            current.send(JSON.stringify({
                type: "hello", protocolVersion: PROTOCOL_VERSION, role: "player", roomCode: code, token,
            }));
        };

        current.onmessage = (event) => {
            // events of a dropped socket are ignored, e.g. 4008 after our own reconnect
            if (current !== socket) return;
            const message = JSON.parse(event.data);
            if (message.protocolVersion !== PROTOCOL_VERSION) {
                finish("outdated");
            } else if (message.type === "player.snapshot") {
                attempt = 0;
                onStatus(true);
                onSnapshot(message);
            }
            // room.closed and error are followed by a close code, which is handled below
        };

        current.onclose = (event) => {
            if (current !== socket) return;
            socket = null;
            if (FINAL_CODES[event.code]) {
                finish(FINAL_CODES[event.code]);
                return;
            }
            onStatus(false);
            schedule(event.code === 4029 ? RATE_LIMIT_DELAY : nextDelay());
        };
    }

    function nextDelay() {
        const base = RETRY_DELAYS[Math.min(attempt++, RETRY_DELAYS.length - 1)];
        // spread out, so a whole table doesn't come back in the same instant
        return base * (0.7 + Math.random() * 0.3);
    }

    function schedule(delay) {
        if (stopped) return;
        clearTimeout(retry);
        retry = setTimeout(connect, delay);
    }

    function drop() {
        const old = socket;
        socket = null;
        old?.close();
    }

    function reconnectNow() {
        if (stopped) return;
        drop();
        connect();
    }

    function onVisibility() {
        if (document.hidden) {
            hiddenSince = Date.now();
            return;
        }
        const slept = hiddenSince !== null && Date.now() - hiddenSince > STALE_AFTER_HIDDEN;
        hiddenSince = null;
        if (slept || retry !== null) reconnectNow();
    }

    function finish(reason) {
        stop();
        onFinal(reason);
    }

    function stop() {
        stopped = true;
        clearTimeout(retry);
        document.removeEventListener("visibilitychange", onVisibility);
        window.removeEventListener("online", reconnectNow);
        drop();
    }

    document.addEventListener("visibilitychange", onVisibility);
    window.addEventListener("online", reconnectNow);
    connect();

    return {
        /** Returns false while there is no connection. */
        send(message) {
            if (socket?.readyState !== WebSocket.OPEN) return false;
            socket.send(JSON.stringify({ protocolVersion: PROTOCOL_VERSION, ...message }));
            return true;
        },
        /** Changes with every reconnection, to know what has to be sent again. */
        get socket() {
            return socket;
        },
        stop,
    };
}
