# history.md — Cast to All Decisions & Log

> One entry per work session: what changed, what broke, what was found, what's unverified.
> Add new entries at the top.

## 2027-01-01 — Session 42: Release v1.1.0

**User request:** "great make an updated release and push it out"

**Changed:**
- Version bump: `versionName` `1.1.0`, `versionCode` 2 (`app/build.gradle.kts`).
- Release docs/site updated to v1.1.0 with 15.0 MB size, 2027-01-02 date, and new
  download/release URLs: README, USER_GUIDE (header and build section), `docs/index.html`
  (JSON-LD `softwareVersion`, `datePublished`, `fileSize`, `downloadUrl`, `installUrl`,
  hero and CTA download links and facts), `docs/llms.txt`, `docs/sitemap.xml` lastmod.
- Release notes list shared video links (10 sites and Facebook share links), PowerPoint
  slides, Images source and gallery, and auto-play video gallery since v1.0.0.

**Verified:**
- `./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease` passes; 143 unit
  tests, 0 failures; lint 0 errors.
- Release APK 14,992,973 bytes (15.0 MB), signed with APK Signature Scheme v2 cert
  `CN=Cast to All, OU=Release, O=Cast to All, C=US`; cert SHA-256 matches v1.0.0
  (`e20c9feb...`), so it installs as an update.
- Downgraded the S7 edge test phone to the published v1.0.0 APK, installed the published
  v1.1.0 APK over it, and launched it: `versionName=1.1.0`, `versionCode=2`, home screen
  `Pick a source.` shown, no update banner (already on latest).
- GitHub release `Cast to All v1.1.0` (tag `v1.1.0`, commit `e5b5af6`) with asset
  `cast-to-all-v1.1.0.apk`; `/releases/latest` returns tag `v1.1.0` and the asset URL; the
  downloaded asset SHA-256 matches the local release APK; release page, asset URL and home
  page return HTTP 200; home page shows v1.1.0 and 15.0 MB.
- Test phone app force-stopped; `/sdcard/window.xml` and temp files removed.

**Not verified:** in-app update banner on an older installed version against the v1.1.0
release (the 12 h check throttle was not reset; unit tests cover the version compare and
parser, and the release API returns v1.1.0); AirPlay/DLNA real-receiver playback.

## 2027-01-01 — Session 41: Cast untested resolved links on Basement TV; Facebook share links

**User request:** "favebook video is a constant one. use the basement TV to test the videos
you did not test and make sure they successfully cast."

**Changed:**
- Facebook share links: `resolveFacebookShortLink` expands `fb.watch` and `/share/` links with
  the mobile Safari user agent. `ProviderParsers.parseFacebookCanonicalUrl` reads the
  canonical link or `og:url` meta from share pages, and the canonical video or reel URL then
  goes through the plugin MP4 path. Reel shares resolve cleanly; non-embeddable share videos
  fall back to the stream sniffer.
- Tests: `ProviderParsersTest.facebookSharePageFindsCanonicalVideoUrl` added (18 parser tests;
  143 unit tests total). `./gradlew testDebugUnitTest lintDebug assembleRelease` passes.

**Verified on phone (S7 edge, release build) and Basement TV:**
- Twitch clip `ObliviousObservantDunlinRalpherZ` (title `696969`) resolved and cast via proxy
  reached PLAYING.
- Facebook `FacebookDevelopers/videos/10152454700553553/`, reel `1056562950559914`, `fb.watch`
  link, and reel share `share/r/1AdJDwQJRD/` resolved and cast via proxy reached PLAYING.
  Share video `share/v/1B8SVLSD63/` (non-embeddable Bob Ross video) fell back to the sniffer,
  found one MP4 stream, and cast via proxy reached PLAYING.
- Instagram reel `DSr5y9pkem4` resolved (119-char caption title) and cast via proxy reached
  PLAYING.
- X `NASA/status/2039473910987534599` resolved via the fxtwitter fallback (syndication HTTP
  403) and cast via proxy reached PLAYING.
- Streamable `moo` resolved and cast via proxy reached PLAYING.
- Reddit `r/aww/comments/1lfhblp/...` again returned HTTP 403 (`reddit failed (http)`) and
  showed the unavailable message; live Reddit resolution is still blocked on this network.
- All test casts stopped cleanly (`castv2 stop all (1)`).

**Not verified:** Reddit live resolution/playback; Twitch live/VOD playback; Vimeo
embed-restricted links (`35572051`); clean resolver output for Facebook share videos that need
the sniffer fallback; multi-display, AirPlay, and DLNA casts of resolved links.

**Docs:** README, USER_GUIDE (resolver section, known limitations), testpages README,
agents.md 3aa, todo.md Phase 27, history.md this entry.

## 2027-01-01 — Session 40: Shared video link resolver for YouTube and 10 providers

**User request:** "just tried to send a YouTube video via shared YouTube link to the TV and
didn't work at all. add parsing for YouTube link and all the top 10 video providers so it does
work."

**Changed:**
- New package `resolver/`: `VideoLinkParser.kt` (pure link recognition for YouTube, Vimeo,
  Dailymotion, Twitch, TikTok, Facebook, Instagram, X, Reddit, Streamable, including Shorts,
  live, embed, unlisted, clip/VOD, short links), `ProviderParsers.kt` (pure provider
  JSON/HTML parsers and `ResolvedMedia` with `proxied`), and `VideoLinkResolver.kt` (OkHttp
  lookups, redirect expansion, in-memory cookie jar, provider headers).
- Root cause fixed: shared page links went to the hidden WebView sniffer, but YouTube
  DASH/SABR streams have no file extension, so no stream was found. Supported links now use
  the resolver first and fall back to the sniffer only where useful.
- YouTube: client chain `IOS_PRODUCER` -> `IOS` -> `VISIONOS` -> `ANDROID_VR`; prefers HLS,
  then muxed MP4 up to 1080p; failure shows the unavailable message with no sniff fallback.
- Vimeo: progressive MP4 then clear HLS; rejects DRM-only configs (`request.drm` non-empty and
  no progressive) as `drm`; `/config` 403 on some public videos now falls back to reading
  `window.playerConfig` from the player page. Clear `1236621193` plays on Basement TV.
- Dailymotion: HLS metadata with `proxied = false` (its CDN returns 403 E005 to OkHttp/curl
  WebView-style requests, but Direct plays on Chromecast).
- TikTok: page cookies stored in `MemoryCookieJar`, `Cookie` header sent only to the media
  host and forwarded by the proxy only to `cookieHost`. Instagram: mobile Safari UA, warmed
  cookie session, captioned embed, `contextJSON` parsing. X: `api.fxtwitter.com` fallback.
  Facebook: plugin MP4. Reddit: post JSON/HTML/embed fallbacks plus oEmbed title. Streamable:
  normalizes doubled `https:https://` URLs. Twitch: clip, VOD, and live parsers.
- `MainActivity`: `openUrl` checks `VideoLinkParser` before opening the stream picker;
  `resolveVideoLink`/`cancelLinkResolve` added; `ResolveResult.Failed` shows
  `status_link_unavailable` for YouTube, Reddit, and Vimeo `drm`, and falls back to `sniffPage`
  for other supported sites. Strings `status_looking_up_video` and `status_link_unavailable`
  added. `MediaCandidate.proxied` is set from `ResolvedMedia.proxied`.
- Titles: `cleanTitle` now decodes common, numeric, and double-escaped HTML entities.
- Tests: `VideoLinkParserTest` (10 tests) and `ProviderParsersTest` (17 tests) added.
  `./gradlew testDebugUnitTest lintDebug assembleRelease` passes (142 unit tests total).

**Verified on phone (S7 edge, release build) and Basement TV:**
- YouTube `dQw4w9WgXcQ`, `M7FIvfx5J10`, and a Shorts link resolved HLS with real titles;
  `dQw4w9WgXcQ` cast via proxy reached PLAYING and stopped cleanly; invalid id `00000000000`
  showed the unavailable message.
- Vimeo DRM-only `76979871` showed the unavailable message (`vimeo failed (drm)`). Clear
  `1236621193` resolved HLS title `Ibuka, Justice` via the player page fallback and cast via
  proxy reached PLAYING; stopped cleanly.
- Dailymotion `x84sh87` resolved HLS and played Direct on Basement TV; embed-restricted
  `x8epsb4` fell back to the sniffer and found 3 HLS streams.
- TikTok `@scout2015/video/6718335390845095173` resolved and cast via proxy reached PLAYING
  (`stream 206`, `cookie(len=226)`); stopped cleanly.
- Resolved on phone (not cast): Twitch clip `ObliviousObservantDunlinRalpherZ`, Facebook
  `FacebookDevelopers/videos/10152454700553553/`, Instagram `reel/DSr5y9pkem4` and
  `p/DSr5y9pkem4`, X `NASA/status/2039473910987534599`, Streamable `moo`.
- Reddit `r/aww/comments/1lfhblp/...`: all Reddit endpoints returned HTTP 403 from the test
  network; app showed the unavailable message. Live Reddit resolution not verified.

**Not verified:** Reddit live resolution/playback; casting Twitch, Facebook, Instagram, X,
and Streamable to a TV (resolved on phone; some CDN URLs returned 206 from the host); Twitch
live/VOD playback; Vimeo `35572051` (config 403, player page 401); multi-display, AirPlay,
and DLNA casts of resolved links.

**Docs/site:** README, USER_GUIDE, testpages README, `docs/index.html` (meta, JSON-LD,
feature/HowTo copy, 11 FAQ items with visible == JSON-LD), `docs/llms.txt`, agents.md 3aa +
module tags, todo.md Phase 27, history.md this entry.

## 2027-01-01 — Session 39: Videos source and auto-play video gallery

**User request:** update so you can also share or open multiple videos from your device and
share as an auto-play gallery.

**Changed:**
- Videos source: new **Videos** card (`sourceVideosRow`, `ic_video`,
  `OpenMultipleDocuments("video/*")`). One picked video opens the normal local-file cast
  options; two or more open cast options titled `Gallery · N videos` with the subtitle
  `Auto-play gallery · plays in order · Chromecast only` and no proxy/direct/open controls.
- Ingress/manifest: `ACTION_SEND_MULTIPLE` `video/*` filter added; `handleIntent` sends
  video multi-shares to `openVideoSelection` and keeps image multi-shares in
  `openImageGallery`; single-video SEND/VIEW stays on the local-file path;
  `isVideoShareList`/`looksLikeVideo` and `VIDEO_EXTENSIONS` added.
- Gallery cast: new `cast/VideoGalleryCastController.kt` (`GalleryVideo`,
  `VideoGalleryLogic`, `VideoGalleryCastController`) on `CastToAllApp.videoGallery`.
  `CastV2State`/`ActiveCast` gain `finished` (Chromecast `idleReason FINISHED`; reset on each
  load and in `castManyMedia`). The app-wide controller loads playlist videos through
  `CastManager.castMany` and local proxy URLs on the same Chromecast displays, waits for every
  display to finish before the next video loads, wraps to the first video after the last,
  ignores FINISHED until the current video has played, removes displays that stop or are
  replaced after an 8 s transition grace, stops with a message on playback error or when no
  displays remain, keeps playing in the background, and stops when the cast stops. Chromecast
  only (`status_video_gallery_needs_chromecast`); `status_video_gallery_failed` added.
- Strings/IDs: `sourceVideosRow`, `source_videos_*`, `video_label`,
  `video_gallery_title_count`, `video_gallery_subtitle`, `status_video_gallery_needs_chromecast`,
  `status_video_gallery_failed`.
- Tests: `VideoGalleryLogicTest` (4 tests) added. `./gradlew testDebugUnitTest assembleDebug
  lintDebug assembleRelease` passes; release APK 14,963,673 bytes installed on the S7 edge.
- Docs/site: README, USER_GUIDE, testpages README (video gallery steps), `docs/index.html`
  (meta, JSON-LD, 10 FAQ items, ten-card phone mock-up, feature copy), `docs/llms.txt`,
  `docs/screenshot-home.png`, agents.md 3z + module tags, todo.md Phase 26, history.md this
  entry.

**Verified on phone (S7 edge, release build):** the home screen shows the Videos card; picking
2 videos opened cast options `Gallery · 2 videos` with the auto-play subtitle; picking 1 video
opened normal cast options (`v2.mp4`, `Video · Local file · served over Wi-Fi`);
`cmd package query-activities` resolves `SEND_MULTIPLE video/mp4` to `MainActivity`; a cast
attempt to Basement TV failed with `ENETUNREACH` at 192.168.1.3:8009, and the error path
logged `gallery video failed index=1/2 display=Basement TV`, stopped the cast, and showed
`The video gallery stopped because a video could not play.` Logs kept to counts, display names,
and video titles.

**Not verified:** TV playback and automatic next-video advance (Basement TV unreachable, same
`ENETUNREACH` as Session 38); multi-display advance; background advance; AirPlay/DLNA
rejection on a real device; ACTION_SEND_MULTIPLE from another app's share sheet; starting a
gallery while another cast is active. Temporary videos (`/sdcard/Download/v1..v3.mp4`),
`/sdcard/window.xml`, and `/tmp/cta_vtest` were removed; the app was force-stopped.


## 2027-01-01 — Session 38: PowerPoint slides, images source and gallery

**User request:** add Microsoft slides support; add support for images as a source file; if
multiple images are shared at once, make it a gallery that can auto-play or be flipped through.

**Changed:**
- PowerPoint: new `slides/PptxDeck.kt` (parser/model for `.pptx`/`.ppsx`/`.pptm`; 96 MB limit)
  and `slides/PptxRenderer.kt` (bitmap renderer, no new dependency); `PptxParserTest` added;
  picker MIMEs, manifest SEND/VIEW filters, overlay preview/swipe in `MainActivity`, new
  `SlideSource.PPTX`. Layout/master placeholder text styles (for example subtitle centering and
  `buNone`) and theme color tint/shade are applied; legacy `.ppt` is unsupported.
- Images: new **Images** source card and multi-select picker; `SlideSource.IMAGES` reuses the
  landscape `pdfPageView` overlay and snapshot cast pipeline; single-image VIEW/SEND and
  ACTION_SEND_MULTIPLE; single image titled by file name, multiple images titled
  `Gallery · N images`; swipe with wrap; **Auto-play off/on** button in the preview bar (5 s
  interval, resets on manual swipe, pauses in background, hidden while casting); 1600 px
  downsample, EXIF rotation, and decode errors skip to the next image.
- Strings/IDs/layout: `sourceImagesRow`, `pageCastAutoButton`, `source_images_*`, `image_label`,
  `gallery_title_count`, `gallery_auto_play_off/on`; updated slides description and status text.
- Docs/site: README, USER_GUIDE (sources, limitations, usage, testing, roadmap, layout),
  testpages README (PowerPoint and gallery steps), `docs/index.html` (meta, JSON-LD, 10 FAQ
  items, nine-card phone mock-up, feature copy), `docs/llms.txt`, `docs/screenshot-home.png`,
  agents.md 3y, todo.md Phase 25, history.md this entry.

**Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug assembleRelease` passes; the
`docs/index.html` JSON-LD parses and FAQ/HowTo text matches the visible HTML; local page refs
resolve; the signed release APK installed on the S7 edge.

**Verified on phone (S7 edge, release build):** a synthetic 5-slide `python-pptx` deck rendered
all 5 slides and swiped; the picker filter showed PowerPoint files and disabled images; a single
image opened by VIEW and by SEND; a 3-image multi-select picker opened the gallery
(`Gallery · 3 images`, Auto-play off button), swipe flipped, Auto-play on advanced after 5 s,
and the button label/style changed; logs contained only names and counts.

**Not verified:** casting PowerPoint slides or the gallery to a TV (cast attempt to Basement TV
failed with network unreachable); ACTION_SEND_MULTIPLE from another app's share sheet;
`.ppsx`/`.pptm` on device; AirPlay/DLNA (these sources are Chromecast only); rendering on other
Android versions. Phone test files were removed and the app was stopped.


## 2027-01-01 — Session 37: README rewrite and user guide

**User request:** rewrite the README to better sell the feature with less explanation, and
move all the detail to a user guide or reference manual markdown file in the repo.

**Changed:**
- `README.md` rewritten as a short product page: one-line pitch, opening paragraph, download /
  home page / guide links, eight "Why Cast to All" benefits, eight-row source table, three-step
  quick start, requirements, download section, short project status note, documentation index,
  credits and license.
- `USER_GUIDE.md` created as the full user guide and reference manual with a table of contents;
  it holds the detail moved from the old README (start screen/share sheet, stream sniffer,
  local proxy, sign-in, audio casting, local files, SMB shares, web page cast, slides/PDF,
  screen share, camera preview, Check network and display audit, casting/playback, update
  banner, logo/credit, usage steps, Check network steps, all known limitations, build from
  source, testing with synthetic test pages, roadmap, project layout, third-party components,
  license).
- `docs/index.html` CTA and footer, and `docs/llms.txt` links, now point to `USER_GUIDE.md`.
- `branding/README.md` attribution line names `USER_GUIDE.md` as well. `agents.md` section 3x
  and `todo.md` Phase 24 record the split.

**Checks:** markdown links and anchors resolve; old README detail is present in
`USER_GUIDE.md`; README word count cut from 6,843 to 732 (guide keeps 6,898 words of detail);
local home page and `llms.txt` contain the user-guide link; no duplicate IDs; no app code
changed.

**Not verified:** GitHub rendering of the new guide on the web (local file checks only).


## 2027-01-01 — Session 36: Home page Check network power tools

**User request:** mention all the power-user features in Check network on the home page.
The multiple-display management options are useful to white hats and admins.

**Changed:**
- `docs/index.html`: nav **Network tools** link and new `#network-tools` section with four
  cards — **Find and map displays** (Wi-Fi name and IPv4, launch check, Scan again, discovery
  hints); **Test and warn across the room** (per-display Test image with the display's own
  name, Warning naming the Wi-Fi network, Test image to all, Warning to all (and bail) and
  (keep connection), Stop broadcast to all displays); **Stop or block one display or all**
  (per-display Stop cast and Block display, Stop all casts, Block all displays with the
  CAST BLOCKED screen, foreground service notification and Turn off, Chromecast/DLNA only, no
  AirPlay); **Read-only display audit** (4 s checks, live state cards, activity log up to 300
  events, Pause watching / Watch displays, Copy log, Save log
  `cast-audit-YYYYMMDD-HHMMSS.txt`, Watch stream / Listen preview, read-only CASTV2 and
  AVTransport probes, sanitized URLs with `<token>`). A note says to use these tools only on
  networks/displays you own or may test and that AirPlay and DLNA image, stop and block paths
  are not yet verified. Feature card 6 and audience 05 ("AV admins and white-hat testers")
  were updated; new `i-block` symbol.
- `docs/styles.css`: `.tools-grid` (2 columns, 1 below 960 px), `.tool-card`, `.tool-list`,
  `.tools-note`, `code` style; `.tool-card { min-width: 0 }`.
- `docs/llms.txt`: new **Check network (power tools)** section with all tools and limits;
  summary and white-hat audience bullet updated.
- SEO/AEO: meta/OG/Twitter description (157 chars), WebSite/WebPage/SoftwareApplication
  descriptions and `featureList` (11 items) updated; new FAQ item **What can I do in Check
  network?**, visible HTML equals JSON-LD (now 9 FAQ items).
- Docs: agents.md section 3w, todo.md Phase 23, history.md this entry. README already covered
  these features, so it was not changed.

**Checks (local):**
- JSON-LD parses with 6 graph types; FAQ HTML equals JSON-LD (9 items, new item at position
  8); all anchors and local refs resolve; no duplicate IDs.
- Meta, OG, Twitter, WebPage and WebSite description text identical and 157 chars.
- Preview at 1440 px: 2-column tools grid, no horizontal overflow. Preview at 390 px:
  1 column, no horizontal overflow, code tokens fit, header collapses to GitHub; all images
  loaded, no console errors.

**Published / live verification:** pushed `main` commit `73c34a8`; GitHub Pages build
`built`; HTTP 200 for home, `styles.css` and `llms.txt`; live page contains
`#network-tools`, live JSON-LD parses, 9 visible FAQ items match the live JSON-LD, and
`featureList` has 11 items. No app code, phone, or cast changes.

**Not verified:** search-engine indexing/AI answer inclusion (not immediate); browsers other
than local Chromium; AirPlay/DLNA image, stop and block paths on real hardware (the page says
so).


## 2027-01-01 — Session 35: GitHub Pages home page

**User request:** make a minimalist GitHub Pages hosted home page for the product that is SEO
and AEO optimized, advertising the app and who it is for / what it is for.

**Built:**
- **Site (`docs/`):** static `index.html`, `styles.css`, `404.html`, `.nojekyll`; black/white
  minimalist design matching the app. Content: header, hero with CSS phone mock-up of all
  eight source cards, CTA, at-a-glance fact strip, six feature cards, six "Who it's for"
  audiences, three-step HowTo, download CTA, eight visible FAQ items and footer. No
  JavaScript, external fonts, analytics or trackers. `styles.css` uses 960/720/480 px
  breakpoints and `.hero { overflow: hidden }` to stop the phone glow causing mobile overflow.
- **Assets:** white `logo.svg`; `favicon.svg`, `favicon.ico`, `apple-touch-icon.png`,
  `icon-192.png`, `icon-512.png`, `site.webmanifest`; `og-image.png` (1200x630 social card
  rendered with headless Chrome); real `screenshot-home.png` captured from the installed
  v1.0.0 app with the status bar cropped (no casts; app force-stopped afterwards);
  `robots.txt`, `sitemap.xml`, `llms.txt` (AEO summary and links).
- **SEO/AEO:** title (56 chars) and description (141 chars); canonical, Open Graph and Twitter
  meta; JSON-LD `@graph` with WebSite, Organization, WebPage, SoftwareApplication, HowTo and
  FAQPage. FAQ JSON-LD text matches the visible FAQ HTML exactly. Canonical/asset URLs use
  `https://spuds0588.github.io/cast-to-all/`.
- **Docs:** README home-page link and layout entry; agents.md section 3w + GitHub Pages note;
  todo.md Phase 23; history.md this entry.

**Checks (local):** JSON-LD parses and FAQ/HowTo copy matches visible HTML (8 FAQ items); all
local refs 200 and `/missing-page` 404; local preview at 1440 px and 390 px showed 3-column
features/2-column FAQ on desktop, 1-column on mobile, all images loaded, no console errors,
no horizontal overflow after the hero fix; all internal links/assets local OK; APK asset URL
returns 200 (14,915,425 bytes).

**Published / live verification:** pushed `main` commit `59059d8` and created the GitHub Pages
site from `main` `/docs` at <https://spuds0588.github.io/cast-to-all/> (legacy build, HTTPS
enforced); first build `built` for `59059d8`. Set the repository homepage to the same URL.
Live checks: `/`, CSS, SVG/PNG icons, `og-image.png`, `screenshot-home.png`, `robots.txt`,
`sitemap.xml`, `site.webmanifest` and `llms.txt` all return 200 with correct content types;
HTTP redirects 301 to HTTPS; a missing path returns 404 with the custom styled page; live
JSON-LD parses and FAQ text matches visible HTML (8 items); `SoftwareApplication`
download/install/license/screenshot links return 200. Preview browser loaded the live URL with
no console errors, no broken images and no horizontal overflow.

**Not verified:** search-engine indexing/AI answer inclusion (not immediate); browsers other
than local Chromium; custom domain (none configured). Phone settings were not changed; app
was force-stopped and no cast was started. `stay_on_while_plugged_in` read 3 before and was
left unchanged.

## 2026-12-31 — Session 34: Camera preview/layout, SMB playback, update banner, release v1

**User request:** add a camera preview step to pick the camera and layout (vertical vs
horizontal) and fix squished camera video; move **All displays** controls to the bottom of
**Check network**; support video/audio playback from network shares/SMB; center and enlarge
home icons; remove the bottom grey text and optionally link GitHub; build APK v1 and push the
first GitHub release; add an in-app new-release banner that remembers Dismiss/Get update;
commit and push everything; update all docs; research cheap Amazon test devices.

**Built:**
- **Camera setup (`CameraLayout`, `CameraPreview.kt`, `MainActivity.WizardStep.CAMERA`):** new
  preview step with live Camera2 `TextureView`, camera buttons (**Back**, **Front**, or
  `Camera N`), layout buttons (**Horizontal** 1280x720, **Vertical** 720x1280), and **Choose
  displays**; default Back + Horizontal. `CameraShareController` / `CameraShareService` pass
  camera id and layout; encoder/renderer use layout dimensions. Preview uses aspect-fit,
  rotation, and mirror matrix (`setPolyToPoly` three corners) to stop squish/stretch. Cast
  options shows `Live camera · <camera> · <layout>`.
