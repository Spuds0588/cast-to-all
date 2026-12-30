# Cast to All — synthetic test pages

A small local server with realistic stream setups for testing and tuning the app:
sniffer detection, the local proxy (CORS, header injection, HLS rewrite, Range), login /
session carryover, anti-hotlink checks, and query tokens.

Media is generated locally on first run with `ffmpeg` (small 8-second color-bar clips) and
written to `testpages/media/` (gitignored).

## Quick start

```bash
# 1. Start the server on the computer (default http://127.0.0.1:8099/)
python3 testpages/server.py            # add --regen to rebuild media, --port to change port

# 2. With the phone connected over USB, forward the port to the phone
adb reverse tcp:8099 tcp:8099
```

Now open `http://127.0.0.1:8099/` on the phone's browser and share a page link to
Cast to All, or send the page directly:

```bash
adb shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "http://127.0.0.1:8099/pages/vip.html" \
  -n dev.casttoall.app/.MainActivity
```

The phone's proxy reaches this server through the USB tunnel, so Chromecast / TV receivers
only need to reach the phone's proxy on the Wi-Fi LAN. (Direct mode cannot reach
`127.0.0.1` from a TV — use a public stream to test Direct mode.)

## Pages

| Page | What it tests |
| --- | --- |
| `/pages/simple.html` | Progressive MP4 in a `<video>` tag (Range support) |
| `/pages/hls.html` | Multi-variant HLS with relative rendition URLs (master → high/low) |
| `/pages/encrypted.html` | AES-128 HLS with `EXT-X-KEY` pointing at an HTTP key file |
| `/pages/fmp4.html` | fMP4 HLS with `EXT-X-MAP` init segment |
| `/pages/multi.html` | Two videos + one audio file on one page (dedupe, labels) |
| `/pages/relative.html` | Relative media/playlist paths |
| `/pages/iframe.html` | Media inside an iframe |
| `/pages/dash.html` | MPEG-DASH `.mpd` manifest |
| `/pages/click-to-play.html` | Media loads only after clicking Play (auto-click) |
| `/pages/hotlink.html` | HLS requires a `Referer` from this page (else 403) |
| `/pages/token.html` | HLS requires `?token=SECRET123` on manifest and every child URL |
| `/pages/nocors.html` | HLS served without CORS headers (proxy adds them) |
| `/pages/blob.html` | MSE `blob:` player — no castable URL (should find nothing) |
| `/pages/vip.html` | Session-cookie protected page + protected HLS/MP4 (redirects to login) |
| `/login` | Login form — **demo / demo123**; sets `cta_session` cookie and redirects back |

## Server behavior

- **CORS:** all media responses send `Access-Control-Allow-Origin: *` (and answer `OPTIONS`)
  except routes under `/nocors/`.
- **Range:** file responses support single `Range: bytes=…` requests (206 + `Content-Range`).
- **Auth:** `POST /login` with `user=demo&password=demo123&next=<path>` sets an HttpOnly
  `cta_session` cookie (in-memory session; restarting the server logs everyone out).
  `/pages/vip.html`, `/vip/*` and `/hls/vip/*` require it. `/logout` clears it.
- **Hotlink:** `/hls/hotlink/*` requires `Referer` containing `/pages/hotlink.html`.
- **Token:** `/hls/token/*` requires `?token=SECRET123`; playlists rewrite child URIs to keep
  the token in the query string.
- **Generated media:** `media/sample.mp4`, `media/audio.m4a`, `media/hls/master.m3u8` +
  `high/` + `low/`, `media/hls/enc/` (AES-128 + `enc.key`), `media/hls/fmp4/`, `media/dash/`.

## Login / session test (phone)

1. Start the server and run `adb reverse tcp:8099 tcp:8099`.
2. Share `http://127.0.0.1:8099/pages/vip.html` to Cast to All. The hidden WebView is
   redirected to `/login`; no streams are found yet.
3. Tap the **Sign in** icon in the app top bar. The sign-in overlay loads the page.
4. Enter `demo` / `demo123` and tap **Sign in** on the page.
5. Tap **Done** in the overlay. The app reloads the original page with the WebView's
   session cookie, finds the protected HLS + MP4, and the proxy sends the cookie upstream.
6. Cast to a Chromecast and confirm playback.

Expected logs: `Sniffer: detected HLS ... cookie=yes`, `Proxy: upstream profile set ... cookie=yes`
(never the cookie value), `Proxy: rewrote HLS playlist ...`, `Proxy: stream 200 ...`.
