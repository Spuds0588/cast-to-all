# Cast to All — user guide and reference manual

This is the full reference for Cast to All v1.1.0. For the short product overview, see
[README.md](README.md).

**Home page:** <https://spuds0588.github.io/cast-to-all/> (source in [`docs/`](docs/)).

## Contents

- [Requirements](#requirements)
- [Sources](#sources)
- [Casting and playback](#casting-and-playback)
- [Check network reference](#check-network-reference)
- [Known limitations](#known-limitations)
- [Build from source](#build-from-source)
- [Testing with synthetic test pages](#testing-with-synthetic-test-pages)
- [Roadmap](#roadmap)
- [Project layout](#project-layout)
- [Third-party components](#third-party-components)
- [License](#license)

## Requirements

- Android 7.0 (API 24) or newer.
- Phone and receiver on the same Wi-Fi / LAN.
- Google Play Services on the phone for Chromecast discovery.

## Sources

### Start screen and share sheet

- **Three-step wizard** — Normal launch starts with a two-column grid of source cards, each
  with an icon, a short title, and one line of description: **Video** (find video on a page or
  link), **Audio** (find audio on a page or link), **Web page** (web page as slides,
  Chromecast only), **Slides / PDF** (show a PDF, PowerPoint, or slides file), **Images**
  (show photos as a gallery), **Videos** (play videos as a gallery), **Local file** (play a
  file from this phone), **Share screen** (mirror the screen to a TV), **Camera** (stream
  camera and microphone live), and **Check network** (find displays and send a test image). The top bar
  shows the broadcast-tower logo. After you choose a source
  and what to cast, the app moves on to cast options and the list of cast locations. When you
  share a link or file to the app, the source step is skipped: a page link opens the stream
  picker (`Choose video or audio`, or narrower when the share names video or audio), and a
  direct media link or shared file goes straight to cast options and locations.
- **Share sheet ingress** — Share a page link from Chrome, Firefox, Brave, or any app with a
  browser; Cast to All sniffs the page for streams. Share a local video or audio file directly.
  Share or open a PDF, OpenDocument Impress (`.odp`), or PowerPoint (`.pptx`, `.ppsx`, `.pptm`)
  file to open the slides preview directly. Share or open an image to open the image preview;
  share several images at once to open the gallery directly. Share several videos at once to
  open cast options for a video gallery; a single shared video opens its cast options. A
  shared link from a supported video site (YouTube, Vimeo, Dailymotion, Twitch, TikTok,
  Facebook, Instagram, X, Reddit, or Streamable) is looked up directly first; see **Video
  link resolver** below.
- **URL bar and file picker** — Paste a video page or stream URL in **Video**, an audio page or
  stream URL in **Audio**, a page link in **Web page**, pick a PDF, PowerPoint, or `.odp` file
  in **Slides / PDF**, pick one or more photos in **Images**, pick one or more videos in
  **Videos**, or pick a local video/audio file in **Local file**.

### Video and audio streams

- **Stream sniffer with Video/Audio intent** — A hidden WebView loads the page, watches network
  requests, and lists detected streams without duplicates. **Video** lists video files and
  HLS/DASH manifests (`.mp4`, `.webm`, `.mkv`, `.mov`, `.m3u8`, `.mpd`) and skips audio files;
  **Audio** lists audio files only (`.mp3`, `.m4a`, `.aac`, `.ogg`, `.oga`, `.flac`, `.wav`) and
  skips video streams. Auto-play targets `<video>` elements in Video, `<audio>` elements in
  Audio, and both for shared links. A direct link of the other kind is rejected with a hint
  to go back and pick the right source. Switch between Mobile and Desktop user agent per page.
- **Video link resolver (10 sites)** — When you paste or share a public video page link from
  YouTube, Vimeo, Dailymotion, Twitch, TikTok, Facebook, Instagram, X, Reddit, or Streamable,
  the app asks the provider for a playable stream before it loads the hidden WebView. It picks
  an HLS or muxed MP4 stream, uses the provider's page headers, and shows the real video title
  when available. YouTube links (watch, `youtu.be`, Shorts, `/live/`, embed), Vimeo, and Reddit
  do not fall back to the stream list when lookup fails; they show `This link did not give a
  playable video. It may be private, age-restricted, or need a sign-in.` Vimeo DRM-only videos
  show the same message. Other supported sites fall back to the stream sniffer if lookup fails.
  Dailymotion links use **Direct** by default (its CDN rejects the phone proxy); TikTok uses
  proxy headers and cookies from its page; some Vimeo videos fall back to the player page
  config when the config endpoint refuses the request. Facebook `fb.watch` and `/share/` links
  are expanded, and share pages report the canonical video or reel page; a share video that
  Facebook does not embed falls back to the stream sniffer. Only public, non-DRM videos work.
- **Local proxy** — Optionally routes each stream through an on-device HTTP proxy that injects
  the captured `Referer`, `Origin`, `User-Agent`, and `Cookie` headers, adds CORS headers, and
  rewrites HLS playlists so variants, keys, and segments keep working. Each stream has a
  **Proxy / Direct** toggle.
- **Sign-in / session carryover** — For streams behind a login, tap **Sign in to page** in the
  **Video** or **Audio** step (or in **Web page** / shared-page view) to open the page in
  a sign-in overlay, log in there, then tap Done. The page reloads with
  the WebView's session cookies, and the proxy sends them to the stream's host (never to other
  hosts such as CDNs).
- **Audio casting** — Stream or local audio (MP3, M4A/AAC, OGG, FLAC, WAV, audio-only HLS).
  Audio streams show a white headphones icon on a black square in the stream list. On the TV,
  Cast, AirPlay, and DLNA receivers get artwork generated on the phone. For web audio, the app
  looks up the source page's favicon or social logo (`apple-touch-icon`/`icon` links, then
  `og:image`/`twitter:image`, then `/favicon.ico`; SVG icons skipped) and renders it on a
  black 640x640 square with a white tile behind dark/transparent logos. It is served by the
  local proxy at `/<token>/art/<id>`. If no usable icon is found, or for local files, artwork
  falls back to the same black square with the white headphones icon at `/<token>/art`.
  For **audio-only HLS** (which Chromecast would show as a black screen), the proxy wraps each
  segment in a video track with the source logo (or the headphones fallback), so the TV shows
  it while the audio plays. Audio-only Google Cast speakers use the same Default Media
  Receiver (`CC1AD845`) path as Chromecast. Sonos speakers are discovered through UPnP
  (SSDP `ZonePlayer` search plus the embedded MediaRenderer AVTransport service) and appear
  in the DLNA list as `Sonos · <model>`; casting, playback control, and the stop/block guard
  reuse the DLNA backend, with no Sonos account, cloud API, or extra library.

### Local files and network shares

- **Local file casting** — Serves local video or audio files over Wi-Fi with HTTP Range support.
- **Network shares (SMB)** — In **Video** or **Audio**, tap **Network share** to open a share on a
  computer, NAS, or router drive. Enter the server (host or host:port), share and folder path,
  and optional user and password; browse folders and tap a video or audio file. The share can
  use SMB2 or SMB3 (SMB1 is not supported), the app connects for each operation and does not
  store credentials, and the stream is served to the TV through the local proxy with HTTP
  Range support. You can also paste a link like `smb://user:pass@host/share/file.mp4` into the
  Video/Audio URL bar: the app fills the share dialog and connects. Credentials stay out of
  logs and URLs.

### Web pages, slides, images and videos

- **Cast a web page to the TV** — Choose **Web page**, paste the page link and tap the
  go arrow to open a landscape preview
  of the current page, then **Cast** and pick one or more Chromecasts. The app sends a PNG image of the
  page to the TV and sends a new image whenever the page changes. No screen-capture prompt;
  good for slide decks and web pages shown as slides. Change slides on
  the phone and the TV follows. While casting, the preview bar and phone status bar are hidden
  so only the page is on screen; press Back or use **Stop** in the Cast notification to end the
  cast and return to the portrait main screen. Real web pages work: the preview loads the page
  in the app's WebView, casts it as a 1280x720 image, and sends a new image when you scroll or
  change slides. Page cast is Chromecast-only; for AirPlay or DLNA use Share screen.
- **PDF, PowerPoint and OpenOffice Impress slides** — Choose **Slides / PDF** and pick a
  `.pdf`, `.pptx`, `.ppsx`, `.pptm`, or `.odp` file (or share/open one). It opens in the same
  landscape preview overlay, with **no Previous/Next buttons**: swipe left for the next slide
  and right for the previous one (it wraps around). PDFs are rendered on the phone with Android
  `PdfRenderer`; OpenOffice Impress decks are rendered with the bundled
  [OpenDocument-Engine-Suite](https://github.com/Spuds0588/OpenDocument-Engine-Suite)
  `odp-engine` (MIT). PowerPoint decks are read and drawn on the phone by a built-in renderer
  (no extra library) and support text, bullets, placeholders from the slide layout and master,
  solid and gradient fills, theme colors and tints, pictures with common crops, tables, lines,
  simple shapes and groups. Tap **Cast** and pick one or more Chromecasts; each swipe sends a
  new slide image. Chromecast only. Legacy `.ppt` files are not supported.
- **Images and gallery** — Choose **Images** and pick one or more photos (or share/open an
  image, or share several images at once). The image opens in the same landscape preview
  overlay, with **no Previous/Next buttons**: swipe left or right to flip through the list
  (it wraps around). One image uses its file name as the title and has no auto-play control.
  Several images show the title `Gallery · N images` and an **Auto-play off / Auto-play on**
  button in the preview bar. Auto-play advances to the next image every 5 seconds, wraps
  around, resets its timer on a manual swipe, pauses while the app is in the background and
  resumes when you return; the button hides while casting, and auto-play keeps sending new
  images. Images are decoded on the phone at up to 1600 px on the long side and rotated to
  match EXIF orientation; an image that cannot be decoded is skipped. Tap **Cast** and pick
  one or more Chromecasts; each flip sends a new image. Chromecast only.
- **Videos and video gallery** — Choose **Videos** and pick one or more videos from the phone
  (or share several videos at once from another app). One video opens **Cast options** as a
  normal local video. Two or more videos show the title `Gallery · N videos` and the subtitle
  `Auto-play gallery · plays in order · Chromecast only`. Select one or more Chromecast
  displays and tap **Cast**: the first video plays on the TV, and when every selected display
  reports that it finished, the next video loads on the same displays. After the last video
  the gallery starts again from the first video. The now-playing panel shows the title of the
  video that is playing. The gallery keeps playing while the app is in the background. Stop
  it from the notification, the now-playing Stop button, or by casting something else. If a
  selected display stops casting or the connection closes, that display is removed from the
  gallery; the gallery ends when no displays remain. A video that cannot play stops the
  gallery and shows a message. Video galleries cast to Chromecast only; for AirPlay or DLNA,
  cast one video at a time.

### Live sources

- **Share screen (live)** — The catch-all cast when no stream or page cast works. Choose
  **Share screen** on the start screen, pick a device from the Cast to list, allow audio access,
  and accept the screen-capture prompt.
  The app mirrors the whole screen with `MediaProjection` and streams video + audio as live HLS
  through the local proxy at a steady rate (30 fps target, never under 27 fps; an on-device EGL
  renderer keeps frames flowing even when the screen is static). Android 10+ captures the
  phone's own sound with `AudioPlaybackCapture`; Android 8–9 records the microphone instead
  (there is no playback-capture API there). Sharing keeps running while you use other apps;
  stop it from the "Sharing screen" notification, the Cast notification, or **Stop casting** in
  the app.
- **Camera preview and layout** — Choose **Camera** to open a live preview step before
  casting. Pick a camera (**Back**, **Front**, or **Camera N**) and a layout (**Horizontal**
  1280x720 or **Vertical** 720x1280), then tap **Choose displays**. The preview keeps the
  camera image at its true aspect ratio (centered with black bars when needed, never
  stretched). The cast uses the chosen camera and layout; the default is the back camera,
  Horizontal.

### Network

- **Check network** — Before you present, choose **Check network** to see the phone's
  Wi-Fi name and IPv4 address and the castable displays found on the current network across
  Chromecast, AirPlay, and DLNA. On a normal app launch, a quick four-second check on the start
  screen shows "No castable displays found on this network." when nothing is found. When
  displays are found, an **All displays** card sits at the bottom of the panel, after **Scan
  again**, with icon buttons:
  **Test image to all** sends a test image with its own display name to every display currently
  listed. Two warning
  buttons send the warning image to every listed display: **Warning to all (and bail)** sends
  the warning and then closes the app's Chromecast/DLNA connections once every target has
  loaded or failed, without sending Stop, so the image stays up while the phone leaves the
  network; **Warning to all (keep connection)** keeps the connections open and shows **Stop
  broadcast to all displays** in the card while the kept broadcast is active. **Stop broadcast
  to all displays** stops the image cast on every display and closes the connections. Single-
  display Test image/Warning sends and **Test image to all** keep their connections open, so
  **Stop casting** or a row's **Stop cast** can end them. **Stop all casts** starts a stop
  service for every listed display: it stops running casts and keeps blocking new casts
  (Chromecast receiver apps and DLNA renderers; AirPlay is not supported); **Block all
  displays** starts a block service that does the same and shows a 1280x720 **CAST BLOCKED**
  message saying the previous content is blocked while the administrator regains control,
  with advice to turn off or unplug the display until it can be secured, replacing any new
  cast attempt until turned off. The test image is a 1280x720 black image with the white
  broadcast-tower logo, a **Display** label
  and the target display's name, "Cast to All", "Test image", and "If you can see this,
  casting works." A single-display send shows that display's name; **Test image to all** makes
  a separate image for each display with that display's own name, so you can find a display in
  the room and cast to it. The warning image is a 1280x720 black image with an
  outlined box, exclamation icon, **WARNING**, and the warning text naming the Wi-Fi network.
  **Audit displays** in the card opens the read-only display audit dialog (see **Display
  audit**). Above the card are the scan status, the display rows, and **Scan again**. Each
  display row has icon **Test image**, **Warning**, and **Block display** buttons, plus
  **Stop cast** only while a cast is active on that display. **Block display** asks for
  confirmation and starts a block service for that display only. **Stop cast** stops that
  display only: casts from this app close their session, and casts from other senders get
  one-shot stop commands; other displays keep casting. Chromecast paths are verified; the
  same image path is attempted for AirPlay and DLNA (untested).

## Casting and playback

### Cast to several displays

On **Cast options**, tap any number of Chromecast and DLNA displays (the list shows check marks
and a **Cast to N displays** button), then cast one stream to all of them. **Web page**,
**Slides / PDF**, and **Images** pickers also accept several Chromecasts, and **Camera** also
accepts several displays. Displays are not kept in sync. **Share screen** and AirPlay stay single-display (tap
one AirPlay receiver at a time). Chromecast casting connects directly to each display over
CASTV2 (the Cast SDK is used only to discover routes), so several sessions can run at once.

### Cast options

- **Open in another app** — One-tap handoff from the Cast options step to VLC, MX Player, or
  any installed player.
- **Background casting** — Casts keep running with a notification and Stop control while the app
  is in the background or the phone is locked.
- **Diagnostics** — Structured logs with an in-app viewer and Copy button (cookies and secrets
  are never logged).

### Three cast protocols

- **Google Cast** — Chromecast and Google TV via a direct CASTV2 connection to the Default
  Media Receiver (the Cast SDK MediaRouter is used only to discover routes).
- **AirPlay 2** — Apple TV, LG/Samsung/Sony TVs, Macs via [airkast](https://github.com/aivanyuk/airkast),
  including PIN/password pairing prompts.
- **DLNA/UPnP** — Universal fallback for older TVs, receivers, and projectors.

### Update banner

On launch the app asks the public GitHub releases feed for the latest release at most once
every 12 hours. If a newer version exists, a banner appears at the top of the start screen:
"Version X is available on GitHub." with **Get update** and **Dismiss**. **Get update** opens
the release APK download link (or the release page when no APK asset exists). **Dismiss** hides
the banner, and the app remembers that choice for that release tag. **Get update** also hides
the banner for that tag. A later release shows a new banner. The check needs no account and
sends no app or personal data; it fails silently when offline or rate-limited.

### Logo and credit

The broadcast-tower-with-waves logo is Denali Design's `broadcast-tower-solid` from SVG Repo
(MIT, Copyright 2020, Verizon Media), used for the app icon, top bar, and test image. The
bottom of the main screen shows a white **Source on GitHub** link
(`https://github.com/Spuds0588/cast-to-all`) in place of the old grey credit text; full
attribution is in [branding/README.md](branding/README.md) and
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Check network reference

### Display audit (read-only)

On **Check network**, tap **Audit displays** to open a dialog that checks every listed display
now and every 4 seconds while the dialog is open and the app is in the foreground. Each display
has its own card with its name, protocol detail, a state pill (Idle, Playing, Paused, Loading,
Buffering, App running, Error, or Unavailable), title, receiver app, MIME type, URL without
query string or fragment, and notes. Below the cards is a text-only selectable **ACTIVITY LOG**
with a timestamped line for the first check and each change (up to 300 events). Chromecast uses
a short CASTV2 read-only status probe (never STOP, LAUNCH, or LOAD); DLNA and Sonos use
AVTransport `GetTransportInfo` and `GetMediaInfo`; AirPlay shows status as unavailable unless
this app is casting to it. **Pause watching** / **Watch displays** stops or resumes checks,
**Copy log** copies the current report to the clipboard for pasting into a message, and
**Save log** writes a `cast-audit-YYYYMMDD-HHMMSS.txt` report through the system document
picker. When an active card has a known HTTP(S) video or audio stream (Chromecast Default
Media Receiver, or DLNA/Sonos with a reported media URL), the card shows **Watch stream** or
**Listen**. That opens an in-app stream preview with play/pause/seek controls so you can see
or hear what the display is playing. Image streams, web page casts, DRM streams, and custom
receiver apps (such as YouTube or Netflix) have no preview button. The raw stream URL stays in
memory for the preview only and is never logged, copied, or saved. Polling stops when the app
goes to the background and resumes on return. The network panel also runs this read-only check
every 4 seconds while it is open to decide when to show **Stop cast** on a display row. Logs
and reports omit query strings, fragments, cookies, PINs, and media data; local proxy path
tokens are shown only as `<token>`.

## Using the app

1. Open the app normally and pick a source card: **Video**, **Audio**, **Web page**, **Slides
   / PDF**, **Images**, **Videos**, **Local file**, **Share screen**, **Camera**, or **Check
   network**. (Or share a video page, local media file, PDF, `.odp`, or PowerPoint file to Cast
   to All from another app: sharing a page link skips straight to **Choose video or audio**, a
   direct media link or media file goes straight to **Cast options**, a PDF, `.odp`, or
   PowerPoint file opens the slides preview, a single image opens the image preview, several
   shared images open the image gallery, and several shared videos open cast options for a
   video gallery.)
2. For **Video** or **Audio**, paste the page or stream link and tap the load button, then wait
   for the stream list to fill and tap the stream card you want. **Video** lists video files
   and HLS/DASH streams; **Audio** lists audio files only. For **Web page**, paste the
   page link and tap the go arrow; the page opens in a landscape preview. For **Slides /
   PDF**, pick a `.pdf`, `.pptx`, `.ppsx`, `.pptm`, or `.odp` file; the slides open in the
   landscape preview and you swipe left or right to flip them. For **Images**, pick one or more
   photos; swipe to flip through them, and use **Auto-play off / Auto-play on** for a
   multi-image gallery. For **Videos**, pick one or more videos: one opens **Cast options** as
   a local video, and two or more open **Cast options** as a `Gallery · N videos` auto-play
   gallery. For **Local file**, pick the file in the file picker. For a
   network share, tap **Network share** under the Video/Audio URL bar, enter the server,
   share, and login, browse to the file, and tap it. For **Camera**, pick a camera and
   Horizontal or Vertical in the live preview, then tap **Choose displays**.
3. On **Cast options** (or **Cast** in the page preview), check the selected item, switch
   **Proxy** / **Direct** if needed (or **Open in another app**), then tap one or more locations
   from **Cast to** (Chromecast, AirPlay, or DLNA) and tap **Cast to N displays** (AirPlay
   uses one display at a time; **Camera** supports several displays). For **Share screen**, just
   pick a device from **Cast to**.
4. Control playback from the panel at the bottom. For AirPlay receivers that ask for a code,
   enter the PIN or password shown on the TV.
5. If the page needs a login: tap **Sign in to page** in the **Video**, **Audio**, or **Web
   page** step (or in the shared-page view), log in on the page, and tap **Done**. The page
   reloads with your session and lists the protected streams.

If a stream fails when proxied, go back to the stream and select it again to switch it to
**Direct** (or the reverse).

For audio on the web, choose **Audio** on the start screen and paste the page link; for a local
file, choose **Local file** (or share an audio file to the app) to cast a local MP3, M4A, or
other supported audio file.

### Check network steps

To check whether a room supports casting, choose **Check network** on the start screen.
The panel lists the scan status, the display rows, and **Scan again**; the **All displays**
card is at the bottom, after **Scan again**. Tap **Test image to all**, or tap **Warning to
all (and bail)** to send the warning and disconnect automatically, or **Warning to all (keep
connection)** to keep the connections open. With keep connection, **Stop broadcast to all
displays** appears in the card; tap it when done to stop the broadcast on every display and
close the connections. Single-display sends and **Test image to all** keep their connections
open; use **Stop casting** or a row's **Stop cast** to end them. In the display rows above
the card, tap **Test image** or **Warning** on one display. Each display row also has
**Block display** (confirm to start a block service for that display only) and **Stop cast**
(shown only while something is casting to that display; it stops that display only and
leaves other casts running). Tap **Scan again** to look for displays again, and **Stop
casting** in the bottom panel when done.
If a stop or block service is on, the card shows **Turn off stop service** or **Turn off block
service** and the row and network buttons are disabled until you turn it off.

For an emergency on the network, the **All displays** card also has **Stop all casts** and
**Block all displays**. Both ask for confirmation first and start a foreground service for the
displays listed at that moment. **Stop all casts** starts a **stop service**: it clears running
casts and keeps stopping any app that appears on those displays. **Block all displays** starts a
**block service**: it clears running casts, shows the 1280x720 **CAST BLOCKED** message, and
replaces any new app or media another sender starts until the service is turned off or fails.
While the service is on, a white **Turn off stop service** / **Turn off block service** button
appears in the card and the other network controls are disabled. A low-priority notification
shows the service status and has a **Turn off** action. If every display fails, the service
stops and posts a **Cast service failed** notification. Turning the service off tries to clear
the displays once with stop commands and shows any displays it could not clear. AirPlay
displays are not supported by these actions and are reported as failed. The service guards only
the displays captured at start; displays that appear later are not added.

To stop or block one display from its row, use **Stop cast** or **Block display**. **Block
display** asks for confirmation first and starts the block service for that one display, so
other displays are not affected. **Stop cast** appears only while that display has an active
cast; it stops only that display and leaves other displays casting. A display counts as
casting when this app has an active session there or the read-only check sees a receiver app
or media on it.

To audit what is on each display, tap **Audit displays** in the **All displays** card. The
**Display audit** dialog checks every listed display once now and then every 4 seconds while
it is open in the foreground. It shows **CURRENT STATES** as one card per display with its
state pill, title, receiver app, MIME type, URL (without query or fragment), and notes, plus
a text-only **ACTIVITY LOG** with a timestamped line for the first check and each change (for
example a display starting or stopping playback). Tap **Pause watching** to stop checks and
**Watch displays** to resume. Tap **Copy log** to copy the current report to the clipboard,
or **Save log** to save `cast-audit-YYYYMMDD-HHMMSS.txt` through the Android document picker.
If a display card is playing or paused on a known video or audio stream, tap **Watch stream**
or **Listen** to open it in the in-app player; close the player to return to the audit. The
audit never sends stop, launch, load, or other change commands. Leave the dialog with
**Close**; polling also pauses while the app is in the background and resumes when you
return.

Use these tools only on networks and displays that you own or have permission to test.

## Known limitations

- **DRM** protected streams (Widevine, FairPlay, PlayReady) cannot be cast.
- **Video link resolver:** supports public video links from YouTube, Vimeo, Dailymotion,
  Twitch, TikTok, Facebook, Instagram, X, Reddit, and Streamable. Private, paid,
  age-restricted, sign-in-only,   and DRM-protected videos are not supported, and provider
  pages or APIs can change without notice. Verified playing on Basement TV (Chromecast):
  YouTube HLS through the proxy, clear Vimeo HLS through the proxy, Dailymotion HLS with Direct,
  TikTok through the proxy with cookies, Twitch clips, Facebook videos, reels and share links,
  Instagram reels, X posts, and Streamable through the proxy. Live Twitch and VOD playback were
  not verified. Reddit returned HTTP 403 from the test network, so live Reddit resolution was
  not verified; a Reddit link that fails shows the unavailable message. Some Facebook share
  videos that are not embeddable fall back to the stream sniffer and still cast. Dailymotion's
  embed-restricted test video fell back to the stream list and found HLS streams.
- **Logins:** the sign-in overlay uses an in-app WebView, so the site must work there (it
  usually does). Cookies are carried only for the stream's own host; a CDN on a different host
  that requires its own login cookie is not covered. WebView cookies persist between launches.
- **AirPlay (airkast 0.6.0):** no MPEG-DASH (`.mpd`), no AirPlay 1-only receivers, no receivers
  set to "Current User only", Apple TV is untested by upstream, and the TV's volume cannot be set
  from the app.
- **Chromecast** requires Google Play Services on the phone.
- **MPEG-DASH (`.mpd`)** streams are listed and loaded, but the Chromecast Default Media
  Receiver does not play DASH: it fetches the manifest and then reports IDLE with error 4.
  HLS and MP4 streams play. AirPlay has no DASH support; DLNA DASH playback is untested.
- Guest, hotel, and conference Wi-Fi often isolate clients (mDNS/SSDP blocked), and VPNs can block
  local discovery. The Cast to list shows a hint when nothing is found.
- **Video / Audio filters:** the filter uses the URL extension and stream kind. HLS and DASH
  manifests count as video, so an audio-only HLS stream is not listed in **Audio** (it appears
  in **Video**, and all stream kinds appear for a shared page link). Pages that need a click on
  a custom audio player may need Desktop mode or a direct audio link.
- **Network check / test image / warning image:** uses the same discovery as **Cast to**
  (Chromecast requires Google Play Services; guest/hotel/conference Wi-Fi and VPNs can block
  discovery). The summary shows the Wi-Fi name (when readable) and IPv4 address, or a message
  when the phone is not on Wi-Fi. Test and warning images are still PNGs like page slides and
  are verified on Chromecast; the AirPlay/DLNA image path is wired through the same image
  channel but is untested on real receivers. The display-name test image was verified on one
  Chromecast; separate per-display images from **Test image to all** were not tested with two
  displays in the new build. Per-device **Stop cast** and **Block display** were verified on
  one Chromecast (own cast stop, a disconnected image stopped with one-shot CASTV2 commands,
  and a one-display block service); stopping DLNA/AirPlay casts from a row and blocking one
  display while another stays casting were not tested on real hardware.
- **Kept warning broadcast:** **Warning to all (keep connection)** keeps the app's
  Chromecast/DLNA sessions and local image channel open until you tap **Stop broadcast to all
  displays**, stop from the bottom panel, or kill the app. The image stays on each display when
  the app leaves or is killed; use **Warning to all (and bail)** when the phone will leave the
  network. AirPlay connections stay open because disconnecting stops AirPlay playback.
- **Multiple displays:** casts go out to each display separately over the same Wi-Fi network,
  so screens are not kept in sync (each receiver buffers and starts on its own). Chromecast
  multi-display uses a direct CASTV2 client (TLS, Default Media Receiver) with mDNS discovery
  via Android NSD. Two-Chromecast casting is verified for the test image, a test video and
  test audio (with pause, play and stop); DLNA multi-renderer playback and AirPlay multiple
  receivers are untested (no DLNA or AirPlay receiver on the test LAN), and the warning image
  was only tested on one display. AirPlay casts to one receiver at a time (if several AirPlay
  receivers are selected, the app casts to the first and logs it), and Share screen is
  single-display. On Android 8.1+ the Wi-Fi name needs location permission; without it the
  warning image says "this Wi-Fi network" (Android 8.0 reads the name without that permission).
- HLS/DASH segments (`.ts`, `.m4s`) are not listed as streams; the playlist manifests are.
- **Audio-only HLS** is wrapped on the proxy: each audio segment is muxed with a still H.264
  video track (black screen with the source site's favicon/logo for web audio, or the white
  headphones fallback) and served as MPEG-TS, so Chromecast shows it while the audio plays
  (verified on a Chromecast TV). Wrapping is skipped when the playlist uses encryption,
  `EXT-X-MAP`, byte ranges or discontinuities. Progressive audio streams (MP3, M4A, AAC, OGG,
  FLAC, WAV) and local audio files use the artwork image.
- **Source artwork lookup** fetches the source page and its icon with short timeouts. Pages
  that block non-browser requests, icons that are SVG-only, or a direct stream URL with no
  `/favicon.ico` fall back to the white headphones artwork. Only PNG/JPEG/WebP and basic ICO
  icons are decoded; social images (`og:image`/`twitter:image`) are used when icon links fail.
- **Live/endless streams** (for example NPR's Icecast MP3/AAC streams and its live HLS stream)
  work through the proxy: they play with no total duration and a moving position, and stop
  works. Live progressive streams show the headphones artwork; audio-only live HLS playlists
  that use ADTS `.aac` segments (for example NPR's live HLS) are wrapped like VOD audio-only
  HLS, including segments that start with ID3 timestamp tags. Forward/rewind during a live
  stream only moves within the buffered window.
- **Page cast** is Chromecast only and shows still images: it captures the full-screen
  landscape preview page (preview bar and phone status bar hidden while casting). Each slide
  change loads a new PNG, so there can be a short gap between slides and there is no animation
  (use **Share screen** for animated content). The preview loads a web page in the app's
  WebView; a bare PDF link does not render there (Android WebView has no PDF viewer). To show
  a local PDF, PowerPoint, or OpenOffice Impress deck, use **Slides / PDF** instead.
- **Slides files (PDF, PowerPoint, OpenOffice Impress)** — Chromecast only still images like
  page cast, with no Previous/Next buttons (swipe left/right in the preview). PDF pages are
  rendered with Android `PdfRenderer` at up to 1600 px. `.odp` files are rendered on the phone
  by the bundled `odp-engine` library; its static renderer supports text, shapes and images and
  skips embedded video/audio, OLE objects and charts. PowerPoint `.pptx`, `.ppsx`, and `.pptm`
  files are rendered by a built-in static renderer: text, bullets, layout/master placeholders
  and their text styles, solid/gradient fills, theme colors (with tint and shade), pictures
  with common crops, tables, lines, simple shapes and groups are drawn. Animations,
  transitions, charts, SmartArt, embedded audio/video, speaker notes, and macros are skipped
  or not run; theme font files are not loaded (system fonts are used), and complex effects or
  uncommon shapes can differ from PowerPoint. The deck size limit is 96 MB. Legacy binary
  `.ppt` files are not supported. Web links to PDFs still need a web viewer inside **Web page**
  (or share/open the file itself). The preview and swipe behavior of the PowerPoint path were
  checked on the test phone (Android 8); sending PowerPoint slides to a Chromecast uses the
  same image channel as PDF/ODP slides and was not re-verified on a TV in the new build.
- **Images and gallery** — Chromecast only still images, with no pinch zoom, pan, or transition
  effects; formats depend on what Android can decode (for example JPEG, PNG, and WebP; animated
  images show only a still frame). Each image is downsampled to at most 1600 px on its long side
  and rotated by EXIF orientation before display. Auto-play uses a fixed 5-second interval, runs
  only while the preview is in the foreground, and wraps around at the end. The preview, swipe,
  auto-play and share-sheet behavior were checked on the test phone (Android 8); casting the
  gallery to a TV was not re-verified in the new build.
- **Videos and video gallery** — Chromecast only for a gallery (two or more videos); a single
  video casts to Chromecast, AirPlay, and DLNA like **Local file**. A gallery relies on the
  Chromecast `idleReason FINISHED` status to move to the next video, so it does not run on
  AirPlay or DLNA. Videos play in the order selected, one full video at a time; there are no
  skip or previous controls, and the gallery loops back to the first video after the last one.
  If any selected display reports a playback error, the gallery stops. Formats depend on what
  the Chromecast supports (for example MP4, WebM, and some MKV files); there is no transcoding.
  The video gallery flow was checked on the test phone; casting a video gallery to a TV was not
  re-verified in the new build.
- **Screen share** streams the whole display (including system and app UI) over live HLS with a
  rolling window of 16 segments (2 s each, ~30 s) and a few seconds of startup latency. The
  stream starts in the phone's current orientation and follows rotation: when the phone display
  turns between portrait and landscape while sharing, the app restarts the stream in the new
  orientation in the same cast session (no new prompts) and the TV reloads it in about 10
  seconds. If the phone screen does not rotate (auto-rotate off, or an app that stays in
  portrait), the stream keeps its current orientation. Audio: Android 10+ captures device
  playback (DRM-protected sound and apps that opt out of capture stay silent); Android 8–9
  records the microphone, so the phone and TV can pick up room sound. Screen share works on
  Chromecast (verified with logs); AirPlay and DLNA screen share are untested. The phone's status
  bar shows the sharing notification; stop from there while another app is on screen.
- **Camera live (phone camera + microphone)** — Choose **Camera**, pick a camera and layout in
  the live preview, and tap **Choose displays**. Select one or more displays (the same
  multi-select as streams; AirPlay stays one display at a time), then tap **Cast to N
  displays**. Allow camera and microphone access (and notifications on Android 13+). The
  chosen camera and layout are shown on **Cast options** (for example `Live camera · Back ·
  Vertical`). Video is encoded at the chosen layout (Horizontal 1280x720 or Vertical
  720x1280), 30 fps, 3 Mbps with 44.1 kHz mono AAC microphone audio and served as live HLS
  through the local proxy (same 2 s segments and ~30 s window as screen share; first start
  takes a few seconds). Camera frames keep their aspect ratio in both the preview and the
  stream (a portrait sensor in Horizontal layout is centered with black bars, not stretched,
  and Vertical fills the 9:16 output). Phone display rotations update the renderer live
  without a stream restart or TV reload. A **Sharing camera** foreground notification (camera +
  microphone type) has a **Stop** action; the Cast notification and **Stop casting** also stop
  it, and it stops when the cast ends. Verified on Chromecast (Basement TV, back and front
  cameras, Horizontal and Vertical layouts, including a Vertical cast with `layout=vertical`
  logs and `PLAYING` status).
- **Send and disconnect / kill switch:** verified on Chromecast (Default Media Receiver).
  **Warning to all (and bail)** serves the image for 5 more seconds so receivers can finish
  fetching it, then closes the app's Chromecast sockets without Stop and drops DLNA session
  tracking without Stop. Chromecast keeps the image while the sender is disconnected or the
  app is killed, because the receiver already fetched the image; it cannot reload the image
  once the phone leaves the network. A display that restarts, unloads the receiver, or goes
  idle may clear it, so persistence for hours or days is not guaranteed. AirPlay connections
  stay open because disconnecting AirPlay stops playback (the status line says so).
  **Stop all casts** and **Block all displays** start the foreground guard service; turning it
  off sends one-shot stop commands. The guard controls Chromecast receiver apps through CASTV2
  and DLNA renderers through AVTransport SOAP; AirPlay is not supported. Only the Default Media
  Receiver was tested on Chromecast; other receiver apps (for example YouTube or Netflix) use
  the same receiver STOP request but are untested, and DLNA stop/block is untested on a real
  renderer (none on the test LAN). Displays that are not discoverable on the network or that
  block CASTV2/UPnP control cannot be reached.
- **Stop/block guard service:** runs as a foreground service (`specialUse` type) with a
  low-importance notification and holds a partial wake lock while on so it can react with the
  screen off (battery use is higher while the service is on). It keeps persistent CASTV2
  connections to Chromecast displays and polls DLNA renderers every 1.5 s. A display is marked
  failed after three consecutive failures, and the service fails when all selected displays
  fail (or setup fails), posts a failure notification, and stops. The service does not restart
  itself after the app process is killed (`START_NOT_STICKY`). It protects only the display list
  captured when it starts; new displays that appear later are not added. Turning the service
  off clears displays with one-shot stop commands; if a display cannot be reached, the service
  stops anyway and lists the clear failure. The notification **Turn off** action was not tapped
  in device testing; the in-app turn-off button was. DLNA and AirPlay guard paths are untested
  on real receivers, and the wrong-app STOP branch in block mode was not observed on the test
  TV (its app launches were cancelled or stopped and the blocked image was restored).
- **Network shares (SMB):** uses smbj 0.15.0 and SMB2/SMB3 only. SMB1 servers, network
  browsing, and share discovery are not supported; enter the share name explicitly. Login
  details are held in memory for the picked file only, are never logged or put into URLs, and
  are cleared when the app process ends. Each folder listing, file open, and proxy Range read
  uses a short-lived connection; playback through the local proxy needs Wi-Fi and the app
  process to stay alive. The share list and file registry live in memory, so after the app
  restarts you must pick the file again. Tested on the S7 edge against a local SMB2 test share
  with test video (MP4) and audio (MP3), cast to Basement TV (Chromecast); real NAS/router
  shares, guest logins, SMB3 encryption, and AirPlay/DLNA SMB casts were not device-tested.
- **Display audit:** read-only and best effort. It sees only displays that normal discovery
  finds (Chromecast via Google Play Services/mDNS, AirPlay and DLNA via airkast/SSDP).
  Chromecast detail comes from a short CASTV2 probe: the Default Media Receiver reports
  player state, title, MIME type, and content URL; other receiver apps show the app name and
  receiver-supplied status text only. DLNA/Sonos title and URL depend on the renderer's
  `GetMediaInfo` reply (some renderers omit it). AirPlay is bound to the sender's encrypted
  session, so other senders' AirPlay content is reported as status unavailable; the app only
  reports its own active AirPlay cast. Each open audit dialog adds a read-only status request
  to every listed display every 4 seconds; pause or close it when not needed. The saved log
  lists current states plus changed states (not every unchanged poll) and keeps at most 300
  log events. Chromecast audit was verified on two Chromecast TVs; the DLNA/Sonos and AirPlay
  audit paths are untested on real receivers. **Stream preview** uses ExoPlayer inside the app
  and needs a known HTTP(S) video/audio URL from the audit: it works for Chromecast Default
  Media Receiver streams and DLNA/Sonos streams that report a media URL, but not for image
  casts, custom receiver apps, or DRM-protected media. If the source needs a login cookie or
  special header that the player request does not carry, preview may fail while the TV keeps
  playing. Direct MP4 preview was verified on one Chromecast cast; audio preview and HLS/DASH
  preview were not device-tested.
- **Sonos and other audio-only receivers:** Sonos support uses local UPnP discovery
  (`urn:schemas-upnp-org:device:ZonePlayer:1`, port 1400) and the existing DLNA AVTransport
  controls; it does not use a Sonos account, cloud API, queue/group management, or Sonos
  pairing. SSDP must pass on the LAN (guest Wi-Fi, client isolation, or VPNs can block it).
  Sonos discovery and casting are covered by unit tests with a sample ZonePlayer device
  description only; no Sonos hardware, DLNA renderer, or audio-only Google Cast speaker was
  on the test LAN, so those playback paths are untested on real hardware. Google Cast
  audio-only speakers use the same Default Media Receiver (`CC1AD845`) path as Chromecast;
  modern Sonos models that advertise AirPlay 2 can also appear through the existing AirPlay
  discovery path (untested).
- **Camera live:** verified on Basement TV (Chromecast) with back and front cameras, in the
  live preview and in a Vertical cast (720x1280). The preview fills the 9:16 card in Vertical
  layout and centers the camera image at its true aspect ratio in Horizontal layout. The TV
  picture itself was not photographed (the camera scene was dark); playback was confirmed by
  receiver status and logs. Front-camera mirroring, AirPlay and DLNA camera casts, and
  simultaneous camera casts to several displays are untested; only the multi-select UI was
  checked. The test phone is Android 8, so the Android 13+ notification permission request
  combined with camera/microphone and the Android 10+ foreground service types were not
  device-tested. Background use in another app, permission denial, long runs, and a portrait
  sensor in Horizontal layout on TV were not viewed on device (aspect-fit logic is
  unit-tested).
- **Audio artwork on receivers:** verified with a camera pointed at a Chromecast TV for
  progressive audio (M4A, MP3, local MP3) showing the headphones artwork, and on Basement TV
  for source favicon artwork (page icon, `favicon.ico`, and audio-only HLS wrapper frames;
  the served PNGs and a decoded wrapper frame were viewed; the TV screen itself was not
  photographed in that check). AirPlay (media3 artwork metadata) and DLNA
  (`upnp:albumArtURI`) send the same artwork, but visual confirmation needs a real AirPlay or
  DLNA receiver.

## Build from source

Requirements: JDK 17 and Android SDK with platform 37 (`compileSdk = 37`), build-tools, and
Gradle via the included wrapper.

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk

./gradlew testDebugUnitTest assembleDebug lintDebug assembleRelease
# Debug APK:   app/build/outputs/apk/debug/app-debug.apk
# Release APK: app/build/outputs/apk/release/app-release.apk
```

The app uses AGP 9.3.1 with Kotlin 2.4.21 (see `agents.md` for why the Kotlin plugin is applied
instead of AGP's built-in Kotlin). App version 1.1.0 (versionCode 2) is the current public
release; 1.0.0 (versionCode 1) was the first public release.

Release signing reads a gitignored `keystore.properties` in the project root with `storeFile`,
`storePassword`, `keyAlias`, and `keyPassword`. Keep this file and the keystore out of git.
Without the file, `assembleRelease` falls back to the debug signing key for local testing.
The GitHub release asset is named `cast-to-all-v1.1.0.apk` and attaches to tag `v1.1.0`.

## Testing with synthetic test pages

`testpages/` contains a small local server with generated media and realistic stream setups:
plain MP4, multi-variant HLS, AES-128 HLS, fMP4 HLS, DASH, progressive audio (MP3 + M4A),
audio-only HLS, click-to-play, Referer (hotlink) protection, query-token chains, no-CORS HLS,
a blob/MSE page, iframe/relative/multi-media pages, a live clock slideshow page and a static
5-slide page (for page casting), and a login-protected "VIP" page (demo / demo123).

```bash
python3 testpages/server.py          # http://127.0.0.1:8099/ (needs ffmpeg on first run)
adb reverse tcp:8099 tcp:8099        # with the phone connected via USB
```

See [testpages/README.md](testpages/README.md) for the page list, the login test steps, the
local SMB test-share steps, the PowerPoint slide test, and the image and video gallery test
steps.
The phone's proxy reaches the test server through the USB tunnel, so a Chromecast only needs
to reach the phone on the LAN.

The audio test pages link a small orange test favicon (`/favicon.png`), and `/favicon.ico` is
served for direct-link fallback tests, so source artwork can be checked without external sites.

On a Chromecast (camera + logs), every video test page plays through the proxy: simple MP4,
HLS, AES-128, fMP4, relative, iframe, multi-media, click-to-play, hotlink, token, no-CORS,
and the login-protected VIP HLS and MP4 after sign-in. DASH is the exception (see Known
limitations); the `blob:` page is not castable and lists no streams.

## Roadmap

- **Next ideas:** an off-screen renderer that does not need the phone to stay on the page.
  Page casting (slides PNG), local PDF/PowerPoint/ODP slides, the image gallery with auto-play,
  the video gallery with auto-play, multi-display casting, the warning image (Session 20), live
  screen share and live camera share are done — see `todo.md` (Phases 5, 7–9, 17, 25 and 26).

## Project layout

```
app/src/main/java/dev/casttoall/app/
  CastToAllApp.kt        Process-wide airkast client/player, proxy, cast manager
  MainActivity.kt        Wizard UI (source -> streams -> cast options/locations), ingress, sniffer, now-playing panel, logs
  sniffer/               Hidden WebView sniffer + MediaCandidate
  resolver/              Shared video link parser, provider parsers, and resolver
  proxy/                 LocalHttpProxy, HlsPlaylistRewriter, HttpRange, live/image channels
  cast/                  CastManager, CastV2Client/Pool/Discovery/Codec, GoogleCastBackend (discovery only), AirPlayBackend, DlnaBackend, VideoGalleryCastController, services
  pagecast/              PageCastController (slides, test/warning/blocked images), PageSnapshotGate, TestImage, WarningImage, BlockedImage
  slides/                PptxDeck/PptxParser and PptxRenderer (built-in .pptx/.ppsx/.pptm rendering)
  screenshare/           ScreenShareController, ScreenShareService, MirrorRenderer (EGL)
  camera/                CameraShareController, CameraShareService, CameraPreview, CameraRenderer (EGL), CameraGeometry
  smb/                   SmbMediaManager (SMB2/3 browser, file registry, SmbUri parsing)
  update/                UpdateChecker (GitHub latest release check, version compare, preferences)
  live/                  LiveEncoder, LiveSegmenter, AudioCapture, AacEncoder
  ui/                    DevicePickerSheet
  util/                  AppLog, NetworkUtils, MediaTypes, AudioArtwork, PageIcons, SourceArtwork
app/src/main/assets/   odp-engine.js + odp_viewer.html (OpenDocument-Engine-Suite, MIT), logo-LICENSE.txt
branding/               Original broadcast-tower SVG and logo attribution (not in the APK)

docs/                    GitHub Pages home page (static HTML/CSS, SEO/AEO metadata, icons, social image)
THIRD_PARTY_NOTICES.md Third-party attribution and license texts
testpages/               Synthetic test server, pages, and media generator (not in the APK)
```

## Third-party components

- [Denali Design `broadcast-tower-solid`](https://www.svgrepo.com/svg/444956/broadcast-tower-solid)
  (MIT, Copyright 2020, Verizon Media) — broadcast-tower logo (`branding/broadcast-tower.svg`,
  app icon, top bar, and test image); full notice in `THIRD_PARTY_NOTICES.md` and
  `app/src/main/assets/logo-LICENSE.txt`
- [airkast](https://github.com/aivanyuk/airkast) (Apache-2.0) — AirPlay 2 sender
- [OpenDocument-Engine-Suite](https://github.com/Spuds0588/OpenDocument-Engine-Suite) `odp-engine`
  (MIT, Copyright (c) 2026 Corey Burns) — OpenOffice Impress (`.odp`) slide rendering in the
  bundled assets; license text in `app/src/main/assets/odp-engine-LICENSE.txt`
- [smbj](https://github.com/hierynomus/smbj) 0.15.0 (Apache-2.0) and its runtime
  dependencies (Bouncy Castle, mbassador, asn-one, slf4j-nop) — SMB2/SMB3 network share access
- Google Cast SDK, AndroidX / Material Components, OkHttp, Kotlin Coroutines, ExoPlayer (media3)

AirPlay is a trademark of Apple Inc. Cast to All is not affiliated with, endorsed by, or
sponsored by Apple, Google, or the DLNA organization.

## License

MIT — see [LICENSE](LICENSE).
