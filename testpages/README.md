# Cast to All — synthetic test pages

A small local server with realistic stream setups for testing and tuning the app:
sniffer detection, the local proxy (CORS, header injection, HLS rewrite, Range), login /
session carryover, anti-hotlink checks, and query tokens.

Media is generated locally on first run with `ffmpeg` (30-second color-bar video and
90-second audio clips, long enough to review on a TV) and written to `testpages/media/`
(gitignored).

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
| `/pages/multi.html` | Two videos + one audio file on one page (dedupe, labels; Video filter hides `audio.m4a`, Audio filter lists only `audio.m4a`) |
| `/pages/relative.html` | Relative media/playlist paths |
| `/pages/iframe.html` | Media inside an iframe |
| `/pages/dash.html` | MPEG-DASH `.mpd` manifest (Chromecast Default Media Receiver rejects it: IDLE error 4; DLNA untested) |
| `/pages/audio.html` | Two progressive audio streams (M4A + MP3); links an orange `/favicon.png` for source artwork |
| `/pages/audio-hls.html` | Audio-only HLS (AAC in MPEG-TS segments); links `/favicon.png`; proxy wraps it with a logo video track |
| `/pages/slideshow.html` | Live clock/colour page with no media streams (animated page for screen share tests) |
| `/pages/slides.html` | Static 5-slide page, swipe left/right only (no buttons; for page cast slides) |
| `/pages/click-to-play.html` | Media loads only after clicking Play (auto-click) |
| `/pages/hotlink.html` | HLS requires a `Referer` from this page (else 403) |
| `/pages/token.html` | HLS requires `?token=SECRET123` on manifest and every child URL |
| `/pages/nocors.html` | HLS served without CORS headers (proxy adds them) |
| `/pages/blob.html` | MSE `blob:` player — no castable URL (should find nothing) |
| `/pages/vip.html` | Session-cookie protected page + protected HLS/MP4/audio (redirects to login) |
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
- **Test favicon:** `/favicon.png` is a 96x96 orange rounded-square logo (linked by
  `audio.html` and `audio-hls.html`); `/favicon.ico` is a 32x32 BMP-style ICO used for
  direct-link origin fallback tests (no page link).
- **Generated media:** `media/sample.mp4`, `media/audio.m4a`, `media/audio.mp3`,
  `media/hls/master.m3u8` + `high/` + `low/`, `media/hls/audio/` (audio-only HLS),
  `media/hls/enc/` (AES-128 + `enc.key`), `media/hls/fmp4/`, `media/dash/`.

## Login / session test (phone)

1. Start the server and run `adb reverse tcp:8099 tcp:8099`.
2. Share `http://127.0.0.1:8099/pages/vip.html` to Cast to All. The hidden WebView is
   redirected to `/login`; no streams are found yet.
3. Tap **Sign in to page** in the Choose video or audio step. The sign-in overlay loads the page.
4. Enter `demo` / `demo123` and tap **Sign in** on the page.
5. Tap **Done** in the overlay. The app reloads the original page with the WebView's
   session cookie, finds the protected HLS + MP4, and the proxy sends the cookie upstream.
6. Cast to a Chromecast and confirm playback.

Expected logs: `Sniffer: detected HLS ... cookie(len=N)`, `Proxy: upstream profile set ... cookie(len=N)`
(never the cookie value), `Proxy: rewrote HLS playlist ...`, `Proxy: stream 200 ...`.

## Audio test (phone)

1. Share `http://127.0.0.1:8099/pages/audio.html`; expect two **Audio** candidates (M4A, MP3).
   The stream list still shows the white headphones icon; the cast artwork uses the page's
   orange test favicon.
2. Cast one with **Proxy** to a Chromecast. The receiver fetches
   `http://<phone-ip>:<port>/<token>/art/<id>`; logs show `Cast: source artwork 127.0.0.1
   96x96 from 127.0.0.1 bytes=...` and `Proxy: served source artwork id=... len=...` twice.
   Fetch the PNG from that URL: it is a 640x640 black square with the orange logo centered
   (white tile behind dark/transparent logos), not the white headphones. If the source has
   no usable favicon, logs show `Cast: source artwork none for ...` and the receiver fetches
   `/art` (`served audio artwork len=10403`, headphones fallback).
3. Local audio: copy `testpages/media/audio.mp3` (or `.m4a`) to the phone, choose **Local
   file** on the start screen, pick it, and cast it from **Cast options**. Local audio keeps
   the headphones artwork served at `/<token>/art`.
4. Direct link fallback: share `http://127.0.0.1:8099/media/audio.m4a` (no page icon link).
   The app tries `/favicon.ico` on that origin, decodes the 32x32 test ICO, and logs `Cast:
   source artwork 127.0.0.1 32x32 ...`; the artwork shows the orange logo.
5. `audio-hls.html` tests audio-only HLS: the proxy detects it is audio-only and serves a wrapped
   playlist carrying `&a=<artworkId>`. Each segment muxes AAC audio with a still H.264 video
   track showing the page's orange logo (or headphones when no artwork). Logs show `audio HLS
   probe audioOnly=true`, `wrapped audio HLS playlist`, and `wrapped audio segment ...
   icon=source ... audioFrames=... videoFrames=...`; the TV shows the logo while audio plays.
6. Artwork is also sent to AirPlay (media3 metadata `artworkData`, stored source PNG first) and
   DLNA (`upnp:albumArtURI`); these need a real receiver for visual confirmation.

## Page cast test (phone)

### Slides (PNG images, Chromecast only)

1. Open `http://127.0.0.1:8099/pages/slides.html` (or share the link). The page has no media
   streams; it shows slide 1 of 5 with **no Previous/Next buttons** — swipe left for the next
   slide and right for the previous one (wraps around).
