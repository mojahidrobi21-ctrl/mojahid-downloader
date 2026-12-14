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

## Every future update

1. In the app project, bump `versionCode` (+1) and `versionName` in
   `app/build.gradle`.
2. Build release APK **with the same keystore**
   (`mojahid-downloader.keystore`, kept only in the private project
   folder — never in this repo). A different key = Android refuses the
   update install.
3. Copy the new APK to `releases/MojahidDownloader-v<version>.apk`
   (and regenerate the `.apk.b64` if the push tool needs base64 text).
4. Update `version.json`: `versionCode`, `versionName`, `apk_url`,
   `apk_b64_url`, `notes_bn` (simple Bengali, what is new).
5. Push source + `version.json` + `releases/` to `main`.
6. Verify `version.json` raw URL shows the new versionCode. Installed
   apps auto-check every 6 hours and show the "নতুন" badge; tapping
   Update downloads and installs automatically (one final Android
   "Install" tap).

## Size note

The APK bundles Python + yt-dlp + ffmpeg + aria2c, so it is large.
GitHub rejects single files over 100 MB in a normal git push. If the APK
exceeds that, host it as a **GitHub Release asset** and point `apk_url`
in `version.json` at the release download URL instead — the app does not
care where the APK is hosted, it verifies package name and versionCode
after download either way. The `.b64` text version is ~33% larger than
the APK, so prefer the direct `.apk` / Release asset when possible.
