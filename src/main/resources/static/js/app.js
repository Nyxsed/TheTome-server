/* Screens of the player: room code → name → waiting → role. */
import { browserLanguage, hasText, text } from "./i18n.js";
import { roomStorage } from "./storage.js";
import { openConnection, PROTOCOL_VERSION } from "./connection.js";
import { createRoleView } from "./role-view.js";
import { renderScript } from "./script-view.js";

const CODE = /^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{5}$/;

const $ = (id) => document.getElementById(id);

const path = location.pathname.match(/^\/r\/([^/]+)\/?$/);
const roomCode = path ? decodeURIComponent(path[1]).toUpperCase() : null;
const seat = (new URLSearchParams(location.search).get("seat") ?? "").slice(0, 16);
const storage = roomCode ? roomStorage(roomCode, seat) : null;

let session = null;
let connection = null;
/** The latest state from the server, the only place where the role is kept. */
let snapshot = null;
/** The socket on which "role.revealed" was last sent, and for which role. */
let reported = null;
/** The player is reading the script, snapshots must not take them away from it. */
let scriptOpen = false;

const roleView = createRoleView({ onHold: toggleRole, onExpired: hideRole });

function showScreen(name) {
    for (const section of document.querySelectorAll("[data-screen]")) {
        section.hidden = section.dataset.screen !== name;
    }
    document.documentElement.lang = browserLanguage;
    if (name !== "role") roleView.clear();

    // the script is offered while the player is in the game
    const button = $("script-button");
    button.hidden = !(snapshot?.script && (name === "waiting" || name === "role"));
    button.textContent = text("script");
}

function showMessage(titleKey, textKey, buttonKey, onClick) {
    $("message-title").textContent = text(titleKey);
    $("message-text").textContent = text(textKey);
    const button = $("message-button");
    button.textContent = buttonKey ? text(buttonKey) : "";
    button.hidden = !buttonKey;
    button.onclick = onClick ?? null;
    showScreen("message");
}

function setOnline(online) {
    $("banner").textContent = text("reconnecting");
    $("banner").hidden = online;
}

// ---- role ----

/** The stored record about the role in the current snapshot, or null if it was never opened. */
function shownRecord() {
    const shown = session?.shown;
    const round = snapshot?.round;
    return shown && round && shown.roundId === round.roundId && shown.revision === round.revision ? shown : null;
}

function render() {
    if (!snapshot) return;
    for (const element of document.querySelectorAll("[data-player-name]")) {
        element.textContent = snapshot.you.name;
    }

    if (scriptOpen && snapshot.script) {
        // leaving the role screen removes the role from the page, the timer goes on
        showScreen("script");
        renderScript(snapshot.script);
        return;
    }
    scriptOpen = false;

    const round = snapshot.round;
    if (!round) {
        showScreen("waiting");
        return;
    }

    const { seconds, allowAgain } = snapshot.reveal;
    const shown = shownRecord();
    showScreen("role");

    if (round.roleExpired || !round.role) {
        roleView.concealed({ canReveal: false });
    } else if (!shown) {
        const changed = session.shown?.roundId === round.roundId;
        roleView.ready({ changed });
    } else if (Date.now() < shown.until) {
        roleView.visible(round.role, { locale: round.locale, until: shown.until, totalMillis: seconds * 1000, canHide: allowAgain });
    } else {
        roleView.concealed({ canReveal: allowAgain });
    }
}

function remember(shown) {
    session = { ...session, shown };
    storage.save(session);
}

/** A long press on the token: shows a hidden role and hides a visible one. */
function toggleRole() {
    if (Date.now() < (shownRecord()?.until ?? 0)) {
        if (snapshot.reveal.allowAgain) hideRole();
        return;
    }
    showRole();
}

function showRole() {
    const round = snapshot?.round;
    if (!round?.role) return;
    // the first showing is always allowed, the next ones only with "show again"
    if (shownRecord() && !snapshot.reveal.allowAgain) return;
    remember({ roundId: round.roundId, revision: round.revision, until: Date.now() + snapshot.reveal.seconds * 1000 });
    reportRevealed();
    render();
}

function hideRole() {
    const shown = shownRecord();
    if (shown) remember({ ...shown, until: 0 });
    render();
}

/**
 * The server doesn't confirm "role.revealed" and a message can get lost with the connection,
 * so it is repeated once on every new socket.
 */
function reportRevealed() {
    const shown = shownRecord();
    const socket = connection?.socket;
    if (!shown || !socket) return;
    const key = `${shown.roundId}:${shown.revision}`;
    if (reported?.socket === socket && reported.key === key) return;
    if (connection.send({ type: "role.revealed", roundId: shown.roundId, revision: shown.revision })) {
        reported = { socket, key };
    }
}

