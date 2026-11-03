/**
 * Watch-state + player-settings sync between the web portal and the phone
 * player (through PouchServer's /api/watch-state + /api/player-settings).
 *
 * Merge rule mirrors the native player: FURTHEST POSITION WINS. The portal
 * keeps its resume map in localStorage ('player.video:seek_positions', key =
 * server-relative path, value = seconds); the server document stores
 * milliseconds keyed by the same path.
 */
export const PlayerSync = (() => {
    const LS_KEY = 'player.video:seek_positions';
    const PUSH_INTERVAL_MS = 5000;

    let lastPushAt = 0;
    let pendingPayload = null;
    let pushing = false;
    let hasQueuedForce = false;
    /** Conflicts reported by the last pull, keyed by relative path. */
    let pendingConflicts = {};

    function readLocalPositions() {
        try { return JSON.parse(localStorage.getItem(LS_KEY) || '{}'); } catch (_) { return {}; }
    }

    function writeLocalPositions(map) {
        try { localStorage.setItem(LS_KEY, JSON.stringify(map)); } catch (_) {}
    }

    /**
     * Merges the server document into the local resume map.
     * Server entry: { path, position(ms), duration(ms), watched }
     * @return {Promise<boolean|null>} true on success, null when offline.
     */
    async function pullWatchState() {
        try {
            const res = await fetch('/api/watch-state');
            if (!res.ok) return null;
            const data = await res.json();
            const entries = data && data.entries ? data.entries : {};
            pendingConflicts = data && data.conflicts ? data.conflicts : {};
            const local = readLocalPositions();
            let changed = false;
            for (const [key, entry] of Object.entries(entries)) {
                if (pendingConflicts[key]) continue; // the dialog decides which side wins
                const posSec = Number(entry.position || 0) / 1000;
                const durSec = Number(entry.duration || 0) / 1000;
                // Fully watched (or within the tail) → drop the resume point like the native player
                if (entry.watched || (durSec > 0 && posSec >= durSec - 5)) {
                    if (key in local) { delete local[key]; changed = true; }
                    continue;
                }
                if (posSec > 3) {
                    const localPos = Number(local[key]) || 0;
                    if (!(key in local) || posSec > localPos + 0.4) {
                        local[key] = posSec;
                        changed = true;
                    }
                }
            }
            if (changed) writeLocalPositions(local);
            return true;
        } catch (_) {
            return null; // server off → localStorage fallback stays as-is
        }
    }

    /**
     * Pushes one entry to /api/watch-state with throttling (4 pushes/min).
     * force=true bypasses the throttle (pause/stop/unload).
     */
    function pushWatchState(path, positionSec, durationSec, force) {
        if (!path || positionSec == null || isNaN(positionSec)) return;
        pendingPayload = {
            path,
            position: Math.max(0, Math.round(positionSec * 1000)),
            duration: Math.max(0, Math.round((durationSec || 0) * 1000)),
            source: 'web'
        };
        if (force) {
            hasQueuedForce = true;
        }
        const now = Date.now();
        if (!force && now - lastPushAt < PUSH_INTERVAL_MS) return;
        if (pushing) return;

        pushing = true;
        hasQueuedForce = false;
        lastPushAt = now;
        const payload = pendingPayload;
        pendingPayload = null;

        fetch('/api/watch-state', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        }).catch(() => {}).finally(() => {
            pushing = false;
            if (pendingPayload) {
                if (hasQueuedForce) {
                    hasQueuedForce = false;
                    const next = pendingPayload;
                    pushWatchState(next.path, next.position / 1000, next.duration / 1000, true);
                } else {
                    lastPushAt = 0; // flush the newer update on the next tick
                }
            }
        });
    }

    /** keepalive flush for beforeunload (survives page close when allowed). */
    function flushBeacon() {
        if (!pendingPayload) return;
        const payload = pendingPayload;
        pendingPayload = null;
        try {
            fetch('/api/watch-state', {
                method: 'PUT',
                keepalive: true,
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(payload)
            }).catch(() => {});
        } catch (_) {}
    }

    /**
     * Portal mirrors the synced appearance (light / dark / system → media query).
     */
    async function pullAppearance() {
        try {
            const res = await fetch('/api/player-settings');
            if (!res.ok) return;
            const data = await res.json();
            const appearance = data && data.settings ? data.settings.appearance : null;
            if (!appearance) return;
            let theme = appearance;
            if (theme === 'system') {
                theme = window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches
                    ? 'light' : 'dark';
            }
            if (theme === 'light' || theme === 'dark') {
                document.documentElement.setAttribute('data-bs-theme', theme);
            }
        } catch (_) { /* server off → keep the portal's own theme */ }
    }

    /** Conflict for one file from the last pull, or null. */
    function getConflict(path) {
        return pendingConflicts[path] || null;
    }

    /**
     * Applies the viewer's choice: the server collapses both source positions
     * onto the chosen one (bypassing furthest-wins), and the local resume map
     * is updated so the video seeks there on load.
     * @return {Promise<object|null>} resolved entry, or null on failure.
     */
    async function resolveConflict(path, source) {
        try {
            const res = await fetch('/api/watch-state/resolve', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ path, source })
            });
            if (!res.ok) return null;
            const data = await res.json();
            const entry = data && data.entry ? data.entry : null;
            delete pendingConflicts[path];
            if (entry) {
                const local = readLocalPositions();
                const posSec = Number(entry.position || 0) / 1000;
                if (entry.watched || posSec <= 0) {
                    delete local[path];
                } else {
                    local[path] = posSec;
                }
                writeLocalPositions(local);
            }
            return entry;
        } catch (_) {
            return null;
        }
    }

    return { pullWatchState, pushWatchState, flushBeacon, pullAppearance, getConflict, resolveConflict };
})();
