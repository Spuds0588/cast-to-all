#!/usr/bin/env python3
"""Cast to All synthetic test server.

Serves a set of realistic test pages and small generated media files:

  * progressive MP4 with HTTP Range support
  * multi-variant HLS (relative URIs)
  * AES-128 encrypted HLS (EXT-X-KEY with an HTTP key URI)
  * fMP4 HLS (EXT-X-MAP init.mp4)
  * MPEG-DASH manifest
  * session-cookie protected pages and streams (login form, demo / demo123)
  * Referer-protected ("hotlink") HLS
  * query-token protected HLS (token must propagate through playlists)
  * HLS served without CORS headers (needs the Cast to All proxy)

Usage:
    python3 testpages/server.py            # http://127.0.0.1:8099
    python3 testpages/server.py --regen    # force media regeneration
    python3 testpages/server.py --port 9000

Need ffmpeg (with libx264 + aac) on first run to generate media into
testpages/media/ (gitignored). For a phone connected over USB:

    adb reverse tcp:8099 tcp:8099

then open or share http://127.0.0.1:8099/ on the phone. The phone's proxy
fetches the test server through the adb reverse tunnel, so Chromecast / TV
receivers never need direct access to this server.
"""

from __future__ import annotations

import argparse
import html
import mimetypes
import re
import secrets
import shutil
import subprocess
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SITE = ROOT / "site"
MEDIA = ROOT / "media"

DEMO_USER = "demo"
DEMO_PASS = "demo123"
TOKEN = "SECRET123"
SESSION_COOKIE = "cta_session"
SESSIONS: set[str] = set()
SESSIONS_LOCK = threading.Lock()

MEDIA_TYPES = {
    ".m3u8": "application/vnd.apple.mpegurl",
    ".mpd": "application/dash+xml",
    ".ts": "video/mp2t",
    ".m4s": "video/iso.segment",
    ".mp4": "video/mp4",
    ".m4a": "audio/mp4",
    ".mp3": "audio/mpeg",
    ".key": "application/octet-stream",
    ".html": "text/html; charset=utf-8",
    ".css": "text/css; charset=utf-8",
}


# --------------------------------------------------------------------------- media generation

def run(cmd: list[str]) -> None:
    print("  $", " ".join(cmd[:6]), "..." if len(cmd) > 6 else "", flush=True)
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)


