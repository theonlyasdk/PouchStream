#!/usr/bin/env python3
"""
PouchStream Development Server for Windows / Desktop
Simulates the Android PouchStream server with the exact same APIs, video range streaming,
and serves the Web UI directly from app/src/main/assets/web.
"""

import os
import sys
import json
import time
import hashlib
import mimetypes
import argparse
import shutil
import subprocess
import email.parser
import email.policy
from http.server import HTTPServer, BaseHTTPRequestHandler
from urllib.parse import urlparse, parse_qs, unquote

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
PROJECT_ROOT = os.path.normpath(os.path.join(SCRIPT_DIR, ".."))
WEB_DIR = os.path.join(PROJECT_ROOT, "app", "src", "main", "assets", "web")
DEFAULT_SHARED_DIR = os.path.join(PROJECT_ROOT, "testdata", "dev_sample_data")
THUMB_CACHE_DIR = os.path.join(PROJECT_ROOT, "build", "dev_thumbs")
THUMB_WIDTH = 320
THUMB_MAX_WIDTH = 1920
THUMB_JPEG_QUALITY = 4  # ffmpeg -q:v scale (2 best .. 31 worst), roughly quality 80
THUMB_SEEK_RATIO = 0.3  # same frame position the Android server uses
VIDEO_EXTS = {
    "mp4", "m4v", "mkv", "webm", "mov", "avi", "wmv", "flv",
    "mpg", "mpeg", "ts", "m2ts", "3gp", "3g2", "vob", "ogv", "divx",
}
# ffmpeg is not required to preview the UI, but thumbnails need it.
# %VARS% are expanded at lookup time; Windows paths are case-insensitive.
FFMPEG_CANDIDATES = [
    r"C:\ffmpeg\bin\ffmpeg.exe",
    r"C:\ffmpeg\ffmpeg.exe",
    r"C:\ffmpeg\ffmpeg-win64\bin\ffmpeg.exe",
    r"C:\ffmpeg\ffmpeg-master-latest-win64-gpl\bin\ffmpeg.exe",
    r"C:\ffmpeg-shared\bin\ffmpeg.exe",
    r"C:\ffmpeg-gpl\bin\ffmpeg.exe",
    r"C:\ffmpeg-master-latest-win64-gpl\bin\ffmpeg.exe",
    r"C:\ffmpeg-master-latest-win64-gpl-shared\bin\ffmpeg.exe",
    r"C:\Program Files\ffmpeg\bin\ffmpeg.exe",
    r"C:\Program Files\ffmpeg\ffmpeg.exe",
    r"C:\Program Files (x86)\ffmpeg\bin\ffmpeg.exe",
    r"C:\Program Files (x86)\ffmpeg-master-latest-win64-gpl\bin\ffmpeg.exe",
    r"C:\Program Files\File Converter\ffmpeg.exe",
    r"C:\Program Files (x86)\File Converter\ffmpeg.exe",
    r"C:\Program Files\Gyan\ffmpeg\bin\ffmpeg.exe",
    r"C:\Program Files (x86)\Gyan\ffmpeg\bin\ffmpeg.exe",
    r"C:\Program Files\Gyan\FreeCodecPack\bin\ffmpeg.exe",
    r"C:\Program Files (x86)\Gyan\FreeCodecPack\bin\ffmpeg.exe",
    r"C:\Program Files\K-Lite Codec Pack\ffmpeg\bin\ffmpeg.exe",
    r"C:\Program Files\K-Lite Codec Pack\Tools\ffmpeg.exe",
    r"C:\Program Files (x86)\K-Lite Codec Pack\Tools\ffmpeg.exe",
    r"C:\ProgramData\chocolatey\bin\ffmpeg.exe",
    r"C:\ProgramData\ffmpeg\bin\ffmpeg.exe",
    r"C:\ProgramData\ffmpeg\ffmpeg.exe",
    r"C:\tools\ffmpeg\bin\ffmpeg.exe",
    r"C:\tools\ffmpeg\ffmpeg.exe",
    r"C:\tools\ffmpeg-master-latest-win64-gpl\bin\ffmpeg.exe",
    r"%LOCALAPPDATA%\Microsoft\WinGet\Links\ffmpeg.exe",
    r"%LOCALAPPDATA%\Programs\ffmpeg\bin\ffmpeg.exe",
    r"%LOCALAPPDATA%\Programs\ffmpeg\ffmpeg.exe",
    r"%LOCALAPPDATA%\ffmpeg\bin\ffmpeg.exe",
    r"%LOCALAPPDATA%\ffmpeg\ffmpeg.exe",
    r"%LOCALAPPDATA%\Gyan\ffmpeg\bin\ffmpeg.exe",
    r"%LOCALAPPDATA%\Programs\Gyan\FreeCodecPack\bin\ffmpeg.exe",
    r"%APPDATA%\ffmpeg\bin\ffmpeg.exe",
    r"%APPDATA%\ffmpeg\ffmpeg.exe",
    r"%USERPROFILE%\ffmpeg\bin\ffmpeg.exe",
    r"%USERPROFILE%\ffmpeg\ffmpeg.exe",
    r"%USERPROFILE%\scoop\shims\ffmpeg.exe",
    r"%USERPROFILE%\scoop\apps\ffmpeg\current\bin\ffmpeg.exe",
    r"%USERPROFILE%\scoop\apps\ffmpeg\current\ffmpeg.exe",
    r"%USERPROFILE%\Downloads\ffmpeg\bin\ffmpeg.exe",
    r"%USERPROFILE%\bin\ffmpeg.exe",
    r"C:\msys64\mingw64\bin\ffmpeg.exe",
    r"C:\msys64\usr\bin\ffmpeg.exe",
    r"C:\msys64\bin\ffmpeg.exe",
    r"C:\msys2\mingw64\bin\ffmpeg.exe",
    r"C:\MinGW\bin\ffmpeg.exe",
    r"C:\mingw64\bin\ffmpeg.exe",
    r"C:\cygwin\bin\ffmpeg.exe",
    r"C:\cygwin64\bin\ffmpeg.exe",
    r"C:\bin\ffmpeg.exe",
    r"C:\apps\ffmpeg\bin\ffmpeg.exe",
    r"C:\PortableApps\ffmpeg\bin\ffmpeg.exe",
    r"C:\Users\Public\ffmpeg\bin\ffmpeg.exe",
    r"D:\ffmpeg\bin\ffmpeg.exe",
    r"D:\ffmpeg\ffmpeg.exe",
    r"D:\Program Files\ffmpeg\bin\ffmpeg.exe",
    r"D:\Program Files\ffmpeg-master-latest-win64-gpl\bin\ffmpeg.exe",
    r"E:\ffmpeg\bin\ffmpeg.exe",
    r"E:\Program Files\ffmpeg\bin\ffmpeg.exe",
]

