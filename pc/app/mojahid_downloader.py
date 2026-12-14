#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Mojahid Downloader — PC (Windows) v1.0
Developer: Mujahid

Simple Bengali GUI wrapping yt-dlp + aria2c (turbo) + ffmpeg.
First run (Windows) downloads the engine binaries from OFFICIAL sources only:
  yt-dlp : https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe
  ffmpeg : https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip
  aria2  : https://github.com/aria2/aria2/releases/download/release-1.37.0/aria2-1.37.0-win-64bit-build1.zip
No passwords are ever asked or stored. Private/login/DRM content cannot be downloaded.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

APP_NAME = "Mojahid Downloader"
VERSION = "1.0"
VERSION_CODE = 1
DEVELOPER = "Mujahid"
UPDATE_URL = ("https://raw.githubusercontent.com/mojahidrobi21-ctrl/"
              "mojahid-downloader/main/pc-version.json")

ENGINE_URLS = {
    "yt-dlp": "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe",
    "ffmpeg": "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/"
              "ffmpeg-master-latest-win64-gpl.zip",
    "aria2": "https://github.com/aria2/aria2/releases/download/release-1.37.0/"
             "aria2-1.37.0-win-64bit-build1.zip",
}

BASE_DIR = Path(__file__).resolve().parent.parent   # folder containing the .bat
TOOLS_DIR = BASE_DIR / "tools"
SETTINGS_FILE = BASE_DIR / "settings.json"
IS_WINDOWS = sys.platform.startswith("win")

# ----------------------------------------------------------------------------
# Pure logic (unit-tested)
# ----------------------------------------------------------------------------
URL_RE = re.compile(r"https?://[^\s\"'<>]+", re.I)
VIDEO_HOSTS = ("youtube.com", "youtu.be", "facebook.com", "fb.watch", "tiktok.com",
               "instagram.com", "twitter.com", "x.com", "vimeo.com", "dailymotion.com",
               "twitch.tv", "t.me", "telegram.me", "soundcloud.com")


def extract_url(text):
    """First http(s) URL in shared/copied text, or None."""
    if not text:
        return None
    m = URL_RE.search(text.strip())
    if not m:
        return None
    return m.group(0).rstrip(").,।")


def looks_like_video_link(text):
    url = extract_url(text or "")
    if not url:
        return False
    low = url.lower()
    return any(h in low for h in VIDEO_HOSTS)


def human_size(n):
    if not n:
        return "জানা নেই"
    try:
        n = float(n)
    except (TypeError, ValueError):
        return "জানা নেই"
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024 or unit == "GB":
            return f"{n:.1f} {unit}" if unit != "B" else f"{int(n)} B"
        n /= 1024
    return f"{n:.1f} GB"


def human_duration(sec):
    if not sec:
        return ""
    sec = int(sec)
    h, r = divmod(sec, 3600)
    m, s = divmod(r, 60)
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"


def parse_formats(info):
    """yt-dlp -J info dict -> ordered format choices (144p..4K + MP3/M4A).

    Each choice: {kind: 'video'|'audio', label, height, size, selector, badge}
    Sizes include the best-audio track that will be merged in.
    """
    formats = (info or {}).get("formats") or []
    duration = (info or {}).get("duration") or 0

    def fsize(f):
        s = f.get("filesize") or f.get("filesize_approx")
        if s:
            return s
        tbr = f.get("tbr")
        if tbr and duration:
            return int(tbr * 1000 / 8 * duration)
        return None

    audios = [f for f in formats
              if f.get("acodec") not in (None, "none")
              and f.get("vcodec") in (None, "none")]
    best_audio = max(audios, key=lambda f: f.get("abr") or 0, default=None)
    best_audio_size = fsize(best_audio) if best_audio else None

    by_height = {}
    for f in formats:
        h = f.get("height")
        if not h or f.get("vcodec") in (None, "none"):
            continue
        # prefer mp4, then higher fps/tbr
        score = (1 if f.get("ext") == "mp4" else 0, f.get("fps") or 0, f.get("tbr") or 0)
        if h not in by_height or score > by_height[h][0]:
            by_height[h] = (score, f)

    choices = []
    heights = sorted(by_height.keys(), reverse=True)
    for h in heights:
        f = by_height[h][1]
        size = fsize(f)
        has_audio = f.get("acodec") not in (None, "none")
        if size and not has_audio and best_audio_size:
            size += best_audio_size
        badge = ""
        if h >= 2160:
            badge = "4K"
        elif h == heights[0]:
            badge = "BEST"
        elif h in (720, 1080):
            badge = "জনপ্রিয়"
        choices.append({
            "kind": "video", "height": h,
            "label": f"{h}p" + (f" • {f.get('fps')}fps" if (f.get('fps') or 0) > 30 else ""),
            "size": size, "badge": badge,
            "selector": f"bestvideo[height<={h}]+bestaudio/best[height<={h}]/best",
        })

    if not choices and formats:
        # direct file / unknown-height source: offer best available as-is
        biggest = max(formats, key=lambda f: fsize(f) or 0)
        choices.append({
            "kind": "video", "height": 0, "label": "সেরা quality",
            "size": fsize(biggest), "badge": "BEST", "selector": "best",
        })

    if best_audio or formats:
        choices.append({
            "kind": "audio", "height": 0, "label": "MP3 Audio",
            "size": best_audio_size, "badge": "", "selector": "bestaudio/best",
            "audio_format": "mp3",
        })
        choices.append({
            "kind": "audio", "height": 0, "label": "M4A Audio",
            "size": best_audio_size, "badge": "",
            "selector": "bestaudio[ext=m4a]/bestaudio/best", "audio_format": "m4a",
        })
    return choices


