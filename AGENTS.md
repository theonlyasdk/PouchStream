# AGENTS.md

Rules for any LLM or coding agent editing this Android project (Java + XML, no Kotlin, no Compose).
Goal: code that is clean, concise, easy to read, and written in traditional Java.

## 1. Before you write anything

- Read the files you are about to change, plus one neighbouring file, and copy the existing style.
- If a fact is missing (file name, ID, API, dependency), say "Not found". Never invent class names, view IDs, or library APIs.
- If the request is ambiguous, ask up to 3 short questions first. Then build.
- Do the smallest change that solves the task. No drive-by refactors, no renaming unrelated things.

## 2. Language and toolchain

- Java only. Do not add Kotlin, Compose, Coroutines, Hilt/Dagger, or Data Binding.
- XML layouts with `findViewById` (or ViewBinding only if the project already uses it).
- Use AndroidX, not the old support libraries.
- Do not add a new dependency unless asked. If you think one is needed, say why and wait.
- Avoid deprecated APIs. If one is unavoidable, add a one-line comment saying why.
- Always run the project's Android Lint (`./gradlew lint`) so the reported messages match Android Studio exactly. Do not substitute a different Java/Android linter whose wording or rules differ.

## 3. Traditional Java style

- Plain classes, plain `if`/`for`/`switch`. No clever one-liners.
- Prefer a `for` loop over a stream chain when the loop is easier to read.
- Use `var` never. Write the type out.
- Use lambdas only for simple listeners (`view.setOnClickListener(v -> play());`). Anything longer becomes a named method.
- No reflection, no annotation magic, no static state hacks.
- Use early returns to avoid deep nesting. Maximum 3 levels of indentation inside a method.
- One statement per line.
- Always use braces, and always put the body on its own line. A one-line `if (...) return;` is forbidden.
- Blank lines carry meaning. Group related statements, and put one blank line between each logical step: guard clause, setup, action, follow-up.
- Use `final` for constants and fields that never change. Do not litter local variables with `final`.

The snippet below is illustrative only, not real project code. It shows the formatting rules.

```java
// NO: one-line if, and no blank lines between logical steps
if (value < 0L) return 0L;

if (player == null || player.getPlaybackState() == Player.STATE_IDLE) return;
long duration = Math.max(0L, player.getDuration());
long position = Math.max(0L, player.getCurrentPosition());
long target = clampSeek(forward ? position + seekStepMs : position - seekStepMs, duration);
player.seekTo(target);
osd.showDoubleTapSeek(forward, seekStepMs);
showControls();

// YES: body on its own line, blank lines between logical steps
if (value < 0L)
    return 0L;

if (player == null || player.getPlaybackState() == Player.STATE_IDLE)
    return;

long duration = Math.max(0L, player.getDuration());
long position = Math.max(0L, player.getCurrentPosition());
long target = clampSeek(forward ? position + seekStepMs : position - seekStepMs, duration);

player.seekTo(target);
osd.showDoubleTapSeek(forward, seekStepMs);

showControls();
```

## 4. Size limits

- Method: about 20 lines. If longer, split it.
- Class: about 300 lines. If longer, extract a helper class.
- Method parameters: 4 or fewer. If more, group them in a small class.
- Activities and Fragments only wire up views and delegate. Logic lives elsewhere.

## 5. Naming

- Classes: `PascalCase` nouns (`VideoListAdapter`, `PlayerActivity`).
- Methods: `camelCase` verbs (`loadVideos`, `formatDuration`).
- Fields: `camelCase` with no `m` prefix and no Hungarian notation.
- Constants: `UPPER_SNAKE_CASE`.
- Boolean names read as questions: `isPlaying`, `hasSubtitles`.
- Names say what a thing is. No `data`, `temp`, `manager`, `helper`, `util` unless truly generic.
- Layout files: `activity_player.xml`, `fragment_video_list.xml`, `item_video.xml`.
- View IDs: `snake_case` with a type hint, e.g. `video_title_text`, `play_button`, `seek_bar`.

## 6. Package layout

Group by feature or by role, whichever the project already does. Do not mix both.

```text
com.example.app
  ui/        Activities, Fragments, Adapters
  data/      models, repositories, file/media scanning
  player/    playback logic
  util/      small static helpers (format time, size, etc.)
```

- One top-level class per file.
- Models are small classes with fields and getters. No logic in them beyond simple formatting.

## 7. Android-specific rules

- Never touch UI off the main thread. Never do disk, network, or media scanning on the main thread.
- Use `ExecutorService` + `Handler`/`runOnUiThread` for background work, or whatever the project already uses.
- Release resources in the matching lifecycle method (`MediaPlayer`, `ExoPlayer`, cursors, receivers, listeners).
- Do not hold an Activity or View in a static field or long-lived object.
- Use `RecyclerView` with a `ViewHolder` for lists. Use `DiffUtil` when the list changes.
- Request runtime permissions only when needed. Handle the denied case.
- Do not use `Context` casts to find the Activity. Pass what you need explicitly.
- Do not log secrets or full file paths in release code. Remove debug `Log` calls before finishing.

## 8. XML rules

- Move every user-visible string to `strings.xml`. Never hardcode text in layouts or Java.
- Colors go in `colors.xml`, dimensions in `dimens.xml`, styles in `styles.xml`/`themes.xml`.
- Repeated attribute groups become a `style`. Repeated layouts become `<include>`.
- Prefer `ConstraintLayout` for complex screens, `LinearLayout` for simple rows. Avoid deep nesting.
- Use `dp` for sizes and `sp` for text. Use `start`/`end`, not `left`/`right`.
- Add `contentDescription` to every image button.
- Keep attributes in a consistent order: id, layout size, position/margin, padding, appearance, behaviour.
- Delete unused layouts, drawables, strings, and IDs when you remove the code that used them.

## 9. Comments

- Code should explain itself. Do not comment what the code obviously does.
- Comment the "why" for anything non-obvious (a workaround, a device quirk, a format limit).
- Public methods that are not obvious get a one-line Javadoc.
- No commented-out code. No `TODO` without a short reason.

## 10. Errors and null handling

- Never swallow exceptions with an empty `catch`. Log or handle them.
- Catch the specific exception, not `Exception` or `Throwable`.
- Check for `null` where Android can return it (cursors, intents, extras, `getActivity()`).
- Show the user something useful when an operation fails (a Toast or a message), not a crash.

## 11. Imports and formatting

- No wildcard imports. Remove unused imports.
- Indent with 4 spaces per level, as set in `.editorconfig`. No tabs. Never mix tabs and spaces. Lines at most 100 characters.
- One blank line between methods. No stacked blank lines. Inside a method, use a single blank line to separate logical steps.
- Order inside a class: constants, fields, constructors, lifecycle methods, public methods, private methods, inner classes.

## 12. Before you finish

Check each item and fix it before reporting done:

1. The project builds (`./gradlew assembleDebug`) and Android Lint (`./gradlew lint`) shows no new warnings or errors, with messages matching Android Studio.
2. No unused imports, variables, methods, layouts, or resources.
3. No hardcoded strings, colors, or dimensions.
4. No one-line `if`, 4-space indentation only, and one blank line between logical steps in a method.
5. No method over about 20 lines, no class over about 300.
6. Only the files needed for the task changed.
7. Tell the user what you changed in a few plain sentences, and list anything marked "Not found".