# Ensure common media/web types are registered
mimetypes.add_type("video/mp4", ".mp4")
mimetypes.add_type("video/webm", ".webm")
mimetypes.add_type("video/x-matroska", ".mkv")
mimetypes.add_type("text/markdown", ".md")
mimetypes.add_type("application/javascript", ".js")
mimetypes.add_type("text/css", ".css")
mimetypes.add_type("font/woff2", ".woff2")
mimetypes.add_type("font/woff", ".woff")
mimetypes.add_type("font/ttf", ".ttf")


def find_ffmpeg(explicit=None):
    """Locate ffmpeg: --ffmpeg flag, POUCHSTREAM_FFMPEG env var, PATH, then common installs."""
    for candidate in (explicit, os.environ.get("POUCHSTREAM_FFMPEG"), shutil.which("ffmpeg")):
        if candidate and os.path.isfile(candidate):
            return os.path.abspath(candidate)
    for candidate in FFMPEG_CANDIDATES:
        path = os.path.expandvars(candidate)
        if os.path.isfile(path):
            return path
    return None


class ThumbnailCache:
    """Disk-cached JPEG posters generated with ffmpeg, mirroring /api/thumbnail on the phone."""

    def __init__(self, ffmpeg_path, cache_dir=THUMB_CACHE_DIR):
        self.ffmpeg_path = ffmpeg_path
        self.cache_dir = cache_dir
        self._durations = {}

    @property
    def enabled(self):
        return bool(self.ffmpeg_path)

    def _cache_key(self, real_path, width):
        stat = os.stat(real_path)
        material = f"{real_path}|{int(stat.st_mtime)}|{stat.st_size}|{width}"
        return hashlib.sha1(material.encode("utf-8")).hexdigest()

    def duration_ms(self, real_path):
        stat = os.stat(real_path)
        key = (real_path, int(stat.st_mtime), stat.st_size)
        if key in self._durations:
            return self._durations[key]
        duration = 0.0
        try:
            probe = subprocess.run(
                [self.ffmpeg_path, "-hide_banner", "-i", real_path],
                capture_output=True, text=True, timeout=30,
                encoding="utf-8", errors="replace",
            )
            for line in probe.stderr.splitlines():
                marker = "Duration: "
                if marker in line:
                    stamp = line.split(marker, 1)[1].split(",", 1)[0].strip()
                    hh, mm, ss = stamp.split(":")
                    duration = int(hh) * 3600 + int(mm) * 60 + float(ss)
                    break
        except Exception:
            duration = 0.0
        self._durations[key] = duration
        return duration

    @staticmethod
    def normalize_width(value):
        try:
            width = int(value)
        except (TypeError, ValueError):
            return THUMB_WIDTH
        return max(64, min(width, THUMB_MAX_WIDTH))

    def get(self, real_path, width=THUMB_WIDTH):
        """Return a cached JPEG path, generating it on first use. None if it cannot be made."""
        if not self.enabled:
            return None
        width = self.normalize_width(width)
        try:
            cached = os.path.join(self.cache_dir, self._cache_key(real_path, width) + ".jpg")
            if os.path.isfile(cached) and os.path.getsize(cached) > 0:
                return cached
            os.makedirs(self.cache_dir, exist_ok=True)
            seek_seconds = self.duration_ms(real_path) * THUMB_SEEK_RATIO
            tmp = cached + f".{os.getpid()}.tmp.jpg"
            cmd = [self.ffmpeg_path, "-hide_banner", "-loglevel", "error"]
            if seek_seconds > 0:
                cmd += ["-ss", f"{seek_seconds:.3f}"]
            cmd += [
                "-i", real_path,
                "-frames:v", "1",
                "-vf", f"scale='min({width},iw)':-2",
                "-q:v", str(THUMB_JPEG_QUALITY),
                "-f", "mjpeg", "-y", tmp,
            ]
            result = subprocess.run(cmd, capture_output=True, timeout=90)
            if result.returncode != 0 or not os.path.isfile(tmp) or os.path.getsize(tmp) == 0:
                if os.path.exists(tmp):
                    os.remove(tmp)
                print(f"[DevServer] thumbnail failed for {real_path}: "
                      f"{result.stderr.decode('utf-8', 'replace').strip()[:200]}")
                return None
            os.replace(tmp, cached)
            return cached
        except Exception as exc:
            print(f"[DevServer] thumbnail error for {real_path}: {exc}")
            return None