2. In Cast to All choose **Web page** on the start screen, enter the page link and tap
   the go arrow (sharing the page link to the app opens `Choose video or audio` for streams
   only). A
   landscape preview overlay opens with the page, **Cancel** and **Cast**.
3. Swipe left/right in the preview to confirm the slides flip without any on-screen buttons.
   Tap **Cast**, pick a Chromecast. No screen-capture consent dialog appears.
4. After a few seconds the TV shows the page. Expected logs: `slide cast requested`,
   `image channel created`, `slide cast channel ready`, `slide sent gen=1 bytes=...`,
   `load media mime=image/png image=true`, `image served id=... gen=1 len=...` (twice),
   `load accepted by receiver`, media status `state=5` then `state=3` (PAUSED, image shown).
   While casting the phone shows only the page: the preview bar and status bar are hidden
   (WebView `[0,0][1280,720]`).
5. Swipe left on the phone: within about a second the logs show `slide sent gen=2`, session
   reuse, `load accepted by receiver`, and the proxy serves `gen=2`. No `slide sent` lines
   appear while the page is unchanged.
6. Tap **Back** (or **Stop** in the Cast notification): logs show `page cast stopped`,
   `image channel removed id=... gen=N`, `session ended error=2161`, `page preview closed`;
   the overlay closes, the phone returns to portrait and the status reads "Page cast stopped.".

### PDF, PowerPoint and OpenOffice Impress slides (local files, Chromecast only)

1. Put test `.pdf`, `.odp`, and `.pptx` (or `.ppsx`/`.pptm`) files on the phone (for example
   `adb push test.pdf test.odp deck.pptx /sdcard/Download/` and pull-to-refresh Downloads), or
   share/open one with a URI read grant. PowerPoint files must be Office Open XML (`.ppt` is
   not supported).
2. On the start screen tap **Slides / PDF** and pick the file (the picker is filtered to PDF,
   OpenDocument presentation and PowerPoint files; images are greyed out). The landscape
   preview opens directly with the file name as title, **Cancel** / **Cast**, and no
   Previous/Next buttons. Swipe left for the next page and right for the previous one.
   - PDF logs: `document chosen name=...`, `pdf preview open name=... pages=N`,
     `pdf page 1/N`; each swipe logs `pdf page X/N`.
   - ODP logs: `document chosen name=...`, `odp preview open name=...`, `odp read bytes=...`,
     `viewer odp slide 1/N`; each swipe logs `viewer odp slide X/N`.
   - PowerPoint logs: `document chosen name=...`, `pptx preview open name=...`,
     `pptx preview loaded slides=N`, `pptx slide 1/N`; each swipe logs `pptx slide X/N`.
     Check title/subtitle placeholders, bullet levels, tables, pictures, solid/gradient
     fills, theme colors and grouped shapes. Animations, transitions, charts, SmartArt,
     embedded media and speaker notes are intentionally skipped.
3. Tap **Cast**, pick a Chromecast (sheet title is the file name, e.g. `Cast "test.pdf"`).
   Logs: `slide cast requested`, `slide sent gen=1 bytes=...`, `image served ... gen=1`,
   `load accepted by receiver`, media status `state=5` -> `state=3`; swiping logs
   `slide sent gen=2 bytes=...` (new image served and load accepted).
4. Tap **Back** (or **Stop**): `page cast stopped`, `image channel removed ... gen=N`,
   `page preview closed`, `session ended error=2161`; the overlay closes and the phone returns
   to portrait.
5. Adb share check on API 26 (direct VIEW with a read grant; plain `--eu EXTRA_STREAM` does
   not grant URI read under adb): `adb shell am start -f 0x1 -a android.intent.action.VIEW -d
   content://media/external/file/<id> -t application/pdf -n dev.casttoall.app/.MainActivity`
   (use `-t application/vnd.oasis.opendocument.presentation` for an `.odp`, and
   `-t application/vnd.openxmlformats-officedocument.presentationml.presentation` for a
   `.pptx`). The slides preview opens directly.

### Images and multi-image gallery (local files, Chromecast only)

1. Put several test images on the phone (for example `adb push g1.png g2.jpg g3.png
   /sdcard/Download/` and pull-to-refresh Downloads).
2. On the start screen tap **Images** and pick one image. The landscape preview opens with the
   file name as title, **Cancel** / **Cast**, and no Auto-play button. Logs:
   `gallery preview open images=1`, `gallery image 1/1`.
3. Tap **Back**, tap **Images** again, long-press one image to start selection, tap two or
   more images, and tap **OPEN**. The preview title is `Gallery · N images` and the bar shows
   **Auto-play off**, **Cancel**, and **Cast**. Logs:
   `gallery preview open images=N`, `gallery image 1/N`.
4. Swipe left and right in the preview: the next/previous image appears and wraps around;
   logs show `gallery image X/N` for each change.
5. Tap **Auto-play off**: the button becomes **Auto-play on** (white) and logs show
   `gallery auto-play=on images=N`; every 5 seconds the next image appears and logs
   `gallery image X/N`. A manual swipe while auto-play is on resets the 5-second timer. Send
   the app to the background: auto-play pauses and resumes when you return. Tap **Auto-play
   on** again to turn it off (`gallery auto-play=off images=N`).
6. Tap **Cast** and pick a Chromecast: the preview bar hides, auto-play keeps sending each new
   image, and swiping still works without the bar. Logs match the page cast image channel
   (`slide cast requested`, `slide sent gen=1...`, `load accepted`; each new image sends a new
   `slide sent gen=N`). Casting was not re-verified on TV in the gallery build; verify the
   receiver image and the gen increments on a Chromecast.
