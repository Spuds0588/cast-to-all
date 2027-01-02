# agents.md — AI Coding Agent Guidelines for Cast to All

> Read this file, `todo.md`, and `history.md` before any work. Update `todo.md` and
> `history.md` aggressively after each step, finding, or decision. Never backtrack silently:
> record why a choice changed.

## 1. Project Identity

- **Name:** Cast to All
- **Package / applicationId:** `dev.casttoall.app`
- **Type:** Android app (Kotlin, Gradle Kotlin DSL, ViewBinding, AppCompat + Material Components)
- **MVP goal:** Share or paste a video page / stream URL / local media file, sniff the stream,
  proxy it locally when needed (CORS + header injection + HLS rewrite), and cast it to
  **Google Cast (Chromecast)**, **AirPlay 2**, or **DLNA/UPnP** receivers with no app on the TV.
- **UI language:** minimalist black background with white elements (dark-theme power users).
- **License:** MIT.

## 2. Role & Engineering Principles

- **YAGNI strictly enforced.** Do NOT add a full browser UI (tabs, bookmarks, history, home
  page, ad-block lists), accounts, analytics, DRM bypass, screen mirroring, server-side
  rendering, FFmpeg transcoding, or a Play-Services-free flavor in v1.
- **Prefer simple, concise solutions.** Kotlin stdlib + coroutines + ViewBinding. No Hilt/Dagger,
  no Room, no RxJava, no Jetpack Compose.
- Every feature must serve: **Ingress -> Sniff/Proxy -> Cast**.
- Read the relevant files first, then edit. Keep changes scoped to the request.

## 3. Hard Technical Constraints (Do Not Violate)

1. **SDK levels:** `minSdk = 24`, `targetSdk = 35`, `compileSdk = 37`.
   - `compileSdk 37` is required by `airkast 0.6.0` (AAR metadata).
   - `minSdk 24` is required by `play-services-cast-framework 23.0.0` (spec originally said 23;
     raised because the pinned Cast SDK declares minSdk 24).
   - If `targetSdk` is ever bumped to 37 (Android 17), add `ACCESS_LOCAL_NETWORK` and request it
     through `LocalNetworkPermission(context)` before airkast/DLNA discovery.
2. **Toolchain (verified on this machine):**
   - Gradle 9.6.1 (wrapper), AGP **9.3.1**, Kotlin Gradle plugin **2.4.21**.
   - `gradle.properties` MUST keep `android.builtInKotlin=false` and `android.newDsl=false`:
     - Cast SDK 23.0.0 ships Kotlin **2.4 metadata**; AGP 9.3.1's built-in Kotlin (2.2.10)
       cannot read it, so the project uses KGP 2.4.21 instead of built-in Kotlin.
     - The legacy `org.jetbrains.kotlin.android` plugin requires the legacy AGP DSL
       (`android.newDsl=false`).
   - JDK 17 at `~/android-dev/jdk-17`; Android SDK at `~/android-dev/sdk`
     (platforms android-35/36/37.0, build-tools 35/36/37). `local.properties` holds `sdk.dir`
     (gitignored). Set `JAVA_HOME` when invoking Gradle.
   - Java/Kotlin bytecode target: 11 (`kotlin { compilerOptions { jvmTarget = JVM_11 } }`).
   - If AGP is later upgraded to a version bundling Kotlin 2.4+ (e.g. AGP 9.6+), the project can
     go back to built-in Kotlin (`android.builtInKotlin=true`, `android.newDsl=true`, drop the
     Kotlin plugin). Verify first; do not mix.
3. **Pinned dependency versions (do not drift without a recorded reason):**
   - `io.github.aivanyuk:airkast-android:0.6.0` (Maven Central)
   - `io.github.aivanyuk:airkast-media3:0.6.0` (Maven Central)
   - `androidx.media3:media3-common:1.11.1`, `androidx.media3:media3-session:1.11.1`
   - `com.google.android.gms:play-services-cast-framework:23.0.0`
   - `androidx.mediarouter:mediarouter:1.9.1` (pinned to avoid `BadParcelableException` and
     output-switcher race crashes)
   - `com.squareup.okhttp3:okhttp:4.12.0`
   - `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2`
   - `androidx.appcompat:appcompat:1.7.1`, `com.google.android.material:material:1.12.0`,
     `androidx.core:core-ktx:1.13.1`, `androidx.lifecycle:lifecycle-runtime-ktx:2.10.0`
   - `com.hierynomus:smbj:0.15.0` (Apache-2.0) + `org.slf4j:slf4j-nop:2.0.18` (SMB2/SMB3
     network shares; slf4j-nop keeps smbj from logging to logcat)
   - `org.json:json:20240303` (unit-test only, for `GitHubReleaseParser` tests)
4. **AppCompat theme requirement:** `MainActivity` extends `AppCompatActivity` with an
   AppCompat-compatible Material theme so `MediaRouteButton` / Cast dialogs never crash.
5. **airkast lifecycle rule:** `Airkast` and `AirkastPlayer` MUST be process-wide singletons in
   `CastToAllApp`, never owned by an Activity or by `AirkastSessionService`. The service only
   hosts the `MediaSession`.
   - Preserve `identity.deviceId` across launches (`Airkast(context)` default does this from
     `ANDROID_ID` + package).
6. **Proxy & network rules:**
   - `LocalHttpProxy` emits `Access-Control-Allow-Origin: *` and answers `OPTIONS` preflight on
     every route (needed for Chromecast Default Media Receiver and LG webOS AirPlay).
   - Every request must carry the per-session random path token; otherwise `403`.
   - Bind the proxy to the Wi-Fi/Ethernet IPv4 address on an ephemeral port. Restart it if the
     IP address changes. Refuse when no LAN address exists.
   - Never buffer large media in RAM; stream with bounded (32 KB) buffers.
   - Never log raw cookies, authorization tokens, or AirPlay PINs/passwords. Log presence/len.
   - `DlnaBackend` XML-escapes URLs and titles (`&` -> `&amp;`, etc.) before embedding them in
     SOAP `AVTransport` XML. SOAP action goes in the `SOAPACTION` header.
7. **Verified library API facts (do not re-research):**
   - **airkast 0.6.0:**
     - `io.github.aivanyuk.airkast.android.Airkast(context) { logger = ... }` is a factory
       function returning `io.github.aivanyuk.airkast.Airkast`.
     - `io.github.aivanyuk.airkast.android.ReceiverDiscovery(context, logger)`:
       `receivers: Flow<List<Receiver>>` (scan while collected), `known: StateFlow`.
       `Receiver` has `name, host, port, properties, id, model, isSupported, compatibility, audioCompatibility`.
     - `io.github.aivanyuk.airkast.media3.AirkastPlayer(context, airkast) { ... }` returns a
       media3 `Player` with `connection: StateFlow<Connection>` (`Idle`, `Connecting`,
       `AwaitingSecret`, `Connected`, `Streaming`), `connect(receiver, pairWith)`,
       `enterSecret(value)`, `disconnect()`, `session`.
     - `io.github.aivanyuk.airkast.media3.AirkastSessionService`: abstract `MediaSessionService`;
       subclass with `override val player: AirkastPlayer`. Manifest needs
       `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `foregroundServiceType="mediaPlayback"`
       and intent-filter action `androidx.media3.session.MediaSessionService`.
     - **Starting the playback service:** connect a media3 `MediaController` with
       `SessionToken(app, ComponentName(app, AirPlayPlaybackService::class.java))`. The
       `CastToAllApp` holds this controller for the process lifetime; it starts the service,
       whose MediaSession shows the cast notification while playing.
     - `Airkast.connect(receiver, ask)` handles `NeedsPin`/`NeedsPassword` discovered receivers
       automatically through `AirkastPlayer.connect(receiver)`; `AwaitingSecret(receiver, secret, rejected)`
       drives the prompt; wrong secrets keep the prompt and increment `rejected`.
     - `MediaFormat.of(url, mimeType)` -> `Hls` or `File`. airkast does NOT support MPEG-DASH
       (`.mpd`), AirPlay 1-only receivers, "Current User" receivers, or Apple TV (unverified).
     - `AirkastException` subclasses: `PairingFailed`, `SecretRejected`, `Rejected`, `Timeout`,
       `Unreachable`, `UnexpectedReply`, `Disconnected`, `MasterUnreadable`, `NotPermitted`,
       `DiscoveryFailed`.
     - `Airkast.Logger` is a fun interface `log(level, tag, message, error)` with `minLevel`.
   - **Google Cast SDK 23.0.0:**
     - There is NO `CastOptionsProvider` class. Implement
       `com.google.android.gms.cast.framework.OptionsProvider` (`getCastOptions`,
       `getAdditionalSessionProviders`) and register it in the manifest with meta-data
       `com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME`.
     - Default receiver id: `com.google.android.gms.cast.CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID`.
     - Discovery/routes: `CastContext.getSharedInstance(context).mergedSelector` +
       `MediaRouter.getInstance(context)` (`addCallback(selector, cb, CALLBACK_FLAG_REQUEST_DISCOVERY)`,
       `getRoutes`, `selectRoute`).
     - Session: `CastContext.getSharedInstance().sessionManager` with
       `SessionManagerListener<CastSession>`. In 23.0.0 `onSessionStarted(session, sessionId)`
       and `onSessionResuming(session, sessionId)` take a **non-null `String`**.
     - **`MediaMetadata` has no `Builder` in 23.0.0.** Use
       `MediaMetadata().apply { putString(MediaMetadata.KEY_TITLE, title) }`.
     - Load: `RemoteMediaClient.load(MediaLoadRequestData.Builder().setMediaInfo(MediaInfo.Builder(url)
       .setContentType(mime).setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
       .setMetadata(metadata).build()).setAutoplay(true).build())`.
     - Controls: `remoteMediaClient.play()/pause()/seek(ms)/stop()`,
       `MediaStatus.PLAYER_STATE_IDLE/PLAYING/PAUSED/BUFFERING/LOADING`,
       `RemoteMediaClient.registerCallback/unregisterCallback(Callback)` (`onStatusUpdated`,
       `onQueueStatusUpdated`), `addProgressListener(ProgressListener, intervalMs)`,
       `getApproximateStreamPosition()`, `getStreamDuration()`.
     - `MediaRouteButton.setRouteSelector(...)`; tint with `app:mediaRouteButtonTint="@color/white"`.
   - **Renames from the original master doc:** project codename `ShareCast` became
     **Cast to All**; log tags are `[CastToAll:<Module>]`; classes live under
     `dev.casttoall.app`.

## 3b. Login / Session Carryover (verified)

- The hidden sniffer WebView and the visible sign-in overlay WebView share the WebView
  `CookieManager` jar. `SnifferEngine` captures `Cookie` from the request headers or, as a
  fallback, `CookieManager.getInstance().getCookie(url)`; the candidate stores it in `headers`.
  Cookies are never logged (only `cookie(len=N)` via `AppLog.headerSummary`).
- Sign-in flow: the `Sign in to page` button (`signInButton`) in the wizard WEB step
  (`MainActivity.startSignIn` / `showSignIn`) opens a
  full-screen `Dialog` with its own WebView (`dialog_sign_in.xml`) at the last sniffed page URL.
  The user logs in; **Done** closes the overlay and calls `openUrl(targetUrl)`, which re-sniffs
  the page with the session cookies (in wizard PAGE mode it sets the URL field and reopens the
  page preview via `openPagePreview(targetUrl)` instead). Cancel/Back closes without reloading
  (Back navigates the overlay WebView first).
- At cast / Open time `MainActivity.freshHeaders(candidate)` merges a fresh
  `CookieManager.getCookie(streamUrl)` over the captured headers.
- `LocalHttpProxy.setProfile(headers, host)` keeps only Referer/Origin/User-Agent/Cookie and
  stores `cookieHost`. `handleProxy` sends `Cookie` **only** when the upstream host equals
  `cookieHost`; other profile headers go to every upstream host. Do not remove this scoping:
  it prevents leaking site session cookies to third-party CDNs. Known limitation: HLS child
  URLs on a *different* host that need their own login cookie are not covered (use a signed
  URL / token instead).
- Tested on the S7 edge with `testpages/` VIP page: login -> Done -> `cookie(len=34)` captured
  for protected HLS + MP4 -> cast to Basement TV -> proxy fetched master/variant/segment with
  the cookie upstream (all 200); camera showed the test video playing for both protected HLS
  and MP4.

## 3c. Synthetic Test Pages (`testpages/`)

- `python3 testpages/server.py` binds `127.0.0.1:8099` (first run generates ~2.4 MB of media
  with ffmpeg into `testpages/media/`, gitignored). On the phone, use
  `adb reverse tcp:8099 tcp:8099` and share `http://127.0.0.1:8099/pages/<name>.html`.
  The phone proxy reaches the server through `adb reverse`; the Chromecast only talks to the
  phone proxy on the LAN, so no LAN binding is needed (stay on 127.0.0.1).
- Test account: `demo` / `demo123` (`cta_session` cookie, in-memory sessions). Server restart
  logs everyone out. Routes: `/hls/vip/*` + `/vip/*` need the cookie; `/hls/hotlink/*` needs
  Referer from `/pages/hotlink.html`; `/hls/token/*` needs `?token=SECRET123` on every URL;
  `/nocors/hls/*` has no ACAO header; `/login`, `/logout`.
- Pages: simple, hls, encrypted (AES-128 EXT-X-KEY), fmp4 (EXT-X-MAP), multi, relative,
  iframe, dash (.mpd), click-to-play, hotlink, token, nocors, blob (not castable), vip,
  audio-hls, audio, slideshow (live clock page with no media streams, for page casting).
- Verified sniffing on all pages. Camera + log verified playback on Basement TV via Proxy for:
  simple MP4, multi-variant HLS, AES-128 (key fetched via proxy), fMP4 (`EXT-X-MAP` init +
  .m4s), relative, iframe, multi-media, click-to-play, hotlink (Referer), token chain, nocors,
  and the login-protected VIP HLS + MP4 after overlay sign-in (proxy sends `cookie(len=34)`).
  `blob.html` lists no streams (expected).
- DASH `.mpd` is NOT playable on the Chromecast Default Media Receiver: the manifest is
  sniffed and fetched (200, `application/dash+xml`), load is accepted, then MediaStatus goes
  IDLE with `idleReason=4` (error) and the TV shows the cast error icon. `updateFromMediaStatus`
  maps IDLE to `PlaybackStatus.IDLE`, so the app panel shows "Connected ..." instead of an
  error; consider an "unsupported on Chromecast" hint/error mapping later. AirPlay rejects
  `.mpd`; DLNA untested.
- AES-128 test key must be exactly 16 bytes: the original `enc.key` was 18 bytes and the
  receiver rejected the stream (IDLE error 4). `server.py` now writes `casttoalldemokey`
  (16 bytes) and `--regen` re-encrypts the segments. If you change it, check
  `stat -c%s testpages/media/hls/enc/enc.key` = 16.
- Known tuning items: fMP4 pages surface `init.mp4` as a `Video` candidate (noise); a Cast
  session start right after stopping another cast can transiently fail with error `2156`
  (retry works; likely the previous session still closing); the direct CASTV2 path hit the
  same transient right after a stop as `LAUNCH_ERROR SYSTEM_ERROR` (Session 20 now retries
  LAUNCH up to 2 times, 1.2 s apart); a first VIP HLS cast after login
  sat 30 s with no load callback and loaded in 3.4 s on retry; AirPlay/DLNA still need real
  receivers.
- Test-harness tips: stream cards are whole-card clickable (tap the `candidateTitle` node; the
  old per-row Cast/Proxy/Direct/Open buttons are gone). Selecting a card opens the wizard CAST
  step whose Cast to list is inline (`castDevicesContainer`, row ids `deviceName`/
  `deviceDetail`/`deviceProtocol`); the only remaining `DevicePickerSheet` is the page-cast
  overlay Cast button. Session 20 made both the CAST list and the page-cast sheet multi-select
  (`deviceCheck`, `castSelectedButton`, `sheetCastButton`); clear both `/sdcard/ui.xml` and the
  local pulled copy before each dump,
  or a failed dump returns the previous screen (e.g., a stale sheet/dialog).

## 3d. Audio Casting (verified)

- Audio candidates (`MediaKind.AUDIO`, `audio/*` mime) show a white headphones icon on a black
  square: `ic_audio.xml` (headphones vector), `bg_audio_icon.xml`, `ImageView candidateIcon` in
  `item_candidate.xml` (GONE for non-audio).
- `util/AudioArtwork.png(context)` renders a 640x640 PNG on the device (black canvas + white
  headphones vector at 380dp centered), cached per process. No image asset files.
- `LocalHttpProxy` route `/<token>/art` returns the default headphones PNG (token required,
  CORS, `Cache-Control: public, max-age=86400`, logs `served audio artwork len=N` at debug).
  `Session.artworkUrl`.
- **Source artwork (`util/PageIcons`, `util/SourceArtwork`, Session 23):** for non-local audio
  and HLS casts, `MainActivity.sourceArtworkId` resolves `candidate.pageUrl` (else the stream
  URL). `SourceArtwork.png(context, candidate)` fetches the page HTML on an IO dispatcher
  (OkHttp, 2 s connect / 3 s read / 5 s call timeout), parses links with `PageIcons` (pure
  parser: `apple-touch-icon*` first, then `icon`/`shortcut icon` largest-first, skips SVG/
  data/blob, then `og:image`/`twitter:image`; relative URLs resolved against final page URL),
  tries origin `/favicon.ico`, then the stream origin's `/favicon.ico` if different. Decodes
  PNG/JPEG/WebP via BitmapFactory and basic ICO (PNG entries plus uncompressed 32/24/8-bit
  BMP DIB), renders 640x640 PNG on black (logo area 440 px; white rounded tile behind dark or
  mostly transparent logos), caches up to 12 PNGs by source URL. Logs host, dimensions and
  byte count only. Returns null when nothing usable is found (caller keeps headphones).
- `LocalHttpProxy.putArtwork(png)` stores up to 16 PNGs keyed by a random 16-hex id;
  `/<token>/art/<id>` serves it (404 unknown; logs `served source artwork id=.. len=..`), with
  `Session.artUrl(id)`. `CastMedia.artworkId: String?` carries the id. AirPlay
  `setArtworkData` uses `artworkPng(id)` when present, else `AudioArtwork.png(app)`. The proxy
  URL carries `&art=<id>`; rewritten audio-only HLS URLs carry `&a=<id>` so wrapped segments
  and masters keep the source artwork. `IconVideo` caches YUV/frames per artwork id
  (`encodeFrames(context, count, artworkId, artworkPng)`) and centers the 640x640 artwork on
  the 1280x720 frame; fallback headphones when no id/PNG.
- `CastMedia` has `artworkUrl: String? = null`, `artworkId: String? = null`, and `isAudio`.
  `resolveForCast` passes `session.artUrl(id)` when source artwork exists, else
  `session.artworkUrl` for local/fallback audio; for Direct audio/HLS it calls
  `ensureStarted()` only to host the artwork (null if no LAN IP; cast still works).
- Receivers:
  - Google Cast: `MediaMetadata()` + `KEY_TITLE` + `WebImage(Uri.parse(artUrl))`. Cast SDK
    23.0.0 does NOT expose `MediaMetadata.METADATA_TYPE_*` constants (compile error); default
    metadata type works and Default Media Receiver fetches the image for audio loads.
  - AirPlay: `MediaMetadata.Builder().setTitle(...).setArtworkData(AudioArtwork.png(app))` plus
    `setArtworkUri` when an art URL exists. airkast `HandoffPlayer` reads `metadata.artworkData`
    bytes for AirPlay artwork. `setArtworkData` is media3 `@UnstableApi`: annotate the call site
    with `@androidx.annotation.OptIn(UnstableApi::class)` or lint fails with an error.
  - DLNA: `DlnaSoap.didlLite(title, url, mime, artworkUrl)` adds `<upnp:albumArtURI>`; pass
    `media.artworkUrl` from `DlnaBackend` via `setAvTransportUri`.
- `wantsArtwork(kind)` (`AUDIO` or `HLS`) in `MainActivity` sets `CastMedia.artworkUrl`; Cast
  adds `WebImage` whenever `artworkUrl != null` (not only for audio); AirPlay attaches artwork
  bytes for `isAudio || isHls`. Video HLS still displays fullscreen with this metadata.
- Audio-only HLS: the receiver fetches `/art` and reports PLAYING, but the TV stays BLACK.
  Default Media Receiver treats HLS as video and ignores metadata artwork. Receiver
  limitation; metadata cannot give audio-only HLS a visual. Planned fix: Phase 5 video
  wrapper (static H.264 icon frame + same audio packaged as HLS, served by the proxy).
- Endless/live streams work through the proxy. Verified with NPR:
  `https://npr-ice.streamguys1.com/live.mp3` (Icecast, audio/mpeg, no Content-Length) and
  `https://npr-hls.streamguys1.com/npr/live.aac/playlist.m3u8` (master -> live chunks.m3u8
  with .aac segments). The proxy streams until upstream closes (no overall timeout; OkHttp
  readTimeout 30 s per read; responses without Content-Length use Connection: close).
  Chromecast reports PLAYING with `dur=-1` and an advancing position. Live MP3 shows the
  generated artwork (camera at 4/15/30 s); live audio-only HLS is black as above. Live
  seeking only works inside the receiver's buffered window.
- Camera framing can change (the webcam has moved several times): capture a full frame with
  `ffmpeg -f v4l2 -i /dev/video0 -frames:v 1 -vf scale=960:540` to locate the TV, then crop.
  Latest crop (after the 2026-12-30 host restart): `crop=270:180:560:540,scale=810:540` on
  the 1280x720 stream (TV screen, lower-center).
- Verified on the S7 edge (Basement TV only): `audio.html` -> two Audio candidates with icon;
  `audio.m4a` via Proxy played with Chromecast fetching `/art` twice; `audio-hls.html` played
  (5 audio-only segments fetched); local MP3 via MediaStore URI played (`local 206` + art).
- Local-file test tip: `am start --eu EXTRA_STREAM content://media/...` does NOT grant URI read
  on API 26 (proxy `/local` returns 404 and logcat shows a MediaProvider SecurityException).
  Use `am start -f 0x1 -a android.intent.action.VIEW -d content://media/external/audio/media/<id>
  -t audio/mpeg -n dev.casttoall.app/.MainActivity` (real `am start ... EXTRA_STREAM`-style
  shares work when the sender grants the URI). File-picker grants arrive via DocumentsUI.
- Camera-on-TV verification (host webcam aimed at Basement TV; only Basement TV cast to):
  frames captured with `ffmpeg -f v4l2 -i /dev/video0 -frames:v 1 -vf
  crop=330:230:580:450,scale=990:690` (TV fills that crop). Test media is 30 s video /
  90 s audio (`testpages/server.py`) so casts last long enough to review.
  - Progressive audio shows the artwork reliably: M4A visible t=1..75 s; MP3 at 2, 8, 16 s;
    local MP3 at 3 s. An idle TV shows Chromecast Backdrop.
  - `GoogleCastBackend.updateFromMediaStatus` logs `media status state=N idle=N pos=N dur=N`
    (seen: 5=LOADING, 4=BUFFERING, 2=PLAYING). Default Media Receiver ignores artwork for
    HLS video and audio-only HLS.
  - `uiautomator dump` can fail while a cast UI is animating and leave the old
    `/sdcard/ui.xml`, which looks like the device sheet reopened. Delete the file before
    dumping and check the result; stop via the panel button (content-desc Stop casting,
    ~652,1112 on 720x1280).
