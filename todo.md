# todo.md — Cast to All

> Keep this list current. Tick items as they are verified (not just written).
> See `agents.md` for constraints and verified API facts; `history.md` for the why.

## Phase 0 — Documentation & Research (done)

- [x] Read the full project brief/support doc.
- [x] Create `agents.md`, `todo.md`, `history.md` and keep them updated.
- [x] Research airkast 0.6.0, Google Cast 23.0.0, media3 1.11.1 API signatures from AARs.
- [x] Record verified API facts and renames in `agents.md`.

## Phase 1 — Project Skeleton & Toolchain (done)

- [x] Gradle Kotlin DSL project (`settings.gradle.kts`, root `build.gradle.kts`, `app/build.gradle.kts`).
- [x] Gradle 9.6.1 wrapper, AGP 9.3.1, Kotlin plugin 2.4.21, JDK 17, `compileSdk 37`, `minSdk 24`,
      `targetSdk 35`.
- [x] `gradle.properties`: AndroidX, non-transitive R, `android.builtInKotlin=false`,
      `android.newDsl=false` (required for KGP 2.4.21 with AGP 9.3.1).
- [x] Dependencies pinned (airkast 0.6.0, media3 1.11.1, Cast SDK 23.0.0, mediarouter 1.9.1,
      OkHttp 4.12.0, coroutines 1.10.2, AppCompat 1.7.1, Material 1.12.0, core-ktx 1.13.1,
      lifecycle 2.10.0, JUnit 4.13.2).
- [x] `local.properties` with SDK path (gitignored); `.gitignore`.

## Phase 2 — Core Implementation (built; device behavior pending verification)

- [x] Manifest ingress filters: `SEND` text/plain, `SEND` video/audio, `VIEW` http/https + media,
      `VIEW` content audio/video; permissions and foreground service types; airkast + media3
      service declaration; Cast `OPTIONS_PROVIDER_CLASS_NAME` meta-data.
- [x] Minimalist black/white theme, pill buttons, dark dialogs and bottom sheet; launcher icons
      (incl. monochrome adaptive icon); vector icons; layouts (`activity_main`,
      `item_candidate`, `item_device`, `sheet_device_picker`).
- [x] `AppLog` ring buffer (500 lines), safe URL/header formatting, Logs dialog with copy/clear.
- [x] `MediaUrlMatcher` / `MediaKind` / `MediaTypes`: URL + MIME detection, titles.
- [x] `SnifferEngine`: hidden WebView, desktop/mobile UA toggle, auto-click play, header capture,
      request/console observation, blob URL flag.
- [x] `LocalHttpProxy`: per-session token (403 otherwise), CORS + OPTIONS preflight, header
      injection, HLS playlist rewrite, Range support, local-file serving, IP-change restart.
- [x] `HlsPlaylistRewriter` + `HttpRange`.
- [x] `CastBackend` interface, `CastManager` (scan coordination, errors).
- [x] `GoogleCastBackend`: CastContext options provider, MediaRouter discovery, CastSession
      load/play/pause/seek/stop, progress callback, receiver status.
- [x] `AirPlayBackend` + `AirPlayPlaybackService` (airkast player in media3 session service),
      discovery flow, connection states, secret/PIN prompt flow, playback controls.
- [x] `DlnaBackend`: SSDP M-SEARCH + MulticastLock, device description parsing, SOAP AVTransport
      control, state/position polling, XML escaping, DIDL-Lite metadata.
- [x] `CastKeepAliveService` foreground service for Google Cast/DLNA playback; notification Stop;
      `CastManager` owns start/stop; AirPlay relies on media3 notification.
- [x] `MainActivity`: share/paste/URL ingress, file picker, candidate list with badges and
      Proxy/Direct toggle, cast flow via `DevicePickerSheet`, AirPlay secret dialog, now-playing
      panel, external-player handoff, logs dialog, clipboard paste, Android 13+ notification
      permission request, onNewIntent handling.
- [x] `CastToAllApp`: process-wide airkast + AirkastPlayer + ReceiverDiscovery + proxy + cast
      manager; process-wide media3 `MediaController` connects to `AirPlayPlaybackService`.

## Phase 3 — Verification

- [x] `./gradlew testDebugUnitTest` — 35 unit tests pass:
      `HlsPlaylistRewriterTest`, `HttpRangeTest`, `MediaUrlMatcherTest`, `DlnaXmlParserTest`,
      `DlnaSoapTest`, `SsdpResponseParserTest`.
- [x] `./gradlew assembleDebug` — `app/build/outputs/apk/debug/app-debug.apk` builds
      (~13.4 MB).
- [x] `./gradlew lintDebug` — 0 errors, 14 warnings (dependency-update notices, `targetSdk 35`
      notice, overdraw, plurals notices; all known/accepted for v1).
- [x] Emulator smoke test on `handheld-phone` AVD (Android 16 / API 36, headless, KVM):
  - [x] Installs, launches to the black/white UI, no crash; startup logs show Cast discovery,
        airkast scan, media3 `AirPlayPlaybackService` ready, DLNA SSDP scan.
  - [x] Share-sheet ingress (`ACTION_SEND text/plain`, cold + warm) adds a direct HLS candidate;
        page URL loads in the hidden WebView sniffer and detects streams from page/player traffic
        (test page detected `big_buck_bunny.mp4` + HLS master + HLS variant, deduped, 3 found).
  - [x] Proxy/Direct toggle works. Proxy verified on-device: OPTIONS -> 204 + CORS headers;
        missing/wrong token -> 403; playlist GET -> 200 rewritten master (5 variants) and variant
        (64 segments) with token-bearing proxy URLs; segment Range `bytes=0-1023` -> 206,
        `Content-Range: bytes 0-1023/1915156`, 1024 bytes; logs show `rewrote HLS playlist`.
  - [x] In-app Logs dialog (monospace, CLEAR/CLOSE/COPY) and device picker sheet render correctly;
        picker shows a clear no-devices hint in the emulator (no real receivers present).
  - [x] Discovery runs only in foreground: stops on Home (no SSDP scan for 16 s).
  - [x] Fixed: "Open" external-player chooser listed Cast to All itself (VIEW filter match); now
        excluded via `Intent.EXTRA_EXCLUDE_COMPONENTS`. Re-verified: chooser skips Cast to All.
  - [ ] Not exercised in emulator: local file picker/`/local` serving, real Cast/AirPlay/DLNA
        connections, keep-alive notification with active cast, AirPlay PIN dialog, seek/play/pause
        controls. These need real hardware.
- [x] **Real-hardware testing on the older Android phone via ADB** — Samsung Galaxy S7 edge
      (SM-G935T, Android 8.0.0 / API 26, arm64, screen override 720x1280 @ 320 dpi, Wi-Fi
      <phone-lan-ip>). App installed as debug APK only (`dev.casttoall.app`). Phone also runs other
      personal services: no settings/data changed except a temporary `stay_on_while_plugged_in`
      during tests (restored to 0) and a temporary test file in Download (deleted, MediaStore
      clean). Other services left untouched and running.
  - [x] Installs, launches to black/white UI, no crash; startup logs show Cast discovery,
        airkast scan, `AirPlayPlaybackService` ready, DLNA SSDP scan.
  - [x] Share-sheet ingress (URL page + local test page via `adb reverse`) -> hidden WebView
        sniffer found 3 streams with headers captured; Mobile/Desktop UA toggle reloads and
        re-sniffs (`switch page mode to desktop, reload`).
  - [x] Device picker discovered two real Chromecasts ("Basement TV", "Test Chromecast");
        only Chromecast rows shown (no AirPlay/DLNA receivers on this LAN).
  - [x] **Google Cast (Test Chromecast / Chromecast HD)** — full flow verified: connect, load
        accepted, Chromecast fetched rewritten HLS playlists + segments through the phone's
        proxy (`stream 200 ... len=5312128` etc.), playing state + position updates (0:03/10:34),
        pause, resume, seek (jumped to 6:09), stop, session ended, notification cleared.
  - [x] **Direct mode** (`Direct` pill) -> Chromecast loaded `https://test-streams.mux.dev/...`
        directly (load accepted) and stop worked.
  - [x] **Local file** -> File picker (DocumentsUI) picked temporary 517 KB test mp4 -> candidate
        "Local file · served over Wi-Fi" -> cast to Test Chromecast -> proxy served
        `local 206 len=517278 start=0 end=517277 mime=video/mp4`, playback on TV; file deleted
        afterwards.
  - [x] **External player handoff** — Open on local file launched the phone's video player;
        Open on HLS candidate launched the external player which played Big Buck Bunny through
        the proxy.
  - [x] **Background casting** — Home keeps cast running, foreground notification
        (id 4201, channel `casting`, "casttoall_test.mp4 / Streaming to Test Chromecast"), STOP
        action expanded and tapped -> `stop requested from notification`, cast ended,
        notification removed.
  - [x] **Proxy**: playlist rewrite + Range verified end-to-end via real Chromecast and
        external player; CORS/preflight/403 verified on emulator + unit tests.
  - [x] **UX fixes found on the phone (rebuilt, reinstalled, re-verified):**
    - Keyboard popped up after share intent and covered the stream list -> `openUrl()` now
      calls `hideKeyboard()`; manifest uses `stateAlwaysHidden|adjustResize`. Verified
      `mInputShown=false` and list visible after share.
    - Stale status after stopping a cast -> MainActivity now sets "Cast stopped." when an
      active cast ends cleanly (guarded by `errors.value` being blank). Verified on phone.
  - [x] **Still unverified on real hardware:** AirPlay discovery/connect/playback + PIN prompt
        (no AirPlay receivers found on this LAN), DLNA playback (no MediaRenderer found; SSDP
        saw 4–5 non-MediaRenderer locations), AirPlay media3 notification/background playback,
        keep-alive notification stop for AirPlay/DLNA, audio-only casting. Needs a compatible
        AirPlay or DLNA TV/renderer on the LAN.
- [x] Rerun after fixes: 35 tests pass, `assembleDebug` OK, lint 0 errors / 14 warnings
      (build12.log).

## Phase 3b — Login / Session Carryover, Test Pages, Public Repo (done)

- [x] Public GitHub repo created: https://github.com/Spuds0588/cast-to-all (MIT, `main`).
      Initial MVP pushed; docs sanitized (no serials, LAN IPs, personal service names).
- [x] Synthetic test pages in `testpages/` (`server.py` + `site/`, generated media gitignored):
      simple MP4 (Range), multi-variant HLS (relative URIs), AES-128 HLS (`EXT-X-KEY`), fMP4 HLS
      (`EXT-X-MAP`), DASH `.mpd`, multi-media, relative URLs, iframe, click-to-play, Referer
      hotlink check, query-token chain, no-CORS HLS, blob/MSE (not castable), login-protected
      VIP page + protected HLS/MP4, `/login` (demo / demo123), `/logout`.
  - [x] Server routes verified with curl: pages 200, Range 206, ACAO on/off, hotlink 403->200,
        token 403->200 with token propagated to child URIs, vip redirect + 403 without cookie,
        login 302 + Set-Cookie, 401 bad login, vip HLS/MP4 200 with cookie.
- [x] **Sign-in / session carryover** implemented:
  - Top-bar Sign in icon -> full-screen sign-in WebView overlay (Cancel / Done, Back navigates
    the overlay, then closes). Shares the CookieManager jar with the hidden sniffer WebView.
  - Done reloads the page in the sniffer; candidates capture `Cookie` (via request headers or
    `CookieManager.getCookie(url)`); logs show `cookie(len=N)` only.
  - Cast/Open merges a fresh `CookieManager` cookie (`freshHeaders`).
  - `LocalHttpProxy.setProfile(headers, host)` + `cookieHost`: `Cookie` sent only to the stream
    URL's host, never to other hosts/CDNs (Referer/Origin/User-Agent still sent upstream).
  - Unit test added: relative child URIs keep query strings (`keepsQueryStringsOnRelativeChildUris`)
    -> 36 tests pass.
- [x] Real-device verification (S7 edge, **Basement TV only**):
  - [x] Login flow on `vip.html`: redirect to `/login` -> Sign in icon -> overlay login with
        demo/demo123 -> Done -> reloaded page detected protected MP4 + HLS master + variant,
        each with `cookie(len=34)`.
  - [x] Protected HLS cast to Basement TV: proxy sent the session cookie upstream; Chromecast
        fetched rewritten master, variant and segment (all 200 from test server), played, stop OK.
  - [x] Sniffer batch (all pages): click-to-play auto-click works; hotlink, token, encrypted,
        fmp4, nocors, multi (Video+HLS+Audio), iframe, relative, dash detected; blob detects
        nothing (expected).
  - [x] Casts to Basement TV: hotlink (Referer injected, 200), token chain (`?token=SECRET123`
        kept on master/variant/segment, 200), AES-128 (playlist + key + segment fetched via
        proxy), nocors (proxy adds CORS, plays).
  - [x] UX: sign-in icon fits the top bar; openUrl already hides the keyboard.