def generate_media(force: bool = False) -> None:
    sample = MEDIA / "sample.mp4"
    audio_mp3 = MEDIA / "audio.mp3"
    audio_hls = MEDIA / "hls/audio/index.m3u8"
    if sample.exists() and audio_mp3.exists() and audio_hls.exists() and not force:
        return
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        sys.exit("ffmpeg is required to generate test media (first run only).")
    print("Generating test media into", MEDIA, flush=True)
    for sub in ("hls/low", "hls/high", "hls/audio", "hls/enc", "hls/fmp4", "dash"):
        (MEDIA / sub).mkdir(parents=True, exist_ok=True)

    # Progressive MP4 (30 s) + audio-only files (90 s so short casts stay on screen long enough
    # to watch/review, including with a camera pointed at the TV).
    run([ffmpeg, "-y", "-loglevel", "error",
         "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24",
         "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
         "-t", "30", "-c:v", "libx264", "-preset", "veryfast", "-crf", "30",
         "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k",
         "-movflags", "+faststart", str(sample)])
    run([ffmpeg, "-y", "-loglevel", "error",
         "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=44100",
         "-t", "90", "-c:a", "aac", "-b:a", "64k", str(MEDIA / "audio.m4a")])
    run([ffmpeg, "-y", "-loglevel", "error",
         "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=44100",
         "-t", "90", "-c:a", "libmp3lame", "-b:a", "96k", str(audio_mp3)])
    # Audio-only HLS: one variant playlist with MPEG-TS segments that carry only AAC audio.
    run([ffmpeg, "-y", "-loglevel", "error", "-i", str(MEDIA / "audio.m4a"),
         "-c:a", "copy", "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod",
         "-hls_segment_filename", str(MEDIA / "hls/audio/seg%03d.ts"),
         str(audio_hls)])

    # Clear HLS: a 320x180 rendition and a 640x360 rendition, plus a hand-written master.
    run([ffmpeg, "-y", "-loglevel", "error", "-i", str(sample),
         "-c:v", "libx264", "-preset", "veryfast", "-crf", "30", "-vf", "scale=320:180",
         "-c:a", "aac", "-b:a", "48k", "-f", "hls", "-hls_time", "2",
         "-hls_playlist_type", "vod",
         "-hls_segment_filename", str(MEDIA / "hls/low/seg%03d.ts"),
         str(MEDIA / "hls/low/index.m3u8")])
    run([ffmpeg, "-y", "-loglevel", "error", "-i", str(sample),
         "-c", "copy", "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod",
         "-hls_segment_filename", str(MEDIA / "hls/high/seg%03d.ts"),
         str(MEDIA / "hls/high/index.m3u8")])
    (MEDIA / "hls/master.m3u8").write_text(
        "#EXTM3U\n"
        "#EXT-X-VERSION:3\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360,NAME=\"high\"\n"
        "high/index.m3u8\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=300000,RESOLUTION=320x180,NAME=\"low\"\n"
        "low/index.m3u8\n",
        encoding="utf-8",
    )

    # AES-128 encrypted HLS. The key URI is an absolute path on this server.
    key = bytes.fromhex("63617374746f616c6c64656d6f6b6579")  # 16 bytes: casttoalldemokey
    (MEDIA / "hls/enc/enc.key").write_bytes(key)
    keyinfo = MEDIA / "hls/enc/keyinfo.txt"
    keyinfo.write_text(
        "/hls/enc/enc.key\n"
        f"{MEDIA / 'hls/enc/enc.key'}\n"
        "00000000000000000000000000000001\n",
        encoding="utf-8",
    )
    run([ffmpeg, "-y", "-loglevel", "error", "-i", str(sample),
         "-c", "copy", "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod",
         "-hls_key_info_file", str(keyinfo),
         "-hls_segment_filename", str(MEDIA / "hls/enc/seg%03d.ts"),
         str(MEDIA / "hls/enc/index.m3u8")])
    keyinfo.unlink(missing_ok=True)

    # fMP4 HLS (EXT-X-MAP init.mp4 + .m4s segments).
    run([ffmpeg, "-y", "-loglevel", "error", "-i", str(sample),
         "-c", "copy", "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod",
         "-hls_segment_type", "fmp4", "-hls_fmp4_init_filename", "init.mp4",
         "-hls_segment_filename", str(MEDIA / "hls/fmp4/seg%03d.m4s"),
         str(MEDIA / "hls/fmp4/index.m3u8")])

    # MPEG-DASH (static manifest with an init segment and numbered chunks).
    try:
        run([ffmpeg, "-y", "-loglevel", "error", "-i", str(sample),
             "-c", "copy", "-f", "dash", "-seg_duration", "2",
             "-init_seg_name", "init-$RepresentationID$.m4s",
             "-media_seg_name", "chunk-$RepresentationID$-$Number%05d$.m4s",
             str(MEDIA / "dash/manifest.mpd")])
    except subprocess.CalledProcessError as exc:
        print("  warning: DASH generation failed:", exc.stderr.decode("utf-8", "replace")[:200])
    print("Test media ready.", flush=True)


# --------------------------------------------------------------------------- helpers

def parse_cookies(header: str | None) -> dict[str, str]:
    out: dict[str, str] = {}
    for part in (header or "").split(";"):
        if "=" in part:
            name, value = part.split("=", 1)
            out[name.strip()] = value.strip()
    return out


def is_logged_in(headers) -> bool:
    token = parse_cookies(headers.get("Cookie")).get(SESSION_COOKIE)
    if not token:
        return False
    with SESSIONS_LOCK:
        return token in SESSIONS


def with_token_queries(playlist: str, token: str) -> str:
    """Append ?token=... to every non-comment URI line of a playlist."""
    lines = playlist.splitlines()
    out = []
    for line in lines:
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            out.append(line)
            continue
        if "token=" in stripped:
            out.append(line)
        else:
            sep = "&" if "?" in stripped else "?"
            out.append(f"{stripped}{sep}token={token}")
    return "\n".join(out) + ("\n" if playlist.endswith("\n") else "")


# --------------------------------------------------------------------------- HTTP handler