def map_error(text):
    """yt-dlp stderr -> honest simple-Bengali message."""
    t = (text or "").lower()
    if any(k in t for k in ("private video", "this video is private")):
        return "এই ভিডিওটা private — মালিক ছাড়া কেউ download করতে পারবে না।"
    if any(k in t for k in ("sign in", "login required", "log in", "cookies",
                            "age-restricted", "confirm your age", "members-only")):
        return ("এই ভিডিওতে login / বয়স যাচাই লাগে। এই app password নেয় না, "
                "তাই এটা download করা যাবে না।")
    if "drm" in t:
        return "এই ভিডিও DRM দিয়ে lock করা — download করা সম্ভব না।"
    if any(k in t for k in ("unsupported url", "no suitable extractor", "unable to extract")):
        return "এই link-টা app চিনতে পারল না। অন্য link দিয়ে চেষ্টা করুন।"
    if any(k in t for k in ("403", "forbidden")):
        return "ওয়েবসাইট download আটকে দিয়েছে (403)। কিছুক্ষণ পরে আবার চেষ্টা করুন, অথবা Settings থেকে Engine update করুন।"
    if any(k in t for k in ("429", "too many requests", "rate")):
        return "একটু বেশি চেষ্টা হয়ে গেছে — কিছুক্ষণ অপেক্ষা করে আবার চেষ্টা করুন।"
    if any(k in t for k in ("unavailable", "removed", "deleted", "not available in your country",
                            "blocked it in your country", "geo")):
        return "ভিডিওটা এখন পাওয়া যাচ্ছে না, অথবা আপনার দেশে বন্ধ আছে।"
    if any(k in t for k in ("network", "timed out", "timeout", "connection", "urlopen",
                            "getaddrinfo", "temporary failure")):
        return "Internet-এ সমস্যা হচ্ছে। Connection ঠিক করে আবার চেষ্টা করুন।"
    if "ffmpeg" in t and ("not found" in t or "missing" in t):
        return "ffmpeg পাওয়া যায়নি। Internet চালু করে app আবার খুলুন — প্রথমবার নিজে নিজে নামিয়ে নেবে।"
    return "Download করা গেল না। Link ঠিক আছে কিনা দেখুন, তারপর আবার চেষ্টা করুন।"


PROGRESS_RE = re.compile(
    r"\[download\]\s+([\d.]+)%\s+of\s+~?\s*([\d.]+\s*\w+)"
    r"(?:\s+at\s+([\d.]+\s*\w+/s))?(?:\s+ETA\s+([\d:]+))?")
ARIA2_RE = re.compile(r"\((\d+)%\).*?DL:([\d.]+\w+).*?ETA:([\dhms]+)")


def parse_progress(line):
    """One yt-dlp/aria2 output line -> {percent, speed, eta} or None."""
    m = PROGRESS_RE.search(line or "")
    if m:
        return {"percent": float(m.group(1)), "speed": (m.group(3) or "").replace(" ", ""),
                "eta": m.group(4) or ""}
    m = ARIA2_RE.search(line or "")
    if m:
        return {"percent": float(m.group(1)), "speed": m.group(2) + "/s", "eta": m.group(3)}
    return None


def build_download_args(ytdlp_cmd, url, choice, out_dir, turbo=8,
                        aria2_path=None, ffmpeg_path=None):
    """Full yt-dlp argv for one job. Turbo = aria2c multi-connection."""
    args = list(ytdlp_cmd) + [
        "--no-playlist", "--continue", "--newline", "--no-warnings",
        "--retries", "10", "--fragment-retries", "10",
        "--concurrent-fragments", str(max(1, min(16, turbo))),
        "-f", choice["selector"],
        "-o", str(Path(out_dir) / "%(title).150B [%(id)s].%(ext)s"),
    ]
    if choice.get("kind") == "audio":
        args += ["-x", "--audio-format", choice.get("audio_format", "mp3"),
                 "--audio-quality", "0"]
    else:
        args += ["--merge-output-format", "mp4"]
    if ffmpeg_path:
        args += ["--ffmpeg-location", str(ffmpeg_path)]
    if aria2_path and turbo and turbo > 1:
        args += ["--external-downloader", str(aria2_path),
                 "--external-downloader-args",
                 f"aria2c:-x {turbo} -s {turbo} -k 1M --file-allocation=none "
                 f"--continue=true --max-tries=10 --retry-wait=3"]
    args.append(url)
    return args