- [x] Camera-on-TV playback confirmation for all synthetic video pages (2026-12-30; 30 s test
      video, two camera frames per cast at ~4 s and ~9 s, logs + `media status` PLAYING):
      simple MP4, HLS, AES-128, fMP4, relative, iframe, multi, click-to-play, hotlink, token,
      nocors, and login-protected VIP HLS + MP4 (overlay login -> Done -> `cookie(len=34)` in
      the proxy profile, protected streams 200). `blob.html`: no candidates (expected).
  - [x] AES-128 first failed on the TV (receiver IDLE error 4): `enc.key` was 18 bytes. Fixed
        `server.py` to a 16-byte key (`casttoalldemokey`), regenerated media -> plays.
  - [x] DASH `.mpd`: manifest sniffed + fetched 200, load accepted, then receiver IDLE error 4
        (TV shows the cast error icon). Chromecast Default Media Receiver does not play
        MPEG-DASH; recorded as a limitation in README. Error-idle maps to IDLE in
        `updateFromMediaStatus`, so the panel shows "Connected"; a clear unsupported message
        is a follow-up.
- [x] Rerun: 36 tests pass, `assembleDebug` OK, lint 0 errors / 14 warnings (build14.log).

## Phase 3c — Audio casting (done)

- [x] Audio candidates show the white headphones icon on a black square (new `ic_audio.xml`,
      `bg_audio_icon.xml`, `candidateIcon` in the candidate card; visible for `MediaKind.AUDIO`).
- [x] On-device audio artwork: `util/AudioArtwork` renders a 640x640 PNG (black background, white
      headphones icon from the vector drawable), cached once per process. No bundled image files.
- [x] Proxy route `GET/HEAD /<token>/art` serves the PNG (token required, CORS headers,
      `Cache-Control: public, max-age=86400`, debug log `served audio artwork len=N`).
      `LocalHttpProxy.Session.artworkUrl` exposes it.
- [x] `CastMedia.artworkUrl` + `isAudio`; `MainActivity.resolveForCast` passes the proxy art URL
      for local and proxied audio, and starts the proxy for Direct audio only to host the art.
- [x] Receivers:
  - Google Cast: `MediaMetadata` title + `WebImage(artUrl)` for audio loads (music metadata).
  - AirPlay: media3 `MediaMetadata.Builder().setArtworkData(png)` + `setArtworkUri` (airkast
    sends `metadata.artworkData` bytes as AirPlay artwork); needs `@OptIn(UnstableApi::class)`.
  - DLNA: `DlnaSoap.didlLite(..., artworkUrl)` adds `<upnp:albumArtURI>`; passed through
    `setAvTransportUri`. Unit test added (`didlLiteIncludesEscapedAlbumArtWhenGiven`).
- [x] Test pages: `audio.html` (M4A + MP3), `audio-hls.html` (AAC audio-only HLS), protected
      `/vip/audio.m4a` added to `vip.html`; server generates `audio.mp3` + `hls/audio/`.
      Curl: pages/media 200, `/vip/audio.m4a` 403 without cookie and 200 with login cookie.
- [x] Real-device verification (S7 edge, **Basement TV only**):
  - `audio.html`: two Audio candidates (`audio.m4a`, `audio.mp3`) with the headphones icon.
  - `audio.m4a` via Proxy cast to Basement TV: load accepted, playing (0:06/0:08), Chromecast
    fetched `/art` twice (`served audio artwork len=10403`), streamed `audio/mp4` 206, stop OK.
  - `audio-hls.html`: HLS candidate, cast via Proxy: playlist rewritten, all 5 audio-only
    segments fetched by the Chromecast, playing (0:06/0:08), stop OK.
  - Local MP3 (`cast-to-all-audio.mp3` via MediaStore content URI with read grant): Audio
    candidate with icon and real title, cast to Basement TV: artwork fetched twice, proxy served
    `local 206 len=96906 mime=audio/mpeg`, playing (0:02/0:08), stop OK.
- [x] Camera-on-TV verification (camera pointed at Basement TV; only Basement TV cast to):
      test media lengthened to 30 s video / 90 s audio so casts stay on screen for review.
  - M4A via Proxy (90 s): headphones artwork on black visible from t=1 s through t=75 s; idle
    TV shows Chromecast Backdrop.
  - MP3 via Proxy: artwork at 2, 8, 16 s. Local MP3: artwork at 3 s.
  - Audio-only HLS: artwork fetched by receiver and status reaches PLAYING, but TV stays black
    (Default Media Receiver treats HLS as video and ignores metadata artwork). Video HLS still
    displays fullscreen with artwork metadata attached.
  - Added `media status state=... idle=... pos=... dur=...` debug log in GoogleCastBackend
    (5=LOADING, 4=BUFFERING, 2=PLAYING).
  - Harness lesson: delete `/sdcard/ui.xml` before `uiautomator dump`; dumps can fail during a
    playing cast and leave a stale sheet dump behind.
- [x] Rerun: 37 tests pass, `assembleDebug` OK, lint 0 errors / 17 warnings (build16.log, build17).

## Phase 4 — Release & Public Repo (in progress)

- [x] MIT `LICENSE` and `README.md` (with test pages + sign-in docs).
- [x] Public GitHub repo with source pushed (`Spuds0588/cast-to-all`).
- [ ] Release signing config (keystore, not committed), `assembleRelease`, shrink/ProGuard rules
      verification, versionName/versionCode.
- [ ] Attach release APK to a GitHub Release, tag `v0.1.0`.

## Phase 5 — Page cast (slides PNG), live screen share + audio-only HLS icon wrapper (done)

- [x] **Cast a web page (slides only, Session 13–14)**: top-bar `Cast page` opens a fullscreen
      landscape preview overlay (`pageCastOverlay`, preview WebView, `pageCastBar` with title +
      Cancel/Stop + Cast). Cast → `DevicePickerSheet` ("Page · <host>"). Page cast is
      Chromecast only; picking AirPlay/DLNA shows a hint pointing to Share screen. The
      page-cast video mode, `Slides`/`Video` toggle, `castHeartbeat` view, `PageCastEncoder`
      and `PageCastService` were removed in Session 14.
- [x] **Page slides (PNG images, Chromecast only, Session 13)**: no MediaProjection consent;
      `MainActivity` snapshots the window with `PixelCopy` (API 26+, `View.draw` fallback)
      every 500 ms; `PageSnapshotGate` accepts a frame that differs by > 0.1% of pixels once
      settled (or after 3 changing polls); PNG encoded off the main thread;
      `PageCastController.publishImage()` stores it in `ImageCastChannel` and loads
      `/<token>/img/<id>/<gen>.png` as `image/png` with `MediaInfo.STREAM_TYPE_NONE` and no
      metadata. Proxy serves only the newest generation (`Cache-Control: no-store`).
- [x] **Live screen share (whole screen + audio, ≥27 fps, Session 14)**: top-bar `Share screen`
      → `DevicePickerSheet` ("Screen share") → `RECORD_AUDIO` permission → MediaProjection
      consent → `ScreenShareController` + `ScreenShareService` (foreground service on all API
      levels, `mediaProjection|microphone` types, notification 4202 with Stop action; keeps
      sharing while the user is in other apps). Logs tag `ScreenShare`.
      - Capture: full display `VirtualDisplay` (AUTO_MIRROR) → `screenshare/MirrorRenderer`:
        EGL/GLES2 `SurfaceTexture` → external texture → full-screen quad → encoder input
        surface, redrawn at 30 fps so the latest frame repeats even on a static screen. Pure
        `live/LiveEncoder` (H.264 Surface, 3 Mbps, 30 fps hint, IDR requested 120 ms before
        each 2 s grid) → `live/LiveSegmenter` (2 s keyframe-bounded retimed segments, video +
        ADTS AAC frames; pending audio muxed into the next segment; log adds `fps=` and
        `audio=`) → `TsMuxer` → `LiveHlsChannel` → `LocalHttpProxy` `/<token>/live/<id>/...`.
      - Audio: `live/AudioCapture` (`RECORD_AUDIO`): API 29+ `AudioPlaybackCapture`
        (USAGE_MEDIA/GAME/UNKNOWN, stereo 44.1 kHz, 128 kbps) captures device playback;
        Android 8–9 has no playback-capture API → microphone (mono 44.1 kHz). `live/AacEncoder`
        (AAC-LC) wraps raw AAC access units in ADTS with `Adts.frame(rawAac, sampleRate,
        channels)`.
      - Playlist/smoothness rules are the live HLS rules below (3 segments before the first
        playlist, hide newest in first response, rolling 16 segments, fixed 2.000 s EXTINF,
        continuous PTS). In-app Stop casting, cast notification Stop and screen-share
        notification Stop all end capture + cast.
- [x] **Live playlist specifics** (Chromecast Default Media Receiver now uses Shaka, which anchors
      its live edge on the newest segment of the first playlist it parses): wait for 3 segments
      before the first playlist, hide the newest segment in that first response, list all
      available segments afterwards; rolling window of 16 segments; `#EXT-X-TARGETDURATION` =
      ceil(max EXTINF) + 1 (min 3); fixed 2.000 s `EXTINF` with continuous TS PTS (frames retimed
      to the segment slot, no dropped frames); 90 kHz PTS conversion `µs * 9 / 100`.
- [x] **Page-only capture (page slides)**: while casting, `pageCastBar` and the system bars
      are hidden (re-hidden every 750 ms and on focus), so the page fills the captured 1280x720
      display.
- [x] **Clean stop (page slides)**: Back (or Stop in the Cast notification) while casting stops
      the page cast **and** the cast session; logs show `page cast stopped`, `image channel
      removed id=... gen=N`, `session ended error=2161`, `page preview closed`; overlay closes,
      main screen returns to portrait, notification count 0. (Screen share stop: `screen share
      stopped`, `audio capture stopped`, `mirror renderer stopped frames=N`, `segmenter
      finished ... dropped=0 audioFrames=... droppedAudio=0`, `live channel removed`.)
- [x] **Audio-only HLS icon wrapper**: proxy detects audio-only masters (`CODECS` all audio) and
      media playlists (`.aac` segment URL or TS probe via `Adts.fromTsSegment`), rejects
      KEY/MAP/BYTERANGE/DISCONTINUITY; wrapped playlist segments point at `/<token>/wraps?u=..&d=..&k=..`;
      `handleWrappedSegment` fetches the source, extracts ADTS AAC, encodes still icon frames
      (`IconVideo`: black + 360px white `ic_audio`, 1280x720 H.264, 5 fps, cached per frame
      count), muxes audio + video with `TsMuxer`, chains PTS per playlist key via `wrapPts`.
- [x] Unit tests for `TsMuxer`, `H264AnnexB`, `Adts` (incl. `Adts.frame` ADTS builder),
      `AudioHlsWrapper`, `LiveSegmenter` (video retiming + audio buckets), `PageSnapshotGate`,
      `ImageCastChannel` (75 total).
- [x] **Page cast smoothness fix (Session 12, logs only, camera off):** 7.7 min run, 234
      segments, fixed 2.000 s EXTINF, ~26 fps, no dropped frames, 0 warnings; receiver progress
      stayed rate=1.0 PLAYING for 459 of 461 s (1.00x position advance) with no rate-0 freezes;
      during cast the WebView fills `[0,2][1280,720]` (no preview bar, no status bar); clean
      stop with error=2161 and portrait main screen.
- [x] **Slide cast verification (Session 13, logs only, camera off):** `slides.html` on Basement
      TV: `slide cast requested`, `image channel created`, `slide sent gen=1 bytes=19907`,
      `load media mime=image/png image=true`, `image served ... gen=1` twice, `load accepted by
      receiver`, media status `state=5` → `state=3` (PAUSED, still image shown) `pos=0 dur=0`.
      Next/Next/Next/Previous → `slide sent gen=2..5` ~0.5–1 s after each tap (20–26 KB PNGs),
      each fetched twice and load-accepted; no sends while the page was static; 0 warnings,
      0 image misses. UI during cast: WebView `[0,0][1280,720]` (bar and status bar hidden).
      Back: `page cast stopped`, `image channel removed id=... gen=5`, `session ended
      error=2161`, `page preview closed`, portrait 0, status "Page cast stopped.", 0 active
      notifications. (The video smoke test from Session 13 was removed with video mode in
      Session 14.) TV picture not viewed.
- [x] **Page cast video mode removed (Session 14):** `PageCastMode`, Slides/Video toggle,
      `castHeartbeat`, `PageCastEncoder`, `PageCastService` and the video branch of
      `PageCastController` are gone; page cast is slides only. Regression check on Basement TV
      (logs only): `slides.html` gen=1 19907 B served twice, state 5→3; Next gen=2 23635 B
      served twice, load accepted, state 3; Back → `page cast stopped`, image channel removed,
      `page preview closed`, `session ended error=2161`, overlay WebView full 1280x720, portrait
      main screen, 0 notifications.
