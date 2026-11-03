# Built-in Media Player — Feature Plan (VLC-style, clean room)

> Status: planned (pending implementation)
> Target: native Android app (Java + XML). Web portal receive-side sync included.
> Related docs: `android-app-feature-roadmap.md`, `docs/improvements-and-bugfixes.md`

## Goal

Add a native video/audio player mode to PouchStream, visually modeled on VLC for
Android (clean-room re-implementation of the *look*; no VLC/libVLC libraries).
It is opened via a new **"Media Player"** button on the homescreen, browses only
the server folder's media, and **synchronizes playback progress and player
settings between the native player and the web portal** so the user can resume
anywhere without manual seeking.

## Locked-in decisions

| Area | Decision |
|---|---|
| Engine | Media3/ExoPlayer; pure Java, custom XML views (no Compose; matches codebase) |
| Look | VLC's layout/patterns, PouchStream blue `#2196F3` accent; player screens use a dedicated force-dark theme |
| Media source | Server folder only (SAF tree via `StorageHelper`); no device-wide MediaStore scan |
| Library tabs | VIDEO \| AUDIO (each a folder tree from server root) + flat all-videos browse shortcut |
| Video playback | Foreground `PlayerActivity`; auto-load sibling `.srt/.ass/.vtt` subtitles |
| Audio playback | Background playback with media notification (`media3-session` `MediaSessionService`) |
| Progress sync | Shared in-process `WatchStateStore`; new `/api/watch-state` API for the web portal; merge rule: **furthest-position-wins** |
| Settings sync | Player + appearance preferences via `/api/player-settings`; portal reads/mirrors them |
| Server requirement | Media Player requires the server running —homescreen button dimmed otherwise |
| End of video | "Next: \<name\>" prompt (~4 s); explicit tap; never auto-plays |
| Delete | Per-row with confirmation dialog (`DocumentFile.delete()`); result also deletes the watch-state entry |
| Deferred (out of scope) | PiP, casting, equalizer UI, playlists, device-wide MediaStore scan |

## Architecture notes

- **Sync key = relative path** from the SAF tree root (via
  `StorageHelper.getFullDisplayPath`), not `content://` URIs. Wait — for exact
  stability the key is the resolved human/display path of the file within the
  server folder. This is required because document URIs are unstable across
  scans while the web portal only knows plain paths. Both clients (native
  player, web portal, server API) address files with the same key.
- **No localhost networking for the native player**: `PouchServer` (NanoHTTPD)
  runs in the same process, so the native player reads/writes the same
  `WatchStateStore` the server serves — zero round-trip.
- The **furthest-position-wins** merge lives in exactly one place
  (`WatchStateStore.recordProgress`), so the portal, the server API, and the
  native player all inherit it.
- Playback uses direct SAF `content://` URIs through ExoPlayer's default
  datasource (does not depend on the `/api/stream` endpoint or its known
  Range bugs documented in `docs/improvements-and-bugfixes.md`).
- The server API must honor existing `PouchServer` conventions: Basic Auth,
  read-only mode, the centralized CORS/Range handling patterns (~1.782).

## Phases

### Phase 1 — Foundations
*Files: `gradle/libs.versions.toml`, `app/build.gradle.kts`,
`res/values/themes.xml`, `res/values/colors.xml` (+ dimens/vectors),
`AndroidManifest.xml`*

- Add Media3 dependencies (`media3-exoplayer`, `media3-session`).
- New `Theme.PouchStream.Player` — force dark, blue accent tokens scoped to
  player screens; verify DayNight is not leaked to other activities.
- Manifest entries for `MediaLibraryActivity`, `PlayerActivity` (both
  `exported="false"`; player with
  `configChanges="orientation|screenSize|smallestScreenSize|screenLayout"` so
  rotation never restarts playback), and `AudioPlaybackService`
  (foreground `mediaPlayback`).

### Phase 2 — Shared state + server API (early, because it shapes the rest)
*Files: `WatchStateStore.java`, `PlayerSettingsStore.java`, `PouchServer.java`
(watch-state + player-settings handlers)*

- `WatchStateStore`: JSON prefs keyed by relative path; per-file position,
  duration, watched flag, last-played timestamp, track preferences;
  furthest-wins `recordProgress`; delete-file cascade.
- `PouchServer` endpoints: `GET/PUT /api/watch-state` (single or batch) and
  `GET/PUT /api/player-settings`, honoring Basic Auth + read-only rules.
