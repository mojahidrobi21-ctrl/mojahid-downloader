# Mojahid Downloader — iPhone (iOS) v1.0

Developer: Mujahid

Apple does not allow sideloaded native downloader apps, and yt-dlp cannot
run inside Scriptable/Safari. So the iPhone version is:

1. **Scriptable script** (`MojahidDownloader-iOS.js`, installed in Scriptable
   with the exact name **"Mojahid Downloader"**) — WebView UI in the approved
   dark-navy / violet→cyan / lime design: Home (link + quality 360p–1080p +
   MP3), YouTube search (public Invidious API, no sign-in), আমার ভিডিও
   library (download history, play via QuickLook, share/save to Photos).
2. **iOS Shortcut "Mojahid Downloader"** (Share-sheet enabled) that takes the
   shared URL/text, URL-encodes it, and opens
   `scriptable:///run?scriptName=Mojahid%20Downloader&url=<encoded>`.
   A ready `.shortcut` file is provided; if iOS refuses the unsigned file,
   the install guide lists the exact 3 actions to create it by hand.
   The same Shortcut can be added to the Home Screen for an app icon.

Downloads go through public cobalt API instances (first instance live-tested
2026-12-14: YouTube 720p + MP3 and TikTok returned tunnel URLs; 1080p failed
that day with `error.api.youtube.login` on the relay — the app says so
honestly and suggests 720p). Most other public instances require a
Cloudflare Turnstile/JWT and will error; they are only fallbacks.
No platform passwords are ever requested.

Honest iOS limits vs Android: no 4K guarantee, no turbo multi-connection,
no background download (keep the app open), no lock-screen background play
guarantee (QuickLook/HTML5 limits), public-server reliability varies.

Update check: the script fetches `ios/ios-version.json` from the GitHub repo
(graceful 404 = no message) and offers the new script when `versionCode`
increases.

## Pure Shortcut version (no Scriptable)
Mojahid asked for iOS without opening Scriptable. `Mojahid Downloader Pure.shortcut`
(unsigned plist, 64 actions, built by build_pure_shortcut.py) does everything natively:
share-sheet URL (or Ask for Input) -> quality menu (720/480/360/1080/MP3) ->
cobalt POST (api.cobalt.liubquanti.click, live-tested 2026-12-14: YouTube 720p + MP3 tunnel OK) ->
url/picker parse -> download -> Save to Photo Album / Save File (MP3) -> notification.
Apple may refuse unsigned import; `iPhone-Pure-Shortcut-Guide.txt` is the foolproof
manual-build guide (exact English action names + simple Bengali). Limits: menu only
(no search/library/pretty UI), server-dependent, large-file memory, MP3 -> Files.