- [x] **Live screen share verification (Session 14, S7 edge API 26, Basement TV only, logs
      only, camera off):** flow logs `screen share requested 720x1280 dpi=320`, `encoder started
      ... bitrate=3000000 fps=30`, `mirror renderer started 720x1280 fps=30`, `audio capture
      started mode=microphone sampleRate=44100 channels=1 bitrate=128000`, `screen share
      started`; ~2 min across Chrome slideshow (moving), launcher (static) and app switch: 63
      segments, frames 61–78 (`fps=30..39`, none under 27), audio 76–97 frames per 2 s, 63 live
      segment fetches, 0 misses/warnings, 130 progress samples at rate 1.0 state 2 (last pos
      118.6 s; only 6 rate-0 samples at startup). ScreenShareService notification STOP and
      in-app Stop casting both end cleanly (`stop requested from notification` / `cast session
      ended; stopping screen share`, `screen share stopped`, `stop casting`, `session ended
      error=2161`, `audio capture stopped`, `mirror renderer stopped frames=...`, `segmenter
      finished ... dropped=0 audioFrames=... droppedAudio=0`, `live channel removed`, 0 app
      notifications, Emby pid alive). Before `MirrorRenderer` static screens dropped to 1–17 fps
      and the receiver froze (`state=2 rate=0.0`) — fixed by the EGL re-draw.
- [x] **Real-device verification (S7 edge, Basement TV only, camera + logs):**
  - Page cast of `slideshow.html`: preview overlay landscape (1280x720), consent dialog, TV
    showed the captured page with the clock advancing over 60+ s (camera frames 16:22:13 →
    16:22:36; earlier run 16:18:17 → 16:18:40), receiver fetched every live segment
    continuously (44+ fetches in one run, 0 segment misses), state=2 PLAYING.
  - Stop in overlay: `page cast stopped`, `session ended error=2161`, `live channel removed`,
    `page preview closed`; TV returned to its home screen; portrait main screen with status
    "Page cast stopped."; Cast disconnected; notification cleared; Emby process untouched.
  - Audio wrapper on `audio-hls.html`: `audioOnly=true`, `wrapped audio HLS playlist`,
    `wrapped audio segment audioFrames=86-87 videoFrames=10-11`; Chromecast fetched all
    segments; camera showed white headphones icon on black at 12 s, 26 s and 46 s; position
    reached 80.8 s of 90.0 s then media ended IDLE; UI "Cast stopped.".
- [x] **Live audio-only HLS wrapper (NPR)**: logs-only check (camera off): fixed segments
      that start with ID3v2 tags before ADTS (`Adts.skipId3v2`); wrapped master + live
      `chunks.m3u8`, wrapped each new live chunk (`audioFrames=141 videoFrames=31 dur=6016ms
      sr=24000`), PLAYING `dur=-1` `pos=6071`, clean stop (`session ended error=2161`). TV
      picture not visually confirmed (no camera); same wrapper was camera-verified on local
      audio-only HLS.
- [x] **Real web page check (Session 15, logs + served PNGs viewed):** example.com,
      Wikipedia `Screen_mirroring`, Hacker News, GitHub repo, BBC News and timeanddate loaded in
      the sniffer/preview and cast to Basement TV as 1280x720 PNGs (79–757 KB; `slide sent
      gen=1`, image served twice, state 5→3; viewed PNGs matched the phone page). Scrolling
      Wikipedia while casting sent gen=2..4 and the TV image followed. Back stop clean for each
      (0 notifications, portrait). No page failed to load; animations/video still belong to
      Share screen; timeanddate's ad video appeared as a stream candidate (sniffer noise).
- [x] **Screen-share auto-rotation (Session 15):** `DisplayManager.DisplayListener` on the
      default display compares even-rounded `getRealMetrics()` size with the stream frame;
      on change `ScreenShareController.reconfigure()` restarts the pipeline in the same cast
      session: stops old audio/renderer/segmenter/encoder, new live channel + encoder +
      `MirrorRenderer` at the new size, `virtualDisplay.resize(w,h,dpi)` + `setSurface`,
      restarts audio, `castManager.cast` new URL (session reused, replace LOAD), removes the
      old channel; watchdog paused during the restart; `pendingDims` handles a rotation during
      the restart. Verified on Basement TV via frames decoded from the proxy TS: 720x1280 full
      screen → rotate → 1280x720 full screen (`display changed 720x1280 -> 1280x720; restarting
      stream`, `Cast: reusing connected session`, `load accepted`, PLAYING rate 1.0, segments
      fps 32–40, audio 78–96) → rotate back → 720x1280 full screen (fps 32–36); in-app Stop
      clean (`live channel removed`, 0 notifications, Emby alive). TV shows a pause of about
      10 s per rotation while the fresh channel primes (3 segments) and the receiver reloads.
      No rotate button: apps cannot rotate other apps' screens; if the phone display stays
      portrait the stream stays portrait.
- [ ] Not verified: TV picture and audio by ear for slide cast and screen share (logs only,
      camera off); slide cast over AirPlay/DLNA (Chromecast only); screen share over
      AirPlay/DLNA; `AudioPlaybackCapture` on Android 10+ hardware (test phone is API 26,
      microphone path only), including its restart on rotation; TV audio decode beyond TS
      audio-frame counts + unit tests; screen share runs longer than ~2 min.
- [ ] Not supported yet: presenting a local or bare PDF file — the preview is an Android WebView,
      which does not render PDFs; slide decks / PDFs must be shown by a web page (web viewer).

## Phase 28 — Release v1.1.0 (done, Session 42)

- [x] **Version bump:** `versionName` 1.1.0, `versionCode` 2; signed release APK 15.0 MB
      (14,992,973 bytes, same release cert as v1.0.0, SHA-256 `e20c9feb...`).
- [x] **Docs/site:** README, USER_GUIDE, `docs/index.html` (JSON-LD version/date/size/URLs,
      hero and CTA), `docs/llms.txt`, `docs/sitemap.xml` lastmod updated to v1.1.0.
- [x] **Checks:** `./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease` passes
      (143 unit tests, 0 failures; lint 0 errors).
- [x] **Device:** published v1.1.0 APK installed as an upgrade over v1.0.0 on the S7 edge;
      `versionName=1.1.0`, `versionCode=2`, home screen shown, no update banner.
- [x] **Release:** commit `e5b5af6` pushed to `main`; tag `v1.1.0`; GitHub release
      `Cast to All v1.1.0` with asset `cast-to-all-v1.1.0.apk`; `/releases/latest` returns
      `v1.1.0`; asset SHA-256 matches local APK; release page, asset URL, and home page
      return 200.
- [ ] **Not verified:** in-app update banner on an older installed build against the v1.1.0
      release (12 h check throttle not reset; version compare/parser covered by unit tests).

## Phase 27 — Shared video link resolver: YouTube and 9 more providers (done; Reddit blocked on test network, Session 41)

- [x] **Link parser:** `resolver/VideoLinkParser.kt` recognizes public video links for YouTube
      (watch, `youtu.be`, Shorts, `/live/`, embed, `youtube-nocookie`), Vimeo, Dailymotion
      (`dailymotion.com/video`, `dai.ly`), Twitch (clips, VOD, live channels), TikTok (video
      and short links), Facebook (`watch`, `videos`, `reel`, `video.php`, `fb.watch`),
      Instagram (`reel`/`reels`, `p`, `tv`), X/Twitter status links, Reddit comments/`redd.it`,
      and Streamable; short links expand with an HTTP redirect.
- [x] **Provider parsers and resolver:** `resolver/ProviderParsers.kt` and
      `resolver/VideoLinkResolver.kt` (OkHttp). YouTube uses client chain
      `IOS_PRODUCER` -> `IOS` -> `VISIONOS` -> `ANDROID_VR` and picks HLS then muxed MP4.
      Vimeo reads `/config` (progressive then clear HLS), rejects DRM-only configs as `drm`,
      and falls back to `window.playerConfig` on the player page when `/config` fails. TikTok
      uses page cookies in a memory cookie jar; Instagram uses a warmed mobile Safari UA and
      captioned embed; Dailymotion returns HLS with `proxied = false` so **Direct** is default;
      X falls back to `api.fxtwitter.com`; Streamable fixes doubled `https:` URLs; Reddit has
      JSON/HTML/embed fallbacks with oEmbed title; Facebook expands `fb.watch` and `/share/`
      links with the mobile Safari UA and reads the canonical video/reel URL from share pages
      (`parseFacebookCanonicalUrl`), and non-embeddable share videos fall back to the sniffer;
      `cleanTitle` decodes double-escaped and numeric HTML entities.
- [x] **Ingress and UI:** supported links are resolved before the stream picker opens;
      lookups cancel on new link/back. `ResolveResult.Found` opens Cast options with the
      resolved title and proxy setting. Failures show `status_link_unavailable` for YouTube,
      Reddit, and Vimeo DRM; other sites fall back to the sniffer. Strings
      `status_looking_up_video` and `status_link_unavailable` added. Logs under `Resolver`
      include provider, client/kind, title length, and failure reason only (no URLs or ids).
- [x] **Tests:** `VideoLinkParserTest` (10 tests) and `ProviderParsersTest` (18 tests);
      `./gradlew testDebugUnitTest lintDebug assembleRelease` passes (143 unit tests total).
- [x] **Device checks (S7 edge, release build; Basement TV):** YouTube `dQw4w9WgXcQ`,
      `M7FIvfx5J10`, and Shorts resolved; `dQw4w9WgXcQ` cast via proxy reached PLAYING; invalid
      YouTube id showed the unavailable message. Clear Vimeo `1236621193` resolved
      `Ibuka, Justice` and cast via proxy reached PLAYING; DRM-only `76979871` showed the
      unavailable message. Dailymotion `x84sh87` resolved HLS and played Direct;
      embed-restricted `x8epsb4` fell back to the sniffer. TikTok resolved and cast via proxy
      reached PLAYING with cookies. Twitch clip, Facebook videos/reels/`fb.watch`/`share/r`,
      Instagram reel, X, and Streamable resolved and cast via proxy reached PLAYING; the
      Bob Ross `share/v` video (not embeddable) fell back to the sniffer and its MP4 cast
      reached PLAYING. All test casts reached PLAYING on Basement TV and stopped cleanly;
      phone test files removed. Reddit returned HTTP 403 and showed the unavailable message.
- [ ] **Not verified:** live Reddit resolution/playback (HTTP 403 from the test network);
      Twitch live/VOD playback; Vimeo embed-restricted links (`35572051`); Facebook share
      videos that need the sniffer fallback for clean resolution; multi-display, AirPlay, and
      DLNA casts of resolved links.
- [x] **Docs:** README, USER_GUIDE, testpages README, `docs/index.html` (meta, JSON-LD,
      feature/HowTo copy, 11 FAQ items with visible == JSON-LD), `docs/llms.txt`, agents.md
      3aa + module tags, todo.md, history.md.

## Phase 26 — Videos source and auto-play video gallery (done; TV playback not re-verified, Session 39)

- [x] **Videos source:** new **Videos** card (`sourceVideosRow`) with
      `OpenMultipleDocuments("video/*")`; one video opens normal local cast options, two or more
      open cast options titled `Gallery · N videos` with `Auto-play gallery · plays in order ·
      Chromecast only`.
- [x] **Share ingress:** manifest `ACTION_SEND_MULTIPLE` `video/*` filter; `handleIntent` routes
      multi-video shares to the video gallery cast options and keeps image shares in the image
      gallery; single-video SEND/VIEW stays on the local-file path.
- [x] **Auto-play gallery:** `VideoGalleryCastController` (app-wide) casts local videos to
      Chromecast displays through `CastManager.castMany`; adds `finished` (Chromecast
      `idleReason FINISHED`) to `CastV2State`/`ActiveCast`; waits for every display to finish,
      loads the next video, and wraps after the last; drops displays that stop or are replaced;
      stops with a message on a playback error or when no displays remain; keeps running in the
      background and ends when the cast stops.
- [x] **Tests:** `VideoGalleryLogicTest` (finish gating, transition grace, replaced/gone
      displays, error, key/match, played states).
- [x] **Device checks (S7 edge, release build):** Videos card on the home screen; 2-video picker
      gallery cast options (`Gallery · 2 videos`); single-video picker cast options;
      `SEND_MULTIPLE video/mp4` activity resolution; a cast attempt to Basement TV reached the
      gallery controller and showed the failure message after `ENETUNREACH`; phone test files
      removed.
- [ ] **Not verified:** TV playback and automatic next-video advance on a Chromecast (cast
      connection to Basement TV failed with network unreachable); multi-display advance;
      background advance; AirPlay/DLNA rejection on a real device; ACTION_SEND_MULTIPLE from
      another app's share sheet; starting a gallery while another cast is active.
- [x] **Docs:** README, USER_GUIDE, testpages README, `docs/index.html` (FAQ parity),
      `docs/llms.txt`, `docs/screenshot-home.png`, agents.md 3z, todo.md, history.md.

## Phase 25 — PowerPoint slides, images source and gallery (done; TV cast not re-verified, Session 38)

- [x] **Built-in PowerPoint rendering:** `PptxParser`/`PptxRenderer` for `.pptx`, `.ppsx`,
      `.pptm` (ZIP + DOM, no new dependency): text/bullets, layout/master placeholders and
      `lstStyle` inheritance, theme colors with tint/shade, solid/gradient fills, pictures with
      crop, tables, lines, shapes, groups; `PptxParserTest` passes. Legacy `.ppt` not supported.
