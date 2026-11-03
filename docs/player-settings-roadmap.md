# Player settings roadmap

Decided list of new player options. Built for a layman viewer: every row must be
explainable in one plain sentence, safe to leave at its default, and must not require
knowing what a codec, container, keyframe or bitrate is.

Already shipped (not repeated below): theme, default speed, resume, autoplay next,
auto-rotate landscape, skip silence, fast seek, hide-controls delay, default aspect,
subtitle size, double-tap seek step, the three gesture switches, clear watch history.

## Decisions taken

| Question | Answer |
|---|---|
| Groups in this round | A (fix what feels broken) + B (everyday conveniences) |
| Subtitle and audio delay scope | Global default, plus a per-file override that is remembered |
| Delay value UI | `−` / value / `+` stepper, 0.5s steps, clamped to ±10s |
| Delay editing location | Player settings rows only — no new on-screen control |
| Loud volume | Yes, switch, player only |
| Preferred language | One row, default `Auto` = phone language, short fixed list |
| Hold-to-fast-forward | Fixed 2x, not configurable |
| Repeat | Settings row and a More-options page; no new transport icon |
| Seek preview thumbnails | Build in this round |
| Ask-before-resume banner | Cut — keep silent resume |
| Elapsed vs remaining time | Cut from settings — stays a tap-only toggle |
| Web portal | Mirror every new key through `toJson` / `applyPatch` |
| Advanced settings | Hidden behind their own screen; the main list stays short |
| Groups C and D | Deferred, not rejected |

## The split

A row belongs in Advanced when its summary needs a technical term (keyframe, "when the
format supports it") or when a wrong value quietly degrades playback in a way the
viewer cannot diagnose. Everything else stays on the main list.

Main list — Player settings:

- Theme
- Default playback speed
- Resume playback
- Autoplay next video
- Auto-rotate landscape videos
- Subtitle text size
- Swipe to seek / Brightness swipe / Volume swipe
- Clear watch history
- Advanced settings  *(opens the second screen)*

Advanced — reached only from that row:

- Seeking & timing: double-tap seek step, hide controls after, fast seek
- Picture & sound: default aspect ratio, skip silence

Shipped as part of the split:

- [x] `PlayerAdvancedSettingsActivity` + `activity_player_advanced_settings.xml`
- [x] The five advanced rows moved out of `activity_player_settings.xml`
- [x] Shared dialogs and value labels extracted into `PlayerSettingsDialogs`, so both
      screens offer identical choices and neither activity grows a copy of them
- [x] Manifest entry for the new activity
- [x] `GET /api/player-settings` returns an `advanced` array naming the grouped keys.
      The portal has no player-settings editor today, so there is no web list to
      re-group yet; the array is what a future web page will read.

New options land on the side shown here: subtitle delay, audio delay and Loud volume
are Advanced; Repeat and Preferred language are main-list.

## To build

### 1. Subtitle delay

- [ ] `PlayerSettingsStore`: `KEY_SUBTITLE_DELAY` / `subtitleDelayMs`, default 0,
      stored in 500 ms steps, clamped −10000..10000.
- [ ] Per-file overrides keyed by relative path, same pattern as saved resume
      positions, so clearing watch history clears them too.
- [ ] `PlayerAdvancedSettingsActivity`: stepper row under a new Timing section,
      summary showing the current value in seconds.
- [ ] `PlayerActivity`: shift the subtitle render timing on the Media3 path that
      actually exists in 1.11.1. Check the bundled AAR for the real API before
      writing this line of code.
- [ ] Portal: key added to `toJson` and `applyPatch`.

### 2. Audio delay

- [ ] Same storage shape: `KEY_AUDIO_DELAY` / `audioDelayMs`, stepper row under the
      same Advanced Timing section.
- [ ] `PlayerActivity`: shift the audio render timing. Media3 exposes this through an
      audio renderer / `AudioSink` offset, but the exact call must be confirmed
      against the bundled 1.11.1 AAR before coding — do not guess it.
- [ ] Not applied to DLNA or web playback.

### 3. Loud volume

- [ ] `PlayerSettingsStore`: `KEY_LOUD_VOLUME`, switch in Advanced, default off.
- [ ] `PlayerActivity`: raise the output gain through Media3's audio processing hook.
      Confirm the real class name against the bundled 1.11.1 AAR before coding, and
      keep the boost bounded so phone speakers do not clip.
- [ ] Player only: nothing else in the app changes.

### 4. Preferred language

- [ ] `PlayerSettingsStore`: `KEY_PREFERRED_LANGUAGE`, string token, default `auto`.
- [ ] Main-list row. Choices: `Auto (phone language)`, English, Hindi, Tamil,
      Telugu, Malayalam, Kannada.
- [ ] Track selection: pick the audio track whose `Format.language` matches, then the
      external subtitle whose language or filename hint matches, falling back to the
      current behaviour when nothing matches.
- [ ] Must not fight the manual Tracks menu: a manual choice wins for that video.
- [ ] `PlayerActivity` and the web portal both get the key.

### 5. Hold to fast-forward

- [ ] Press and hold anywhere on the video surface runs at 2x; release returns to the
      speed the viewer chose.
- [ ] Show the existing OSD speed chip while held, so it is obvious why the video is
      racing.
- [ ] Must not break double-tap seek or the swipe-to-seek gesture — hold starts only
      after the double-tap window closes and only if no drag began.
- [ ] No settings row; behaviour is always on.

### 6. Repeat

- [ ] `PlayerSettingsStore`: `KEY_REPEAT_MODE`, `off` / `one` / `all`, default `off`.
- [ ] Main-list row with the existing choice-dialog pattern.
- [ ] More-options page, next to sleep timer, using the existing choice-page helper.
- [ ] `onPlaybackEnded()` honours it: `one` replays the current file, `all` wraps the
      queue to the first item, `off` keeps today's autoplay behaviour.

### 7. Seek preview thumbnails

- [ ] Server: a thumbnail-at-time endpoint over the shared folder, reusing the
      existing thumbnail pipeline and cache directory.
- [ ] Player: strip of frames above the seek bar while dragging, with the timecode
      already shown by the scrub preview.
- [ ] Cache on disk, and the frames must be cleared by the existing
      "Clear watch history" storage action or a sibling action.
- [ ] Needs a graceful no-preview fallback: if extraction fails, the seek bar keeps
      working exactly as it does today.

### 8. Portal parity

- [ ] Every key from 1–7 in `toJson` and `applyPatch`, matching the existing naming.
- [ ] Portal settings page renders the new rows without a hand-written list per key.

## Cut, do not build

- Ask-before-resuming banner.
- A settings row for elapsed vs remaining time.
- Any on-screen delay control.
- A new transport icon for repeat.

## Deferred (group C and D)

Subtitle style presets, subtitle position, child lock, gesture help overlay, explicit
keep-screen-on, reset player settings to defaults, cache storage row with a clear
button.

## Deliberately never candidates

Decoder choice (hardware/software), buffer size, bitrate caps, keyframe settings,
audio channel layout, subtitle font file, per-codec overrides.

## Open design question

Delay is decided as "global default + remembered per file", but the only editing UI is
the Player settings row. Two ways to close that gap:

1. When Player settings is opened from the player, the two delay rows write to the
   current file and their summary says "For this video"; opened from the main screen
   they write the global default. One row, two targets, decided by where you came from.
2. The rows always edit the global default, and a per-file deviation can only be made
   by temporarily changing the default — which then applies to everything.

Option 1 keeps the promise of a per-file fix and is what I would build, but it makes
the row mean two different things. Say which one you want before item 1 is started.
