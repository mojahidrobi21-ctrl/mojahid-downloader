# Mojahid Downloader

Android video/audio downloader by **Mujahid**. SnapTube-style flow: tap
**Share** in YouTube / Facebook / TikTok / Instagram / Telegram (or almost
any app), pick **Mojahid Downloader**, choose a format (144p–4K or
MP3/M4A audio), and it downloads at full internet speed.

## Features

- **Share-sheet flow** — no copy-paste needed (paste box kept as backup)
- **Formats**: 144p up to 4K (whatever the source offers) + MP3/M4A audio,
  file size shown before download
- **Turbo download**: aria2c multi-connection (4/8/16, default 8) +
  yt-dlp concurrent fragments, no app-side speed limit, background
  download with notification, pause/resume/cancel, auto-retry on network
  drops, live speed + % + ETA
- **আমার ভিডিও (My Videos) library**: downloaded files inside the app
  (thumbnail, size, date), play / share / delete, total storage used.
  Reads `Downloads/MojahidDownloader` via MediaStore, so files survive
  app updates and reinstalls
- **Inbuilt MX-style player** (Media3): fullscreen, double-tap seek,
  swipe volume/brightness, playback speed 0.5x–2x, aspect-ratio toggle,
  next/previous, resume position, subtitle/audio track selection,
  **lock button** (touches disabled), **background/screen-off audio**
  with media notification + lock-screen controls, Picture-in-Picture,
  shuffle/repeat, sleep timer
- **In-app auto-update**: Update icon in the top bar + Settings button.
  Checks `version.json` on GitHub (auto-check throttled to 6h, badge when
  a new version exists), downloads the new APK with progress, verifies
  package + version, and opens the Android installer (one final
  "Install" tap is an Android rule)
- **Download engine update**: separate Settings button that updates the
  bundled yt-dlp extractors at runtime
- Simple Bengali UI, dark colorful design, Logo 1 "M Arrow"
- Honest Bengali errors (private / login / DRM / unsupported) with
  copyable diagnostics. The app never asks for platform passwords.
  Playlist links offer the first video (clearly labelled).

## How it works

- Engine: [youtubedl-android](https://github.com/yausername/youtubedl-android)
  0.18.1 (bundled Python + yt-dlp) + its ffmpeg (4K merge, MP3
  extraction) and aria2c (turbo) libraries — 1000+ sites supported by
  yt-dlp extractors
- Format list: `yt-dlp -J` JSON parsed and deduped by height
  (portrait-safe), sizes include merged audio
- Downloads run in a foreground service, one at a time, rest queued;
  partial files resume with `--continue`. If aria2c fails, it retries
  once with yt-dlp's internal downloader automatically
- Finished files go to public `Downloads/MojahidDownloader`
  (MediaStore on Android 10+)
- Player: Media3 ExoPlayer in a `MediaSessionService`, so audio keeps
  playing with the screen off

## Build

Requirements: JDK 17, Android SDK 34, Gradle 8.7.

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
gradle assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

- Package: `com.mojahid.downloader`, versionName 1.0 (versionCode 1)
- ABIs: `arm64-v8a` + `armeabi-v7a` (no x86, to keep size down; the
  bundled Python + ffmpeg + aria2c still make the APK large)
- Signing: `mojahid-downloader.keystore` in the project root.
  **Keep this keystore safe and never commit it** — every future update
  must be signed with the same key or Android will refuse to install it
  over the old version.

Unit tests (URL extraction, format dedupe, error mapping):

```bash
javac -encoding UTF-8 -d /tmp/test-classes \
  app/src/main/java/com/mojahid/downloader/UrlUtil.java \
  app/src/main/java/com/mojahid/downloader/Fmt.java \
  app/src/main/java/com/mojahid/downloader/FormatUtil.java \
  app/src/main/java/com/mojahid/downloader/Errors.java \
  app/src/main/java/com/mojahid/downloader/PartsUtil.java \
  app/src/main/java/com/mojahid/downloader/RetryPlan.java \
  app/src/main/java/com/mojahid/downloader/YtFormat.java \
  tests/com/mojahid/downloader/Tests.java
java -cp /tmp/test-classes com.mojahid.downloader.Tests
```

Regenerate launcher icons: `python3 tools/make_icons.py`

## Updating the yt-dlp engine

Two ways:

1. **In the app**: Settings → "Engine update করুন" downloads the newest
   yt-dlp extractors at runtime.
2. **In a new app release**: bump the `youtubedl-android` dependency
   version in `app/build.gradle` (library + ffmpeg + aria2c together).

## Publishing an app update (GitHub)

Repo: `mojahidrobi21-ctrl/mojahid-downloader`. The app reads:

```
https://raw.githubusercontent.com/mojahidrobi21-ctrl/mojahid-downloader/main/version.json
```

`version.json` format:

```json
{
  "versionCode": 2,
  "versionName": "1.1",
  "apk_url": "https://raw.githubusercontent.com/mojahidrobi21-ctrl/mojahid-downloader/main/releases/MojahidDownloader-v1.1.apk",
  "apk_b64_url": "https://raw.githubusercontent.com/mojahidrobi21-ctrl/mojahid-downloader/main/releases/MojahidDownloader-v1.1.apk.b64",
  "notes_bn": "কী কী নতুন এসেছে, সহজ বাংলায়"
}
```

Either `apk_url` (direct APK) or `apk_b64_url` (base64 text of the APK,
decoded streaming in the app) may be used; direct is preferred when the
push tool supports binary files. Note: GitHub rejects files over 100 MB
in a normal push — if the APK grows past that, use a GitHub Release asset
URL for `apk_url` instead.

Publish steps:

1. Bump `versionCode` (+1) and `versionName` in `app/build.gradle`
2. Build the release APK with the **same keystore**
3. Put the APK in `releases/` (and/or its `.b64`)
4. Update `version.json` (versionCode, versionName, URLs, notes_bn)
5. Push source + `version.json` + `releases/` to `main`
6. Installed apps will show the "নতুন" badge and update in-app

## Limitations (honest)

- Private, login-walled, age-restricted, paid, or DRM-protected content
  cannot be downloaded. Some Facebook/Instagram/TikTok/Telegram content
  may require login cookies depending on the post — the app reports this
  in Bengali instead of failing silently.
- 4K is only available when the source actually offers it.
- Download speed cannot exceed the internet connection or the platform's
  own limits; the app itself imposes no limit.
- Playlist links download the first video only in v1.
- One active download at a time (others queue).

For downloading your own videos, content you have permission for, and
public content.
