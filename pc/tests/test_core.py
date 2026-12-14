import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "app"))
import mojahid_downloader as md

SAMPLE = {
    "title": "Test Video", "duration": 600, "uploader": "Channel",
    "formats": [
        {"format_id": "140", "ext": "m4a", "acodec": "mp4a", "vcodec": "none",
         "abr": 128, "filesize": 9_600_000},
        {"format_id": "137", "ext": "mp4", "vcodec": "avc1", "acodec": "none",
         "height": 1080, "fps": 30, "filesize": 90_000_000},
        {"format_id": "248", "ext": "webm", "vcodec": "vp9", "acodec": "none",
         "height": 1080, "fps": 30, "filesize": 70_000_000},
        {"format_id": "136", "ext": "mp4", "vcodec": "avc1", "acodec": "none",
         "height": 720, "filesize": 45_000_000},
        {"format_id": "160", "ext": "mp4", "vcodec": "avc1", "acodec": "none",
         "height": 144, "tbr": 100},
        {"format_id": "313", "ext": "webm", "vcodec": "vp9", "acodec": "none",
         "height": 2160, "filesize": 400_000_000},
        {"format_id": "18", "ext": "mp4", "vcodec": "avc1", "acodec": "mp4a",
         "height": 360, "filesize": 20_000_000},
    ],
}


def test_extract_url():
    assert md.extract_url("দেখো https://youtu.be/abc123 দারুণ") == "https://youtu.be/abc123"
    assert md.extract_url("no link") is None
    assert md.looks_like_video_link("https://www.tiktok.com/@x/video/1")
    assert not md.looks_like_video_link("https://example.com/page")


def test_parse_formats():
    choices = md.parse_formats(SAMPLE)
    labels = [c["label"] for c in choices]
    assert labels == ["2160p", "1080p", "720p", "360p", "144p", "MP3 Audio", "M4A Audio"], labels
    by = {c["label"]: c for c in choices}
    assert by["2160p"]["badge"] == "4K"
    assert by["1080p"]["size"] == 90_000_000 + 9_600_000  # mp4 preferred + audio merged
    assert by["360p"]["size"] == 20_000_000               # progressive: no double audio
    assert by["144p"]["size"] == 100 * 1000 // 8 * 600 + 9_600_000  # tbr estimate + audio
    assert by["MP3 Audio"]["audio_format"] == "mp3"


def test_map_error():
    assert "private" in md.map_error("ERROR: Private video")
    assert "login" in md.map_error("Sign in to confirm your age")
    assert "DRM" in md.map_error("This video is DRM protected")
    assert "403" in md.map_error("HTTP Error 403: Forbidden")
    assert "চিনতে পারল না" in md.map_error("Unsupported URL: https://x")
    assert "Internet" in md.map_error("urlopen error timed out")


def test_parse_progress():
    p = md.parse_progress("[download]  64.2% of  420.00MiB at    8.50MiB/s ETA 00:18")
    assert p == {"percent": 64.2, "speed": "8.50MiB/s", "eta": "00:18"}
    p = md.parse_progress("[#a1b2c3 268MiB/420MiB(64%) CN:8 DL:8.5MiB ETA:18s]")
    assert p["percent"] == 64 and p["speed"] == "8.5MiB/s"
    assert md.parse_progress("random line") is None


def test_build_args():
    choice = {"kind": "video", "label": "1080p", "selector": "bestvideo[height<=1080]+bestaudio"}
    args = md.build_download_args(["yt-dlp"], "https://youtu.be/x", choice,
                                  "/tmp/dl", turbo=8, aria2_path="aria2c",
                                  ffmpeg_path="ffmpeg")
    assert "--external-downloader" in args and "aria2c" in args
    assert any("-x 8 -s 8" in a for a in args)
    assert "--continue" in args and args[-1] == "https://youtu.be/x"
    audio = {"kind": "audio", "label": "MP3 Audio", "selector": "bestaudio",
             "audio_format": "mp3"}
    args = md.build_download_args(["yt-dlp"], "u", audio, "/tmp/dl", turbo=1)
    assert "-x" in args and "mp3" in args
    assert "--external-downloader" not in args  # turbo=1 -> native


def test_parse_search_and_sizes():
    rows = md.parse_search({"entries": [
        {"id": "abc", "title": "Gaan", "uploader": "Ch", "duration": 245},
        None, {"title": "no id"}]})
    assert rows == [{"title": "Gaan", "channel": "Ch", "duration": "4:05",
                     "url": "https://www.youtube.com/watch?v=abc"}]
    assert md.human_size(1536) == "1.5 KB"
    assert md.human_size(None) == "জানা নেই"
    assert md.human_duration(3725) == "1:02:05"


if __name__ == "__main__":
    for name, fn in sorted(globals().items()):
        if name.startswith("test_"):
            fn()
            print("PASS", name)
    print("ALL TESTS PASSED")