7. Tap **Back** to stop and close (`page cast stopped`, `page preview closed`).
8. Adb checks: single image VIEW `adb shell am start -f 0x1 -a android.intent.action.VIEW -d
   content://media/external/file/<id> -t image/png -n dev.casttoall.app/.MainActivity`, or
   single-image SEND `-a android.intent.action.SEND -t image/png --eu
   android.intent.extra.STREAM content://media/external/file/<id>`. A share sheet
   `ACTION_SEND_MULTIPLE` with several `image/*` URIs opens the gallery directly. A failed
   decode logs `gallery image decode failed index=X/N` and skips to the next image.

### Videos and multi-video gallery (local files, Chromecast only)

1. Put two or more short test videos on the phone (for example `adb push v1.mp4 v2.mp4
   /sdcard/Download/` and pull-to-refresh Downloads).
2. On the start screen tap **Videos** and pick one video. **Cast options** opens with the file
   name and the local file subtitle; no gallery title.
3. Tap **Back**, tap **Videos** again, select two or more videos, and tap **OPEN**. **Cast
   options** shows the title `Gallery · N videos` and the subtitle `Auto-play gallery · plays
   in order · Chromecast only`. Logs: `VideoGallery: gallery open videos=N`,
   `Ingress: wizard step=cast target=video gallery videos=N`.
4. Select a Chromecast and tap **Cast to 1 display**. Logs: `VideoGallery: gallery requested
   videos=N -> <display> (Chromecast)`, `VideoGallery: gallery video 1/N title=<name>`. The TV
   plays the first video; the now-playing panel shows its title. When the video ends, logs show
   `VideoGallery: gallery video 2/N title=<name>` and the next video plays on the same TV.
   After the last video the gallery starts again with `gallery video 1/N`. A cast to several
   Chromecast displays waits for every display to finish before the next video loads.
5. Tap a non-Chromecast display (AirPlay or DLNA) and tap **Cast**: the status shows `Video
   galleries cast to Chromecast only...` and no cast starts.
6. Stop the cast from the notification or the now-playing Stop button. The gallery logs
   `VideoGallery: gallery stopped` and the status shows `Cast stopped.` If a selected display
   is stopped or lost, the gallery logs `VideoGallery: gallery display removed: <name>` and
   keeps playing on the remaining displays; it stops when none remain.
7. A video that fails logs `VideoGallery: gallery video failed index=X/N display=<name>`, stops
   the gallery, and shows `The video gallery stopped because a video could not play.`
8. Adb check: `ACTION_SEND_MULTIPLE` with several `video/*` URIs opens the video gallery cast
   options directly; with one `video/*` URI it opens the normal single-video cast options.
   Casting a video gallery to a TV was not re-verified on a Chromecast in the gallery build;
   verify the TV playback and the automatic advance when each video ends.

## Video and Audio source filters (phone)

**Video** and **Audio** on the start screen set the sniffer intent. **Video** accepts video
files and HLS/DASH manifests; **Audio** accepts audio files only. Shared text links use all
kinds.

1. Start `server.py` and run `adb reverse tcp:8099 tcp:8099`.
2. Launch Cast to All, tap **Video**, enter `http://127.0.0.1:8099/pages/multi.html`, and
   tap the load button. Expected: title `Video`, hint `Paste video page or stream URL`,
   section `VIDEO STREAMS`. The list has `master.m3u8` (HLS), `sample.mp4` (Video), and the
   HLS variant `index.m3u8` (HLS); `audio.m4a` is absent. Status:
   `3 video stream(s) detected...`; logs: `Ingress: sniff page ... intent=video`,
   `Sniffer: load page ... intent=video`, and no `detected AUDIO` line.
3. Tap Back, tap **Audio**, and load the same link (the URL stays in the field). Expected:
   title `Audio`, hint `Paste audio page or stream URL`, section `AUDIO FILES`, one
   `audio.m4a` (Audio), no MP4 or HLS. Status: `1 audio file(s) detected...`; logs show
   `intent=audio` and `Sniffer: detected AUDIO .../media/audio.m4a` only. Auto-play runs
   only `<audio>` elements.
4. Direct-link mismatch: from the Audio source, enter a video file URL such as
   `http://127.0.0.1:8099/media/sample.mp4` and tap load. Expected status: `This link is not
   an audio file. Go back and choose Video, or paste a page link.` Logs:
   `Ingress: stream rejected kind=VIDEO intent=audio`. An audio file URL under **Video** gives
   `This link is not a video stream. Go back and choose Audio, or paste a page link.` The
   same check from adb: `adb shell am start -a android.intent.action.VIEW -d
   http://127.0.0.1:8099/media/sample.mp4 -t audio/mp4 -n dev.casttoall.app/.MainActivity`.
5. Share `http://127.0.0.1:8099/pages/multi.html` as `text/plain`. Expected title
   `Choose video or audio`, section `STREAMS`, 4 streams (`sample.mp4`, `master.m3u8`,
   `audio.m4a`, `index.m3u8`): shared links keep all kinds.
6. HLS/DASH manifests count as video. Audio-only HLS (`audio-hls.html`) is not listed in
   **Audio**; use **Video** or a shared page link for it.

## Shared video links (phone)

No test server is needed; the phone needs internet access. Only cast to a display you may use.

1. Share a public YouTube link as `text/plain` from adb:
   `adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "'https://youtu.be/M7FIvfx5J10'" -n dev.casttoall.app/.MainActivity`.
   Expected: `Cast options` with the video title, `HLS · Direct link · via local proxy`, and
   logs `Resolver: lookup YouTube`, `youtube client=ios_producer kind=HLS`, and
   `youtube found HLS titleLen=...`. Select Basement TV, cast, and check
   `Cast: castv2 Basement TV status=PLAYING`.
