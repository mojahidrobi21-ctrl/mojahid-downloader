package com.mojahid.downloader;

import android.content.Context;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Fetches video info + formats with yt-dlp -J. Blocking: call off UI thread. */
public final class InfoFetcher {
    private InfoFetcher() {}

    public static VideoMeta fetch(Context ctx, String url) throws Exception {
        Engine.ensureBlocking(ctx);
        try {
            JSONObject json = runDumpJson(url, false);
            if (isPlaylist(json)) {
                // Pure playlist link: take the first video, tell the user honestly.
                return fromPlaylist(ctx, url, json);
            }
            return parse(url, json);
        } catch (Exception first) {
            // Some playlist links error out with --no-playlist; retry as playlist.
            String msg = String.valueOf(first.getMessage()).toLowerCase();
            if (msg.contains("playlist")) {
                JSONObject json = runDumpJson(url, true);
                if (isPlaylist(json)) return fromPlaylist(ctx, url, json);
                return parse(url, json);
            }
            throw first;
        }
    }

    private static boolean isPlaylist(JSONObject json) {
        return "playlist".equals(json.optString("_type")) || json.has("entries");
    }

    private static VideoMeta fromPlaylist(Context ctx, String url, JSONObject playlist)
            throws Exception {
        JSONArray entries = playlist.optJSONArray("entries");
        if (entries == null || entries.length() == 0)
            throw new Exception("Playlist-এ কোনো video পাওয়া যায়নি।");
        JSONObject first = entries.optJSONObject(0);
        if (first == null) throw new Exception("Playlist-এ কোনো video পাওয়া যায়নি।");

        VideoMeta meta;
        if (first.has("formats")) {
            meta = parse(url, first);
        } else {
            // Flat entry: fetch the first video's own info.
            String firstUrl = first.optString("webpage_url", first.optString("url", ""));
            if (firstUrl.isEmpty()) throw new Exception("Playlist-এর প্রথম video পাওয়া যায়নি।");
            meta = parse(url, runDumpJson(firstUrl, false));
            meta.downloadUrl = firstUrl;
        }
        meta.isPlaylist = true;
        meta.playlistCount = playlist.optInt("playlist_count", entries.length());
        return meta;
    }

    private static JSONObject runDumpJson(String url, boolean playlistItems) throws Exception {
        YoutubeDLRequest req = new YoutubeDLRequest(url);
        req.addOption("--dump-single-json");
        req.addOption("--no-warnings");
        req.addOption("--socket-timeout", 30);
        req.addOption("--retries", 3);
        if (playlistItems) req.addOption("--playlist-items", 1);
        else req.addOption("--no-playlist");
        YoutubeDLResponse resp = YoutubeDL.getInstance().execute(req);
        String out = resp.getOut() == null ? "" : resp.getOut().trim();
        int start = out.indexOf('{');
        if (start < 0) throw new Exception(resp.getErr());
        return new JSONObject(out.substring(start));
    }

    static VideoMeta parse(String url, JSONObject j) {
        VideoMeta m = new VideoMeta();
        m.url = url;
        m.downloadUrl = url;
        m.title = firstNonEmpty(j.optString("title"), j.optString("fulltitle"), "Video");
        m.uploader = firstNonEmpty(j.optString("uploader"), j.optString("channel"),
                j.optString("creator"), "");
        m.thumbnail = j.optString("thumbnail", "");
        if (m.thumbnail.isEmpty()) {
            JSONArray thumbs = j.optJSONArray("thumbnails");
            if (thumbs != null && thumbs.length() > 0) {
                JSONObject last = thumbs.optJSONObject(thumbs.length() - 1);
                if (last != null) m.thumbnail = last.optString("url", "");
            }
        }
        m.durationSec = j.optDouble("duration", 0);
        m.extractor = j.optString("extractor_key", j.optString("extractor", ""));

        List<Fmt> raw = new ArrayList<>();
        JSONArray formats = j.optJSONArray("formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f != null) raw.add(parseFormat(f));
            }
        }
        if (raw.isEmpty() && j.has("url")) {
            // Single direct media file with no format list.
            Fmt f = new Fmt();
            f.formatId = j.optString("format_id", "best");
            f.ext = j.optString("ext", "mp4");
            f.height = j.optInt("height", 0);
            f.width = j.optInt("width", 0);
            f.fileSize = j.optLong("filesize", j.optLong("filesize_approx", 0));
            raw.add(f);
        }
        m.formats = FormatUtil.cleanFormats(raw, m.durationSec);
        return m;
    }

    private static Fmt parseFormat(JSONObject f) {
        Fmt r = new Fmt();
        r.formatId = f.optString("format_id", "");
        r.ext = f.optString("ext", "");
        r.width = f.optInt("width", 0);
        r.height = f.optInt("height", 0);
        r.fps = (int) Math.round(f.optDouble("fps", 0));
        r.tbr = f.optDouble("tbr", 0);
        r.abr = f.optDouble("abr", 0);
        r.vcodec = f.isNull("vcodec") ? null : f.optString("vcodec", null);
        r.acodec = f.isNull("acodec") ? null : f.optString("acodec", null);
        r.note = f.optString("format_note", "");
        long size = f.optLong("filesize", 0);
        if (size <= 0) {
            size = f.optLong("filesize_approx", 0);
            if (size > 0) r.approxSize = true;
        }
        r.fileSize = size;
        r.audioOnly = "none".equalsIgnoreCase(r.vcodec)
                || (r.height == 0 && r.acodec != null && !"none".equalsIgnoreCase(r.acodec)
                && (r.vcodec == null || "none".equalsIgnoreCase(r.vcodec)));
        return r;
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && !v.trim().isEmpty()) return v.trim();
        return "";
    }
}
