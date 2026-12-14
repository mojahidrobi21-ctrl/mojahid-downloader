package com.mojahid.downloader;

import android.content.Context;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/** Fetches video info + formats with yt-dlp -J. Blocking: call off UI thread. */
public final class InfoFetcher {
    private InfoFetcher() {}

    /** Process id of the in-flight info fetch, so the popup can cancel it. */
    public static volatile String currentProcessId = null;

    // 30-minute info cache (memory + disk): re-share / retry is instant.
    private static final long CACHE_MS = 30L * 60 * 1000;
    private static final ConcurrentHashMap<String, Object[]> MEM = new ConcurrentHashMap<>();

    private static VideoMeta cacheGet(Context ctx, String url) {
        Object[] hit = MEM.get(url);
        if (hit != null && System.currentTimeMillis() - (Long) hit[0] < CACHE_MS)
            return (VideoMeta) hit[1];
        try {
            File f = cacheFile(ctx, url);
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < CACHE_MS) {
                byte[] buf = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int off = 0, n;
                    while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
                }
                VideoMeta meta = parse(url,
                        new JSONObject(new String(buf, StandardCharsets.UTF_8)));
                MEM.put(url, new Object[]{System.currentTimeMillis(), meta});
                return meta;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static void cachePut(Context ctx, String url, JSONObject json, VideoMeta meta) {
        MEM.put(url, new Object[]{System.currentTimeMillis(), meta});
        try {
            File f = cacheFile(ctx, url);
            f.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(json.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    private static File cacheFile(Context ctx, String url) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(url.getBytes(StandardCharsets.UTF_8));
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 12; i++) name.append(String.format("%02x", digest[i]));
        return new File(new File(ctx.getCacheDir(), "info"), name + ".json");
    }

    public static void cancelCurrent() {
        String id = currentProcessId;
        if (id != null) {
            try { YoutubeDL.getInstance().destroyProcessById(id); }
            catch (Exception ignored) {}
        }
    }

    public static VideoMeta fetch(Context ctx, String url) throws Exception {
        VideoMeta cached = cacheGet(ctx, url);
        if (cached != null) return cached;
        Engine.ensureBlocking(ctx);
        try {
            JSONObject json = runDumpJson(url, false);
            if (isPlaylist(json)) {
                // Pure playlist link: take the first video, tell the user honestly.
                return fromPlaylist(ctx, url, json);
            }
            VideoMeta meta = parse(url, json);
            cachePut(ctx, url, json, meta);
            return meta;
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
        req.addOption("--socket-timeout", 15);
        req.addOption("--retries", 2);
        req.addOption("--extractor-retries", 2);
        // Fast, reliable client set; web_embedded is slow/refused in 2026.
        req.addOption("--extractor-args", "youtube:player_client=default,-web_embedded");
        if (playlistItems) req.addOption("--playlist-items", 1);
        else req.addOption("--no-playlist");
        String pid = "info-" + System.nanoTime();
        currentProcessId = pid;
        YoutubeDLResponse resp;
        try {
            resp = YoutubeDL.getInstance().execute(req, pid,
                    (Function3<Float, Long, String, Unit>) (pr, eta, line) -> Unit.INSTANCE);
        } finally {
            if (pid.equals(currentProcessId)) currentProcessId = null;
        }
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

    /** One YouTube search result (flat, no formats yet). */
    public static class SearchResult {
        public String videoId;
        public String title;
        public String channel;
        public String thumbnail;
        public double durationSec;
        public String url() {
            return "https://www.youtube.com/watch?v=" + videoId;
        }
    }

    /**
     * YouTube search without any API key / sign-in, via yt-dlp ytsearch
     * with flat entries (fast: metadata only, no format extraction).
     * Blocking: call off UI thread.
     */
    public static List<SearchResult> searchYoutube(Context ctx, String query, int limit)
            throws Exception {
        Engine.ensureBlocking(ctx);
        YoutubeDLRequest req = new YoutubeDLRequest("ytsearch" + limit + ":" + query);
        req.addOption("--dump-single-json");
        req.addOption("--flat-playlist");
        req.addOption("--no-warnings");
        req.addOption("--socket-timeout", 15);
        req.addOption("--retries", 2);
        YoutubeDLResponse resp = YoutubeDL.getInstance().execute(req);
        String out = resp.getOut() == null ? "" : resp.getOut().trim();
        int start = out.indexOf('{');
        if (start < 0) throw new Exception(resp.getErr());
        JSONObject json = new JSONObject(out.substring(start));
        List<SearchResult> results = new ArrayList<>();
        JSONArray entries = json.optJSONArray("entries");
        if (entries == null) return results;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject e = entries.optJSONObject(i);
            if (e == null) continue;
            String id = e.optString("id", "");
            if (id.isEmpty()) continue;
            SearchResult r = new SearchResult();
            r.videoId = id;
            r.title = firstNonEmpty(e.optString("title"), "Video");
            r.channel = firstNonEmpty(e.optString("channel"),
                    e.optString("uploader"), "");
            r.durationSec = e.optDouble("duration", 0);
            JSONArray thumbs = e.optJSONArray("thumbnails");
            if (thumbs != null && thumbs.length() > 0) {
                // A middle thumbnail is plenty for a list row.
                JSONObject t = thumbs.optJSONObject(
                        Math.min(1, thumbs.length() - 1));
                if (t != null) r.thumbnail = t.optString("url", "");
            }
            if (r.thumbnail == null || r.thumbnail.isEmpty()) {
                r.thumbnail = "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg";
            }
            results.add(r);
        }
        return results;
    }

    public static String searchResultsToJson(List<SearchResult> results) {
        JSONArray arr = new JSONArray();
        for (SearchResult r : results) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", r.videoId);
                o.put("title", r.title);
                o.put("channel", r.channel);
                o.put("thumbnail", r.thumbnail);
                o.put("duration", r.durationSec);
            } catch (Exception ignored) {}
            arr.put(o);
        }
        return arr.toString();
    }

    public static List<SearchResult> searchResultsFromJson(String json) {
        List<SearchResult> out = new ArrayList<>();
        if (json == null) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                SearchResult r = new SearchResult();
                r.videoId = o.optString("id", "");
                r.title = o.optString("title", "Video");
                r.channel = o.optString("channel", "");
                r.thumbnail = o.optString("thumbnail", "");
                r.durationSec = o.optDouble("duration", 0);
                if (!r.videoId.isEmpty()) out.add(r);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /**
     * Direct stream URL for playing in the inbuilt player without
     * downloading. Progressive (video+audio in one file) formats only,
     * capped at 720p for smooth playback on mobile data. The URL expires
     * after a while — fetch it right before playing. Blocking.
     */
    public static String streamUrl(Context ctx, String url) throws Exception {
        Engine.ensureBlocking(ctx);
        YoutubeDLRequest req = new YoutubeDLRequest(url);
        req.addOption("-g");
        req.addOption("-f",
                "best[ext=mp4][height<=720][vcodec!=none][acodec!=none]"
                        + "/best[height<=720][vcodec!=none][acodec!=none]"
                        + "/best[vcodec!=none][acodec!=none]/best");
        req.addOption("--no-playlist");
        req.addOption("--no-warnings");
        req.addOption("--socket-timeout", 15);
        req.addOption("--extractor-args", "youtube:player_client=default,-web_embedded");
        YoutubeDLResponse resp = YoutubeDL.getInstance().execute(req);
        String out = resp.getOut() == null ? "" : resp.getOut().trim();
        for (String line : out.split("\n")) {
            String t = line.trim();
            if (t.startsWith("http")) return t;
        }
        throw new Exception(resp.getErr());
    }
}