2. Invalid YouTube link `https://www.youtube.com/watch?v=00000000000`: expected
   `This link did not give a playable video. It may be private, age-restricted, or need a
   sign-in.` No stream list appears; logs show `youtube failed (...)`.
3. Vimeo: `https://vimeo.com/1236621193` resolves `Ibuka, Justice` and plays on Basement TV
   through the proxy. DRM-only `https://vimeo.com/76979871` shows the unavailable message and
   logs `vimeo failed (drm)`.
4. Other sites resolve to `Cast options` with a title and logs `Resolver: lookup <Site>` plus
   `found VIDEO` or `found HLS`:
   - Dailymotion `https://www.dailymotion.com/video/x84sh87` — HLS, Direct by default; plays on
     Basement TV.
   - TikTok `https://www.tiktok.com/@scout2015/video/6718335390845095173` — Video via local
     proxy; plays on Basement TV.
   - Twitch clip `https://clips.twitch.tv/ObliviousObservantDunlinRalpherZ`, Facebook
     `https://www.facebook.com/FacebookDevelopers/videos/10152454700553553/`, Instagram
     `https://www.instagram.com/reel/DSr5y9pkem4/`, X
     `https://x.com/NASA/status/2039473910987534599`, Streamable `https://streamable.com/moo`
     — each plays on Basement TV through the proxy.
   - Facebook share links: `https://www.facebook.com/share/r/1AdJDwQJRD/` and
     `https://fb.watch/9WktuN9j-z/` resolve and play on Basement TV. A share video that is not
     embeddable, such as `https://www.facebook.com/share/v/1B8SVLSD63/`, falls back to the
     stream sniffer, finds one MP4 stream, and that stream plays on Basement TV.
   - Reddit: a video post resolves where Reddit allows JSON. When Reddit returns HTTP 403 (as
     on the test network), the app shows the unavailable message and logs `reddit failed (http)`.
5. Check that logs never contain the shared link or raw stream URLs; `Resolver` logs provider,
   client/kind, title length, and failure reason only.

## Network check, test image & warning image (phone)

No test server is needed. Use a phone and Chromecast on the same Wi-Fi (use only the
designated test Chromecast). On a normal app launch, a quick four-second network check on the
start screen shows `No castable displays found on this network.` when no display is found.

1. Open Cast to All and tap **Check network** (two-column source card grid). The summary shows
   the phone's Wi-Fi name and IPv4 address (or a not-on-Wi-Fi hint). When displays are found
   across Chromecast, AirPlay, and DLNA, the scan status, device rows, and **Scan again** come
   first; an `ALL DISPLAYS` card at the bottom holds icon buttons **Test image to all**,
   **Warning to all (and bail)**, **Warning to all (keep connection)**, **Stop all casts**,
   **Block all displays**, and **Audit displays**. A **Stop broadcast to all displays** button
   appears in the card only while a kept warning broadcast is active. While a stop or block
   service is on, **Turn off stop service** / **Turn off block service** appears under the
   stop/block tiles and every other network action is disabled. Each device row has icon
   **Test image**, **Warning**, and **Block display** buttons; **Stop cast** appears on a row
   only while something is casting to that display. Logs: `Ingress: wizard step=network
   devices=N`.
2. Tap **Scan again**. Logs: `Cast: rescan discovery`; the device list updates when discovery
   finishes.
3. Tap **Test image** on the test display row (**Basement TV**). Expected logs: `PageCast: test
   image png bytes=~37000` (about 37 KB), `test image requested -> Basement TV (Chromecast)`,
   `test image channel ready`, `test image sent gen=1 bytes=~37000 -> Basement TV (Chromecast)`,
   `Cast: castv2 connect Basement TV at <ip>:8009`, `CastV2: connected`, `device auth
   accepted`, `launching Default Media Receiver`, `receiver ready`, `CastV2: load media ...
   image=true mime=image/png`, `Proxy: image served ... gen=1 len=~37000` (twice), `Cast:
   castv2 Basement TV status=PAUSED`. The UI shows `Test image sent to Basement TV. Check the
   display.` and the bottom panel shows `Test image` / `Paused on Basement TV · Chromecast`. The
   TV should show a black 1280x720 image with the white broadcast-tower logo, a `Display` label,
   the name `Basement TV`, `Cast to All`, `Test image`, and `If you can see this, casting
   works.`.
4. Tap **Warning** on the test display row. Expected logs: `warning image png bytes=66348`,
   `warning image requested -> Basement TV (Chromecast)`, `warning image sent gen=1
   bytes=66348 -> Basement TV`, raw CASTV2 connect/launch/load, image served twice, status
   `PAUSED`. The UI shows `Warning image sent to Basement TV. Check the display.` and the panel
   `Warning image` / `Paused on Basement TV · Chromecast`. The TV should show a 1280x720 black
   warning image: thin outer frame, an outlined box with an exclamation triangle and
   `WARNING`, then `This display can be broadcast to from <Wi-Fi name> by anyone connected to
   it. This means malicious actors could display violent or graphic images or videos on these
   screens without your consent. Send a picture of this message to the system admin or property
   manager and advise them to secure these devices in settings immediately. We recommend
   unplugging the device until such updates are done.` Fetch
   the served PNG from the PC (`CastV2: load media ... url=http://<phone-ip>:<port>/...`) to
   check the layout, network name, and text.
