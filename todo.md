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

## Phase 4 — Release & Public Repo (not started; only after device testing works)

- [x] MIT `LICENSE` and `README.md` drafted locally (repo not created yet).
- [ ] Release signing config (keystore, not committed), `assembleRelease`, shrink/ProGuard rules
      verification, versionName/versionCode.
- [ ] Create public GitHub repo under MIT, push source, attach APK to a Release — ONLY after the
      user confirms (do not create/push without explicit request).
- [ ] Tag `v0.1.0`.

## Known Unverified / Follow-ups

- AirPlay (discovery, connect, playback, PIN/password prompt, media3 notification/background) and
  DLNA playback are not yet tested against a real receiver. No AirPlay or DLNA renderer was
  visible on the current LAN. Test when an AirPlay or DLNA TV/renderer is available.
- Cast Default Media Receiver requires Play Services on the phone; emulator/device without Play
  Services will show the "no devices found" path.
- `targetSdk 37` bump (if ever) needs `ACCESS_LOCAL_NETWORK` runtime permission (see `agents.md`).
- 14 lint warnings accepted for v1 (11 dependency/tool updates, targetSdk notice, overdraw,
  plurals); revisit only if moving to release hardening.
- `CastKeepAliveService` foreground notification verified with Google Cast only (AirPlay uses
  the media3 session notification, unverified).
- `MainActivity.openExternal` self-exclusion verified via behavior (no chooser shown when one
  other handler exists; app not launched); explicit chooser list not re-checked on phone.
