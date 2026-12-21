# Publish steps — Mojahid Downloader

Repo: `mojahidrobi21-ctrl/mojahid-downloader` (public, branch `main`).
This staging folder is pushed as-is to the repo root. It contains source
code, `README.md`, `version.json`, and `releases/` — **no keystore, no
secrets, no build outputs** (see `.gitignore`).

## First publish (v1.0)

1. Push everything in this staging folder to `main`.
2. Verify the update file is live:
   `https://raw.githubusercontent.com/mojahidrobi21-ctrl/mojahid-downloader/main/version.json`
   should show `"versionCode": 1`.
3. The installed v1.0 app will then correctly say it is up to date when
   Mojahid taps the Update icon.

## v1.1 publish (split parts)

v1.1 is already prepared in this staging folder:

- `releases/v1.1/part-001.b64` … `part-016.b64` (each ≤9.6 MB, base64
  of the signed v1.1 APK, split in order)
- `version.json` = versionCode 2 / 1.1 with `apk_parts` raw URLs,
  `apk_sha256`, `apk_size`, Bengali notes
- Source updated to v1.1 (popup, YouTube section, phone-lock play,
  parts updater)

Push order matters (snapshot pushes are limited to ~16 MiB each, so
push 1 part per push, or 1 part + small files):

1. Push the updated **source** files first.
2. Push `releases/v1.1/part-*.b64` files (one per push).
3. Push `version.json` **LAST** — only then will installed v1.1+ apps
   see the update, and every part URL already works.
4. Verify each part raw URL loads and `version.json` shows
   `"versionCode": 2`.

Important: installed **v1.0 cannot use parts** (its updater only knows
`apk_url`/`apk_b64_url`, and the APK is over GitHub's 100 MB file
limit), so v1.1 itself is **one manual install** from chat. From v1.1
onward, in-app updates are automatic via parts. Do not add
`apk_url`/`apk_b64_url` pointing at files that do not exist.

## Every future update (v1.2+)

1. In the app project, bump `versionCode` (+1) and `versionName` in
   `app/build.gradle`.
2. Build release APK **with the same keystore**
   (`mojahid-downloader.keystore`, kept only in the private project
   folder — never in this repo). A different key = Android refuses the
   update install.
3. Base64-encode the APK and split into parts of ≤9.6 MB under
   `releases/v<version>/part-001.b64`, `part-002.b64`, … in order.
   Verify: `cat releases/v<version>/part-*.b64 | base64 -d | sha256sum`
   must equal the APK's SHA-256.
4. Update `version.json`: `versionCode`, `versionName`, `apk_parts`
   (raw URLs in order), `apk_sha256`, `apk_size`, `notes_bn` (simple
   Bengali, what is new).
5. Push source, then parts, then `version.json` last (see above).
6. Verify `version.json` raw URL shows the new versionCode. Installed
   apps auto-check every 6 hours and show the "নতুন" badge; tapping
   Update downloads parts, verifies SHA-256, and installs automatically
   (one final Android "Install" tap).

## Size note

The APK bundles Python + yt-dlp + ffmpeg + aria2c (~113 MB), so it is
over GitHub's 100 MB single-file limit — that is why split base64 parts
are used. The updater stream-decodes parts in constant memory and
verifies SHA-256 + package + versionCode before installing, so a
corrupt/missing part can never install a broken APK.

## v1.3 publish (prepared 2026-12-21, not yet pushed)

- `releases/v1.3/part-001.b64` … `part-016.b64` (each ≤9.6 MB,
  round-trip SHA verified against the signed v1.3 APK)
- `version.json` = versionCode 4 / 1.3 with `apk_parts`, `apk_sha256`,
  `apk_size`, Bengali notes
- Source updated to v1.3 (YouTube-app style feed, channel names,
  instant cached feed/search, tap-to-play)
- Old `releases/v1.2/` staging removed (never pushed).
- Push order: source → parts (1 per push) → `version.json` LAST.
  Until then in-app update is not live and v1.3 is a manual install.