- [x] **Slides / PDF picker and ingress:** PowerPoint MIMEs added to the picker, manifest
      SEND/VIEW filters, share/VIEW handling; preview uses the existing landscape overlay; swipe
      wraps around.
- [x] **Images source:** new **Images** card and multi-select image picker; single-image
      preview titled by file name; single-image SEND/VIEW and ACTION_SEND_MULTIPLE gallery
      ingress.
- [x] **Gallery:** `Gallery · N images` title, swipe/wrap, EXIF rotation and 1600 px downsample,
      skip on decode failure; **Auto-play off/on** button (5 s interval, resets on swipe, pauses
      in background, hidden while casting).
- [x] **Device checks (S7 edge, release build):** synthetic 5-slide deck preview/swipe, picker
      filter, single-image VIEW and SEND, 3-image picker gallery, swipe, auto-play on/off and
      5 s advance, logs; phone test files removed.
- [ ] **Not verified:** casting PowerPoint slides or the image gallery to a TV (cast attempt to
      Basement TV failed with network unreachable); ACTION_SEND_MULTIPLE from another app's
      share sheet; `.ppsx`/`.pptm` on device; AirPlay/DLNA (these sources are Chromecast only).
- [x] **Docs:** README, USER_GUIDE, testpages README, `docs/index.html` (FAQ parity),
      `docs/llms.txt`, `docs/screenshot-home.png`, agents.md 3y, todo.md, history.md.

## Phase 24 — README rewrite and user guide (done, Session 37)

- [x] **README rewritten as a product page:** short pitch, "Why Cast to All" benefits, source
      table, three-step quick start, requirements, download/release links, guide link, project
      status note, short credits/license; detailed feature lists, usage steps and limitations
      removed.
- [x] **`USER_GUIDE.md` added:** full user guide and reference manual (sources, casting and
      playback, Check network reference, usage steps, known limitations, build from source,
      synthetic test pages, roadmap, project layout, third-party components, license), moved
      from the old README with links updated.
- [x] **Links:** `docs/index.html` CTA and footer link the user guide; `docs/llms.txt` lists it;
      `branding/README.md` attribution line names `USER_GUIDE.md`; agents.md section 3x added.

## Phase 23 — GitHub Pages home page (done, Session 35)

- [x] **Static site:** `docs/index.html`, `docs/styles.css`, `docs/404.html`, `docs/.nojekyll`;
      black/white minimalist layout with header, hero + CSS phone mock-up of the eight source
      cards, at-a-glance facts, six feature cards, a Check network power-tools section, six
      "Who it's for" audiences, three-step HowTo, download CTA, nine visible FAQ items and
      footer. No JavaScript, external fonts, analytics or trackers.
- [x] **Assets:** white `docs/logo.svg`, `favicon.svg`/`favicon.ico`, `apple-touch-icon.png`,
      `icon-192.png`/`icon-512.png`, `site.webmanifest`, `screenshot-home.png` (real v1.0.0
      home screen, status bar cropped), and `og-image.png` (1200x630 social card).
- [x] **SEO/AEO:** title/description, canonical, Open Graph/Twitter meta, `robots.txt`,
      `sitemap.xml`, `llms.txt`, and JSON-LD `@graph` (WebSite, Organization, WebPage,
      SoftwareApplication, HowTo, FAQPage) whose FAQ text matches the visible FAQ.
- [x] **Local checks:** JSON-LD parses; FAQ JSON-LD equals visible HTML (9 items); local
      assets 200 and missing path 404; local preview at 1440 px and 390 px has no console
      errors and no horizontal overflow; APK and release links return 200.
- [x] **Published:** GitHub Pages serves `main` `/docs` at
      <https://spuds0588.github.io/cast-to-all/>; repository homepage points there. Live
      checks: page and all assets return 200 with correct content types, HTTP redirects to
      HTTPS, missing path returns 404 with the custom page, live JSON-LD parses and FAQ text
      matches visible HTML, and download/install/license/screenshot links return 200.
- [x] **Check network power tools (Session 36):** nav **Network tools** link and
      `#network-tools` section with four cards (Find and map displays; Test and warn across
      the room; Stop or block one display or all; Read-only display audit) and a
      safety/verification note; feature card 6 and audience 05 updated for white-hat testers;
      nine FAQ items with visible HTML equal to JSON-LD; meta/OG/Twitter and JSON-LD
      descriptions (157 chars) and `featureList` (11 items) expanded; `llms.txt` lists every
      power tool. Local checks: JSON-LD parses, 9 FAQ items match, anchors/local refs OK,
      preview at 1440 px (2 columns) and 390 px (1 column) with no horizontal overflow or
      console errors. Published in `73c34a8`; Pages build `built`; live checks: home,
      `styles.css` and `llms.txt` return 200, `#network-tools` present, live JSON-LD parses,
      9 FAQ items match visible HTML.

## Phase 22 — Camera setup/layout, SMB shares, update banner, home/footer, release v1 (Session 34)

- [x] **Camera setup step:** new `WizardStep.CAMERA` with live Camera2 preview (`CameraPreview`,
      `TextureView`), camera picker (Back/Front/Camera N), Horizontal (1280x720) / Vertical
      (720x1280) layout picker, and **Choose displays**; selected camera/layout shown on Cast
      options; encoder/renderer use the selected layout. Aspect-fit preview matrix prevents
      stretching/squish. Tests in `CameraGeometryTest`.
- [x] **SMB / network shares:** `smb/SmbMediaManager.kt` (smbj 0.15.0), `SmbUri` parser,
      in-memory registry, `LocalHttpProxy /<token>/smb/<id>` Range streaming,
      `dialog_smb_browse.xml` / `item_smb_entry.xml`, **Network share** button under Video/Audio
      URL bar, `smb://` paste auto-fill, intent filtering; credentials never logged/URLs; token
      redaction extended to `smb`. `SmbUriTest`.
- [x] **Home/footer/network page:** centered enlarged source icons (54dp, card minHeight
      146dp); grey footer text replaced by white **Source on GitHub** link; **All displays**
      card moved to the bottom of **Check network**, after **Scan again**.
- [x] **Update checker/banner:** `update/UpdateChecker.kt` + `GitHubReleaseParser` +
      `UpdateVersion`; checks latest GitHub release at most every 12 h, shows version banner
      with **Get update** / **Dismiss**, remembers dismissed/handled tag in SharedPreferences
      `update_check`. `UpdateCheckerTest`.
- [x] **Release v1:** versionName 1.0.0 / versionCode 1, BuildConfig enabled, release signing
      via gitignored `keystore.properties` (debug fallback), `.gitignore` updated; local
      keystore created outside repo; signed release APK 15 MB verified (v2 cert `Cast to All`).
- [x] **Checks:** 108 unit tests / 0 failures / 0 errors; `assembleDebug`, `lintDebug`,
      `assembleRelease` all BUILD SUCCESSFUL; lint 0 errors / 40 warnings.
- [x] **Verified on S7 edge (Session 34; only Basement TV cast to; Guest Room TV never
      selected):** home icons/footer, network card at bottom, camera preview Back/Front and
      Horizontal/Vertical, Vertical camera cast (`encoder started 720x1280 layout=vertical`,
      Basement TV `PLAYING`), local Impacket SMB2 share browsing + MP4 video cast (`Proxy: smb
      206 ...`, `PLAYING`) and pasted `smb://` audio cast (`audio.mp3`, `Proxy: smb 206 ...`,
      `PLAYING`).
- [x] **Verified update banner against live v1.0.0 release (debug `versionName` temporarily
      0.9.0, then restored):** banner `Version 1.0.0 is available on GitHub.` with Get update /
      Dismiss; Dismiss stored `dismissed_tag=v1.0.0` and stayed hidden after forcing the check
      due; Get update stored `handled_tag=v1.0.0` and opened the v1.0.0 APK URL in Chrome, with
      banner hidden after return. Published `cast-to-all-v1.0.0.apk` installed and launched
      (`versionName=1.0.0`).
- [x] **Release:** commit `dfb7dea` pushed to `main`; tag `v1.0.0`; GitHub release `Cast to All
      v1.0.0` with asset `cast-to-all-v1.0.0.apk` (14,915,425 bytes).
- [ ] **Not verified:** handled-tag hiding after a second successful device check (unit-tested;
      forced-due relaunch hit temporary phone network loss); real NAS/router SMB shares, guest
      login, SMB3 encryption, SMB on AirPlay/DLNA; portrait camera in Horizontal layout on TV,
      front mirroring, multi-display camera.

## Phase 21 — Two-column home, card audit UI, copy log + stream preview (done, Session 33)

- [x] **Home (`activity_main.xml`, `item_source_card.xml`, `MainActivity`):** replaced the
      single-column list row (`item_source_row.xml` deleted) with a two-column grid of source
      cards in `sourceRowsContainer` (two weight-1 cards per horizontal row, 5 dp inner
      margins, 10 dp row gap, `minHeight 138dp`, `bg_card`). Kept all eight source IDs; shortened
      titles/descriptions (**Video**, **Audio**, **Web page**, **Slides / PDF**, **Local file**,
      **Share screen**, **Camera**, **Check network**) and subheading "Pick a source."
- [x] **Audit cards (`dialog_display_audit.xml`, `item_audit_display.xml`, `bg_pill_white` / `bg_pill_outline`, strings):** status line, Watch/Pause and **Copy log** buttons, single
      scroll area with `CURRENT STATES` cards (one per display: name, detail, state pill, title,
      sanitized meta, **Watch stream** / **Listen**) and text-only selectable `ACTIVITY LOG`.
      `auditCards` map updates cards in place so 4 s polls keep scroll and log selection stable;
      cards rebuild only when the device list changes.
- [x] **Copy log:** `copyDisplayAuditLog()` puts the same sanitized report as Save log on
      `ClipboardManager`, shows `Display log copied.`, logs `Audit: display audit log copied
      chars=N`, and refuses with the checking toast when there are no snapshots/events.
- [x] **Stream preview model/rules:** `DisplayAuditSnapshot.playableUrl` (in-memory only, never
      in signature/summary/report), `openableStreamUrl()`, `isAudioStream()`,
      `AuditFormat.isHttpUrl`. Only active HTTP(S) video/audio streams open (skips images,
      idle/error/unknown, non-HTTP). Raw Chromecast `contentId` and DLNA `CurrentURI` feed it;
      `DlnaSoapParser.mimeType` reads `protocolInfo` MIME.
- [x] **Player:** added media3-exoplayer/-hls/-dash/-ui 1.11.1; `dialog_stream_player.xml` with
      `PlayerView`; ExoPlayer plays HLS, DASH, or progressive streams with play/pause/seek;
      status line; logs device/type/error code only; pauses in `onStop`; releases on dismiss/
      destroy. No new permissions.
- [x] **Checks:** 101 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 32 warnings.
- [x] **Verified on S7 edge (debug APK, Session 33; Basement TV only; Guest Room TV never
      selected/cast to/touched):** viewed two-column home cards and the audit card UI; Copy log
      toast `Display log copied.` and logcat `display audit log copied chars=414`; cast
      `sample.mp4` via proxy to Basement TV (`PLAYING`), audit showed `Playing` card with title,
      MIME/URL (token redacted), and **Watch stream**; tapping opened the player dialog showing
      the video frame and `Playing`, logs `stream player opened device=Basement TV
      type=video/mp4` + `ExoPlayerImpl: Init ... AndroidXMedia3/1.11.1` + `Proxy: stream 200`;
      cleanup restored settings, removed adb reverse/temp files, host server stopped, Emby
      pid 6477 alive.
- [ ] **Not verified:** audio **Listen** on device; HLS/DASH preview on device; DLNA/Sonos/
      AirPlay preview (no hardware); DRM/login/hotlink/token streams or custom receiver apps;
      player pause/seek taps; clipboard content read-back by automation; background pause.

## Phase 20 — Remove Disconnect after sending toggle (done, Session 32)

- [x] **UI/resources:** removed `networkDisconnectButton` and the divider above it from the
      `networkActionsCard` in `activity_main.xml`; removed string
      `network_disconnect_after_send`; deleted unused `drawable/ic_link_off.xml`.
- [x] **State/behavior (`MainActivity`):** removed `networkDisconnectSelected` and the toggle
      click/style code; `sendWarningToAll(bail)` calls `sendNetworkImage(...,
      disconnectAfterSend = bail, keepConnectionAll = !bail)`; `sendNetworkImage` parameter is
      now `disconnectAfterSend: Boolean = false` (was `disconnectOverride`). Single-display
      Test image/Warning and **Test image to all** always keep their connections open; only
      **Warning to all (and bail)** detaches after sending (existing detach and 5 s channel keep
      unchanged).