5. **Test image to all** sends a separate 1280x720 PNG to every display listed (including
   every Chromecast and DLNA renderer; AirPlay uses the first only), and each image shows that
   display's own name under `Display`. The two warning-to-all buttons send the same warning
   image to every display. With only one display designated for tests, do not tap these buttons
   unless the other listed displays are meant to receive the image. For **Test image to all**,
   logs show `test image requested -> N displays: ...`, one `test image channel ready id=... ->
   <name> (<protocol>)` and one `test image sent gen=1 bytes=... -> <name> (<protocol>)` per
   display, `Cast: cast requested displays=N ... mime=image/png perDisplay=true`, and one
   `castv2 connect` per Chromecast. The warning buttons work as follows:
   - **Warning to all (and bail):** sends the warning and disconnects automatically; there is
     no toggle. Logs: `PageCast: warning image disconnect after send requested displays=N`,
     then the send-and-disconnect logs. The image stays on screen; connections close.
   - **Warning to all (keep connection):** keeps the connections. Logs: `PageCast: warning
     image keep connection requested displays=N`.
     When all targets load, the status says `Warning image sent to N displays. Connections
     are kept open. Tap Stop broadcast to all displays when done.` and **Stop broadcast to
     all displays** appears in the card. Tap it to end the broadcast: logs `PageCast: warning
     image stop kept broadcast displays=N`, `PageCast: warning image stopped (stopped)`, `Cast:
     castv2 stop all (N)`, `CastV2: stop requested <ip>`, `Proxy: image channel removed`; UI
     shows `Stopped the warning broadcast on all displays.` and the button hides. Bottom **Stop
     casting** also ends the kept broadcast and shows the same stopped status.
6. **Send-and-disconnect (Warning to all and bail):** there is no Disconnect toggle. When
   **Warning to all (and bail)** is used and every target confirms or fails, logs show
   `PageCast: warning image disconnect after send requested displays=N`, `PageCast: ... send-and-disconnect
   confirmed=N failed=N`, and `Cast: castv2 detach (N) without stop`; the warning image channel
   is removed 5 s later. UI shows `Sent to N displays and disconnected. Loaded images stay on
   screen until replaced or restarted.` (or the single-target/partial text). The receiver stays
   on the image (`PAUSED` in a CASTV2 status probe) after the phone disconnects or the app is
   killed. Single-display sends and **Test image to all** keep their connections and do not
   detach.
7. **Stop all casts / Block all displays:** these buttons start a running foreground service
   for every display in the list at that moment. Only use them when every listed display is
   meant to be protected; for Guest Room TV or other displays, ask the user first. Both show a
   confirmation dialog (`Start stop service?` / `Start block service?`). On confirm, logs show
   `Cast: guard service start mode=stop|block displays=N`, `Cast: guard holding wake lock while
   active`, `Cast: guard service active mode=stop|block displays=N`, and for each Chromecast
   `CastV2: guard stop <ip> ready cleared=N` or `CastV2: guard block <ip> ready cleared=N
   blocked=true`. Block mode renders a 1280x720 `CAST BLOCKED` PNG (about 53 KB) and serves it
   to each Chromecast (`Proxy: image served ... len=53106`); the channel stays open while the
   service runs. The notification shows `Stopping new casts` / `Blocking casts` with a **Turn
   off** action; the card shows a white **Turn off stop service** / **Turn off block service**
   button and the status `Stop service is on for N display(s)...` or `Block service is on for N
   display(s). It replaces new casts with CAST BLOCKED until you turn it off.`
   - While the service runs, a new cast attempt should be overridden. Chromecast logs include
     `CastV2: guard stop <ip> override app=<appId> apps=1`, `CastV2: guard block <ip>
     override app=<appId> apps=1`, `CastV2: guard block <ip> reassert app=missing`,
     `CastV2: guard block <ip> new session; loading blocked image`, `CastV2: guard block <ip>
     override media`, and `CastV2: guard block <ip> restored`. DLNA logs include `DLNA: guard
     stop|block <name> ready` and `override`. A display that fails 3 times logs `Cast: guard
     display failed <name>: ...`; if all displays fail the status shows `Cast service failed:
     ...`, a **Cast service failed** notification appears, and the service stops. AirPlay
     targets report `AirPlay displays are not supported by Stop all casts.`
   - Tap **Turn off stop service** / **Turn off block service** (or **Turn off** in the
     notification) when done. Logs show `Cast: guard service turn off requested mode=stop|block`,
     `Cast: guard service clearing displays mode=... displays=N`, one-shot `CastV2: kill switch
     stop <ip> apps=N cleared=true` (or `apps=0`) per Chromecast, `Proxy: image channel removed`,
     and `Cast: guard service stopped mode=... cleared=N failed=N`. The status shows `Cast
     service is off.` (or `Cast service is off. Could not clear ...` if a display could not be
     reached) and the card buttons are enabled again. Displays that appear after the service
     starts are not guarded.
8. **Per-display Stop cast / Block display:** test only on **Basement TV**; do not tap the
   Guest Room TV row except to confirm it never shows **Stop cast**. On idle rows, **Stop
   cast** is absent and **Block display** is shown.
   - Own cast: tap **Test image** on Basement TV. When it loads, only the Basement TV row
     shows **Stop cast**. Tap **Stop cast**. Logs: `Cast: device stop requested Basement TV
     (GOOGLE_CAST) own=true`, `Cast: castv2 stop devices (1)`, `Cast: device stop result
     Basement TV ok=true hadCast=true`, `PageCast: cast session ended; stopping test image`,
     `PageCast: test image stopped (stopped)`. UI shows `Stopped the cast on Basement TV.` and
     **Stop cast** hides.
   - External cast check (only when every listed display is approved for a warning): tap
     **Warning to all (and bail)** and wait for `Cast: castv2 detach (N) without stop`. Within
     about 4 seconds the read-only check sees the warning on each receiver and **Stop cast**
     appears; tapping **Stop cast** on Basement TV stops it with `Cast: device stop requested
     Basement TV (GOOGLE_CAST) own=false`, `CastV2: kill switch stop <ip> apps=1 cleared=true`,
     `Cast: device stop result Basement TV ok=true hadCast=true`; UI shows `Stopped the cast
     on Basement TV.` and **Stop cast** hides. Do not use this step unless Guest Room TV or
     other listed displays may receive the warning.
   - Block one display: tap **Block display** on the Basement TV row. The dialog title is
     `Block this display?` and the body names `Basement TV`. Confirm **Start block service**.
     Logs: `Cast: guard service start requested mode=block displays=1 device=Basement TV`,
     `Cast: guard service start mode=block displays=1`, `Cast: guard block image bytes=53106
     gen=1`, `Cast: guard service active mode=block displays=1`, `CastV2: guard block <ip>
     ready cleared=0 blocked=true`, `Cast: guard display ready Basement TV`. UI shows `Block
     service is on for 1 display(s). It replaces new casts with CAST BLOCKED until you turn it
     off.` and **Turn off block service**; row buttons are disabled and **Stop cast** is
     hidden. Tap **Turn off block service**; logs `Cast: guard service stopped mode=block
     cleared=1 failed=0`, UI shows `Cast service is off.` and row buttons are enabled. Other
     displays are not blocked and keep casting.