- `PlayerSettingsStore`: playback speed, autoplay-next (on = default), external
  subtitle preference per file, appearance (light/dark) preference sync.

### Phase 3 — Library UI
*Files: `MediaLibraryActivity.java`, `MediaLibraryRepository.java`,
`MediaFileAdapter.java`, `MediaItem` model, `VideoCacheManager`,
layouts (`activity_media_library.xml`, `item_media_file.xml`, related vectors)*

- Dark top bar: title, search icon (filters the visible list), overflow menu.
- `TabLayout` + three views (swapped manually, no new ViewPager dependency):
  VIDEO / AUDIO = folder-tree navigation from the server root with breadcrumb,
  plus an all-videos flat `browse` shortcut. Rows queue in browse order.
- Thumbnail pipeline: `MediaMetadataRetriever` on a background executor with
  `LruCache` + small disk cache; fail-soft fallback to a generic icon;
  duration fallback `--:--`; paged loading for large folders.
- Row: thumbnail, 2-line title, `duration • size` line, watch-state summary
  ("resumes at 18:30"), ✓ watched badge, overflow menu (play, details, delete
  with confirm; delete cascades to the state store).
- `MainActivity`: new outlined "Media Player" button (`btnMediaPlayer`,
  styled like `btnOpenBrowser`) that is enabled only when
  `ServerService.isRunning()` and re-evaluated on resume.

### Phase 4 — Video player
*Files: `PlayerActivity.java`, `PlayerGestureHelper.java`,
`VideoPlayerController` wiring, layouts (`activity_player.xml`, custom
controller layout), seekbar/thumb assets, overflow menu resources*

- `PlayerView` + custom controller layout: current duration/remaining time on
  the sides, blue seekbar with a round thumb, circled center play/pause;
  controls auto-hide ≈3.5 s; tap-to-toggle; dimmed gradient overlay behind
  controls; immersive fullscreen; title bar.
- Aspects: fit/stretch/crop cycling from the overflow menu.
- `PlayerGestureHelper`: double-tap ±10 s with ripple, horizontal swipe seek
  with position preview, full-surface brightness (left edge) / volume (right
  edge) vertical swipes (coexisting with system gesture nav — gestures take the
  video surface; back still works via the system edge only), center band inset
  fallback if needed after manual testing.
- Overflow: playback speed, sleep timer, audio/subtitle track pickers
  (`TrackSelectionDialogBuilder`, blue-tint reconciliation), orientation lock.
- Resume via `WatchStateStore` (furthest of local/shared) + resume-position
  snackbar; subtitle auto-load from sibling files; "Next: \<name\>" prompt at
  end (in browse order); error dialog with retry; deleting from the library
  also cleans the state entry.

### Phase 5 — Audio player
*Files: `AudioPlaybackService.java` (MediaSessionService), notification assets,
`MediaLibraryActivity` handoff to the service, queue building*

- Queue = current audio folder (playback order behaves like a playlist);
  `mediaPlayback` foreground service; media notification with play/pause/next;
  media button routing; leaving the app keeps the music alive.

### Phase 6 — Web portal sync
*Files: `assets/web/js/player.js`, `assets/web/js/modules/playerControls.js`
(minimal touch), `assets/web/js/apiModule` additions, portal styles*

- `player.js` progress is moved to push/pull of `/api/watch-state`
  (furthest-wins on PUT; last known local state is a fallback).
- Portal reads `/api/player-settings` at page load (speed, autoplay,
  appearance / theme preference) and applies it in the UI.
- Existing localStorage values become the fallback path when
  `/api/*` errors.

### Phase 7 — Polish/QA
- Rotation mid-playback, huge folders (thousands of files), corrupted
  thumbnails, playback from authed sync flows, server-stop-while-playing
  (player shows a notice and pauses instead of hanging), DayNight regression
  of other screens (player force-dark not leaked), battery/Doze behavior,
  audio focus.

## Risks / watch-outs

- `MediaMetadataRetriever` is slow and can return null frames on odd codecs.
- `TrackSelectionDialogBuilder` ships with its own Media3-ish KitKat-era
  styling; expect manual blue theming.
- `PouchServer` already has documented fd-leak bugs in streaming (`docs`);
  native playback avoids `/api/stream`, but the portal must not lean on it
  further before they're fixed.
- `PouchServer.handleStream`/upload flows may not require any change; only new
  end-points are added in Phase 6, and everything else is additive.

## Suggested phase order rationale

Shared state + API before pretty screens: the player is sync-capable from
day one instead of being retrofitted.
