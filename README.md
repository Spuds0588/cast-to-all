# Cast to All

Share a video from any browser, paste a stream link, or pick a file on your phone — and cast it
to **Chromecast**, **AirPlay 2**, or **DLNA/UPnP** displays with no app on the TV.

Cast to All is a lean, ad-free Android utility for dark-theme power users. It does one job:
**Ingress → Sniff/Proxy → Cast**.

## What it does

- **Share sheet ingress** — Share a page link from Chrome, Firefox, Brave, or any app with a
  browser; Cast to All sniffs the page for streams. Share a local video or audio file directly.
- **URL bar and file picker** — Paste a video page or stream URL, or pick a local file.
- **Stream sniffer** — A hidden WebView loads the page, watches network requests, and lists
  detected streams (`.m3u8`, `.mp4`, `.webm`, `.mkv`, `.mpd`, audio formats) without duplicates.
  Switch between Mobile and Desktop user agent per page.
- **Local proxy** — Optionally routes each stream through an on-device HTTP proxy that injects
  the captured `Referer`, `Origin`, `User-Agent`, and `Cookie` headers, adds CORS headers, and
  rewrites HLS playlists so variants, keys, and segments keep working. Each stream has a
  **Proxy / Direct** toggle.
- **Local file casting** — Serves local files over Wi-Fi with HTTP Range support.
- **Three cast protocols**
  - **Google Cast** — Chromecast and Google TV via the Cast SDK Default Media Receiver.
  - **AirPlay 2** — Apple TV, LG/Samsung/Sony TVs, Macs via [airkast](https://github.com/aivanyuk/airkast),
    including PIN/password pairing prompts.
  - **DLNA/UPnP** — Universal fallback for older TVs, receivers, and projectors.
- **Open in another app** — One-tap handoff to VLC, MX Player, or any installed player.
- **Background casting** — Casts keep running with a notification and Stop control while the app
  is in the background or the phone is locked.
- **Diagnostics** — Structured logs with an in-app viewer and Copy button (cookies and secrets
  are never logged).

## Requirements

- Android 7.0 (API 24) or newer.
- Phone and receiver on the same Wi-Fi / LAN.
- Google Play Services on the phone for Chromecast discovery.

## Usage

1. Open a video page in your browser and tap **Share → Cast to All** (or paste a link / pick a
   file in the app).
2. Wait for the stream list to fill. Tap **Cast** on the stream you want.
3. Pick a device from the sheet (Chromecast, AirPlay, or DLNA).
4. Control playback from the panel at the bottom. For AirPlay receivers that ask for a code,
   enter the PIN or password shown on the TV.

If a stream fails when proxied, try switching it to **Direct** (or the reverse).

## Known limitations

- **DRM** protected streams (Widevine, FairPlay, PlayReady) cannot be cast.
- **AirPlay (airkast 0.6.0):** no MPEG-DASH (`.mpd`), no AirPlay 1-only receivers, no receivers
  set to "Current User only", Apple TV is untested by upstream, and the TV's volume cannot be set
  from the app.
- **Chromecast** requires Google Play Services on the phone.
- Guest, hotel, and conference Wi-Fi often isolate clients (mDNS/SSDP blocked), and VPNs can block
  local discovery. The device picker shows a hint when nothing is found.
- HLS/DASH segments (`.ts`, `.m4s`) are not listed as streams; the playlist manifests are.

## Build from source

Requirements: JDK 17 and Android SDK with platform 37 (`compileSdk = 37`), build-tools, and
Gradle via the included wrapper.

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk

./gradlew testDebugUnitTest assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

The app uses AGP 9.3.1 with Kotlin 2.4.21 (see `agents.md` for why the Kotlin plugin is applied
instead of AGP's built-in Kotlin).

## Project layout

```
app/src/main/java/dev/casttoall/app/
  CastToAllApp.kt        Process-wide airkast client/player, proxy, cast manager
  MainActivity.kt        Ingress, sniffer UI, candidate list, now-playing panel, logs
  sniffer/               Hidden WebView sniffer + MediaCandidate
  proxy/                 LocalHttpProxy, HlsPlaylistRewriter, HttpRange
  cast/                  CastManager, GoogleCastBackend, AirPlayBackend, DlnaBackend, services
  ui/                    DevicePickerSheet
  util/                  AppLog, NetworkUtils, MediaTypes (matcher/MIME helpers)
```

## Third-party components

- [airkast](https://github.com/aivanyuk/airkast) (Apache-2.0) — AirPlay 2 sender
- Google Cast SDK, AndroidX / Material Components, OkHttp, Kotlin Coroutines

AirPlay is a trademark of Apple Inc. Cast to All is not affiliated with, endorsed by, or
sponsored by Apple, Google, or the DLNA organization.

## License

MIT — see [LICENSE](LICENSE).