class Handler(BaseHTTPRequestHandler):
    server_version = "CastToAllTestPages/1.0"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # noqa: A003 - stdlib signature
        sys.stderr.write("%s %s\n" % (time.strftime("%H:%M:%S"), fmt % args))

    # ---------------------------------------------------------------- low level

    def send_bytes(self, status: int, body: bytes, content_type: str, *, cors: bool = True,
                   extra: dict[str, str] | None = None, head_only: bool = False) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        if cors:
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Expose-Headers",
                             "Content-Length, Content-Range, Content-Type, Accept-Ranges")
        for name, value in (extra or {}).items():
            self.send_header(name, value)
        self.end_headers()
        if not head_only:
            self.wfile.write(body)

    def send_text(self, status: int, text: str, *, cors: bool = False, content_type: str = "text/plain; charset=utf-8",
                  extra: dict[str, str] | None = None, head_only: bool = False) -> None:
        self.send_bytes(status, text.encode("utf-8"), content_type, cors=cors, extra=extra, head_only=head_only)

    def redirect(self, location: str, extra: dict[str, str] | None = None) -> None:
        body = f"Redirecting to {location}".encode()
        self.send_response(302)
        self.send_header("Location", location)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        for name, value in (extra or {}).items():
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(body)

    def serve_file(self, file: Path, *, cors: bool = True, transform=None, head_only: bool = False) -> None:
        if not file.is_file():
            self.send_text(404, "Not found\n", cors=cors, head_only=head_only)
            return
        ctype = MEDIA_TYPES.get(file.suffix.lower()) or mimetypes.guess_type(file.name)[0] or "application/octet-stream"
        if transform is not None:
            data = transform(file.read_text(encoding="utf-8")).encode("utf-8")
            self.send_bytes(200, data, ctype, cors=cors, head_only=head_only)
            return
        size = file.stat().st_size
        start, end = 0, size - 1
        partial = False
        range_header = self.headers.get("Range")
        if range_header and size > 0:
            m = re.match(r"bytes=(\d*)-(\d*)$", range_header.strip())
            if not m or (not m.group(1) and not m.group(2)):
                self.send_text(416, "Bad range\n", cors=cors,
                               extra={"Content-Range": f"bytes */{size}"}, head_only=head_only)
                return
            if m.group(1):
                start = int(m.group(1))
                end = int(m.group(2)) if m.group(2) else size - 1
            else:
                suffix = int(m.group(2))
                start = max(0, size - suffix)
                end = size - 1
            if start > end or start >= size:
                self.send_text(416, "Bad range\n", cors=cors,
                               extra={"Content-Range": f"bytes */{size}"}, head_only=head_only)
                return
            end = min(end, size - 1)
            partial = True
        length = end - start + 1 if size else 0
        self.send_response(206 if partial else 200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(length))
        self.send_header("Accept-Ranges", "bytes")
        if partial:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        if cors:
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Expose-Headers",
                             "Content-Length, Content-Range, Content-Type, Accept-Ranges")
        self.end_headers()
        if head_only:
            return
        with file.open("rb") as fh:
            fh.seek(start)
            remaining = length
            while remaining > 0:
                chunk = fh.read(min(64 * 1024, remaining))
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except (BrokenPipeError, ConnectionResetError):
                    return
                remaining -= len(chunk)

    # ---------------------------------------------------------------- routing

    def do_OPTIONS(self):  # noqa: N802 - stdlib name
        path = urllib.parse.urlsplit(self.path).path
        if path.startswith("/nocors/"):
            self.send_text(403, "CORS not allowed for this route\n")
            return
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Range, Origin, Accept, Content-Type")
        self.send_header("Access-Control-Max-Age", "600")
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_HEAD(self):  # noqa: N802
        self.handle_request(head_only=True)

    def do_GET(self):  # noqa: N802
        self.handle_request(head_only=False)

    def do_POST(self):  # noqa: N802
        path = urllib.parse.urlsplit(self.path).path
        if path != "/login":
            self.send_text(404, "Not found\n")
            return
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(min(length, 8192)).decode("utf-8", "replace")
        form = urllib.parse.parse_qs(raw)
        user = (form.get("user") or [""])[0]
        password = (form.get("password") or [""])[0]
        next_url = (form.get("next") or ["/pages/vip.html"])[0]
        if not next_url.startswith("/") or next_url.startswith("//"):
            next_url = "/pages/vip.html"
        if user == DEMO_USER and password == DEMO_PASS:
            token = secrets.token_urlsafe(16)
            with SESSIONS_LOCK:
                SESSIONS.add(token)
            self.redirect(next_url, extra={
                "Set-Cookie": f"{SESSION_COOKIE}={token}; Path=/; HttpOnly; SameSite=Lax",
            })
        else:
            page = ("<!doctype html><html><head><meta charset='utf-8'>"
                    "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    "<link rel='stylesheet' href='/style.css'><title>Login failed</title></head><body>"
                    "<h1>Login failed</h1><p>Wrong username or password. Use <b>demo</b> / <b>demo123</b>.</p>"
                    f"<p><a href='/login?next={html.escape(urllib.parse.quote(next_url))}'>Try again</a></p>"
                    "</body></html>")
            self.send_text(401, page, content_type="text/html; charset=utf-8")

    def handle_request(self, head_only: bool) -> None:
        split = urllib.parse.urlsplit(self.path)
        path = urllib.parse.unquote(split.path)
        query = urllib.parse.parse_qs(split.query)
        method = "HEAD" if head_only else "GET"

        # ---- pages and site assets
        if path == "/" or path == "/index.html":
            self.serve_file(SITE / "index.html", cors=False, head_only=head_only)
            return
        if path == "/style.css":
            self.serve_file(SITE / "style.css", cors=False, head_only=head_only)
            return
        if path in ("/favicon.png", "/favicon.ico"):
            self.serve_file(SITE / path.lstrip("/"), cors=False, head_only=head_only)
            return
        if path == "/login":
            next_url = (query.get("next") or ["/pages/vip.html"])[0]
            if not next_url.startswith("/") or next_url.startswith("//"):
                next_url = "/pages/vip.html"
            login = (SITE / "pages/login.html").read_text(encoding="utf-8")
            body = login.replace("{{next}}", html.escape(next_url, quote=True)).encode("utf-8")
            self.send_bytes(200, body, "text/html; charset=utf-8", cors=False, head_only=head_only)
            return
        if path == "/logout":
            token = parse_cookies(self.headers.get("Cookie")).get(SESSION_COOKIE)
            with SESSIONS_LOCK:
                SESSIONS.discard(token or "")
            self.redirect("/", extra={
                "Set-Cookie": f"{SESSION_COOKIE}=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax",
            })
            return
        if path == "/pages/vip.html":
            if not is_logged_in(self.headers):
                self.redirect("/login?next=/pages/vip.html")
                return
            self.serve_file(SITE / "pages/vip.html", cors=False, head_only=head_only)
            return
        if path.startswith("/pages/") and path.endswith(".html"):
            name = path[len("/pages/"):]
            if "/" in name or name.startswith("."):
                self.send_text(404, "Not found\n", head_only=head_only)
                return
            self.serve_file(SITE / "pages" / name, cors=False, head_only=head_only)
            return

        # ---- session protected media
        if path.startswith("/vip/") or path.startswith("/hls/vip/"):
            if not is_logged_in(self.headers):
                self.send_text(403, "Login required (missing or expired session cookie)\n", head_only=head_only)
                return
            if path.startswith("/vip/"):
                self.serve_file(MEDIA / path[len("/vip/"):], cors=True, head_only=head_only)
            else:
                self.serve_file(MEDIA / "hls" / path[len("/hls/vip/"):], cors=True, head_only=head_only)
            return

        # ---- Referer protected HLS
        if path.startswith("/hls/hotlink/"):
            referer = self.headers.get("Referer") or ""
            if "/pages/hotlink.html" not in referer:
                self.send_text(403, "Hotlink protection: Referer from /pages/hotlink.html required\n", head_only=head_only)
                return
            self.serve_file(MEDIA / "hls" / path[len("/hls/hotlink/"):], cors=True, head_only=head_only)
            return

        # ---- query token protected HLS
        if path.startswith("/hls/token/"):
            if (query.get("token") or [""])[0] != TOKEN:
                self.send_text(403, "Missing or wrong token query parameter\n", head_only=head_only)
                return
            rel = path[len("/hls/token/"):]
            target = MEDIA / "hls" / rel
            if rel.endswith(".m3u8"):
                self.serve_file(target, cors=True, transform=lambda text: with_token_queries(text, TOKEN),
                                head_only=head_only)
            else:
                self.serve_file(target, cors=True, head_only=head_only)
            return

        # ---- HLS without CORS headers
        if path.startswith("/nocors/hls/"):
            self.serve_file(MEDIA / "hls" / path[len("/nocors/hls/"):], cors=False, head_only=head_only)
            return

        # ---- plain HLS and media
        if path.startswith("/hls/"):
            self.serve_file(MEDIA / "hls" / path[len("/hls/"):], cors=True, head_only=head_only)
            return
        if path.startswith("/media/"):
            self.serve_file(MEDIA / path[len("/media/"):], cors=True, head_only=head_only)
            return
        if path.startswith("/dash/"):
            self.serve_file(MEDIA / "dash" / path[len("/dash/"):], cors=True, head_only=head_only)
            return

        self.send_text(404, f"Not found: {method} {path}\n", head_only=head_only)


# --------------------------------------------------------------------------- main

def main() -> None:
    parser = argparse.ArgumentParser(description="Cast to All synthetic test pages")
    parser.add_argument("--host", default="127.0.0.1",
                        help="bind address (default 127.0.0.1; use adb reverse to reach it from a phone)")
    parser.add_argument("--port", type=int, default=8099)
    parser.add_argument("--regen", action="store_true", help="regenerate test media with ffmpeg")
    args = parser.parse_args()

    generate_media(force=args.regen)
    httpd = ThreadingHTTPServer((args.host, args.port), Handler)
    httpd.daemon_threads = True
    print(f"Cast to All test pages: http://{args.host}:{args.port}/")
    print("Login for gated pages: demo / demo123")
    print("Phone: adb reverse tcp:%d tcp:%d  then open http://127.0.0.1:%d/" % (args.port, args.port, args.port))
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\nStopped.")


if __name__ == "__main__":
    main()
