/*
 * What the page remembers per room: { playerId, playerToken, name, shown }.
 * `shown` is { roundId, revision, until }: which role has been opened and until when
 * it stays on screen. The role itself is never stored.
 */
export function roomStorage(code, seat) {
    // `?seat=2` gives a tab its own storage, to test several players in one browser
    const key = `thetome.room.${code}` + (seat ? `.${seat}` : "");
    let fallback = null;

    return {
        load() {
            try {
                return JSON.parse(localStorage.getItem(key)) ?? fallback;
            } catch {
                return fallback;
            }
        },
        save(session) {
            // the copy in memory keeps the page working where storage is forbidden
            fallback = session;
            try {
                localStorage.setItem(key, JSON.stringify(session));
            } catch {
                // private mode or a full storage
            }
        },
        /** Forgets the session, unless another tab has already stored a newer one. */
        forget(playerToken) {
            const current = this.load();
            if (current && current.playerToken !== playerToken) return;
            fallback = null;
            try {
                localStorage.removeItem(key);
            } catch {
                // nothing was stored then
            }
        },
    };
}