def parse_search(info):
    """ytsearch flat-playlist JSON -> result rows."""
    rows = []
    for e in (info or {}).get("entries") or []:
        if not e:
            continue
        vid = e.get("id")
        url = e.get("url") or (f"https://www.youtube.com/watch?v={vid}" if vid else None)
        if not url:
            continue
        rows.append({
            "title": e.get("title") or "ভিডিও",
            "channel": e.get("uploader") or e.get("channel") or "",
            "duration": human_duration(e.get("duration")),
            "url": url,
        })
    return rows


# ----------------------------------------------------------------------------
# Settings / engine bootstrap
# ----------------------------------------------------------------------------
def default_download_dir():
    return str(Path.home() / "Downloads" / "MojahidDownloader")


def load_settings():
    s = {"turbo": 8, "folder": default_download_dir(), "clipboard": False}
    try:
        s.update(json.loads(SETTINGS_FILE.read_text(encoding="utf-8")))
    except Exception:
        pass
    return s


def save_settings(s):
    try:
        SETTINGS_FILE.write_text(json.dumps(s, ensure_ascii=False, indent=2),
                                 encoding="utf-8")
    except Exception:
        pass


def _find_tool(name):
    exe = name + (".exe" if IS_WINDOWS else "")
    local = TOOLS_DIR / exe
    if local.exists():
        return str(local)
    return shutil.which(name)


def ytdlp_cmd():
    p = _find_tool("yt-dlp")
    if p:
        return [p]
    try:
        import yt_dlp  # noqa: F401
        return [sys.executable, "-m", "yt_dlp"]
    except Exception:
        return None


def _download_file(url, dest, progress=None):
    req = urllib.request.Request(url, headers={"User-Agent": "MojahidDownloader/1.0"})
    with urllib.request.urlopen(req, timeout=60) as r, open(dest, "wb") as f:
        total = int(r.headers.get("Content-Length") or 0)
        done = 0
        while True:
            chunk = r.read(1024 * 256)
            if not chunk:
                break
            f.write(chunk)
            done += len(chunk)
            if progress:
                progress(done, total)


def ensure_engine(progress=None):
    """Make yt-dlp/ffmpeg/aria2 available. Windows: download official builds
    into tools/ on first run. Returns (ytdlp_cmd, ffmpeg_path, aria2_path)."""
    TOOLS_DIR.mkdir(parents=True, exist_ok=True)
    if IS_WINDOWS:
        if not (TOOLS_DIR / "yt-dlp.exe").exists() and not shutil.which("yt-dlp"):
            if progress:
                progress("প্রথমবারের জন্য download engine (yt-dlp) নামানো হচ্ছে…")
            _download_file(ENGINE_URLS["yt-dlp"], TOOLS_DIR / "yt-dlp.exe")
        if not (TOOLS_DIR / "aria2c.exe").exists() and not shutil.which("aria2c"):
            try:
                if progress:
                    progress("Turbo engine (aria2) নামানো হচ্ছে…")
                zpath = TOOLS_DIR / "aria2.zip"
                _download_file(ENGINE_URLS["aria2"], zpath)
                with zipfile.ZipFile(zpath) as z:
                    for n in z.namelist():
                        if n.endswith("aria2c.exe"):
                            (TOOLS_DIR / "aria2c.exe").write_bytes(z.read(n))
                zpath.unlink(missing_ok=True)
            except Exception:
                pass  # turbo optional; yt-dlp native downloader still works
        if not (TOOLS_DIR / "ffmpeg.exe").exists() and not shutil.which("ffmpeg"):
            try:
                if progress:
                    progress("ffmpeg নামানো হচ্ছে (বড় ফাইল, একটু সময় লাগবে)…")
                zpath = TOOLS_DIR / "ffmpeg.zip"
                _download_file(ENGINE_URLS["ffmpeg"], zpath)
                with zipfile.ZipFile(zpath) as z:
                    for n in z.namelist():
                        if n.endswith("bin/ffmpeg.exe"):
                            (TOOLS_DIR / "ffmpeg.exe").write_bytes(z.read(n))
                        elif n.endswith("bin/ffprobe.exe"):
                            (TOOLS_DIR / "ffprobe.exe").write_bytes(z.read(n))
                zpath.unlink(missing_ok=True)
            except Exception:
                pass
    return ytdlp_cmd(), _find_tool("ffmpeg"), _find_tool("aria2c")


def run_json(cmd, timeout=120):
    """Run yt-dlp -J ... -> (info_dict, error_bengali)."""
    try:
        p = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout,
                           encoding="utf-8", errors="replace")
    except subprocess.TimeoutExpired:
        return None, "অনেক সময় লাগছে। Internet ধীর হলে আবার চেষ্টা করুন।"
    except Exception as e:
        return None, map_error(str(e))
    if p.returncode != 0 or not p.stdout.strip():
        return None, map_error(p.stderr or p.stdout)
    try:
        return json.loads(p.stdout), None
    except Exception:
        return None, "ভিডিওর তথ্য বোঝা গেল না। আবার চেষ্টা করুন।"