- [x] **Checks:** 98 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 23 warnings.
- [x] **Verified on S7 edge (debug APK, Session 32; Basement TV only; Guest Room TV never
      selected or cast to):** the network card showed Test image to all, both warning-all
      buttons, Stop all casts, Block all displays, Audit displays and no Disconnect after
      sending button; single **Test image** on Basement TV reached `PAUSED` with no
      detach/disconnect log, and bottom Stop casting ended it cleanly (`castv2 stop all (1)`, `test
      image stopped (stopped)`); cleanup restored settings, removed adb forward/reverse and
      temp files; Emby alive; port 8099 closed.
- [ ] **Not verified after removal:** **Warning to all (and bail)** was not run again because it
      sends the warning to every listed display and Guest Room TV is not allowed without
      one-time permission; its detach code path is unchanged from earlier verified sessions.
      Per-display stop of a detached external image was verified in Session 31 with the
      now-removed toggle; after Session 32 only Warning to all (and bail) leaves a detached
      image.

## Phase 19 — Per-display Stop cast + Block display (done, Session 31)

- [x] **Row UI (`item_network_device.xml`, `MainActivity`):** each network display row gets a
      second button row with **Block display** and **Stop cast**; **Stop cast** is `GONE`
      unless the display has an active cast, and the row actions are disabled while a guard
      service is active or a stop is in flight. New strings for button labels, stop progress,
      success/no-cast/failure statuses, and the per-display block confirmation.
- [x] **Cast detection (`CastDeviceActivity` in `CastModels.kt`):** `isCasting(device, actives,
      snapshot)` is true for this app's active sessions in CONNECTING/LOADING/PLAYING/PAUSED or
      a successful read-only audit snapshot in playing/paused/loading/buffering/app. New
      `CastDeviceActivityTest` covers id/name/protocol matching, active statuses, and snapshot
      states. `MainActivity` polls `castManager.auditDevices` every 4 s while the network panel
      is visible, updates on app active-cast changes, and only re-renders rows when the
      Stop-cast visibility key changes.
- [x] **Per-display stop (`MainActivity.stopCastOnDevice`, `CastManager.stopDevices`,
      `CastV2Pool.stopDevices`, `DlnaBackend.stopDevices`):** own casts call `stopDevices` for
      that destination only (written session removed and STOP sent; DLNA same; AirPlay
      disconnected if active); other-sender casts use one-shot `stopOrBlockAll` with no block
      image. Logs `Cast: device stop requested <name> (<protocol>) own=...`, `Cast: device stop
      result <name> ok=... hadCast=...`, `Cast: castv2 stop devices (N)`, and `DLNA: stop
      devices (N)`. UI status: `Stopping the cast on <name>…`, `Stopped the cast on <name>.`,
      `No active cast found on <name>.`, or `Could not stop the cast on <name>: <error>`.
- [x] **Per-display block (`MainActivity.confirmBlockDevice` / `runBlockDevice`):** asks
      `Block this display?` naming the display, clears network-send tracking if needed, stops
      that display's own cast only, and starts `CastGuardService` in BLOCK mode for one
      destination. The existing guard state disables row and all-display actions, hides
      **Stop cast**, shows **Turn off block service**, and clears that display on turn-off.
- [x] **Checks:** 98 unit tests / 0 failures (new `CastDeviceActivityTest`); `assembleDebug`
      OK; lint 0 errors / 23 warnings.
- [x] **Verified on S7 edge (debug APK, Session 31; Basement TV only; Guest Room TV never
      selected or cast to):** idle rows show **Block display** and no **Stop cast**; own test
      image cast showed **Stop cast** on Basement TV only and tapping it logged `own=true`,
      `Cast: castv2 stop devices (1)`, result `ok=true hadCast=true`, stopped the
      PageCast session, showed `Stopped the cast on Basement TV.`, and hid the button; a
      send-and-disconnect image left on Basement TV was detected by the 4 s read-only check,
      showed **Stop cast**, and stopped with `own=false` / `CastV2: kill switch stop <ip>
      apps=1 cleared=true`; **Block display** dialog named Basement TV, started guard service
      `mode=block displays=1`, logged `guard block image bytes=53106`, `guard service active
      mode=block displays=1`, `guard block ... ready cleared=0 blocked=true`, `guard display
      ready Basement TV`, showed `Block service is on for 1 display(s)...`, disabled row
      buttons, hid **Stop cast**, and **Turn off block service** logged `guard service stopped
      mode=block cleared=1 failed=0` with `Cast service is off.`; cleanup restored settings,
      removed adb forward/reverse and temp files, Emby stayed alive, port 8099 closed.
- [ ] **Not verified:** per-display **Stop cast** on DLNA/AirPlay receivers (no DLNA renderer on
      the test LAN; AirPlay external casts are not detected); blocking one display while
      another display keeps casting (Guest Room TV was not used); an external sender other
      than a disconnected image left by this app; two-display per-device stop/block.

## Phase 18 — Display name on test images (done, Session 30)

- [x] **Test image name (`pagecast/TestImage.kt`):** `TestImage.png(context, deviceName)` now
      shows a `Display` label and the target display's name in white between the logo and
      `Cast to All` (name shrinks from 54 to 26 px to fit; ellipsized if still too wide;
      `cleanDeviceName` collapses control/whitespace, caps at 80 chars, and falls back to
      `Unknown display`). New `TestImageTest` covers cleanup and the cap.
- [x] **Per-display images (`MainActivity`, `PageCastController`, `CastManager`, `CastV2Pool`,
      `DlnaBackend`):** `sendNetworkImage` renders one PNG per target with its name
      (`targets.map { TestImage.png(context, it.device.name) }`); single-display and warning
      sends keep the shared `PageCastController.sendImage` path; multi-display test images use
      `PageCastController.sendImages` with one `ImageCastChannel` per display, per-display
      image URLs, and `CastManager.castManyDistinct` (`CastV2Pool.castManyMedia` /
      `DlnaBackend.castManyMedia`) so each receiver loads its own image; cleanup removes all
      channels (or keeps all for send-and-disconnect). Logs include `png bytes=<list>`, per
      display channel ready/sent, and `Cast: cast requested ... perDisplay=true`.
- [x] **Checks:** 95 unit tests / 0 failures (new `TestImageTest`); `assembleDebug` OK; lint
      0 errors / 23 warnings.
- [x] **Verified on S7 edge (debug APK, Session 30; Basement TV only; Guest Room TV not
      selected):** single **Test image** button sent `test image png bytes=37320 targets=Basement
      TV`, reached `PAUSED` on Basement TV, and the fetched 1280x720 PNG showed `Display` /
      `Basement TV` / `Cast to All` / `Test image` / hint; single **Warning** still sends and
      reaches `PAUSED`; Stop cleans up.
- [ ] **Not verified:** actual **Test image to all** cast to 2+ displays with different names
      (Guest Room TV was not used; per-display channels and distinct media paths are code
      reviewed only); per-display test image over AirPlay/DLNA; TV screen by eye (proxy PNG
      viewed); very long/odd names beyond the unit tests and ellipsize logic.

## Phase 17 — Live phone camera + microphone source (done, Session 29)

- [x] **New `camera/` package:** `CameraGeometry` (rotation = back `sensor - display`,
      front `sensor + display`, normalized 0–359; aspect-fit `halfWidth`/`halfHeight`),
      `CameraRenderer` (EGL14 on `CameraShareGL`, OES `SurfaceTexture`, fixed 1280x720
      output, paced 30 fps, rotation + mirror + aspect-fit quad, `eglPresentationTimeANDROID`,
      logs `CameraShare`, unit-tested geometry), `CameraShareController`, and
      `CameraShareService` (foreground `camera|microphone`, notification ID 4205, channel
      `casting`, title "Sharing camera", text "Camera live to <target>", Stop action).
- [x] **Live pipeline:** prefers the back camera and falls back to the front camera; picks
      the preview size closest to 1280x720 and a 30 fps AE range; Camera2 `TEMPLATE_PREVIEW`
      with continuous-video AF when supported feeds the renderer; existing `LiveEncoder`
      (1280x720, 30 fps, 3 Mbps, 1 s I-frame) + `LiveSegmenter` + `LiveHlsChannel`; microphone
      via `AudioCapture(app, projection = null, logTag = "CameraShare")` (44.1 kHz mono AAC);
      `CastManager.castMany` loads the live playlist on one or more displays (AirPlay still
      one display at a time). Live classes gained optional `logTag` (default `ScreenShare`).