- **SMB (`smb/SmbMediaManager.kt`, `LocalHttpProxy`, `MainActivity`, `MediaCandidate`):** smbj
  0.15.0 + slf4j-nop; SMB2/3 short-lived connections; in-memory entry registry with random ids;
  **Network share** button under Video/Audio URL bar; browser dialog (server, share/path,
  user, password); `smb://[user:pass@]host[:port]/share/path` paste auto-fill; folders first,
  media filtered by Video/Audio intent; proxy route `/<token>/smb/<id>` with HTTP Range;
  credentials never logged or placed in URLs; `AppLog.safeUrl` redacts `smb` tokens. New
  strings/layouts `dialog_smb_browse.xml`, `item_smb_entry.xml`; tests `SmbUriTest`.
- **Update checker (`update/UpdateChecker.kt`):** GitHub latest-release API check (throttled
  12 h, SharedPreferences `update_check`), semver compare against `BuildConfig.VERSION_NAME`,
  release parser selects first `.apk` asset; start-screen banner with **Get update** and
  **Dismiss**; remembers dismissed/handled tag per release; opens asset URL or release page.
  `UpdateCheckerTest`; test-only `org.json` dependency.
- **UI/layout:** source card icon 34dp -> 54dp and centered (card minHeight 146dp);
  `networkActionsCard` moved below `networkRescanButton` (bottom of **Check network**); grey
  footer credit removed, white **Source on GitHub** link added
  (`https://github.com/Spuds0588/cast-to-all`); removed unused `logo_attribution` and
  `camera_share_subtitle`; SMB location string used.
- **Release:** versionName `1.0.0`, versionCode 1, `buildConfig = true`; release signing from
  gitignored `keystore.properties` (debug fallback); `.gitignore` adds `keystore.properties`;
  local keystore at `~/.android/cast-to-all-release.keystore` (alias `cast-to-all`), outside
  repo.
- **Docs:** updated `README.md`, `agents.md`, `todo.md`, `history.md`, `testpages/README.md`,
  `THIRD_PARTY_NOTICES.md`, `branding/README.md`.

**Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug assembleRelease` -> BUILD
SUCCESSFUL; 108 unit tests / 0 failures / 0 errors; lint 0 errors / 40 warnings; release APK
15 MB, `apksigner verify` OK (APK Signature Scheme v2, `CN=Cast to All, OU=Release`).

**Verified (S7 edge, API 26, debug APK, Session 34; cast only to Basement TV; Guest Room TV
never selected, cast to, or touched):**
- Home screenshot: centered enlarged icons; footer `Source on GitHub`. Network screenshot:
  **All displays** card below **Scan again**.
- Camera setup screenshots: live preview; Back/Front and Horizontal/Vertical toggles; Vertical
  preview fills 9:16; Cast options subtitle `Live camera · Back · Vertical`. Vertical cast to
  Basement TV: logs `encoder started 720x1280 layout=vertical`, `camera renderer started
  720x1280 layout=vertical`, `camera opened id=0 ...`, status `PLAYING`; stopped cleanly.
- SMB video: local Impacket SMB2 share (`127.0.0.1:1445` via `adb reverse`), browsed `media`,
  picked `sample.mp4`, cast to Basement TV: `Proxy: smb 206 len=1553874 start=0 end=1553873`,
  CastV2 `PLAYING`; candidate subtitle `Video · Network share · served over Wi-Fi` and no
  Proxy/Direct toggle.
- SMB audio: pasted `smb://...@127.0.0.1:1445/media/audio.mp3` into Audio URL bar; dialog
  prefilled and connected; added `audio.mp3`; cast to Basement TV: artwork served,
  `Proxy: smb 206 len=1080886`, `PLAYING`.
- **Update banner against live release:** published tag/release `v1.0.0` with
  `cast-to-all-v1.0.0.apk` (14,915,425 bytes); installed a temporary debug build with
  `versionName` `0.9.0` and restored `1.0.0` afterward. Banner showed `Version 1.0.0 is
  available on GitHub.` with **Get update** / **Dismiss** and log `Update: new release
  available tag=v1.0.0`. **Dismiss** stored `dismissed_tag=v1.0.0` and logged `banner
  dismissed tag=v1.0.0`; after forcing the 12 h throttle due (`last_check_ms=1`), relaunch
  fetched again and showed no banner. After clearing update prefs, **Get update** stored
  `handled_tag=v1.0.0`, logged `update opened tag=v1.0.0`, opened Chrome at
  `https://github.com/Spuds0588/cast-to-all/releases/download/v1.0.0/cast-to-all-v1.0.0.apk`,
  and the banner stayed hidden after Back. A forced-due relaunch with `handled_tag` hit
  `UnknownHostException` because the phone temporarily lost internet; no banner appeared and
  the failure logged `Update: release check failed: UnknownHostException`. The published
  release APK installed and launched on the phone (`versionName=1.0.0`, home screen, no
  banner).

**Release:** pushed `main` (`dfb7dea`), tag `v1.0.0`, and GitHub release `Cast to All v1.0.0`
with asset `cast-to-all-v1.0.0.apk`; released at
`https://github.com/Spuds0588/cast-to-all/releases/tag/v1.0.0`.

**Not verified:** handled-tag hiding after another successful forced-due device check
(unit-tested; relaunch hit temporary network loss); real NAS/router SMB shares, guest login,
SMB3 encryption, SMB casts to AirPlay/DLNA; portrait-sensor camera in Horizontal layout on
TV, front-camera mirroring, multi-display camera; long-term 12 h check throttle on device
(prefs forced due in test).

**Test-device research (cheapest Amazon options):** the cheapest Amazon-sold device with a
native AirPlay 2 receiver is the Fire TV 2-Series 32" (about $144–160); the cheapest true
AirPlay 2 receiver overall is a Roku Express 4K+ (about $35, not Amazon hardware). A Fire TV
Stick 4K Plus (about $40 on deal / $70 list, Fire OS 8) or 4K Max (about $50 on deal) can run
AirScreen for AirPlay/DLNA/Cast/Miracast testing; avoid the 2026 Vega OS Stick HD. A Google TV
Streamer (about $80 on Amazon) is a genuine Google Cast target. No Amazon-branded native
DLNA/Cast receiver was found; Echo Show is not a receiver. Third-party Android-sender behavior
to Fire TV/AirScreen is not authoritatively verified.

## 2026-12-31 — Session 33: Two-column home, card audit UI, copy log + stream preview

**User request:** rework the home page so buttons and descriptions are simpler and show them in a
2-column layout instead of a big list; give Display Audit a nicer UI instead of text output
(keep the activity log text-only); if possible, let an active video/audio cast open in the app
to see what is playing; add a Copy log button for the audit log.

**Built:**
- **Home:** replaced `item_source_row.xml` (deleted) with `item_source_card.xml` cards. The same
  eight source IDs are created by `MainActivity.setupSourcePanel`; `addSourceRow` now places two
  weight-1 cards per horizontal row inside `sourceRowsContainer` (5 dp inner margins, 10 dp row
  gap, `minHeight 138dp`, `bg_card`). Shortened titles/descriptions: **Video**, **Audio**, **Web
  page**, **Slides / PDF**, **Local file**, **Share screen**, **Camera**, **Check network**;
  subheading now "Pick a source."
- **Audit UI:** `dialog_display_audit.xml` now has a status line, Watch/Pause and **Copy log**
  buttons, one scroll area with `CURRENT STATES` cards in `auditDisplaysContainer`, and a
  text-only selectable monospace `ACTIVITY LOG`; Save log/Close remain dialog buttons. New
  `item_audit_display.xml` card layout with name, protocol/detail, state pill
  (`bg_pill_white`/`bg_pill_outline`), title, sanitized meta
  (`appName · contentType · safeUrl · note` or error), and **Watch stream** / **Listen** button.
  `auditCards` map updates cards in place so 4 s polls do not reset scroll; log text updates
  only when it changes. Added `audit_state_*`, `audit_copy_button`, `audit_copied`,
  `audit_copy_failed`, `audit_open_stream_*`, and `stream_player_*` strings.
- **Copy log:** `copyDisplayAuditLog()` copies the same sanitized `buildDisplayAuditReport()`
  text as Save log through `ClipboardManager`/`ClipData.newPlainText`, shows `Display log
  copied.`, logs `Audit: display audit log copied chars=N`, and refuses with the checking toast
  when no snapshots/events exist.
- **Stream preview model:** `DisplayAuditSnapshot` gains `playableUrl` (in-memory raw URL,
  excluded from `signature()`, `summary()`, and `reportBlock()`), `openableStreamUrl()` and
  `isAudioStream()`; `AuditFormat.isHttpUrl`. Openable requires `ok`, active state
  (playing/paused/loading/buffering/app), HTTP(S) URL, non-image content, and video/audio MIME,
  HLS/DASH/`application/ogg`, or a media extension. CastV2 stores raw `contentId` as
  `playableUrl`; DLNA `DlnaInspectResult` gains `mimeType` read by
  `DlnaSoapParser.mimeType` from `protocolInfo`; `CastManager` fills contentType/playableUrl;
  `stopCastOnDevice` clears `playableUrl`.
- **Player:** added `media3-exoplayer`, `media3-exoplayer-hls`, `media3-exoplayer-dash`, and
  `media3-ui` 1.11.1. New `dialog_stream_player.xml` (title, device/type subtitle, 190 dp
  `PlayerView`, status, Close). `openAuditStream` builds ExoPlayer with HLS/DASH/progressive
  sources and `DefaultHttpDataSource` UA `CastToAll`, updates status, pauses in `onStop`, and
  releases on dismiss/`onDestroy`; `@OptIn(UnstableApi::class)` on the media3 source methods.
  Logs only `stream player opened device=<name> type=<mime>` and `stream player error
  device=<name> code=<int>`; raw URL never logged.
- **Tests:** `DisplayAuditTest` gains openable/unsafe/no-leak tests; `DlnaSoapTest` gains a
  `protocolInfo` MIME test (101 tests total).
- **Checks:** 101 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 32 warnings.

**Verified (S7 edge, API 26, debug APK, Session 33; cast only to Basement TV; Guest Room TV
never selected, cast to, or touched; audit read-only probes only):**
- Home screenshot viewed: two-column cards for all eight sources with shorter titles and
  descriptions; audit screenshot viewed: card layout with state pills for both displays.
- **Copy log** showed `Display log copied.` toast and logged `display audit log copied
  chars=414`.
- Cast `sample.mp4` via local proxy to Basement TV (`status=PLAYING`). Audit card showed
  `Playing` pill, title `sample.mp4`, `Default Media Receiver · video/mp4 ·
  http://<host>:<port>/<token>/proxy`, and **Watch stream**. Tapping **Watch stream** opened the
  player dialog with the video frame visible and status `Playing`; logs showed `Audit: stream
  player opened device=Basement TV type=video/mp4`, `ExoPlayerImpl: Init ...
  AndroidXMedia3/1.11.1`, and `Proxy: stream 200 ... sample.mp4`.
- Cleanup: app force-stopped; `stay_on_while_plugged_in=0`, `user_rotation=0`,
  `accelerometer_rotation=0`; adb reverse removed; `/sdcard/window.xml` and `/tmp/cta_*`
  removed; host test server stopped; Emby pid 6477 alive.

**Not verified:** audio **Listen** button/tap on device (helper unit-tested); HLS/DASH preview
on device; DLNA/Sonos/AirPlay preview (no hardware; DLNA MIME parser unit-tested); DRM,
login/hotlink/token streams and custom receiver apps in preview; player pause/seek controls not
tapped; clipboard contents not read back by automation (standard ClipboardManager call plus
toast/log confirmed); preview while audit is backgrounded; `onStop` pause behavior on device.

## 2026-12-31 — Session 32: Remove Disconnect after sending toggle

**User request:** remove the Disconnect after sending button; disconnect behavior should come
from the send-warning choices, not a user toggle.

**Built:**
- **UI/resources:** removed `networkDisconnectButton` and the divider above it from
  `networkActionsCard` in `activity_main.xml`; removed string
  `network_disconnect_after_send`; deleted unused `drawable/ic_link_off.xml`.
- **Behavior (`MainActivity`):** removed `networkDisconnectSelected` and the toggle
  click/style code along with `networkDisconnectButton.isEnabled`.
  `sendWarningToAll(bail)` now calls `sendNetworkImage(devices, WARNING, disconnectAfterSend =
  bail, keepConnectionAll = !bail)`. `sendNetworkImage` parameter renamed from
  `disconnectOverride` to `disconnectAfterSend: Boolean = false`; `networkSendDisconnect =
  disconnectAfterSend`. Single-display Test image/Warning and **Test image to all** now always
  keep their connections open (can be stopped with **Stop casting** or per-row **Stop cast**);
  only **Warning to all (and bail)** detaches after sending. Existing detach logic, 5 s channel
  keep, status strings, and warning-to-all keep behavior are unchanged.
- **Checks:** 98 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 23 warnings.

**Verified (S7 edge, API 26, debug APK, Session 32; Basement TV only; Guest Room TV never
selected or cast to):**
- Network panel card listed Test image to all, Warning to all (and bail), Warning to all (keep
  connection), Stop all casts, Block all displays, Audit displays, with no Disconnect after
  sending button or leftover divider.
- Single **Test image** on Basement TV logged `test image png bytes=37320 targets=Basement TV`,
  reached `Cast: castv2 Basement TV status=PAUSED`, kept its connection (no `detach` or
  `disconnect after send` log), and bottom **Stop casting** ended it cleanly (`Cast: castv2
  stop all (1)`, `PageCast: test image stopped (stopped)`).
- Final APK installed and launched; app force-stopped; settings restored
  (`stay_on_while_plugged_in=0`, `user_rotation=0`, `accelerometer_rotation` unchanged 0);
  adb forward/reverse removed; `/sdcard/window.xml` and `/tmp/cta_*` removed; Emby pid 6477
  alive and phone port 8099 closed.

**Not verified:** **Warning to all (and bail)** was not run again after removal because it
sends the warning to every listed display and Guest Room TV is not allowed without one-time
permission; its detach path is unchanged and was verified on Chromecast in Sessions 24/30.
Per-display stop of a detached image was verified in Session 31 with the now-removed toggle;
after Session 32 only Warning to all (and bail) leaves a detached image.

## 2026-12-31 — Session 31: Per-display Stop cast and Block display

**User request:** add a Stop cast or Block display button to each device on the network panel;
Stop cast should only show while something is casting to that device.

**Built:**
- **Row UI (`item_network_device.xml`, `MainActivity`):** each display row has a second button
  row with **Block display** and **Stop cast** (icons `ic_block` and `ic_stop`). **Stop cast**
  is `GONE` unless the display is casting, and text changes to `Stopping…` while its stop runs.
  Row actions disable while a guard service is active or a stop is pending. New strings for
  labels, stop progress/results, and the per-display block confirmation.
- **Cast detection (`CastDeviceActivity` in `CastModels.kt`):** matches an active cast by
  protocol and device id/name; counts this app's CONNECTING/LOADING/PLAYING/PAUSED sessions or
  a successful read-only audit snapshot in playing/paused/loading/buffering/app. New
  `CastDeviceActivityTest` (3 tests). `MainActivity` polls `castManager.auditDevices` every
  4 s (`NETWORK_CAST_POLL_MS`) while the network panel is visible, stops on leaving the step,
  `onStop`, and `onDestroy`, refreshes on app active-cast changes, and re-renders rows only
  when `networkCastUiKey` changes.
- **Per-display stop:** `MainActivity.stopCastOnDevice` clears network-send tracking if that
  display is in it. An own cast calls new `CastManager.stopDevices` (new `CastV2Pool.stopDevices`
  and `DlnaBackend.stopDevices`, plus AirPlay disconnect when its active device matches); a
  cast from another sender uses one-shot `CastManager.stopOrBlockAll` with no block image.
  Status strings: `Stopping the cast on <name>…`, `Stopped the cast on <name>.`, `No active
  cast found on <name>.`, or `Could not stop the cast on <name>: <error>`. Logs `Cast: device
  stop requested <name> (<protocol>) own=true|false`, `Cast: device stop result <name>
  ok=... hadCast=...`, `Cast: castv2 stop devices (N)`, and `DLNA: stop devices (N)`.
- **Per-display block:** `MainActivity.confirmBlockDevice` / `runBlockDevice` ask
  `Block this display?` naming the display, clear network-send tracking if needed (stop
  PageCast only when that was the single target), stop that display's own cast only, and start
  `CastGuardService` in BLOCK mode for one destination. Guard state disables row/all-display
  actions, hides **Stop cast**, shows **Turn off block service**, and clears only that display
  when turned off. Logs `Cast: guard service start requested mode=block displays=1
  device=<name>` before the existing guard logs.
- **Checks:** 98 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 23 warnings.

**Verified (S7 edge, API 26, debug APK, Session 31; Basement TV only; Guest Room TV never
selected, cast to, or touched):**
- Idle network rows showed **Block display** and no **Stop cast** on both listed displays.
- Own cast: **Test image** on Basement TV showed **Stop cast** on the Basement TV row only.
  Tapping it logged `device stop requested Basement TV (GOOGLE_CAST) own=true`, `castv2 stop
  devices (1)`, `device stop result Basement TV ok=true hadCast=true`; the PageCast session
  ended (`test image stopped (stopped)`), UI showed `Stopped the cast on Basement TV.`, and
  **Stop cast** hid.
- Disconnected image: with **Disconnect after sending**, **Test image** on Basement TV detached
  (`castv2 detach (1) without stop`). The 4 s read-only check detected the receiver still
  showing the image and showed **Stop cast** on Basement TV only. Tapping it logged `own=false`,
  `CastV2: kill switch stop <ip> apps=1 cleared=true`, `device stop result Basement TV
  ok=true hadCast=true`; UI showed `Stopped the cast on
  Basement TV.` and **Stop cast** hid.
- Block display: the dialog (`Block this display?`, naming Basement TV) started a one-display
  guard service: `guard service start requested mode=block displays=1 device=Basement TV`,
  `guard service start mode=block displays=1`, `guard block image bytes=53106 gen=1`, `guard
  service active mode=block displays=1`, `guard block ... ready cleared=0 blocked=true`,
  `guard display ready Basement TV`. UI showed `Block service is on for 1 display(s). It
  replaces new casts with CAST BLOCKED until you turn it off.`, row buttons disabled,
  **Stop cast** hidden, and **Turn off block service**. Turning off logged `guard service
  stopped mode=block cleared=1 failed=0`; UI showed `Cast service is off.`, row buttons
  enabled, **Stop cast** hidden.
- Final APK installed and launched; app force-stopped; settings restored
  (`stay_on_while_plugged_in=0`, `user_rotation=0`, `accelerometer_rotation` unchanged 0);
  adb forward/reverse removed; `/sdcard/window.xml` and `/tmp/cta_*` removed; Emby pid 6477
  alive and phone port 8099 closed.

**Not verified:** per-display **Stop cast** on DLNA or AirPlay receivers (no DLNA renderer on
this network; AirPlay external casts are not detected); blocking one display while another
display keeps casting (Guest Room TV was not used); an external sender other than a
disconnected image left by this app; two-display per-device stop/block.

## 2026-12-31 — Session 30: Display name on test images

**User request:** show the device name in the test image so it is clear which display it is;
send the test image to all, find the display you want, and cast to that display.

**Built:**
- **`pagecast/TestImage.kt`:** `png(context, deviceName)` now draws a `Display` label and the
  target display's name (54 px medium white, shrinking to 26 px to fit, ellipsized with `…` if
  still too wide) between the logo and `Cast to All`; layout resized (190 px logo, label at
  316, name at 386, title at 478, subtitle at 522, hint at 596). `cleanDeviceName` collapses
  control characters and whitespace, caps at 80 chars, and uses `Unknown display` when blank.
  New strings `test_image_device_label` (`Display`) and `test_image_unknown_display`.
- **Per-display test images:** `MainActivity.sendNetworkImage` renders a PNG per target with
  each target's own name for `NetworkImageKind.TEST` (one `WarningImage` for warnings) and
  logs `png bytes=<comma list>`. Single-display test images and warnings still use
  `PageCastController.sendImage`; multi-display test images use new
  `PageCastController.sendImages(entries, title, mode)` with one `ImageCastChannel` per
  destination, per-display `CastMedia` URLs, and per-target channel/sent logs. Cleanup removes
  all channels (or delays all for `keepImageMs` send-and-disconnect).
- **Distinct media per destination:** `CastManager.castManyDistinct(entries)` groups protocols,
  logs `Cast: cast requested ... mime=image/png perDisplay=true`, stops protocols not listed,
  and calls new `CastV2Pool.castManyMedia` / `DlnaBackend.castManyMedia` (existing `castMany`
  delegates to them). Chromecast maps each device key to its own media for fresh and reused
  sessions; DLNA maps each renderer id to its own media; AirPlay still uses the first receiver.
- **Tests/checks:** new `TestImageTest` (whitespace/control cleanup, blank fallback, 80-char
  cap); 95 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 23 warnings.

**Verified (S7 edge, API 26, debug APK, Session 30; cast only to Basement TV; Guest Room TV
never selected or cast to):**
- Individual **Test image** on Basement TV: logs `PageCast: test image png bytes=37320
  targets=Basement TV`, requested, channel ready, sent gen=1, `Cast: cast requested displays=1
  ... mime=image/png`, `CastV2: load media ... image=true mime=image/png`, `Cast: castv2
  Basement TV status=PAUSED`; UI `Test image sent to Basement TV. Check the display.` +
  `Paused on Basement TV · Chromecast`. The PNG fetched from the proxy (via a temporary local
  debug log of the URL, removed before the final build) was 1280x720 and viewed: it shows
  `Display`, `Basement TV`, `Cast to All`, `Test image`, and the hint cleanly.
- Individual **Warning** on Basement TV after the shared-image refactor: `warning image png
  bytes=66348`, `PAUSED`; stopped cleanly.
- Final APK installed and launched; app force-stopped; settings restored
  (`stay_on_while_plugged_in=0`, `user_rotation=0`, `accelerometer_rotation` unchanged 0);
  adb forward/reverse removed; `/sdcard/window.xml` and `/tmp/cta_*` removed; Emby pid 6477
  alive and phone port 8099 closed.

**Not verified:** actual **Test image to all** sent to 2+ displays with different names (only
Basement TV is allowed without new permission; per-display channels and distinct-media casting
are code reviewed, not device-tested with two receivers); per-display images over AirPlay/DLNA;
TV screen viewed by eye (proxy PNG viewed instead); very long/odd names beyond unit tests and
ellipsize logic.

## 2026-12-31 — Session 29: Live phone camera + microphone source

**User request:** add the phone camera and microphone as a live video source for casting to one
or multiple displays.

**Built:**
- **New `camera/` package:** `CameraGeometry` (back rotation `sensor - display`, front
  `sensor + display`, normalized 0–359; aspect-fit `halfWidth`/`halfHeight`),
  `CameraRenderer` (EGL14 on `CameraShareGL`, OES `SurfaceTexture` from Camera2 at preview
  size, fixed 1280x720 output, paced 30 fps, rotation + optional front mirror + aspect-fit
  quad, `eglPresentationTimeANDROID`, logs `CameraShare`), `CameraShareController` (Camera2
  back preferred with front fallback; preview size closest to 1280x720; 30 fps AE range;
  `TEMPLATE_PREVIEW` + continuous-video AF when supported; existing `LiveEncoder` 1280x720 /
  30 fps / 3 Mbps / 1 s I-frame, `LiveSegmenter`, `LiveHlsChannel`; microphone through
  `AudioCapture(app, projection = null, logTag = "CameraShare")`; `CastManager.castMany` live
  HLS `application/x-mpegurl` title "Camera live"; display listener updates renderer
  transform live without restarting encoder/channel; 25 s watchdog and cleanup),
  `CameraShareService` (foreground `camera|microphone`, notification ID 4205/channel
  `casting`, title "Sharing camera", text "Camera live to <target>", Stop action, content
  intent opens MainActivity; API 30+ `CAMERA|MICROPHONE` type else 0; `START_NOT_STICKY`).
- **Live classes:** `LiveEncoder`, `LiveSegmenter`, `AudioCapture`, `AacEncoder` gained an
  optional `logTag` defaulting to `ScreenShare`; screen-share callers unchanged.
- **UI/manifest/resources:** `CastToAllApp.cameraShare`; SOURCE row `sourceCameraRow`
  ("Camera" / "Stream live video and microphone audio from this phone.") -> `CastTarget.CameraShare`
  -> CAST step selected card "Camera & microphone" + multi-select devices (tap displays,
  **Cast to N displays**; AirPlay one-display guard; Screen share stays single-tap);
  `CAMERA` + `RECORD_AUDIO` permission request (with `POST_NOTIFICATIONS` on API 33+ in the
  same request), status strings, `ic_camera`; manifest `CAMERA`,
  `FOREGROUND_SERVICE_CAMERA`, optional `android.hardware.camera.any` feature,
  `.camera.CameraShareService` (`camera|microphone`); Screen share/camera mutual running
  guards. New unit test `CameraGeometryTest`.
- **Checks:** 92 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 23 warnings.