9. Tap **Stop casting** in the bottom panel for a normal (non-kept-all) send. Expected logs:
   `PageCast: warning image stopped (stopped)` or `test image stopped (stopped)`, `Proxy:
   image channel removed`, `Cast: castv2 stop all (N)`, `CastV2: stop requested <ip>`; the UI
   shows `Warning image stopped.` (or `Test image stopped.`). For **Warning to all (and bail)**,
   the status says it was sent and disconnected instead; Stop all casts can clear the displays
   later. For a stop or block service, turn it off from the card (see step 7). For a kept
   warning broadcast, see step 5's stop message.
10. Optional failure check: if no displays appear, the panel explains that the phone and display
   must share Wi-Fi and that guest/hotel/conference Wi-Fi or a VPN can block discovery.

## Multi-display casting (phone)

1. Share `http://127.0.0.1:8099/pages/multi.html` (or open a direct test link). On **Cast
   options**, the **Cast to** list shows a check mark for each selected display and the button
   reads `Cast to 1 display` / `Cast to N displays`; tapping a selected row again deselects it.
2. Select only the test display (**Basement TV**) for single-display verification, then tap
   `Cast to 1 display`. Logs: `Cast: cast request displays=1`, `castv2 connect`, auth accepted,
   receiver ready, load media, and `castv2 Basement TV status=PLAYING` (a transient
   `LAUNCH_ERROR SYSTEM_ERROR` right after another cast is retried automatically up to twice).
   Controls (pause/play/stop) apply to every active display; the panel shows `Playing on
   Basement TV · Chromecast` or `Paused on N displays`.
3. **Web page** / **Slides / PDF** / **Images**: tap **Cast** in the preview; the sheet is
   multi-select (`Tap one or more Chromecasts.`), rows show check marks, and the button reads
   `Cast to 1 display` / `Cast to N displays`. Only select **Basement TV**. Logs: `slide cast
   requested`, `slide sent gen=1`, CASTV2 connect/load, image served twice, status `PAUSED`;
   swipe -> `slide sent gen=2` loads on the same session. Back stops clean (`page cast stopped`,
   `image channel removed`, `Cast: castv2 stop all (1)`).
4. Multi-display note: with two or more displays selected the app opens one CASTV2 session per
   Chromecast (and one DLNA session per renderer) and loads the same URL/image on each; screens
   are not synchronized. Verified on two Chromecasts (Basement TV and Guest Room TV, in a test
   round the user approved) for **Test image to all**, `sample.mp4` and `audio.m4a` on both
   displays at once, including pause, play and Stop; DLNA multi-renderer and AirPlay remain
   untested. For routine tests, cast only to the designated test display.

## Live screen share test (phone)

Use this for the catch-all screen share (whole screen + audio). Cast to a Chromecast; the test
phone (Android 8) records the microphone because system audio capture needs Android 10+.

1. Keep a moving page ready in the phone browser: open
   `http://127.0.0.1:8099/pages/slideshow.html` in Chrome (the clock changes twice per second).
2. In Cast to All, choose **Share screen** on the start screen, then tap a Chromecast under
   **Cast to** ("Screen share" / "Whole screen with audio").
3. Allow microphone/audio access when asked, then accept the screen-capture consent dialog.
   The status reads "Sharing the screen to <device>..." and the "Sharing screen" notification
   has a **Stop** action.
4. Switch to Chrome with the slideshow page (or Home for a static screen) and leave it for
   15+ seconds. Expected logs: `screen share requested 720x1280 dpi=320 -> <device>`,
   `encoder started 720x1280 bitrate=3000000 fps=30 ...`, `mirror renderer started 720x1280
   fps=30`, `audio capture started mode=microphone sampleRate=44100 channels=1 ...` (Android
   8/9) or `mode=playback ... channels=2` (Android 10+), `live channel created`,
   `screen share started`, `load accepted by receiver`. Every 2 s: `segment seq=N idx=N
   frames=... fps=... audio=... dur=2000ms wall=... content=... keyOff=... bytes=...`. On a
   static screen `fps` must stay 27 or higher (the EGL renderer repeats the latest frame), and
   `audio` is about 76–97 AAC frames per segment. The receiver fetches `live segment` lines
   and reports `media status state=2 ... rate=1.0`, with `progress pos` advancing.
5. Tap **Stop** in the "Sharing screen" notification (or **Stop casting** in the app panel).
   Expected logs: `stop requested from notification` (or `cast session ended; stopping screen
   share`), `screen share stopped`, `stop casting`, `session ended error=2161`, `audio capture
   stopped`, `mirror renderer stopped frames=...`, `segmenter finished ... dropped=0
   audioFrames=... droppedAudio=0`, `live channel removed`. No Cast to All notifications
   remain.