- [x] **UI/permissions:** SOURCE row `sourceCameraRow` ("Camera" / "Stream live video and
      microphone audio from this phone."); `CastTarget.CameraShare`; CAST step shows the selected
      **Camera & microphone** card and multi-select device list; `CAMERA` + `RECORD_AUDIO`
      runtime permissions (and `POST_NOTIFICATIONS` on API 33+ in the same request) requested
      before start; manifest adds `CAMERA`, `FOREGROUND_SERVICE_CAMERA`, optional
      `android.hardware.camera.any` feature, and `.camera.CameraShareService`
      (`camera|microphone`); status/stop logs use `CameraShare`; Screen share/camera mutual
      running guards.
- [x] **Live rotation:** `DisplayManager.DisplayListener` on the default display updates
      `renderer.setTransform()` without restarting the encoder, segmenter, or live channel;
      log `camera rotation=R display=D sensor=S`.
- [x] **Checks:** 92 unit tests / 0 failures (new `CameraGeometryTest`: rotation back/front
      and aspect-fit cases); `assembleDebug` OK; lint 0 errors / 23 warnings.
- [x] **Verified on S7 edge (debug APK, Session 29; casts only to Basement TV; Guest Room TV
      never received media/commands):** home row, selected card, multi-select check marks and
      `Cast to 2 displays`/`Cast to 1 display` button verified (Guest Room TV deselected before
      casting); camera permission dialog shown and both permissions granted; Basement TV cast
      `PLAYING` with `CameraShare: camera opened id=0 facing=back sensor=90 rotation=90`,
      encoder/renderer/audio logs, 2 s segments (~35–40 fps, audio 80–92), and `camera frames
      drawn`; direct proxy HLS fetch decoded with `ffprobe`/`ffmpeg` as H.264 1280x720 + AAC
      44.1 kHz mono (nonzero audio RMS); portrait decoded frame showed centered picture with
      pillarbox bars; `user_rotation=1` logged `camera rotation=0 display=90 sensor=90` and
      decoded frame filled 1280 width, then `user_rotation=0` restored `rotation=90 display=0`;
      pause/resume/stop from the app and **STOP** from the **Sharing camera** notification
      cleaned up (audio/renderer stopped, service and notifications gone); front fallback
      (`facing=front sensor=270 rotation=270`) started and reached `PLAYING` in a temporary
      preference-override build (reverted; shipped build prefers back).
- [ ] **Not verified:** camera over AirPlay/DLNA (no receiver on LAN); simultaneous camera
      cast to 2+ displays (Guest Room TV not permitted); TV picture/audio by eye (decoded TS
      frames/audio only; frame was dark); front mirror direction by eye; permission denial UI
      and background casting in another app on device; Android 10+ FGS type values and
      Android 13+ combined notification/camera permission flow (phone is API 26); long runs.

## Phase 16 — Display audit log + Sonos / audio-only support (done, Session 28)

- [x] **Display audit model (`cast/DisplayAudit.kt`):** `AuditFormat.cleanText`,
      `AuditFormat.safeUrl` (strip query/fragment, redact local proxy token path to
      `<token>`), `DisplayAuditSnapshot` (`signature`, `summary`, `reportBlock`), private
      read-only `CastV2Audit` probe (TLS auth + receiver GET_STATUS; DMR media GET_STATUS;
      never STOP/LAUNCH/LOAD or media/artwork fetch), `castV2AuditSnapshot`. Shared redaction
      also added to `AppLog.safeUrl`.
- [x] **Other protocols:** `DlnaBackend.inspectDevice` uses AVTransport GetTransportInfo and
      GetMediaInfo; `DlnaSoapParser.mediaTitle` reads `dc:title` from plain/escaped DIDL;
      `CastManager.auditDevices` audits devices concurrently. AirPlay reports only the app's
      own active cast, otherwise status unavailable (no probe).
- [x] **Audit UI:** `Audit displays` button (`networkAuditButton`) in the All displays card
      opens `Display audit` dialog (`dialog_display_audit.xml`) with CURRENT STATES,
      timestamped ACTIVITY LOG (max 300 events), Pause watching/Watch displays, Close, and
      Save log (SAF `CreateDocument("text/plain")`, `cast-audit-yyyyMMdd-HHmmss.txt`). Polls
      now and every 4 s while open/foreground; stops on background and resumes on start.
      AppLog module `Audit`.
- [x] **Sonos / audio-only:** SSDP also searches `ZonePlayer:1`; parser reads manufacturer,
      deviceType, embedded MediaRenderer AVTransport control URL; labels `Sonos · <model>`;
      casting/control/guard reuse DLNA backend. Google Cast audio-only speakers reuse the
      `CC1AD845` Default Media Receiver path. No new library, account, or cloud API.
- [x] **Checks:** 89 unit tests / 0 failures (new DisplayAuditTest, DlnaSoap mediaTitle,
      Sonos ZonePlayer description test); `assembleDebug` OK; lint 0 errors / 23 warnings.
- [x] **Verified on S7 edge (debug APK, Session 28; Basement TV cast only; Guest Room TV got
      read-only audit status requests only):** audit dialog opened for 2 displays (both Idle);
      direct `audio.m4a` cast played on Basement TV via proxy (`audio/mp4`, `PLAYING`); audit
      showed `Playing · Default Media Receiver · "audio.m4a" · audio/mp4 · <proxy URL>` then
      logged change to Idle when the 90 s clip ended; Pause/Watch UI and logs verified; Save
      log via DocumentsUI wrote a 579-byte report with current states, activity log, and no
      query string; dialog close and cast stop logged cleanly. Saved file from pre-fix build
      exposed the local proxy token path; redaction added to `AuditFormat.safeUrl` and
      `AppLog.safeUrl` and unit-tested.
- [ ] **Not verified:** real Sonos, DLNA renderer, or AirPlay receiver (none on test LAN;
      unit/sample parser tests only); audio-only Google Cast speaker hardware; audit
      background pause/resume UI on device; `left the network` and error branches on device;
      save-log after token redaction was not re-run on device.

## Phase 15 — Persistent stop/block cast guard service (done, Session 27)

- [x] **Running service:** **Stop all casts** / **Block all displays** now start a foreground
      `CastGuardService` (`specialUse` type, `FOREGROUND_SERVICE_SPECIAL_USE` permission,
      `START_NOT_STICKY`, wake lock `CastToAll:guard`) instead of one-shot commands. It guards
      the display list captured at start and keeps running until the user turns it off or
      every selected display fails (or setup fails). Foreground notification ID 4203 (channel
      `cast_guard`, **Turn off** action); failure notification ID 4204; low-importance silent
      notification with starting/partial/on/stopping text, block/stop titles and icons.
- [x] **STOP mode:** clears running apps; keeps a persistent CASTV2 connection per Chromecast
      (heartbeat + GET_STATUS polling every 1.2 s), sends receiver STOP when an app appears or
      persists, logs `CastV2: guard stop <host> override app=...`; retries 3 times before a
      display fails.
- [x] **BLOCK mode:** clears apps, launches Default Media Receiver, loads the 1280x720 CAST
      BLOCKED PNG through a persistent proxy image channel, and holds it. Other apps get STOP
      and Default Media Receiver is relaunched; changed content or IDLE media reloads the
      blocked image (`override media`/`reassert app=missing`/`new session`/`restored` logs).
      While the service runs, displays are reasserted after another sender tries to launch an
      app or replace media.
- [x] **DLNA guard:** polls AVTransport every 1.5 s (`DlnaBackend.guardOnce`, `DlnaSoap.
      getMediaInfo` + `mediaUri`); STOP mode stops active playback; BLOCK mode stops other
      content and reasserts the blocked image. Missing GetMediaInfo or CurrentURI while active
      counts as a failure; 3 consecutive failures mark the display failed. AirPlay reports
      `AirPlay displays are not supported by Stop all casts.` and the service continues on
      other displays.
- [x] **UI:** contextual white `networkGuardOffButton` (`Turn off stop service` / `Turn off
      block service` / `Turning off cast service…`, black `ic_stop`) under the stop/block
      tiles, visible only while active. All other network test/warning/stop/block/disconnect
      controls and per-device Test/Warning buttons are disabled while active. Status shows
      starting/on/partial failed/turning off/stopped/clear failure/service failed; confirmation
      dialogs now say `Start stop service?` / `Start block service?`.
- [x] **Verified on S7 edge (debug APK, Session 27; Basement TV only, no Guest Room TV
      commands):** 83 unit tests / 0 failures, `assembleDebug` OK, lint 0 errors / 23 warnings.
      UI card and both confirmation dialogs viewed/Cancelled; failure path (bad target) showed
      failure status + notification 4204; real BLOCK mode loaded the blocked image on Basement
      TV, reasserted it after a second sender's media load and app launch attempt, then turned
      off and cleared the display; real STOP mode stopped a second sender's Default Media
      Receiver launch (`guard stop <ip> override app=CC1AD845 apps=1`) and turned off cleanly.
      Wake lock, foreground notification, channel cleanup and service stop checked with dumpsys
      and logcat.
- [ ] **Not verified:** notification **Turn off** action tap (same service action as the
      in-app button, which was tested); DLNA guard on a real renderer; AirPlay guard failure on
      a real AirPlay receiver; BLOCK mode wrong-app STOP branch (test TV cancelled/closed app
      launches before the guard saw them; it reasserted Default Media Receiver and restored the
      blocked image); long screen-off/Doze runs; Android 14+ `specialUse` FGS behavior; multiple
      displays at once; new displays appearing after start (not added by design).

## Phase 14 — Warning to all: bail vs keep connection + stop broadcast (code done, Session 26)

- [x] **Two warning-to-all options:** replaced single Warning to all with **Warning to all
      (and bail)** (`networkWarningAllBailButton`) and **Warning to all (keep connection)**
      (`networkWarningAllKeepButton`), both full-width outlined buttons with ic_warning.
      Test image to all is also a full-width outlined row now. Stop all casts / Block all
      displays remain the two icon-top tiles.
- [x] **Bail:** `sendWarningToAll(bail=true)` sets Disconnect after sending on and forces
      send-and-disconnect (existing detach flow; image stays up). **Keep:** sets the toggle off
      and calls `sendNetworkImage(..., keepConnectionAll=true)`; success status says
      connections are kept open and points to the stop button. The toggle also reflects the
      last warning-to-all choice for Test image to all / single-display sends.
- [x] **Stop broadcast:** contextual `networkStopBroadcastButton` (**Stop broadcast to all
      displays**, white Primary.Small + black ic_stop) appears in the card while a kept
      warning broadcast is active. It stops the page cast, stops active casts, hides itself,
      and shows `Stopped the warning broadcast on all displays.`; logs `PageCast: warning
      image stop kept broadcast displays=N`. Bottom Stop casting also ends the kept warning
      with the same stopped message.
- [x] **UI verified (S7 edge):** card shows both warning buttons and all labels fit; keep
      and bail icons visible; Stop broadcast button hidden initially. Screenshot viewed.
- [x] **Checks:** 82 unit tests pass, `assembleDebug` OK, lint 0 errors / 23 warnings.
- [ ] **Not verified:** tap and end-to-end run of Warning to all (and bail), Warning to all
      (keep connection), and Stop broadcast to all displays on the TVs. All-to buttons target
      both Basement TV and Guest Room TV; no test-round permission was given for Guest Room TV
      this session. The Basement-only warning cast attempt failed before connecting with
      Android NSD `mDNS resolve failed ... code=3` (UI `Could not find Basement TV on this
      network`), so no cast/image/stop path ran. Also untested: AirPlay/DLNA paths, other
      densities/font scales.

## Phase 13 — All-displays action card, icons, Video/Audio intent split (done, Session 25)

- [x] **Action card:** moved all-display buttons to the top of Check this network under the
      summary in `networkActionsCard` (`bg_card`): 2x2 icon-top tiles Test image to all,
      Warning to all, Stop all casts, Block all displays; divider; full-width Disconnect after
      sending toggle. Removed `networkAllRow`/`networkEmergencyRow`; status sits under the
      card; device rows and Scan again follow. Screenshot verified on S7 edge; first half-width
      text buttons clipped labels and were replaced with icon-top 64dp tiles.
- [x] **Icons:** 14 new vector icons; circular icons on source rows (Video, Audio, Whole web
      page, Slides/PDF, Local file, Share screen, Check network); network card/per-device
      buttons and Scan again; candidate rows for all kinds; Proxy/Direct/Open buttons;
      `styleToggle` updates iconTint. Viewed in S7 screenshots.
- [x] **Video/Audio split + intent filter:** start screen Video and Audio rows replace
      Video or audio; `MediaIntent` (ANY/VIDEO/AUDIO) + `matchesIntent`: VIDEO = video files +
      HLS/DASH, AUDIO = audio files only, ANY = all (shared links). Sniffer filters requests,
      autoplay targets matching elements, direct links are rejected with a mismatch message,
      and titles/hints/section labels/empty text/status follow the intent. Share MIME narrows
      intent; text/plain keeps ANY (`Choose video or audio`). Unit test added.
- [x] **Verified (S7 edge):** `multi.html` under Audio -> only `audio.m4a` (1 found); under
      Video -> video/HLS only (`master.m3u8`, `sample.mp4`, `index.m3u8`; no audio); shared
      text/plain -> all 4; ACTION_VIEW mismatches show the correct statuses; start screen and
      network screenshots viewed; Stop all casts confirmation shows and Cancel works. No TV
      commands sent.
- [x] **Checks:** 82 unit tests pass, `assembleDebug` OK, lint 0 errors / 23 warnings.
- [ ] **Not verified:** audio-only HLS in Audio (excluded by design), click-to-play audio
      pages, other screen densities/font scales, cast flows (no cast code changed).

## Phase 12 — Send-and-disconnect + all-display stop/block kill switch (done, Session 24)

- [x] **Cast and bail (`Disconnect after sending`):** toggle button in Check this network for
      Test image / Warning sends (single display or to all). After every target confirms
      loaded or fails, detach closes Chromecast CASTV2 sockets without STOP (`CastV2Pool.detach`)
      and drops DLNA sessions without Stop (`DlnaBackend.detachAll`); AirPlay stays connected
      (disconnect stops playback) and the status says so. `PageCastController.stop(keepImageMs)`
      keeps serving the image 5 s so receivers can finish their second fetch. Local status
      messages for single/many/partial; logs `send-and-disconnect` and `castv2 detach (N)
      without stop`.
- [x] **Stop all casts / Block all displays:** confirmation dialogs; fresh one-shot CASTV2
      control (`CastV2KillSwitch`) stops every receiver app session and, for block mode,
      launches Default Media Receiver and loads a 1280x720 PNG (`BlockedImage`, 53,106 bytes)
      with heading CAST BLOCKED, explanation that prior content is blocked while the admin
      regains control, do-not-restart advice, and turn-off/unplug recommendation. Closes socket
      without STOP so no session is maintained. DLNA one-shot GetTransportInfo/Stop/SetURI/Play
      helper; AirPlay reported unsupported. `MainActivity.runKillSwitch` stops local casts first,
      renders image, creates a proxy image channel kept 5 s after completion, sets result
      messages, disables buttons while running.
- [x] **Verified on S7 edge (Session 24):**
  - Basement TV only: warning to Basement with Disconnect after sending -> image served twice,
    `castv2 detach (1) without stop`, channel removed after 5 s, receiver PAUSED with image
    contentId after detach and after force-stop; UI `Sent to Basement TV and disconnected...`.
  - One-time user permission for both TVs for the stop/block test round: Stop all casts cleared
    Basement TV warning (`apps=1 cleared=true`) and confirmed Guest Room TV idle (`apps=0`),
    both probes apps empty. Block all displays loaded 53,106-byte blocked PNG on both TVs
    (served twice each), both PAUSED with blocked contentId; fetched PNG viewed (layout/text
    OK). App force-stop: both still PAUSED with blocked contentId. Final APK Stop all casts
    cleared both (`apps=1 cleared=true` on both), UI `Stopped active casts on 2 display(s).`;
    second Stop all casts showed `No active casts were found on 2 display(s).` Probes empty.
  - Cleanup: app stopped, stay_on 0, rotation 0, no adb reverse, temp files removed, Emby alive.
- [x] **Checks:** 81 unit tests pass, `assembleDebug` OK, lint 0 errors / 23 warnings (new
      `TooManyViews`).
- [ ] **Not verified:** AirPlay stop/block/detach (unsupported); DLNA on a real renderer;
      custom Chromecast receiver apps (YouTube/Netflix etc.) stopped via receiver STOP (only
      Default Media Receiver tested); phone physically off-network for hours/days (receiver
      kept image across detach/force-stop; restart/reload after the 5 s keep window would fail);
      TV screen picture by eye (webcam black; receiver status/contentId + fetched PNG used).

## Phase 11 — Source favicon/social logo artwork for web audio (done, Session 23)

- [x] **Page icon parser (`util/PageIcons.kt`, `PageIconsTest.kt`):** extracts `apple-touch-icon*`
      links first, then `icon`/`shortcut icon` largest-first (skips SVG/data/blob), then
      `og:image`/`og:image:url`/`og:image:secure_url`/`twitter:image`/`twitter:image:src`;
      resolves relative/protocol-relative URLs against the page; 3 unit tests added.
- [x] **Artwork loader/renderer (`util/SourceArtwork.kt`):** for non-local audio/HLS casts uses
      `MediaCandidate.pageUrl` (else stream URL), fetches HTML and icons with short OkHttp
      timeouts, decodes PNG/JPEG/WebP and basic ICO (PNG entries + uncompressed 32/24/8-bit BMP),
      falls back to origin `/favicon.ico` then stream-origin `/favicon.ico`; renders 640x640 PNG
      on black with a white rounded tile behind dark/transparent logos; caches by source URL;
      logs host/dimensions/bytes only; returns null for headphones fallback.
- [x] **Proxy and receiver wiring:** `LocalHttpProxy.putArtwork`/`artworkPng`,
      `/<token>/art/<id>` route, `Session.artUrl`, `art=` on proxy URLs, `a=` on wrap/wraps URLs,
      wrap cache keyed by artwork id; `IconVideo` per-artwork frame/YUV cache and 640x640
      centered logo; `CastMedia.artworkId`; AirPlay uses stored PNG bytes before headphones;
      `MainActivity.resolveForCast` picks source artwork for web audio/HLS and keeps `/art`
      headphones for local files and fallback.
- [x] **Test fixtures:** `testpages/site/favicon.png` (96x96 orange logo linked by `audio.html`
      and `audio-hls.html`), `favicon.ico` (32x32 BMP ICO), routes `/favicon.png` and
      `/favicon.ico`; testpages README updated.
- [x] **Verified on S7 edge (Basement TV only, Session 23):** `audio.html` -> `audio.m4a` Proxy:
      source artwork 96x96 -> 31129-byte PNG; Chromecast fetched `/art/<id>` twice, PLAYING;
      fetched PNG viewed (orange logo on black, not headphones). `audio-hls.html` Proxy:
      `icon=source` wrapped segments, PLAYING; wrapped segment decoded with ffmpeg, frame viewed
      (orange logo centered on 1280x720 black). Direct audio link to test origin `/favicon.ico`:
      32x32 ICO decoded -> 45296-byte PNG viewed, served twice, PLAYING. Direct audio link to a
      temporary server with no favicon: `source artwork none`, fallback `/art` served
      (`served audio artwork len=10403`), PLAYING. Cleanup: stay_on 0, rotation 0, no adb
      reverse, temp servers/files removed, Emby pid unchanged.
- [x] **Checks:** 81 unit tests pass, `assembleDebug` OK, lint 0 errors / 22 warnings.
- [ ] **Not verified:** AirPlay/DLNA visual display of source artwork (no receivers); white tile
      behind dark/transparent logo on a TV; local audio file cast after this change (fallback
      path tested with the no-favicon URL); `og:image`/`twitter:image` fetched from a live page
      (parser unit test only).

## Phase 10 — Startup network check & warning footer removal (done, Session 22)

- [x] **Warning footer removed:** `WarningImage.png` no longer draws the small gray `Cast to
      All` footer (image ends after the warning paragraphs); built PNG 66,348 bytes (was
      68,052). Network name still read live from `NetworkUtils.wifiSsid()` on every send.
- [x] **Quick startup network check:** on a normal fresh launch, `MainActivity` starts one
      4-second discovery check on the start screen (`Cast: startup network check`); if no
      display is found and the screen is still on source with no other status, `statusText`
      shows `No castable displays found on this network.` (`status_no_cast_displays`; log
      `startup network check: no castable displays`). The message clears if a display appears
      later; the check is cancelled on `onStop()` and does not run for share/VIEW launches.
- [x] **Verified on S7 edge (Basement TV only, Session 22):** fresh launch with two displays
      logged `Cast: startup network check` and showed no no-device message; warning to
      Basement TV produced `warning image png bytes=66348`, CASTV2 load, served twice, PAUSED,
      and the fetched PNG viewed (full text + network name, no footer); Stop clean.
- [x] **Verified no-device branch on `handheld-phone` emulator (no displays):** fresh launch
      showed `No castable displays found on this network.` in the status line above the source
      list; emulator shut down afterwards. 78 tests pass, assembleDebug OK, lint 0 errors /
      20 warnings.
- [ ] **Not verified:** a real phone on a Wi-Fi network with zero castable displays (emulator
      used because the test phone's LAN has two Chromecasts); the message clearing when a
      display appears after the 4 s timeout (code path only); warning image on multiple
      displays after footer removal (single Basement TV checked).

## Phase 9 — Multi-display casting & warning image (done, Session 20; two-display test round Session 21)

- [x] **Warning image:** `pagecast/WarningImage.kt` builds a 1280x720 PNG (black background,
      thin outer frame, rounded outlined warning box with exclamation triangle + `WARNING`,
      the four warning paragraphs naming the Wi-Fi network); network from
      `NetworkUtils.wifiSsid()` (API 26 SSID; fallback `this Wi-Fi network`, truncated to 36
      chars). ~66 KB after Session 22 removed the `Cast to All` footer. Fetched and viewed on
      device with the Wi-Fi name shown.
- [x] **Network panel:** each display row has **Test image** and **Warning** buttons
      (`networkDeviceTestAction`/`networkDeviceWarningAction`); `networkAllRow` adds **Test
      image to all** and **Warning to all** for `discoveryUi.devices`; summary shows Wi-Fi name
      + IPv4; `sendNetworkImage(devices, kind)` renders the PNG and sends via
      `PageCastController.sendImage(..., TEST|WARNING)`; status from `castManager.actives`
      (all targets sent / all error / stopped).
- [x] **Direct CASTV2:** `CastV2Codec` (protobuf frames + 3 unit tests), `CastV2Client` (TLS,
      empty device-auth, CONNECT, GET_STATUS, LAUNCH `CC1AD845` Default Media Receiver,
      transport CONNECT, LOAD, MEDIA_STATUS, 1 s poll, 5 s PING, PLAY/PAUSE/SEEK/STOP,
      receiver STOP; auto-retry `LAUNCH_ERROR` up to 2 times), `CastV2Discovery` (NsdManager
      `_googlecast._tcp` scan cycles, wait for discovery stop, resolve one at a time with
      retries, clean cancellation), `CastV2Pool` (one session per Chromecast, `actives`,
      reconcile `castMany`, replace LOAD, remove ERROR sessions before reconnect, stop clean).
      `GoogleCastBackend` is discovery-only (MediaRouter routes).
- [x] **Multi-display core:** `CastManager.actives: StateFlow<List<ActiveCast>>` aggregates
      AirPlay single, all DLNA sessions and all CASTV2 sessions; `active` kept as first;
      `castMany(destinations, media)` stops non-targets and casts target devices; controls apply
      to every active; keep-alive label `N displays`; DLNA backend rewritten for one
      `DlnaSession` + poll job per renderer; AirPlay stays single (UI blocks >1 AirPlay,
      `castMany` casts first only); screen share single (watchdog uses `actives`).
- [x] **Multi-select UI:** CAST step rows toggle a `selectedLocations` set with check icon
      (`ic_check`) and `castSelectedButton` (`Cast to 1 display` / `Cast to N displays`);
      `DevicePickerSheet` for page cast/PDF/ODP is multi-select (`Tap one or more
      Chromecasts.`, `sheetCastButton`, `onPick(List<CastDestination>)`); page cast controller
      generalized to `List<CastDestination>` + `PageImageMode { SLIDE, TEST, WARNING }` and
      multi-target watchdog.
- [x] **Verified on S7 edge (Basement TV only, Session 20):** network panel screenshot/UI dump
      with SSID summary, per-row Test image/Warning, to-all buttons; Warning to Basement TV
      only -> `warning image png bytes=68052`, `requested`/`sent gen=1`, CASTV2 connect/auth/
      launch/load, image served twice, `PAUSED`, UI `Warning image sent to Basement TV. Check
      the display.`, panel `Warning image` / `Paused on Basement TV · Chromecast`; served PNG
      fetched and viewed (box, icon, all text, network name correct); Stop clean. Test image
      via raw CASTV2 path verified (30080 B, served twice, PAUSED, status + panel, Stop clean).
      Direct `sample.mp4` via CAST step proxy: check mark + `Cast to 1 display`, first launch
      hit transient `LAUNCH_ERROR SYSTEM_ERROR` (shown clearly in UI) and retry succeeded
      (`video/mp4` 1553874 B, PLAYING), clip ended (Connected, 0:00/0:30), Stop clean.
      Page cast via multi-select sheet: `slides.html` gen=1 11643 B then swipe gen=2 15157 B,
      each served twice + PAUSED, Back stop clean (`castv2 stop all`). Fresh discovery found
      Basement TV and Guest Room TV with no resolve failures; Home stop has no cancellation
      noise. 78 unit tests pass; assembleDebug OK; lint 0 errors / 20 warnings.
- [x] **Two-display test round (Session 21, user allowed Basement TV + Guest Room TV for this
      round only):** **Test image to all** -> `cast requested displays=2 google=2`, image served
      twice per TV, both `PAUSED`, UI `Test image sent to 2 displays. Check the displays.`,
      panel `Paused on 2 displays`, Stop -> `castv2 stop all (2)`; `sample.mp4` on both ->
      both `PLAYING` (proxy 206 twice), pause -> both `PAUSED`, play -> both `PLAYING`, stop
      all clean; `audio.m4a` on both -> both `PLAYING`, artwork served on both (4 fetches),
      screenshot `Playing on 2 displays` + both rows `Casting: audio.m4a`, pause/play both,
      stop all clean. Fixed `CastV2Client` to ignore frames after stop (no stray receiver
      relaunch after stop). 78 tests pass, lint 0 errors / 20 warnings.
- [ ] **Not verified:** DLNA multi-renderer sessions (no DLNA receiver on this LAN); AirPlay
      and multi-AirPlay selection; warning/test image over DLNA/AirPlay; warning image to 2+
      displays (Session 21 covered the test image only); raw CASTV2 seek via panel; TV picture
      by eye (camera off; fetched PNGs + receiver status/UI used); SSID fallback on Android
      8.1+ without location permission; multi-display keep-alive label `N displays` (code path
      only). Displays are intentionally not kept in sync.

## Phase 8 — Broadcast tower logo & Check this network test image (done, Session 19)

- [x] **Logo:** Denali Design `broadcast-tower-solid` from SVG Repo (MIT, Copyright 2020,
      Verizon Media); files `branding/broadcast-tower.svg`, `branding/README.md`,
      `THIRD_PARTY_NOTICES.md`, `assets/logo-LICENSE.txt`; white-on-black Android vectors
      `ic_logo.xml` (top bar/test image), adaptive + legacy launcher foregrounds; in-app footer
      `Logo: Denali Design · MIT · via SVG Repo`.
- [x] **Source row:** `sourceNetworkRow` ("Check this network" / "See castable displays here,
      then send one a test image.") added as the sixth/last row; source rows now count six.
- [x] **Network panel (`networkPanel`, `WizardStep.NETWORK`):** `networkSummary` shows Wi-Fi IPv4
      from `NetworkUtils.localIpv4Address()` or a no-Wi-Fi hint; live device list across
      Chromecast/AirPlay/DLNA (`item_network_device.xml`); scan status messages; **Scan again**
      calls `CastManager.rescan()` (`Cast: rescan discovery`); Back -> SOURCE; footer credit
      visible.
- [x] **Test image:** `TestImage.png(context)` builds a 1280x720 black PNG with white
      broadcast-tower logo, `Cast to All`, `Test image`, `If you can see this, casting works.`;
      tapping a display calls `sendTestImageToDevice` -> `PageCastController.sendTestImage`
      (existing image channel / `image/png`, `isImage=true`); status `Sending...` ->
      `Test image sent to <device>. Check the display.` on PAUSED/PLAYING; error/stop states;
      Stop casting -> `Test image stopped.`; page-cast Cast stops an active test image first
      (keeping the preview open).
- [x] **Verified on S7 edge (Basement TV only, Session 19):** home and network panel screenshots
      checked (logo in top bar, 6 rows, footer credit); `Check this network` shows Wi-Fi IP +
      `Found 2 castable display(s)` (Basement TV, Guest Room TV), `Scan again` rescans; tapping
      **Basement TV** only: `test image png bytes=30080`, `test image requested -> Basement TV
      (Chromecast)`, channel ready, `test image sent gen=1 bytes=30080`, image served twice,
      load accepted, state 5->3; status `Test image sent to Basement TV. Check the display.`;
      now-playing `Test image` / `Paused on Basement TV · Chromecast`; proxy PNG fetched and
      viewed (1280x720 logo/test image); Stop -> `test image stopped (stopped)`, channel
      removed, session 2161, status `Test image stopped.`; test image active -> page cast flow
      stopped it and cast slides (`slides.html` gen=1 11643 B, served, load accepted, state 3),
      Back stop clean; launcher icon seen in App info; 75 unit tests pass, assembleDebug OK,
      lint 0 errors / 21 warnings.
- [ ] Not verified: TV picture by eye (camera off; fetched test PNG and receiver load status
      used); AirPlay/DLNA test image delivery (no such receiver on this LAN; same image channel
      is attempted); no-Wi-Fi summary state on device (code path only).

## Phase 7 — Slides swipe-only, PDF & OpenDocument Impress (done, Session 18)

- [x] **Swipe-only slides:** `testpages/site/pages/slides.html` has no Previous/Next buttons
      (5 full-screen slides, dots, swipe left = next / right = previous, wraps); ODP viewer and
      PDF preview are also swipe-only.
- [x] **Slides or PDF source (`sourceSlidesRow`, Session 18):** fifth title row between Whole
      web page and Local file, opens DocumentsUI filtered to PDF + ODP MIME; source rows now
      inflated from `item_source_row.xml` into `sourceRowsContainer` with stable IDs in
      `values/ids.xml`; `activity_main.xml` has 65 views.
- [x] **PDF slides:** `openDocumentPreview` detects PDF/ODP by MIME or extension; PDF rendered
      with Android `PdfRenderer` at up to 1600 px into `pdfPageView` (fitCenter on black) inside
      `pageCastOverlay`; horizontal swipe (dx > 60 px) flips pages and wraps; `closePdfRenderer`
      releases renderer/FD/bitmap; logs `pdf preview open ... pages=N`, `pdf page X/Y`.
- [x] **ODP slides:** bundled `assets/odp-engine.js` (OpenDocument-Engine-Suite, MIT, license in
      `assets/odp-engine-LICENSE.txt`) + `assets/odp_viewer.html`; bytes uploaded in 192 KiB
      base64 chunks (`__odpAppendChunk` -> `__odpRenderChunks`), `ODP.parseODP` -> `deck.toHTML()`,
      one slide fitted to the viewport, swipe-only; only `[CastToAll]` console messages relayed
      as `PageCast: viewer ...`; logs `odp preview open`, `odp read bytes=...`, `viewer odp
      slide X/N`.
- [x] **Cast/title/teardown:** `SlideSource { NONE, WEB, PDF, ODP }`; PDF/ODP media title is
      the file name (`Cast "file.pdf"`), web remains `Page · host`; PixelCopy snapshots send
      each swipe as a new image generation; teardown releases PDF, clears doc state, restores
      WebView and portrait; manifest accepts SEND/VIEW for PDF and ODP MIME.
- [x] **Verified on S7 edge (Basement TV only, Session 18):** 5 homepage rows; PDF preview + swipes (`pdf page 1/5`..`3/5`), cast gen=1 23149 B
      and swipe gen=2 20578 B / gen=3 15136 B, each served twice + load accepted, state 5->3,
      Back stop clean; ODP preview rendered slide 1/5, swipe 2/5 and back to 1/5, cast gen=1
      21520 B and swipe gen=2 22503 B served twice + load accepted, state 3, Back stop clean;
      web `slides.html` preview swipe-only, cast gen=1 15157 B and swipe gen=2 13260 B, state 3,
      Back stop clean; VIEW content URI with grant opens PDF and ODP previews directly; source
      row routing regression clean. 75 tests pass, assembleDebug OK, lint 0 errors / 21
      warnings.
- [ ] Not verified: TV picture by eye (camera off); SEND (`EXTRA_STREAM`) PDF/ODP with a real
      sender URI grant (adb limitation; VIEW with grant passed); multi-chunk ODP upload (test
      deck 2.2 KB = one chunk); ODP embedded video/audio/OLE/charts (skipped by the engine);
      AirPlay/DLNA rows (Chromecast only by design).

## Phase 6 — Wizard UI (done, Sessions 16–17)

- [x] **Source step (`sourcePanel`, Session 17; refactored Session 18):** title rows (18sp
      title, 13sp subtitle, chevron, divider — no buttons) inflated from
      `item_source_row.xml` into `sourceRowsContainer`: **Video or audio**
      (`sourceStreamRow`, sniff streams from a page/link), **Whole web page** (`sourcePageRow`,
      page cast slides, Chromecast only), **Slides or PDF** (`sourceSlidesRow`, Session 18,
      PDF/ODP slides, Chromecast only), **Local file** (`sourceFileRow`), **Share screen**
      (`sourceScreenRow`). Top bar = back arrow (only when a previous step exists) + dynamic
      title (`Cast to All` / `Video or audio` / `Whole web page` / `Choose a video` / `Cast
      options`) + Logs; global status line hidden when empty.
- [x] **Stream step (`WebMode.STREAMS`):** URL + UA rows (normal only), `Sign in to page`,
      clickable whole-card stream candidates (chevron, no per-row buttons). No Cast page button.
- [x] **Whole page step (`WebMode.PAGE`, Session 17):** hint + URL row (`Paste web page link`)
      and `Sign in to page`; UA row and stream list hidden. Go/Enter calls `openPagePreview(url)`
      and opens the landscape preview overlay directly (title `Page · <host>`, Cancel/Cast);
      Cast uses `DevicePickerSheet`, Back/Cancel returns to the PAGE step in portrait. PAGE-mode
      sign-in uses the URL field and Done reopens the preview.
- [x] **Cast step:** Selected summary, Cast options (Proxy/Direct + hint + Open in another app;
      hidden for local file except Open; hidden entirely for Screen share) and inline Cast to
      device list from `castManager.discovery` (`castDevicesContainer`).
- [x] **Share-aware routing:** shared page URL opens the stream step directly (`Choose a video`,
      URL/UA rows hidden, `Shared page · host`, `Sign in to page` only, no back arrow); shared
      direct media URL or local file opens CAST with no back arrow; invalid shared text returns
      to SOURCE with the invalid-link status.
- [x] **Verified on S7 edge (Basement TV only, Sessions 16–17):** title-row home screen;
      Video or audio -> `multi.html` -> 4 candidates -> `sample.mp4` -> CAST -> PLAYING on
      Basement TV -> stop clean; back chain CAST -> WEB -> SOURCE; Whole web page -> URL -> go
      opens preview automatically -> Cancel/Back returns to PAGE step; page cast to Basement TV
      (`slide sent gen=1`, image served twice, state 5->3) -> Back stop clean (0 notifications);
      shared page URL flow; shared direct URL straight to CAST; Share screen row -> CAST panel
      with devices (Session 16 full screen-share cast verified); Local file row -> DocumentsUI
      picker (Session 16 full local-file cast verified). 75 tests pass, assembleDebug OK, lint
      0 errors / 21 warnings.
- [ ] Not verified: TV picture by eye (camera off); PAGE-mode sign-in -> Done -> preview reopen;
      screen-share and local-file recast after the Session 17 row rename (UI entry only);
      local-file share intent with URI grant; AirPlay/DLNA rows (none on LAN). Note: the
      intermittent first-cast `error=2156` still happens; page cast shows `Could not cast the
      page.` after its 25 s watchdog and works on retry.

## Phase 5 — Original design notes (implemented above)

User goal: cast the actual web page (dashboards, animated home pages, slideshow websites) as a
video stream to a display, using an on-device proxy/server for sampling and encoding. Remove
third-party dependencies where possible.
- Capture: `MediaProjection` (user consent per session) of the hidden/visible WebView page or
  screen; Android 14+ requires a foreground service with `mediaProjection` type and a
  `MediaProjection.Callback`; API 26 phone needs the foreground service started before capture.
- Encode: `MediaCodec` H.264 (or VP8/VP9) video + AAC audio, no transcoding SDKs. Audio from the
  page is the hard part: `AudioPlaybackCapture` needs API 29+ (phone is API 26), so v1 may be
  video-only or mic-free; document the limitation.
- Package: receivers do not accept raw H.264; package into HLS (fMP4/MPEG-TS segments) or
  fragmented MP4. `MediaMuxer` writes files, not live sockets, so a small in-app HLS/fMP4
  packager is needed (no third-party muxer if possible). Keep the same `/<token>/proxy` security
  model and serve the live playlist/segments from `LocalHttpProxy` (same LAN, Cast/AirPlay/DLNA
  all pull HLS/MP4; DASH not needed).
- UX: a "Cast page as video" action on the current page; landscape/page aspect-fit option; a
  quality/bitrate preset; latency is secondary (dashboards/slideshows).
- Risks to check early: MediaProjection + WebView capture on Android 8, encoder color format /
  frame timing, AirPlay/DLNA live-HLS quirks, battery/heat, and DRM/secure surfaces (must stay
  unsupported).
- **Audio-only HLS with an icon video track (agreed follow-up):** some audio-only HLS streams
  (for example NPR's live HLS) stay black on Chromecast because the Default Media Receiver
  treats HLS as video and ignores metadata artwork. Fix: wrap the audio in a video stream with
  a static H.264 still frame (black + white headphones icon) and serve it as HLS from the
  proxy. Reuse the Phase 5 pipeline: pre-encode one IDR still frame, copy or re-encode the
  AAC audio, and package HLS segments (fMP4 or MPEG-TS) in-app. CPU stays low for live
  streams if audio is copied and the video frame is reused. Detect audio-only HLS from the
  playlist (audio-only CODECS / no video variant); keep it behind the same Proxy path.

## Known Unverified / Follow-ups

- **Phase 5 follow-ups:** page slides are Chromecast-only still images with a possible short gap
  per slide (no animation; use Share screen for motion); screen share records the microphone on
  Android 8–9 (no playback-capture API) and uses `AudioPlaybackCapture` on Android 10+ (untested
  on hardware; DRM sound and apps that opt out stay silent); AirPlay/DLNA untested for screen
  share and the audio-only HLS wrapper; screen share rotation restarts the stream in the same
  cast session with an ~10 s TV pause and follows the phone display (auto-rotate on or an app
  that requests landscape); screen share TV picture/audio not heard or seen (camera off, logs
  only; decoded frames checked); NPR live audio-only HLS wrapper verified by logs only (camera
  was off); slide cast TV picture not visually confirmed;
  local PDF and ODP slides are now supported via **Slides or PDF** (Session 18: `PdfRenderer`
  and bundled `odp-engine`); web PDF links still need a web viewer. An off-screen renderer is
  still a possible follow-up for animation without the phone staying on the page.

- AirPlay (discovery, connect, playback, PIN/password prompt, media3 notification/background) and
  DLNA playback are not yet tested against a real receiver. No AirPlay or DLNA renderer was
  visible on the current LAN. Test when an AirPlay or DLNA TV/renderer is available.
- Cast Default Media Receiver requires Play Services on the phone; emulator/device without Play
  Services will show the "no devices found" path.
- `targetSdk 37` bump (if ever) needs `ACCESS_LOCAL_NETWORK` runtime permission (see `agents.md`).
- **Phase 8 follow-ups:** test and warning images over AirPlay/DLNA are untested (no such
  receiver on this LAN); the no-Wi-Fi summary state was not seen on device; the SSID fallback
  on Android 8.1+ without location permission is code-path only; the logo is a third-party
  MIT asset — keep the in-app footer credit and `THIRD_PARTY_NOTICES.md` /
  `branding/README.md` in sync.
- **Phase 9 follow-ups:** two-Chromecast simultaneous casting is verified (Session 21) for
  the test image, test video and test audio, including pause/play/stop. DLNA multi-renderer,
  AirPlay, warning/test images over DLNA/AirPlay, and the warning image on 2+ displays remain
  untested (no DLNA/AirPlay receivers on the LAN; Session 21 allowed only the test image, test
  video and test audio on Guest Room TV for that round). Displays are not synchronized (each
  receiver buffers and starts independently). Raw CASTV2 seek was not exercised.   Keep the UI to one AirPlay receiver
  and single-display Share screen; Camera live supports several displays.
- 23 lint warnings accepted for v1 (dependency/tool updates, UseKtx style suggestions,
  targetSdk notice, overdraw, plurals, locked orientation); revisit only if moving to release
  hardening.
- `CastKeepAliveService` foreground notification verified with Google Cast only (AirPlay uses
  the media3 session notification, unverified).
- `MainActivity.openExternal` self-exclusion verified via behavior (no chooser shown when one
  other handler exists; app not launched); explicit chooser list not re-checked on phone.
- **Login/session:** cookies only cover the stream URL's own host (same host only); a CDN on
  another host needing its own cookie is not covered. Sites whose login does not work in a
  WebView (some bot checks) cannot be used with the overlay.
- **Casting test pages:** fMP4 pages list `init.mp4` as a `Video` candidate (noise; tuning
  candidate). DASH `.mpd` is not playable on Chromecast's Default Media Receiver (load
  accepted, then IDLE error 4; the panel shows "Connected" — add an unsupported hint later).
  One Cast start right after stopping a previous cast failed transiently with `error=2156`
  (`session ended error=2156`); retry worked. A first VIP HLS cast after login got no load
  callback for 30 s; the retry loaded in 3.4 s.
- **Test pages** (`testpages/`) are dev-only, not in the APK. AirPlay/DLNA still need real
  receivers for hardware verification.
- **Live streams (verified with NPR):** `https://npr-ice.streamguys1.com/live.mp3` (Icecast
  MP3, endless) and `https://npr-hls.streamguys1.com/npr/live.aac/playlist.m3u8` (live
  audio-only HLS) both cast through Proxy to Basement TV: load accepted, PLAYING state,
  duration -1, position advances, stop works. The live MP3 shows the headphones artwork
  (camera at 4/15/30 s); live audio-only HLS shows black (receiver limitation above).
- **Audio:** progressive audio (MP3/M4A streams, local audio) shows the generated headphones
  artwork reliably on a Chromecast TV (camera-verified for 90 s clips). Audio-only HLS plays
  with a BLACK TV screen on Chromecast: the Default Media Receiver treats HLS as video and
  ignores metadata artwork (it still fetches `/art`). A possible future fix is to render the
  icon inside the Phase 5 video pipeline. AirPlay/DLNA artwork is wired but untested on real
  receivers.