def create_sample_videos(target_dir, ffmpeg_path):
    """Small synthetic clips so the Videos tab and its thumbnails have something to show."""
    if not ffmpeg_path:
        return
    samples = [
        ("Sample - Color Bars.mp4", "smptebars=size=640x360:rate=24", 3),
        ("Sample - Test Pattern.mp4", "testsrc2=size=640x360:rate=24", 5),
        ("Sample - Motion.mp4", "mandelbrot=size=640x360:rate=24", 4),
    ]
    for name, source, seconds in samples:
        out_path = os.path.join(target_dir, name)
        if os.path.exists(out_path):
            continue
        for codec in (["-c:v", "libx264", "-preset", "veryfast"], ["-c:v", "mpeg4", "-q:v", "5"]):
            cmd = [ffmpeg_path, "-hide_banner", "-loglevel", "error", "-f", "lavfi",
                   "-i", source, "-t", str(seconds), "-pix_fmt", "yuv420p",
                   "-movflags", "+faststart"] + codec + ["-y", out_path]
            try:
                completed = subprocess.run(cmd, capture_output=True, timeout=120)
                if completed.returncode == 0 and os.path.isfile(out_path) and os.path.getsize(out_path) > 0:
                    break
                error_text = completed.stderr.decode("utf-8", "replace").strip()
                print(f"[DevServer] sample video {name} failed: {error_text[:200]}")
            except Exception as exc:
                print(f"[DevServer] sample video {name} error: {exc}")


def create_sample_files(target_dir, ffmpeg_path=None):
    """Creates sample files and folders in the test directory if empty, for testing the UI."""
    os.makedirs(target_dir, exist_ok=True)
    sample_txt = os.path.join(target_dir, "welcome.txt")
    if not os.path.exists(sample_txt):
        with open(sample_txt, "w", encoding="utf-8") as f:
            f.write("Welcome to PouchStream Web Portal!\n\nThis file is served by the local Windows dev server.\nYou can edit this file right inside the web editor (Ctrl+S to save) and changes save live to disk.\n")

    sample_md = os.path.join(target_dir, "notes.md")
    if not os.path.exists(sample_md):
        with open(sample_md, "w", encoding="utf-8") as f:
            f.write("# PouchStream Notes\n\n- Remote file manager\n- Video streaming with range requests\n- In-editor editing\n")

    docs_dir = os.path.join(target_dir, "documents")
    os.makedirs(docs_dir, exist_ok=True)
    sample_sub = os.path.join(docs_dir, "sample_code.js")
    if not os.path.exists(sample_sub):
        with open(sample_sub, "w", encoding="utf-8") as f:
            f.write("// Sample script in subfolder\nconsole.log('PouchStream is running!');\n")

    create_sample_videos(target_dir, ffmpeg_path)

def parse_post_data(handler):
    content_type = handler.headers.get("Content-Type", "")
    length = int(handler.headers.get("Content-Length", 0))
    raw_body = handler.rfile.read(length)

    fields = {}
    files = []

    if "application/json" in content_type:
        try:
            return json.loads(raw_body.decode("utf-8")), files
        except Exception:
            return {}, files

    if "multipart/form-data" in content_type:
        header_bytes = f"Content-Type: {content_type}\r\nMIME-Version: 1.0\r\n\r\n".encode("latin1")
        msg = email.parser.BytesParser(policy=email.policy.default).parsebytes(header_bytes + raw_body)
        if msg.is_multipart():
            for part in msg.iter_parts():
                name = part.get_param("name", header="content-disposition")
                filename = part.get_filename()
                payload = part.get_payload(decode=True)
                if filename:
                    files.append({"field": name, "filename": filename, "data": payload})
                elif name:
                    fields[name] = payload.decode("utf-8", errors="replace").strip() if payload else ""
        return fields, files

    parsed = parse_qs(raw_body.decode("utf-8", errors="replace"))
    for k, v in parsed.items():
        fields[k] = v[0] if v else ""
    return fields, files


def _entry_millis(entry, ms_key, sec_key):
    """Reads a watch-state time as milliseconds, accepting old *Sec payloads."""
    value = entry.get(ms_key)
    try:
        if value is not None:
            return max(0, int(round(float(value))))
        if entry.get(sec_key) is not None:
            return max(0, int(round(float(entry[sec_key]) * 1000)))
    except (TypeError, ValueError):
        return None
    return 0


