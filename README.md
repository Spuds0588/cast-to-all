# Cast to All

**Cast anything from your phone. Use the TV you already have.**

Cast video, audio, web pages, slides, photo and video galleries, your screen, live camera and
network files from Android to **Chromecast**, **AirPlay 2**, and **DLNA** displays. No app on
the TV. No account. No ads.

[Download v1.1.0 APK](https://github.com/Spuds0588/cast-to-all/releases/download/v1.1.0/cast-to-all-v1.1.0.apk)
· [Home page](https://spuds0588.github.io/cast-to-all/)
· [User guide and reference manual](USER_GUIDE.md)

## Why Cast to All

- **One app, three protocols.** Google Cast, AirPlay 2, and DLNA/UPnP in a single lean Android
  utility. Send to the screens and speakers you already own, including Sonos.
- **Cast from the web, even when direct casting fails.** Find streams on a page, pass them
  through a local proxy, add the right headers, and sign in to protected pages.
- **Cast shared video links.** Share or paste a link from YouTube, Vimeo, Dailymotion,
  Twitch, TikTok, Facebook, Instagram, X, Reddit, or Streamable. Cast to All looks up the
  playable video directly (including Facebook `fb.watch` and `/share/` links), so shared
  YouTube links work instead of showing no streams.
- **Cast the whole room.** Send one stream to several Chromecast and DLNA displays at once.
- **Present from your phone.** Turn web pages, PDF and PowerPoint files, and OpenOffice
  Impress slides into slides on the TV, show photos as a gallery that flips by swipe or plays
  on its own, or play several videos as an auto-play gallery.
- **Go live.** Mirror your screen with sound, or stream the camera and microphone with a live
  preview.
- **Play your own files.** Cast local media, or browse an SMB2/SMB3 network share on a
  computer, NAS, or router and pick a file.
- **Check network.** Map the displays on a network, send test and warning images, stop or block
  casts on one display or all of them, and run a read-only display audit with logs and stream
  preview. Built for AV admins and white-hat testers.
- **No clutter.** Free, open source, MIT licensed, with no ads, accounts, analytics, or
  trackers.

## Pick a source

| Source | What it does |
| --- | --- |
| **Video** | Find video on a page or link, or cast a network share |
| **Audio** | Find audio on a page or link, or cast a network share |
| **Web page** | Show a web page on the TV as slides (Chromecast) |
| **Slides / PDF** | Show a PDF, PowerPoint, or OpenOffice Impress file as slides (Chromecast) |
| **Images** | Show one photo or a gallery with swipe and auto-play (Chromecast) |
| **Videos** | Play several videos as an auto-play gallery (Chromecast) |
| **Local file** | Play a video or audio file from this phone |
| **Share screen** | Mirror the phone screen with sound |
| **Camera** | Stream the camera and microphone live |
| **Check network** | Find displays, send test images, stop or block casts, audit displays |

You can also share a link or file to Cast to All from Chrome, Firefox, Brave, or any other app.

## Get started in three steps

1. **Pick a source.** Open the app and choose one of the ten source cards, or share a link
   or file to Cast to All from another app.
2. **Choose what to cast.** Paste a page or stream link, pick a file, browse a network share, or
   set up the camera preview. The app lists the streams it finds.
3. **Pick your displays.** Select one or more Chromecast or DLNA displays, or one AirPlay 2
   receiver, and tap cast. Playback controls stay in the app and in the notification.

## Requirements

- Android 7.0 (API 24) or newer.
- Phone and display on the same Wi-Fi or LAN.
- Google Play Services on the phone for Chromecast discovery.

## Download

- **Release:** [Cast to All v1.1.0](https://github.com/Spuds0588/cast-to-all/releases/tag/v1.1.0)
  (signed APK, 15.0 MB)
- **Source:** clone this repository or download the ZIP. Build steps are in the
  [user guide](USER_GUIDE.md#build-from-source).

Cast to All is at version 1.1.0. Version 1.1.0 adds shared video links, PowerPoint slides,
image galleries, and auto-play video galleries, and is verified on Chromecast hardware.
AirPlay and DLNA paths are implemented but were not tested on real receivers. Full test notes
are in the [user guide](USER_GUIDE.md#known-limitations).

## Full documentation

This README is the short version. For every feature, step, limit, and test note, read the
**[Cast to All user guide and reference manual](USER_GUIDE.md)**. It covers:

- Every source in detail, the local proxy, and sign-in
- Network shares, camera layouts, screen share, and multi-display casting
- The complete **Check network** reference
- Known limitations and verification status
- Building from source, test pages, and the project layout

## Credits and license

Cast to All is MIT licensed — see [LICENSE](LICENSE). Third-party components and full notices
are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), with logo attribution in
[branding/README.md](branding/README.md).

The broadcast-tower logo is Denali Design's `broadcast-tower-solid` from SVG Repo (MIT,
Copyright 2020, Verizon Media). AirPlay is a trademark of Apple Inc. Cast to All is not
affiliated with, endorsed by, or sponsored by Apple, Google, or the DLNA organization.