// ---- script ----

function closeScript() {
    if (!scriptOpen) return;
    scriptOpen = false;
    render();
    window.scrollTo(0, 0);
}

$("script-button").addEventListener("click", () => {
    // an entry in the history, so the "back" gesture of the phone closes the script
    history.pushState({ script: true }, "");
    scriptOpen = true;
    render();
    window.scrollTo(0, 0);
});
for (const button of document.querySelectorAll("[data-script-back]")) {
    button.addEventListener("click", () => history.back());
}
window.addEventListener("popstate", closeScript);

// A reload also reports the page as hidden, right after "pagehide". It must not end
// the showing, which goes on after the reload. A page kept for "back" is hidden as usual.
let unloading = false;
window.addEventListener("pagehide", (event) => { unloading = !event.persisted; });
window.addEventListener("pageshow", () => { unloading = false; });

// A phone put away or switched to another app must not keep the role on screen.
// Without "show again" it stays, otherwise one notification would take the role away for good.
document.addEventListener("visibilitychange", () => {
    if (document.hidden && !unloading && snapshot?.reveal.allowAgain && Date.now() < (shownRecord()?.until ?? 0)) {
        hideRole();
    }
});

// ---- connection ----

function startConnection() {
    snapshot = null;
    showScreen("waiting");
    for (const element of document.querySelectorAll("[data-player-name]")) element.textContent = session.name;
    const token = session.playerToken;
    connection = openConnection({
        code: roomCode,
        token,
        onStatus: setOnline,
        onSnapshot(message) {
            snapshot = message;
            render();
            reportRevealed();
        },
        onFinal: (reason) => endConnection(reason, token),
    });
}

function endConnection(reason, token) {
    connection = null;
    snapshot = null;
    scriptOpen = false;
    roleView.clear();
    setOnline(true);

    switch (reason) {
        case "unauthorized":
        case "kicked":
            storage.forget(token);
            showJoin(reason === "kicked" ? "removed" : "sessionLost");
            break;
        case "notFound":
            storage.forget(token);
            showMessage("notFoundTitle", "notFoundText", "enterCode", () => location.assign("/"));
            break;
        case "closed":
            storage.forget(token);
            showMessage("closedTitle", "closedText", "enterCode", () => location.assign("/"));
            break;
        case "replaced":
            showMessage("replacedTitle", "replacedText", "comeBack", () => {
                session = storage.load() ?? session;
                startConnection();
            });
            break;
        default:
            showMessage("outdatedTitle", "outdatedText", "reload", () => location.reload());
    }
}

// ---- joining ----

function showJoin(noticeKey) {
    session = null;
    $("join-notice").hidden = !noticeKey;
    $("join-notice").textContent = noticeKey ? text(noticeKey) : "";
    showScreen("join");
}

async function join(name) {
    let response;
    try {
        response = await fetch(`/api/v1/rooms/${encodeURIComponent(roomCode)}/players`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ protocolVersion: PROTOCOL_VERSION, name }),
        });
    } catch {
        return "network";
    }
    const body = await response.json().catch(() => null);
    if (!response.ok) {
        const code = body?.error?.code;
        return code && hasText(code) ? code : "unknownError";
    }
    session = { playerId: body.playerId, playerToken: body.playerToken, name: name.trim(), shown: null };
    storage.save(session);
    startConnection();
    return null;
}

function setError(form, key) {
    form.querySelector("[data-error]").textContent = key ? text(key) : "";
}

$("join-form").addEventListener("submit", async (event) => {
    event.preventDefault();
    const form = event.currentTarget;
    const button = form.querySelector("button");
    const name = $("name-input").value;
    if (!name.trim()) {
        setError(form, "INVALID_NAME");
        return;
    }
    button.disabled = true;
    setError(form, null);
    setError(form, await join(name));
    button.disabled = false;
});

$("code-form").addEventListener("submit", (event) => {
    event.preventDefault();
    const code = $("code-input").value.trim().toUpperCase();
    if (!CODE.test(code)) {
        setError(event.currentTarget, "badCode");
        return;
    }
    location.assign(`/r/${code}`);
});

// ---- start ----

for (const element of document.querySelectorAll("[data-text]")) {
    element.textContent = text(element.dataset.text);
}
for (const element of document.querySelectorAll("[data-room-code]")) {
    element.textContent = roomCode ?? "";
}

if (!roomCode) {
    showScreen("code");
} else if (!CODE.test(roomCode)) {
    showMessage("notFoundTitle", "notFoundText", "enterCode", () => location.assign("/"));
} else {
    session = storage.load();
    if (session?.playerToken) startConnection();
    else showJoin(null);
}