def _conflict_of(entry):
    """Mirrors WatchStateStore.conflictOf for the portal's dev session."""
    if not entry or entry.get("watched"):
        return None
    phone = int(entry.get("phonePosition") or 0)
    web = int(entry.get("webPosition") or 0)
    if phone < 5000 or web < 5000:
        return None
    resolved_at = int(entry.get("resolvedAt") or 0)
    if int(entry.get("phoneAt") or 0) <= resolved_at:
        return None
    if int(entry.get("webAt") or 0) <= resolved_at:
        return None
    if abs(phone - web) <= 30000:
        return None
    duration = int(entry.get("duration") or 0)
    if duration > 0 and (
        phone >= duration * 0.95 or phone >= duration - 90000
        or web >= duration * 0.95 or web >= duration - 90000
    ):
        return None
    return {"path": entry.get("path", ""), "phone": phone, "web": web, "duration": duration}

class PouchRequestHandler(BaseHTTPRequestHandler):

    def send_cors_headers(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "*")

    def do_OPTIONS(self):
        self.send_response(200)
        self.send_cors_headers()
        self.end_headers()

    def do_GET(self):
        if self.reject_if_kicked():
            return
        parsed = urlparse(self.path)
        path = parsed.path
        query = parse_qs(parsed.query)

        if path.startswith("/api/"):
            self.handle_api_get(path, query)
        else:
            self.serve_static(path)

    def reject_if_kicked(self):
        """Mirror the phone's temporary kick cooldown: 403 until it expires."""
        ip = self.client_address[0]
        until = self.server.kicked_until.get(ip)
        if not until:
            return False
        remaining = until - time.time()
        if remaining <= 0:
            self.server.kicked_until.pop(ip, None)
            return False
        self.send_json_error(403, "Disconnected by the server administrator",
                             retry_after=int(remaining) + 1)
        return True

    def do_POST(self):
        if self.reject_if_kicked():
            return
        parsed = urlparse(self.path)
        path = parsed.path
        if path.startswith("/api/"):
            self.handle_api_post(path)
        else:
            self.send_error(404, "Not Found")

    def do_PUT(self):
        if self.reject_if_kicked():
            return
        parsed = urlparse(self.path)
        if parsed.path.startswith("/api/"):
            self.handle_api_write(parsed.path, parse_qs(parsed.query), "PUT")
        else:
            self.send_error(404, "Not Found")

    def do_DELETE(self):
        if self.reject_if_kicked():
            return
        parsed = urlparse(self.path)
        if parsed.path.startswith("/api/"):
            self.handle_api_write(parsed.path, parse_qs(parsed.query), "DELETE")
        else:
            self.send_error(404, "Not Found")

    def handle_api_write(self, path, query, method):
        """Watch-state and player-settings sync, kept in memory for the dev session."""
        if path == "/api/watch-state":
            if method == "DELETE":
                rel_path = query.get("path", [""])[0]
                removed = self.server.watch_state.pop(rel_path, None) is not None
                self.send_json({"success": removed, "path": rel_path})
                return
            body, _ = parse_post_data(self)
            entries = []
            if isinstance(body, dict) and isinstance(body.get("entries"), list):
                entries = [e for e in body["entries"] if isinstance(e, dict) and e.get("path")]
            elif isinstance(body, dict) and body.get("path"):
                entries = [body]
            if not entries:
                self.send_json_error(400, "No watch-state entries supplied")
                return
            now = int(time.time() * 1000)
            applied = 0
            for entry in entries:
                path_key = entry.get("path")
                position_ms = _entry_millis(entry, "position", "positionSec")
                duration_ms = _entry_millis(entry, "duration", "durationSec")
                if position_ms is None or duration_ms is None:
                    continue
                source = "phone" if entry.get("source") == "phone" else "web"
                state = self.server.watch_state.get(path_key) or {}
                # Furthest position wins, exactly like WatchStateStore.
                state["position"] = max(int(state.get("position") or 0), position_ms)
                if duration_ms > 0:
                    state["duration"] = duration_ms
                if duration_ms > 0:
                    near_end = position_ms >= duration_ms * 0.95 or position_ms >= duration_ms - 90000
                    state["watched"] = bool(state.get("watched") or entry.get("watched") or near_end)
                state["path"] = path_key
                state["lastPlayed"] = max(int(state.get("lastPlayed") or 0), int(entry.get("lastPlayed") or now))
                state["updatedAt"] = now
                state["source"] = source
                state[f"{source}Position"] = position_ms
                state[f"{source}At"] = now
                self.server.watch_state[path_key] = state
                applied += 1
            self.send_json({"success": True, "applied": applied})
            return

        if path == "/api/watch-state/resolve":
            body, _ = parse_post_data(self)
            path_key = body.get("path") if isinstance(body, dict) else None
            source = body.get("source") if isinstance(body, dict) else None
            if not path_key:
                self.send_json_error(400, "Missing path")
                return
            if source not in ("phone", "web"):
                self.send_json_error(400, "source must be phone or web")
                return
            state = self.server.watch_state.get(path_key)
            if not state:
                self.send_json_error(404, "No watch state for this file")
                return
            chosen = int(state.get(f"{source}Position") or 0)
            now = int(time.time() * 1000)
            state["position"] = max(0, chosen)
            state["phonePosition"] = max(0, chosen)
            state["webPosition"] = max(0, chosen)
            state["phoneAt"] = now
            state["webAt"] = now
            state["resolvedAt"] = now
            state["source"] = source
            state["updatedAt"] = now
            state["lastPlayed"] = now
            self.send_json({"success": True, "source": source, "entry": state})
            return

        if path == "/api/player-settings":
            body, _ = parse_post_data(self)
            if not isinstance(body, dict):
                body = {}
            if isinstance(body.get("settings"), dict):
                body = body["settings"]
            self.server.player_settings.update(body)
            self.send_json({
                "success": True,
                "applied": len(body),
                "settings": dict(self.server.player_settings),
            })
            return

        if path in ("/api/block_ip", "/api/unblock_ip"):
            self.send_json({"success": True, "ip": query.get("ip", [""])[0]})
            return

        if path == "/api/kick_ip":
            ip = query.get("ip", [""])[0].strip()
            if not ip:
                self.send_json_error(400, "Missing ip parameter")
                return
            try:
                cooldown = max(5, min(300, int(query.get("seconds", ["20"])[0])))
            except ValueError:
                cooldown = 20
            self.server.kicked_until[ip] = time.time() + cooldown
            self.send_json({"success": True, "kickedIp": ip, "cooldownSeconds": cooldown})
            return

        self.send_json_error(404, "Endpoint not found")

    def serve_static(self, rel_path):
        if rel_path == "/" or not rel_path:
            rel_path = "/index.html"

        cleaned = rel_path.lstrip("/\\")
        file_path = os.path.normpath(os.path.join(WEB_DIR, cleaned))

        # Avoid path traversal
        if not file_path.startswith(WEB_DIR) or not os.path.exists(file_path) or os.path.isdir(file_path):
            file_path = os.path.join(WEB_DIR, "index.html")

        mime_type, _ = mimetypes.guess_type(file_path)
        if not mime_type:
            mime_type = "application/octet-stream"

        try:
            with open(file_path, "rb") as f:
                content = f.read()
            self.send_response(200)
            self.send_header("Content-Type", mime_type)
            self.send_header("Content-Length", str(len(content)))
            self.send_header("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0")
            self.send_header("Pragma", "no-cache")
            self.send_header("Expires", "0")
            self.send_cors_headers()
            self.end_headers()
            self.wfile.write(content)
        except Exception as e:
            self.send_error(500, f"Error reading static file: {e}")

    def get_real_path(self, rel_path):
        if not rel_path:
            return self.server.shared_dir
        cleaned = rel_path.replace("\\", "/").strip("/.")
        full_path = os.path.normpath(os.path.join(self.server.shared_dir, cleaned))
        if not full_path.startswith(self.server.shared_dir):
            return None
        return full_path

    def handle_api_get(self, path, query):
        if path == "/api/info":
            data = {
                "server": "PouchStream (Dev Server)",
                "folderName": os.path.basename(self.server.shared_dir) or "Shared Folder",
                "isReady": True,
                "port": self.server.server_port
            }
            try:
                import shutil
                total, used, free = shutil.disk_usage(self.server.shared_dir)
                data["storage"] = {
                    "totalBytes": total,
                    "freeBytes": free,
                    "usedBytes": used,
                    "path": self.server.shared_dir
                }
            except Exception:
                pass
            self.send_json(data)

        elif path == "/api/files":
            rel_path = query.get("path", [""])[0]
            real_path = self.get_real_path(rel_path)
            if not real_path or not os.path.exists(real_path) or not os.path.isdir(real_path):
                self.send_json_error(404, "Directory not found")
                return

            items = []
            folder_count = 0
            file_count = 0
            total_size = 0
            sig = 0

            try:
                entries = sorted(os.scandir(real_path), key=lambda e: (not e.is_dir(), e.name.lower()))
                for entry in entries:
                    if entry.name.startswith("."):
                        continue
                    is_dir = entry.is_dir()
                    stat = entry.stat()
                    size = 0 if is_dir else stat.st_size
                    if is_dir:
                        folder_count += 1
                        mime = "directory"
                    else:
                        file_count += 1
                        total_size += size
                        mime, _ = mimetypes.guess_type(entry.name)
                        if not mime:
                            mime = "application/octet-stream"

                    sig = (sig ^ int(stat.st_mtime * 1000)) + size
                    rel_item_path = os.path.relpath(entry.path, self.server.shared_dir).replace("\\", "/")

                    items.append({
                        "name": entry.name,
                        "path": rel_item_path,
                        "isDirectory": is_dir,
                        "size": size,
                        "lastModified": int(stat.st_mtime * 1000),
                        "mimeType": mime,
                        "extension": os.path.splitext(entry.name)[1].lstrip(".").lower()
                    })

                data = {
                    "currentPath": rel_path.replace("\\", "/").strip("/"),
                    "currentName": os.path.basename(real_path) or os.path.basename(self.server.shared_dir),
                    "parentPath": os.path.dirname(rel_path.strip("/")),
                    "folderCount": folder_count,
                    "fileCount": file_count,
                    "totalSize": total_size,
                    "signature": sig,
                    "items": items
                }
                self.send_json(data)
            except Exception as e:
                self.send_json_error(500, str(e))

        elif path == "/api/poll":
            rel_path = query.get("path", [""])[0]
            real_path = self.get_real_path(rel_path)
            sig = 0
            if real_path and os.path.exists(real_path) and os.path.isdir(real_path):
                try:
                    for entry in os.scandir(real_path):
                        stat = entry.stat()
                        sig = (sig ^ int(stat.st_mtime * 1000)) + (0 if entry.is_dir() else stat.st_size)
                except Exception:
                    pass
            self.send_json({"signature": sig})

        elif path == "/api/read":
            rel_path = query.get("path", [""])[0]
            real_path = self.get_real_path(rel_path)
            if not real_path or not os.path.exists(real_path) or os.path.isdir(real_path):
                self.send_json_error(404, "File not found")
                return
            try:
                with open(real_path, "r", encoding="utf-8", errors="replace") as f:
                    content = f.read()
                self.send_json({"path": rel_path, "content": content})
            except Exception as e:
                self.send_json_error(500, str(e))

        elif path == "/api/stream":
            self.handle_stream(query)

        elif path == "/api/thumbnail":
            self.handle_thumbnail(query)

        elif path == "/api/stats":
            clients = [{
                "ip": self.client_address[0],
                "hostname": self.client_address[0],
                "device": "Dev Browser",
                "userAgent": self.headers.get("User-Agent", ""),
                "isActive": True,
                "isBlocked": False,
                "lastSeenAgoSeconds": 0,
                "currentFile": "",
                "transferRateFormatted": "0 B/s",
                "totalServedFormatted": "0 B",
                "totalRequests": 0,
            }]
            self.send_json({
                "activeClients": len(clients),
                "totalClientsSeen": len(clients),
                "currentTransferRateFormatted": "0 B/s",
                "totalBytesServedFormatted": "0 B",
                "totalBytesServed": 0,
                "totalRequests": 0,
                "uptimeSeconds": int(time.time() - self.server.started_at),
                "clients": clients,
            })

        elif path == "/api/watch-state":
            conflicts = {}
            for key, entry in self.server.watch_state.items():
                conflict = _conflict_of(entry)
                if conflict:
                    conflicts[key] = conflict
            self.send_json({
                "success": True,
                "entries": dict(self.server.watch_state),
                "conflicts": conflicts,
            })

        elif path == "/api/player-settings":
            self.send_json({"success": True, "settings": dict(self.server.player_settings)})

        elif path in ("/api/block_ip", "/api/unblock_ip"):
            self.send_json({"success": True, "ip": query.get("ip", [""])[0]})

        elif path == "/api/kick_ip":
            ip = query.get("ip", [""])[0].strip()
            try:
                cooldown = max(5, min(300, int(query.get("seconds", ["20"])[0])))
            except ValueError:
                cooldown = 20
            if ip:
                self.server.kicked_until[ip] = time.time() + cooldown
            self.send_json({"success": True, "kickedIp": ip, "cooldownSeconds": cooldown})

        elif path == "/api/zip":
            self.handle_zip(query)

        else:
            self.send_json_error(404, "Endpoint not found")

    def handle_thumbnail(self, query):
        rel_path = query.get("path", [""])[0]
        real_path = self.get_real_path(rel_path)
        if not real_path or not os.path.isfile(real_path):
            self.send_json_error(404, "File not found")
            return
        extension = os.path.splitext(real_path)[1].lstrip(".").lower()
        if extension not in VIDEO_EXTS:
            self.send_json_error(400, "Not a video file")
            return

        width = query.get("w", [str(THUMB_WIDTH)])[0]
        thumb_path = self.server.thumbnails.get(real_path, width)
        if not thumb_path:
            self.send_json_error(404, "Thumbnail unavailable")
            return

        try:
            with open(thumb_path, "rb") as f:
                content = f.read()
        except Exception as e:
            self.send_json_error(500, f"Cannot read thumbnail: {e}")
            return

        self.send_response(200)
        self.send_header("Content-Type", "image/jpeg")
        self.send_header("Content-Length", str(len(content)))
        self.send_header("Cache-Control", "public, max-age=86400")
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(content)

    def handle_zip(self, query):
        import zipfile
        import tempfile

        paths_param = query.get("paths", [""])[0]
        rel_path = query.get("path", [""])[0]

        with tempfile.NamedTemporaryFile(delete=False, suffix=".zip") as tmp:
            tmp_path = tmp.name

        try:
            with zipfile.ZipFile(tmp_path, 'w', zipfile.ZIP_DEFLATED) as zf:
                if paths_param:
                    items = [p.strip() for p in paths_param.split(",") if p.strip()]
                    zip_filename = "selected_files.zip"
                    for item in items:
                        real_item = self.get_real_path(item)
                        if not real_item or not os.path.exists(real_item):
                            continue
                        if os.path.isdir(real_item):
                            base_folder = os.path.basename(real_item)
                            for root, dirs, files in os.walk(real_item):
                                for d in dirs:
                                    dir_full = os.path.join(root, d)
                                    arcname = (os.path.join(base_folder, os.path.relpath(dir_full, real_item)).replace("\\", "/") + "/").strip("/") + "/"
                                    zinfo = zipfile.ZipInfo(arcname)
                                    zf.writestr(zinfo, "")
                                for file in files:
                                    full_file = os.path.join(root, file)
                                    arcname = os.path.join(base_folder, os.path.relpath(full_file, real_item)).replace("\\", "/")
                                    zf.write(full_file, arcname)
                        else:
                            zf.write(real_item, os.path.basename(real_item))
                else:
                    real_target = self.get_real_path(rel_path)
                    if not real_target or not os.path.exists(real_target):
                        self.send_json_error(404, "File or directory not found")
                        return
                    if os.path.isfile(real_target):
                        zip_filename = f"{os.path.basename(real_target)}.zip"
                        zf.write(real_target, os.path.basename(real_target))
                    else:
                        folder_name = os.path.basename(real_target) or "archive"
                        zip_filename = f"{folder_name}.zip"
                        for root, dirs, files in os.walk(real_target):
                            for d in dirs:
                                dir_full = os.path.join(root, d)
                                arcname = os.path.relpath(dir_full, real_target).replace("\\", "/").strip("/") + "/"
                                zinfo = zipfile.ZipInfo(arcname)
                                zf.writestr(zinfo, "")
                            for file in files:
                                full_file = os.path.join(root, file)
                                arcname = os.path.relpath(full_file, real_target).replace("\\", "/")
                                zf.write(full_file, arcname)

            file_size = os.path.getsize(tmp_path)
            safe_zip_filename = os.path.basename(zip_filename).replace('"', '_')
            self.send_response(200)
            self.send_header("Content-Type", "application/zip")
            self.send_header("Content-Length", str(file_size))
            self.send_header("Content-Disposition", f'attachment; filename="{safe_zip_filename}"')
            self.send_cors_headers()
            self.end_headers()

            with open(tmp_path, "rb") as f:
                while True:
                    chunk = f.read(65536)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
        finally:
            if os.path.exists(tmp_path):
                try:
                    os.remove(tmp_path)
                except Exception:
                    pass

    def handle_stream(self, query):
        rel_path = query.get("path", [""])[0]
        is_download = query.get("download", ["false"])[0].lower() == "true"
        real_path = self.get_real_path(rel_path)

        if not real_path or not os.path.exists(real_path) or os.path.isdir(real_path):
            self.send_json_error(404, "File not found")
            return

        file_size = os.path.getsize(real_path)
        mime_type, _ = mimetypes.guess_type(real_path)
        if not mime_type:
            mime_type = "application/octet-stream"

        range_header = self.headers.get("Range")

        # HTTP 206 Partial Content support for video seeking
        if range_header and range_header.startswith("bytes="):
            range_val = range_header[6:].strip()
            start = 0
            end = file_size - 1

            if "-" in range_val:
                p1, p2 = range_val.split("-", 1)
                p1 = p1.strip()
                p2 = p2.strip()
                if not p1:
                    # Suffix range: bytes=-500 (last 500 bytes per RFC 7233)
                    if p2:
                        try:
                            suffix_len = int(p2)
                            start = max(0, file_size - suffix_len)
                            end = file_size - 1
                        except ValueError:
                            pass
                else:
                    try:
                        start = int(p1)
                    except ValueError:
                        pass
                    if p2:
                        try:
                            end = int(p2)
                        except ValueError:
                            pass

            if start > end or start >= file_size:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{file_size}")
                self.end_headers()
                return

            end = min(end, file_size - 1)
            content_length = end - start + 1

            self.send_response(206)
            self.send_header("Content-Type", mime_type)
            self.send_header("Content-Range", f"bytes {start}-{end}/{file_size}")
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(content_length))
            self.send_cors_headers()
            if is_download:
                self.send_header("Content-Disposition", f'attachment; filename="{os.path.basename(real_path)}"')
            self.end_headers()

            with open(real_path, "rb") as f:
                f.seek(start)
                remaining = content_length
                while remaining > 0:
                    chunk_size = min(remaining, 65536)
                    chunk = f.read(chunk_size)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    remaining -= len(chunk)
            return

        # Regular 200 OK download / full stream
        self.send_response(200)
        self.send_header("Content-Type", mime_type)
        self.send_header("Content-Length", str(file_size))
        self.send_header("Accept-Ranges", "bytes")
        self.send_cors_headers()
        if is_download:
            self.send_header("Content-Disposition", f'attachment; filename="{os.path.basename(real_path)}"')
        self.end_headers()

        with open(real_path, "rb") as f:
            while True:
                chunk = f.read(65536)
                if not chunk:
                    break
                self.wfile.write(chunk)

    def handle_api_post(self, path):
        if path in ("/api/watch-state", "/api/watch-state/resolve", "/api/player-settings", "/api/block_ip", "/api/unblock_ip",
                    "/api/kick_ip"):
            parsed = urlparse(self.path)
            self.handle_api_write(path, parse_qs(parsed.query), "POST")
            return

        fields, files = parse_post_data(self)

        if path == "/api/save":
            rel_path = fields.get("path")
            content = fields.get("content")

            if not rel_path or content is None:
                self.send_json_error(400, "Missing path or content")
                return

            real_path = self.get_real_path(rel_path)
            if not real_path:
                self.send_json_error(400, "Invalid path")
                return

            os.makedirs(os.path.dirname(real_path), exist_ok=True)
            with open(real_path, "w", encoding="utf-8") as f:
                f.write(content)

            self.send_json({"success": True, "message": "File saved successfully"})

        elif path == "/api/create_folder":
            rel_path = fields.get("path", "")
            name = fields.get("name", "").strip()
            if not name:
                self.send_json_error(400, "Folder name is required")
                return
            target_dir = os.path.join(self.get_real_path(rel_path) or self.server.shared_dir, name)
            os.makedirs(target_dir, exist_ok=True)
            self.send_json({"success": True})

        elif path == "/api/create_file":
            rel_path = fields.get("path", "")
            name = fields.get("name", "").strip()
            if not name:
                self.send_json_error(400, "File name is required")
                return
            target_file = os.path.join(self.get_real_path(rel_path) or self.server.shared_dir, name)
            with open(target_file, "w", encoding="utf-8") as f:
                f.write("")
            self.send_json({"success": True})

        elif path == "/api/delete":
            rel_path = fields.get("path", "")
            real_path = self.get_real_path(rel_path)
            if real_path and os.path.exists(real_path):
                if os.path.isdir(real_path):
                    import shutil
                    shutil.rmtree(real_path)
                else:
                    os.remove(real_path)
                self.send_json({"success": True})
            else:
                self.send_json_error(404, "Item not found")

        elif path == "/api/rename":
            rel_path = fields.get("path", "")
            new_name = fields.get("newName", "").strip()
            real_path = self.get_real_path(rel_path)
            if real_path and os.path.exists(real_path) and new_name:
                parent_dir = os.path.dirname(real_path)
                new_path = os.path.join(parent_dir, new_name)
                os.rename(real_path, new_path)
                self.send_json({"success": True})
            else:
                self.send_json_error(400, "Cannot rename item")

        elif path == "/api/upload":
            rel_path = fields.get("path", "")
            base_target_dir = self.get_real_path(rel_path) or self.server.shared_dir
            os.makedirs(base_target_dir, exist_ok=True)

            uploaded_count = 0
            for item in files:
                raw_filename = item.get("filename")
                data = item.get("data")
                if raw_filename and data is not None:
                    clean_filename = raw_filename.replace("\\", "/").strip("/")
                    parts = [p for p in clean_filename.split("/") if p and p != ".."]
                    if parts:
                        subdirs = parts[:-1]
                        leaf_name = parts[-1]
                        file_dir = os.path.join(base_target_dir, *subdirs) if subdirs else base_target_dir
                        os.makedirs(file_dir, exist_ok=True)
                        out_path = os.path.join(file_dir, leaf_name)
                        with open(out_path, "wb") as f:
                            f.write(data)
                        uploaded_count += 1
            self.send_json({"success": True, "uploaded": uploaded_count})
        else:
            self.send_json_error(404, "Not Found")

    def send_json(self, data):
        content = json.dumps(data).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(content)))
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(content)

    def send_json_error(self, code, message, retry_after=None):
        content = json.dumps({"error": message, "code": code}).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(content)))
        if retry_after is not None:
            self.send_header("Retry-After", str(retry_after))
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(content)

    def log_message(self, format, *args):
        sys.stdout.write(f"[DevServer] {self.address_string()} - {format % args}\n")
        sys.stdout.flush()