def check_update():
    """-> (status, message). Graceful when pc-version.json is not published yet."""
    try:
        req = urllib.request.Request(UPDATE_URL, headers={"User-Agent": "MojahidDownloader/1.0"})
        with urllib.request.urlopen(req, timeout=15) as r:
            data = json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return "none", "Update server এখনো তৈরি হয়নি। আপনার version-টাই চলছে।"
        return "error", "Update check করা গেল না। পরে আবার চেষ্টা করুন।"
    except Exception:
        return "error", "Internet নেই মনে হচ্ছে। Update check পরে করুন।"
    if int(data.get("versionCode") or 0) > VERSION_CODE:
        return "new", (f"নতুন version {data.get('versionName', '')} এসেছে!\n"
                       f"{data.get('notes', '')}\n{data.get('download_url', '')}")
    return "ok", f"আপনার version-টাই সবচেয়ে নতুন (v{VERSION})।"


# ----------------------------------------------------------------------------
# GUI (tkinter, dark navy / violet→cyan / lime — approved design)
# ----------------------------------------------------------------------------
BG, CARD, BORDER = "#0a0f1e", "#111a30", "#1f2c4d"
TEXT, MUTED, ACCENT, LIME = "#ffffff", "#94a3b8", "#7c3aed", "#a3e635"
CYAN = "#06b6d4"