- Do not log artwork bytes or cookies. `AppLog` summary only.

## 3e. Page Cast (Slides PNG), Live Screen Share & Audio-Only HLS Wrapper (Phase 5, verified)

- **Page cast flow (slides only, Session 14; source split Session 17; PDF/ODP Session 18):**
  SOURCE row `sourcePageRow` (`Whole web page`) -> PAGE step (`webMode = PAGE`) -> enter a page
  link and tap go/Enter -> `MainActivity.openPagePreview(url)` -> `startPageCastOverlay(url)`
  opens the fullscreen landscape overlay (`pageCastOverlay` in `activity_main.xml`: preview
  `pageWebView`, PDF `pdfPageView` ImageView, and `pageCastBar` with title + Cancel/Stop +
  Cast; see 3g for the `sourceSlidesRow` PDF/ODP path). There is no Cast page button in the
  stream step (Session 17 removed `pageCastButton`). Cast -> `DevicePickerSheet` (title `Page ·
  <host>` for web pages, or the file name for PDF/ODP). The page-cast video
  mode, `Slides`/`Video` toggle, `castHeartbeat` view and animator, `PageCastMode`,
  `PageCastEncoder` and `PageCastService` were removed in Session 14 (live screen share
  replaces video mode). Page cast is Chromecast only; picking AirPlay/DLNA shows
  `status_page_cast_needs_chromecast` and keeps the preview open.
  - **Slides (PNG):** picker -> `PageCastController.requestStart` ->
    `LocalHttpProxy.createImageChannel`; `MainActivity` snapshots the window with `PixelCopy`
    (API 26+; `View.draw` into a software Canvas on API 24/25) every 500 ms while casting (first
    capture 300 ms after start, paused in `onPause`, resumed in `onResume`). `PageSnapshotGate`
    accepts a frame when it differs from the last sent frame by > 0.1% of pixels and the page
    settled (two equal polls) or after 3 changing polls in a row (animated pages get ~0.8 fps).
    The PNG is encoded on `Dispatchers.Default`, then `publishImage()` stores it in an
    `ImageCastChannel` (new generation per slide) and calls `castManager.cast` with
    `/<token>/img/<id>/<gen>.png`, `image/png`, `CastMedia.isImage`
    (`MediaInfo.STREAM_TYPE_NONE`, no metadata). A `snapshotToken` discards PixelCopy callbacks
    and encodes from an ended session. Default Media Receiver reports a displayed still image
    as `state=3` (PAUSED) with `pos=0 dur=0`; each slide is a replace `LOAD`, so a short gap is
    possible. While casting, `pageCastBar` is `GONE` and system bars are re-hidden every 750 ms
    and on window focus (`setPageCastSystemBarsHidden`), so the page fills 1280x720 (WebView
    `[0,0][1280,720]`). Stop with Back, preview Stop, or Stop in the Cast notification.
  - **Watchdog:** `PageCastController` (500 ms ticks, 25 s start timeout) matches the active
    cast by protocol + device id OR name + title (route id from the picker differs from Cast
    SDK device id). For test-image sessions (`testImageMode`) the timeout message is
    `network_test_timeout` (`The display did not respond.`) and the ended log says
    `cast session ended; stopping test image`.
  - **Real-site check (Session 15):** example.com, Wikipedia, Hacker News, GitHub repo, BBC
    News and timeanddate loaded in the sniffer and preview and cast as 1280x720 PNGs (79–757
    KB; `slide sent gen=1`, image served twice, state 5 -> 3; viewed PNGs matched the phone
    page). Scrolling Wikipedia in the preview while casting sent gen=2..4 and the TV image
    followed. Only the top viewport is shown until scrolled; animations/videos still need
    Share screen. timeanddate's ad video was also listed by the sniffer (noise).
- **Live screen share (whole screen + audio, >=27 fps, Session 14):** SOURCE row
  `sourceScreenRow` (`Share screen`) -> wizard CAST step (Screen share target, inline Cast to
  list) -> `MainActivity.startScreenShareToDevice(device)` (Session 16; replaced top-bar
  `screenShareButton` + `DevicePickerSheet`; row renamed Session 17) ->
  `RECORD_AUDIO` runtime permission if not granted -> MediaProjection consent ->
  `ScreenShareController` (`screenshare/`) -> `ScreenShareService.launch` (foreground service on
  all API levels, notification id 4202/channel `casting`, title "Sharing screen", text
  "Sharing screen to <device>", Stop action; `mediaProjection` type on API 29,
  `mediaProjection|microphone` on API 30+). Service extras: resultCode/resultData, protocol,
  device, title, width, height, dpi. `ScreenShareService` notification Stop calls
  `screenShare.stop()` + `castManager.stop()`; service `onDestroy` stops a still-running
  session. `ScreenShareController.requestStart` rounds width/height to even numbers and logs
  `screen share requested WxH dpi=D -> device (protocol)`. Manifest permissions:
  `RECORD_AUDIO`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`.
  `CastMedia` live HLS title "Screen share".
  - **Capture pipeline:** `MediaProjection.createVirtualDisplay(AUTO_MIRROR)` sized from
    `resources.displayMetrics` (720x1280 @ 320 dpi on the test phone) with the surface from
    `MirrorRenderer` (`screenshare/MirrorRenderer.kt`). `MirrorRenderer`: EGL14 context on a
    `ScreenShareGL` thread; OES texture + `SurfaceTexture(width, height)`; frame-available
    listener (HandlerThread handler) sets a flag; every loop tick calls `updateTexImage` when
    a frame is available, draws a full-screen quad with a GLES2 external-OES shader, sets
    `eglPresentationTimeANDROID` (monotonic ns), `eglSwapBuffers` with swap interval 0, paced
    to 30 fps by `LockSupport.parkNanos`; clears to black before the first frame;
    `mirror.inputSurface` goes to `createVirtualDisplay`; `mirror.release()` stops the thread,
    destroys EGL surfaces/context and releases SurfaceTexture/Surface. **Lesson:**
    MediaProjection only produces buffers when the screen changes and the S7 edge encoder does
    not repeat previous frames reliably — static screens dropped to 1–17 fps (`frames=3..35`)
    and the receiver froze (`state=2 rate=0.0`). EGL re-drawing keeps every segment >=30 fps on
    static and moving screens. Logs: `mirror renderer started WxH fps=30`, `mirror renderer
    stopped frames=N`, debug `mirror frames drawn=N` every 300 frames. `LiveEncoder`
    (`live/LiveEncoder.kt`, renamed from `PageCastEncoder`; H.264 Surface, 3 Mbps, 30 fps
    hint, 1 s auto I-frame, IDR requested `120 ms` before each 2 s grid on encoder PTS,
    `KEY_REPEAT_PREVIOUS_FRAME_AFTER` = 1/30 s fallback). `LiveSegmenter`
    (`live/LiveSegmenter.kt`, moved from `pagecast/`): video + audio; `onAudioFrame()` queues
    ADTS AAC frames, each 2 s publish passes pending audio to
    `TsMuxer.muxSegment(..., audioSampleRate)`; queue capped at 10 s; segment log
    `seq idx frames fps audio dur wall content keyOff bytes`; finish log
    `segmenter finished segments=N dropped=D audioFrames=A droppedAudio=X`. `LiveHlsChannel`
    and the `/<token>/live/<id>/index.m3u8` + `seg<N>.ts` proxy routes are unchanged.
  - **Audio:** `live/AudioCapture` (needs `RECORD_AUDIO`): API 29+ uses
    `AudioPlaybackCaptureConfiguration.Builder(projection)` with `USAGE_MEDIA`, `USAGE_GAME`,
    `USAGE_UNKNOWN` and `AudioRecord.Builder.setAudioPlaybackCaptureConfig` (44.1 kHz stereo
    16-bit PCM); Android 8–9 has no playback-capture API, so it falls back to microphone
    (`MediaRecorder.AudioSource.MIC`, 44.1 kHz mono) — the runtime permission dialog says
    "record audio". Playback capture fails -> warning, tries microphone; mic fails -> share
    continues video-only with a warning. `live/AacEncoder` (MediaCodec `audio/mp4a-latm`,
    AAC-LC, 128 kbps) drains raw access units and wraps each in ADTS via
    `Adts.frame(rawAac, sampleRate, channels)` (7-byte header, profile LC, VBR fullness
    0x7FF). `LiveSegmenter` stamps audio PTS from sample counts per segment (audio frames are
    bucketed by arrival into the segment that publishes next). Logs: `audio capture started
    mode=playback|microphone sampleRate=44100 channels=N bitrate=128000 buffer=N`, `audio
    capture stopped`; early loop end logs a warning.
  - **Stop/cleanup:** in-app Stop casting / cast notification Stop / screen-share
    notification Stop / cast watchdog all end the session. `finishInternal` releases
    VirtualDisplay and stops MediaProjection on main, stops `ScreenShareService`, then on IO:
    `audio.stop()` -> `mirror.release()` -> `segmenter.finish()` -> `encoder.release()` ->
    `removeLiveChannel` -> `onEnded` on main. Logs: `screen share stopped (stopped)`, `audio
    capture stopped`, `mirror renderer stopped frames=N`, `segmenter finished ...`, `live
    channel removed`; `cast session ended; stopping screen share` when the cast ended first.
    Verified logs only (Session 14): 63 segments across ~2 min (Chrome slideshow moving,
    launcher static, app switch): `frames=61..78` (`fps=30..39`, none < 27), `audio=76..97`,
    0 misses/warnings, receiver progress rate 1.0 state 2, 0 notifications after stop, Emby pid
    alive.
  - **Mid-share rotation (Session 15):** a fixed `VirtualDisplay` keeps its created size: after
    rotating, the new display orientation is scaled down and letterboxed in the centre of the
    old frame (verified: landscape screen shrunk inside a 720x1280 stream). Fix: a
    `DisplayManager.DisplayListener` on `Display.DEFAULT_DISPLAY` reads `getRealMetrics()`;
    when the even-rounded size differs from `frameWidth/frameHeight`, `reconfigure()` keeps the
    MediaProjection and restarts the pipeline: stop old audio/MirrorRenderer/segmenter/encoder,
    new `LiveHlsChannel` + encoder + MirrorRenderer at the new size,
    `virtualDisplay.resize(w, h, dpi)` + `setSurface(new mirror surface)`, new audio capture,
    `castManager.cast(new live URL)` (Cast reuses the connected session, replace LOAD), then
    remove the old channel. Watchdog skips checks while `reconfiguring`; a rotation during the
    restart is stored in `pendingDims` for the rebuild; `registerDisplayListener` also calls
    `maybeReconfigureForDisplay` once at start; `finishInternal` unregisters the listener and
    resets the fields. Logs: `display changed WxH -> WxH; restarting stream`, `encoder
    restarted`, `mirror renderer restarted`, `screen share restarted WxH url=...`. Verified on
    Basement TV by decoded frames from the proxy TS: portrait 720x1280 full screen -> rotate ->
    1280x720 full screen (segments fps 32–40, audio 78–96, receiver PLAYING rate 1.0) -> rotate
    back -> 720x1280 full screen. Timeline: rotation -> new URL in 0.5 s -> seg0 at 2.8 s ->
    load accepted at 7.2 s -> PLAYING rate 1.0 at 9.6 s (about 10 s pause on TV; fresh channel
    waits for 3 segments before the first playlist). A button cannot rotate other apps'
    screens and a forced stream-shape toggle would only letterbox, so auto-detect is used;
    rotation depends on the system display actually rotating (auto-rotate on or app requests
    landscape) — if the phone stays portrait the stream stays portrait.
  - **Not verified:** TV picture/audio by ear (camera off); `AudioPlaybackCapture` on Android
    10+ hardware (phone is API 26, mic path only) including its restart on rotation; TV audio
    decode; AirPlay/DLNA screen share; runs > ~2 min.
- **Slides image channel:** `ImageCastChannel` keeps only the newest PNG; `/<token>/img/<id>/
  <gen>.png` returns it only for the current generation (`Cache-Control: no-store`), older
  generations 404, unknown channels 404. Logs: `image channel created/removed`, `slide cast
  requested`, `slide cast channel ready`, `slide sent gen=N bytes=B`, `load media ...
  image=true`, proxy `image served id=.. gen=N len=B` / `image miss ...`. No screen capture in
  this mode; PNG is 1280x720 (window size), ~20–30 KB for the slide test page and 79–757 KB
  for the real sites tested in Session 15.
- **Live HLS constraints (found on Basement TV, Chromecast Default Media Receiver = Shaka):**
  - Shaka anchors its live edge on the newest segment of the **first** playlist it parses and
    moves it with wall-clock time; with a 1-segment first answer it stalls after 1–2 segments
    even while polling the playlist. Fix: wait for 3 segments before the first playlist response,
    hide the newest segment in that response (`HOLD_BACK_FIRST_SEGMENTS = 1`), list all segments
    in later responses; ring `MAX_SEGMENTS = 16`; `#EXT-X-TARGETDURATION` = ceil(max EXTINF)+1
    (min 3) stored monotonically.
  - Segment timing: `LiveSegmenter` splits on a fixed 2 s grid: a segment starts at the encoder
    keyframe nearest each grid point (`KEY_EARLY_US = 300 ms`) and ends at the next one; all
    frames are kept and retimed linearly to fill exactly 2.000 s (`pts` = offset × 2 s / span).
    Fixed `EXTINF` 2.000 s, continuous TS PTS, no dropped frames, no timeline gaps. Dropping
    non-key frames after a boundary left ~0.1–0.15 s PTS holes and the receiver froze (PLAYING,
    rate 0) about every 2 minutes in an 18-minute run; the retimed version ran 7.7 minutes at
    rate 1.0 with ~1.00x position advance (logs only, camera off).
  - 90 kHz conversion is `µs * 9 / 100` (not `* 90 / 1_000_000`), in `LiveSegmenter` and
    `wrapPts`.
  - `handleLive` logs `live playlist id=... segs=N listed=N first=M last=K len=...`,
    `live segment id=... seq=N`, and warns on misses/unknown files (useful to tell fetching from
    polling).
  - Diagnostics for smoothness: `media status ... rate=<playbackRate> live=<start..end>`,
    SDK `progress pos=... rate=... state=... liveEnd=...`, segment
    `seq idx frames dur wall content keyOff bytes`.
- **Slides stop semantics:** preview Cancel closes the overlay; Back (or the Cast notification
  Stop) while casting calls `pageCast.stop()` AND `castManager.stop()`; `finishInternal` removes
  the image channel -> `onEnded` -> `teardownPageCastPreview` (overlay GONE, system bars shown,
  `requestedOrientation = SCREEN_ORIENTATION_PORTRAIT` because Samsung persists the forced
  landscape as system `user_rotation`; slide polling stops, snapshot state reset). Logs:
  `page cast stopped`, `image channel removed id=... gen=N`, `session ended error=2161`,
  `page preview closed`.
- **Audio-only HLS wrapper (`stream/AudioHlsWrapper`, `Adts`, `IconVideo`, `TsMuxer`):**
  `LocalHttpProxy.tryWrapPlaylist` wraps masters whose `CODECS` are all audio and media
  playlists whose first segment is `.aac` or probes as ADTS/TS audio (`audioProbeCache`); rejects
  KEY/MAP/BYTERANGE/DISCONTINUITY. Wrapped playlist segments ->
  `/<token>/wraps?u=..&d=..&k=..` plus `&a=<artworkId>` for the source logo (Session 23);
  each wrapped segment fetches the source (bounded `MAX_WRAP_SOURCE_BYTES`), skips leading
  ID3v2 tags (`Adts.skipId3v2`; NPR live chunks start with two ID3v2.4 timestamp tags before
  ADTS), extracts ADTS AAC, encodes still icon frames (`IconVideo`: 1280x720 H.264, 5 fps,
  360 px white `ic_audio` on black, or centered 640x640 source artwork; cached per artwork id
  and frame count), muxes with `TsMuxer` and chains PTS per playlist key via `wrapPts`.
  Wrap cache keys include the artwork id; log line includes `icon=source|headphones`.
  Verified on Basement TV: icon visible on black, 86–87 audio frames / 10–11 video frames per
  2 s segment, position reached 80.8 s of 90 s.
  Live audio-only HLS (NPR): master + `chunks.m3u8` wrapped, each 6 s chunk wrapped with 141
  audio frames / 31 video frames at 24 kHz, PLAYING `dur=-1` (verified by logs only; camera
  was off for that run).
- **Not verified (page slides / wrapper):** TV picture of slide cast (logs only, camera off:
  image fit and any gap between slide loads); slide cast over AirPlay/DLNA (not offered: page
  cast needs Chromecast and shows `status_page_cast_needs_chromecast`); NPR live audio-only HLS
  TV picture (logs only, camera off) and AirPlay/DLNA playback of wrapped audio HLS.
- Capture is page-only while casting page slides: preview bar and system bars hidden (UI dump:
  WebView `[0,0][1280,720]`).
- PDF note (updated Session 18): the web preview is still an Android WebView, which does not
  render bare PDF files (use **Slides or PDF** with `PdfRenderer`, or a web viewer).

## 3f. Wizard UI (Sessions 16–17, updated Sessions 18–20, verified)

- **Layout (`activity_main.xml`):** top bar = `navBackButton` (hidden when no back),
  `logoImage` (white broadcast-tower `ic_logo`, visible only on SOURCE; Session 19), dynamic
  `titleText` (`Cast to All` / `Video or audio` / `Whole web page` / `Choose a video` /
  `Cast options` / `Check this network`), `logButton`. Global `statusText` below the top bar is
  `GONE` when blank (`setStatus("")`). Old top-bar Sign in / Cast page / Share screen / Cast
  route buttons are removed. Layout has 79 views (Session 20; lint TooManyViews limit 80;
  `castSelectedButton` and `networkAllRow` with `networkTestAllButton`/`networkWarningAllButton`
  added): the
  source rows live in `item_source_row.xml` and are inflated into `sourceRowsContainer` in
  `setupSourcePanel()`/`addSourceRow()`, with stable row ids from `values/ids.xml`; network
  device rows live in `item_network_device.xml` (7 views) and are inflated into
  `networkDevicesContainer`. Bottom of the main ScrollView has `logoCreditText`
  (`logo_attribution`: `Logo: Denali Design · MIT · via SVG Repo`).