6. Rotation test: while sharing, turn the phone display between portrait and landscape
   (quick settings auto-rotate, or `adb shell settings put system user_rotation 1` / `0`).
   Expected logs: `display changed 720x1280 -> 1280x720; restarting stream`, old pipeline
   stop lines (`audio capture stopped`, `mirror renderer stopped ...`, `segmenter finished
   ... dropped=0`), `encoder restarted 1280x720`, `mirror renderer restarted 1280x720`,
   `screen share restarted 1280x720 url=...`, `Cast: reusing connected session`, `load
   accepted by receiver`; the new segments are 1280x720 (or 720x1280) and `fps` stays 27 or
   higher. The TV shows a pause of about 10 s while the new stream primes, then plays the new
   orientation in the same cast session. If the phone screen stays portrait, the stream stays
   portrait too.
7. Real web pages: choose **Web page** in Cast to All, paste any normal site link (for
   example `https://en.wikipedia.org/wiki/Screen_mirroring` or
   `https://news.ycombinator.com/`), tap the go arrow, cast to a Chromecast, then scroll the
   preview: the TV updates with each new image (`slide sent gen=2...`).

## Network share (SMB) test (phone)

Use a local SMB2 test server; never use real personal share credentials for tests. One option
is Impacket's `smbserver.py` (Python):

```bash
# Serve a folder with one or more test media files (for example sample.mp4 and audio.mp3).
python3 smbserver.py -smb2support -ip 127.0.0.1 -port 1445 \
  -username demo -password demo123 media /path/to/share

# Forward a non-privileged port to the phone; port 445 needs root on the computer.
adb reverse tcp:1445 tcp:1445
```

1. Launch Cast to All, tap **Video** or **Audio**, and tap **Network share** under the URL
   bar. Enter server `127.0.0.1:1445`, share/path `media`, user `demo`, password `demo123`, and
   tap **Connect**. The browser lists folders and only video/audio files that match the
   current intent (**Video** hides audio-only files; **Audio** shows only audio files).
2. Browse into a folder and tap a file. It opens **Cast options** with the subtitle
   `Video · Network share · served over Wi-Fi` (or `Audio · Network share · served over
   Wi-Fi`). The Proxy/Direct buttons are hidden; the local proxy always serves network-share
   files. Select only **Basement TV** for routine tests.
3. Cast and check playback. Expected logs: `Proxy: smb 206 len=... start=0 end=...` for the
   file read, then the normal CastV2 load and `status=PLAYING` lines. Credentials, share
   paths, and raw URLs must not appear in the logs or the audit report.
4. Direct link check: paste `smb://demo:demo123@127.0.0.1:1445/media/audio.mp3` into the
   **Audio** URL bar (or a video path into **Video**) and tap the load button. The share
   dialog opens with the fields filled; connect and tap the file if the link points to a
   folder. Wrong links show `SMB links look like smb://host/share/file.mp4.`
5. Cleanup: stop the cast, stop the SMB server, and remove the adb reverse rule
   (`adb reverse --remove tcp:1445`). The app keeps share entries in memory only; restart it
   before testing that a picked file must be chosen again after a process restart.

## Live camera test (phone)

1. Open Cast to All and tap **Camera**. The camera setup step opens with a live preview,
   **Back** / **Front** (or `Camera N`) buttons, **Horizontal** / **Vertical** layout buttons,
   and **Choose displays**. Allow camera permission when asked. The default is Back +
   Horizontal.
2. View the preview. In **Vertical** the preview fills the 9:16 card; in **Horizontal** the
   camera image stays at its true aspect ratio, centered with black bars when needed (never
   squished). Switch cameras and confirm the preview changes; logcat shows
   `CameraPreview: preview running id=... facing=... size=...`.
3. Tap **Choose displays**. **Cast options** shows `Live camera · <camera> · <layout>` and the
   Cast to list. Select only the test display (**Basement TV**) for routine tests; the button
   reads `Cast to 1 display`. Other displays must not be selected without permission.
4. Tap **Cast to 1 display**. Allow camera and microphone access (and notifications on
   Android 13+). Status reads `Sharing camera to Basement TV. Stop from the notification.`
   A **Sharing camera** notification shows `Camera live to Basement TV` with a **STOP**
   action; the Cast notification shows `Camera live` / `Streaming to Basement TV`.
5. Expected logs: `CameraShare: camera share requested displays=1 targets=Basement TV
   layout=horizontal camera=...`,
   `CameraShare: encoder started 1280x720 layout=horizontal bitrate=3000000 fps=30 ...` (or
   `encoder started 720x1280 layout=vertical`), `CameraShare: camera renderer started` with the
   matching width/height and layout, `CameraShare: audio capture started mode=microphone ...`,
   `CameraShare: camera opened id=... facing=... sensor=... rotation=... preview=...`,
   `CameraShare: camera share started url=http://<host>/<token>/live/<id>/index.m3u8 ...`,
   and `Cast: castv2 Basement TV status=PLAYING`. Every 2 s: `CameraShare: segment seq=N
   idx=N frames=... fps=... audio=... dur=2000ms ... bytes=...`.
6. Optional stream check: fetch the live playlist and a segment from the phone's local proxy on
   the LAN (never copy the raw token into logs or docs). `ffprobe` shows H.264 1280x720
   (Horizontal) or 720x1280 (Vertical) video and AAC 44100 Hz mono audio.
7. Rotation: while sharing, turn the display between portrait and landscape (auto-rotate or
   `adb shell settings put system user_rotation 1` then `0`). Expected log:
   `CameraShare: camera rotation=R display=D sensor=S`; the stream URL and encoder do not
   restart. Restore `user_rotation=0` after the test.