def main():
    import tkinter as tk
    from tkinter import filedialog, messagebox, ttk

    settings = load_settings()
    engine = {"cmd": None, "ffmpeg": None, "aria2": None, "ready": False}

    root = tk.Tk()
    root.title(f"{APP_NAME} v{VERSION} — PC")
    root.geometry("980x640")
    root.minsize(860, 560)
    root.configure(bg=BG)

    style = ttk.Style(root)
    try:
        style.theme_use("clam")
    except Exception:
        pass
    style.configure("TProgressbar", troughcolor="#1e293b", background="#22c55e",
                    bordercolor=BORDER, lightcolor="#22c55e", darkcolor="#22c55e")

    def lbl(parent, text, size=11, bold=False, color=TEXT, **kw):
        return tk.Label(parent, text=text, bg=kw.pop("bg", BG), fg=color,
                        font=("Segoe UI", size, "bold" if bold else "normal"),
                        anchor="w", justify="left", **kw)

    def btn(parent, text, cmd, bg=ACCENT, fg="#fff", size=11):
        b = tk.Button(parent, text=text, command=cmd, bg=bg, fg=fg, bd=0,
                      font=("Segoe UI", size, "bold"), padx=16, pady=8,
                      activebackground=CYAN, activeforeground="#fff", cursor="hand2")
        return b

    def entry(parent, hint=""):
        e = tk.Entry(parent, bg=CARD, fg=TEXT, insertbackground=TEXT, bd=1,
                     relief="solid", highlightbackground=BORDER,
                     highlightcolor=ACCENT, font=("Segoe UI", 12))
        if hint:
            e.insert(0, hint)
            e.config(fg=MUTED)
            e.bind("<FocusIn>", lambda _e: (e.delete(0, "end"), e.config(fg=TEXT))
                   if e.get() == hint else None)
        return e

    def listbox(parent):
        lb = tk.Listbox(parent, bg=CARD, fg=TEXT, bd=0, highlightthickness=1,
                        highlightbackground=BORDER, selectbackground=ACCENT,
                        font=("Segoe UI", 11), activestyle="none")
        return lb

    # header -----------------------------------------------------------------
    head = tk.Frame(root, bg=BG)
    head.pack(fill="x", padx=18, pady=(14, 4))
    logo = tk.Label(head, text="M↓", bg=ACCENT, fg="#fff",
                    font=("Segoe UI", 20, "bold"), width=3, pady=6)
    logo.pack(side="left")
    titles = tk.Frame(head, bg=BG)
    titles.pack(side="left", padx=12)
    lbl(titles, APP_NAME, 17, True).pack(anchor="w")
    lbl(titles, "Share / Link → Format → Download  •  PC Version", 10, color=MUTED).pack(anchor="w")
    status = lbl(head, "Engine তৈরি হচ্ছে…", 10, color=MUTED)
    status.pack(side="right")

    body = tk.Frame(root, bg=BG)
    body.pack(fill="both", expand=True, padx=18, pady=8)

    # sidebar nav ------------------------------------------------------------
    nav = tk.Frame(body, bg=BG, width=170)
    nav.pack(side="left", fill="y", padx=(0, 14))
    pages = {}
    nav_btns = {}

    def show(name):
        for n, fr in pages.items():
            fr.pack_forget()
            nav_btns[n].config(bg=CARD, fg=MUTED)
        pages[name].pack(side="left", fill="both", expand=True)
        nav_btns[name].config(bg=ACCENT, fg="#fff")
        if name == "library":
            refresh_library()

    for key, text in [("home", "⌂  Home"), ("youtube", "▶  YouTube"),
                      ("library", "▦  আমার ভিডিও"), ("downloads", "↓  Downloads"),
                      ("settings", "⚙  Settings")]:
        b = tk.Button(nav, text=text, command=lambda k=key: show(k), bg=CARD,
                      fg=MUTED, bd=0, font=("Segoe UI", 12, "bold"), anchor="w",
                      padx=14, pady=11, cursor="hand2", activebackground=ACCENT,
                      activeforeground="#fff")
        b.pack(fill="x", pady=3)
        nav_btns[key] = b
        pages[key] = tk.Frame(body, bg=BG)

    # ---- Home --------------------------------------------------------------
    home = pages["home"]
    lbl(home, "যেকোনো ভিডিও, এক click-এ download", 15, True).pack(anchor="w", pady=(2, 2))
    lbl(home, "144p থেকে 4K • MP3 audio • Turbo speed • YouTube / Facebook / TikTok / Instagram / Telegram",
        10, color=MUTED).pack(anchor="w", pady=(0, 10))
    row = tk.Frame(home, bg=BG)
    row.pack(fill="x")
    link_entry = entry(row, "ভিডিওর link এখানে বসান (paste করুন)…")
    link_entry.pack(side="left", fill="x", expand=True, ipady=8)
    home_info = lbl(home, "", 11, color=CYAN)
    fmt_list = listbox(home)
    current = {"url": None, "title": "", "choices": []}

    def fetch_formats(url):
        if not engine["ready"]:
            messagebox.showinfo(APP_NAME, "Engine এখনো তৈরি হচ্ছে, একটু অপেক্ষা করুন।")
            return
        url = extract_url(url or "")
        if not url:
            messagebox.showwarning(APP_NAME, "ঠিকমতো link বসান। যেমন: https://www.youtube.com/watch?v=…")
            return
        home_info.config(text="ভিডিওর তথ্য আনা হচ্ছে… একটু অপেক্ষা করুন")
        fmt_list.delete(0, "end")

        def work():
            info, err = run_json(engine["cmd"] + ["-J", "--no-playlist",
                                                  "--no-warnings", url])
            def done():
                if err:
                    home_info.config(text="⚠ " + err)
                    return
                if info.get("_type") == "playlist" or info.get("entries"):
                    entries = [e for e in info.get("entries") or [] if e]
                    if entries:
                        first = entries[0]
                        fetch_formats(first.get("url") or
                                      f"https://www.youtube.com/watch?v={first.get('id')}")
                        home_info.config(
                            text=f"Playlist-এর প্রথম ভিডিওটা নেওয়া হলো (মোট {len(entries)}টা)।")
                        return
                current.update(url=url, title=info.get("title") or "ভিডিও",
                               choices=parse_formats(info))
                dur = human_duration(info.get("duration"))
                home_info.config(text=f"🎬 {current['title']}"
                                      + (f"  •  {dur}" if dur else "")
                                      + f"  •  {info.get('uploader') or ''}")
                for c in current["choices"]:
                    icon = "🎵" if c["kind"] == "audio" else "🎬"
                    badge = f"  [{c['badge']}]" if c["badge"] else ""
                    fmt_list.insert("end", f" {icon}  {c['label']:<14} {human_size(c['size']):>10}{badge}")
                if current["choices"]:
                    fmt_list.selection_set(0)
            root.after(0, done)
        threading.Thread(target=work, daemon=True).start()

    btn(row, "Format দেখুন", lambda: fetch_formats(link_entry.get())).pack(side="left", padx=(8, 0))
    home_info.pack(anchor="w", pady=10)
    fmt_list.pack(fill="both", expand=True)
    btn(home, "↓  Download শুরু করুন",
        lambda: start_download(), bg="#22c55e", fg="#052e16", size=13).pack(
        anchor="w", pady=12, ipadx=10, ipady=4)
    lbl(home, "টিপস: যেকোনো app/browser থেকে link copy করে এখানে paste করলেই হবে। "
              "Settings-এ clipboard watcher চালু করলে copy করলেই app নিজে জিজ্ঞেস করবে।",
        9, color=MUTED).pack(anchor="w")

    # ---- YouTube ------------------------------------------------------------
    yt = pages["youtube"]
    lbl(yt, "▶ YouTube", 15, True).pack(anchor="w", pady=(2, 2))
    lbl(yt, "Sign-in লাগবে না — এখানেই search করে download করুন", 10, color=MUTED).pack(anchor="w", pady=(0, 10))
    yrow = tk.Frame(yt, bg=BG)
    yrow.pack(fill="x")
    yt_entry = entry(yrow, "YouTube-এ খুঁজুন… (গান, ওয়াজ, সিনেমা)")
    yt_entry.pack(side="left", fill="x", expand=True, ipady=8)
    yt_info = lbl(yt, "", 11, color=CYAN)
    yt_list = listbox(yt)
    yt_results = []

    def yt_search(query):
        if not engine["ready"]:
            messagebox.showinfo(APP_NAME, "Engine এখনো তৈরি হচ্ছে, একটু অপেক্ষা করুন।")
            return
        q = (query or "").strip()
        if not q or q.startswith("YouTube-এ"):
            return
        yt_info.config(text="খোঁজা হচ্ছে…")
        yt_list.delete(0, "end")

        def work():
            info, err = run_json(engine["cmd"] + ["-J", "--flat-playlist",
                                                  "--no-warnings", f"ytsearch15:{q}"])
            def done():
                if err:
                    yt_info.config(text="⚠ " + err)
                    return
                yt_results.clear()
                yt_results.extend(parse_search(info))
                yt_info.config(text=f"{len(yt_results)}টা ভিডিও পাওয়া গেছে — একটায় double-click করুন")
                for r in yt_results:
                    yt_list.insert("end", f" ▶  {r['title']}   •   {r['channel']}   {r['duration']}")
            root.after(0, done)
        threading.Thread(target=work, daemon=True).start()

    btn(yrow, "Search", lambda: yt_search(yt_entry.get())).pack(side="left", padx=(8, 0))
    chips = tk.Frame(yt, bg=BG)
    chips.pack(fill="x", pady=10)
    for label, q in [("🎵 গান", "bangla song"), ("🕌 ওয়াজ", "bangla waz"),
                     ("📰 খবর", "bangla news"), ("🎬 সিনেমা", "bangla movie"),
                     ("⚽ খেলা", "football highlights")]:
        btn(chips, label, lambda q=q: yt_search(q), bg=CARD, size=10).pack(side="left", padx=(0, 6))
    yt_info.pack(anchor="w", pady=(0, 8))
    yt_list.pack(fill="both", expand=True)

    def yt_pick(_e=None):
        sel = yt_list.curselection()
        if sel and sel[0] < len(yt_results):
            show("home")
            link_entry.delete(0, "end")
            link_entry.config(fg=TEXT)
            link_entry.insert(0, yt_results[sel[0]]["url"])
            fetch_formats(yt_results[sel[0]]["url"])
    yt_list.bind("<Double-Button-1>", yt_pick)
    btn(yt, "বেছে নেওয়া ভিডিওর Format দেখুন", yt_pick).pack(anchor="w", pady=12)

    # ---- Library -------------------------------------------------------------
    lib = pages["library"]
    lib_head = tk.Frame(lib, bg=BG)
    lib_head.pack(fill="x")
    lbl(lib_head, "আমার ভিডিও", 15, True).pack(side="left")
    lib_info = lbl(lib_head, "", 10, color=MUTED)
    lib_info.pack(side="right")
    lib_list = listbox(lib)
    lib_list.pack(fill="both", expand=True, pady=10)
    lib_files = []

    def refresh_library():
        folder = Path(settings["folder"])
        lib_files.clear()
        lib_list.delete(0, "end")
        total = 0
        if folder.exists():
            for f in sorted(folder.iterdir(), key=lambda p: p.stat().st_mtime, reverse=True):
                if f.is_file() and f.suffix.lower() in (
                        ".mp4", ".mkv", ".webm", ".mp3", ".m4a", ".mov", ".avi"):
                    lib_files.append(f)
                    total += f.stat().st_size
                    icon = "🎵" if f.suffix.lower() in (".mp3", ".m4a") else "🎬"
                    lib_list.insert("end", f" {icon}  {f.name}   •   {human_size(f.stat().st_size)}")
        lib_info.config(text=f"{len(lib_files)}টা ফাইল • মোট {human_size(total)}"
                        if lib_files else "এখনো কিছু download হয়নি")

    def lib_selected():
        sel = lib_list.curselection()
        return lib_files[sel[0]] if sel and sel[0] < len(lib_files) else None

    def lib_play():
        f = lib_selected()
        if not f:
            return
        try:
            if IS_WINDOWS:
                os.startfile(str(f))  # noqa: S606 - user's own file, default player
            elif sys.platform == "darwin":
                subprocess.Popen(["open", str(f)])
            else:
                subprocess.Popen(["xdg-open", str(f)])
        except Exception:
            messagebox.showwarning(APP_NAME, "ফাইলটা খোলা গেল না।")

    def lib_delete():
        f = lib_selected()
        if f and messagebox.askyesno(APP_NAME, f"মুছে ফেলবেন?\n{f.name}"):
            try:
                f.unlink()
            except Exception:
                messagebox.showwarning(APP_NAME, "মোছা গেল না। ফাইলটা অন্য কোথাও খোলা আছে কিনা দেখুন।")
            refresh_library()

    def lib_open_folder():
        folder = Path(settings["folder"])
        folder.mkdir(parents=True, exist_ok=True)
        try:
            if IS_WINDOWS:
                os.startfile(str(folder))
            elif sys.platform == "darwin":
                subprocess.Popen(["open", str(folder)])
            else:
                subprocess.Popen(["xdg-open", str(folder)])
        except Exception:
            messagebox.showinfo(APP_NAME, str(folder))

    lrow = tk.Frame(lib, bg=BG)
    lrow.pack(fill="x")
    btn(lrow, "▶ Play করুন", lib_play, bg="#22c55e", fg="#052e16").pack(side="left", padx=(0, 8))
    btn(lrow, "📁 Folder খুলুন", lib_open_folder, bg=CARD).pack(side="left", padx=(0, 8))
    btn(lrow, "🗑 মুছে ফেলুন", lib_delete, bg="#7f1d1d").pack(side="left")
    lib_list.bind("<Double-Button-1>", lambda _e: lib_play())

    # ---- Downloads -----------------------------------------------------------
    dl = pages["downloads"]
    lbl(dl, "Downloads", 15, True).pack(anchor="w", pady=(2, 10))
    dl_list = listbox(dl)
    dl_list.pack(fill="both", expand=True)
    dl_bar = ttk.Progressbar(dl, maximum=100)
    dl_bar.pack(fill="x", pady=(10, 4))
    dl_info = lbl(dl, "কোনো download চলছে না", 10, color=MUTED)
    dl_info.pack(anchor="w")

    jobs = []          # {url,title,choice,status,percent,speed,eta,proc,error}
    active = {"job": None}

    def render_jobs():
        dl_list.delete(0, "end")
        icons = {"queue": "⏳ লাইনে আছে", "running": "⬇ চলছে", "paused": "⏸ থামানো",
                 "done": "✅ শেষ", "error": "⚠ সমস্যা", "cancelled": "✕ বাতিল"}
        for j in jobs:
            extra = ""
            if j["status"] == "running":
                extra = f"  {j['percent']:.0f}%  {j['speed']}  বাকি {j['eta']}"
            elif j["status"] == "error":
                extra = "  " + j.get("error", "")
            dl_list.insert("end", f" {icons.get(j['status'], j['status'])}  "
                                  f"{j['title']}  •  {j['choice']['label']}{extra}")

    def start_download():
        sel = fmt_list.curselection()
        if not current["url"] or not current["choices"]:
            messagebox.showinfo(APP_NAME, "আগে link দিয়ে Format দেখুন, তারপর download করুন।")
            return
        choice = current["choices"][sel[0] if sel else 0]
        jobs.append({"url": current["url"], "title": current["title"], "choice": choice,
                     "status": "queue", "percent": 0, "speed": "", "eta": "",
                     "proc": None, "error": ""})
        render_jobs()
        show("downloads")
        pump_queue()

    def pump_queue():
        if active["job"] is not None:
            return
        nxt = next((j for j in jobs if j["status"] == "queue"), None)
        if nxt:
            run_job(nxt)

    def run_job(job):
        active["job"] = job
        job["status"] = "running"
        render_jobs()
        out_dir = Path(settings["folder"])
        out_dir.mkdir(parents=True, exist_ok=True)
        args = build_download_args(engine["cmd"], job["url"], job["choice"], out_dir,
                                   turbo=int(settings["turbo"]),
                                   aria2_path=engine["aria2"],
                                   ffmpeg_path=engine["ffmpeg"])

        def work():
            tail = []
            try:
                proc = subprocess.Popen(args, stdout=subprocess.PIPE,
                                        stderr=subprocess.STDOUT, text=True,
                                        encoding="utf-8", errors="replace")
                job["proc"] = proc
                for line in proc.stdout:
                    tail.append(line)
                    tail = tail[-30:]
                    p = parse_progress(line)
                    if p:
                        job.update(percent=p["percent"], speed=p["speed"], eta=p["eta"])
                        root.after(0, lambda: (dl_bar.config(value=job["percent"]),
                                               dl_info.config(
                                                   text=f"{job['title']} — {job['percent']:.0f}%"
                                                        f"  •  {job['speed']}  •  বাকি {job['eta']}"),
                                               render_jobs()))
                proc.wait()
                rc = proc.returncode
            except Exception as e:
                rc, tail = 1, [str(e)]

            def done():
                if job["status"] == "paused":
                    dl_info.config(text="⏸ থামানো আছে — Resume চাপলে যেখান থেকে থেমেছিল সেখান থেকে চলবে")
                elif job["status"] == "cancelled":
                    dl_info.config(text="Download বাতিল করা হয়েছে")
                elif rc == 0:
                    job["status"] = "done"
                    job["percent"] = 100
                    dl_bar.config(value=100)
                    dl_info.config(text="✅ Download শেষ! ‘আমার ভিডিও’-তে পাবেন।")
                else:
                    job["status"] = "error"
                    job["error"] = map_error("".join(tail))
                    dl_info.config(text="⚠ " + job["error"])
                job["proc"] = None
                active["job"] = None
                render_jobs()
                pump_queue()
            root.after(0, done)
        threading.Thread(target=work, daemon=True).start()

    def selected_job():
        sel = dl_list.curselection()
        return jobs[sel[0]] if sel and sel[0] < len(jobs) else active["job"]

    def pause_job():
        j = selected_job()
        if j and j["status"] == "running" and j["proc"]:
            j["status"] = "paused"
            j["proc"].terminate()

    def resume_job():
        j = selected_job()
        if j and j["status"] in ("paused", "error"):
            j["status"] = "queue"
            render_jobs()
            pump_queue()

    def cancel_job():
        j = selected_job()
        if not j:
            return
        if j["status"] == "running" and j["proc"]:
            j["status"] = "cancelled"
            j["proc"].terminate()
        elif j["status"] in ("queue", "paused"):
            j["status"] = "cancelled"
            render_jobs()

    drow = tk.Frame(dl, bg=BG)
    drow.pack(fill="x", pady=10)
    btn(drow, "⏸ Pause", pause_job, bg=CARD).pack(side="left", padx=(0, 8))
    btn(drow, "▶ Resume", resume_job, bg=CARD).pack(side="left", padx=(0, 8))
    btn(drow, "✕ Cancel", cancel_job, bg="#7f1d1d").pack(side="left")

    # ---- Settings ------------------------------------------------------------
    st = pages["settings"]
    lbl(st, "Settings", 15, True).pack(anchor="w", pady=(2, 12))

    def setting_row(title, sub):
        fr = tk.Frame(st, bg=CARD, highlightbackground=BORDER, highlightthickness=1)
        fr.pack(fill="x", pady=4)
        left = tk.Frame(fr, bg=CARD)
        left.pack(side="left", padx=14, pady=10)
        lbl(left, title, 12, True, bg=CARD).pack(anchor="w")
        lbl(left, sub, 9, color=MUTED, bg=CARD).pack(anchor="w")
        return fr

    fr = setting_row("⚡ Turbo speed", "একসাথে কয়টা connection (বেশি = দ্রুত, internet অনুযায়ী)")
    turbo_var = tk.IntVar(value=int(settings["turbo"]))
    tk.Spinbox(fr, from_=1, to=16, textvariable=turbo_var, width=5, bg=BG, fg=TEXT,
               bd=0, font=("Segoe UI", 13, "bold"),
               command=lambda: (settings.update(turbo=turbo_var.get()), save_settings(settings))
               ).pack(side="right", padx=14)

    fr = setting_row("📁 Download folder", settings["folder"])
    def pick_folder():
        d = filedialog.askdirectory(initialdir=settings["folder"])
        if d:
            settings["folder"] = d
            save_settings(settings)
            messagebox.showinfo(APP_NAME, f"এখন থেকে এখানে save হবে:\n{d}")
    btn(fr, "বদলান", pick_folder, bg=BG, size=10).pack(side="right", padx=14)

    fr = setting_row("📋 Clipboard watcher", "Video link copy করলেই app জিজ্ঞেস করবে download করবেন কিনা")
    clip_var = tk.BooleanVar(value=bool(settings["clipboard"]))
    tk.Checkbutton(fr, variable=clip_var, bg=CARD, activebackground=CARD,
                   selectcolor=ACCENT,
                   command=lambda: (settings.update(clipboard=clip_var.get()),
                                    save_settings(settings))).pack(side="right", padx=14)

    fr = setting_row("⟳ App Update", f"Version {VERSION} • Developer: {DEVELOPER}")
    def do_update_check():
        def work():
            _s, msg = check_update()
            root.after(0, lambda: messagebox.showinfo(APP_NAME, msg))
        threading.Thread(target=work, daemon=True).start()
    btn(fr, "Check করুন", do_update_check, bg=BG, size=10).pack(side="right", padx=14)

    fr = setting_row("🛠 Download engine update",
                     "YouTube/Facebook নিয়ম বদলালে এটা চাপুন (yt-dlp update হবে)")
    def do_engine_update():
        def work():
            msg = "Engine update করা গেল না। Internet ঠিক করে আবার চেষ্টা করুন।"
            try:
                if engine["cmd"] and engine["cmd"][0].endswith("yt-dlp.exe"):
                    p = subprocess.run(engine["cmd"] + ["-U"], capture_output=True,
                                       text=True, timeout=180)
                    msg = "✅ Engine update শেষ।" if p.returncode == 0 else msg
                else:
                    p = subprocess.run([sys.executable, "-m", "pip", "install", "-U",
                                        "yt-dlp"], capture_output=True, text=True,
                                       timeout=300)
                    msg = "✅ Engine update শেষ।" if p.returncode == 0 else msg
            except Exception:
                pass
            root.after(0, lambda: messagebox.showinfo(APP_NAME, msg))
        threading.Thread(target=work, daemon=True).start()
    btn(fr, "Update", do_engine_update, bg=BG, size=10).pack(side="right", padx=14)

    lbl(st, f"👤 Developer: {DEVELOPER}  •  {APP_NAME} PC v{VERSION}\n"
            "Private / login / DRM-lock করা ভিডিও download করা যায় না — app password চায় না।",
        9, color=MUTED).pack(anchor="w", pady=14)

    # clipboard watcher --------------------------------------------------------
    last_clip = {"text": ""}
    def watch_clipboard():
        if clip_var.get():
            try:
                text = root.clipboard_get()
            except Exception:
                text = ""
            if text and text != last_clip["text"]:
                last_clip["text"] = text
                if looks_like_video_link(text):
                    if messagebox.askyesno(
                            APP_NAME, "Video link copy করেছেন!\nDownload করবেন?"):
                        show("home")
                        link_entry.delete(0, "end")
                        link_entry.config(fg=TEXT)
                        link_entry.insert(0, extract_url(text))
                        fetch_formats(text)
        root.after(2000, watch_clipboard)

    # engine bootstrap ---------------------------------------------------------
    def boot():
        try:
            cmd, ffmpeg, aria2 = ensure_engine(
                progress=lambda m: root.after(0, lambda: status.config(text=m)))
            if not cmd:
                raise RuntimeError("yt-dlp missing")
            engine.update(cmd=cmd, ffmpeg=ffmpeg, aria2=aria2, ready=True)
            root.after(0, lambda: status.config(
                text="✅ Engine তৈরি" + (" • Turbo চালু" if aria2 else "")))
        except Exception:
            root.after(0, lambda: status.config(
                text="⚠ Engine নামানো গেল না — internet চালু করে app আবার খুলুন"))
    threading.Thread(target=boot, daemon=True).start()

    show("home")
    root.after(2000, watch_clipboard)
    if "--smoke-test" in sys.argv:
        root.after(1500, root.destroy)
    root.mainloop()


if __name__ == "__main__":
    main()