**Verified (S7 edge, API 26, debug APK, Session 29; casts only to Basement TV; Guest Room TV
never received media or commands):**
- Home **Camera** row, selected **Camera & microphone** card, check marks and
  `Cast to 2 displays` / `Cast to 1 display` button verified; Guest Room TV was selected only
  to check the multi-select button text, then deselected before any cast. Camera permission
  dialog shown; both permissions granted (`CameraShare: camera permissions camera=true
  audio=true`; `RECORD_AUDIO` was already granted from earlier sessions).
- Cast to Basement TV: logs `CameraShare: camera share requested displays=1
  targets=Basement TV`, `encoder started 1280x720 bitrate=3000000 fps=30 repeatUs=33333`,
  `camera renderer started 1280x720 fps=30 preview=1280x720`, `audio capture started
  mode=microphone sampleRate=44100 channels=1 ...`, `camera opened id=0 facing=back
  sensor=90 rotation=90 preview=1280x720`, `camera share started url=...<token>...`, 2 s
  segments `frames=63..82 fps=31..41 audio=62..92 ... bytes=...`, `camera frames drawn=300`,
  and `Cast: castv2 Basement TV status=PLAYING`. Pause/resume logged `PAUSED` / `PLAYING`.
- Proxy HLS playlists/segments fetched directly over the LAN (raw token kept out of docs) and
  decoded with `ffprobe`/`ffmpeg`: H.264 1280x720 + AAC 44100 Hz mono; audio had nonzero RMS;
  decoded portrait frame showed the camera picture centered with pillarbox bars (~405 px
  wide at 1280x720).
- Live rotation: `user_rotation=1` logged `CameraShare: camera rotation=0 display=90
  sensor=90` and the decoded frame filled 1280 width; `user_rotation=0` restored `camera
  rotation=90 display=0 sensor=90`; stream URL/channel did not restart.
- Stop: in-app **Stop casting** and **STOP** in the **Sharing camera** notification both
  logged `camera share stopped (stopped)`, `audio capture stopped`, `camera renderer stopped
  frames=N`; CameraShareService and its notification were removed; CastKeepAliveService also
  ended.
- Front camera fallback: temporary preference-override build (reverted before final build and
  install) opened `id=1 facing=front sensor=270 rotation=270` and reached `status=PLAYING`.

**Findings / notes:**
- Rotation is handled by updating the renderer texture matrix and fit quad; the 1280x720
  encoder and live URL stay the same, so there is no screen-share-style stream restart or TV
  reload. Verified via decoded frame shape; front mirror direction and the TV screen itself
  were not viewed (camera pointed at a dark surface).
- Temporary debug logging of the raw stream URL was used only during local verification and
  removed; final code logs `AppLog.safeUrl` with `<token>` redaction only.
- Android 13+ notification permission is requested in the same `RequestMultiplePermissions`
  call as camera/microphone to avoid two concurrent permission activities; permission denial,
  background use in another app, and Android 10+ FGS type constants were not device-tested
  (phone is API 26).

**Not verified:** camera live over AirPlay/DLNA (no receiver on LAN); simultaneous camera cast
  to 2+ displays (Guest Room TV not permitted); TV picture/audio by eye (decoded TS only);
  front-camera mirroring by eye; permission denial UI; background casting in another app;
  Android 13+ combined permission flow; Android 10+ FGS types on hardware; long runs.

**Cleanup:** stopped cast and force-stopped debug app; restored
`stay_on_while_plugged_in=0` and `user_rotation=0` (`accelerometer_rotation` unchanged at 0);
removed adb forward/reverse and `/sdcard/window.xml`; deleted `/tmp/cta_*` and temporary local
DLNA test files/process (port 18090 closed); confirmed Emby pid 6477 alive and phone port 8099
closed.

## 2026-12-31 — Session 28: Display audit log + Sonos / audio-only casting support

**User request:** see and generate a log of what is displayed or cast on each display on the
network for whitehat work and security audits; also add audio-only streaming support, including
Sonos or other libraries if easy, noting Google audio cast may already be supported.

**Built:**
- **`cast/DisplayAudit.kt` (new):** `AuditFormat.cleanText` (ISO control characters to spaces,
  whitespace collapse, trim, length limit), `AuditFormat.safeUrl` (strip `?query`/`#fragment`,
  replace local proxy token path segments `/<token>/(proxy|local|art|wrap|wraps|live|img)` with
  `/<token>/`, bound to 140 chars), `DisplayAuditSnapshot` (`signature`, `summary`,
  `reportBlock`), private read-only `CastV2Audit` (TLS device auth `0A00`, CONNECT, receiver
  GET_STATUS; if Default Media Receiver `CC1AD845` is running, media GET_STATUS on its
  transport; maps playback state, title/artist, content type, URL; other apps show app name and
  status text; never sends STOP/LAUNCH/LOAD and never fetches media/artwork), and
  `castV2AuditSnapshot` helper.
- **Parsers/backends:** `CastV2KillSwitch.kt` parser gained app `displayName`/`statusText` and
  media `contentType`/`title`/`artist`; `DlnaDeviceInfo` gained `manufacturer`, `deviceType`,
  `isSonos`; `DlnaSoapParser.mediaTitle` reads `dc:title` from plain/escaped DIDL;
  `DlnaBackend.inspectDevice` (AVTransport GetTransportInfo + GetMediaInfo) and
  `DlnaInspectResult`; `CastManager.auditDevices` audits all discovered displays concurrently.
  AirPlay audit reports only this app's active cast, otherwise unavailable with a note.
- **UI:** new `Audit displays` button (`networkAuditButton`, `ic_log`) above the divider in the
  All displays card; new `dialog_display_audit.xml` with status, Pause watching/Watch displays
  button, selectable 11sp monospace text (CURRENT STATES + ACTIVITY LOG; max 300 events),
  Close and Save log. Polls immediately and every 4 s while open/foreground; `onStop` pauses
  polling and shows background status, `onStart` resumes if watching. Save log uses
  `ActivityResultContracts.CreateDocument("text/plain")` named
  `cast-audit-yyyyMMdd-HHmmss.txt`; logs AppLog module `Audit` (opened/changed/left/paused/
  watching/closed/saved bytes) and refuses to save before the first check completes.
- **Sonos / audio-only:** SSDP search adds `urn:schemas-upnp-org:device:ZonePlayer:1` and
  parses manufacturer/deviceType plus the embedded MediaRenderer AVTransport control URL inside
  the ZonePlayer description; Sonos detail is `Sonos · <model>`; casting/control/guard reuse
  DLNA. Google Cast audio-only devices reuse Default Media Receiver `CC1AD845`. No new dependency
  or Sonos account/cloud API (local UPnP only).
- **Security fix during review:** the first device-run saved report showed the local proxy
  token path in the audited URL. `AuditFormat.safeUrl` and `AppLog.safeUrl` now replace local
  proxy path tokens with `<token>`; unit tests cover both.

**Verified (S7 edge, API 26, debug APK, Session 28; casts Basement TV only; Guest Room TV
received only read-only audit status queries, no cast/stop/block/load):**
- 89 unit tests / 0 failures; `assembleDebug` OK; lint 0 errors / 23 warnings.
- Card screenshot shows Audit displays; dialog screenshot shows both displays Idle and initial
  activity lines; logs `Audit: display audit opened devices=2`, `Basement TV: Idle`, `Guest
  Room TV: Idle`.
- Direct audio test link `http://127.0.0.1:18080/media/audio.m4a` (test server + adb reverse)
  cast to Basement TV via local proxy: `Cast: cast requested displays=1 google=1 airplay=0
  dlna=0 mime=audio/mp4`, `CastV2: load media ... image=false mime=audio/mp4`, `Proxy: stream
  206 ... len=739599`, `Cast: castv2 Basement TV status=PLAYING` (audio-only casting still
  works). Audit showed `Basement TV: Playing · Default Media Receiver · "audio.m4a" ·
  audio/mp4 · http://<host>/<token>/proxy`; after the 90 s clip ended it logged `Basement TV
  changed: Idle · Default Media Receiver`.
- Pause/Watch: status and button changed; logs `display audit paused`, `display audit
  watching`. Save log opened DocumentsUI (`com.android.documentsui/.picker.PickActivity`),
  SAVE wrote `cast-audit-<stamp>.txt` (579 bytes) to Downloads; log `Audit: display
  audit log saved bytes=579`; file contents verified with header, CURRENT STATES, playing and
  Idle lines, and no `?` query. Close logged `display audit closed events=3`; stopping cast from
  the panel logged `Cast: castv2 stop all (1)` and `CastV2: stop requested <host>`.
- Test notes: `uiautomator dump` sometimes failed while casting and left the previous
  `/sdcard/window.xml` (delete before each dump). To return to the home screen while a cast keeps
  running in `CastKeepAliveService`, start the launcher intent with flags `0x10008000`
  (NEW_TASK|CLEAR_TASK); force-stopping would end the cast.

**Not verified:** real Sonos, DLNA renderer, or AirPlay receiver (none on test LAN; parser and
SOAP unit tests only); audio-only Google Cast speaker hardware; audit background pause/resume
UI on device; audit error/`left the network` branches on device; saving the redacted report was
covered by unit tests but not re-run on the device after the token-redaction change.

**Cleanup:** stopped cast and force-stopped debug app; restored `stay_on_while_plugged_in=0` and
`user_rotation=0`; removed adb reverse; deleted saved audit test file, `/sdcard/window.xml`, and
`/tmp/cta_*`; confirmed Emby pid 6477 alive and phone port 8099 closed.

## 2026-12-31 — Session 27: Running stop/block cast guard service

**User request:** make stop/block casting act as a running service that keeps blocking new cast
attempts on the displays and overrides any new cast attempt until the service fails or the
user turns it off; a defensive function against bad actors displaying bad content on
unsecured screens.

**Built:**
- **`cast/CastGuardService.kt` (new):** foreground service (`specialUse` type,
  `FOREGROUND_SERVICE_SPECIAL_USE` permission, manifest
  `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, `START_NOT_STICKY`) with modes STOP/BLOCK, phases
  IDLE/STARTING/RUNNING/STOPPING/STOPPED/FAILED and shared `CastGuardService.state`.
  Captures the display list at start (later displays are not added). Starts notification
  channel `cast_guard`, foreground notification 4203 (`Stopping new casts` / `Blocking casts`,
  starting/partial/on/stopping text, **Turn off** action), and failure notification 4204
  (`Cast service failed`). Holds a partial wake lock `CastToAll:guard` (lint-suppressed
  `WakelockTimeout`) while active and releases it on stop/fail/destroy. AirPlay targets fail
  with `error_kill_airplay_unsupported`; each display fails after 3 consecutive failures; when
  all displays fail (or setup/first-foreground fails) the service sets FAILED, removes the
  image channel/foreground/wake lock, posts 4204, and stops. Turn-off (in-app button or
  notification action) cancels guards (join up to 1.5 s), runs one-shot
  `stopOrBlockAll(clearTargets, null)` with an 8 s timeout, removes the image channel, sets
  STOPPED with any clear failures, removes foreground, and stops. Unexpected `onDestroy`
  marks FAILED.
- **`cast/CastV2Guard.kt` (new):** persistent TLS CASTV2 guard per Chromecast. Device auth +
  receiver CONNECT/GET_STATUS. STOP mode stops initial apps, waits 4 s for empty, then polls
  receiver status every 1.2 s (heartbeat 4 s), sending STOP for apps that appear (1.2 s retry)
  and logging `guard stop <host> override app=...`. BLOCK mode stops apps, launches Default
  Media Receiver (`CC1AD845`), CONNECTs to its transport, loads the blocked PNG
  (`image/png`, streamType `NONE`), waits up to 6 s for `PLAYING`/`PAUSED`, then monitors:
  wrong app -> STOP; missing app -> `reassert app=missing` + LAUNCH; new session -> CONNECT +
  LOAD (`new session; loading blocked image`); wrong contentId -> `override media`; IDLE /
  LOAD_FAILED / wrong media -> reload every 1.2 s; success -> `restored`. Reconnects on socket
  errors/CLOSE; 3 failed attempts throw `CastGuardException`.
- **`cast/CastV2KillSwitch.kt`:** added `CastV2ReceiverStatus.MediaEvent` and
  `mediaEvent(payload)` for MEDIA_STATUS/LOAD_FAILED/INVALID_REQUEST; an empty MEDIA_STATUS
  status array maps to IDLE/`NO_STATUS` so BLOCK reloads the image. The one-shot kill switch
  stays for turn-off clearing.
- **DLNA:** `DlnaBackend.guardOnce` + `DlnaGuardResult` poll AVTransport every 1.5 s through
  `CastManager.guardDlnaDevice`; `DlnaSoap.getMediaInfo` + `DlnaSoapParser.mediaUri` (with XML
  entity unescape). STOP mode stops active playback; BLOCK mode reasserts SetAVTransportURI +
  Play when content is inactive or different; missing GetMediaInfo or active transport with
  no CurrentURI counts as failure; 3 failures mark display failed. Added `DlnaSoapTest`
  `parsesCurrentUriFromMediaInfo` (82 -> 83 tests).
- **UI (`MainActivity.kt`, `activity_main.xml`, `strings.xml`):** `guardState` from the
  service flow; new contextual white `networkGuardOffButton` (`Turn off stop service` /
  `Turn off block service` / `Turning off cast service…`, black `ic_stop`) under the stop/block
  tiles; hidden unless active. All other network test/warning/stop/block/disconnect controls and
  per-device Test/Warning are disabled while active. Status shows starting, stop/block on,
  partial failed, turning off, off, off-with-clear-failure, and `Cast service failed: ...`.
  Confirmation dialogs now say `Start stop service?` / `Start block service?`; `runKillSwitch`
  starts `CastGuardService` instead of running one-shot commands; removed old kill result
  strings and 5 s image keep timer.
- **Manifest:** added `FOREGROUND_SERVICE_SPECIAL_USE` and `CastGuardService` declaration with
  special-use subtype property.

**Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug` -> BUILD SUCCESSFUL; 83
unit tests, 0 failures; lint 0 errors / 23 warnings (added `@SuppressLint("WakelockTimeout")`
for the intentional lifetime wake lock and changed a new `View.isVisible` usage so the warning
count stayed at baseline).

**Verified (S7 edge, API 26, debug APK, Session 27; Basement TV only, no Guest Room TV
commands):**
- UI: Check this network card screenshot/dump viewed (all buttons readable; guard off hidden
  initially); Stop all casts confirmation shows `Start stop service?` and block confirmation
  shows `Start block service?`; Cancel closes both. Controls and per-device buttons disabled
  while a service ran; white turn-off button visible with mode label; controls re-enabled after
  stop/fail. Foreground notification 4203 showed `Blocking casts` / `Stopping new casts` and
  the on-display text; failure notification 4204 showed `Cast service failed` with the reason.
- Failure path: direct `run-as` service start with only an unresolvable test target (no TV
  command possible) failed after 3 attempts; UI showed failure text, 4204 posted, 4203/service/
  wake lock removed.
- BLOCK mode on Basement TV (direct `run-as` start with only Basement TV extras; mDNS resolved):
  logs `guard block <ip> ready cleared=0 blocked=true`; proxy served 53106-byte blocked PNG;
  UI `Block service is on for 1 display(s). It replaces new casts with CAST BLOCKED until you
  turn it off.`; wake lock `CastToAll:guard` held. A second sender simulated with a separate
  CASTV2 TLS client on the PC: (1) a media LOAD with a modified contentId made the receiver
  report IDLE; guard reloaded the blocked image (`restored`) and probe confirmed original
  contentId `PAUSED`; (2) LAUNCH of Backdrop/YouTube made receiver apps empty; guard logged
  `reassert app=missing`, relaunched Default Media Receiver, reloaded the blocked image
  (`restored`), and probe ended with `CC1AD845` + original contentId. Turning off via the white
  button: `guard turn off requested from screen`, `guard service turn off requested mode=block`,
  `kill switch stop <ip> apps=1 cleared=true`, `Proxy: image channel removed`, `guard service
  stopped mode=block cleared=1 failed=0`; UI `Cast service is off.`; service/notification/wake
  lock gone.
- STOP mode on Basement TV (direct `run-as` start with only Basement TV extras):
  `guard stop <ip> ready cleared=0`; UI `Stop service is on for 1 display(s). It stops new
  casts until you turn it off.` A second sender LAUNCH of `CC1AD845` briefly showed receiver
  apps `[CC1AD845]`; guard logged `guard stop <ip> override app=CC1AD845 apps=1`; receiver apps
  became empty ~0.3 s later; final probe apps empty. Turning off via button: `kill switch stop
  <ip> apps=0`, `guard service stopped mode=stop cleared=1 failed=0`, UI `Cast service is
  off.`; service/notification/wake lock gone.
- No Guest Room TV commands; only Basement TV was targeted. Temp scripts/dumps/screenshots
  removed.

**Not verified:** notification **Turn off** action tap (same `ACTION_TURN_OFF` service path as
in-app button, which was tested); DLNA guard on a real renderer (none on LAN); AirPlay guard
failure on real AirPlay hardware; BLOCK mode's wrong-app STOP branch (test TV cancelled/closed
app launches before guard saw the app; it reasserted Default Media Receiver and restored the
blocked image); long screen-off/Doze runs; Android 14+ `specialUse` behavior; multiple displays
at once; partial-failure UI with mixed real displays; new displays after start (not added).

**Cleanup:** restored `stay_on_while_plugged_in=0`, `user_rotation=0`; no `adb reverse`; app
force-stopped; `/tmp/cta_*` and `/sdcard/window.xml` removed; Emby pid 6477 alive; phone port
8099 closed.

## 2026-12-31 — Session 26: Warning to all (and bail) / (keep connection) + stop broadcast

**User request:** offer two warning-to-all options: **send warning message to all (and
bail)** and **send warning message to all (keep connection)**; with the second, offer an
option to stop the broadcast to all displays.

**Built:**
- **Action card (`activity_main.xml`):** replaced `networkWarningAllButton` with two
  full-width outlined textStart buttons using `ic_warning`: `networkWarningAllBailButton`
  (`Warning to all (and bail)`) and `networkWarningAllKeepButton` (`Warning to all (keep
  connection)`). `networkTestAllButton` became a full-width textStart outlined button
  (`ic_image`). Added `networkStopBroadcastButton` (`Stop broadcast to all displays`, white
  `Primary.Small` with black `ic_stop`, initially `gone`) under the keep button.
  `networkStopAllButton`/`networkBlockAllButton` stay as the icon-top tile row; divider and
  `networkDisconnectButton` unchanged.
- **MainActivity:** new `networkSendKeepAll` state. `sendWarningToAll(bail)` sets
  `networkDisconnectSelected = bail`, restyles the toggle, and calls
  `sendNetworkImage(devices, WARNING, disconnectOverride = bail, keepConnectionAll = !bail)`.
  Toggle therefore mirrors the last warning-to-all choice and still governs Test image to
  all and single-display sends. `sendNetworkImage` accepts `disconnectOverride` and
  `keepConnectionAll`, checks the mode in the coroutine guard, and logs keep/disconnect
  requests. `updateNetworkActionButtons` shows `networkStopBroadcastButton` only while
  `networkSendKeepAll && networkSendKind != null` (disabled during the kill switch).
  `clearNetworkSend` resets `networkSendKeepAll` and refreshes the buttons.