def main():
    parser = argparse.ArgumentParser(description="PouchStream Windows Development Server")
    parser.add_argument("--port", type=int, default=8080, help="Port to listen on (default: 8080)")
    parser.add_argument("--folder", type=str, default=DEFAULT_SHARED_DIR, help="Shared directory path")
    parser.add_argument("--ffmpeg", type=str, default=None,
                        help="Path to ffmpeg.exe (defaults to POUCHSTREAM_FFMPEG, PATH, or ~50 common install locations)")
    args = parser.parse_args()

    shared_dir = os.path.abspath(args.folder)
    ffmpeg_path = find_ffmpeg(args.ffmpeg)
    create_sample_files(shared_dir, ffmpeg_path)

    thumbnails = ThumbnailCache(ffmpeg_path)

    server = HTTPServer(("0.0.0.0", args.port), PouchRequestHandler)
    server.shared_dir = shared_dir
    server.server_port = args.port
    server.thumbnails = thumbnails
    server.started_at = time.time()
    server.watch_state = {}
    server.player_settings = {"appearance": "system"}
    server.kicked_until = {}

    print("=" * 60)
    print("  [PouchStream] Windows Development Server Running!")
    print(f"  * Web UI Directory: {WEB_DIR}")
    print(f"  * Shared Folder:    {shared_dir}")
    print(f"  * Local Portal URL: http://localhost:{args.port}")
    print(f"  * Network URL:      http://127.0.0.1:{args.port}")
    if ffmpeg_path:
        print(f"  * Thumbnails:       enabled via {ffmpeg_path}")
    else:
        print("  * Thumbnails:       disabled (ffmpeg not found; pass --ffmpeg <path>)")
    print("=" * 60)
    print("Editing index.html / app.js immediately updates upon page reload.")
    print("Press Ctrl+C to stop.\n")

    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopping Dev Server...")
        server.server_close()

if __name__ == "__main__":
    main()
