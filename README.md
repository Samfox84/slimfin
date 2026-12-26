# SlimFin

A fast, minimal [Jellyfin](https://jellyfin.org) client for Fire TV Sticks
and Android TV - built for old, slow devices.

**Download:** [SlimFin.apk](https://raw.githubusercontent.com/Samfox84/SlimFin/apk/SlimFin.apk)
(Downloader address: `raw.githubusercontent.com/Samfox84/SlimFin/apk/SlimFin.apk`)

## What it does

- **Continue**, **Films** and **TV Shows** - small posters, nothing else.
- Shows → seasons → episodes, with watched and resume marks.
- Plays the file as it is whenever the device can (direct play, the lightest
  for an old stick); otherwise the server converts it to H.264/AAC.
- Resume where you left off; progress is reported back to Jellyfin.
- **Subtitles on by default**, including external `.srt` files (e.g. from
  Bazarr). The remote's **Menu (☰)** button cycles them / turns them off.
- Sign in with **Quick Connect** (type a code on your phone) or a password.
- **Checks for updates every time it starts**, and from Settings; updates
  install inside the app.

## Why it's quick

Plain Android views (no Compose, no animations beyond a small focus zoom),
posters fetched at TV-thumbnail size in a low-memory format and cached on
disk, Media3/ExoPlayer for playback, and a 1 MB APK.

## Remote

| Button | Lists | Playing |
|---|---|---|
| Arrows / Select | Move / open | Show controls |
| ◀ ▶ | - | Back 10 s / forward 30 s |
| Play/Pause | - | Pause / resume |
| Menu ☰ | - | Cycle subtitles |
| Back | Back | Stop |

## Requirements

Android 5.1+ / Fire OS 5+ (2nd-gen Fire TV Stick and later), Jellyfin 10.10+
(tested against Jellyfin 12.4).

## Building

`./gradlew assembleRelease` with the Android SDK. A release is signed with the
key named in `keystore.properties` (not in git).

## Releases

Each build goes on the `apk` branch as `SlimFin.apk`, with its version in
`version.json`; installed copies offer it on their next start.

## Licence

GPL-3.0. Not affiliated with the Jellyfin project.