- **Status / stop:** keep-all success shows `network_warning_kept` / `_many` ("Warning image
  sent to N display(s). Connections are kept open. Tap Stop broadcast to all displays when
  done."); partial/failed sends use the existing results. `stopKeptWarningBroadcast()` logs
  `PageCast: warning image stop kept broadcast displays=N`, stops `pageCast` first so
  `handlePageCastEnded` sets `network_warning_kept_stopped` ("Stopped the warning broadcast
  on all displays.") and clears state, then calls `castManager.stop()`. If `pageCast` is not
  running it still stops casts and sets the cleared/stopped status. Bottom Stop casting also
  ends the kept warning through the page-cast watchdog and shows the same stopped message.
  `runKillSwitch` clears the send and hides the stop button.
- **Strings:** removed `network_warning_all`; added `network_warning_all_bail`,
  `network_warning_all_keep`, `network_stop_broadcast_all`, `network_warning_kept`,
  `network_warning_kept_many`, `network_warning_kept_stopped`.

**Verified (S7 edge, debug APK):**
- Card screenshot viewed: `ALL DISPLAYS`, Test image to all, Warning to all (and bail),
  Warning to all (keep connection), Stop all casts, Block all displays, Disconnect after
  sending all readable, single line, not clipped; Stop broadcast to all displays hidden
  initially. Device list showed 2 displays (Basement TV, Guest Room TV).
- A Basement-TV-only Warning tap (plus one rescan retry) was attempted for a safe regression
  check. Both failed before connecting with `Warning image failed on Basement TV: Could not
  find Basement TV on this network...`; logcat showed `CastV2: mDNS resolve failed <service>
  code=3` for both Chromecast services and `no mDNS address for Basement TV` (Android NSD
  resolve failure). Error-panel stop logged `Cast: castv2 stop all (1)`, clearing the failed
  Basement TV session only. No image loaded; Guest Room TV got no command. The warning-to-all
  buttons and Stop broadcast button were not tapped because they target every listed display
  and Session 26 had no Guest Room TV permission.
- **Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug` -> BUILD SUCCESSFUL; 82
  tests, 0 failures; lint 0 errors / 23 warnings (`TooManyViews` remains).

**Not verified:** runtime behavior of Warning to all (and bail), Warning to all (keep
connection), and Stop broadcast to all displays on real TVs; kept confirmation/stopped status
on screen; AirPlay/DLNA paths; other screen densities/font scales. A future device test of the
all-to buttons needs the user's one-time permission to include Guest Room TV; the LAN mDNS
resolve failure also needs to clear first.

**Cleanup:** restored `stay_on_while_plugged_in=0` and `user_rotation=0`; no `adb reverse`
added; app force-stopped; temp screenshots/dumps removed; Emby pid 6477 alive; port 8099 not
started. No TV received a cast or stop command.

## 2026-12-31 — Session 25: All-displays action card, icons, Video/Audio intent split

**User request:** (1) Move the action-to-all buttons to the top of Check this network and give
them their own card. (2) Add more icons to the app so each function is easier to see. (3)
Separate video and audio into separate options, and make the user's intent filter what the
app looks for and grabs from pages and files.

**Findings before coding:** the start screen had one **Video or audio** row opening the stream
sniffer with no filter; `SnifferEngine` passed every `MediaUrlMatcher.detect` hit to the list
and auto-play only ran `<video>` elements; text/plain shares opened `Choose a video`; the
all-display and emergency buttons sat below the device list in Check this network; source rows
had text only and candidate cards showed an icon only for audio.

**Built:**
- **Icons:** 14 new white vector drawables (`ic_video`, `ic_page`, `ic_slides`, `ic_file`,
  `ic_screen_share`, `ic_network`, `ic_image`, `ic_link_off`, `ic_block`, `ic_refresh`,
  `ic_stream`, `ic_proxy`, `ic_direct`, `ic_open_external`) plus existing `ic_audio`,
  `ic_warning`, `ic_stop`. `item_source_row.xml` now has a 36dp `sourceIcon` in an outlined
  circle; `addSourceRow` takes an icon and the seven source rows use them. Network device
  Test image/Warning buttons, Scan again, cast options Proxy/Direct/Open, the action card
  buttons, and candidate cards (all kinds: HLS/DASH stream icon, Video, Audio) show icons.
  `styleToggle` also updates `iconTint` so the toggle icon flips white/black.
- **Action card:** new `networkActionsCard` (`bg_card`) directly under the network summary,
  visible when displays are found. Label `ALL DISPLAYS`; 2x2 equal-width icon-top tiles
  (`iconGravity=top`, 18dp icon, 4dp padding, `minHeight=64dp`) for `networkTestAllButton`,
  `networkWarningAllButton`, `networkStopAllButton`, `networkBlockAllButton`; 1dp divider;
  full-width `networkDisconnectButton` (ic_link_off). `networkTestStatus` moved under the card,
  then scan status, device list, and `networkRescanButton` (ic_refresh). Removed
  `networkAllRow` and `networkEmergencyRow`; `renderNetworkDevices` toggles the card.
- **Video/Audio intent:** `MediaIntent` (ANY, VIDEO, AUDIO) and
  `MediaUrlMatcher.matchesIntent` in `util/MediaTypes.kt`: VIDEO accepts video files and
  HLS/DASH, AUDIO accepts audio files only, ANY accepts all (shared links). `SnifferEngine`
  adds `setIntent`, filters requests before dedupe/headers/logs, logs `intent=`, and auto-plays
  matching elements (`video` / `audio` / both; Audio selectors skip video-specific players).
  Start screen now has **Video** and **Audio** rows (replace `sourceStreamRow` with
  `sourceVideoRow`/`sourceAudioRow`); both clear candidates and open the stream step with
  their intent. `showWebStep(share, mode, intent)` sets the title, URL hint, streams label
  (`VIDEO STREAMS` / `AUDIO FILES` / `STREAMS`) and empty message; Back from Cast keeps the
  intent. Direct links of the wrong kind are rejected with a hint (`This link is not an audio
  file...` / `This link is not a video stream...`; log `Ingress: stream rejected kind=...
  intent=...`). `addCandidate` re-checks the intent. Share intents use `mediaIntentForMime`
  and `openSharedUrl`: explicit video/audio/HLS/DASH MIME narrows; text/plain stays ANY and
  shows `Choose video or audio` with all kinds. Shared page step is shown before `openUrl` so
  the first requests already use the right filter. New/removed strings and empty/hint/status
  strings updated.
- **Unit test:** `MediaUrlMatcherTest.intentFiltersAudioAndVideoStreams` covers VIDEO, AUDIO
  and ANY matching.

**Verified (S7 edge):**
- Start screen screenshot: circular icons on Video, Audio, Whole web page, Slides or PDF,
  Local file, Share screen, and Check this network; Video and Audio are separate rows with
  their own descriptions; URLs/labels update per intent (viewed `Audio` and `Video` screens).
- First network card build clipped the half-width textStart labels ("Test image to" and
  "Block all"); switched the four tile buttons to icon-top 64dp tiles. New screenshot shows
  `ALL DISPLAYS`, all four full labels with icons, `Disconnect after sending`, and the device
  rows below. Tapped Stop all casts: confirmation dialog (`Stop all casts?`, 2 displays)
  opened and was Cancelled; no TV commands were sent.
- Against `testpages` (localhost through `adb reverse`) on `/pages/multi.html`:
  - **Audio** intent: `AUDIO FILES`, `1 found`, only `audio.m4a` (Audio icon); no MP4/HLS.
    Status `1 audio file(s) detected...`.
  - **Video** intent: `VIDEO STREAMS`, `3 found`: `master.m3u8` (HLS), `sample.mp4` (Video),
    `index.m3u8` (HLS variant). No `audio.m4a`. Status `3 video stream(s) detected...`.
  - **Shared text/plain** page link: title `Choose video or audio`, `STREAMS`, 4 found
    (`sample.mp4`, `master.m3u8`, `audio.m4a`, `index.m3u8`).
  - **Mismatch** via ACTION_VIEW: `sample.mp4` with `audio/mp4` -> source screen + `This link
    is not an audio file. Go back and choose Video, or paste a page link.`; `audio.m4a` with
    `video/mp4` -> `This link is not a video stream. Go back and choose Audio, or paste a
    page link.`
- **Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug` -> BUILD SUCCESSFUL; 82
  unit tests pass; lint 0 errors / 23 warnings (new status strings use `%1$s` counts to avoid
  extra PluralsCandidate warnings; `TooManyViews` remains).
- **Cleanup:** test server stopped, `adb reverse tcp:8099` removed, app force-stopped, settings
  `stay_on_while_plugged_in=0`, `user_rotation=0`, temp screenshots/dumps removed, Emby
  untouched. No TVs were cast to and Guest Room TV received no commands.

**Not verified:** audio-only HLS under Audio (excluded because `.m3u8` counts as video; use
Video or a shared link); click-to-play audio pages; other screen densities/font scales for
the new icon rows and card; casting paths (no cast code changed).

## 2026-12-31 — Session 24: Send-and-disconnect + all-display stop/block kill switch

**User request:** (1) For warning messages cast to all available devices, add a cast-and-bail
option so the phone is not maintaining connections, and ask whether the image disappears if
the connection drops or goes silent; useful if the phone leaves the network while property
management audits displays for hours/days. (2) Add an all-display kill switch to stop casts
from a bad actor on every screen on the network, optionally overriding them with an image
that says the prior content is blocked while system admins regain control and recommending
turning off the display until the admin secures the device.

**Findings before coding:**
- Current image casts keep one direct CASTV2 TLS socket per Chromecast with 1 s media-status
  polling and 5 s heartbeats; `CastV2Client.stopAndClose()` sends media + receiver STOP, while
  `close()` closes the socket without STOP. Image URL is served by the phone proxy.
- Probe test: cast warning to Basement TV, force-stop the app (socket drops without STOP),
  receiver stayed Default Media Receiver `PAUSED` with the image contentId after 5 s and 35 s.
  Image disappeared only when explicitly stopped; keeping the phone connected is not needed
  for the receiver to keep the loaded image.
- Probe test: a fresh CASTV2 connection with receiver `STOP` (`sessionId` from
  RECEIVER_STATUS) cleared the running Default Media Receiver app; basis for all-display stop.
- First send-and-disconnect test showed the receiver's second image fetch hitting 404 because
  the channel was removed immediately when `PAUSED` arrived; fixed by keeping the image channel
  served for 5 s after detach/block completion.

**Built:**
- **`Dialogs/layout/strings`:** Check this network adds `Disconnect after sending` toggle
  (`networkDisconnectButton`, toggled with `styleToggle`), `Stop all casts`
  (`networkStopAllButton`) and `Block all displays` (`networkBlockAllButton`) in a new
  `networkEmergencyRow`; hidden when no displays. Stop/Block show AlertDialog confirmations with
  the display count. New strings for toggles, dialogs, running/done/partial/failure messages,
  blocked image text, display errors, and AirPlay-unsupported message.
- **`cast/CastV2KillSwitch.kt`:** one-shot CASTV2 client: TLS + device-auth challenge, CONNECT,
  GET_STATUS, receiver STOP for all running app sessions, optional LAUNCH of Default Media
  Receiver CC1AD845, CONNECT transport, media LOAD (`image/png`, `streamType=NONE`), wait for
  `PLAYING`/`PAUSED`, then close socket without STOP. `CastV2ReceiverStatus.apps()` parses
  status payloads. Logs host, app count, blocked/cleared only.
- **`pagecast/BlockedImage.kt`:** 1280x720 PNG (53,106 bytes): outer frame, outlined box with
  warning icon and `CAST BLOCKED`, three paragraphs (previous content stopped/blocked while the
  system administrator regains control of the network and devices; do not restart the previous
  cast; turn off or unplug this display until the administrator can secure the device).
- **`CastV2Pool.detach(devices)`:** removes sessions and calls `client.close()` (no STOP); logs
  `Cast: castv2 detach (N) without stop`. **`DlnaBackend.stopOrBlockDevice` + `detachAll`:**
  one-shot SOAP GetTransportInfo/Stop/SetAVTransportURI/Play; detach clears sessions/polls
  without Stop; `DlnaStopResult`. **`CastManager.detach(destinations)`** (returns false if
  AirPlay kept) and **`CastManager.stopOrBlockAll(destinations, blockMedia)`** parallel per
  target on IO with `DisplayStopResult`; AirPlay reported unsupported; Chromecast resolved via
  `CastV2Discovery.find`.
- **`MainActivity`:** `networkDisconnectSelected` captured per send; when all network-image
  targets settle, calls `castManager.detach`, sets `networkSendDetached`/`networkSendAirplayKept`,
  suppresses generic cast-stopped status, ends page cast with `stop(keepImageMs=5000)` and shows
  disconnected status messages. `runKillSwitch` clears local page/cast state, renders blocked
  PNG, starts proxy + image channel, runs `stopOrBlockAll`, reports ok/partial/failure text and
  schedules channel removal after 5 s; buttons disabled while `networkKillRunning`.
- **`PageCastController.stop(keepImageMs = 0)`:** delays `removeImageChannel` via `app.appScope`
  for send-and-disconnect/block so receivers finish their second fetch (verified both image
  requests served 200 before removal).

**Verified (S7 edge):**
- Basement TV only (routine rule), warning + `Disconnect after sending`: `warning image sent
  gen=1 bytes=66348`, image served twice, `PAUSED`, `warning image send-and-disconnect
  confirmed=1 failed=0 airplayKept=false`, `castv2 detach (1) without stop`, channel removed
  5 s later, UI `Sent to Basement TV and disconnected. The image stays on screen until replaced
  or restarted.`; probe showed Default Media Receiver PAUSED with image contentId after detach.
- Stop all casts (one-time user permission for both TVs for this test round): request displays=2;
  `kill switch stop <ip> apps=1 cleared=true` (Basement TV), `kill switch stop <ip> apps=0`
  (Guest Room TV), `done mode=stop ok=2 failed=0`; probes on both TVs apps empty. UI `Stopped
  active casts on 1 display(s).` (wording fixed after test).
- Block all displays (same permitted round): `kill switch block image bytes=53106 gen=1`;
  image served twice on each TV (4 x 53,106 bytes); `kill switch block <ip> apps=0
  blocked=true` on both TVs; `done mode=block ok=2 failed=0`; both probes PAUSED with contentId
  of the blocked PNG; fetched/processed PNG viewed: frame, warning icon + CAST BLOCKED, three
  paragraphs, no clipping; channel removed after 5 s.
- Force-stopped the app and re-probed 5 s later: both TVs still PAUSED with the blocked
  contentId (image persists without sender). Relaunched final APK and ran Stop all casts:
  both `apps=1 cleared=true`, `done mode=stop ok=2 failed=0`, probes empty, UI `Stopped active
  casts on 2 display(s).`; second Stop all casts logged `apps=0` on both and showed `No active
  casts were found on 2 display(s).`
- **Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug` -> BUILD SUCCESSFUL; 81
  unit tests pass; lint 0 errors / 23 warnings (new `TooManyViews` warning for layout >80
  views). Debug APK installed.
- **Cleanup:** app force-stopped, `stay_on_while_plugged_in=0`, `user_rotation=0`, no `adb
  reverse` entries (remove reported not found since none were active), temp probe/capture files
  removed, Emby pid 6477 still running. Guest Room TV commands were sent only during the
  user-approved test round; TVs left with apps empty/stopped.

**Not verified:** AirPlay stop/block/detach (not supported; reported failure; send-and-disconnect
keeps AirPlay connected and says so); DLNA stop/block on a real renderer; custom Chromecast
receiver apps (YouTube/Netflix) stopped via receiver STOP (only Default Media Receiver tested);
phone physically off-network for hours/days (simulated with detach, force-stop, and receiver
probes; receiver restart/reload after the 5 s image window would 404); TV picture by eye
(webcam frames were black; receiver status/contentId and fetched PNG used).

## 2026-12-31 — Session 23: Source favicon/social logo artwork for web audio

**User request:** when casting an audio stream from a web source, grab the favicon or social
logo for that web source parent and show it on the display instead of the headphones logo.

**Built:**
- **`util/PageIcons.kt`:** pure HTML parser for icon and social image URLs, resolved against
the page/base URL. Order: `apple-touch-icon*` (180 default), then `icon`/`shortcut icon`
largest `sizes` first (32 default; `any` = 512), then `og:image`, `og:image:url`,
`og:image:secure_url`, `twitter:image`, `twitter:image:src`. Skips `mask-icon`, SVG types/.
svg paths, `data:`/`blob:`/`javascript:` and invalid hosts; decodes common `&amp;` entities;
dedupes while keeping priority order. `PageIconsTest` (3 tests) covers ordering, relative and
protocol-relative resolution, skips and dedupe.
- **`util/SourceArtwork.kt`:** non-local audio/HLS source = `pageUrl` else stream URL. Fetches
page HTML (OkHttp; 2 s connect / 3 s read / 5 s call timeout; skips image/audio/video
content types), collects icons then origin `/favicon.ico` (plus stream-origin `/favicon.ico`
if different), tries up to 6 candidates. Decodes PNG/JPEG/WebP with BitmapFactory
(downsampled to <=512 px) and a minimal ICO decoder (PNG entries + uncompressed 32/24/8-bit
BMP DIB); rejects images under 16 px. Renders a 640x640 PNG on black: 440 px logo area, or a
white rounded 460 px tile with 348 px logo area when the icon is dark or mostly transparent.
Caches up to 12 PNGs by source URL. Logs `Cast: source artwork <host> <w>x<h> from <host>
bytes=N` or `source artwork none for <host>` (host/dimensions/bytes only, never URLs).
- **`LocalHttpProxy`:** `putArtwork(png)` stores up to 16 PNGs under a random 16-hex id;
`artworkPng(id)` reads it; `/<token>/art/<id>` serves PNG (404 unknown; log
`served source artwork id=.. len=..`); `Session.artUrl(id)`. `proxyUrl(target, artworkId)`
adds `&art=<id>`; `wrapUrl`/`wrapSegmentUrl` add `&a=<id>`; `handleProxy`/`tryWrapPlaylist`/
`handleWrapPlaylist`/`handleWrappedSegment`/`buildWrappedSegment` pass the artwork id through;
wrap cache keys are `<artworkId>|<segUrl>`; wrapped segment log adds `icon=source|headphones`.
- **`IconVideo`:** `yuv420(context, artworkId, artworkPng)` / `encodeFrames(context, count,
artworkId, artworkPng)` use a centered 640x640 decoded artwork frame when an id+PNG exist,
else the existing 360 px headphones frame; custom YUV cached (up to 6) and frame sets keyed by
`<artworkId>:<count>` (up to 8).
- **Models/receivers/MainActivity:** `CastMedia.artworkId`; `AirPlayBackend` uses
`app.localHttpProxy.artworkPng(media.artworkId)` before `AudioArtwork.png(app)`;
`MainActivity.resolveForCast` resolves artwork via `sourceArtworkId(candidate)` and picks
`session.artUrl(id)` or `session.artworkUrl` (`artworkUrlFor`). Local audio keeps headphones;
`/art` stays the headphones fallback.
- **Test fixtures:** generated `testpages/site/favicon.png` (96x96 orange rounded-square test
logo with white ring/dot) and `favicon.ico` (32x32 32bpp BMP-style ICO); server routes
`/favicon.png` and `/favicon.ico`; `audio.html` and `audio-hls.html` link `/favicon.png` and
mention the expected logo.

**Verified (S7 edge, Basement TV only):**
- `audio.html` -> audio.m4a via Proxy: `Cast: source artwork 127.0.0.1 96x96 from 127.0.0.1
bytes=31129`; CHROMECAST load media; `Proxy: served source artwork id=... len=31129` twice;
`Basement TV status=PLAYING`. Fetched the 640x640 PNG and viewed it: orange logo centered on
black (no headphones); stop clean (`castv2 stop all (1)`).
- `audio-hls.html` -> index.m3u8 via Proxy: source artwork 96x96 found; wrapped segments
`icon=source` (86-87 audio frames, 10-11 video frames per ~2 s), PLAYING. Fetched the
rewritten playlist and first wrapped segment from the proxy, extracted a video frame with
ffmpeg and viewed it: orange logo centered on black 1280x720.
- Direct link to `audio.m4a` on the test server (no page icon link): origin `/favicon.ico`
was decoded -> `Cast: source artwork 127.0.0.1 32x32 from 127.0.0.1 bytes=45296`; PNG viewed
(upscaled 32 px ICO logo on black with slight pixelation); served twice; PLAYING.
- Direct link to `audio.m4a` on a temporary second server without a favicon: `Cast: source
artwork none for 127.0.0.1`; `Proxy: served audio artwork len=10403` twice (headphones
fallback); PLAYING.
- **Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug` -> BUILD SUCCESSFUL; 81
unit tests (3 new `PageIconsTest`) pass; lint 0 errors / 22 warnings (2 new `UseKtx`
warnings). Debug APK installed on S7 edge.
- **Cleanup:** cast stopped, app force-stopped, `stay_on_while_plugged_in=0`, `user_rotation=0`,
no `adb reverse` entries, temporary servers stopped and `/tmp` files removed; Emby server
pid 6477 still running. (Note: stay_on read 3 before this session's cleanup and was set to 0
per the cleanup rule.)

**Not verified:** AirPlay/DLNA display of source artwork (no receivers); white tile behind a
dark/transparent logo on a TV (only an opaque light logo was tested); a local audio-file cast
on the phone after this change (the same headphones fallback route was tested via the
no-favicon direct link); `og:image`/`twitter:image` fetched from a live page (parser unit test
only); TV screen not photographed (served PNGs and decoded HLS frame viewed; Chromecast fetched
the artwork twice and reported PLAYING).

## 2026-12-31 — Session 22: Warning footer removed + quick startup network check

**User request:** remove the "Cast to All" name from the warning message image; on app open
run a quick network check and, if no castable devices are found, simply show a message that no
castable displays are found on this network.

**Built:**
- **Warning image (`pagecast/WarningImage.kt`):** removed the small gray `Cast to All` footer
  (`footer` Paint + `drawText`). The PNG is still 1280x720 with the outer frame, outlined box
  with exclamation icon + `WARNING`, and the four warning paragraphs naming the current Wi-Fi
  network; it is now 66,348 bytes (was 68,052).
- **Startup network check (`MainActivity`):** `freshLaunch = savedInstanceState == null`;
  `onStart()` starts discovery as before and, once on a fresh launch, calls
  `startStartupNetworkCheck()`. It polls `discoveryUi.devices` every 200 ms for up to 4 s
  (`STARTUP_NETWORK_CHECK_MS = 4000`, `STARTUP_NETWORK_POLL_MS = 200`). If no display is found
  in time, while still on `WizardStep.SOURCE` with a blank status line and no active cast, it
  sets the global status line to new string `status_no_cast_displays` = `No castable displays
  found on this network.` and logs `Cast: startup network check: no castable displays`. Starts
  log `Cast: startup network check`. If devices appear later, the discovery collector clears
  that exact message. The pending job is cancelled on `onStop()` (and can run again on the
  next `onStart()` of the same launch); share/VIEW launches and rotation recreates do not show
  it, and no layout change was needed (uses `statusText`, 79 views).

**Verified:**
- **Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug` -> BUILD SUCCESSFUL; 78
  tests pass; lint 0 errors / 20 warnings; APK installed on the S7 edge.
- **S7 edge (Basement TV only, routine rule):** fresh launch with both Chromecasts on the LAN
  logged `Cast: startup network check` and, after 6 s, the UI dump had no no-device message
  (devices were found; Cast SDK route discovery satisfied the check before the mDNS scan
  logged both Chromecasts at ~8 s). Opened `Check this network`, tapped **Warning** on
  Basement TV only: `warning image png bytes=66348`, requested, channel ready, `sent gen=1
  bytes=66348`, CASTV2 connect/auth/launch/load, image served twice, `status=PAUSED`, UI
  `Warning image sent to Basement TV. Check the display.`, panel `Warning image` / `Paused on
  Basement TV · Chromecast`. Fetched the served PNG from the PC and viewed it: outer frame,
  warning box, icon, `WARNING`, all four paragraphs with the current network name, and no
  `Cast to All` footer. Stop -> `castv2 stop all (1)`, `warning image stopped (stopped)`,
  channel removed.
- **No-display branch on `handheld-phone` emulator (no cast displays):** fresh launch showed
  `Cast: startup network check`; UI dump showed `No castable displays found on this network.`
  in the status line above `What do you want to cast?`. Emulator was shut down afterwards.
- **Cleanup:** S7 app force-stopped, `stay_on_while_plugged_in` -> 0, `user_rotation` -> 0,
  `/sdcard/ui.xml` removed, temp PNG/XML files removed, Emby pid 6477 alive; emulator killed;
  no Guest Room TV cast in this session.

**Unverified:** a real phone on a network with zero castable displays (the emulator was used
because the test phone's LAN has two Chromecasts); clearing the message when a display appears
after the 4 s timeout (code path only); warning image sent to several displays after the
footer removal (single Basement TV checked).

## 2026-12-31 — Session 21: Two-display test round (test image, test video, test audio)

**User permission:** for this one test round only, casting to both Basement TV and Guest Room
TV was allowed for the test image, a test video and a test audio stream. Routine tests remain
Basement TV only.

**Tested on S7 edge API 26 + both Chromecasts (camera off; logs, UI dump/screenshot):**
- **Test image to both:** Check this network -> `Test image to all` -> logs `test image png
  bytes=30080 targets=2 displays: Basement TV, Guest Room TV`, `cast requested displays=2
  google=2 ... mime=image/png`, two `castv2 connect` lines, both auth accepted, both launched
  Default Media Receiver (Guest Room TV had one automatic LAUNCH retry), both loaded the same
  `/img/.../1.png`, image served 4 times (twice per TV), `castv2 Basement TV status=PAUSED` and
  `castv2 Guest Room TV status=PAUSED`; UI `Test image sent to 2 displays. Check the
  displays.`, panel `Test image` / `Paused on 2 displays`. Stop -> `castv2 stop all (2)`,
  stop requested both, `test image stopped (stopped)`, image channel removed.
- **Test video to both (`sample.mp4` direct link via CAST list):** selected both rows -> check
  marks, `Cast to 2 displays` -> `cast requested displays=2 google=2 ... mime=video/mp4`, both
  connected/launched/loaded, proxy `stream 206 ... sample.mp4 len=1553874` twice, both
  `status=PLAYING`. Screenshot after the clip ended showed `Connected to 2 displays`,
  0:00/0:30. A second run: both PLAYING -> pause button -> both `status=PAUSED` (same second)
  -> play button -> both `status=PLAYING` -> Stop -> `castv2 stop all (2)` and stop requested
  both.
- **Test audio to both (`audio.m4a` direct link via CAST list):** selected both -> `Cast to 2
  displays` -> both connected/launched/loaded (`mime=audio/mp4`), both `PLAYING`, proxy
  `served audio artwork len=10403` 4 times (twice per TV) and `stream 206 ... audio.m4a`
  twice; screenshot showed both rows `Casting: audio.m4a` and panel `audio.m4a` / `Playing on
  2 displays`, 0:23/1:30. Pause -> both `PAUSED`, play -> both `PLAYING`, Stop -> `castv2 stop
  all (2)` + stop requested both.
- **Fix found during the round:** right after stopping the video on both displays, a late
  `RECEIVER_STATUS` with no app arrived during the 200 ms stop flush and `CastV2Client` sent
  `LAUNCH Default Media Receiver` on Guest Room TV after stop. `handleMessage` now ignores all
  frames once `closed` is true and `launchDefaultReceiver` also checks `closed`; after the
  rebuild/reinstall the audio stop showed only `castv2 stop all (2)` and stop requested lines
  (no stray LAUNCH).
- **Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug` -> BUILD SUCCESSFUL; 78
  tests pass; lint 0 errors / 20 warnings; APK reinstalled.
- **Cleanup:** app force-stopped, test server stopped (port 8099 closed), `adb reverse` removed,
  `stay_on_while_plugged_in` -> 0, `user_rotation` -> 0, `/sdcard/ui.xml` and `/tmp` test files
  removed; Emby pid 6477 alive; 0 app services, 0 active app notifications. Target permission
  for Guest Room TV applied to this round only; back to Basement TV only.

**Not verified in this round:** DLNA multi-renderer and AirPlay (no receivers); warning image
to both displays (not in the allowed test list); TV picture by eye (camera off).

## 2026-12-31 — Session 20: Warning image + multi-display casting

**User request:** (1) add a warning message image that can be sent to castable displays: an
outlined warning box with an exclamation icon and the warning text naming the Wi-Fi network
("This display can be broadcast to from [network] by anyone connected to it. This means
malicious actors could display violent or graphic images or videos on these screens without
your consent. Send a picture of this message to the system admin or property manager and
advise them to secure these devices in settings immediately. We recommend unplugging the device
until such updates are done."); (2) add casting to multiple displays at once (sync not required)
for presenting across screens or whole-house music, and extend **Check this network** so test
and warning images can be sent to all displays.

**Built:**
- **Warning image (`pagecast/WarningImage.kt`):** 1280x720 black PNG on `Dispatchers.Default`:
  thin outer frame, rounded outlined warning box containing white `ic_warning` exclamation
  triangle + `WARNING` heading, then the four paragraphs with the Wi-Fi network name, small
  gray `Cast to All` footer. Network name from `NetworkUtils.wifiSsid(context)` (API 26
  `WifiManager.connectionInfo.ssid` without location permission; fallback text `this Wi-Fi
  network`), quotes stripped, truncated to 36 chars with an ellipsis. ~68 KB; served PNG fetched
  and viewed on device (box, icon, all text, Wi-Fi network name correct).
- **Network panel (Session 20):** summary shows Wi-Fi name (when readable) + IPv4; each
  `item_network_device.xml` row now has **Test image** (`networkDeviceTestAction`) and
  **Warning** (`networkDeviceWarningAction`); `networkAllRow` adds **Test image to all** and
  **Warning to all** for `discoveryUi.devices`. `sendNetworkImage(devices, kind)` stops any
  running page cast/test/warning, renders `TestImage`/`WarningImage`, sends via
  `PageCastController.sendImage(..., PageImageMode.TEST|WARNING)` to all targets; status from
  `castManager.actives` (all targets PAUSED/PLAYING -> sent, all error -> failed, ended ->
  stopped). `NetworkUtils.wifiSsid` added.
- **Direct CASTV2 client/pool (`cast/CastV2Codec.kt`, `CastV2Client.kt`, `CastV2Discovery.kt`,
  `CastV2Pool.kt`):** the Cast SDK allows only one `CastSession` per app, so multi-display
  Chromecast uses a raw CASTV2 path; `GoogleCastBackend` is now discovery-only (MediaRouter
  routes, receiver status). Client: TLS trust-all socket, empty device-auth challenge
  (`0x0A 0x00` binary on `urn:x-cast:com.google.cast.tp.deviceauth`), CONNECT, GET_STATUS,
  LAUNCH `CC1AD845` Default Media Receiver, transport CONNECT, LOAD (`STREAM_TYPE_NONE` for
  images, `BUFFERED` for media, metadata title/art), MEDIA_STATUS parsing, 1 s GET_STATUS
  poll, 5 s heartbeat PING, PLAY/PAUSE/SEEK/STOP, receiver STOP + close on stop. `LAUNCH_ERROR`
  (except `NOT_FOUND`/`INVALID_PARAMS`) retried up to 2 times, 1.2 s apart. Pool: one session
  per Chromecast, `actives: StateFlow<List<ActiveCast>>`, `castMany` reconciles (stops
  non-targets and ERROR sessions so a closed failed client is never reused, reuses sessions
  with replace LOAD, starts fresh ones), controls broadcast, `stop`/`stopAll`. Discovery:
  `NsdManager` `_googlecast._tcp` scan cycles (1.6 s discover, stop and wait for
  `onDiscoveryStopped` up to 700 ms, settle 150 ms, resolve one at a time with 3 attempts /
  300 ms, match `fn` friendly name); `find()` scans extra when unknown. `CastV2Codec` has 3
  unit tests.
- **Multi-display core:** `CastManager.actives` aggregates AirPlay single, DLNA sessions, raw
  Chromecast sessions; `active` kept as first; `castMany(destinations, media)` stops
  non-targets and casts each target; `cast()` is single-target; controls apply to every
  active; keep-alive title `N displays`; `GoogleCastBackend` has no sessions. `DlnaBackend`
  rewritten for one `DlnaSession` + poll job per renderer (`actives`, `errors`, `castMany`).
  AirPlay stays single (UI blocks selecting >1 AirPlay; `castMany` logs and uses the first).
  Screen share remains single-display; watchdogs check `actives`. `CastModels` adds
  `CastDestination` + `toActiveCast`.
- **Multi-select UI:** CAST step rows toggle `selectedLocations` (check icon `ic_check` /
  `deviceCheck`) and show `castSelectedButton` (`Cast to 1 display` / `Cast to N displays`);
  `DevicePickerSheet` (page cast/PDF/ODP) is multi-select with check marks and
  `sheetCastButton` (`onPick(List<CastDestination>)`); `PageCastController` generalized to
  `List<CastDestination>` + `PageImageMode { SLIDE, TEST, WARNING }` with multi-target
  watchdog; `testpages/README.md` and docs updated. Removed 3 unused error strings; strings
  with counts use `%1$s` to avoid `PluralsCandidate`; `activity_main.xml` 79 views.

**Found / fixed during device tests:**
- First raw media cast right after a previous stop returned `LAUNCH_ERROR SYSTEM_ERROR`; UI
  showed `Cast error: The receiver could not be reached...` and panel `Error on Basement TV:
  ...`; Stop then retry succeeded. Added automatic LAUNCH retry (2 attempts, 1.2 s apart), and
  fixed `CastV2Pool.castMany` to remove ERROR sessions before reconnecting (previously it
  reused a session whose client was already closed). Reduced raw status logging to status
  changes only (was every 1 s poll).
- `NsdManager` logged `mDNS resolve failed ... code=3` (FAILURE_ALREADY_ACTIVE) when resolves
  started before discovery finished stopping, and cancellation logged `JobCancellationException:
  StandaloneCoroutine was cancelled`. `CastV2Discovery` now waits for `onDiscoveryStopped`
  before resolving, retries resolves up to 3 times, and rethrows `CancellationException` from
  the scan loop. Fresh launch after the fix found both displays with no resolve failures; Home
  stop logged no cancellation noise.

**Device verification (S7 edge API 26, Basement TV only, camera off, logs/UI dumps/screenshot/
PNG fetch):**
- **Network panel:** UI dump/screenshot showed Wi-Fi summary with SSID, rows `Basement TV` and
  `Guest Room TV` each with `Test image` / `Warning`, `Test image to all`, `Warning to all`,
  `Scan again`, footer credit.
- **Warning image (Basement TV only):** logs `warning image png bytes=68052`, `warning image
  requested -> Basement TV (Chromecast)`, channel created/ready, `warning image sent gen=1
  bytes=68052`, CASTV2 connect/auth accepted/receiver ready/load `image=true mime=image/png`,
  `Proxy: image served ... gen=1 len=68052` twice, `status=PAUSED`; UI `Warning image sent to
  Basement TV. Check the display.`, panel `Warning image` / `Paused on Basement TV ·
  Chromecast`; served warning PNG fetched and viewed; Stop -> `warning image stopped
  (stopped)`, channel removed, status `Warning image stopped.`.
- **Test image via raw CASTV2 (Basement TV only):** `test image png bytes=30080`, channel
  created/ready, `test image sent gen=1 bytes=30080`, CASTV2 connect/auth/launch/load, image
  served twice, `PAUSED`; UI `Test image sent to Basement TV. Check the display.`, panel
  `Test image` / `Paused on Basement TV · Chromecast`; Stop clean.
- **Direct media cast via CAST step:** launched `http://127.0.0.1:8099/media/sample.mp4` -> CAST
  step (`Video · Direct link · via local proxy`), selected Basement TV only (row shows check,
  button `Cast to 1 display`). First attempt hit the transient `LAUNCH_ERROR SYSTEM_ERROR`
  above; after Stop + retry: `castv2 connect`, auth accepted, receiver ready, `load media ...
  image=false mime=video/mp4 url=.../proxy`, `Proxy: stream 206 ... sample.mp4 ct=video/mp4
  len=1553874 range=bytes=0-`, `status=PLAYING`; after the 30 s clip ended the panel showed
  `Connected to Basement TV` with `0:00`/`0:30`; Stop clean. Pause/play panel taps landed
  off-target once the clip ended, so raw pause/play/seek controls were not verified on device.
- **Page cast via multi-select sheet:** Whole web page -> `slides.html` -> preview -> Cast ->
  sheet `Cast "Page · 127.0.0.1"` / `Tap one or more Chromecasts.`; selected Basement TV only
  -> check + `Cast to 1 display`; logs `slide cast requested`, channel ready, `slide sent gen=1
  bytes=11643`, CASTV2 connect/auth/launch/load image, served twice, `PAUSED`; swipe left ->
  `slide sent gen=2 bytes=15157`, load on same session, served twice, `PAUSED`; Back -> `page
  cast stopped (stopped)`, channel removed, `page preview closed`, `Cast: castv2 stop all (1)`.
- **Discovery after fixes:** fresh launch 10 s -> `CastV2: mDNS found Basement TV at
  <ip>:8009`, `mDNS found Guest Room TV at <ip>:8009`, no resolve failures;
  Home stop 3 s -> no cancellation/`StandaloneCoroutine` log.
- **Checks:** `./gradlew testDebugUnitTest assembleDebug lintDebug` -> BUILD SUCCESSFUL; 78 unit
  tests (3 new codec tests) pass; lint 0 errors / 20 warnings; APK installed as debug build.
- **Cleanup:** app force-stopped, test server stopped (port 8099 closed), `adb reverse`
  removed (list empty), `stay_on_while_plugged_in` -> 0, `user_rotation` -> 0, `/sdcard/ui.xml`
  and `/tmp` test files removed; Emby pid 6477 alive; no active app notifications (only archived
  history entries remain) and no Cast to All services running.

**Unverified:** casting to two or more displays at the same time (only Basement TV may be cast
to; Guest Room TV is off-limits); DLNA multi-renderer sessions (no DLNA receiver on LAN);
AirPlay casting and multi-AirPlay selection (first only); test/warning image delivery over
AirPlay/DLNA; raw CASTV2 pause/play/seek panel controls; TV picture by eye (camera off; fetched
warning/test PNGs viewed); SSID fallback on Android 8.1+ without location permission;
multi-display keep-alive label `N displays`. Displays are not kept in sync.

## 2026-12-31 — Session 19: Broadcast tower logo + Check this network test image

**User request:** give the app a logo of a broadcast tower with waves coming off it, look at SVG
Repo for an appropriate SVG, and attribute it in the repo and elsewhere; add a feature to check
which castable devices are on the current network, with a test image users can send to a display
to confirm casting will work where they are presenting or sharing.

**Built:**
- **Logo:** chose Denali Design `broadcast-tower-solid` on SVG Repo
  (`https://www.svgrepo.com/svg/444956/broadcast-tower-solid`; upstream
  `denali-design/denali-icons` `svg/broadcast-tower-solid.svg`; MIT, Copyright 2020, Verizon
  Media). Saved the SVG as `branding/broadcast-tower.svg`; added `branding/README.md`, top-level
  `THIRD_PARTY_NOTICES.md`, and full MIT text in `app/src/main/assets/logo-LICENSE.txt`.
  White-on-black Android vectors: `ic_logo.xml` (24dp, 48 viewport) for the top bar and test
  image; `ic_launcher_foreground.xml` (adaptive foreground, viewport 48, group scale 0.70 /
  translate 7.2), `ic_launcher_legacy.xml` and `ic_launcher_round_legacy.xml` (viewport 48,
  group scale 0.72 / translate 6.72). Top bar `logoImage` shown only on the SOURCE step; in-app
  footer `logoCreditText` inside the main ScrollView reads `Logo: Denali Design · MIT · via SVG
  Repo` (also in README, branding README and notices).
- **Source row:** sixth/last source row `sourceNetworkRow` — **Check this network** /
  "See castable displays here, then send one a test image." (in `values/ids.xml`; source rows
  inflated from `item_source_row.xml`; `sourceScreenRow` no longer uses `last = true`). Tapping
  it clears status, calls `castManager.startDiscovery()`, and opens `showNetworkCheck()`.
- **Network check `networkPanel` (`WizardStep.NETWORK`):** heading "Can you cast here?";
  `networkSummary` shows `NetworkUtils.localIpv4Address()` (`This phone is on Wi-Fi at <ip>...`)
  or the not-on-Wi-Fi hint; live list of discovery devices across Chromecast/AirPlay/DLNA in
  `networkDevicesContainer` using new `item_network_device.xml` (name, detail, protocol,
  `Send test image ›` action; tap row sends test image); `networkScanStatus` shows
  scanning/no-devices/found wording plus discovery notes; `networkRescanButton` ("Scan again")
  calls new `CastManager.rescan()` (stop + start discovery on all backends; logs
  `Cast: rescan discovery`), then re-renders; `networkTestStatus` shows send progress/result.
  Back returns to SOURCE; `logoImage` hidden outside SOURCE; log `Ingress: wizard step=network
  devices=N`. `activity_main.xml` has 75 views (lint TooManyViews limit 80).
- **Test image (`pagecast/TestImage.kt`):** `TestImage.png(context)` builds a 1280x720 black PNG
  on `Dispatchers.Default`: thin faint frame, centered white `ic_logo` (220 px, top at 130),
  "Cast to All" (56 px white), "Test image" (28 px gray), "If you can see this, casting
  works." (22 px dim gray); ~30 KB. `sendTestImageToDevice(device)` stops any active test image
  or page cast (`testCastDevice` kept set during `stop()` so the `onEnded` callback does not
  tear down an open page preview), stops an active cast, requests notification permission,
  sets `testCastDevice/testCastProtocol`, shows `Sending a test image to <device>...`, renders
  the PNG, and calls new `PageCastController.sendTestImage(protocol, device, title, png)`
  (`start(test = true, png = png)`; logs `test image requested`, `test image png bytes=...`,
  `test image channel ready`, `test image sent gen=1 bytes=...`). Reuses the existing image
  channel and Chromecast image LOAD path (`image/png`, `isImage=true`, `STREAM_TYPE_NONE`).
  While active, `updateNetworkTestStatusFromActive(active)` shows `Test image sent to
  <device>. Check the display.` once on PAUSED/PLAYING or `Test image failed on <device>:
  <error>` on ERROR. Bottom panel shows `Test image` / `Paused on <device> · Chromecast` with
  Stop casting. Watchdog timeout now uses `The display did not respond.` for test images and
  logs `cast session ended; stopping test image`. Stop ends clean: `test image stopped
  (stopped)`, image channel removed, `session ended error=2161`; UI shows `Test image
  stopped.`; `handlePageCastEnded` handles the test-image branch without closing the preview.
  `startPageCastFlow()` stops an active test image before opening the page-cast picker.
- **Strings:** `title_network`, `source_network_title/desc`, `network_heading`,
  `network_summary_wifi/no_wifi`, `network_scanning/no_devices/devices_found/
  devices_found_scanning`, `network_rescan`, `network_test_action/title/sending/sent/failed/
  stopped/make_failed/timeout`, `test_image_hint`, `logo_attribution`.

**Device verification (S7 edge API 26, Basement TV only, camera off, screenshots + UI dumps +
logs):**
- **Home:** screenshot viewed — white broadcast-tower logo with waves in the top bar, title
  `Cast to All`, six source rows including `Check this network`; launcher icon viewed in App
  info (black rounded square, white tower). Footer credit viewed on network screen.
- **Network check:** opened from the row; `wizard step=network devices=2`; screenshot/UI dump
  showed heading `Can you cast here?`, Wi-Fi IPv4 summary, `Found 2 castable display(s). Tap one
  to send a test image.`, rows `Basement TV` (Chromecast) and `Guest Room TV` (Chromecast HD)
  with `Send test image ›`, `Scan again`, and footer `Logo: Denali Design · MIT · via SVG
  Repo`. `Scan again` logged `Cast: rescan discovery` and AirPlay rescanning; list stayed at 2.
- **Test image (Basement TV only):** tapping the Basement TV row produced `test image png
  bytes=30080`, `test image requested -> Basement TV (Chromecast)`, `image channel created`,
  `test image channel ready`, `test image sent gen=1 bytes=30080 -> Basement TV`, cast requested
  `mime=image/png`, connected, `load media mime=image/png image=true`, `Proxy: image served ...
  gen=1 len=30080` twice, `load accepted by receiver`, media status `state=5` -> `state=3`
  (PAUSED). UI showed `Test image sent to Basement TV. Check the display.` and bottom panel
  `Test image` / `Paused on Basement TV · Chromecast` (screenshot viewed). The exact PNG served
  by the proxy was fetched from the PC during the active cast and viewed: 1280x720 black,
  white tower + waves logo, `Cast to All`, `Test image`, `If you can see this, casting works.`,
  thin frame (30,080 bytes).
- **Stop:** tapped Stop casting -> `Cast: stop casting`, `session ending`, `session ended
  error=2161`, `cast session ended; stopping test image`, `test image stopped (stopped)`,
  `image channel removed id=... gen=1`; UI status `Test image stopped.`, panel hidden.
- **Page-cast regression + edge:** after a standard page cast (`slides.html` -> preview -> Cast
  -> Basement TV -> Back) verified `slide cast requested -> Basement TV (Chromecast)`, `slide
  sent gen=1 bytes=11643`, image served, `load accepted`, state 3, Back stopped clean with
  `page cast stopped`, channel removed, `page preview closed`, session 2161, rotation 0. Then
  tested the interaction: sent a test image to Basement TV, went Back to source, opened
  `slides.html` preview, tapped Cast (which stopped the test image and kept the preview open),
  tapped Basement TV -> `slide cast requested`, `slide sent gen=1 bytes=11643`, load accepted,
  state 3; Back stopped clean. Fixed the test-stop ordering during this check so the page
  preview is not torn down by the synchronous `onEnded` callback.
- **Checks:** 75 unit tests pass; `assembleDebug` OK; `lintDebug` 0 errors / 21 warnings (fixed
  new `DisableBaselineAlignment`, `SmallSp`, and two `PluralsCandidate` warnings to stay at the
  baseline).
- **Cleanup:** app force-stopped, test server stopped, `adb reverse` removed, `/sdcard/ui.xml`
  removed, temp files removed, `stay_on_while_plugged_in` -> 0, `user_rotation` -> 0, Emby pid
  6477 alive, 0 active app notifications.

**Unverified:** TV picture by eye (camera off; proxy PNG viewed and receiver load accepted
used); AirPlay/DLNA test image delivery (no such receiver on this LAN; the same image channel
is attempted); the no-Wi-Fi summary state on device (code path only); logo scaling on an
Android 8+ adaptive-icon launcher mask beyond the legacy icon view in App info.

## 2026-12-31 — Session 18: Slides swipe-only, local PDF and OpenDocument Impress (.odp) slides

**User feedback:** slides must have no Previous/Next buttons on the screen — flip through them
with swipes only; add PDF support; use the user's OpenDocument-Engine-Suite library to show
OpenOffice Impress (`.odp`) slides.

**Built:**
- **Swipe-only test slides:** `testpages/site/pages/slides.html` removed the Previous/Next
  buttons and bottom bar. Full-screen 5-slide page with dots; touch swipe left = next, right =
  previous (wraps; `touch-action: none`, no scrolling); keyboard arrows kept for desktop.
  ODP viewer and app PDF preview also have no navigation buttons — swipes only.
- **Fifth source row "Slides or PDF"** (`sourceSlidesRow`, subtitle "Show a PDF or OpenOffice
  Impress file on the TV. Swipe to flip slides.") between Whole web page and Local file;
  opens DocumentsUI filtered to `application/pdf` + `application/vnd.oasis.opendocument.presentation`.
  Source rows refactored from inline XML into `item_source_row.xml`, inflated into
  `sourceRowsContainer`; stable IDs set in code from `values/ids.xml` (`sourceStreamRow`,
  `sourcePageRow`, `sourceSlidesRow`, `sourceFileRow`, `sourceScreenRow`); last row hides its
  divider and gets 16dp bottom padding. `activity_main.xml` drops from 79 to 65 views (lint
  `TooManyViews` headroom).
- **PDF preview (`PdfRenderer`, no new dependency):** `openDocumentPreview(uri)` detects
  PDF/ODP by MIME or file extension; PDF opens with `contentResolver.openFileDescriptor(uri,
  "r")` + `PdfRenderer`, page count logged, each page rendered ARGB_8888 up to 1600 px on the
  long side (white background, `RENDER_MODE_FOR_DISPLAY`) into a new `pdfPageView` ImageView in
  `pageCastOverlay` (black background, fitCenter; `pageWebView` hidden). Swipe left/right
  (dx > 60 px and horizontal) changes page and wraps; `pdf page X/N` logged. `closePdfRenderer`
  closes the renderer and file descriptor, clears the ImageView and recycles the bitmap on
  close, new document and `onDestroy`.
- **ODP preview (bundled `odp-engine`):** copied
  `packages/odp-engine/dist/global.js` (from `https://github.com/Spuds0588/OpenDocument-Engine-Suite`,
  MIT, Copyright (c) 2026 Corey Burns) to `app/src/main/assets/odp-engine.js` with the license
  header, plus `odp-engine-LICENSE.txt`. New `odp_viewer.html` loads the engine, receives the
  file bytes in 192 KiB base64 chunks via `evaluateJavascript` (`__odpAppendChunk`, then
  `__odpRenderChunks`), calls `ODP.parseODP(Uint8Array)` -> `deck.toHTML()`, inserts the deck
  `<style>` before the viewer style and the `section.odp-slide` elements into a stage, shows
  one slide fitted to the viewport, swipe-only navigation (left = next, right = previous),
  and logs `[CastToAll] odp slide X/N`. The preview's `WebChromeClient` relays only console
  messages starting with `[CastToAll]` as `PageCast: viewer ...`. Upload starts from asset
  `onPageFinished` once bytes are ready; logs `odp preview open name=...`, `odp read bytes=...`.
- **Overlay / cast reuse:** `SlideSource { NONE, WEB, PDF, ODP }`, `docTitle`, `docLoadToken`,
  PDF fields and `odpBytes`/`odpViewerReady`. `prepareSlideOverlay()` shared by page preview
  (WEB) and docs; web preview resets source/doc state, shows `pageWebView`, uses `Page · host`
  title; PDF/ODP use the file name as media title in `startPageCastFlow` (`Cast "file.pdf"`
  sheet). PixelCopy still snapshots the whole decor view, so PDF/ODP changes produce new slide
  PNG generations through `PageSnapshotGate`. Teardown cancels upload, releases PDF resources,
  resets source/doc state, restores `pageWebView` visible and portrait orientation; an open
  ODP viewer is cleared with `about:blank`.
- **Ingress:** manifest adds SEND and VIEW filters for `application/pdf` and
  `application/vnd.oasis.opendocument.presentation`; `handleIntent` routes shared/opened docs
  (`isDocumentShare`, generic MIME/extension fallback) through `openDocumentPreview` so the
  preview opens directly. Media share/VIEW paths are unchanged.
- **Strings:** `source_slides_title` "Slides or PDF", `source_slides_desc`,
  `status_unsupported_document`, `status_could_not_open_file`, `slides_label`.
- **Tests/build:** 75 unit tests pass; `assembleDebug` OK; lint 0 errors / 21 warnings
  (baseline). Session test fixtures (not committed): 5-page PDF generated with ghostscript and
  5-slide ODP built with the library's `test/helpers/odf.js` `buildOdf`.

**Device verification (S7 edge API 26, Basement TV only, camera off, logs + screenshots):**
- Home shows the 5 title rows including Slides or PDF. Filtered DocumentsUI picker listed both
  `cta_test.pdf` and `cta_test.odp` (MediaStore MIME for `.odp` is NULL on this phone, but
  DocumentsUI shows it by extension).
- **PDF:** picker -> `pdf preview open name=cta_test.pdf pages=5`, `pdf page 1/5`; landscape
  preview titled `cta_test.pdf` with Cancel/Cast only, no Prev/Next buttons, page 1 visible.
  Injected swipes logged `pdf page 2/5` -> `1/5` -> `2/5` -> `3/5` (screenshots of pages 1
  and 2 checked). Cast -> `Cast "cta_test.pdf"` sheet -> Basement TV: `slide sent gen=1
  bytes=23149`, image served twice len=23149, load accepted, state 5 -> 3. Swipes while
  casting sent `gen=2 bytes=20578` and `gen=3 bytes=15136`, each served twice and load accepted,
  state 3. (Extra page turns in the log were real touchscreen touches on the test phone, not
  injected input; each injected swipe changed one page.) Back: `page cast stopped`, image
  channel removed gen=3, `page preview closed`, stop, `session ended error=2161`; Samsung had
  persisted `user_rotation=1`, reset to 0.
- **ODP:** picker -> `odp preview open name=cta_test.odp`, `odp read bytes=2265`, `viewer odp
  slide 1/5`; screenshot shows ODP Slide 1 + accent bar rendered by the bundled engine. Swipe
  -> `viewer odp slide 2/5` (screenshot ODP Slide 2); swipe right -> `1/5`. Cast ->
  `Cast "cta_test.odp"` -> Basement TV: `slide sent gen=1 bytes=21520`, served twice, load
  accepted, state 3; swipe during cast -> `viewer odp slide 2/5` then `slide sent gen=2
  bytes=22503` served twice / load accepted / state 3. Back stopped clean (`session ended
  error=2161`).
- **Web slides:** Whole web page -> `slides.html` opened the preview automatically; screenshot
  shows slide 1 with no buttons (dots only). Swipe -> slide 2 (`SLIDE TWO`); cast -> `Cast "Page
  · 127.0.0.1"`, gen=1 bytes=15157 served twice / load accepted / state 3; swipe -> slide 3
  full-screen, gen=2 bytes=13260 served twice / load accepted / state 3; Back stopped clean.
- **Share/VIEW:** `ACTION_VIEW` content URI with grant (`-f 0x1`) for PDF (MediaStore id
  80189) and ODP (id 80190) opened the previews directly (`document chosen
  name=cta_test.pdf`, `pdf preview open ... pages=5`; `document chosen name=cta_test.odp`,
  `odp preview open ...`, `viewer odp slide 1/5`). Plain SEND `--eu EXTRA_STREAM` still lacks a
  URI read grant under adb on API 26 (known adb limitation, same as media shares); SEND uses
  the same `isDocumentShare` -> `openDocumentPreview` path.
- **Regression:** SEND `text/plain` page URL -> shared stream step `Choose a video`; source rows
  Video or audio -> stream step, Share screen -> CAST panel with Basement TV, Local file ->
  DocumentsUI picker; back chain returns to source. No personal media selected or changed.
- **Cleanup:** test files deleted from `/sdcard/Download`, test server stopped, adb reverse
  removed, temp files removed, `stay_on_while_plugged_in=0`, `user_rotation=0`, app
  force-stopped, Emby pid alive, 0 notifications.

**Unverified:** TV picture by eye (camera off; verified via screenshots plus receiver load
accepted); SEND (`EXTRA_STREAM`) PDF/ODP with a real sender URI grant (adb limitation, VIEW
with grant verified); multi-chunk ODP upload (test deck 2.2 KB = one chunk); ODP embedded
video/audio, OLE objects and charts (skipped by `odp-engine`); AirPlay/DLNA (these sources are
Chromecast-only by design).

## 2026-12-31 — Session 17: Split stream vs whole-page sources; title-style source list

**User feedback:** the wizard combined web page and link into one option, so it was not clear
whether the app grabs a video/audio stream or shows the whole page. Split those into different
options, and make the source choices look like titles, not a list of buttons.

**Built:**
- **Source step (`sourcePanel`) is now four title rows** (clickable vertical rows: 18sp medium
  white title, 13sp secondary subtitle, right chevron `ic_chevron_right` via
  `app:drawableEndCompat`/`app:drawableTint`, 1dp divider between rows):
  - `sourceStreamRow` — **Video or audio** / "Find a video or audio stream on a page or link."
  - `sourcePageRow` — **Whole web page** / "Show a page on the TV as slides. Chromecast only."
  - `sourceFileRow` — **Local file** / "Play a video or audio file from this phone."
  - `sourceScreenRow` — **Share screen** / "Mirror this phone's screen with audio."
  Subheading now "Pick a source, then choose what to cast." Removed
  `Widget.CastToAll.Button.Source`, the three source button drawables (`ic_folder`,
  `ic_page_cast`, `ic_screen_share`), and the `pageCastButton` control.
- **Web panel modes (`WebMode { STREAMS, PAGE }`):** `showWebStep(share, mode)`.
  - **STREAMS** (Source "Video or audio" or shared page link): title `Video or audio`
    (`title_stream`) or `Choose a video`; URL row, UA row, `Sign in to page` only; streams list.
    Shared mode hides URL/UA rows, shows `Shared page · host`, no back arrow; empty text is
    "No video or audio streams found on this page."
  - **PAGE** (Source "Whole web page"): title `Whole web page` (`title_page`); `webPageHint`
    "Enter a page link. The page opens in a preview you can cast to a Chromecast."; URL hint
    `Paste web page link`; UA row and streams header/list/empty hidden; `Sign in to page`
    visible. Entering a link and tapping go/Enter calls `openPagePreview(url)` — sets
    `lastPageUrl`, logs `Ingress: page source ...`, opens the landscape preview overlay
    directly (`startPageCastOverlay(url)`); there is no separate Cast page button. In the
    overlay, Cast -> `DevicePickerSheet` -> Basement TV. Back/Cancel closes and returns to the
    PAGE step in portrait; casting stop shows the status on the PAGE step.
- **URL handling:** `handleUrlInput()` now uses shared `normalizeHttpUrl()`; in PAGE mode it
  opens the preview, otherwise `openUrl()` (direct media -> CAST, page -> sniffer).
  `signInTargetUrl()` in PAGE mode uses the URL field; `showSignIn` Done in PAGE mode sets the
  URL field and reopens the preview via `openPagePreview(targetUrl)`. `startPageCastOverlay`
  takes an explicit `urlOverride`.
- Layout view count kept at 79 (under lint TooManyViews limit 80) by folding each source row
  into title+subtitle with a compound chevron drawable instead of a separate icon/chevron view.
- Strings: added `title_stream`, `title_page`, `source_stream_title/desc`,
  `source_page_title/desc`, `source_file_title/desc`, `source_screen_title/desc`,
  `web_page_hint`, `url_hint_page`; removed `title_web`, `source_web/file/screen`,
  `action_page_cast`; updated `source_subheading`, `empty_streams_share`.

**Verified on S7 edge (API 26, Basement TV only; screenshots + UI dumps + logs; test server +
`adb reverse`):**
- **Home:** four title rows with subtitles and chevrons, no buttons (screenshot viewed):
  Video or audio, Whole web page, Local file, Share screen; title bar `Cast to All` with no back
  arrow.
- **Video or audio source:** tap row -> title `Video or audio`, URL hint `Paste video page or
  stream URL`, UA row visible, `Sign in to page` only (no Cast page), streams label + empty
  text. Loaded `multi.html` -> 4 candidates; selected `sample.mp4` -> Cast options with inline
  devices; cast to Basement TV: `connected`, `load media mime=video/mp4`, `load accepted`,
  state=2 PLAYING. Stop -> `Cast stopped.`; back twice -> `Video or audio` -> source home.
- **Whole web page source:** tap row -> title `Whole web page`, hint text visible (screenshot
  viewed), URL hint `Paste web page link`, UA row and streams hidden, `Sign in to page`
  visible; log `wizard step=web shared=false mode=page`. Entered `slides.html` and tapped go ->
  `Ingress: page source ...`, `PageCast: page preview open ...`; landscape preview overlay
  opened directly (`Page · 127.0.0.1`, Cancel / Cast). Back/Cancel returns to PAGE step in
  portrait.
- **Page cast from the new source:** the first attempt hit the known transient Cast error
  (`session ended error=2156`); the page-cast watchdog closed the preview after ~25 s with
  `Could not cast the page.`. Retry (fresh app launch) succeeded: `slide cast requested`,
  `slide cast channel ready`, `slide sent gen=1 bytes=19907`, `Cast: cast requested ...
  mime=image/png`, `connected to Basement TV`, `load media mime=image/png image=true`,
  `Proxy: image served ... gen=1 len=19907` (twice), `load accepted by receiver`, state 5 -> 3
  (PAUSED still image). Back while casting: status `Cast stopped.` on the PAGE step,
  `page cast stopped (stopped)`, `image channel removed`, `page preview closed`,
  `stop casting`, `session ended error=2161`, rotation 0, 0 notifications.
- **Share page URL** (`multi.html`): `Choose a video`, no back arrow, `Shared page · 127.0.0.1`,
  `Sign in to page` only (no Cast page), 4 stream cards; system Back exits to launcher
  (screenshot viewed).
- **Share direct media URL** (`media/sample.mp4`): straight to Cast options, no back arrow,
  Selected `sample.mp4` / `Video · Direct link · via local proxy`, Basement TV / Guest Room TV;
  system Back exits.
- **Source row wiring:** Share screen row -> Cast options `Screen share` / `Whole screen with
  audio`, options hidden, devices listed; back -> source. Local file row -> DocumentsUI picker
  opened; back -> source home. (Screen-share and local-file casts were verified in Session 16
  and their logic is unchanged; only the row IDs were rewired and checked at UI entry.)

**Checks:** 75 unit tests pass, `assembleDebug` OK, `lintDebug` 0 errors / 21 warnings.

**Cleanup:** app force-stopped, test server stopped, `adb reverse` removed, `/sdcard/ui.xml`
removed, temp `/tmp` files removed, `stay_on_while_plugged_in` -> 0, `user_rotation` -> 0,
Emby pid 6477 alive, 0 app notifications.

**Not verified / notes:** TV picture by eye (camera off; logs/UI/receiver status as before);
screen-share and local-file recast not repeated this session (UI entry only); PAGE-mode sign-in
(open sign-in overlay -> Done -> preview reopens) wired but not exercised; the intermittent
first-cast `2156` still happens (existing Cast SDK race, retry works) and when it hits page cast
the preview stays on the casting layout until the 25 s watchdog closes it with
`Could not cast the page.`. PAGE step keeps the previous URL text when switching from the
stream step (user replaces it); harmless.

## 2026-12-31 — Session 16: Wizard UI (source → streams → cast options + locations; share-aware)

**User direction:** refine the UI into a wizard. Normal launch shows casting source options as
buttons; after choosing source + file, move to cast options and cast locations. When a source
is shared to the app, hide the source-selection UI and focus on picking the video element, or
go straight to cast locations.

**Built:**
- `activity_main.xml` rewritten: top bar is now back arrow (`navBackButton`, hidden when the
  step has no back), dynamic `titleText` (`Cast to All` / `Web page or link` /
  `Choose a video` / `Cast options`) and `logButton`. Removed the old top-bar `Sign in`,
  `Cast page`, `Share screen` and `MediaRouteButton` (`castButton`). Global `statusText` sits
  below the top bar and is hidden when blank (`setStatus("")` -> `GONE`).
- **Step 1 SOURCE (`sourcePanel`):** heading `What do you want to cast?` + three full-width
  source buttons `sourceWebButton` (Web page or link), `sourceFileButton` (Local file),
  `sourceScreenButton` (Share screen); new style `Widget.CastToAll.Button.Source`.
- **Step 2 WEB (`webPanel`):** URL row (`urlInput`, `loadUrlButton`) + UA row
  (`uaMobileButton`/`uaDesktopButton`) hidden in share mode via `webUrlRow`/`webUaRow`;
  `webSharedText` (`Shared page · <host>`) shown in share mode; `webActionsRow` with
  `signInButton` (Sign in to page) + `pageCastButton` (Cast page), now Material buttons;
  streams list. `item_candidate.xml` is now a clickable whole card (title, badge, audio icon,
  chevron `candidateChevron` `›`, subtitle) — removed per-row Proxy/Direct/Open/Cast buttons.
- **Step 3 CAST (`castPanel`):** selected summary card (`castSelectedTitle`,
  `castSelectedSubtitle`, e.g. `Video · Web page · via local proxy`), **Cast options**
  (`castProxyButton` / `castDirectButton` toggle + hint + `castOpenButton` Open in another app;
  hidden for local files, where only Open in another app remains; hidden with the whole options
  section for Screen share), and **Cast to** inline device list (`castDevicesContainer`,
  `castDevicesStatus`) rendered from `castManager.discovery` with `ItemDeviceBinding` (row
  layout copied from `DevicePickerSheet`). `DevicePickerSheet` now remains only for the
  page-cast overlay Cast button. Screen share target shows `Screen share` / `Whole screen with
  audio`.
- Wizard state in `MainActivity.kt`: `WizardStep { SOURCE, WEB, CAST }`,
  `CastTarget { Candidate(candidate), ScreenShare }`, `castBackStep`, `sharedWeb`,
  `discoveryUi`; methods `showSourceStep()`, `showWebStep(share)`, `showCastStep(target, back)`,
  `selectCandidate()`, `updateWizardChrome()`, `handleWizardBack()`, `renderCastTarget()`,
  `renderCastDevices(ui)`, `onCastLocationPicked()`, `startScreenShareToDevice(device)`
  (replaces `startScreenShareFlow` + sheet), `openSharedLocalFile()`. Back: `wizardBackCallback`
  is registered before `pageCastBackCallback` (LIFO so the page-cast overlay wins); nav back
  shown only when there is a previous step; CAST -> back step, WEB normal -> SOURCE, WEB shared
  -> finish via system Back, SOURCE root -> system Back finishes.
- **Ingress routing:** page URL share/VIEW -> `openUrl(url)` then `showWebStep(share = true)`
  (title `Choose a video`, URL/UA rows hidden, `Shared page · <host>`, streams, no back arrow);
  direct media URL share/VIEW -> clear candidates, `addDirectCandidate`, CAST step with
  `back = null` (no back arrow); shared local file / VIEW content|file -> clear candidates,
  `addLocalFile`, CAST step `back = null`; invalid shared text -> source step + invalid-link
  status. Normal launch calls `showSourceStep()` then `handleIntent`. `openUrl` now clears all
  candidates (was non-local only); direct hits show CAST with back = WEB. `addDirectCandidate`
  and `addLocalFile` return the candidate; `sourceWebButton` drops any leftover local
  candidate; `updateProxied` syncs `castTarget`; lifecycle collects `castManager.discovery`.
- Strings: wizard labels/titles/empty/detected statuses updated (`N stream(s) detected. Tap a
  stream to choose where to cast.`, `Stream ready. Choose where to cast.`, `Local file
  ready.`); removed 7 unused old strings; added `ic_arrow_back.xml` and `candidate_chevron`;
  fixed new lint HardcodedText/RtlSymmetry warnings.

**Verified on S7 edge (API 26, Basement TV only; screenshots + UI dumps + logs; test server +
`adb reverse`):**
- **Normal launch:** source screen shows `What do you want to cast?` + 3 buttons, title
  `Cast to All`, no back arrow, no status line. Screenshot clean/minimal.
- **Web source:** tapping Web page or link shows title `Web page or link`, back arrow, URL/UA
  rows, Sign in to page + Cast page, empty-streams text. Loaded
  `http://127.0.0.1:8099/pages/multi.html` -> status `4 stream(s) detected. Tap a stream to
  choose where to cast.`, 4 whole-card candidates (`sample.mp4`, `master.m3u8`, `audio.m4a`,
  `index.m3u8`, badges, audio icon, chevrons, `4 found`). A Wikipedia article loaded
  (`Page loaded. Looking for streams…`) but has no media tags, so no candidates (expected).
- **Card -> CAST:** tapping `sample.mp4` shows `Cast options`, Selected `sample.mp4` /
  `Video · Web page · via local proxy`, Proxy/Direct + hint + Open in another app, Cast to list
  (`Basement TV`, `Guest Room TV`). Direct toggle updated the subtitle to
  `Video · Web page · direct` and logged `candidate mode set: sample.mp4 proxied=false`;
  Proxy restored `...via local proxy`/`proxied=true`.
- **Cast stream:** first Basement TV tap hit a transient `session ended error=2156` (known
  Cast SDK race after an earlier session); second tap connected, `load media mime=video/mp4`,
  `load accepted by receiver`, state=2 PLAYING with advancing position; now-playing panel
  `sample.mp4` / `Playing on Basement TV · Chromecast`, 0:08 / 0:30. Stop casting ->
  `Cast stopped.` status, panel gone, `stop casting`, `session ended error=2161`, 0 active
  notifications.
- **Back navigation:** CAST back arrow -> WEB (candidates preserved, URL/UA rows visible,
  status hidden); WEB back arrow -> SOURCE (`Cast to All`, back hidden). Logs
  `wizard step=cast target=sample.mp4`, `step=web shared=false`, `step=source`.
- **Page cast regression:** Web step with `slides.html`, `Cast page` opens landscape preview
  overlay (`Page · 127.0.0.1`, Cancel / Cast); overlay Cast still opens `DevicePickerSheet`
  (`Cast “Page · 127.0.0.1”`, Basement TV / Guest Room TV, Close); Back closes only the sheet;
  Cancel closes the overlay (`page preview closed`) and returns to portrait (rotation 0). The
  slide cast itself was not repeated (controller unchanged).
- **Share page URL** (`ACTION_SEND text/plain <multi.html>`): `Choose a video`, no back arrow,
  `4 stream(s) detected...`, `Shared page · 127.0.0.1`, URL/UA rows hidden, Sign in to page /
  Cast page, 4 cards. Tap `sample.mp4` -> CAST with back arrow; back arrow returns to shared
  WEB (`Choose a video`, shared host, no URL/UA); system Back exits to the launcher
  (`wizard step=web shared=true`). Screenshot viewed.
- **Share direct media URL** (`.../media/sample.mp4`): straight to CAST (`Cast options`, no
  back arrow), Selected `sample.mp4` / `Video · Direct link · via local proxy`, options +
  devices; system Back exits.
- **Screen share via wizard:** Share screen source -> CAST `Screen share` / `Whole screen with
  audio`, options section hidden, devices inline; tap Basement TV -> consent -> START NOW ->
  `Sharing the screen to Basement TV...`, segments fps 33–34, receiver state=2 PLAYING with
  live window advancing, notifications 4201 (`Screen share` / `Streaming to Basement TV`) +
  4202 (`Sharing screen` / `Sharing screen to Basement TV`), panel `Screen share` /
  `Playing on Basement TV · Chromecast`. Stop casting -> `Screen share stopped.`, logs
  `cast session ended; stopping screen share`, `screen share stopped (stopped)`, `audio
  capture stopped`, `mirror renderer stopped frames=716`, 0 notifications, rotation 0.
- **Local file via wizard:** pushed synthetic `media/sample.mp4` to
  `/sdcard/Download/cta_sample.mp4`; Local file opens DocumentsUI picker (Recent -> Show roots
  -> Downloads -> cta_sample.mp4) -> CAST `cta_sample.mp4` / `Video · Local file · served over
  Wi-Fi`, options hidden except Open in another app, devices inline; tap Basement TV ->
  `/local` cast, `load accepted by receiver`, `Proxy: local 206 len=1553874 ... mime=video/mp4`,
  state=2 30 s; playback ran to the end (then IDLE, panel `Connected to Basement TV`); stop ->
  `Cast stopped.`, back arrow -> source home. Test file deleted.

**Checks:** 75 unit tests pass, `assembleDebug` OK, `lintDebug` 0 errors / 21 warnings.

**Cleanup:** cast stopped, app force-stopped, test server stopped, `adb reverse` removed,
`/sdcard/Download/cta_sample.mp4` and `/sdcard/ui.xml` removed,
`stay_on_while_plugged_in` -> 0, `user_rotation` -> 0, temp `/tmp` files removed, Emby pid 6477
alive, 0 app notifications.

**Not verified / notes:** TV visual by eye (camera off; logs + UI + receiver status as before);
local-file share intent with URI grant (file picker + cast verified); page-cast recast not
repeated (overlay/sheet only); AirPlay/DLNA rows (none on this LAN); screen-share rotation not
repeated (controller unchanged since Session 15). The transient `2156` failure left the last
status line (`Streaming via local proxy...`) instead of an error until retry — existing Cast SDK
retry behavior, unchanged.

## 2026-12-31 — Session 15: Real web pages on page cast; screen-share auto-rotation

**User questions:** (1) does screen share detect horizontal mode and adjust the display, or is a
"rotate display" button easier/more powerful? (2) test the web page feature with real web
pages and check that they load and look right.

**Real web pages (page cast slides, S7 edge, Basement TV only, logs + served PNGs viewed):**
- Tested `https://example.com` (107,878 B), `https://en.wikipedia.org/wiki/Screen_mirroring`
  (101,835 B), `https://news.ycombinator.com/` (175,592 B),
  `https://github.com/Spuds0588/cast-to-all` (79,261 B), `https://www.bbc.com/news`
  (757,072 B), `https://www.timeanddate.com/worldclock/` (90,224 B).
- Every page: hidden sniffer loaded it (`Page loaded. Looking for streams…`; timeanddate also
  listed one ad video as a stream), preview overlay opened landscape (`Page · <host>`, title +
  Cancel + Cast only), Cast -> picker -> Basement TV -> `slide cast requested`,
  `slide sent gen=1`, `image served` twice, `load accepted by receiver`, media status 5 -> 3.
  The exact PNG served by the proxy (`/<token>/img/<id>/1.png`, 1280x720) was fetched from the
  PC with curl and viewed: each matched the phone page (Wikipedia article layout with images
  and fundraising banner; Hacker News text list, crisp; GitHub dark repo page; BBC News with
  large images; timeanddate ad/header; example.com). No page failed to load or render.
- Scroll test on Wikipedia while casting: two swipes in the preview sent `slide sent gen=2`,
  `gen=3`, `gen=4` (147,378 B); gen=4 was served and load-accepted; the viewed PNG showed the
  scrolled article (citation banner, projection screen text, donation popup). So real pages
  update on scroll/settle like the local slides page. Only the top viewport is shown until
  the user scrolls; animations/video still do not play in slides (use Share screen).
- Back after each page: `page cast stopped`, `image channel removed ... gen=N`, `page preview
  closed`, `stop casting`, `session ended error=2161`, portrait UI, 0 notifications. Noted:
  after force-stopping the app Samsung's persisted `user_rotation=1` from the forced-landscape
  preview put the launcher in landscape until it was reset to 0 (test-only quirk, not changed).

**Screen-share rotation:**
- Current build tested first: share started in portrait (720x1280); rotating the phone to
  landscape mid-share kept the 720x1280 stream and the landscape screen was scaled down and
  letterboxed in the centre (decoded frame pulled from the live TS through the proxy). The
  fixed `VirtualDisplay` size causes this.
- Decision: auto-detect rotation, no rotate button. A button cannot rotate other apps' screens
  (normal apps may not change other apps' orientation), and forcing the stream shape without
  rotating the display would only letterbox the content. Auto-rotation follows whatever the
  phone display does (auto-rotate on, or an app that requests landscape).
- Implemented in `screenshare/ScreenShareController.kt`: `DisplayManager.DisplayListener` on
  `Display.DEFAULT_DISPLAY` -> `getRealMetrics` size (even-rounded). When the size differs from
  the current stream frame, `reconfigure()` keeps the `MediaProjection` and: stops old audio,
  MirrorRenderer, segmenter and encoder; creates a new `LiveHlsChannel` and H.264 encoder +
  MirrorRenderer for the new size; applies `virtualDisplay.resize(w, h, dpi)` and
  `setSurface(new MirrorRenderer surface)`; restarts audio capture into the new segmenter;
  calls `castManager.cast` with the new live URL (Cast reuses the connected session and does a
  replace LOAD); removes the old channel after the new cast is issued. The watchdog skips its
  checks while `reconfiguring`; a rotation that arrives during the restart is kept in
  `pendingDims` and used for the rebuild; the display listener is unregistered in
  `finishInternal`. Logs: `display changed WxH -> WxH; restarting stream`, `encoder restarted`,
  `mirror renderer restarted`, `screen share restarted WxH url=...`.
- Verified on Basement TV (S7 edge API 26, logs only + decoded frames from proxy TS):
  - Portrait start: decoded frame 720x1280 full phone screen; segments fps 30–39, audio 78–97.
  - Rotate to landscape (`user_rotation 1`): `display changed 720x1280 -> 1280x720; restarting
    stream`, old pipeline stopped (`audio capture stopped`, `mirror renderer stopped`,
    `segmenter finished ... dropped=0`), `encoder restarted 1280x720`, `mirror renderer
    restarted 1280x720`, `screen share restarted 1280x720`, `Cast: reusing connected session`,
    `load accepted by receiver`; new TS is 1280x720 (viewed frame = full phone landscape UI,
    no letterboxing); segments fps 32–40, audio 78–96; receiver PLAYING rate 1.0 state 2.
    Timeline: 09:18:44.985 rotation -> 45.451 new URL cast -> 47.817 seg0 -> 52.167 load
    accepted -> 54.603 rate 1.0 state 2: about 10 s pause on the TV while the new stream
    primes (3 segments before first playlist) and the receiver reloads.
  - Rotate back to portrait: `display changed 1280x720 -> 720x1280`, restarted 720x1280,
    decoded frame = full portrait phone screen, PLAYING rate 1.0, fps 32–36, audio 83–88.
  - In-app Stop casting after rotation: `cast session ended; stopping screen share`, `screen
    share stopped`, `audio capture stopped`, `mirror renderer stopped frames=1797`, `segmenter
    finished segments=16 dropped=0 audioFrames=2566 droppedAudio=0`, `live channel removed`,
    0 notifications, Emby pid 6477 alive. Earlier portrait shares in the same build stopped
    cleanly too (notification/in-app paths tested before).
- Not verified: `AudioPlaybackCapture` restart on rotation on Android 10+ hardware (API 26 mic
  path tested); TV visual by eye (camera off; decoded frames used instead); AirPlay/DLNA
  screen share; rotation in an app that keeps portrait (stream correctly stays portrait).

**Checks:** 75 unit tests pass, `assembleDebug` OK, `lintDebug` 0 errors / 21 warnings.

**Cleanup:** cast stopped, app force-stopped, `stay_on_while_plugged_in` -> 0,
`user_rotation` -> 0, test helper/temp files removed, Emby pid 6477 alive, no test server used.

## 2026-12-31 — Session 14: Drop page-cast video mode; live screen share (whole screen + audio, ≥27 fps)

**User direction:** drop the page-cast video mode (it did not serve its purpose) and build the
last feature: live screen share. Minimum 27 fps, shares the whole screen and audio; the
catch-all cast when everything else fails.

**Removed:** `PageCastMode` (`SLIDES`/`VIDEO`), the `Slides`/`Video` toggle in the preview bar,
the `castHeartbeat` view + animator, `PageCastService`, `PageCastEncoder`, and the video branch
of page cast (`PageCastController` video fields/methods). Page cast is now slides only
(`PageCastController.requestStart` keeps the Session 13 snapshot flow). Preview bar is title +
Cancel/Stop + Cast; casting hides the bar and system bars as before. Picking AirPlay/DLNA in
page cast shows `status_page_cast_needs_chromecast` ("Use Share screen for AirPlay or DLNA").

**Built (live screen share):**
- Top-bar `Share screen` button (`screenShareButton`, `ic_screen_share`) -> `DevicePickerSheet`
  ("Screen share") -> `RECORD_AUDIO` permission if not granted -> MediaProjection consent ->
  `ScreenShareController` + `ScreenShareService` (foreground service on all API levels,
  `mediaProjection|microphone` types, notification 4202 "Sharing screen to <device>" with Stop
  action; keeps sharing while the user is in other apps). New manifest permissions
  `RECORD_AUDIO` and `FOREGROUND_SERVICE_MICROPHONE`; `FOREGROUND_SERVICE_MICROPHONE` permission
  and `MICROPHONE` FGS type are only used on API 30+ (API 29 uses `MEDIA_PROJECTION` only).
  Logs tag `ScreenShare`. In-app status: "Sharing the screen to <device>. Switch to the app you
  want to show; stop from the notification."; now playing: `Screen share` / playing on device.
- Capture: `MediaProjection` full display metrics (`resources.displayMetrics`, 720x1280 dpi=320
  on the test phone) -> `VirtualDisplay` (AUTO_MIRROR) -> `MirrorRenderer`
  (`screenshare/MirrorRenderer.kt`): EGL/GLES2 surface with a `SurfaceTexture` turned into a
  texture name; virtual display mirrors into the SurfaceTexture; a render thread draws the
  latest frame as a full-screen quad into the encoder input surface every 1/30 s and stamps
  each frame with `eglPresentationTimeANDROID` (monotonic clock). **Why:** MediaProjection only
  delivers buffers when the screen changes and the S7 edge encoder does not repeat previous
  frames reliably — on a static launcher, frames dropped to 1–17 fps segments
  (`frames=3..35`) and the cast froze (`state=2 rate=0.0`, position stuck). With the EGL
  re-draw the rate no longer depends on screen updates.
- Encode/package: `live/LiveEncoder` (renamed from `PageCastEncoder`; H.264 Surface, 720x1280,
  3 Mbps, 30 fps hint, 1 s auto I-frame interval, IDR requested 120 ms before each 2 s grid on
  the encoder PTS timeline, `KEY_REPEAT_PREVIOUS_FRAME_AFTER` = 1/30 s as fallback) ->
  `live/LiveSegmenter` (now video + audio: `onAudioFrame()` queues ADTS AAC frames; each 2 s
  publish passes pending audio to `TsMuxer.muxSegment(..., audioSampleRate)`; queue capped at
  10 s; segment log adds `fps=` and `audio=`; finish log adds `audioFrames=` and `droppedAudio=`) ->
  `TsMuxer` -> `LiveHlsChannel` -> `LocalHttpProxy` `/<token>/live/<id>/...` (unchanged).
- Audio: `live/AudioCapture` requires `RECORD_AUDIO`. API 29+: `AudioPlaybackCaptureConfiguration`
  (USAGE_MEDIA, USAGE_GAME, USAGE_UNKNOWN) with `AudioRecord` 44.1 kHz stereo 16-bit — records
  the phone's own playback. Android 8–9: no playback-capture API, so it records the microphone
  (mono 44.1 kHz; user sees the system "record audio" prompt). `live/AacEncoder` (MediaCodec
  AAC-LC, 128 kbps) drains output and wraps each raw access unit with new
  `Adts.frame(rawAac, sampleRate, channels)` into ADTS. Logs `audio capture started
  mode=playback|microphone sampleRate=44100 channels=N bitrate=128000 buffer=N`. If audio
  fails the share continues video-only with a warning. `CastMedia` live HLS title "Screen share".
- Stopping: in-app Stop casting, the cast notification Stop, and the screen-share notification
  Stop all end capture + cast. `ScreenShareController` watchdog (500 ms, 25 s start timeout)
  stops capture when the cast ends; `ScreenShareService` notification Stop calls
  `screenShare.stop()` + `castManager.stop()`; service `onDestroy` also stops a live session
  if the system destroys it. Cleanup order: `audio.stop()` -> `mirror.release()` ->
  `segmenter.finish()` -> `encoder.release()` -> remove live channel -> `onEnded`.
- Tests: `LiveSegmenterTest` moved to `live/` and gained
  `audioFramesAreMuxedIntoTheSegmentThatPublishesNext`; `AdtsTest` gained
  `frameBuildsValidAdtsForRawAac`; 75 unit tests total.

**Verification (S7 edge API 26, Basement TV only, logs only — camera off):**
- Flow: `Share screen` -> picker `Cast “Screen share”` -> "Allow Cast to All to record audio?"
  ALLOW -> "Cast to All will start capturing everything that's displayed on your screen." START
  NOW -> `screen share requested 720x1280 dpi=320 -> Basement TV (Chromecast)`, `encoder
  started 720x1280 bitrate=3000000 fps=30 repeatUs=33333`, `mirror renderer started 720x1280
  fps=30`, `audio capture started mode=microphone sampleRate=44100 channels=1 bitrate=128000
  buffer=8192`, `live channel created`, `screen share started`, connected/load accepted. Two
  notifications while sharing (`Sharing screen to Basement TV` with STOP, `Streaming to
  Basement TV` with STOP).
- Before `MirrorRenderer` (static launcher): segments `frames=3..35` (`fps=1..17`), receiver
  `state=2 rate=0.0` and position stuck. After adding it, ~2 min run across Chrome slideshow
  page (moving), launcher (static) and app switch: 63 segments, `frames=61..78`,
  `fps=30..39` (none under 27), `audio=76..97` frames per 2 s, `mirror frames drawn=3600`
  (~30/s), 63 `live segment` fetches, 0 segment misses, 0 warnings; 130 `progress` samples,
  last `pos=118612 rate=1.0 state=2`, only 6 rate-0 samples at startup.
- Stops: ScreenShareService notification STOP -> `stop requested from notification`, `screen
  share stopped (stopped)`, `stop casting`, `session ended error=2161`, `audio capture
  stopped`, `segmenter finished segments=16 dropped=0 audioFrames=8340 droppedAudio=0`, `live
  channel removed`, 0 app notifications. In-app Stop casting -> `cast session ended; stopping
  screen share`, `screen share stopped`, `audio capture stopped`, `mirror renderer stopped
  frames=4243`, `segmenter finished ... dropped=0 audioFrames=6069 droppedAudio=0`, `live
  channel removed`, 0 app notifications, Emby pid 6477 alive.
- Page cast regression after removing video mode: `slides.html`, preview bar title + Cancel +
  Cast only; cast -> `slide cast requested`, `slide sent gen=1 bytes=19907`, `image served`
  twice, state 5 -> 3; Next -> `gen=2 bytes=23635`, served twice, load accepted, state 3;
  Back -> `page cast stopped`, `image channel removed ... gen=2`, `page preview closed`,
  `stop casting`, `session ended error=2161`; overlay WebView full 1280x720, bar and system
  bars hidden; main screen portrait, 0 notifications, Emby alive.
- Not verified: TV picture and audio by ear (camera off); `AudioPlaybackCapture` path on
  Android 10+ hardware (test phone is API 26, microphone path only); TV audio decode beyond TS
  audio-frame counts and unit tests; AirPlay/DLNA screen share; screen rotation during a share
  (capture size/orientation is fixed when sharing starts); runs longer than ~2 min.

**Checks:** 75 unit tests pass, `assembleDebug` OK, `lintDebug` 0 errors / 21 warnings.

**Cleanup:** cast stopped, app force-stopped, test server stopped (port 8099 closed), adb
reverse removed, `stay_on_while_plugged_in` restored to 0, `user_rotation` 0, temporary files
removed, Emby pid 6477 alive.

## 2026-12-31 — Session 13: Slide cast (PNG images) as the default page cast

**User direction:** after the Session 12 video fix the user suggested sending PNG images
instead of video if images are better supported: the main use case is presenting a slide deck
or PDF on the TV, animated web pages are a nice-to-have.

**Design decision:** Chromecast Default Media Receiver supports still images (PNG/JPEG/WebP/GIF)
with `streamType NONE`. Each image is a separate `LOAD` (replace, not a seamless swap, so a
short gap can appear on change) and image mode has no animation. Slides mode is now the default
for Chromecast: no MediaProjection consent, one image LOAD per page change. The Session 12 live
HLS pipeline stays as **Video** mode for animated pages; AirPlay/DLNA stay on Video mode (picking
AirPlay/DLNA in Slides mode shows a hint and keeps the preview open). PDF note: the preview is an
Android WebView, which does not render bare PDF files; web slide decks work.

**Implementation:**
- Preview bar: `Slides` / `Video` toggle (default `Slides`), title `Page · <host>`, content
description `Cast page`; buttons Slides, Video, Cancel/Stop, Cast.
- Slides pipeline: `MainActivity` snapshots the window with `PixelCopy` (API 26+, `View.draw`
fallback on API 24/25) every 500 ms while casting; `PageSnapshotGate` sends a frame when it
differs from the last sent frame by > 0.1% of pixels and the page has settled (two equal polls)
or after 3 changing polls in a row (animated pages get low-rate frames); PNG encode on
`Dispatchers.Default`; `PageCastController.publishImage()` publishes the PNG in an
`ImageCastChannel` and loads `image/png` on the receiver. No MediaProjection / `PageCastService`.
- Proxy: `/<token>/img/<id>/<gen>.png` (`ImageCastChannel`, unique URL per slide, older gens
404, `Cache-Control: no-store`); `Session.imageUrl(id, gen)`; `createImageChannel` /
`removeImageChannel`.
- `CastMedia.isImage`; `GoogleCastBackend.loadMedia` uses `MediaInfo.STREAM_TYPE_NONE` and no
metadata for images; load log adds `image=true`.
- While casting slides `castHeartbeat` is `GONE` (no heartbeat animator), plus `pageCastBar` and
system bars hidden, so the page fills 1280x720. Polling pauses in `onPause`, resumes in
`onResume`; a `snapshotToken` discards callbacks/encodes from an ended session.
- Tests: `PageSnapshotGateTest` (8), `ImageCastChannelTest` (2); `testpages/site/pages/slides.html`
(5 static slides, Previous/Next buttons).

**Verification (S7 edge, Basement TV only, logs only — camera off):**
- Slides run of `slides.html`: `slide cast requested -> Basement TV`, `image channel created`,
`slide cast channel ready`; `slide sent gen=1 bytes=19907` at +0.6 s, session connected,
`load media mime=image/png image=true`, `image served id=... gen=1 len=19907` twice,
`load accepted by receiver`, media status `state=5` (LOADING) then `state=3` (PAUSED, still
image shown) with `pos=0 dur=0`.
- Five slide changes (Next, Next, Next, Previous): `slide sent gen=2..5` each ~0.5–1 s after
the tap (PNG 20–26 KB), each fetched twice (`image served gen=N len=...`) and `load accepted
by receiver`; Previous returned the same bytes as the earlier slide (`gen=5` 26442 = `gen=3`);
no sends while the page was static; 0 warnings, 0 image misses, 0 snapshot failures.
- UI during cast: overlay and WebView `[0,0][1280,720]` (no `pageCastBar`, no heartbeat, no
status bar). Back: `page cast stopped`, `stop casting`, `image channel removed id=... gen=5`,
`session ending`, `session ended error=2161`, `page preview closed`; portrait rotation 0,
status "Page cast stopped.", 0 active app notifications.
- Video smoke test in the same build: `Video` toggle → picker → consent START NOW →
`page cast requested 1280x720 dpi=320 -> Basement TV`, `encoder started ... fps=30`, live channel
created, receiver fetched segments (state=4 → state=2 PLAYING); Back: `page cast stopped`,
`segmenter finished segments=6 dropped=0`, `live channel removed`, `page preview closed`,
portrait 0, status "Page cast stopped.".
- Not viewed: TV picture itself (camera off), so image fit and any gap between slide loads on
the TV are not visually confirmed. DMR reported the still image as PAUSED (state=3), pos 0.

**Checks:** 73 unit tests pass, `assembleDebug` OK, `lintDebug` 0 errors / 21 warnings (2 new
UseKtx style suggestions from the snapshot code).

**Cleanup:** cast stopped, app force-stopped, test server stopped (port 8099 closed), adb reverse
removed, `stay_on_while_plugged_in` restored to 0, `user_rotation` 0, temporary files removed,
Emby pid 6477 alive.

## 2026-12-31 — Session 12: Page cast smoothness + page-only capture (phone fix)

**User feedback:** the page-cast stream had "a lot of stopping and starting, not smooth" and
showed the whole phone screen while the goal is only the web page. User chose the phone-side
fix first (off-screen server renderer not started).

**What was wrong:**
- Capture mirrored the whole display, including the preview top bar and the phone status bar.
- Encoder ran at 15 fps with IDR requests every 2 s on wall clock; `LiveSegmenter` closed a
  segment at the next keyframe after 1.5 s, so segment lengths were uneven and the declared
  timeline did not track wall time.
- First fix (fixed 2 s boundaries, drop non-key frames after a boundary) gave steady 2.000 s
  EXTINF and ~26 fps, but an 18-minute run on Basement TV froze again and again: media status
  `state=2 rate=0.0` for ~10 s about every 2 minutes (one 48 s episode with ~5 s position
  jumps). The dropped frames left ~0.1–0.15 s PTS holes at every segment border.

**Fix:**
- `PageCastEncoder`: 30 fps, `KEY_REPEAT_PREVIOUS_FRAME_AFTER` (repeats the last frame on
  static pages), sync frame requested `SYNC_LEAD_US = 120 ms` before each 2 s grid point on the
  encoder PTS timeline (not wall clock).
- `LiveSegmenter`: a segment starts at the encoder keyframe nearest each 2 s grid point
  (`KEY_EARLY_US = 300 ms`) and ends at the next keyframe; all frames are kept and retimed
  linearly to fill exactly 2.000 s. Fixed `EXTINF` 2.000 s, continuous TS PTS, no dropped
  frames, no timeline gaps.
- `MainActivity` + layout: `pageCastBar` (title, Stop/Cast buttons) is hidden while casting
  and system bars are re-hidden every 750 ms and on window focus, so only the page fills the
  captured 1280x720 display. Stop with Back or Stop in the Cast notification; Preview keeps the
  bar with Cancel/Cast.
- Logging: `media status ... rate=<playbackRate> live=<start..end>`; SDK progress
  `progress pos=... rate=... state=... liveEnd=...`; segment `seq idx frames dur wall content keyOff
  bytes`; live playlist log adds `listed=` and `last=`.

**Verification (S7 edge, Basement TV only, logs only — camera off):**
- 7.7 min run (20:01–20:09, 234 segments): 464 `progress` samples, 459 at rate 1.0; only the
  2 startup samples had `state=2 rate=0`; position advanced 459.0 s in 461.0 s wall (~1.00x)
  with no rate-0 freeze; `media status` PLAYING rate=1.0; segments `dur=2000ms wall≈2000ms
  content≈2000ms keyOff≈209ms` (46–72 frames, ~26 fps), 0 warnings, 0 segment misses.
- UI during cast: WebView `[0,2][1280,720]`, no `pageCastBar`, no status bar. After Back:
  `page cast stopped`, `session ended error=2161`, `segmenter finished segments=16 dropped=0`,
  `live channel removed`, `page preview closed`, portrait rotation 0, status "Page cast
  stopped.", 0 active app notifications. TV picture not viewed (camera off).

**Checks:** 64 unit tests pass, `assembleDebug` OK, `lintDebug` 0 errors / 19 warnings.

**Cleanup:** cast stopped, app force-stopped, test server stopped, adb reverse removed,
`stay_on_while_plugged_in` restored to 0, temporary files removed, Emby pid 6523 alive.

## 2026-12-30 — Session 11: Live audio-only HLS wrapper (NPR) fixed for ID3-prefixed segments

**Context:** the camera is off for now (portal power ran out), so verification was done from
phone logs, Cast media status and proxy logs only (no camera view of the TV). The Chromecast
was still reachable.

**Bug found:** casting NPR's live audio-only HLS (`https://npr-hls.streamguys1.com/npr/live.aac/playlist.m3u8`)
through Proxy: master and `chunks.m3u8` were wrapped, but every wrapped segment failed with
`wrapped audio segment: no ADTS audio in l_4_...aac` -> 502 -> receiver IDLE error 4. Host
inspection showed each NPR `.aac` segment starts with two ID3v2.4 tags (122 bytes: PRIV
timestamps) before 141 ADTS frames (HE-AAC, 24 kHz core, stereo, 6.016 s).

**Fix:** `Adts.skipId3v2()` skips one or more leading ID3v2 tags (syncsafe size, footer
flag); `AudioHlsWrapper.extractAudio` strips them before the TS/ADTS checks. Two unit tests
added (`AdtsTest.skipsLeadingId3v2Tags`, `AudioHlsWrapperTest.extractsAdtsAfterLeadingId3Tags`).

**Re-verification (logs only, Basement TV):** wrapped master (213 bytes) and chunks playlist
(1050 bytes); 10 wrapped segments over ~50 s (`audioFrames=141 videoFrames=31 dur=6016ms
sr=24000`, ~80 KB each), one per new live chunk; media status 5 -> 4 -> 2 PLAYING with
`dur=-1`, `pos=6071`; clean stop (`session ended error=2161`). No camera confirmation of the
tv picture for NPR; the same icon-video wrapper was camera-verified earlier on `audio-hls.html`.

**Checks:** 62 unit tests pass, `assembleDebug` OK, `lintDebug` 0 errors / 17 warnings.

## 2026-12-30 — Session 10: Phase 5 — cast a page as live video + audio-only HLS icon wrapper

**User request:** build the Phase 5 features (cast a web page as a video stream; audio-only HLS
wrapped with a static headphones-icon H.264 track) and test them like the rest.

**Built (Feature A — page as video):** `pagecast/` (`PageCastEncoder`, `LiveSegmenter`,
`PageCastController`, `PageCastService`), `proxy/LiveHlsChannel`, `stream/` (`H264AnnexB`,
`TsMuxer`), overlay UI (`pageCastOverlay`, top-bar `pageCastButton`, `castHeartbeat`),
`LocalHttpProxy` live routes `/<token>/live/<id>/index.m3u8` + `seg<N>.ts`, manifest
`FOREGROUND_SERVICE_MEDIA_PROJECTION` + `PageCastService`, `testpages/site/pages/slideshow.html`.
Flow: preview overlay -> Cast -> DevicePickerSheet ("Page · host") -> MediaProjection consent ->
MediaProjection/VirtualDisplay -> Surface H.264 encoder (1280x720, 2 Mbps, 15 fps, sync frame
requested every 2 s) -> live segmenter (segments closed on keyframe after >=1.5 s) -> TS muxer
-> live HLS channel -> cast. API 29+ uses the foreground service; API 26 runs directly.

**Built (Feature B — audio-only HLS wrapper):** `stream/AudioHlsWrapper`, `stream/Adts`,
`stream/IconVideo`; proxy detects audio-only masters (`CODECS` all audio) and media playlists
(`.aac` URL or audio-only TS probe), rejects KEY/MAP/BYTERANGE/DISCONTINUITY, rewrites segments
to `/<token>/wraps?u=..&d=..&k=..`; each wrapped segment extracts ADTS AAC and muxes it with
cached still H.264 icon frames (black + white headphones icon) into MPEG-TS; `wrapPts` chains
PTS per playlist key.

**Bugs found while verifying Feature A on Basement TV:**
- 90 kHz conversion was 1000x too small (`* 90 / 1_000_000`); every segment started at the
  same PTS. Fixed to `µs * 9 / 100` in `LiveSegmenter` and `wrapPts`; added `LiveSegmenterTest`.
- Watchdog did not match the Cast session when the picker's route id differed from the Cast
  SDK device id; now matches id OR name + protocol + title.
- Receiver stopped requesting segments after 1–2 while still polling the playlist. Added proxy
  logging of live requests/misses; found the Chromecast Default Media Receiver now runs Shaka,
  which anchors its live edge on the newest segment of the first playlist it parses and can
  starve forever. Fix: first playlist waits for 3 segments and hides the newest one, later
  responses list everything; ring raised 8 -> 16 segments; `TARGETDURATION` = ceil(max EXTINF)
  + 1 (min 3), monotonic.
- Segment `EXTINF` used last-frame + frame duration although keyframes arrive on wall-clock
  sync requests, so the playlist timeline drifted ~20 % from the TS PTS and playback froze
  around 15 s. `LiveSegmenter` now uses the closing keyframe timestamp as the segment end
  boundary, so EXTINF matches the PTS deltas exactly.
- Overlay Stop only stopped the page cast, leaving the receiver polling a removed channel and
  the main UI on "Playing on Basement TV". Stop/Back now also call `castManager.stop()`.
- Samsung persisted the forced landscape as system `user_rotation`, so `UNSPECIFIED` left the
  main screen landscape; teardown now requests `SCREEN_ORIENTATION_PORTRAIT` explicitly.

**Verification (S7 edge, Basement TV only, camera + logs):**
- Page cast `slideshow.html`: overlay landscape (1280x720), consent dialog, TV showed the
  captured page with the clock advancing over 60+ s (camera 16:22:13 -> 16:22:36; earlier run
  16:18:17 -> 16:18:40), receiver fetched every segment continuously (44+ fetches, 0 misses),
  state=2.
- Stop from overlay: `page cast stopped`, `session ended error=2161`, `live channel removed`,
  `page preview closed`; TV returned to home; main screen portrait with "Page cast stopped.",
  Cast disconnected, 0 notifications, Emby pid unchanged.
- Audio wrapper via `audio-hls.html`: `audioOnly=true`, `wrapped audio HLS playlist`,
  `wrapped audio segment audioFrames=86-87 videoFrames=10-11` for every segment; camera showed
  the white headphones icon on black at 12 s, 26 s, 46 s; position reached 80.8 s of 90 s and
  ended IDLE; UI "Cast stopped.".
- Unit tests 60 pass, `assembleDebug` OK, `lintDebug` 0 errors / 17 warnings.

**Unverified / notes:** page cast is video-only (no page audio on API 26); capture includes
preview top bar + status bar; AirPlay/DLNA page cast and wrapper untested; API 29+
`PageCastService` path not run on hardware; NPR live audio-only HLS not re-tested with wrapper.

**Cleanup:** cast stopped, app force-stopped, test server stopped, adb reverse removed,
`stay_on_while_plugged_in` restored to 0, temporary camera/UI files removed, app left installed.

## 2026-12-30 — Session 9: Camera + log playback confirmation for all synthetic video pages

**User request:** use the current setup to confirm video playback for all synthetic test pages,
including login-required.

**Result (Basement TV only, Proxy mode, 30 s test video; camera frames at ~4 s and ~9 s, plus
`media status` logs and proxy logs for each cast):**
- Played with moving test video on the TV: simple (MP4), hls (master+high), encrypted
  (AES-128), fmp4 (`EXT-X-MAP` init.mp4 + .m4s), relative, iframe, multi, click-to-play,
  hotlink (Referer), token, nocors, and login-protected VIP (HLS master+high and MP4).
- VIP flow: share vip.html -> redirect to /login (no candidates) -> Sign in icon -> overlay
  login demo/demo123 (user prefilled, password typed, Enter submits) -> VIP page in overlay ->
  Done -> re-sniff detected 4 streams with `cookie(len=34)` -> casts sent the cookie upstream
  (proxy profile `cookie(len=34)`), protected segments/MP4 200 from the test server, state=2
  PLAYING. Stop worked after every cast; notification count 0.
- DASH `.mpd`: NOT playable on Chromecast. Manifest fetched 200 (`application/dash+xml`), load
  accepted, then MediaStatus `state=1 idle=4` (error); camera shows the cast error icon.
  Recorded as a limitation. The app panel shows "Connected" because error-idle maps to IDLE.
- blob.html: no candidates (expected, no cast).
- AES-128 bug found and fixed: the first cast went to IDLE error 4; `enc.key` was 18 bytes
  (the receiver rejects an AES key that is not 16 bytes). Changed `server.py` to a 16-byte key
  (`casttoalldemokey`), regenerated media; re-cast reached PLAYING and the camera showed video.

**Other findings / notes:**
- Test harness: clear both `/sdcard/ui.xml` and the local pulled copy before each dump (a failed
  dump returned a stale device sheet); pair candidate cards by node order because the 4th
  card's Cast button is off-screen on multi.
- Camera framing changed after a host restart; new TV crop `crop=270:180:560:540,scale=810:540`
  on 1280x720. A `nohup` test server started inside a finished terminal command gets killed;
  use a managed background process.
- One transient: the first VIP HLS cast after login got no load callback for 30 s; the retry
  loaded in 3.4 s.

**Changes:** `testpages/server.py` (16-byte AES key), `testpages/site/pages/dash.html` +
`testpages/README.md` (DASH note, log format), docs (`README.md`, `agents.md`, `todo.md`,
`history.md`). No app code changes; build19 remains current (37 tests, lint 0 errors).

**Cleanup:** cast stopped, notification 0, stay-on restored, reverse removed, test server
stopped, temp camera frames removed.

## 2026-12-30 — Session 8: Endless/live stream check (NPR) and audio-only HLS wrapper plan

**Questions from user:** (1) can audio-only HLS be wrapped in a video stream so the TV shows
the audio icon, and (2) will endless streams such as NPR's live web stream work?

**NPR stream checks (host curl):**
- `https://npr-ice.streamguys1.com/live.mp3` -> HTTP 200 `audio/mpeg`, ICY headers (96k),
  endless body.
- `https://npr-ice.streamguys1.com/live.aac` -> `audio/aacp` (64k), endless.
- `https://npr-hls.streamguys1.com/npr/live.aac/playlist.m3u8` -> master with one audio-only
  variant (`CODECS="mp4a.40.2"`), chunk playlist is live (MEDIA-SEQUENCE, .aac segments,
  TARGETDURATION 7).

**Live casts on Basement TV via Proxy (camera + logs):**
- Live MP3: shared the direct URL, candidate Audio `live.mp3`; cast loaded and reached state=2
  PLAYING with `dur=-1`, position advancing; phone panel showed Playing on Basement TV.
  Camera frames at 4, 15, 30 s showed the headphones artwork, title and progress line.
  Stop OK, notification 0.
- Live HLS: candidate HLS `playlist.m3u8`; cast loaded, PLAYING, `dur=-1` (position reached
  ~59 s in the first run before stop), stop OK. Camera frames at 8 and 20 s were BLACK
  (audio-only HLS limitation, same as the local test stream).
- Camera note: the view changed to a wider room shot; new TV crop is `330x230 at 557,275`
  (old crop showed wood). A full-frame capture locates the TV.

**Plan for audio-only HLS (added to todo.md Phase 5):** wrap the audio in a video stream with a
static H.264 still frame (black + white headphones icon), serve it as HLS from the proxy;
reuse the Phase 5 encoder/packager pipeline. Progressive audio (including live MP3/AAC) already
shows the artwork and needs no wrapper.

**Code changes:** none this session (docs only: README, agents.md, todo.md, history.md).
Build19 remains current: 37 tests, lint 0 errors.

**Cleanup:** cast stopped, notification 0, stay-on restored to 0, camera temp frames removed,
app left installed, no test server running.

## 2026-12-30 — Session 7: TV camera verification and audio visual tuning

**Setup:** user aimed the laptop camera (`/dev/video0`) at Basement TV; only Basement TV was
cast to. Frames captured with ffmpeg (crop 330x230 at 580,450, scaled 3x), alongside Cast
media-status logs. Test media lengthened in `testpages/server.py`: sample video 8 s -> 30 s;
audio.m4a, audio.mp3 and audio-only HLS 8 s -> 90 s (46 segments). Server rerun with `--regen`.

**Findings (camera + logs):**
- M4A via Proxy (90 s): TV shows the black screen with the white headphones artwork and title
  from t=1 s through t=75 s. Before a cast the TV shows the Chromecast Backdrop.
- MP3 via Proxy: artwork at 2, 8, 16 s. Local MP3: artwork at 3 s (and icon/title on the
  audio card confirmed in the phone screenshot).
- Audio-only HLS was BLACK on TV. HLS had been excluded from artwork; changed
  `MainActivity.wantsArtwork(kind)` (`AUDIO` or `HLS`), Cast adds `WebImage` whenever
  `artworkUrl != null`, AirPlay sends artwork bytes for `isAudio || isHls`. After the change
  the Chromecast fetches `/art` twice and status reaches PLAYING, but the TV still stays
  black: Default Media Receiver treats HLS as video and ignores metadata artwork. Video HLS
  still displays fullscreen with the artwork metadata attached (regression checked).
- Added `media status state=... idle=... pos=... dur=...` debug log in
  `GoogleCastBackend.updateFromMediaStatus`: 5=LOADING, 4=BUFFERING, 2=PLAYING.
- Test harness lesson: `uiautomator dump` can fail during a playing cast and leave the old
  `/sdcard/ui.xml`; that looked like the device picker reopening on its own and caused false
  `pick failed` / `stop not found` results. Casts were actually starting and playing. Delete
  the file before dumping; stop via the panel button (content-desc Stop casting, ~652,1112).

**Audio visual status:** progressive streams and local audio -> headphones artwork reliable on
Chromecast TV. Audio-only HLS -> black screen on Chromecast (receiver limitation, not fixable
with metadata; a future Phase 5 video pipeline could render the icon into frames). AirPlay and
DLNA artwork remain untested on real receivers.

**Checks:** build17 (wantsArtwork + artwork metadata for HLS): 37 tests pass, assembleDebug
OK, lint 0 errors. build18 adds the status debug log (assembleDebug OK; full check rerun
before commit).

**Cleanup:** cast stopped, server stopped, adb reverse removed, stay-on restored to 0,
temporary MP3 and MediaStore entry removed, camera frames deleted. App left installed.

## 2026-12-30 — Session 6: Audio casting support (streaming + local) and audio artwork

**Scope:** user asked to expand support for streaming audio and local audio files, and to show
an audio icon on a black background on the display. The third-phase idea (casting the actual
web page as a video stream via on-device capture/encode/proxy, no third-party dependency) was
recorded as Phase 5 in `todo.md`; not built in this session.

**App changes:**
- New `ic_audio.xml` (white headphones), `bg_audio_icon.xml` (black rounded square), and
  `util/AudioArtwork.kt` which renders a 640x640 black PNG with the white icon on the device
  (cached; no image files shipped).
- `LocalHttpProxy`: new route `GET/HEAD /<token>/art` (token-protected, CORS,
  `Cache-Control: public, max-age=86400`, debug log `served audio artwork len=N`);
  `Session.artworkUrl`.
- `CastMedia`: `artworkUrl` field + `isAudio`. `MainActivity.resolveForCast` gives local and
  proxied audio the proxy art URL; Direct audio starts the proxy only to host artwork.
- `MainActivity.renderCandidates` + `item_candidate.xml`: headphones icon on audio cards.
- Google Cast: audio loads use `MediaMetadata()` + title + `WebImage(artUrl)` (SDK 23.0.0 has no
  METADATA_TYPE_* constants).
- AirPlay: media3 `MediaMetadata` title + `artworkData` (PNG bytes, read by airkast's
  HandoffPlayer) + `artworkUri`; `@androidx.annotation.OptIn(UnstableApi::class)` needed for
  `setArtworkData`.
- DLNA: `upnp:albumArtURI` in DIDL-Lite when `artworkUrl` is set; new unit test for the tag and
  its double-escaping inside `CurrentURIMetaData` (37 tests total).

**Test pages:** server now also generates `audio.mp3` and an audio-only HLS set
(`hls/audio/`); new `audio.html` (M4A + MP3) and `audio-hls.html`; `vip.html` gained
`/vip/audio.m4a`. Curl checks: pages/media 200, VIP audio 403 without cookie / 200 with login.

**Phone verification (S7 edge, Basement TV only):**
- `audio.html`: two **Audio** candidates with the black headphones icon (`p40`).
- `audio.m4a` via Proxy: load accepted, `audio=true`, Chromecast fetched `/art` twice
  (`served audio artwork len=10403`), `stream 206 audio/mp4`, playing 0:06/0:08 (`p41`),
  stop OK.
- `audio-hls.html`: HLS candidate, cast via Proxy: playlist rewritten, segments 000-004 fetched
  by Chromecast, playing 0:06/0:08 (`p42`), stop OK.
- Local MP3: pushed `audio.mp3` to Download, MediaStore id 80187. First adb harness attempt
  (`am start --eu EXTRA_STREAM`) produced a 404 because adb did not grant URI read (logcat:
  MediaProvider SecurityException). Re-ran with `am start -f 0x1 -a VIEW -d content://...`:
  candidate `cast-to-all-audio.mp3` with icon; cast to Basement TV -> artwork fetched twice,
  `Proxy: local 206 len=96906 mime=audio/mpeg`, playing 0:02/0:08 (`p48`), stop OK.
- Not observed directly: the TV screen visual (only confirmed the receiver fetched `/art` and
  played). AirPlay/DLNA artwork wiring is untested on real receivers.

**Checks:** 37 unit tests pass, `assembleDebug` OK, lint 0 errors / 17 warnings (build16.log);
APK installed on the phone (build 16).

**Cleanup:** test server stopped, adb reverse removed, stay-on restored to 0, temporary
MediaStore audio entry and downloaded test mp3 removed, app left installed.

## 2026-12-30 — Session 5: GitHub repo, synthetic test pages, login/session carryover

**User rules:** use **Basement TV** for all casting tests; never cast to the other Chromecast.

**GitHub:** sanitized docs (removed serial, LAN IP, other-service names, renamed the other TV),
`git init -b main`, initial commit `46f81fc`, created public repo
https://github.com/Spuds0588/cast-to-all (MIT) and pushed `main` (`gh` CLI, account Spuds0588).
`.gitignore` excludes build output, `.gradle/`, `.kotlin/`, `local.properties`, keystores,
`testpages/media/`, `__pycache__/`, `.freebuff/`, and the local planning notes markdown.

**Synthetic test pages (`testpages/`):** `server.py` (stdlib only, binds 127.0.0.1:8099) +
`site/` pages + `README.md`. First run generates ~2.4 MB media with ffmpeg into
`testpages/media/` (gitignored): 8 s color-bar `sample.mp4`, `audio.m4a`, multi-variant HLS
(master + high/low relative URIs), AES-128 HLS (key URI + key file), fMP4 HLS (init.mp4 +
.m4s), DASH manifest, plus scenarios: login/session pages (`demo`/`demo123`, `cta_session`
cookie), Referer-protected `/hls/hotlink/`, query token `/hls/token/` (`token=SECRET123`
appended to every child URI), no-CORS `/nocors/hls/`, Range support, click-to-play, blob.
Verified every route with curl (pages, 206 Range, CORS on/off, hotlink 403/200, token 403/200,
vip redirect/403/200 with cookie, login 302+Set-Cookie, bad login 401, logout 302).
The server stopped cleanly after testing; media can be regenerated with `--regen`.

**Login / session carryover (YAGNI design):**
- Hidden sniffer already captured `Cookie` via request headers or `CookieManager.getCookie`.
  Added a top-bar Sign in icon -> full-screen Dialog overlay with its own WebView sharing the
  same WebView cookie jar. Done closes the overlay and re-sniffs the original page; Back goes
  back in the overlay first; Cancel closes without reload. No browser UI added.
- `freshHeaders()` merges a fresh `CookieManager` cookie at cast/Open time.
- `LocalHttpProxy.setProfile(headers, host)`: stores `cookieHost`; Cookie is only sent upstream
  when the upstream host matches `cookieHost` (prevents leaking session cookies to CDNs).
- New strings/layout: `dialog_sign_in.xml`, `ic_login.xml`, sign-in strings; lint clean.
- Unit test for query preservation on relative child URIs; 36 tests pass; lint 0 errors /
  14 warnings; build14 installed on the S7 edge.

**Real-device verification (S7 edge, Basement TV only):**
- `vip.html` without login -> WebView follows 302 to `/login`, no candidates; Sign in icon ->
  overlay -> demo/demo123 -> VIP page loads -> Done -> `sniff page .../vip.html` -> detected
  VIDEO `/vip/sample.mp4`, HLS `/hls/vip/master.m3u8`, HLS `/hls/vip/high/index.m3u8`, all with
  `cookie(len=34)`. Cast master to Basement TV -> proxy profile `cookie(len=34)` -> connected,
  load accepted -> Chromecast fetched rewritten master/variant/segment through proxy (all 200).
- Batch sniff of all pages: click-to-play auto-click detected HLS; hotlink/token/encrypted/
  fmp4/nocors/multi/iframe/relative/dash detected; blob produced no candidates (expected).
- Casts to Basement TV: hotlink (Referer injected -> 200; first attempt hit a transient
  `session ended error=2156` while the prior session was closing, immediate retry worked),
  token chain (master/variant/seg 200 with `?token=SECRET123`), AES-128 (playlist + `enc.key` +
  segment fetched via proxy), nocors (proxy supplies CORS, plays). Stops worked; notification 0.
- One scripted stop tap missed between casts (encrypted stayed active until the next cast reused
  the session); manual stop after hotlink confirmed clean state.

**Cleanup:** adb reverse removed, phone stay-on setting restored to 0, `/sdcard/ui.xml` removed,
other services untouched (still running), app left installed, host test server stopped.

**Follow-ups:** fMP4 pages list `init.mp4` as a Video candidate (consider filtering init
segments); DASH cast playback not tested; AirPlay/DLNA still need real receivers; release
signing + APK + `v0.1.0` tag not done yet.

## 2026-12-30 — Session 4: Real-hardware testing (Samsung Galaxy S7 edge, Android 8.0)

**Device:** Samsung Galaxy S7 edge (SM-G935T, `hero2qltetmo`), Android 8.0.0 / API 26, arm64-v8a,
USB debugging enabled, Wi-Fi LAN. Screen override 720x1280 @ 320 dpi (same as emulator, so
tap coordinates matched). First ADB attempt showed the phone only in MTP mode; user enabled USB
debugging. The phone also runs other personal services — only the debug APK was installed; no
settings, data, or other app state were changed. Temporary test changes on the phone (all reverted):
`settings put global stay_on_while_plugged_in 7` during testing (original 0, restored), test file
`/sdcard/Download/casttoall_test.mp4` pushed then deleted (MediaStore entry gone), `adb reverse
tcp:18080` removed, `ui.xml`/screenshots cleaned, host test server stopped. App left installed.

**Chromecasts on LAN:** "Basement TV" (Chromecast) and "Test Chromecast" (Chromecast HD). No
AirPlay or DLNA MediaRenderer devices were listed (DLNA SSDP saw 4–5 locations, none parsed as
MediaRenderer).

**Verified on the S7 edge (no crashes, AndroidRuntime empty throughout):**
- Launch: black/white UI, status bar white; startup logs (Cast discovery, airkast scanning,
  media3 session ready, DLNA SSDP scan).
- Share ingress `ACTION_SEND text/plain` (direct HLS link and a local test page via adb reverse):
  candidates render; sniffer detected VIDEO+HLS with headers; Desktop UA toggle reloads and
  re-sniffs (deduped).
- Device picker: two Chromecasts with protocol labels; tap "Test Chromecast" connected.
- Google Cast, proxy HLS: connect (`connected to Test Chromecast (Chromecast HD)`), `load accepted
  by receiver`, Chromecast fetched rewritten master/variants/segments via phone proxy
  (`rewrote HLS playlist`, `stream 200 ... len=5312128/1915156/13184440`), now-playing panel
  (title, `Playing on Test Chromecast · Chromecast`, pause/stop, seek bar 0:03 / 10:34).
  Pause -> `Paused on ...` + play icon; resume -> `Playing on ...`; seek bar tap -> 6:09;
  stop -> `stop casting`, `session ending`, `session ended error=2161`, notification removed.
- Direct mode: candidate mode set proxied=false; cast to Test Chromecast loaded the mux URL
  directly, accepted; stop worked.
- Local file: File button -> DocumentsUI -> temporary 517 KB test mp4 -> candidate
  "casttoall_test.mp4 / Local file · served over Wi-Fi" -> cast to Test Chromecast ->
  `Proxy: local 206 len=517278 start=0 end=517277 mime=video/mp4`, playing 0:00/0:10.
- Background casting: Home -> cast keeps running, notification 4201 (channel casting,
  `casttoall_test.mp4 / Streaming to Test Chromecast`) present; expanded shade -> STOP action ->
  `stop requested from notification`, `stop casting`, session ended, notification cleared.
- External handoff: Open on local candidate launched Samsung video player (test pattern played);
  Open on HLS candidate launched external player playing Big Buck Bunny via the proxy.

**Issues found & fixed (build12: tests + assembleDebug + lint all green; reinstalled):**
1. Keyboard appeared after share intent and covered the stream list (`urlInput.setText` gave it
   focus). Fix: `openUrl()` calls `hideKeyboard()` (hides IME + clears focus); manifest
   `windowSoftInputMode="stateAlwaysHidden|adjustResize"`. Verified: share -> list visible,
   `mInputShown=false`.
2. Stale status text after stopping a cast (still showed "Streaming via local proxy on ...").
   Fix: `MainActivity` tracks last active cast; when it becomes null cleanly (errors blank) sets
   `Cast stopped.` Verified on phone after stop.

**Notes:**
- Screen timed out on the phone and showed the swipe-only lock screen; woke with `input keyevent
  224` + swipe up. Temporary `stay_on_while_plugged_in=7` during tests, restored to 0.
- `adb shell uiautomator dump` sometimes returned empty on the phone (chooser/player transitions);
  screenshots were used instead.
- No AirPlay/DLNA receiver available on the LAN, so those protocols and AirPlay PIN dialog remain
  unverified on hardware.

## 2026-12-30 — Session 3: Emulator smoke test + fixes

**Setup:** `handheld-phone` AVD (Android 16 / API 36, x86_64, google_apis), headless with
`-no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot-save`. `emulator
-accel-check` reported KVM usable (user is not in the `kvm` group but the device is usable).
Host test page served via `python3 -m http.server 18080 --bind 127.0.0.1`; emulator reached it
through `adb reverse tcp:18080 tcp:18080` (plain `10.0.2.2:18080` was refused in this emulator).

**Verified on the emulator (no crashes, AndroidRuntime empty throughout):**
- Install + cold launch on the black/white UI; startup logs: `Ingress: Cast to All started`,
  `Cast: start discovery`, airkast `scanning`, `AirPlay: playback service ready`, DLNA SSDP scan.
- Share-sheet ingress (`ACTION_SEND text/plain`) cold and warm: direct media link becomes a
  candidate. Page URL loads in the hidden WebView; sniffer detected the page's mp4 + HLS master
  + a variant requested by the hidden video element (3 candidates, deduped, headers captured).
- Proxy/Direct toggle and badges (Video/HLS, source subtitle).
- Logs dialog, device picker bottom sheet (shows no-devices hint + scanning status).
- Discovery lifecycle: starts on `onStart`, stops on `onStop` (no SSDP scans after Home).
- **Proxy end-to-end** (via `adb shell toybox nc` to the on-device proxy; token read from the UI
  `EditText` after an Open handoff, never logged):
  - `OPTIONS` preflight -> 204 with `Access-Control-Allow-Origin: *`, methods, headers, max-age.
  - Wrong token and missing/malformed token -> 403.
  - Master playlist -> 200, rewritten (5 variant URLs through proxy), CORS headers,
    `Content-Type: application/vnd.apple.mpegurl`.
  - Variant playlist -> 200 rewritten (64 segment URLs).
  - Segment `Range: bytes=0-1023` -> 206, `Content-Range: bytes 0-1023/1915156`, 1024 bytes.
  - Proxy logs: `rewrote HLS playlist (...)` and `stream 206 ... range=bytes=0-1023`.

**Findings / fixes:**
- "Open" external-player chooser listed Cast to All itself (its VIEW filter matches media URLs),
  and picking it fed the proxy URL back into the app as a candidate. Fixed in `MainActivity`:
  chooser gets `Intent.EXTRA_EXCLUDE_COMPONENTS` with our `MainActivity` component. Rebuilt
  (tests + lint still green) and re-verified the chooser no longer offers Cast to All.
- Test page's `/media/big_buck_bunny.mp4` returned 404 from the test server; proxy correctly
  surfaced upstream 404s in logs (not an app bug).
- Emulator shows "System UI isn't responding" once right after boot (emulator slowness, not app).

**Still unverified (needs real devices):** actual Google Cast / AirPlay / DLNA connections and
playback controls, keep-alive notification with an active cast, AirPlay PIN/password dialog,
local file picker + `/local` route, seek bar, background casting.

**Next:** real-hardware testing on the user's older Android phone via ADB.

## 2026-12-30 — Session 2: Full implementation, tests, lint, docs

**Goal:** Finish the MVP v1 implementation, compile the real code, add unit tests, pass lint,
and prepare for the on-device step.

**Built / written (in addition to Session 1 skeleton):**
- Resources: complete black/white theme, layouts, drawables, vector icons, launcher adaptive icons
  (with monochrome tag), strings.
- Kotlin: `CastToAllApp`, `MainActivity`, `DevicePickerSheet`, `cast/*` (CastModels, CastBackend,
  CastOptionsProvider, GoogleCastBackend, AirPlayBackend, AirPlayPlaybackService, DlnaBackend,
  DlnaSoap, CastKeepAliveService, CastManager), `proxy/*` (LocalHttpProxy, HlsPlaylistRewriter,
  HttpRange), `sniffer/*` (MediaCandidate, SnifferEngine), `util/*` (AppLog, NetworkUtils,
  MediaTypes).
- Unit tests (35): `HlsPlaylistRewriterTest`, `HttpRangeTest`, `MediaUrlMatcherTest`,
  `DlnaXmlParserTest`, `DlnaSoapTest`, `SsdpResponseParserTest`.
- `README.md`, MIT `LICENSE`.

**Compile errors found & fixed:**
1. `GoogleCastBackend.kt`: `SessionManagerListener.onSessionStarted` / `onSessionResuming`
   overrides had `sessionId: String?` — in Cast 23.0.0 the parameter is `@NonNull String`.
   Changed to non-null (verified with `javap`).
2. `MediaMetadata.Builder` does not exist in `play-services-cast:23.0.0` (no Builder inner class
   at all). Replaced with `MediaMetadata().apply { putString(MediaMetadata.KEY_TITLE, title) }`
   (verified constructors/methods with `javap`).

**Test failure found & fixed:**
- `DlnaSoapTest.parseHmsHandlesInvalidInputs` expected `00:00:01.5` -> 1500 ms, but
  `DlnaSoapParser.parseHms` dropped fractional seconds. Parser now converts up to 3 fractional
  digits to milliseconds. All 35 tests pass.

**Lint (first run: 2 errors, 29 warnings):**
- Fixed `MissingLeanbackLauncher` + `ImpliedTouchscreenHardware`: removed the unused
  `android.software.leanback` uses-feature (app is a phone app, not Android TV).
- Cleaned warnings: `tools:ignore="ExportedService"` on `AirPlayPlaybackService` (intentionally
  exported for media3 controllers), KTX `toUri()` in `MainActivity` and `LocalHttpProxy`, removed
  unused resources (`ic_open_external`, `surface_raised`, `source_local`, `sheet_scanning_some`,
  `sheet_connecting`, `device_detail_unknown`), removed root `android:background` overdraw,
  bumped 10sp labels to 11sp, added monochrome adaptive icon tag.
- Final: **0 errors, 14 warnings** (accepted: dependency update notices for pinned versions,
  `OldTargetApi` for targetSdk 35, `DataExtractionRules` notice, item ripple overdraw, plurals
  notices, Gradle update notice). Build, tests, lint all pass.

**Docs:** Rewrote `agents.md` with the real toolchain (AGP 9.3.1 + Kotlin 2.4.21 +
`builtInKotlin=false` + `newDsl=false`, compileSdk 37, minSdk 24), verified airkast/Cast API facts
(no `MediaMetadata.Builder`, non-null sessionId, media3 MediaController starts the airkast
service, `mediaRouteButtonTint`), build commands, and constraints. Added `README.md` + MIT `LICENSE`.

**Unverified / next:**
- No on-device or emulator run yet. KVM acceleration is not available to this user (`kvm` group
  not joined), so emulator smoke test is skipped; real hardware via ADB is next.
- Runtime behaviors pending device check: service startup/notification, proxy reachability from
  TV, HLS rewrite in real players, Cast/AirPlay/DLNA flows, UI on device.

## 2026-12-30 — Session 1: Research & skeleton

- Read the support doc/spec (`chat-exploring-open-source-quickcas-...md`). MVP scope: ingress ->
  hidden WebView sniffer -> local proxy -> Cast/AirPlay/DLNA + external player + logs. Non-goals:
  browser UI, DRM bypass, screen mirroring, transcoding, Compose/Hilt/Room/RxJava.
- Renamed codename ShareCast -> **Cast to All** (`dev.casttoall.app`), tags `CastToAll:<Module>`.
- Downloaded and inspected airkast 0.6.0, Cast SDK 23.0.0, media3, mediarouter AARs in
  `/tmp/castresearch` (javap) to confirm APIs. Key findings:
  - airkast: `Airkast(context){logger=...}`, `ReceiverDiscovery(context, logger)`, `AirkastPlayer(context, airkast)`,
    `AirkastSessionService`; connect a media3 `MediaController` (SessionToken for the service) to
    start the playback service; `.mpd` unsupported; connection states
    Idle/Connecting/AwaitingSecret/Connected/Streaming.
  - Cast 23.0.0: must implement `com.google.android.gms.cast.framework.OptionsProvider` (no
    `CastOptionsProvider` class); register via meta-data; Default Media Receiver id from
    `CastMediaControlIntent`; discovery via `CastContext.mergedSelector` + `MediaRouter`.
- Created `agents.md`, `todo.md`, `history.md`; Gradle project skeleton; wrapper.
- Toolchain fixes during skeleton build:
  - Cast 23.0.0 has Kotlin 2.4 metadata -> AGP built-in Kotlin 2.2.10 failed -> switched to KGP
    2.4.21 with `android.builtInKotlin=false`.
  - KGP 2.4.21 incompatible with AGP 9 new DSL -> `android.newDsl=false`.
  - airkast 0.6.0 requires compileSdk 37 -> raised from 36.
  - Cast 23.0.0 requires minSdk 24 -> raised from 23 (spec deviation recorded).
  - Removed `preferenceTheme` item (resource not found).
