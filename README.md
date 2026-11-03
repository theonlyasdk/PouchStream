# PouchStream

Lightweight local file server for Android — stream and manage files over Wi-Fi.

## Features
- Foreground service with persistent notification (Stop / Open Browser)
- Quick settings tile and home-screen widget for server control
- Wi-Fi & wake lock, autostart on boot, battery optimization prompt
- Theme: System / Light / Dark
- Security: Basic Auth, read-only mode, port auto-switch
- Storage: picks any folder via SAF, lists, uploads, downloads, range streaming
- Media library: browse, sort, multi-select, copy/move, delete confirm, details
- Native player: gestures, OSD, subtitles, speed, aspect, sleep timer, next-up autoplay, back-exit confirmation
- Watch-state sync: resume position shared between phone and web
- Web portal: video player, movie mode with metadata, image viewer, Monaco editor, bulk actions, drag & drop, favorites/recent, keyboard help
- Fully offline portal: embedded fonts and bundled icons

## Run
```bash
# dev web server (Windows)
python tools/dev_server.py      # http://localhost:8080  shared: testdata/dev_sample_data
# optional: python tools/dev_server.py --port 8090 --ffmpeg "C:\path\to\ffmpeg.exe"
# or
tools/run_dev_server.bat

# Android
./gradlew assembleDebug
./gradlew assembleRelease     # signed with debug keystore
tools/build_and_sign_apk.bat  # builds debug + release
adb install -r -t app/build/outputs/apk/release/app-release.apk
```

## Stack
Android SDK, NanoHTTPD, DocumentFile, Material, WebView assets (HTML/CSS/JS)

# License
Licensed under the MIT license.