- **Steps (panels in one ScrollView):**
  - `sourcePanel` (SOURCE): `What do you want to cast?` + six clickable title rows inflated
    from `item_source_row.xml` (18sp title, 13sp subtitle, chevron `ic_chevron_right` via
    `app:drawableEndCompat`/`app:drawableTint`, 1dp divider inside each row except the last;
    no buttons; row background is `android:foreground="?attr/selectableItemBackground"` to
    avoid overdraw):
    - `sourceStreamRow` — `Video or audio` / `Find a video or audio stream on a page or link.`
      -> `showWebStep(share = false, mode = WebMode.STREAMS)`.
    - `sourcePageRow` — `Whole web page` / `Show a page on the TV as slides. Chromecast only.`
      -> `showWebStep(share = false, mode = WebMode.PAGE)`.
    - `sourceSlidesRow` (Session 18) — `Slides or PDF` / `Show a PDF or OpenOffice Impress file
      on the TV. Swipe to flip slides.` -> `docPicker.launch(arrayOf(PDF_MIME, ODP_MIME))`
      (DocumentsUI filtered to PDF + ODP) -> `openDocumentPreview(uri)` (see 3g).
    - `sourceFileRow` — `Local file` / `Play a video or audio file from this phone.` -> file
      picker -> CAST candidate back = SOURCE.
    - `sourceScreenRow` — `Share screen` / `Mirror this phone's screen with audio.` -> CAST
      with `ScreenShare` target back = SOURCE.
    - `sourceNetworkRow` (Session 19, last row) — `Check this network` / `See castable displays
      here, then send one a test image.` -> clears status, `castManager.startDiscovery()`,
      `showNetworkCheck()`.
  - `webPanel` (WEB, `webMode` = `STREAMS` or `PAGE`): `webPageHint` shows only in PAGE;
    `webUrlRow` (urlInput + loadUrlButton) hidden in share mode; `webUaRow` hidden in share and
    PAGE modes; `webSharedText` (`Shared page · <host>`) shows only in share mode;
    `webActionsRow` holds only `signInButton` (Sign in to page; there is no Cast page button);
    `streamsHeaderRow`, `candidatesContainer`, `emptyStreamsText` hidden in PAGE mode.
    `urlInput` hint is `url_hint_page` in PAGE mode, `url_hint` otherwise. Candidate cards
    (`item_candidate.xml`) are whole-card clickable with `candidateChevron` (`›`) and subtitle.
  - `castPanel` (CAST): `castSelectedTitle`/`castSelectedSubtitle` (e.g.
    `Video · Web page · via local proxy`), Cast options (`castProxyButton`/`castDirectButton`,
    hint, `castOpenButton` Open in another app; hidden for local files except Open; whole
    section hidden for `ScreenShare`), inline Cast to list `castDevicesContainer` +
    `castDevicesStatus` rendered from `castManager.discovery` with `ItemDeviceBinding`.
    Session 20: lists with more than one selectable display (Chromecast/DLNA) are multi-select —
    rows toggle a `selectedLocations` set (key = protocol + device id/name), show `deviceCheck`
    (`ic_check`) when selected, and `castSelectedButton` (`Cast to 1 display` / `Cast to
    N displays`) casts them all via `castSelectedLocations()`. A single Chromecast/DLNA device
    still shows the `Cast to 1 display` button (tap the row, then tap the button); `ScreenShare`
    rows still cast immediately on tap; tap AirPlay to cast one at a time (the UI blocks
    selecting more than one AirPlay location). `ScreenShare` selection shows `Screen share` /
    `Whole screen with audio`.
  - `networkPanel` (NETWORK, Session 19, updated Session 20): heading `Can you cast here?`,
    `networkSummary` (Wi-Fi name via `NetworkUtils.wifiSsid()` when readable and Wi-Fi IPv4 via
    `NetworkUtils.localIpv4Address()`, or the no-Wi-Fi hint; fallback phrase `this Wi-Fi
    network` when the SSID is not readable), `networkScanStatus`, `networkDevicesContainer`
    (rows inflated from `item_network_device.xml`: name, detail, protocol,
    `networkDeviceTestAction` `Test image`, `networkDeviceWarningAction` `Warning`,
    `networkDeviceBlockAction` `Block display`, and `networkDeviceStopCastAction`
    `Stop cast`, which is `GONE` unless something is casting to that display; Session 31),
    `networkAllRow` (`networkTestAllButton` `Test image to all`, `networkWarningAllButton`
    `Warning to all`, shown when the list is not empty), `networkRescanButton` (`Scan again`),
    and `networkTestStatus`. `sendNetworkImage(devices, kind)` renders `TestImage` (one PNG
    per target with that target's device name) or one `WarningImage` (1280x720 PNG); single
    images call `PageCastController.sendImage(destinations, title, png, mode)`, and
    multi-display test images call `PageCastController.sendImages(entries, title, mode)` with
    one image channel per display (see section 3r). Status comes from the matching
    `castManager.actives` entries (`sent` once all targets are PAUSED/PLAYING, `failed` if
    every target errors, `stopped` when the session ends). Logo hidden while on this step;
    footer credit still visible.
- **State (`MainActivity`):** `WizardStep { SOURCE, WEB, CAST, NETWORK }`,
  `WebMode { STREAMS, PAGE }`,
  `SlideSource { NONE, WEB, PDF, ODP }`, `CastTarget { Candidate(candidate), ScreenShare }`,
  `castTarget`, `castBackStep`, `sharedWeb`, `webMode`, `discoveryUi`, `slideSource`,
  `docTitle`, `docLoadToken`, PDF (`pdfRenderer`, `pdfPfd`, `pdfPageCount`, `pdfPageIndex`,
  `pdfBitmap`), ODP (`odpBytes`, `odpViewerReady`), network image send (`networkSendDevices`,
  `networkSendKind`, `networkSendTitle`, `networkSendConfirmed`). Session 20: `selectedLocations`
  (`LinkedHashSet<String>`), `locationKey()`, `toggleCastLocation()`, `updateCastSelectionUi()`,
  `castSelectedLocations()`, `castCandidateToDestinations()`, `sendNetworkImage()`. Methods:
  `showSourceStep()`,
  `showWebStep(share, mode)`, `showCastStep(target, back)`, `showNetworkCheck()`,
  `setupNetworkPanel()`, `renderNetworkDevices(ui)`, `setNetworkTestStatus(message)`,
  `updateNetworkSendStatusFromActives(actives)`, `selectCandidate()`, `updateWizardChrome()`,
  `handleWizardBack()`, `renderCastTarget()`,
  `renderCastDevices(ui)`, `onCastLocationPicked()`, `startScreenShareToDevice(device)`,
  `openSharedLocalFile()`, `normalizeHttpUrl(raw)`, `openPagePreview(url)`,
  `startPageCastOverlay(urlOverride)`, `openDocumentPreview(uri)`, `openPdfPreview`,
  `showPdfPage`, `closePdfRenderer`, `openOdpPreview`, `uploadOdpToViewerIfReady`,
  `prepareSlideOverlay`.
  `updateProxied` updates both the candidate list and the active `castTarget`.
  `sourceStreamRow` drops leftover local candidates; `openUrl` clears all candidates then
  either shows CAST (direct media, back = WEB) or sniffs the page in STREAMS mode.
- **URL / page modes:** `handleUrlInput()` normalizes via `normalizeHttpUrl()`; in PAGE mode it
  calls `openPagePreview(url)` (sets `lastPageUrl`, logs `Ingress: page source ...`, opens the
  landscape overlay via `startPageCastOverlay(url)`; no separate Cast page step); otherwise
  `openUrl(url)` (direct media -> CAST back = WEB; page -> sniffer + streams status).
  `signInTargetUrl()` in PAGE mode returns `normalizeHttpUrl(urlInput)`; Sign-in Done in PAGE
  mode sets the URL field and reopens the preview with `openPagePreview(targetUrl)`.
- **Back rules:** `wizardBackCallback` is added to `onBackPressedDispatcher` before
  `pageCastBackCallback` (LIFO: page-cast overlay Back still wins). `navBackButton` visible and
  callback enabled only when the step has a back target: CAST -> `castBackStep` (WEB for a
  stream chosen from WEB, SOURCE for Local file / Share screen, null for shared direct URL or
  shared file), WEB normal (STREAMS or PAGE) -> SOURCE, NETWORK -> SOURCE, WEB shared -> none
  (system Back exits), SOURCE -> none. `showWebStep` preserves shared-mode chrome and
  empty-streams wording (`empty_streams_share` vs `empty_streams_web`).
- **Ingress routing:** page URL share/VIEW -> `openUrl(url)` then `showWebStep(share = true)`
  (always STREAMS, title `Choose a video`); direct media URL share/VIEW -> clear candidates,
  `addDirectCandidate`, CAST back = null; shared local file / VIEW content|file -> clear
  candidates, `addLocalFile`, CAST back = null; shared/VIEW PDF or ODP (SEND or VIEW, MIME
  `application/pdf` / `application/vnd.oasis.opendocument.presentation`, or generic MIME/zip/
  octet-stream with `.pdf`/`.odp` name via `isDocumentShare`) -> `openDocumentPreview(uri)`
  (slides preview opens directly, no cast step); invalid shared text -> `showSourceStep()` +
  invalid-link status. Normal launch calls `showSourceStep()` then `handleIntent(intent)`.
  Logs: `Ingress: wizard step=source`, `wizard step=web shared=<bool> mode=<streams|page>`,
  `wizard step=cast target=<title|screen>`, `wizard step=network devices=N`, `page source
  <url>`.
- **Device picking:** `onCastLocationPicked(protocol, device)` casts the selected candidate
  (`castCandidate`) or starts screen share (`startScreenShareToDevice`). `DevicePickerSheet`
  is still used only by the page-cast preview overlay's Cast button; since Session 20 it is
  multi-select (`Checkable`-style row with `deviceCheck`, block of `Tap one or more
  Chromecasts.`, `sheetCastButton` `Cast to N displays`, `onPick(List<CastDestination>)`).
- **Constants/strings:** back arrow `ic_arrow_back.xml`; source chevron
  `ic_chevron_right.xml`; removed `Widget.CastToAll.Button.Source` and the old icon drawables
  (`ic_folder`, `ic_page_cast`, `ic_screen_share`); `candidate_chevron` `›`. Status wording is
  wizard-based: `status_streams_found` = `%1$d stream(s) detected. Tap a stream to choose where
  to cast.`, `status_stream_added` = `Stream ready. Choose where to cast.`,
  `status_local_added` = `Local file ready.`. `title_stream` `Video or audio`, `title_page`
  `Whole web page`, `title_choose_video` `Choose a video`, `title_cast` `Cast options`.
  Session 18 adds `source_slides_title` `Slides or PDF`, `source_slides_desc`,
  `status_unsupported_document`, `status_could_not_open_file`, `slides_label` `Slides`.
  Session 19 adds `title_network`/`source_network_title` `Check this network`,
  `source_network_desc`, `network_heading` `Can you cast here?`, `network_summary_wifi/no_wifi`,
  `network_scanning/no_devices`, `network_devices_found` / `network_devices_found_scanning`
  (count passed as `%1$s` to avoid a `PluralsCandidate` lint warning), `network_rescan` `Scan
  again`, `network_test_action` `Send test image ›`, `network_test_title` `Test image`,
  `test_image_hint`, `network_test_sending/sent/failed/stopped/make_failed/timeout`,
  `logo_attribution`. Removed `title_web`, `source_web/file/screen`, `action_page_cast`.
  Session 20 adds `network_warning_action` `Warning`, `network_test_all` `Test image to all`,
  `network_warning_all` `Warning to all`, `network_warning_title` `Warning image`, warning
  status wording, `warning_text` / `warning_heading` / `warning_footer` for the generated PNG,
  `network_summary_wifi` with SSID, `cast_to_one` / `cast_to_many` (`%1$s` count strings to
  avoid `PluralsCandidate`), `cast_to_hint_multi`, `cast_select_hint`, `sheet_cast_title_many`,
  `now_playing_multi`, and removed unused `error_dlna_no_device`, `error_cast_no_route`,
  `error_cast_no_play_services`.
- **Verified (S7 edge + Basement TV):**
  - Session 16: normal source screen; WEB -> multi page -> card -> CAST (Proxy/Direct toggle,
    inline devices); stream + local file + screen share cast and stop; back chain CAST -> WEB
    -> SOURCE; page-cast overlay + picker sheet; shared page URL (no source UI, choose card ->
    CAST -> back -> share exit); shared direct URL straight to CAST (no back); system Back
    exits shared flows.
  - Session 17: four title-row source screen; Video or audio -> `multi.html` -> `sample.mp4` ->
    CAST -> PLAYING on Basement TV -> stop; Whole web page -> URL -> go opens preview
    automatically (`Ingress: page source`, `PageCast: page preview open`) -> Cancel/Back to PAGE
    step; page cast slides to Basement TV (`slide sent gen=1`, image served twice, state 5->3)
    -> Back stop clean; shared page URL shows `Choose a video` with Sign in only; shared direct
    URL straight to CAST; Share screen row -> CAST panel, Local file row -> DocumentsUI picker,
    both back to source. First page-cast attempt hit the known transient `session ended
    error=2156` and the 25 s watchdog closed the preview with `Could not cast the page.`; the
    retry succeeded. Keep retry in mind for any Cast test right after another session ends.
  - Session 18: five title-row source screen; filtered DocumentsUI picker lists test PDF and
    ODP; PDF preview + swipes (`pdf page X/N`), ODP preview rendered by `odp-engine` + swipes
    (`viewer odp slide X/N`), web `slides.html` swipe-only (no buttons); each source cast to
    Basement TV with gen=1 then gen=2 after a swipe (served twice, load accepted, state 3),
    Back stop clean; VIEW content URI with grant opens PDF and ODP previews directly. Details
    in 3g.
  - Session 19: six title-row source screen with top-bar logo; `Check this network` shows
    Wi-Fi IPv4 summary and two LAN displays (`Basement TV`, `Guest Room TV`); `Scan again`
    logged `Cast: rescan discovery`; tapping only Basement TV sent the test image (`test image
    sent gen=1 bytes=30080`, served twice, load accepted, state 5->3, UI `Test image sent to
    Basement TV. Check the display.`, panel `Test image` / `Paused on Basement TV ·
    Chromecast`); Stop clean (`test image stopped (stopped)`, channel removed, session 2161);
    test image active -> page cast flow stopped it and cast `slides.html` gen=1 11643 B ->
    Back stop clean; launcher icon seen in App info. Details in 3h.
  - Session 20: network panel with SSID summary and Test image/Warning + to-all buttons;
    Warning and Test image to Basement TV only via direct CASTV2; warning PNG fetched and
    viewed; multi-select CAST step -> `Cast to 1 display` -> `sample.mp4` PLAYING via proxy;
    multi-select page-cast sheet -> `slides.html` gen=1 then gen=2; all stop clean; discovery
    found both displays with no cancellation noise. Details in 3i.

## 3g. Slides: Swipe-Only Pages, PDF & OpenDocument Impress (Session 18, verified)

- **User request:** no Previous/Next buttons on slides — swipe to flip them; add PDF support;
  use the user's `Spuds0588/OpenDocument-Engine-Suite` library for OpenOffice Impress (`.odp`).
- **Swipe-only slides:** `testpages/site/pages/slides.html` has no buttons; 5 full-screen slides,
  dot indicators, `touch-action: none`, touch swipe left = next / right = previous (wraps,
  > 40 px horizontal with 1.5x dominance; keyboard arrows kept for desktop). PDF preview
  (`pdfPageView` touch listener, dx > 60 px and horizontal > 1.5x dy) and ODP viewer
  (`odp_viewer.html`, same threshold as slides.html) are swipe-only. The only overlay controls
  are Cancel/Stop and Cast in `pageCastBar` (hidden while casting).
- **PDF pipeline:** `openDocumentPreview(uri)` (after DocumentsUI `docPicker` or doc share/
  VIEW) calls `takePersistableUriPermission` best-effort, logs `document chosen name=...`,
  detects PDF by MIME or `.pdf` name, opens `contentResolver.openFileDescriptor(uri, "r")` +
  `PdfRenderer`, logs `pdf preview open name=... pages=N`, sets `slideSource = PDF`, hides
  `pageWebView`, shows `pdfPageView` (ImageView fitCenter on black inside `pageCastOverlay`).
  `showPdfPage(index)` wraps modulo page count, opens one page at a time, renders ARGB_8888 up
  to `PDF_RENDER_MAX_DIM = 1600` px on the long side (`createBitmap(w,h)`, white background,
  `RENDER_MODE_FOR_DISPLAY`), swaps the bitmap, recycles the old one, logs `pdf page X/N`;
  page closed in `finally`. `closePdfRenderer()` closes renderer + PFD, clears image, recycles
  bitmap; called on new document, teardown and `onDestroy`.
- **ODP pipeline:** assets `odp-engine.js` (copy of
  `packages/odp-engine/dist/global.js` from
  https://github.com/Spuds0588/OpenDocument-Engine-Suite with MIT header; Copyright (c) 2026
  Corey Burns; original license in `assets/odp-engine-LICENSE.txt`) and `odp_viewer.html`.
  `openOdpPreview(uri, name)` sets `slideSource = ODP`, configures `pageWebView` (file access to
  assets works with default settings; JS/DOM storage on), loads
  `file:///android_asset/odp_viewer.html`, reads the URI bytes on `Dispatchers.IO` (logs
  `odp read bytes=N`). On `WebViewClient.onPageFinished` for `odp_viewer.html` and ODP bytes
  ready, `uploadOdpToViewerIfReady()` encodes 192 KiB raw chunks to base64 (`Base64.NO_WRAP`)
  on `Dispatchers.Default` and calls `evaluateJavascript("window.__odpAppendChunk('...')")`,
  then `window.__odpRenderChunks()`. Viewer: `atob` -> Uint8Array chunks -> concat ->
  `ODP.parseODP(bytes)` -> `deck.toHTML()` -> DOMParser -> deck `<style>` inserted before the
  viewer style -> `section.odp-slide` elements into `#stage` -> show one slide, `fit()` scales
  via transform to fit viewport (`resize`/`orientationchange`); navigation functions
  `__odpNext/__odpPrev` + touch swipe; logs `[CastToAll] odp slide X/N` and
  `[CastToAll] error ...`. `WebChromeClient` relays only console messages starting with
  `[CastToAll]` as `PageCast: viewer ...` (all other console messages are dropped).
  Requires WebView with `DecompressionStream('deflate-raw')` (phone Chrome 138 supports it).
- **Overlay/cast integration:** `prepareSlideOverlay()` shared by web/PDF/ODP (title, stop
  loading, `updatePageCastUi(false)`, show overlay, keep screen on, landscape, back callback,
  immersive bars). `startPageCastOverlay(url)` (web) closes PDF, increments `docLoadToken`,
  sets `slideSource = WEB`, `docTitle = null`, hides `pdfPageView`, shows `pageWebView`,
  title `Page · host`. `startPageCastFlow()` picks `docTitle` (file name) for PDF/ODP else
  `Page · host`; `DevicePickerSheet` title then becomes `Cast "<file>"`. Snapshots still use
  `PixelCopy` of the whole decor view, so swipes produce new slide generations automatically.
  `teardownPageCastPreview()` cancels upload (`docLoadToken++`), clears source/doc/ODP flags,
  closes PDF, hides `pdfPageView`, shows `pageWebView`, loads `about:blank` if ODP else
  `stopLoading()`, clears keep-screen-on, restores portrait. Manifest adds SEND and VIEW
  filters for `application/pdf` and `application/vnd.oasis.opendocument.presentation`.
- **Logs (module `PageCast`):** `document chosen name=...`, `pdf preview open name=... pages=N`,
  `pdf page X/N`, `pdf open failed: ...`, `pdf render failed: ...`, `odp preview open name=...`,
  `odp read bytes=N`, `odp read failed`, `viewer odp slide X/N`, `viewer error ...`.
- **Test notes:** DocumentsUI on the S7 edge shows `.odp` in the filtered picker even when
  MediaStore MIME is NULL; plain SEND `--eu EXTRA_STREAM` still lacks a URI grant under adb
  (use `am start -f 0x1 -a VIEW -d content://media/external/file/<id> -t <mime>`); test PDF
  from ghostscript and ODP from the library's `test/helpers/odf.js` `buildOdf`, push to
  `/sdcard/Download/` and delete after; physical touchscreen touches can add extra page turns
  while testing, check injected swipe timestamps vs `InputReader` if logs look noisy.
- **Limits:** ODP engine is a static renderer (text, shapes, images; skips video/audio, OLE,
  charts); test deck was 2.2 KB (single chunk), multi-chunk upload untested; cast is
  Chromecast-only still images like page cast; TV picture not viewed by camera.

## 3h. Broadcast Tower Logo & Check this network Test Image (Session 19, verified)

- **Logo source and attribution:** Denali Design `broadcast-tower-solid` from SVG Repo
  (`https://www.svgrepo.com/svg/444956/broadcast-tower-solid`; upstream
  `https://github.com/denali-design/denali-icons/blob/master/svg/broadcast-tower-solid.svg`;
  MIT, Copyright 2020, Verizon Media). Files: `branding/broadcast-tower.svg` (downloaded SVG),
  `branding/README.md`, `THIRD_PARTY_NOTICES.md`, `app/src/main/assets/logo-LICENSE.txt`
  (full MIT text). **Keep these notices and the in-app credit if the logo is reused.**
- **Vectors (white fill on the black theme):** `res/drawable/ic_logo.xml` (24dp, viewport 48;
  top bar `logoImage` and `TestImage`), `ic_launcher_foreground.xml` (adaptive foreground,
  viewport 48, group scale 0.70 / translate 7.2), `ic_launcher_legacy.xml` and
  `ic_launcher_round_legacy.xml` (viewport 48, group scale 0.72 / translate 6.72). Top-bar
  `logoImage` is visible only on SOURCE (`updateWizardChrome`). Footer `logoCreditText` at the
  bottom of the main ScrollView reads `Logo: Denali Design · MIT · via SVG Repo`
  (`logo_attribution`).
- **Network check UI:** `sourceNetworkRow` opens `showNetworkCheck()` (`wizardStep = NETWORK`,
  title `Check this network`, panel `networkPanel`, hides other panels, clears status and
  stale test status, scrolls to top, logs `Ingress: wizard step=network devices=N`). Summary:
  `NetworkUtils.localIpv4Address()` -> `network_summary_wifi` or `network_summary_no_wifi`.
  `setupNetworkPanel()` wires `networkRescanButton` to `castManager.rescan()` (new: stop then
  start discovery on all backends; logs `Cast: rescan discovery`) plus `renderNetworkDevices`.
  Discovery collector calls both `renderCastDevices(ui)` and `renderNetworkDevices(ui)`.
  `renderNetworkDevices(ui)` inflates `item_network_device.xml` rows (name, detail, protocol
  label, `Send test image ›` action; tap -> `sendTestImageToDevice(device)`), shows status:
  scanning / no-devices hint (Wi-Fi + guest/hotel/VPN hint) / found count (with scanning
  suffix while still looking, plus discovery notes), hides container when empty. Back returns
  to SOURCE.
- **Test image:** `pagecast/TestImage.kt` `TestImage.png(context, deviceName)` renders
  1280x720 on `Dispatchers.Default`; current layout and per-display network flow are in
  section 3r (Session 30). Earlier Session 19 flow: black background, faint thin frame,
  220 px white `ic_logo`, `Cast to All` (56 px white), `Test image` (28 px gray), `If you can
  see this, casting works.` (22 px dim gray), PNG (~30 KB). `sendTestImageToDevice(device)`:
  - If a test image or page cast is running: calls `app.pageCast.stop()` while
    `testCastDevice` is still set (so `handlePageCastEnded` takes the test-image branch and
    does not close an open page preview), then clears test fields and status. Stops any
    active cast (`castManager.stop()`), asks for notification permission on Android 13+, sets
    `testCastDevice/testCastProtocol`, `testCastConfirmed = false`, shows `Sending a test image
    to <device>...`.
  - Renders `TestImage.png` on `Dispatchers.Default`; if the selection changed meanwhile it
    aborts; on failure shows `Could not make the test image.` and logs `test image render
    failed`; logs `test image png bytes=N`; calls
    `PageCastController.sendTestImage(protocol, device, title = network_test_title, png)`, then
    `renderActive`.
  - `PageCastController.sendTestImage` -> `start(test = true, png = png)`: logs `test image
    requested -> <device> (<protocol>)`, starts/creates the proxy image channel (logs `test
    image channel ready id=... -> <device>`), publishes pending PNG via `publishImage()`
    (`test image sent gen=1 bytes=... -> <device>`; `CastMedia(mime = image/png,
    isImage = true, title = Test image)`), reuses the Chromecast still-image LOAD path. Watchdog matches the
    active cast and on timeout uses `network_test_timeout` (`The display did not respond.`)
    and log `cast session ended; stopping test image`; finish log `test image stopped
    (stopped)` when clean, `image channel removed`.
  - `updateNetworkTestStatusFromActive(active)` (called from `renderActive`): matching device
    (id or name) and protocol; PAUSED/PLAYING sets `testCastConfirmed` once and shows `Test
    image sent to <device>. Check the display.`; ERROR shows `Test image failed on <device>:
    <error>`. `handlePageCastEnded(message)`: if `testCastDevice != null`, clears test fields,
    shows failed message or, when message is null, `Test image stopped.`, and returns before the
    page-preview teardown. `startPageCastFlow()` stops an active test image before the page
    cast picker (overlay stays open).
- **Verified (S7 edge, Basement TV only; screenshots, UI dumps, logs):** home shows logo, six
  rows; network panel shows Wi-Fi IPv4, 2 displays (Basement TV + Guest Room TV, only Basement
  TV tapped), Scan again logs rescan; test image logs `png bytes=30080`, requested, channel
  ready, `sent gen=1 bytes=30080`, image served twice, load accepted, state 5->3; UI `Test
  image sent to Basement TV. Check the display.` + panel `Test image` / `Paused on Basement TV
  · Chromecast`; served PNG fetched and viewed (1280x720 logo/test image); Stop clean (`test
  image stopped (stopped)`, channel removed, session 2161, status `Test image stopped.`);
  `slides.html` page cast regression gen=1 11643 B served/load accepted/state 3, Back stop
  clean; test image active -> page cast flow stopped it, preview stayed, slide cast gen=1
  11643 B succeeded; launcher icon viewed in App info; footer credit visible.
- **Limits / untested:** test image over AirPlay/DLNA is wired through the same image channel
  but untested (no AirPlay/DLNA receiver on this LAN); no-Wi-Fi summary state wasn't exercised
  on device; TV picture not viewed by camera (proxy PNG viewed instead); test image is a still
  image like page slides.

## 3i. Multi-Display Casting & Warning Image (Session 20, verified single-display)

- **Why direct CASTV2:** the Cast SDK allows only one `CastSession` per app, so multi-display
  Chromecast cannot use it. `GoogleCastBackend` is now discovery-only (MediaRouter routes and
  receiver status for the device list); all Chromecast casting goes through a direct CASTV2
  client/pool. Single-display casting uses the same raw path (verified on Basement TV).
- **CASTV2 package (`cast/CastV2Codec.kt`, `CastV2Client.kt`, `CastV2Discovery.kt`,
  `CastV2Pool.kt`):**
  - `CastV2Codec.enc frame` encodes the CastMessage protobuf (string and binary payloads);
    `decode` parses a frame from a stream. 3 unit tests in `CastV2CodecTest`.
  - `CastV2Client(context, device, host, port, onState)`: TLS trust-all socket, sends empty
    device-auth challenge (`0x0A 0x00` binary on `urn:x-cast:com.google.cast.tp.deviceauth`),
    then CONNECT (sender-0 -> receiver-0), GET_STATUS, LAUNCH `CC1AD845` Default Media Receiver
    when no receiver app is running, CONNECT transport (sender-0 -> transport-<appId>), LOAD
    (`<token>/...`, `STREAM_TYPE_NONE` for images, `BUFFERED` for media, metadata title/art),
    MEDIA_STATUS handling (PLAYING/PAUSED/BUFFERING/LOADING/IDLE/ERROR), 1 s GET_STATUS poll,
    5 s heartbeat PING, PLAY/PAUSE/SEEK/STOP, receiver STOP then socket close on stop.
    `LAUNCH_ERROR` (except `NOT_FOUND`/`INVALID_PARAMS`) is retried up to 2 times, 1.2 s apart,
    because the first launch right after a previous stop can return `SYSTEM_ERROR`. After
    stop/close (`closed = true`), `handleMessage` ignores incoming frames so a late
    `RECEIVER_STATUS` cannot relaunch the receiver (Session 21 fix).
  - `CastV2Discovery(context)`: Android `NsdManager` mDNS on `_googlecast._tcp` in scan cycles —
    discover for 1.6 s, call `stopServiceDiscovery` and wait for `onDiscoveryStopped` (up to
    700 ms), settle 150 ms, then resolve services one at a time (3 attempts, 300 ms apart).
    Uses TXT `fn` as the friendly name and `id`; matches Cast SDK route names by normalized
    `fn`. Scan loop rethrows `CancellationException` so stop is silent. `find(device)` can run
    an extra scan when a device is not known yet.
  - `CastV2Pool(context, discovery, scope)`: one `Session` (client, device, media) per
    Chromecast key. Exposes `actives: StateFlow<List<ActiveCast>>` to `CastManager`,
    `castMany(devices, media)` reconciles targets (stops non-targets and removes ERROR
    sessions so a failed closed client is never reused; reuses live sessions with a replace
    LOAD; starts fresh sessions for new targets), `stop(device)`, `stopAll()`, `play/pause/seek`.
    Poll state logs only on status change.
- **Multi-display `CastManager`:** `actives: StateFlow<List<ActiveCast>>` aggregates the AirPlay
  single cast, all DLNA sessions, and all CASTV2 sessions; `active` is the first (compatibility
  for single-display UI). `castMany(destinations, media)` stops active casts not in the target
  list (protocols not targeted, or a different device), then casts to each target backend;
  `cast()` is the single-target version that stops other devices/protocols. Play/pause/seek
  apply to every active entry; keep-alive notification picks a `N displays` title when several
  are active. `GoogleCastBackend` no longer keeps a session; only `CastV2Pool` sessions are
  active for Chromecast. AirPlay supports one session: the UI blocks selecting more than one
  AirPlay location, and `castMany` logs and casts the first AirPlay receiver only. Share
  screen remains single-display (watchdog checks `actives`).
- **DLNA multi-renderer (`DlnaBackend.kt`):** rewritten around one `DlnaSession` (SOAP control +
  poll job) per renderer; `actives`, `errors`, `castMany(renderers, media)` reconcile sessions
  the same way (stop non-targets, reuse target sessions, start new ones). `cast()` still works
  through `castMany` for one renderer. Untested on a real DLNA renderer (none on this LAN).
- **Page cast (slides/test/warning) multi-select (`PageCastController.kt`):** generalized to
  `List<CastDestination>` and `PageImageMode { SLIDE, TEST, WARNING }`;
  `sendImage(destinations, title, png, mode)` (plus `start()`/`sendTestImage()` wrappers) loads
  the same `/<token>/img/<id>/<gen>.png` on every destination and logs
  `slide/image/test image/warning image requested/sent`; watchdog checks all matching
  `castManager.actives` entries and finishes on all-error or no matches after activity. New
  slides load on all destinations of the session.
- **Warning image (`pagecast/WarningImage.kt`):** 1280x720 black PNG on
  `Dispatchers.Default`; thin outer frame; rounded outlined box with white `ic_warning`
  exclamation triangle + `WARNING` heading; paragraphs: `This display can be broadcast to from
  <network> by anyone connected to it.`, `This means malicious actors could display violent or
  graphic images or videos on these screens without your consent.`, `Send a picture of this
  message to the system admin or property manager and advise them to secure these devices in
  settings immediately.`, `We recommend unplugging the device until such updates are done.`;
  no footer (the `Cast to All` footer was removed in Session 22). Network name comes from
  `NetworkUtils.wifiSsid(context)` (API 26 `WifiManager.connectionInfo.ssid` without location
  permission; Android 8.1+ falls back to `this Wi-Fi network`), stripped of quotes, truncated
  to 36 chars with an ellipsis. Built PNG ~66 KB (66,348 bytes after footer removal).
- **Network panel sending:** `sendNetworkImage(devices, kind)` renders test or warning PNG,
  stops any running page cast/test/warning, clears `selectedLocations`, requests notification
  permission on API 33+, stores `networkSendDevices/Kind/Title`, calls
  `PageCastController.sendImage(..., PageImageMode.TEST|WARNING)`; status text uses
  `updateNetworkSendStatusFromActives(actives)` — sent only when all targets are
  PAUSED/PLAYING, failed when all error, stopped when the session ends. Row buttons send one
  device; `networkTestAllButton`/`networkWarningAllButton` pass `discoveryUi.devices` (all
  listed displays, so only use in manual tests if every listed display may receive the image).
- **Verified on S7 edge API 26 (Basement TV only, camera off, logs/UI dumps/screenshots/fetched
  PNG):** network panel shows SSID summary and row buttons + to-all buttons; Warning on
  Basement TV only: `warning image png bytes=68052`, `warning image requested/sent gen=1`,
  raw `castv2 connect`, `device auth accepted`, `launching Default Media Receiver`, `receiver
  ready`, `load media image=true mime=image/png`, `image served gen=1 len=68052` twice,
  `status=PAUSED`, UI `Warning image sent to Basement TV. Check the display.` + panel
  `Warning image` / `Paused on Basement TV · Chromecast`; served warning PNG fetched and
  viewed; Stop -> `warning image stopped (stopped)`, channel removed. Test image on Basement TV
  via raw path: same logs with 30080 B, `Test image sent...`, panel, Stop clean. Direct media
  cast via CAST step (`sample.mp4` direct link -> proxy): hint, check mark on Basement TV,
  `Cast to 1 display`, first attempt hit `LAUNCH_ERROR SYSTEM_ERROR` (UI showed `Cast error:
  The receiver could not be reached...` and panel `Error on Basement TV: ...`), retry after
  Stop connected, loaded `video/mp4` via proxy (upstream 206, len=1553874), `status=PLAYING`;
  after the 30 s clip ended the panel showed `Connected to Basement TV` with 0:00/0:30, Stop
  clean. Page cast via `DevicePickerSheet` multi-select: sheets shows `Tap one or more
  Chromecasts.`, Basement TV check, `Cast to 1 display`; `slides.html` gen=1 11643 B served
  twice + PAUSED, swipe -> gen=2 15157 B served twice, Back -> `page cast stopped`, channel
  removed, `Cast: castv2 stop all (1)`. After the fixes, fresh start logs `mDNS found Basement
  TV ...` and `mDNS found Guest Room TV ...` with no resolve failures, Home stop has no
  cancellation noise. 78 unit tests pass; lint 0 errors / 20 warnings.
- **Session 21 two-display test round (user allowed Guest Room TV + Basement TV for this round
  only):** `Test image to all` sent the test image to both at once (`cast requested displays=2
  google=2`, image served twice by each TV, both PAUSED, UI `Test image sent to 2 displays.
  Check the displays.` + panel `Paused on 2 displays`), Stop clean (`castv2 stop all (2)`).
  `sample.mp4` selected on both displays via the CAST list -> both PLAYING (proxy stream 206
  twice), pause -> both PAUSED, play -> both PLAYING, stop all (2). `audio.m4a` on both ->
  both PLAYING, audio artwork fetched by both (`served audio artwork len=10403` four times),
  screenshot `Playing on 2 displays` and both rows `Casting: audio.m4a`, pause/play both, stop
  all (2). Fixed `CastV2Client` ignoring messages after stop so a late receiver status no
  longer relaunches the receiver (stray `launching Default Media Receiver` log after stop was
  seen before the fix and absent after). 78 tests pass, lint 0 errors / 20 warnings.
- **Not verified:** DLNA multi-renderer and AirPlay paths (no such receivers on the LAN);
  test/warning images over DLNA/AirPlay; warning image sent to 2+ displays (Session 21 round
  covered test image, test video and test audio only); raw CASTV2 seek via panel (pause, play
  and stop verified on 2 displays in Session 21); TV picture by eye (camera off; fetched PNGs
  and receiver status/UI used); SSID fallback on Android 8.1+ without location permission;
  multi-display keep-alive label `N displays` (code path only; panel showed `Playing` /
  `Paused on 2 displays`).

## 3j. Startup Network Check & Warning Footer Removal (Session 22, verified)

- **Warning image footer removed:** `WarningImage.png` no longer draws the small gray
  `Cast to All` footer. The image is still 1280x720 with the outer frame, outlined box +
  exclamation icon + `WARNING`, the four warning paragraphs naming the current Wi-Fi network,
  and nothing below the message. Built PNG is 66,348 bytes (was 68,052).
- **Quick startup network check:** on a normal app launch (`savedInstanceState == null`, not a
  share/VIEW launch and not an orientation recreate), `MainActivity.onStart()` starts discovery
  as before and schedules `startStartupNetworkCheck()`. It polls `discoveryUi.devices` every
  200 ms for up to `STARTUP_NETWORK_CHECK_MS = 4000` ms. If no display is found in that time,
  the app is still on `WizardStep.SOURCE`, the global status line is blank, and no cast is
  active, it sets `statusText` to `status_no_cast_displays` (`No castable displays found on
  this network.`) and logs `Cast: startup network check: no castable displays`. A normal
  start logs `Cast: startup network check`. If devices appear later, the discovery collector
  clears that exact message. The pending job is cancelled on `onStop()` and the check can run
  again on the next `onStart()` of the same launch; navigating away or another status message
  prevents it from showing. No layout change (uses global `statusText`, 79 views).
- **Verified (S7 edge, Basement TV routine only):** fresh launch with two Chromecasts on the
  LAN logged `Cast: startup network check` and showed no no-device message after 6 s (UI dump
  had no such text; Cast SDK routes satisfied discovery before the slower mDNS log). Warning
  sent to Basement TV only -> `warning image png bytes=66348`, CASTV2 connect/auth/launch/load,
  image served twice, `PAUSED`, UI `Warning image sent to Basement TV. Check the display.`;
  fetched served PNG viewed: all text + network name present, no `Cast to All` footer; Stop
  clean (`warning image stopped (stopped)`, channel removed).
- **Verified no-device branch (emulator `handheld-phone`, no cast displays):** fresh launch
  logged `Cast: startup network check`; UI dump showed status `No castable displays found on
  this network.` above `What do you want to cast?`. Emulator shut down afterwards; S7 settings
  and app state cleaned up.
- **Not verified:** a real phone on a network with zero display devices (emulator used);
  clearing the message when a display appears after the 4 s timeout (code path only); warning
  image sent to multiple displays after footer removal (single Basement TV checked).

## 3k. Source Artwork for Web Audio (Session 23, verified)

- **What it does:** web audio (progressive and audio-only HLS) now shows the source site's
  favicon/social logo on the TV instead of the headphones logo; local audio and sources with
  no usable icon keep the headphones fallback.
- **Files:** `util/PageIcons.kt` (HTML link/meta parser + ordering, pure), `util/SourceArtwork.kt`
  (fetch page/icons, decode PNG/JPEG/WebP + basic ICO, render 640x640 black artwork PNG,
  white tile for dark/transparent logos, cache), `PageIconsTest.kt` (3 tests); changes in
  `LocalHttpProxy` (`putArtwork`, `artworkPng`, `/art/<id>`, `art`/`a` URL params, wrap cache
  keys), `IconVideo` (per-artwork YUV/frame cache), `CastModels.CastMedia.artworkId`,
  `AirPlayBackend` (stored artwork bytes first), `MainActivity.resolveForCast` +
  `sourceArtworkId`/`artworkUrlFor`.
- **Test pages:** `testpages/site/favicon.png` (96x96 orange test logo, linked from
  `audio.html` and `audio-hls.html`), `favicon.ico` (32x32 BMP-style ICO), server routes
  `/favicon.png` and `/favicon.ico` (not linked from `audio.html` so direct-link fallback tests
  hit `/favicon.ico`).
- **Verified on S7 edge (Basement TV only, Session 23):**
  - `audio.html` -> `audio.m4a` via Proxy: `Cast: source artwork 127.0.0.1 96x96 from 127.0.0.1
    bytes=31129`; Chromecast fetched `/art/<id>` twice (`served source artwork id=... len=31129`),
    `PLAYING`. Fetched 640x640 PNG and viewed: orange rounded-square logo centered on black
    (no headphones).
  - `audio-hls.html` -> `index.m3u8` via Proxy: source artwork found, `icon=source` on wrapped
    segments (86-87 audio frames / 10-11 video frames per segment), `PLAYING`. Fetched wrapped
    playlist + first segment, decoded a video frame with ffmpeg and viewed: orange logo centered
    on black 1280x720.
  - Direct link to `audio.m4a` on the test server: page URL has no icon link, so origin
    `/favicon.ico` was decoded (32x32 ICO -> 640x640 PNG 45296 bytes, viewed orange logo),
    served twice, `PLAYING`.
  - Direct link to `audio.m4a` on a second temporary server with no favicon: `Cast: source
    artwork none for 127.0.0.1`, fallback `/art` served (`served audio artwork len=10403`),
    `PLAYING`.
  - Cleanup: `stay_on_while_plugged_in=0`, `user_rotation=0`, no `adb reverse`, app stopped,
    temp servers/files removed, Emby server pid still running.
- **Checks:** 81 unit tests pass, `assembleDebug` OK, lint 0 errors / 22 warnings (new
  `UseKtx` warnings for `createBitmap`/`getPixel`).
- **Not verified:** visual source artwork on AirPlay or DLNA (no receivers on LAN); white tile
  behind a dark/transparent logo on a real TV (only opaque light logo tested; code path and
  heuristic in place); local-file audio cast on the phone after this change (same headphones
  fallback path as the no-favicon direct link, which was verified); `og:image`/`twitter:image`
  fetched from a live page (parser unit test only); page fetch on sites that block non-browser
  User-Agent (fallback headphones expected).

## 3l. Send-and-Disconnect + All-Display Kill Switch (Session 24, verified)

> Session 32 removed the **Disconnect after sending** toggle; send-and-disconnect now applies
> only to **Warning to all (and bail)**. See section 3t. The detach mechanics below are
> unchanged.

- **Send-and-disconnect (`MainActivity`, `PageCastController`, `CastManager.detach`,
  `CastV2Pool.detach`, `DlnaBackend.detachAll`):** Check this network has a toggle button
  `Disconnect after sending` (outlined small style toggled with `styleToggle`; applies to Test
  image / Warning sends to one display or to all). `sendNetworkImage` captures the toggle as
  `networkSendDisconnect`. When every target is confirmed (PAUSED/PLAYING) or failed
  (`updateNetworkSendStatusFromActives`), `MainActivity` calls `castManager.detach(targets)`:
  Chromecast sessions are removed from `CastV2Pool` and their `CastV2Client.close()` closes the
  socket **without sending STOP**; DLNA sessions are cleared and poll jobs cancelled without
  Stop; AirPlay is not detached (disconnect stops playback) and the status line says AirPlay
  stays connected. Then `PageCastController.stop(keepImageMs = 5000)` ends the local session
  and removes the image channel 5 s later so receivers can finish their second image fetch
  (without the delay the second request 404s). Status messages: `Sent to <name> and
  disconnected. The image stays on screen until replaced or restarted.` (single/many/partial);
  logs: `PageCast: warning image send-and-disconnect confirmed=N failed=N airplayKept=false`,
  `Cast: castv2 detach (N) without stop`. A cast-stop flag suppresses the generic `Cast
  stopped.` status. **Verified (Basement TV):** warning to Basement TV with the toggle on:
  image served twice (200), `castv2 detach (1) without stop`, channel removed 5 s later, UI
  showed the sent-and-disconnected message; receiver probe showed Default Media Receiver
  `PAUSED` with the image contentId after detach and after force-stopping the app. Separate
  probe test: image stayed `PAUSED` 35 s after `am force-stop`. **Not verified:** hours/days of
  persistence (receiver restart/idle or URL reload will fail once the phone leaves the
  network); AirPlay detach (unsupported, kept connected); DLNA detach on real hardware.
- **Blocked image (`pagecast/BlockedImage.kt`, new strings):** 1280x720 PNG (53,106 bytes)
  built like WarningImage: thin frame, outlined heading box with `ic_warning` + `CAST BLOCKED`,
  body `The previous content on this display has been stopped. This cast blocks it while the
  system administrator regains control of the network and devices.` / `Do not restart the
  previous cast on this display.` / `Turn off or unplug this display until the administrator
  can secure the device.` No network name, no footer. Served through a proxy image channel and
  removed 5 s after the kill switch finishes (`BLOCK_IMAGE_KEEP_MS = 5000`).
- **One-shot Chromecast control (`cast/CastV2KillSwitch.kt`):** fresh TLS CASTV2 connection to
  a discovered Chromecast, device-auth challenge, CONNECT + receiver GET_STATUS, then receiver
  `STOP` for every running app session and wait for RECEIVER_STATUS with no apps (4 s).
  Stop-only returns success with `hadActiveCast=false` when no app was running. Block mode then
  sends receiver `LAUNCH` for `CC1AD845`, waits for its `transportId`, CONNECTs, sends media
  `LOAD` (`contentId` image URL, `contentType=image/png`, `streamType=NONE`), waits for
  MEDIA_STATUS `PLAYING`/`PAUSED` (6 s), then closes the socket **without STOP**. Logs
  `CastV2: kill switch stop <host> apps=N cleared=true` / `apps=0`, `CastV2: kill switch block
  <host> apps=N blocked=true`, `Cast: kill switch done mode=stop|block ok=N failed=N`. Uses
  `CastV2ReceiverStatus.apps()` JSON parser (org.json; unit test is not possible with the
  Android stub, so verified on device).
- **DLNA (`DlnaBackend.stopOrBlockDevice`):** one-shot SOAP GetTransportInfo (to report
  `hadActiveCast`), Stop, and for block mode SetAVTransportURI + Play on the renderer's
  AVTransport control URL; returns `DlnaStopResult`. `detachAll()` clears sessions without
  Stop. Untested on a real DLNA renderer (none on the LAN).
- **CastManager (`stopOrBlockAll`, `detach`):** resolves each Chromecast via
  `castV2Discovery.find`, runs all targets in parallel on `Dispatchers.IO`, reports
  `DisplayStopResult(destination, ok, hadActiveCast, blocked, error)`; AirPlay returns failure
  `AirPlay displays are not supported by Stop all casts.` `detach(destinations)` returns false
  when AirPlay targets are kept.
- **UI (`MainActivity`, `activity_main.xml`):** Check this network adds
  `networkDisconnectButton` (toggle), `networkEmergencyRow` with `networkStopAllButton` (Stop
  all casts) and `networkBlockAllButton` (Block all displays); hidden when no displays. Both
  kill-switch buttons show an AlertDialog confirmation with the device count
  (`action_cancel` / `Stop all` / `Block all`). `runKillSwitch` first stops local page cast /
  active casts, suppresses the generic cast-stopped status, renders BlockedImage, creates the
  proxy image channel, runs `stopOrBlockAll`, sets a result message, and schedules channel
  removal after 5 s; buttons are disabled while running (`networkKillRunning`). Layout now
  exceeds 80 views (lint `TooManyViews` warning).
- **Verified (S7 edge, Session 24; one-time user permission for both TVs during the
  stop/block test round):**
  - Stop all casts (Basement TV had a detached warning image; Guest Room TV idle): `kill
    switch stop <ip> apps=1 cleared=true` (Basement TV), `kill switch stop <ip> apps=0`
    (Guest Room TV), `kill switch done mode=stop ok=2 failed=0`; probes showed apps empty on
    both; UI `Stopped active casts on 1 display(s).`
  - Block all displays: `kill switch block image bytes=53106 gen=1`, image served twice for
    each TV (four `image served` lines, 53106 bytes), `kill switch block <ip> apps=0
    blocked=true` on both TVs, `done mode=block ok=2 failed=0`; both probes showed Default
    Media Receiver `PAUSED` with contentId of the blocked PNG; fetched PNG viewed (frame, icon
    + CAST BLOCKED, all three paragraphs, no clipping); channel removed after the 5 s keep
    window.
  - Force-stopped the app and re-probed 5 s later: both TVs still PAUSED with the blocked image
    contentId. Relaunched the final APK and ran Stop all casts: `apps=1 cleared=true` on both,
    `done mode=stop ok=2 failed=0`, both probes apps empty, UI `Stopped active casts on 2
    display(s).`; a second Stop all casts logged `apps=0` on both and showed `No active casts
    were found on 2 display(s).`
  - Cleanup: app force-stopped, `stay_on_while_plugged_in=0`, `user_rotation=0`, no `adb
    reverse`, temp files removed, Emby server pid 6477 still running.
- **Checks:** 81 unit tests pass; `assembleDebug` OK; lint 0 errors / 23 warnings (new
  `TooManyViews` warning for >80 views in `activity_main.xml`).
- **Not verified:** AirPlay stop/block/detach (unsupported; reported failure); DLNA stop/block
  on a real renderer; Chromecast receiver apps other than Default Media Receiver (for example
  YouTube/Netflix) stopped via receiver STOP; phone physically off the network for hours/days
  (sender disconnect simulated by detach, app force-stop, and receiver status probes;
  receiver reload after the 5 s image keep window would fail); actual TV picture (webcam
  frames were black; verified via receiver status/contentId and the fetched blocked PNG).

## 3m. Action Card, Icons, Video/Audio Intent Split (Session 25, verified)

This supersedes the Session 16–17 UI notes in 3f where they name `sourceStreamRow`, the old
network all/emergency rows, or `Choose a video` for plain text shares.

- **Icons (`res/drawable/`):** added white 24dp vector icons `ic_video` (smart display),
  `ic_page` (globe), `ic_slides` (slideshow), `ic_file` (folder), `ic_screen_share`,
  `ic_network` (Wi-Fi), `ic_image`, `ic_link_off`, `ic_block`, `ic_refresh`, `ic_stream`
  (live TV), `ic_proxy` (swap), `ic_direct` (link), `ic_open_external`. Existing `ic_audio`,
  `ic_warning`, `ic_stop` are reused.
  - `item_source_row.xml`: horizontal row with 36dp `sourceIcon` in `bg_circle_outline`
    (8dp padding, tint white), then the title/subtitle column with chevron. `addSourceRow`
    takes `iconRes`; source rows: `sourceVideoRow` (ic_video), `sourceAudioRow` (ic_audio),
    `sourcePageRow` (ic_page), `sourceSlidesRow` (ic_slides), `sourceFileRow` (ic_file),
    `sourceScreenRow` (ic_screen_share), `sourceNetworkRow` (ic_network).
  - `item_network_device.xml`: Test image (`ic_image`) and Warning (`ic_warning`) buttons with
    `iconGravity=textStart`, 15dp icon, 5dp iconPadding.
  - Candidate cards: `candidateIcon` is visible for every kind; `candidateIcon(kind)` maps
    HLS/DASH -> ic_stream, VIDEO -> ic_video, AUDIO -> ic_audio.
  - Cast options: Proxy (ic_proxy), Direct (ic_direct), Open in another app (ic_open_external).
  - `styleToggle` also sets `button.iconTint` (black when selected, white otherwise) so the
    Disconnect toggle icon stays visible when selected.
- **All-displays action card (`networkActionsCard`):** all-display controls moved from below the
  device list to a `bg_card` at the top of Check this network, directly under `networkSummary`
  (visible only when devices are found). Inside: `ALL DISPLAYS` section label
  (`network_actions_label`); a 2x2 grid of equal-width outlined buttons with icon above label
  (`iconGravity=top`, 18dp icon, 4dp iconPadding, `minHeight=64dp`): `networkTestAllButton`
  (ic_image), `networkWarningAllButton` (ic_warning), `networkStopAllButton` (ic_stop;
  disabled while the kill switch runs), `networkBlockAllButton` (ic_block; disabled while
  running); 1dp divider; full-width `networkDisconnectButton` (ic_link_off).
  `networkTestStatus` sits directly below the card; `networkScanStatus`,
  `networkDevicesContainer`, and `networkRescanButton` (ic_refresh) follow. Old `networkAllRow`
  and `networkEmergencyRow` were removed. First attempt used half-width textStart buttons and
  clipped "Test image to" / "Block all"; icon-top tiles fixed it (checked in the S7 screenshot).
  `renderNetworkDevices` toggles `networkActionsCard` instead of the old rows.
- **Video/Audio split (`MediaIntent` in util/MediaTypes.kt):**
  `enum MediaIntent(val logLabel: String) { ANY, VIDEO, AUDIO }` plus
  `MediaUrlMatcher.matchesIntent(kind, intent)`:
  - VIDEO accepts `VIDEO`, `HLS`, `DASH` (not `AUDIO`).
  - AUDIO accepts `AUDIO` only.
  - ANY accepts all kinds (shared links where the user did not pick Video or Audio).
  HLS/DASH count as video; audio-only HLS is not listed under Audio. `MediaUrlMatcherTest`
  adds `intentFiltersAudioAndVideoStreams`.
- **Sniffer (`SnifferEngine`):** `setIntent(intent)` stores `@Volatile mediaIntent` (default
  ANY); `loadPage` logs `intent=video|audio|any`; `handleRequest` skips `detect` hits that fail
  `matchesIntent` before dedupe/headers/candidate creation. `onPageFinished` uses
  `autoPlayJs(mediaIntent)`: target selector `video` (VIDEO), `audio` (AUDIO), `video, audio`
  (ANY); AUDIO uses audio/generic play selectors (no video.js/YouTube/jwplayer/fp-play
  selectors) and never plays `<video>` tags.
- **MainActivity:** `mediaIntent` field. Start screen Video and Audio rows clear candidates,
  render, and call `showWebStep(share=false, mode=STREAMS, intent=VIDEO|AUDIO)`; Whole web page
  forces ANY. `showWebStep(share, mode, intent)` sets `mediaIntent` and `sniffer.setIntent`,
  and picks the title (`title_stream_video` Video / `title_stream_audio` Audio / `title_stream`
  Video or audio; shared `title_choose_video` / `title_choose_audio` / `title_choose_media`),
  URL hint (`url_hint_video`, `url_hint_audio`, `url_hint`), streams label
  (`streamsLabelText`: `VIDEO STREAMS` / `AUDIO FILES` / `STREAMS`), and empty text
  (`empty_streams_video_*`, `empty_streams_audio_*`). Back from Cast to WEB preserves
  `mediaIntent`. `openUrl` rejects a direct link whose kind fails `matchesIntent`, clears
  candidates, shows `status_intent_mismatch_video` / `_audio`, and logs
  `Ingress: stream rejected kind=<KIND> intent=<intent>`. `addCandidate` re-checks intent.
  Status counts use `status_video_found` / `status_audio_found` (`%1$s` count, no new plurals
  lint warnings) and `status_no_video_found` / `status_no_audio_found`; logs `sniff page ...
  intent=`.
  - `handleIntent`: `mediaIntentForMime` maps HLS/DASH/video MIME to VIDEO, audio MIME to
    AUDIO, text/plain to ANY. `openSharedUrl` handles direct links and sniffed pages in one
    place: direct mismatch -> source step + status; direct match -> cast step; otherwise sets
    `lastPageUrl`, calls `showWebStep(share=true, intent=...)` **before** `openUrl` so the
    sniffer already filters the first requests. Shared text/plain pages show
    `Choose video or audio` and all kinds.
- **Strings:** removed `source_stream_title/desc`; added `source_video_*`, `source_audio_*`,
  `title_stream_video/audio`, `title_choose_audio/media`, `network_actions_label`, and the
  empty/hint/label/status/mismatch strings listed above.
- **Verified (S7 edge, Session 25):** this work was UI and filtering only; no casts and no TV
  commands were sent (Stop all casts confirmation was opened and Cancelled). Screenshots
  viewed: start screen (icons + Video/Audio rows), Audio empty step, Audio result on
  `pages/multi.html` (`AUDIO FILES`, `1 found`, `audio.m4a` only), Video result
  (`VIDEO STREAMS`, `3 found`: `master.m3u8`, `sample.mp4`, `index.m3u8`; no `audio.m4a`),
  shared text/plain page (`Choose video or audio`, `STREAMS`, 4 found incl. `audio.m4a`), and
  the network action card (all labels visible). Mismatch checks via ACTION_VIEW: audio/mp4 on
  `sample.mp4` -> `This link is not an audio file...`; video/mp4 on `audio.m4a` -> `This link
  is not a video stream...`. Test server on localhost through `adb reverse`, then stopped.
- **Checks:** 82 unit tests pass (`MediaUrlMatcherTest` +1); `assembleDebug` OK; lint 0 errors
  / 23 warnings (no new warning; `TooManyViews` remains).
- **Not verified:** audio-only HLS under Audio (excluded by design; listed under Video or
  shared ANY); click-to-play audio pages; other screen densities / font scales for the new
  icon rows and card; casting paths were not re-run because no cast code changed.

## 3n. Warning to All: Bail vs Keep Connection + Stop Broadcast (Session 26)

- **Action card (`activity_main.xml`):** the single `networkWarningAllButton` tile was replaced
  by two full-width textStart outlined buttons with `ic_warning`: `networkWarningAllBailButton`
  (`Warning to all (and bail)`) and `networkWarningAllKeepButton` (`Warning to all (keep
  connection)`). `networkTestAllButton` is now also full-width textStart (`ic_image`). New
  `networkStopBroadcastButton` (`Stop broadcast to all displays`, `Widget.CastToAll.Button.
  Primary.Small`, white fill, `ic_stop` tinted black, initially `gone`) sits under the keep
  button. `networkStopAllButton`/`networkBlockAllButton` stay as the 2-tile icon-top row;
  divider + `networkDisconnectButton` (both removed in Session 32; see section 3t). Card grows
  by about one row plus the stop button when it appears; all labels fit on one line at
  720x1280 (screenshot checked in Session 26).
- **MainActivity state (updated Session 32):** `networkSendKeepAll` is false for all other
  sends. `sendWarningToAll(bail)` calls `sendNetworkImage(devices, WARNING,
  disconnectAfterSend = bail, keepConnectionAll = !bail)`. Thus only **Warning to all (and
  bail)** disconnects after sending; **Warning to all (keep connection)** keeps connections
  and offers **Stop broadcast to all displays**. Single-display Test image/Warning and **Test
  image to all** call `sendNetworkImage` with default `disconnectAfterSend = false` and keep
  their connections; the `Disconnect after sending` toggle and `networkDisconnectSelected`
  were removed in Session 32. `sendNetworkImage` takes `disconnectAfterSend: Boolean = false`
  and `keepConnectionAll: Boolean`; the coroutine guard also checks keep/disconnect mode;
  logs `PageCast: <kind> keep connection requested displays=N` or `<kind> disconnect after
  send requested displays=N`. `updateNetworkActionButtons` shows `networkStopBroadcastButton`
  only when `networkSendKeepAll && networkSendKind != null` and disables it during the kill
  switch; `clearNetworkSend` resets `networkSendKeepAll` and refreshes the buttons.
- **Status and stop flow:** keep-all success (`pending <= 0`, confirmed non-empty, no failures)
  shows `network_warning_kept` / `network_warning_kept_many` ("Warning image sent to N
  display(s). Connections are kept open. Tap Stop broadcast to all displays when done.");
  partial/failed sends use the existing result messages and still keep the stop button if
  connections remain. `stopKeptWarningBroadcast()` logs `PageCast: warning image stop kept
  broadcast displays=N`, stops the page cast first (so `handlePageCastEnded` sets
  `network_warning_kept_stopped` "Stopped the warning broadcast on all displays." and clears
  state) then calls `castManager.stop()`. If `pageCast` is not running, it still calls
  `castManager.stop()` and forces the cleared/stopped status. The bottom **Stop casting**
  button also ends a kept warning via the page-cast watchdog and shows the same stopped
  message. `runKillSwitch` clears the send and hides the stop button.
- **Strings:** removed `network_warning_all`; added `network_warning_all_bail`,
  `network_warning_all_keep`, `network_stop_broadcast_all`, `network_warning_kept`,
  `network_warning_kept_many`, `network_warning_kept_stopped`.
- **Verified (S7 edge, Session 26):** `testDebugUnitTest` 82 tests / 0 failures;
  `assembleDebug` OK; `lintDebug` 0 errors / 23 warnings. Screenshot of Check this network
  viewed: `ALL DISPLAYS`, Test image to all, Warning to all (and bail), Warning to all (keep
  connection), Stop all casts, Block all displays, Disconnect after sending all readable and
  not clipped; `Stop broadcast to all displays` stays hidden before a kept broadcast; list
  shows 2 displays (Basement TV and Guest Room TV). A safe Basement-TV-only Warning tap
  (plus one rescan retry) failed before any cast with `Could not find Basement TV on this
  network`; logcat showed `CastV2: mDNS resolve failed <service> code=3` for both Chromecast
  services and `no mDNS address for Basement TV` (Android NSD resolve failure). The error-panel
  stop cleared the failed session (`castv2 stop all (1)`); no image was loaded on any TV and
  Guest Room TV got no command.
- **Not verified:** runtime of **Warning to all (and bail)**, **Warning to all (keep
  connection)**, and **Stop broadcast to all displays** (not tapped: all-to buttons include
  Guest Room TV, and the cast target rule allows Basement TV only without a new one-time
  permission; the LAN mDNS resolve failure also blocked a Basement-only cast); kept success /
  stopped status on screen; AirPlay/DLNA paths; other densities/font scales.

## 3o. Persistent Stop/Block Cast Guard Service (Session 27, verified)

- **`cast/CastGuardService.kt`:** foreground service started by **Stop all casts** /
  **Block all displays** (`CastGuardService.start(context, mode, destinations)`), with
  `CastGuardMode.STOP|BLOCK`, `CastGuardPhase.IDLE|STARTING|RUNNING|STOPPING|STOPPED|FAILED`,
  and shared `CastGuardService.state` (`CastGuardState`: phase, mode, total, ready, failed list,
  message; `active` covers STARTING/RUNNING/STOPPING). `START_NOT_STICKY`. Captures the
  destination list in the start intent extras (`mode`, `protocols`, `ids`, `names`, `details`)
  and guards only those displays; displays discovered later are not added. AirPlay targets fail
  with the existing `error_kill_airplay_unsupported` message and the service continues on the
  other displays. Each display job fails after 3 consecutive failures
  (`MAX_GUARD_ATTEMPTS = 3`; retry delays 1 s then 2 s); when every device has failed (or block
  image/proxy setup fails) the service fails, sets state FAILED, removes its image channel,
  releases foreground/wake lock, posts failure notification ID 4204, and stops. An unexpected
  `onDestroy` while active also marks FAILED with `error_cast_service_stopped` and posts the
  failure notification. Holding a partial wake lock (`PowerManager.PARTIAL_WAKE_LOCK` tag
  `CastToAll:guard`, no timeout, lint-suppressed `WakelockTimeout`) keeps polling/connections
  alive with the screen off; released on stop/fail/destroy. Logs `guard holding wake lock while
  active`.
- **Foreground notification / manifest:** `FOREGROUND_SERVICE_SPECIAL_USE` permission and
  `CastGuardService` declared `exported=false`, `foregroundServiceType="specialUse"` with
  `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE">`. ServiceCompat
  `startForeground` type is `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` on API 34+,
  `FOREGROUND_SERVICE_TYPE_MANIFEST` on API 29–33, 0 below. Channel `cast_guard` ("Cast
  blocking service", low importance, no badge); active notification ID 4203 with title
  `Blocking casts` / `Stopping new casts`, starting/partial/on/stopping text, content intent to
  `MainActivity`, `Turn off` action (PendingIntent.getService `ACTION_TURN_OFF`), ongoing, silent, and
  onlyAlertOnce (no autoCancel). Starting a new service cancels failure notification 4204. Failure notification title `Cast service failed`, text = reason,
  autoCancel, opens `MainActivity`. Channel ID `cast_guard` is shared by both notifications.
- **Turn-off flow (`ACTION_TURN_OFF` from in-app button or notification):** sets STOPPING and
  updates UI/notification, cancels pending start/guard jobs (joins up to 1.5 s), then runs one
  one-shot `CastManager.stopOrBlockAll(clearTargets, null)` with an 8 s timeout (AirPlay
  excluded), removes the proxy image channel, sets state STOPPED with any clear failures
  (`Cast service is off. Could not clear ...`), logs `guard service stopped mode=... cleared=N
  failed=N`, removes foreground notification, releases wake lock, stops service. Logs
  `guard service turn off requested mode=...`, `guard service clearing displays mode=...
  displays=N`, per-target `CastV2: kill switch stop <host> apps=N cleared=true|apps=0`,
  `Proxy: image channel removed`.
- **`cast/CastV2Guard.kt`:** persistent TLS CASTV2 guard for one Chromecast. Device auth
  (`0A 00`), `CONNECT` to receiver-0, `GET_STATUS`, then mode setup. STOP mode sends receiver
  `STOP` for every initial app session and waits for RECEIVER_STATUS with no apps (4 s), logs
  `CastV2: guard stop <host> ready cleared=N`; then keeps the socket open, polls receiver
  status every 1200 ms, pings every 4000 ms, logs `guard stop <host> override app=<appId>
  apps=N` when an app appears, and sends STOP with a 1200 ms per-session retry until apps are
  empty. BLOCK mode clears apps, sends receiver `LAUNCH` for Default Media Receiver
  `CC1AD845`, waits for its `transportId`, CONNECTs, sends media `LOAD` of the blocked PNG URL
  (`contentType=image/png`, `streamType=NONE`), waits for MEDIA_STATUS `PLAYING`/`PAUSED` (6 s),
  logs `CastV2: guard block <host> ready cleared=N blocked=true`. It then monitors receiver and
  media status: wrong apps get receiver STOP and tracked session/transport reset; empty apps
  trigger `reassert app=missing` and a new LAUNCH (1200 ms retry); a new Default Media Receiver
  session logs `new session; loading blocked image` and sends CONNECT+LOAD; wrong media
  contentId logs `override media`; IDLE / LOAD_FAILED / wrong content reloads the blocked image
  every 1200 ms; successful blocked media sets `blockLoaded=true` and logs
  `guard block <host> restored`. Heartbeat PING gets PONG; receiver CLOSE or socket error
  throws and the outer loop reconnects, counting failures (3 attempts -> `CastGuardException`).
  Runs on the service IO scope; no logs include image data or URLs (only host).
- **`cast/CastV2KillSwitch.kt`:** `CastV2ReceiverStatus` now has `MediaEvent` and
  `mediaEvent(payload)` for MEDIA_STATUS/LOAD_FAILED/INVALID_REQUEST (contentId, playerState,
  idleReason); a MEDIA_STATUS with no status entry maps to `playerState=IDLE`,
  `idleReason=NO_STATUS` so the guard reloads the blocked image. The one-shot kill switch
  remains for turn-off clearing.
- **DLNA guard (`DlnaBackend.guardOnce`, `DlnaGuardResult`; `DlnaSoap.getMediaInfo`,
  `DlnaSoapParser.mediaUri`):** `CastManager.guardDlnaDevice` delegates to
  `DlnaBackend.guardOnce(device, blockMedia)`; `CastGuardService.runDlnaGuard` polls every
  1500 ms (`DLNA_GUARD_POLL_MS`). It reads GetTransportInfo and GetMediaInfo (with XML entity
  unescape on CurrentURI). STOP mode stops active playback (`Stop`); BLOCK mode returns success
  unchanged if active and CurrentURI equals the blocked image URL, otherwise stops if active
  and sends SetAVTransportURI + Play (changed=true, logs `DLNA: guard stop|block <name>
  ready` on first success and `override` when changed). Missing GetMediaInfo response or an
  active transport with no CurrentURI returns failure; 3 consecutive failures mark the display
  failed. `DlnaSoapTest.parsesCurrentUriFromMediaInfo` added.
- **`cast/CastManager.kt`:** `findCastV2(device)` exposes cached discovery for the guard;
  `guardDlnaDevice(device, blockMedia)` calls `DlnaBackend.guardOnce`; `stopOrBlockAll` kept
  for turn-off clearing.
- **UI (`MainActivity`, `activity_main.xml`, `strings.xml`):** `guardState` collected from
  `CastGuardService.state`; on changes refreshes devices/buttons/status and logs
  `guard turn off requested from screen` from the off button.
  `networkGuardOffButton` (white `Primary.Small` with black `ic_stop`), added after the
  stop/block tile row, is visible only while `guardState.active`; text `Turn off stop service`
  / `Turn off block service` / `Turning off cast service…`, disabled during STOPPING. While
  active, Test image to all, both warning-to-all buttons, Disconnect after sending, Stop all
  casts, Block all displays, Stop broadcast, and per-device Test image/Warning are disabled.
  Status strings: `Starting cast service on N display(s)…`, `Stop service is on for N
  display(s). It stops new casts until you turn it off.`, `Block service is on for N
  display(s). It replaces new casts with CAST BLOCKED until you turn it off.`, partial
  `Cast service is on for R of N displays. Failed: ...`, `Turning off cast service…`, `Cast
  service is off.`, clear-failure text, `Cast service failed: ...`. Confirmations:
  `Start stop service?` / `Start block service?` with body describing the running service;
  actions `Start stop service` / `Start block service`. `runKillSwitch` stops local page
  cast/active casts, clears network send UI, builds targets (including protocols; DLNA and
  Chromecast, AirPlay too) and calls `CastGuardService.start`; no longer runs one-shot stop
  directly. Removed old kill result strings and `BLOCK_IMAGE_KEEP_MS`; guard image channel now
  stays for service lifetime.
- **Verified (S7 edge, API 26, debug APK, Session 27; Basement TV only, no Guest Room TV
  commands):** 83 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 23 warnings
  (fixed new `WakelockTimeout` by suppression and kept baseline). Card/dialog screenshots and
  UI dumps: initial card unchanged; Stop confirmation says `Start a stop service...`; Block
  confirmation says `Start a block service...`; both Cancel back to card. Failure path (direct
  service start with an unresolvable name): after 3 attempts UI showed `Cast service failed:
  ... Could not find ...`, notification 4204 posted with the reason, 4203/service/wake lock
  gone, controls re-enabled. BLOCK mode (direct start for Basement TV only): logs
  `guard service start mode=block displays=1`, `guard block <host> ready cleared=0
  blocked=true`, proxy served 53106-byte image; UI showed `Block service is on for 1
  display(s)...`, white `Turn off block service`, controls disabled, wake lock held,
  foreground notification `Blocking casts` / `On 1 display(s) until you turn it off`. A separate
  CASTV2 client on the PC simulated a second sender: (1) LOAD with a changed contentId made the
  receiver report IDLE and the guard reloaded the blocked image; probe confirmed final
  `PAUSED` with the original contentId; (2) LAUNCH of Backdrop/YouTube caused the receiver app
  list to become empty, the guard logged `reassert app=missing`, launched Default Media
  Receiver, served/reloaded the blocked image (`restored`), and the probe ended with
  `CC1AD845` + original contentId. Turning off via the white button: `guard turn off requested
  from screen`, `guard service turn off requested mode=block`, clearing, `kill switch stop
  <host> apps=1 cleared=true`, image channel removed, `guard service stopped mode=block
  cleared=1 failed=0`, UI `Cast service is off.`, controls enabled, notification/wake lock/
  service gone. STOP mode (direct start for Basement TV only): `guard stop <host> ready
  cleared=0`; UI showed `Stop service is on for 1 display(s). It stops new casts until you turn
  it off.`, `Turn off stop service`, foreground notification `Stopping new casts`. A second
  sender LAUNCH of `CC1AD845` briefly produced receiver apps `[CC1AD845]`; guard logged
  `guard stop <host> override app=CC1AD845 apps=1`; receiver apps became empty about 0.3 s
  later and final probe apps were empty. Turning off STOP service cleared with `kill switch
  stop <host> apps=0`, `guard service stopped mode=stop cleared=1 failed=0`, UI off. Cleanup:
  app force-stopped, settings restored (`stay_on_while_plugged_in=0`, `user_rotation=0`), no
  adb reverse, temp files removed, Emby pid 6477 alive, phone port 8099 closed.
- **Not verified:** notification `Turn off` action tap (same `ACTION_TURN_OFF` service path as
  the in-app button, which was tested); DLNA guard on a real renderer; AirPlay guard failure on
  a real AirPlay receiver; BLOCK mode's wrong-app STOP branch (test TV cancelled/closed app
  launches before the guard saw the app; it reasserted Default Media Receiver and restored the
  blocked image); long screen-off/Doze runs; Android 14+ `specialUse` FGS behavior; multiple
  displays guarded at once; partial-failure UI with real mixed displays; displaying new
  displays after start (not added by design).

## 3p. Display Audit Log + Sonos / Audio-Only Casting (Session 28, verified on Chromecast)

- **Audit model (`cast/DisplayAudit.kt`, new):** `AuditFormat.cleanText` (maps ISO control
  characters to spaces, collapses whitespace, trims, length limit), `AuditFormat.safeUrl`
  (removes `?query` and `#fragment`, replaces the local proxy token path segment
  `/<token>/(proxy|local|art|wrap|wraps|live|img)` with `/<token>/`, truncates to 140),
  `DisplayAuditSnapshot` (`device, ok, state, appName, appId, title, contentType, url, note,
  error`) with `signature()`, `summary()`, `reportBlock()`. `AppLog.safeUrl` now applies the
  same proxy-token redaction so logs never show the per-session random path token.
- **Chromecast probe:** private `CastV2Audit` in `DisplayAudit.kt` opens TLS port 8009,
  device auth `0A00`, CONNECT + receiver `GET_STATUS`; selects `CC1AD845` (Default Media
  Receiver) or the first app; other apps return state `app` with displayName/statusText;
  for DMR connects to `transportId ?: sessionId` and sends media `GET_STATUS`; maps
  PLAYING/PAUSED/BUFFERING/LOADING/IDLE to playing/paused/buffering/loading/idle; title from
  metadata title/artist else app statusText; contentType and contentId sanitized; timeouts
  2.5 s auth, 3 s receiver, 2.5 s media with 250 ms read slices. Read-only: never sends
  STOP, LAUNCH or LOAD and never fetches media or artwork. `CastV2ReceiverStatus` parser
  gained `AppSession.displayName`/`statusText` and `MediaEvent.contentType`/`title`/`artist`.
- **DLNA/Sonos probe:** `DlnaBackend.inspectDevice` sends AVTransport `GetTransportInfo` and
  `GetMediaInfo` (read-only), maps transport state, returns `DlnaInspectResult` with title
  from `DlnaSoapParser.mediaTitle` (parses `dc:title` from plain or escaped DIDL, including
  double-escaped titles). `CastManager.auditDevices` runs per-device probes concurrently on
  IO; missing discovery answers and probe exceptions become error snapshots. AirPlay audit
  only reads `CastManager.actives` (the app's own cast) else state `unknown` + note; it sends
  no AirPlay probe.
- **UI/lifecycle (`MainActivity`, `res/layout/dialog_display_audit.xml`,
  `res/layout/activity_main.xml`, strings):** `networkAuditButton` (`Audit displays`, `ic_log`)
  sits above the card divider. `showDisplayAuditDialog` snapshots `discoveryUi.devices`, opens
  a `Display audit` AlertDialog with status, Pause watching / Watch displays button,
  selectable 11sp monospace text (CURRENT STATES + ACTIVITY LOG), Close and Save log. Polls
  immediately then every `AUDIT_POLL_MS=4000` in `lifecycleScope` while the dialog is open and
  watched; AppLog module `Audit` records `display audit opened devices=N`, initial
  `<name>: <summary>`, `<name> changed: <summary>`, `<name> left the network`,
  `display audit paused|watching`, `display audit closed events=N`, and
  `display audit log saved bytes=N`. Keeps at most `AUDIT_MAX_EVENTS=300` lines per activity
  (not persisted across process death). `onStop` cancels polling, sets
  `auditPausedByBackground` and shows the background status; `onStart` restarts polling when
  watching. **Save log** uses `ActivityResultContracts.CreateDocument("text/plain")` with
  `cast-audit-yyyyMMdd-HHmmss.txt`; the report has title, generated time, display count, note
  (URLs omit query/fragment; no cookies or tokens), CURRENT STATES report blocks, and
  ACTIVITY LOG lines; it refuses with the checking toast when there are no snapshots/events.
- **Sonos:** SSDP now sends `urn:schemas-upnp-org:device:MediaRenderer:1`,
  `urn:schemas-upnp-org:device:ZonePlayer:1`, and `ssdp:all`. `DlnaDeviceInfo` gained
  `manufacturer`, `deviceType`, and `isSonos` (ZonePlayer deviceType or Sonos manufacturer);
  Sonos devices are labelled `Sonos · <model>` (guard/log label `Sonos <model>`). The device
  description parser finds the embedded MediaRenderer AVTransport service inside a ZonePlayer
  `<deviceList>` and resolves its controlURL against the description location. Casting,
  control, and guard reuse the existing DLNA backend; no new library, Sonos account, cloud
  API, grouping, or queue management. Audio-only Google Cast speakers already use the same
  `CC1AD845` Default Media Receiver path as Chromecast.
- **Verified (S7 edge, API 26, debug APK, Session 28; casts only to Basement TV; Guest Room TV
  received only read-only audit status requests, never cast/stop/block/load commands):**
  89 unit tests / 0 failures (new `DisplayAuditTest`, `DlnaSoapTest.mediaTitle`, Sonos
  ZonePlayer parser test); `assembleDebug` OK; lint 0 errors / 23 warnings. Card and dialog
  screenshots viewed; audit idle logs `display audit opened devices=2`, `Basement TV: Idle`,
  `Guest Room TV: Idle`. Direct audio link (`audio.m4a`, `audio/mp4`, via proxy) to Basement
  TV logged `Cast: cast requested displays=1 ... mime=audio/mp4`, `CastV2: load media ...
  image=false mime=audio/mp4`, `Proxy: stream 206 ...`, `Cast: castv2 Basement TV
  status=PLAYING`; audit logged `Basement TV: Playing · Default Media Receiver · "audio.m4a"
  · audio/mp4 · http://<host>/<token>/proxy` and then `Basement TV changed: Idle · Default
  Media Receiver` after the 90 s clip ended. Pause/Watch toggled UI status/button and logged
  `display audit paused` / `display audit watching`. Save log via DocumentsUI
  (`com.android.documentsui/.picker.PickActivity`) wrote a 579-byte
  `cast-audit-<stamp>.txt` in Downloads (`display audit log saved bytes=579`); contents
  verified: header, current states, playing and Idle change lines, no query string. Closed
  dialog logged `display audit closed events=3`; stopping the cast logged `Cast: castv2 stop
  all (1)` and `CastV2: stop requested <host>`. Finding: the saved report from the pre-fix
  device build contained the raw local proxy token path; `AuditFormat.safeUrl` and
  `AppLog.safeUrl` now replace it with `<token>` (covered by unit tests).
- **Not verified:** real Sonos, DLNA renderer, or AirPlay receiver (none on the test LAN;
  Sonos/AirPlay/DLNA paths are unit-tested or sample-description-tested only); audio-only
  Google Cast hardware; background pause/resume UI on device (`onStop`/`onStart` logic is
  implemented but was not exercised); audit error and `left the network` branches on device;
  save-log with the redacted token was not re-run on device after the token-redaction change.

## 3q. Live Camera + Microphone Share (Session 29, verified on Chromecast)

- **Flow (`MainActivity`):** SOURCE row `sourceCameraRow` ("Camera" / "Stream live video and
  microphone audio from this phone.") -> `CastTarget.CameraShare` -> wizard CAST step (selected
  **Camera & microphone** card, Cast options/cast mode hidden, same inline device list) ->
  multi-select like candidates (tap displays, **Cast to N displays**; AirPlay one-display guard
  in `castSelectedLocations`) -> `startCameraShareToDestinations` -> runtime permissions
  (`CAMERA` + `RECORD_AUDIO`, plus `POST_NOTIFICATIONS` on API 33+ in the same
  `RequestMultiplePermissions` request; `askedNotificationPermission` set when included) ->
  `packageManager.hasSystemFeature(FEATURE_CAMERA_ANY)` check -> `app.cameraShare.requestStart`
  -> `CameraShareService.launch`. Screen share and camera block each other while running
  (`status_camera_share_running` / `status_screen_share_running`); camera keeps the existing
  AirPlay multi guard.
- **Manifest/service:** permissions `CAMERA`, `FOREGROUND_SERVICE_CAMERA`, `RECORD_AUDIO`,
  `FOREGROUND_SERVICE_MICROPHONE`; optional `android.hardware.camera.any` feature;
  `.camera.CameraShareService` with `foregroundServiceType="camera|microphone"`,
  `exported=false`. Service is `START_NOT_STICKY`, notification ID 4205/channel `casting`,
  title `Sharing camera` (`notif_camera_share_title`), text `Camera live to <target>`
  (`notif_camera_share_text`; target is `<N> displays` for multiple), ongoing/silent/public,
  content intent opens `MainActivity` (`SINGLE_TOP|CLEAR_TOP`), one **STOP** action
  (`ACTION_STOP` PendingIntent.getService). `ServiceCompat.startForeground` uses
  `FOREGROUND_SERVICE_TYPE_CAMERA or FOREGROUND_SERVICE_TYPE_MICROPHONE` on API 30+ and type 0
  below (lint `InlinedApi` avoided); start failure calls `cameraShare.fail(startEpoch, ...)`.
  Service Stop calls `cameraShare.stop()` + `castManager.stop()`; `onDestroy` stops a still
  running session. A second CastKeepAlive notification (`Camera live` / `Streaming to
  <target>`) is posted by the existing cast keep-alive service, as with screen share.
- **Controller pipeline (`camera/CameraShareController.kt`):** `CastToAllApp.cameraShare`
  singleton. Fixed output 1280x720, 30 fps, 3 Mbps H.264, 1 s I-frame,
  `REPEAT_INTERVAL_US=33333`; reuses `LiveEncoder` + `LiveSegmenter(ch, 30, 44100, "CameraShare")`
  + `LiveHlsChannel`; microphone audio via `AudioCapture(app, projection = null,
  logTag = "CameraShare")` (always microphone mode, 44.1 kHz mono AAC 128 kbps, buffer 8192);
  `CastMedia(url, "application/x-mpegurl", title = "Camera live", isHls = true)` through
  `CastManager.castMany(destinations, media)`. Camera2: back camera preferred, first camera
  fallback (front); preview size closest to 1280x720 from `SCALER_STREAM_CONFIGURATION_MAP`
  `getOutputSizes(SurfaceTexture)` (landscape preferred); AE range containing 30 with smallest
  span, else max upper <=30, else min upper; `TEMPLATE_PREVIEW` target the renderer surface,
  continuous-video AF if supported; Camera2 callbacks on main Handler and guarded by session
  epoch. The existing live classes (`LiveEncoder`, `LiveSegmenter`, `AudioCapture`,
  `AacEncoder`) gained optional `logTag` defaulting to `ScreenShare`; screen-share callers are
  unchanged.
- **Renderer/geometry (`camera/CameraRenderer.kt`, `camera/CameraGeometry.kt`):** EGL14
  context on thread `CameraShareGL`; `SurfaceTexture` OES external texture with default buffer
  size preview WxH, `HandlerThread` frame listener sets an atomic flag; loop paced at 30 fps
  with `LockSupport.parkNanos`; clears black, draws a quad fitted by `CameraGeometry.fit
  (inputW, inputH, rotation, 1280, 720)`; texture matrix combines SurfaceTexture matrix with
  `T(0.5)*rotate(deg)*scale(-1,1 if front)*T(-0.5)`; `eglPresentationTimeANDROID` monotonic ns;
  swap interval 0. Logs `camera renderer started WxH fps=30 preview=WxH`, debug
  `camera frames drawn=N` every 300 frames, `camera renderer stopped frames=N`;
  `eglSwapBuffers` failure logged. `CameraGeometry.rotationDegrees` is back
  `sensorOrientation - displayRotation` and front `sensorOrientation + displayRotation`
  (normalized 0..359); `fit` swaps width/height for odd 90-degree rotations and returns
  centered NDC half-extents (portrait camera in 1280x720 -> pillarbox, landscape -> full).
  `CameraGeometryTest` covers back/front rotations and fit cases.
- **Live rotation:** `DisplayManager.DisplayListener` on `Display.DEFAULT_DISPLAY` ->
  `updateRotation` -> `renderer.setTransform(rotation, frontFacing)`; encoder, segmenter,
  channel and URL stay unchanged. Logs `camera rotation=R display=D sensor=S`.
- **Stop/cleanup:** watchdog polls `castManager.actives` every 500 ms (matching protocol and
  device id or name and title); all matching ERROR -> finish with error and stop own casts only;
  session disappears after being seen -> clean stop; 25 s start timeout -> error/stop own casts.
  `finishInternal` cancels watchdog, unregisters display listener, stops/closes camera session
  and device on main, stops service, then on IO stops audio, releases renderer, finishes
  segmenter, releases encoder, removes the live channel, and invokes `onEnded` on main only if
  no newer session started. Cast notification Stop / in-app Stop / cast ended / notification
  Stop all converge here. Logs: `camera share requested displays=N targets=...`,
  `encoder started ...`, `camera opened id=... facing=back|front sensor=S rotation=R
  preview=WxH`, `camera share started url=...` (redacted), `camera share stopped (...)`,
  `audio capture stopped`, `camera renderer stopped frames=N`, `segmenter finished ...`,
  `cast session ended; stopping camera share`.
- **Verified (S7 edge, API 26, debug APK, Session 29; casts only to Basement TV; Guest Room TV
  never received media/commands):** 92 tests / 0 failures; `assembleDebug` OK; lint 0 errors /
  23 warnings. UI: home **Camera** row, `Camera & microphone` selected card, multi-select
  check marks and `Cast to 2 displays`/`Cast to 1 display` verified (Guest Room TV selected
  only to check the button text, then deselected before casting); camera permission dialog
  shown and both permissions granted (`camera permissions camera=true audio=true`). Back
  camera cast to Basement TV: `camera opened id=0 facing=back sensor=90 rotation=90
  preview=1280x720`, encoder/renderer/audio logs, segments `frames=63..82 fps=31..41 audio=62..92
  bytes=...` (2 s), receiver `status=PLAYING`; pause -> `PAUSED`, resume -> `PLAYING`; in-app
  Stop and notification **STOP** action both logged stop/cleanup and left no CameraShare
  service or notifications. Direct proxy HLS fetch decoded with `ffprobe`/`ffmpeg`: H.264
  1280x720 + AAC 44100 mono, nonzero audio RMS; decoded portrait frame had centered picture
  with pillarbox bars (~405 px wide). Rotation: `user_rotation=1` -> `camera rotation=0
  display=90 sensor=90`, decoded frame filled 1280 width; `user_rotation=0` -> `camera
  rotation=90 display=0 sensor=90`. Front fallback checked in a temporary preference-override
  build (reverted): `camera opened id=1 facing=front sensor=270 rotation=270` and `PLAYING`.
- **Not verified:** camera over AirPlay/DLNA; simultaneous camera cast to several displays;
  TV picture/audio by eye (decoded TS frames/audio only; frame was dark); front mirror
  direction by eye; permission denial and background casting in another app on device;
  Android 13+ combined notification/camera permission flow; Android 10+ FGS type constants on
  hardware (phone API 26 uses type 0); long runs.

## 3r. Per-Display Test Image Names (Session 30, verified single-display)

- **Test image layout (`pagecast/TestImage.kt`):** `TestImage.png(context, deviceName)`
  draws 1280x720: black background, faint frame, 190 px white `ic_logo` at top 72, gray
  `Display` label (`test_image_device_label`) at y 316, target device name in white
  medium 54 px at y 386 (shrinks by 2 px to 26 px while wider than `WIDTH - 180 = 1100 px`,
  then ellipsizes with `…`), `Cast to All` (56 px) at y 478, `Test image` (28 px gray) at
  y 522, hint (22 px dim gray) at y 596. `cleanDeviceName(raw, fallback)` collapses control
  characters/whitespace to single spaces, trims, caps at 80 chars (79 + `…`), and falls back
  to `test_image_unknown_display` (`Unknown display`) when blank. PNG is ~37 KB for
  `Basement TV`. New `TestImageTest` covers cleanup, fallback, and cap (95 tests total).
- **Network panel rendering (`MainActivity.sendNetworkImage`):** for `NetworkImageKind.TEST`
  renders `targets.map { TestImage.png(context, it.device.name) }` on `Dispatchers.Default`;
  warning renders one `WarningImage`. Logs `PageCast: <kind> png bytes=<comma list>
  targets=<summary>` (single target unchanged shape). If TEST and `targets.size > 1`, calls
  `app.pageCast.sendImages(targets.zip(pngs), title, PageImageMode.TEST)`; otherwise calls
  `sendImage(targets, title, pngs.first(), mode)` (single test image and warnings keep the
  shared-channel path).
- **Per-display channels (`PageCastController`):** new fields `targetChannels`
  (`List<Pair<CastDestination, ImageCastChannel>>`) and `pendingTargetImages`.
  `sendImages(entries, title, mode)` creates one image channel per destination after
  `ensureStarted()`, logs `test image channel ready id=... -> <name> (<protocol>)` per display,
  starts the existing watchdog, then `publishPerTargetImages` publishes each PNG gen=1,
  builds its `session.imageUrl(channel.id, gen)` `CastMedia` (`image/png`, `isImage=true`),
  logs `test image sent gen=1 bytes=... -> <name> (<protocol>)` per display, and calls
  `CastManager.castManyDistinct(mediaEntries)`. `finishInternal` collects the single channel
  plus every target channel and removes all (or delays all by `keepImageMs` for
  send-and-disconnect). Shared `sendImage` / slides paths are unchanged.
- **Distinct media per destination (`CastManager`, `CastV2Pool`, `DlnaBackend`):**
  `CastManager.castManyDistinct(entries)` dedups by protocol + device id/name, groups
  google/airplay/dlna pairs, logs `Cast: cast requested displays=N google=G airplay=A dlna=D
  mime=image/png perDisplay=true`, stops protocols not listed, calls
  `castV2Pool.castManyMedia(google)` / `dlnaBackend.castManyMedia(dlna)`, and casts the first
  AirPlay pair (warning when more than one). `CastV2Pool.castManyMedia(entries)` maps key ->
  (device, media) in a `LinkedHashMap`, removes sessions not listed/failed, updates existing
  sessions with each session's own media, and starts fresh sessions with their own media;
  `castMany(devices, media)` delegates to it. `DlnaBackend.castManyMedia(entries)` maps device
  id -> (device, media), recreates each target session with its own `media.title`, calls
  `startSession(session, media)` per pair; `castMany(devices, media)` delegates to it.
- **Verified (S7 edge, API 26, debug APK, Session 30; Basement TV only; Guest Room TV not
  selected or cast to):** 95 tests / 0 failures; lint 0 errors / 23 warnings. Single **Test
  image** on Basement TV logged `PageCast: test image png bytes=37320 targets=Basement TV`,
  requested, channel ready, sent gen=1, `Cast: cast requested displays=1 ... mime=image/png`,
  `CastV2: load media ... image=true mime=image/png`, `Cast: castv2 Basement TV status=PAUSED`,
  UI `Test image sent to Basement TV. Check the display.` / `Paused on Basement TV ·
  Chromecast`. The proxy PNG was fetched (temporary local debug URL log, removed before final
  build) and viewed: 1280x720 with `Display`, `Basement TV`, `Cast to All`, `Test image`, and
  hint. Single **Warning** still logged `warning image png bytes=66348` and `PAUSED`; Stop
  cleanup clean. Final APK installed and launched; app force-stopped; cleanup restored
  `stay_on_while_plugged_in=0`, `user_rotation=0`, removed adb forward/reverse and temp files;
  Emby pid 6477 alive and phone port 8099 closed.
- **Not verified:** actual **Test image to all** sent to 2+ displays with different names
  (Guest Room TV was not used; per-display channel creation and distinct-media casting are
  code reviewed only); per-display test images over AirPlay/DLNA; TV screen viewed by eye
  (proxy PNG viewed); very long/odd device names beyond unit tests and ellipsize logic.

## 3s. Per-Display Stop Cast + Block Display (Session 31, verified single-display)

- **Cast detection (`CastDeviceActivity` in `CastModels.kt`):** pure helpers `sameDevice(a, b)`
  (matching non-blank id or same name), `activeCast(device, actives)` (same protocol + device),
  `isActive(cast)` (status CONNECTING, LOADING, PLAYING, or PAUSED; not IDLE/ERROR),
  `snapshotShowsCast(snapshot)` (snapshot ok and state in playing, paused, loading, buffering,
  app), and `isCasting(device, actives, snapshot)` = own active cast OR active snapshot.
  `CastDeviceActivityTest` (3 tests) covers matching, statuses, and snapshot states.
- **Row UI (`item_network_device.xml`, `MainActivity.renderNetworkDevices`):** row now has a
  second horizontal button row: `networkDeviceBlockAction` (`Block display`, `ic_block`) always
  present, and `networkDeviceStopCastAction` (`Stop cast` / `Stopping…`, `ic_stop`) visible
  only when `casting && !guardActive`. Row Test/Warning/Block actions are enabled only when no
  guard service is active and no stop is pending; Stop is disabled while a stop is pending.
  `networkDeviceStoppingKey` holds the display key while its stop runs.
- **Read-only network check (`MainActivity`):** fields `networkCastJob`, `networkDeviceStates`
  (`Map<String, DisplayAuditSnapshot>` keyed by `auditDeviceKey`), `networkDeviceStoppingKey`,
  and `networkRowsUiKey`. `startNetworkCastPolling()` runs in `lifecycleScope` while the
  network panel is visible: every `NETWORK_CAST_POLL_MS = 4000L` it calls
  `app.castManager.auditDevices(discoveryUi.devices)` (skipped while the list is empty),
  retains keys for listed devices, stores snapshots, and re-renders rows only when
  `networkCastUiKey(devices)` changes (cast visibility per device, stopping key, guard active).
  Started in `showNetworkCheck()` (after clearing states) and `onStart()` when on the network
  step; stopped in `showSourceStep()`, `showWebStep()`, `showCastStep()`, `onStop()`, and
  `onDestroy()`. The `actives` collector also re-renders rows only when `networkCastUiKey`
  changes; the guard collector re-renders on guard state changes.
- **Per-display stop (`MainActivity.stopCastOnDevice` + `CastManager.stopDevices`):** refuses
  while a guard is active or another stop is pending; clears network-send tracking if the
  device is one of `networkSendTargets`; computes own cast with
  `CastDeviceActivity.activeCast(device, castManager.actives.value)` + `isActive`. Sets
  `networkDeviceStoppingKey`, renders, logs `Cast: device stop requested <name>
  (<protocol>) own=true|false`, then in `lifecycleScope`:
  - Own cast: `CastManager.stopDevices(listOf(destination))`; new `CastV2Pool.stopDevices`
    removes matching sessions under `castMutex`, logs `Cast: castv2 stop devices (N)`, calls
    `stopAndClose`; new `DlnaBackend.stopDevices` cancels matching sessions, logs `DLNA: stop
    devices (N)`, sends AVTransport `Stop`; matching active AirPlay device calls
    `airPlayBackend.stop()`. Other devices are not touched.
  - Other sender: `CastManager.stopOrBlockAll(listOf(destination), null)` one-shot (Chromecast
    CASTV2 receiver STOP via `CastV2KillSwitch`; DLNA AVTransport Stop).
  On ok, the stored audit snapshot is optimistically set to idle with content fields cleared;
  `networkDeviceStoppingKey` clears, rows re-render when visible, and status is `Stopped the
  cast on <name>.` (or `No active cast found on <name>.` if `hadActiveCast=false`, or `Could
  not stop the cast on <name>: <error>` on failure). Logs `Cast: device stop result <name>
  ok=... hadCast=...`.
- **Per-display block (`MainActivity.confirmBlockDevice` / `runBlockDevice`):** dialog title
  `Block this display?`, body naming the device, positive button existing
  `network_block_confirm_action`; refuses while guard active or a stop is pending. On confirm:
  clears network-send tracking if the device is in `networkSendTargets` (calls
  `pageCast.stop()` only when that send had a single target); if that display has an own active
  cast, sets `suppressCastStoppedStatus = true` and calls `castManager.stopDevices(listOf(dest))`
  only for that display; requests notification permission; logs `Cast: guard service start
  requested mode=block displays=1 device=<name>`; calls `CastGuardService.start(this,
  CastGuardMode.BLOCK, listOf(destination))`; sets `network_guard_starting` with `1`; re-renders.
  Existing guard service handles one target unchanged (`displays=1`), shows `Block service is
  on for 1 display(s)...`, disables row/all-display actions, hides **Stop cast**, shows **Turn
  off block service**, and clears that display on turn-off.
- **Verified (S7 edge, API 26, debug APK, Session 31; Basement TV only; Guest Room TV never
  selected, cast to, or touched):** 98 tests / 0 failures; lint 0 errors / 23 warnings. Idle
  rows showed **Block display** and no **Stop cast** on both devices. Own test image on
  Basement TV showed **Stop cast** on Basement TV only; tapping logged `device stop requested
  Basement TV (GOOGLE_CAST) own=true`, `castv2 stop devices (1)`, `device stop result Basement
  TV ok=true hadCast=true`; PageCast `test image stopped (stopped)`; UI `Stopped the cast on
  Basement TV.`; button hid. With **Disconnect after sending** (the Session 31 toggle, removed
  in Session 32), a Basement TV test image detached (`castv2 detach (1) without stop`); the
  4 s read-only check showed **Stop cast** on
  Basement TV only; tapping logged `own=false`, `CastV2: kill switch stop <ip> apps=1
  cleared=true`, `device stop result ... ok=true hadCast=true`; UI `Stopped the cast on
  Basement TV.`; button hid. **Block display** on Basement TV dialog named Basement TV;
  confirm logged `guard service start requested mode=block displays=1 device=Basement TV`,
  `guard block image bytes=53106 gen=1`, `guard service active mode=block displays=1`, `guard
  block <ip> ready cleared=0 blocked=true`, `guard display ready Basement TV`; UI `Block
  service is on for 1 display(s)...`, row buttons disabled, **Stop cast** hidden, **Turn off
  block service** shown; turn-off logged `guard service stopped mode=block cleared=1 failed=0`,
  UI `Cast service is off.`, row buttons enabled. Final APK installed and launched; app
  force-stopped; settings restored (`stay_on_while_plugged_in=0`, `user_rotation=0`,
  `accelerometer_rotation` unchanged 0); adb forward/reverse removed; temp files removed; Emby
  pid 6477 alive and phone port 8099 closed.
- **Not verified:** per-display **Stop cast** over DLNA/AirPlay receivers (no DLNA renderer on
  the network; AirPlay external casts are not detected); blocking one display while another
  display keeps casting (Guest Room TV was not used); an external sender other than a
  disconnected image left by this app; two-display per-device stop/block; AirPlay block still
  fails with the existing unsupported error from the guard service.

## 3t. Removed Disconnect-After-Sending Toggle (Session 32, verified UI)

- **Removed UI/resources:** `activity_main.xml` no longer has `networkDisconnectButton` or
  the divider above it inside `networkActionsCard`; `strings.xml` drops
  `network_disconnect_after_send`; unused `drawable/ic_link_off.xml` deleted. The card ends
  with `networkAuditButton`; **Stop broadcast to all displays** still appears only while a
  kept warning broadcast is active. The per-row **Stop cast** button (Session 31) is
  unchanged.
- **MainActivity:** removed `networkDisconnectSelected`, the toggle click/style code, and
  `networkDisconnectButton.isEnabled`; `sendWarningToAll(bail)` calls
  `sendNetworkImage(devices, WARNING, disconnectAfterSend = bail, keepConnectionAll = !bail)`.
  `sendNetworkImage` parameter renamed from `disconnectOverride` to `disconnectAfterSend:
  Boolean = false`; `networkSendDisconnect = disconnectAfterSend`. Single Test image/Warning
  and Test image to all always set `networkSendDisconnect = false` and keep connections open
  (stopped by **Stop casting** or per-row **Stop cast**). Warning-to-all bail still logs
  `PageCast: warning image disconnect after send requested displays=N` and uses the unchanged
  detach path (`CastManager.detach`, `PageCastController.stop(keepImageMs = 5000)`, 5 s
  channel keep); warning-to-all keep is unchanged.
- **Verified (S7 edge, API 26, debug APK, Session 32; Basement TV only; Guest Room TV never
  selected or cast to):** 98 tests / 0 failures; `assembleDebug` OK; lint 0 errors / 23
  warnings. Network panel card showed Test image to all, Warning to all (and bail), Warning to
  all (keep connection), Stop all casts, Block all displays, Audit displays and no
  Disconnect after sending button or leftover divider; single **Test image** on Basement TV
  sent png 37320 bytes, loaded `Cast: castv2 Basement TV status=PAUSED`, had no
  `detach`/`disconnect after send` log, and bottom **Stop casting** logged `Cast: castv2 stop
  all (1)` and `PageCast: test image stopped (stopped)`. App force-stopped; settings restored
  (`stay_on_while_plugged_in=0`, `user_rotation=0`, `accelerometer_rotation` unchanged 0);
  adb forward/reverse removed; `/sdcard/window.xml` and `/tmp/cta_*` removed; Emby pid 6477
  alive; phone port 8099 closed.
- **Not verified after removal:** **Warning to all (and bail)** was not run again because it
  sends the warning to every listed display and Guest Room TV is not allowed without one-time
  permission; its detach/keep code path is unchanged and was verified on Chromecast earlier
  (sections 3l/3n). Per-display stop of a detached image was verified in Session 31 with the
  now-removed toggle; after Session 32, only Warning to all (and bail) leaves a detached
  image.

## 3u. Two-Column Home, Card Audit UI, Copy Log + Stream Preview (Session 33, verified on Chromecast)

- **Home (`activity_main.xml`, `item_source_card.xml`, `MainActivity.setupSourcePanel` /
  `addSourceRow`):** replaced the old list row layout `item_source_row.xml` (deleted) with
  `item_source_card.xml` cards. The same eight source IDs are created; `addSourceRow` puts two
  weight-1 cards (`minHeight 138dp`, `bg_card`, 5 dp inner margins, 10 dp row gap) in each
  horizontal row inside `sourceRowsContainer`. Strings shortened: **Video** / "Find video on a
  page or link.", **Audio** / "Find audio on a page or link.", **Web page** / "Web page as
  slides. Chromecast only.", **Slides / PDF** / "Show a PDF or slides file.", **Local file** /
  "Play a file from this phone.", **Share screen** / "Mirror this phone's screen to a TV.",
  **Camera** / "Stream camera and microphone live.", **Check network** / "Find displays and
  send a test image."; subheading "Pick a source."
- **Audit cards (`dialog_display_audit.xml`, `item_audit_display.xml`,
  `bg_pill_white`/`bg_pill_outline`, `MainActivity.renderDisplayAudit`/`bindAuditCard`):**
  supersedes the single text view from 3p; model/logging unchanged. Top status, Watch/Pause
  and **Copy log** buttons, then one `ScrollView` with `CURRENT STATES` cards in
  `auditDisplaysContainer` and text-only selectable monospace `auditLogText`; **Save log** and
  **Close** stay dialog buttons. `auditCards` (`LinkedHashMap<key, ItemAuditDisplayBinding>`)
  updates cards in place so 4 s polls do not reset scroll; cards rebuild only when device keys
  change; `auditLogText` updates only when its text changes. Card shows name, protocol/detail,
  state pill (white for playing/loading/buffering, outline otherwise), title, meta
  `appName · contentType · safeUrl · note` (or error), and `auditStreamButton` (**Watch
  stream** / **Listen**). New `audit_state_*` strings and `bg_pill_*` drawables.
- **Copy log:** `MainActivity.copyDisplayAuditLog()` builds the same sanitized
  `buildDisplayAuditReport()` as Save log and puts it on `ClipboardManager` via
  `ClipData.newPlainText`; refuses with checking toast if there are no snapshots/events; logs
  `Audit: display audit log copied chars=N` and toast `Display log copied.` (failure toast
  `Could not copy the display log.`).
- **Preview model (`DisplayAudit.kt`, `CastManager.kt`, `DlnaBackend.kt`, `DlnaSoap.kt`):**
  `DisplayAuditSnapshot` gains in-memory `playableUrl: String?` (not in
  `signature()`/`summary()`/`reportBlock()`), `openableStreamUrl()` and `isAudioStream()`;
  `AuditFormat.isHttpUrl`. A stream is openable only when `ok`, state in
  playing/paused/loading/buffering/app, HTTP(S) URL, and not `image/*`; accepts video/audio
  MIME types, HLS/DASH/`application/ogg`, or media extensions (`.m3u8 .mpd .mp4 .m4v .mov .webm
  .mkv .ts .mp3 .m4a .aac .ogg .oga .wav .flac`). CastV2 stores the raw `contentId` as
  `playableUrl`; DLNA `DlnaInspectResult` gains `mimeType` from
  `DlnaSoapParser.mimeType` (reads the MIME field from `protocolInfo` in plain or escaped
  DIDL); `CastManager` fills `contentType` and `playableUrl`. `stopCastOnDevice` clears
  `playableUrl` with the other content fields.
- **Player (`dialog_stream_player.xml`, `MainActivity.openAuditStream` /
  `buildAuditMediaSource` / `releaseAuditPlayer`):** added `media3-exoplayer`,
  `media3-exoplayer-hls`, `media3-exoplayer-dash`, `media3-ui` 1.11.1;
  `@OptIn(UnstableApi::class)` (`androidx.annotation.OptIn`) on the open/source methods. Dialog
  has stream title, device/MIME subtitle, 190 dp `PlayerView` (built-in controller), status,
  and Close. `ExoPlayer.Builder(this)` builds `HlsMediaSource` for HLS MIME/`.m3u8`,
  `DashMediaSource` for `application/dash+xml`/`.mpd`, else `ProgressiveMediaSource`, with
  `DefaultHttpDataSource.Factory().setUserAgent("CastToAll")`; sets MIME and media title;
  listener updates Loading/Playing/Paused/Ready/Stream ended/error status. Logs only
  `Audit: stream player opened device=<name> type=<mime>` and
  `stream player error device=<name> code=<int>` (never the URL). Pauses in `onStop`; player
  releases and `PlayerView.player` clears on dialog dismiss/`onDestroy`; audit dialog dismiss
  closes the preview. No new permissions.
- **Checks:** 101 unit tests / 0 failures (new `DisplayAuditTest` openable/unsafe/no-leak tests
  and `DlnaSoapTest.parsesMimeTypeFromProtocolInfo`); `assembleDebug` OK; lint 0 errors / 32
  warnings (extra media3 dependency-update notices).
- **Verified (S7 edge, API 26, debug APK, Session 33; cast only to Basement TV; Guest Room TV
  never selected, cast to, or touched; audit read-only probes only):** home screenshot viewed
  with two-column cards for all eight sources and shorter text; audit screenshot viewed with
  card layouts and state pills for both displays; **Copy log** showed `Display log copied.`
  toast and logged `display audit log copied chars=414`; cast `sample.mp4` via local proxy to
  Basement TV (`status=PLAYING`); audit card showed `Playing`, title `sample.mp4`,
  `Default Media Receiver · video/mp4 · http://<host>:<port>/<token>/proxy`, and **Watch
  stream**; tapping it opened the player dialog with the video frame visible and status
  `Playing`, logged `stream player opened device=Basement TV type=video/mp4`,
  `ExoPlayerImpl: Init ... AndroidXMedia3/1.11.1`, and `Proxy: stream 200 ... sample.mp4`.
  Cleanup: app force-stopped; `stay_on_while_plugged_in=0`, `user_rotation=0`,
  `accelerometer_rotation=0`; adb reverse removed; `/sdcard/window.xml` and `/tmp/cta_*`
  removed; host test server stopped; Emby pid 6477 alive.
- **Not verified:** audio **Listen** button/tap on device (helper unit-tested); HLS/DASH
  preview on device; DLNA/Sonos/AirPlay preview (no hardware; DLNA MIME parser unit-tested);
  DRM, login/hotlink/token streams and custom receiver apps in preview; player pause/seek
  controls not tapped; clipboard contents not read back by automation (standard
  `ClipboardManager` call plus toast/log confirmed); preview while audit is backgrounded;
  `onStop` pause behavior on device.

## 3v. Camera Setup/Layout, SMB Network Shares, Update Banner, Release v1 (Session 34, partially verified)

- **Camera setup step (`CameraLayout` in `camera/CameraGeometry.kt`, `camera/CameraPreview.kt`,
  `MainActivity.WizardStep.CAMERA`, `activity_main.xml`, `item_camera_choice.xml`):** the
  Camera source card now opens a preview step before cast options. `CameraLayout` is
  `HORIZONTAL(1280,720)` or `VERTICAL(720,1280)` with `fromName()`; `CameraShareController` /
  `CameraShareService` pass `cameraId` and layout name through the start intent to
  `requestStart`/`beginSession`, and the encoder/renderer use `layout.outputWidth/Height`.
  Default is back camera + Horizontal. `CameraPreview` opens Camera2 on a `TextureView` with a
  generation-safe open/close lifecycle, lists cameras (`Back`, `Front`, or `Camera N`), and
  applies an aspect-fit/rotation/mirror matrix (`setPolyToPoly` three corners). The preview
  and encoder both fit the camera image without stretching: portrait sensor in 1280x720 output
  is a centered strip with black bars, Vertical fills 9:16. `CameraShareController` uses the
  explicit camera id when valid and falls back to the old back/front choice; logs
  `layout=horizontal|vertical` and output dimensions. `CameraShare` still stops a running
  cast before preview opens. `Cast options` subtitle shows `Live camera · <camera> · <layout>`.
- **Network shares (`smb/SmbMediaManager.kt`, `LocalHttpProxy` `/smb/<id>`, `MediaCandidate.smbId`,
  `dialog_smb_browse.xml`, `item_smb_entry.xml`):** smbj opens short-lived SMB2/3 connections
  for directory listing, stat, and random-access reads. Picked files go into an in-memory
  `ConcurrentHashMap` with random 16-hex ids (`CastToAllApp.smbMedia`); credentials live only
  in that memory model and are never logged or added to URLs. The browser requires server
  (`host[:port]`), share/path, user, password; `SmbUri.parse` accepts
  `smb://[user[:pass]@]host[:port]/share/folder/file` paste input and fills the dialog. The
  browser lists folders first, filters files by the current Video/Audio intent, and opens them
  directly into cast options (no Proxy/Direct toggle; SMB always uses the proxy route
  `/<token>/smb/<id>` with HTTP Range). `LocalHttpProxy.handleSmb` opens a fresh smbj handle per
  request and closes it when the body finishes; `AppLog.safeUrl` also redacts `smb` path
  tokens. `Session.shareList` is not available in smbj, so the share name is explicit; SMB1,
  browsing, and share discovery are unsupported. `SmbUriTest` covers parsing/normalization.
- **Update checker (`update/UpdateChecker.kt`):** `UpdateChecker` calls
  `https://api.github.com/repos/Spuds0588/cast-to-all/releases/latest` with OkHttp (12 s
  call timeout) at most once per 12 h, using SharedPreferences `update_check` (`last_check_ms`,
  `dismissed_tag`, `handled_tag`). `UpdateVersion.isNewer` compares dot-separated numeric tags
  (leading `v` optional, suffix after `-`/`+` ignored). `GitHubReleaseParser` picks the first
  `.apk` asset URL (else `html_url`). The start-screen banner (`updateBanner`) shows
  `Version X is available on GitHub.` with **Get update** and **Dismiss**; Dismiss stores
  `dismissed_tag`, Get update stores `handled_tag` and opens the APK URL or release page with
  an ACTION_VIEW intent. Network failure is silent except `Update: release check failed
  status=...`/exception-class warning logs. `UpdateCheckerTest` covers version compare,
  parser, prefs, throttle.
- **Home/footer/network layout (`item_source_card.xml`, `activity_main.xml`, strings):**
  source card icons enlarged 34dp -> 54dp, centered horizontally, card `minHeight 146dp`,
  padding 13dp (labels stay left aligned). `networkActionsCard` moved below
  `networkRescanButton` at the bottom of the network panel. Removed the grey
  `logo_attribution` footer and added a white clickable `githubLinkText` (`Source on GitHub`)
  opening `https://github.com/Spuds0588/cast-to-all`. `camera_share_subtitle` removed; SMB
  location uses `smb_location`.
- **Release/signing (`app/build.gradle.kts`, `.gitignore`, root `keystore.properties`):**
  versionName `1.0.0`, versionCode 1; `buildConfig = true`; release signing reads gitignored
  `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) and falls
  back to debug signing when absent. Local release keystore lives outside the repo
  (`~/.android/cast-to-all-release.keystore`, alias `cast-to-all`); never commit it or the
  properties file.
- **Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug assembleRelease` ->
  BUILD SUCCESSFUL; 108 tests / 0 failures / 0 errors (new `UpdateCheckerTest`, `SmbUriTest`,
  expanded `CameraGeometryTest`); lint 0 errors / 40 warnings; release APK 15 MB, signed with
  APK Signature Scheme v2 cert `CN=Cast to All, OU=Release, O=Cast to All, C=US`.
- **Verified (S7 edge, API 26, debug APK, Session 34; cast only to Basement TV; Guest Room TV
  never selected/cast to/touched):** home screenshot with centered enlarged icons and
  `Source on GitHub` footer; network screenshot showing `networkActionsCard` after
  `Scan again`; live camera preview screenshots for Back/Front and Horizontal/Vertical;
  camera preview log `preview running id=0 facing=back size=...`; cast subtitle
  `Live camera · Back · Vertical`; Vertical cast logs
  `encoder started 720x1280 layout=vertical`, `camera renderer started 720x1280
  layout=vertical`, `camera opened id=0 ...`, Basement TV `PLAYING`; local Impacket SMB2
  share browsed and video `sample.mp4` cast to Basement TV (`Proxy: smb 206 len=1553874
  start=0 end=1553873`, CastV2 `PLAYING`); SMB audio test pasted
  `smb://...@127.0.0.1:1445/media/audio.mp3`, dialog auto-filled, `audio.mp3` cast to
  Basement TV (`Proxy: smb 206 len=1080886`, `PLAYING`).
- **Verified update banner (S7 edge, Session 34, after publishing `v1.0.0`):** installed a
  temporary debug build with `versionName` `0.9.0` (restored to `1.0.0` after the test). On
  launch the banner showed `Version 1.0.0 is available on GitHub.` with **Get update** and
  **Dismiss**, and logged `Update: new release available tag=v1.0.0`. Tapping **Dismiss**
  stored `dismissed_tag=v1.0.0` and logged `banner dismissed tag=v1.0.0`; after forcing the
  12 h check to be due again (`last_check_ms=1`), relaunch fetched again and showed no banner
  with `dismissed_tag` kept. After clearing update prefs, tapping **Get update** stored
  `handled_tag=v1.0.0`, logged `update opened tag=v1.0.0`, opened Chrome with
  `https://github.com/Spuds0588/cast-to-all/releases/download/v1.0.0/cast-to-all-v1.0.0.apk`,
  and the banner stayed hidden after returning to the app. A forced-due relaunch check with
  `handled_tag` hit a temporary phone `UnknownHostException` (phone Wi-Fi lost internet during
  cleanup), so handled-tag hiding after another successful check is covered by `shouldShow`
  code and `UpdateCheckerTest` rather than that relaunch; the failure path logged
  `Update: release check failed: UnknownHostException` and showed no banner. The published
  `cast-to-all-v1.0.0.apk` installed over the removed debug build, showed `versionName=1.0.0`,
  launched to the home screen, and showed no banner (its update check hit the same temporary
  network failure).
- **Release:** pushed `main` commit `dfb7dea`, tag `v1.0.0`, and GitHub release `Cast to All
  v1.0.0` with asset `cast-to-all-v1.0.0.apk` (14,915,425 bytes); latest-release API returns
  tag `v1.0.0` and that asset URL.
- **Not verified:** real NAS/router SMB shares, guest login, SMB3 encryption, SMB on
  AirPlay/DLNA; portrait-sensor camera in Horizontal layout on TV, front-camera mirroring,
  camera casts to several displays; handled-tag hiding after a second successful check on
  device (unit-tested); long-term update check throttle over 12 h (prefs forced due in test).

## 3w. GitHub Pages Home Page (Session 35, verified locally)

- Static site lives in `docs/` and is published by GitHub Pages from `main` `/docs` at
  `https://spuds0588.github.io/cast-to-all/`. No build step, no JavaScript, no external fonts
  or trackers. `docs/.nojekyll` disables Jekyll.
- Files: `index.html` (hero with a CSS phone mock-up of the eight source cards, at-a-glance
  facts, six feature cards, a Check network power-tools section (`#network-tools`), six
  "Who it's for" audiences, three-step HowTo, download CTA, nine visible FAQ items, footer),
  `styles.css` (minimal black/white; breakpoints at 960, 720 and 480 px; `.hero { overflow:
  hidden }` contains the phone glow on narrow screens; `.tools-grid` is two columns on
  desktop and one column at 960 px and below), `404.html` (project-root asset paths),
  `favicon.svg`/`favicon.ico`/`apple-touch-icon.png`/`icon-192.png`/`icon-512.png`/
  `site.webmanifest`, `logo.svg` (white tower), `og-image.png` (1200x630),
  `screenshot-home.png` (real v1.0.0 app home screen, cropped 720x1211), `robots.txt`,
  `sitemap.xml`, `llms.txt`.
- SEO/AEO: canonical, Open Graph and Twitter meta use `https://spuds0588.github.io/cast-to-all/`;
  JSON-LD `@graph` has WebSite, Organization, WebPage, SoftwareApplication, HowTo and FAQPage.
  FAQ JSON-LD text must stay identical to the visible FAQ HTML (checked by script). Update the
  version, APK size/URL, release date and sitemap `lastmod` in hero/facts/JSON-LD/`llms.txt` on
  new releases; regenerate `og-image.png` if the social copy changes.
- Check network section (`#network-tools`, nav link **Network tools**): four cards — **Find and
  map displays** (Wi-Fi name and IPv4, launch check, Scan again, discovery hints); **Test and
  warn across the room** (per-display Test image with the display's own name, Warning naming
  the Wi-Fi network, Test image to all, Warning to all (and bail) / (keep connection), Stop
  broadcast to all displays); **Stop or block one display or all** (per-display Stop cast and
  Block display, Stop all casts, Block all displays with CAST BLOCKED, foreground service
  notification and Turn off, Chromecast and DLNA only, no AirPlay); **Read-only display audit**
  (4 s checks while open in the foreground, live state cards, activity log up to 300 events,
  Pause watching / Watch displays, Copy log, Save log `cast-audit-YYYYMMDD-HHMMSS.txt`, Watch
  stream / Listen preview, read-only CASTV2/AVTransport probes, sanitized URLs with `<token>`).
  Audience 05 is **AV admins and white-hat testers**. The closing note says to use the tools
  only on networks/displays you own or may test and that AirPlay and DLNA image, stop and
  block paths are not yet verified. Keep copy within README and agents 3h–3s claims.
- Tooling: headless Chrome (`google-chrome --headless=new --disable-gpu --no-sandbox
  --hide-scrollbars --force-device-scale-factor=1 --window-size=W,H --screenshot=...`) renders
  icons and `og-image.png`; PIL builds `favicon.ico` and crops screenshots. Local preview:
  `python3 -m http.server 8123 --bind 127.0.0.1` from `docs/`. Device capture: launch the
  installed app, `adb exec-out screencap -p`, crop the status bar; no casts needed.
- Site checks: JSON-LD parses and its FAQ/HowTo text matches visible HTML; all local refs
  return 200; preview at desktop (1440 px) and mobile (390 px) has no horizontal overflow or
  console errors; the missing-page path returns 404.

## 3x. README and User Guide (Session 37)

- `README.md` is the short product page: pitch, why-use bullets, source table, three-step quick
  start, requirements, download links, guide link, short credits/license. Do not add feature
  detail or limitation detail back into it.
- `USER_GUIDE.md` is the full reference manual moved out of the old README: detailed sources,
  casting/playback, Check network reference, usage steps, known limitations, build from source,
  synthetic test pages, roadmap, project layout, third-party components, license.
- Keep both files within the verified claims in 3h–3s and update both when behavior changes.
  `docs/index.html` and `docs/llms.txt` link to `USER_GUIDE.md`.
- `testpages/README.md`, `branding/README.md`, `THIRD_PARTY_NOTICES.md` and the license remain
  unchanged in purpose.

## 3y. PowerPoint Slides, Image Source & Gallery (Session 38, preview verified on phone)

- User request: add Microsoft slides (PowerPoint) support, add images as a source file, and make
  multiple shared images a gallery that can auto-play or be flipped through.
- PowerPoint (built-in, no new dependency): `slides/PptxDeck.kt` parses `.pptx`/`.ppsx`/`.pptm`
  (OOXML ZIP + DOM; `MAX_DECK_BYTES = 96 MB`) into `PptxDeck` with slides, placeholder lookup,
  layout/master text styles, theme colors, fills, pictures, tables, lines and groups. Slide
  order comes from `presentation.xml` and rels; layout/master backgrounds, placeholder geometry
  and `p:lstStyle` text styles are inherited; theme color tint/shade modifiers are applied.
  `slides/PptxRenderer.kt` renders a slide to a bitmap (`render(index, maxDim)`), caches images,
  and uses `TextPaint`/`StaticLayout`; slides draw into the existing `pdfPageView` landscape
  overlay with `SlideSource.PPTX`. Legacy binary `.ppt` is not supported. Animations,
  transitions, charts, SmartArt, embedded media, speaker notes and theme fonts are skipped.
- `PptxParserTest` covers a synthetic 3-slide deck (theme, inheritance, table, picture, group),
  layout placeholder style + tint override, and rejects empty/non-zip/non-pptx files.
- Images/gallery: new **Images** source card (`sourceImagesRow`, `ic_image`,
  `OpenMultipleDocuments("image/*")`). `SlideSource.IMAGES` reuses the `pdfPageView` overlay and
  the existing snapshot/image cast pipeline. Single image = file name title, no auto-play
  control; 2+ images = `Gallery · N images` plus `pageCastAutoButton` ("Auto-play off/on") in
  `pageCastBar`. `GALLERY_AUTO_MS = 5000L`; swipes flip with wrap (`showGalleryImage` modulo) and
  reset the timer; `onPause` stops and `onResume` resumes auto-play; the button hides while
  casting (`updateGalleryControls`); while casting, flips and auto-play send new slide gens.
  Decode downsamples to `GALLERY_MAX_DIM = 1600` on the long side and applies EXIF rotation
  (`applyExifOrientation`); a failed decode skips to the next image.
- Ingress/manifest: PPTX/PPSX/PPTM document MIMEs added to `docPicker` (the PPTM macro MIME
  `application/vnd.ms-powerpoint.presentation.macroEnabled.12` is in code/picker but was removed
  from the manifest intent filters because lint `AppLinkUrlError` rejects the uppercase E in the
  path; PPTX/PPSX are in the manifest filters). Image `SEND`, `SEND_MULTIPLE`, and `VIEW`
  (content/file + `image/*`) filters were added; `handleIntent` handles single-image SEND/VIEW,
  ACTION_SEND_MULTIPLE (all streams -> gallery), and PowerPoint documents. Strings added:
  `source_images_*`, `image_label`, `gallery_title_count`, `gallery_auto_play_off/on`;
  `source_slides_desc`, `status_unsupported_document`, and `status_page_cast_needs_chromecast`
  were updated.
- Verification on S7 edge (release build, same versionName 1.0.0): synthetic 5-slide
  `python-pptx` deck previewed and swiped (subtitle layout style/tint fix included); picker
  filter; single-image VIEW and SEND; 3-image picker gallery; swipe; Auto-play on advance after
  5 s; button label/style; logs. A gallery cast attempt to Basement TV failed with network
  unreachable (`ENETUNREACH` to the receiver), so PowerPoint/gallery casting on a TV and
  ACTION_SEND_MULTIPLE from an external share sheet were not verified. Temporary phone test
  files (`/sdcard/Download/deck.pptx`, `g1..g5`) were removed; the app was force-stopped.
- Docs/site updated: README source table and quick start; USER_GUIDE sources, limitations, usage,
  testing, roadmap, project layout; testpages README PowerPoint and gallery test steps;
  `docs/index.html` meta, JSON-LD, 10 FAQ items (visible == JSON-LD), nine-card phone mock-up,
  feature copy; `docs/llms.txt`; `docs/screenshot-home.png` refreshed; todo.md Phase 25;
  history.md Session 38; this section.

## 3z. Videos Source & Auto-Play Video Gallery (Session 39, cast-failure path verified on phone)

- User request: share or open several videos from the device and share them as an auto-play
  gallery.
- Videos source: new **Videos** card (`sourceVideosRow`, `ic_video`,
  `OpenMultipleDocuments("video/*")`). One picked video goes to the normal local-file cast
  options; two or more go to `CastTarget.VideoGallery` cast options titled
  `Gallery · N videos` with `Auto-play gallery · plays in order · Chromecast only`, no
  proxy/direct/open controls, and inline display selection. Non-Chromecast picks are rejected
  with `status_video_gallery_needs_chromecast` before the cast starts.
- Ingress/manifest: `ACTION_SEND_MULTIPLE` `video/*` filter added. `handleIntent` sends
  `SEND_MULTIPLE` lists to `openVideoSelection(streams, back = null)` when
  `isVideoShareList` (MIME `video/*` or every URI looks like video) and otherwise keeps the
  image gallery path. Single-video SEND/VIEW is unchanged (local-file cast options).
- Gallery cast: `cast/VideoGalleryCastController.kt` (`GalleryVideo`, `VideoGalleryLogic`,
  `VideoGalleryCastController`) is owned by `CastToAllApp.videoGallery` and survives activity
  destroy. `CastV2State` and `ActiveCast` gain `finished` (Chromecast `MEDIA_STATUS`
  `playerState=IDLE` + `idleReason=FINISHED`); `CastV2Pool` resets it on each new load.
  The controller resolves local proxy URLs once, loads the current video with
  `CastManager.castMany`, and waits until every destination reports FINISHED (only after that
  destination reported PLAYING/PAUSED for the current video, so a stale FINISHED during a
  load is ignored). It then loads the next video in order and wraps to the first after the
  last until stopped or replaced. Displays that disappear or show another title beyond the
  8 s transition grace are removed; the gallery ends when none remain. A playback ERROR logs
  and stops the gallery with `status_video_gallery_failed` (pending message handling in
  `MainActivity` replaces the generic cast-stopped text). Logs use tag `VideoGallery` with
  counts, display names, and video titles only (no URIs, tokens, or file paths).
- Tests: `VideoGalleryLogicTest` (4 tests: finish gated on played state, transition
  grace/replaced/gone/error states, destination match/key, played states).
- Phone verification (S7 edge, release build): Videos card; 2-video picker gallery cast
  options; 1-video picker cast options; `SEND_MULTIPLE video/mp4` resolves to
  `MainActivity`; cast attempt to Basement TV failed with `ENETUNREACH` at 192.168.1.3:8009
  and showed `The video gallery stopped because a video could not play.` with logs
  `gallery video failed index=1/2 display=Basement TV` and `gallery stopped (...)`.
- Not verified: TV playback and automatic next-video advance (receiver unreachable from the
  phone, same `ENETUNREACH` as Session 38), multi-display advance, background advance,
  AirPlay/DLNA rejection on a real device, and ACTION_SEND_MULTIPLE from another app's share
  sheet.
- Docs/site: README, USER_GUIDE, testpages README, `docs/index.html` (meta, JSON-LD, 10 FAQ
  items with visible == JSON-LD, ten-card phone mock-up), `docs/llms.txt`,
  `docs/screenshot-home.png` refreshed, todo.md Phase 26, history.md Session 39, this section.

## 3aa. Shared Video Link Resolver — YouTube and Nine More Providers (Session 40, four sites played on Basement TV)

- User request: a shared YouTube link did not cast at all; add parsing for YouTube links and
  the top 10 video providers.
- Root cause: shared page links went to the hidden WebView sniffer. YouTube DASH/SABR streams
  have no media file extension, so `MediaUrlMatcher.detect` found nothing.
- New package `resolver/`:
  - `VideoLinkParser.kt` (pure URL recognition; no network): `VideoSite`, `VideoLink`, and
    `VideoLinkParser.parse`. Sites: YouTube (watch, `youtu.be`, Shorts, `/live/`, embed,
    `youtube-nocookie`), Vimeo (public, player.vimeo.com, unlisted hash), Dailymotion
    (`dailymotion.com/video`, `dai.ly`), Twitch (clips, VOD, live channels; ids prefixed
    `clip:`, `vod:`, `live:`), TikTok (video and short links), Facebook (`watch`, `videos`,
    `reel`, `video.php`, `fb.watch`, `share`), Instagram (`reel`, `reels`, `p`, `tv`, `share`),
    X/Twitter status links plus fxtwitter/vxtwitter/fixupx/fixvx, Reddit comments, `redd.it`
    and `/s/` short links, Streamable (including `/e/` and `/o/`). Short links set
    `shortLink = true` for redirect expansion.
  - `ProviderParsers.kt` (pure JSON/HTML parsers): returns `ResolvedMedia` (`title`, `url`,
    `mime`, `kind`, `headers`, `proxied = true` by default; Dailymotion uses `proxied = false`).
    YouTube player JSON (HLS preferred, else best muxed MP4 up to 1080p), Vimeo config
    (progressive MP4 first, then clear HLS; rejects configs with a non-empty `request.drm` and
    no progressive URL), `parseVimeoPlayerPage` (reads `window.playerConfig = {...}`),
    Dailymotion metadata, Twitch clip/VOD/live, TikTok page, Facebook plugin/page and
    `parseFacebookCanonicalUrl` (canonical link or `og:url` meta on share pages), Instagram
    embed (`contextJSON`, caption, mobile fallback), X syndication/fxtwitter,
    Reddit post JSON/HTML/embed, Streamable API (normalizes `https:https://...` URLs).
    `cleanTitle` decodes common, numeric and double-escaped HTML entities, collapses
    whitespace, and limits titles to 120 chars.
  - `VideoLinkResolver.kt` (OkHttp): expands short links, runs the provider lookup, adds
    provider headers, and returns `ResolveResult.Found` or `ResolveResult.Failed(reason)`.
    Uses a small in-memory cookie jar (`MemoryCookieJar`) for TikTok and a warmed mobile
    Safari session for Instagram; cookies go only to the media host. YouTube uses the client
    chain `IOS_PRODUCER` -> `IOS` -> `VISIONOS` -> `ANDROID_VR`. Vimeo tries
    `/video/<id>/config` (with `?h=` hash when present), reports `drm` for DRM-only configs,
    and falls back to the player page's `playerConfig` when `/config` fails. Dailymotion
    returns HLS with `proxied = false` (CDN returns 403 E005 to OkHttp/curl but Direct plays
    on Chromecast). X falls back to `api.fxtwitter.com`. Streamable resolves its API result.
    Facebook expands `fb.watch` and `/share/` links with the mobile Safari UA, resolves the
    share page's canonical video/reel URL through the plugin path, and lets non-embeddable
    share videos fall back to the sniffer. Reddit uses post JSON/HTML/embed/gateway fallbacks
    and oEmbed title.
- MainActivity wiring: `openUrl` resolves supported links before opening the stream picker
  (`resolveVideoLink`), cancels a pending lookup on a new link/back (`cancelLinkResolve`), and
  marks the candidate `proxied = media.proxied`. `ResolveResult.Found` opens Cast options with
  the resolved title and stream. `ResolveResult.Failed` shows
  `status_link_unavailable` for YouTube, Reddit, and Vimeo `drm`; other supported sites fall
  back to `sniffPage`. Unsupported pages use the sniffer directly. Strings added:
  `status_looking_up_video`, `status_link_unavailable`.
- Proxy: `LocalHttpProxy` keeps Referer/Origin/User-Agent/Cookie from the resolver profile;
  Cookie header is forwarded only to the media host (`cookieHost`); logs cookie length only.
- Logging: tag `Resolver` logs `lookup <Site>`, `<site> client=<...> kind=...`,
  `<site> found <VIDEO|HLS> titleLen=<n>`, `<site> failed (<reason>)`, and `http <code>`.
  Never logs shared link URLs, video ids, or raw stream URLs. `Proxy` logs cookie length only.
- Tests: `VideoLinkParserTest` (10 tests) and `ProviderParsersTest` (18 tests) added;
  `./gradlew testDebugUnitTest lintDebug assembleRelease` passes (143 unit tests total).
  Release APK installed on the S7 edge test phone.
- Verified on phone (S7 edge, release build) and Basement TV:
  - YouTube `dQw4w9WgXcQ`, `M7FIvfx5J10`, and a Shorts link resolved HLS with real titles;
    `dQw4w9WgXcQ` cast via proxy reached PLAYING; invalid id `00000000000` showed
    `status_link_unavailable`.
  - Vimeo DRM-only `76979871` rejected as `vimeo failed (drm)` with
    `status_link_unavailable`; clear `1236621193` resolved HLS (`Ibuka, Justice`) from the
    player page fallback and cast via proxy reached PLAYING.
  - Dailymotion `x84sh87` resolved HLS and played Direct; embed-restricted `x8epsb4` fell
    back to the sniffer and found 3 HLS streams.
  - TikTok `@scout2015/video/6718335390845095173` resolved and cast via proxy reached PLAYING
    with `cookie(len=226)`.
  - Twitch clip `ObliviousObservantDunlinRalpherZ` (title `696969`), Facebook
    `FacebookDevelopers/videos/10152454700553553/`, reel `1056562950559914`, `fb.watch`
    link, and reel share `share/r/1AdJDwQJRD/`, Instagram `reel/DSr5y9pkem4`, X
    `NASA/status/2039473910987534599` (fxtwitter fallback after syndication 403), and
    Streamable `moo` each resolved and cast via proxy reached PLAYING on Basement TV.
  - Facebook share video `share/v/1B8SVLSD63/` (non-embeddable Bob Ross video) fell back to
    the sniffer, found one MP4 stream, and cast via proxy reached PLAYING.
  - Reddit post `r/aww/comments/1lfhblp/...` got HTTP 403 from the test network and showed
    `status_link_unavailable`; live Reddit resolution was not verified.
  - All test casts were stopped (in-app Stop verified with `castv2 stop all (1)`).
- Not verified: Reddit live resolution and playback; Twitch live/VOD playback; Vimeo
  embed-restricted `35572051` (config 403, player page 401); clean resolver output for
  Facebook share videos that need the sniffer fallback; multi-display/AirPlay/DLNA casts of
  resolved links.
- Docs/site: README, USER_GUIDE (resolver section, known limitations, project layout),
  testpages README (shared video links steps), `docs/index.html` (meta, JSON-LD, feature
  copy, 11 FAQ items with visible == JSON-LD, HowTo step 2), `docs/llms.txt`, todo.md
  Phase 27, history.md Sessions 40-41, this section.

## 4. Logging & Diagnostics Rules

- All logs go through `AppLog` (`util/AppLog.kt`): Logcat + 500-line in-memory ring buffer,
  shown in the in-app Logs dialog with Copy / Clear.
- Module tags:   `Ingress`, `Sniffer`, `Proxy`, `Cast`, `CastV2`, `AirPlay`, `DLNA`, `PageCast`,
  `ScreenShare`, `Audit`, `CameraShare`, `CameraPreview`, `Update`, `VideoGallery`, `Resolver`. Format:
  `CastToAll:<Module>`.
  SMB browsing and proxy reads log under `Proxy` (`Proxy: smb 206 len=...`); credentials,
  server paths, and share URLs are never logged.
- `AppLog.safeUrl` and `AuditFormat.safeUrl` remove query strings and fragments and replace
  local proxy token path segments (including `/smb/`) with `<token>`; display audit logs/saved reports never
  include raw proxy tokens, cookies, PINs, or media data. Source artwork logs host names, dimensions, ids
  and byte counts only (never page/icon query strings or tokens). Network check uses existing modules (`Cast` for
  rescan/status, `Ingress` for `wizard step=network`, `PageCast` for test/warning image logs);
  test/warning image logs include byte counts only, never image data or proxy tokens.
- Display audit preview `playableUrl` stays in memory only; it is never logged, added to
  `signature()`, copied, or saved. The stream player logs device name, MIME type, and the
  numeric ExoPlayer error code only, never the stream URL.
- NEVER log raw cookies, `Authorization` headers, or PINs/passwords. Use
  `AppLog.headerSummary(headers)` and `AppLog.safeUrl(url)`.
- Include actionable context: HTTP status, target protocol, MIME type, proxied vs direct,
  receiver id/name, error class/message.

## 5. Build, Test & Verification Commands

Run from the project root with the machine toolchain:

```bash
export JAVA_HOME="$HOME/android-dev/jdk-17"
export ANDROID_HOME="$HOME/android-dev/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"

./gradlew testDebugUnitTest assembleDebug lintDebug assembleRelease
```

- Release builds use the gitignored root `keystore.properties` when present (`storeFile`,
  `storePassword`, `keyAlias`, `keyPassword`); otherwise they fall back to debug signing.
  Keep keystores, passwords, and `keystore.properties` out of git and chat. Release output:
  `app/build/outputs/apk/release/app-release.apk`.

- Do not claim a code change is complete before the relevant Gradle tasks pass.
- Real-hardware verification is done over ADB with the user's older Android phone. Ask the user
  to connect it when the build, tests, and lint pass and on-device validation is next.
- **Emulator smoke testing (optional, before hardware):**
  - AVD `handheld-phone` exists (Android 16 / API 36, `google_apis`, x86_64). KVM works despite
    no `kvm` group membership (ACL). Headless command:
    `emulator -avd handheld-phone -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot-save`.
  - The emulator could not reach the host via `10.0.2.2`; use `adb reverse tcp:<port> tcp:<port>`
    and `http://127.0.0.1:<port>/` on the device instead.
  - `adb shell su 0 …` works on this `google_apis` image. `toybox nc` is available for raw HTTP
    checks against the on-device proxy. The proxy binds to the Wi-Fi IP (e.g. `10.0.2.15`) on a
    random port; the session token is never logged (read it from the URL bar if a test needs it).
  - `MainActivity.openExternal` excludes our own component from the chooser
    (`Intent.EXTRA_EXCLUDE_COMPONENTS`); keep that or the chooser will offer Cast to All itself.
  - After testing, kill the emulator and host test servers; keep temp files in `/tmp`.
- **Test phone (real hardware):** Samsung Galaxy S7 edge `SM-G935T` (Android 8.0 / API 26,
  arm64), screen override 720x1280 @ 320 dpi. **It also runs other personal services — do not change phone settings, data, or other apps, and do not reboot it.** Only install the
  debug APK; tell the user about anything else you change. If you temporarily change a setting
  (e.g. `stay_on_while_plugged_in`) or push a test file, record the original value and restore/
  delete it when done. Do not cast the user's personal media; use a public test stream or a
  temporary generated test clip. The phone's screen lock is swipe-only and times out quickly;
  wake with `input keyevent 224` + swipe up when needed.
  - **CAST TARGET RULE: use only "Basement TV" (the primary test Chromecast) for all
    casting tests. Never cast to any other receiver (including other Chromecasts on the LAN)
    without asking the user first.** The network check list also shows other LAN displays
    (e.g. Guest Room TV): never tap those rows; tap only Basement TV. Exceptions on record:
    Session 21 (test image, test video, test audio) and Session 24 (kill-switch checks) each
    had one-time user permission to include Guest Room TV for that single test round; after
    each round the rule returns to Basement TV only unless the user allows it again. Session
    26 had no such permission, so warning-to-all buttons were not sent. Session 29 had no
    Guest Room TV cast permission; it selected Guest Room TV only to check the camera
    multi-select button text, then deselected it before casting.
- **GitHub:** repo `Spuds0588/cast-to-all` (public, MIT), `gh` CLI is logged in as `Spuds0588`
  (HTTPS). Git identity: Corey Burns <corey.t.burns@gmail.com>. Releases use tags like
  `v1.1.0` with an APK asset (`cast-to-all-v1.1.0.apk`); the in-app update checker reads
  `/releases/latest`. Latest release: `v1.1.0` (`versionName` 1.1.0, `versionCode` 2,
  14,992,973 bytes, published 2027-01-02); previous: `v1.0.0` (`cast-to-all-v1.0.0.apk`).
  GitHub Pages serves `docs/` on `main` at
  `https://spuds0588.github.io/cast-to-all/`; the repo homepage points there. Do not push, force-push, or rewrite history without the user's request;
  never commit `local.properties`, `keystore.properties`, keystores, build output,
  `testpages/media/`, or the local planning notes file
  (`chat-exploring-open-source-quickcas-*.md`, gitignored). Sanitize docs before pushing:
  no device serial numbers, LAN IPs, or other personal details.

## 6. Repo Etiquette

- Never silently drop a feature or stub protocol logic with `TODO` without telling the user.
- If a change adds a permission or ProGuard rule, update `AndroidManifest.xml` /
  `proguard-rules.pro` in the same turn.
- Push back on scope creep that violates YAGNI; propose the simpler alternative first.
- Never log or commit secrets. Do not push, deploy, or create remote repos without the user's
  explicit request.
- Keep `todo.md` and `history.md` current: tick tasks, record findings, note unverified items.