8. Pause/play from the bottom panel changes the receiver state (`PAUSED` / `PLAYING`). Stop
   from the **Sharing camera** notification **STOP** action or the app's **Stop casting**
   button. Expected logs: `CameraShare: camera share stopped (stopped)`,
   `CameraShare: audio capture stopped`, `CameraShare: camera renderer stopped frames=...`;
   no CameraShare notification or service remains.
9. If a phone has no back camera, the app falls back to the front camera (`facing=front`,
   mirrored). Camera live AirPlay/DLNA casts and simultaneous multi-display camera casts are
   not tested here.

## Release update banner test (phone)

1. The banner compares the installed `versionName` with the latest GitHub release tag. To see
   it after a newer release is published, install a build with an older version (for example
   a debug build with `versionName` temporarily set to `0.9.0`), or install an older release
   APK.
2. Launch Cast to All. Expected: a banner at the top of the start screen with `Version <tag>
   is available on GitHub.`, **Get update**, and **Dismiss**. Logcat: `Update: release check
   failed status=...` only on errors; a successful check logs nothing.
3. Tap **Dismiss**. The banner hides; close and reopen the app and confirm it stays hidden.
   Preferences `update_check` stores `dismissed_tag=<tag>`.
4. Clear the app's update preferences (or reinstall), reopen the app, and tap **Get update**.
   The browser or Custom Tab opens the release APK download URL (or release page). The banner
   hides and `handled_tag=<tag>` is stored; reopening the app keeps it hidden. A newer release
   tag shows the banner again.

## Display audit test (phone)

1. On **Check network**, the **All displays** card has **Audit displays** above the
   divider. Only displays that are meant to be checked should be on the LAN; the audit sends
   read-only status requests to every listed display (Chromecast CASTV2 receiver/media
   GET_STATUS; DLNA/Sonos AVTransport GetTransportInfo/GetMediaInfo; AirPlay is not probed).
   It never sends cast, stop, block, or load commands.
2. Tap **Audit displays**. Logs show `Audit: display audit opened devices=N` and one
   `Audit: <name>: Idle` (or the current state) per display. The dialog shows a status line,
   **Pause watching** and **Copy log** buttons, `CURRENT STATES` as one card per display (name,
   protocol detail, state pill, title, receiver app, MIME/type URL, notes), an `ACTIVITY LOG`
   text area, and **Close** / **Save log**. With no active cast, each card usually shows the
   `Idle` pill with the receiver app or no meta line. The local proxy token is shown as
   `<token>`; URLs omit query strings and fragments.
3. Tap **Copy log**. A toast says `Display log copied.` and logs show `Audit: display audit log
   copied chars=N`. Paste into any text field: the report matches the saved report (header,
   current states, activity log) and has no query string or raw local proxy token. Copy is
   refused with the checking toast when no snapshots or events exist yet.
4. Cast video to the designated test display only: share/open
   `http://127.0.0.1:8099/media/sample.mp4` (test server + `adb reverse tcp:8099 tcp:8099`,
   proxy mode), select only the test Chromecast, tap **Cast to 1 display**. Open **Audit
   displays**: the playing card shows the `Playing` pill, title `sample.mp4`, receiver app
   `Default Media Receiver`, `video/mp4`, the sanitized proxy URL, and a **Watch stream**
   button. Tap **Watch stream**: an in-app player dialog opens with the stream title
   (`sample.mp4`), device/type subtitle, video area, status, and **Close**. Logs show
   `Audit: stream player opened
   device=<name> type=video/mp4`, `ExoPlayerImpl: Init ...`, and a `Proxy: stream 200 ...`
   request. The phone shows the video frame; the player pause/seek controls work and the
   status updates. Close the preview to return to the audit. Raw stream URLs never appear in
   logs, the copy report, or the saved report.
5. For audio, cast `http://127.0.0.1:8099/media/audio.m4a` (90 s) the same way. The playing
   card shows a **Listen** button; tapping it opens the same player dialog. Image casts and
   web page casts (for example **Test image** or **Web page**) show no preview button.
6. Tap **Pause watching**: status says `Paused. Tap Watch displays to check again.`, button
   becomes **Watch displays**, log `Audit: display audit paused`. Tap **Watch displays**: status
   returns to watching, log `Audit: display audit watching`, and checks resume every 4 s.
7. Tap **Save log**: the Android document picker opens with a default name
   `cast-audit-YYYYMMDD-HHMMSS.txt`. Tap **SAVE**; log `Audit: display audit log saved bytes=N`.
   The saved text has `Cast to All - Display activity log`, `Generated`, `Displays`, the note
   that URLs omit query/fragment and no cookies/tokens are included, `CURRENT STATES`,
   and `ACTIVITY LOG`. Check the file has no `?` query string and no raw local proxy token.
8. Tap **Close**: log `Audit: display audit closed events=N`. Leave the dialog and use **Stop
   casting** in the bottom panel to end the test cast (`Cast: castv2 stop all (N)`,
   `CastV2: stop requested <host>`).
9. Sonos/other audio-only receivers: no physical Sonos, DLNA, or AirPlay receiver was on the
   test LAN. Unit tests cover the Sonos `ZonePlayer` device description with embedded
   MediaRenderer AVTransport control URL, the `Sonos · <model>` label, DLNA GetMediaInfo
   title/MIME parsing, and the audit stream-openability rules. With a real Sonos, expect a
   DLNA row labelled `Sonos · <model>`, regular DLNA cast/control/guard logs, and audit cards
   with the renderer's transport state, title, and **Listen** / **Watch stream** when it
   reports a playable HTTP(S) media URL. Audio-only Google Cast speakers use the same
   `CC1AD845` Default Media Receiver path as Chromecast (untested on audio-only Cast hardware).
   Custom receiver apps (such as YouTube or Netflix), DRM streams, and image/page casts show
   no preview button.
