package com.mojahid.downloader;

import android.content.Context;
import android.util.Log;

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

    /** Process id of the in-flight YouTube search (new typing cancels it). */
    public static volatile String currentSearchId = null;

    // Last fetch durations (ms) — shown in copyable diagnostics.
    public static volatile long lastInfoMs = -1;
    public static volatile long lastSearchMs = -1;
    public static volatile long lastStreamMs = -1;

    public static String timingsSummary() {
        return "info=" + lastInfoMs + "ms search=" + lastSearchMs
                + "ms stream=" + lastStreamMs + "ms";
    }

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
        long t0 = System.currentTimeMillis();
        try {
            return fetchInner(ctx, url);
        } finally {
            lastInfoMs = System.currentTimeMillis() - t0;
            Log.i("MojahidDL", "info fetch " + lastInfoMs + "ms " + url);
        }
    }

    private static VideoMeta fetchInner(Context ctx, String url) throws Exception {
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
        req.addOption("--socket-timeout", 12);
        req.addOption("--retries", 1);
        req.addOption("--extractor-retries", 1);
        req.addOption("--no-check-formats");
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
        public String channelId = "";
        public String avatarUrl = "";
        public String thumbnail;
        public double durationSec;
        public long viewCount;
        public long timestampSec;
        public String url() {
            return "https://www.youtube.com/watch?v=" + videoId;
        }
    }

    /**
     * YouTube search without any API key / sign-in, via yt-dlp ytsearch
     * with flat entries (fast: metadata only, no format extraction).
     * Blocking: call off UI thread.
     */
    // Search-result cache (memory + disk, 1 day): repeat search / chip /
    // feed reopen is instant; UI revalidates in the background.
    private static final long SEARCH_CACHE_MS = 24L * 60 * 60 * 1000;
    private static final ConcurrentHashMap<String, Object[]> SEARCH_MEM =
            new ConcurrentHashMap<>();

    private static File searchCacheFile(Context ctx, String query) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(YtFormat.queryKey(query).getBytes(StandardCharsets.UTF_8));
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 12; i++) name.append(String.format("%02x", digest[i]));
        return new File(new File(ctx.getCacheDir(), "search"), name + ".json");
    }

    /** Cached results for this query (null if none / older than 1 day). */
    public static List<SearchResult> cachedSearch(Context ctx, String query) {
        String key = YtFormat.queryKey(query);
        Object[] hit = SEARCH_MEM.get(key);
        if (hit != null && YtFormat.cacheFresh((Long) hit[0],
                System.currentTimeMillis(), SEARCH_CACHE_MS)) {
            @SuppressWarnings("unchecked")
            List<SearchResult> list = (List<SearchResult>) hit[1];
            return list;
        }
        try {
            File f = searchCacheFile(ctx, query);
            if (f.exists() && YtFormat.cacheFresh(f.lastModified(),
                    System.currentTimeMillis(), SEARCH_CACHE_MS)) {
                byte[] buf = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int off = 0, n;
                    while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
                }
                List<SearchResult> list = searchResultsFromJson(
                        new String(buf, StandardCharsets.UTF_8));
                if (!list.isEmpty()) {
                    SEARCH_MEM.put(key, new Object[]{f.lastModified(), list});
                    return list;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Age of the cached search in ms, or -1 when there is none. */
    public static long searchCacheAgeMs(Context ctx, String query) {
        Object[] hit = SEARCH_MEM.get(YtFormat.queryKey(query));
        if (hit != null) return System.currentTimeMillis() - (Long) hit[0];
        try {
            File f = searchCacheFile(ctx, query);
            if (f.exists()) return System.currentTimeMillis() - f.lastModified();
        } catch (Exception ignored) {}
        return -1;
    }

    private static void putSearchCache(Context ctx, String query,
                                       List<SearchResult> results) {
        if (results.isEmpty()) return;
        SEARCH_MEM.put(YtFormat.queryKey(query),
                new Object[]{System.currentTimeMillis(), results});
        try {
            File f = searchCacheFile(ctx, query);
            f.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(searchResultsToJson(results)
                        .getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    /** Cancel the in-flight search (user typed something new). */
    public static void cancelSearch() {
        String id = currentSearchId;
        if (id != null) {
            try { YoutubeDL.getInstance().destroyProcessById(id); }
            catch (Exception ignored) {}
        }
    }

    public static List<SearchResult> searchYoutube(Context ctx, String query, int limit)
            throws Exception {
        long t0 = System.currentTimeMillis();
        try {
            return searchYoutubeInner(ctx, query, limit);
        } finally {
            lastSearchMs = System.currentTimeMillis() - t0;
            Log.i("MojahidDL", "search " + lastSearchMs + "ms " + query);
        }
    }

    private static List<SearchResult> searchYoutubeInner(Context ctx, String query,
                                                         int limit) throws Exception {
        // Fast path: Innertube WEB search (one HTTPS round-trip).
        try {
            List<SearchResult> fast = new ArrayList<>();
            for (Innertube.Item it : Innertube.search(query, limit)) {
                SearchResult r = new SearchResult();
                r.videoId = it.videoId;
                r.title = it.title;
                r.channel = it.channel;
                r.channelId = it.channelId;
                r.avatarUrl = it.avatarUrl;
                r.durationSec = it.durationSec;
                r.viewCount = it.viewCount;
                r.timestampSec = it.timestampSec;
                r.thumbnail = YtFormat.smallThumb(it.videoId, "");
                fast.add(r);
            }
            if (!fast.isEmpty()) {
                putSearchCache(ctx, query, fast);
                return fast;
            }
        } catch (Exception ignored) {}
        Engine.ensureBlocking(ctx);
        YoutubeDLRequest req = new YoutubeDLRequest("ytsearch" + limit + ":" + query);
        req.addOption("--dump-single-json");
        req.addOption("--flat-playlist");
        req.addOption("--no-warnings");
        req.addOption("--socket-timeout", 12);
        req.addOption("--retries", 1);
        req.addOption("--extractor-retries", 1);
        String pid = "search-" + System.nanoTime();
        currentSearchId = pid;
        YoutubeDLResponse resp;
        try {
            resp = YoutubeDL.getInstance().execute(req, pid,
                    (Function3<Float, Long, String, Unit>) (pr, eta, line) -> Unit.INSTANCE);
        } finally {
            if (pid.equals(currentSearchId)) currentSearchId = null;
        }
        String out = resp.getOut() == null ? "" : resp.getOut().trim();
        int start = out.indexOf('{');
        if (start < 0) throw new Exception(resp.getErr());
        JSONObject json = new JSONObject(out.substring(start));
        List<SearchResult> results = parseSearchEntries(json);
        putSearchCache(ctx, query, results);
        return results;
    }

    static List<SearchResult> parseSearchEntries(JSONObject json) {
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
                    e.optString("uploader"), e.optString("creator"), "");
            r.durationSec = e.optDouble("duration", 0);
            r.viewCount = e.optLong("view_count", 0);
            r.timestampSec = e.optLong("timestamp",
                    e.optLong("release_timestamp", 0));
            if (r.timestampSec <= 0) {
                String ud = e.optString("upload_date", ""); // YYYYMMDD
                if (ud.length() == 8) {
                    try {
                        java.text.SimpleDateFormat sdf =
                                new java.text.SimpleDateFormat("yyyyMMdd",
                                        java.util.Locale.US);
                        r.timestampSec = sdf.parse(ud).getTime() / 1000;
                    } catch (Exception ignored) {}
                }
            }
            // Small 320px thumbnail: fast on slow net, sharp enough for cards.
            r.thumbnail = YtFormat.smallThumb(id, "");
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
                o.put("channelId", r.channelId);
                o.put("avatar", r.avatarUrl);
                o.put("thumbnail", r.thumbnail);
                o.put("duration", r.durationSec);
                o.put("views", r.viewCount);
                o.put("ts", r.timestampSec);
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
                r.channelId = o.optString("channelId", "");
                r.avatarUrl = o.optString("avatar", "");
                r.thumbnail = o.optString("thumbnail", "");
                r.durationSec = o.optDouble("duration", 0);
                r.viewCount = o.optLong("views", 0);
                r.timestampSec = o.optLong("ts", 0);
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
    // Stream-URL cache: re-tapping the same video plays instantly.
    private static final ConcurrentHashMap<String, Object[]> STREAM_MEM =
            new ConcurrentHashMap<>();

    public static String streamUrl(Context ctx, String url) throws Exception {
        long t0 = System.currentTimeMillis();
        try {
            Object[] hit = STREAM_MEM.get(url);
            if (hit != null && System.currentTimeMillis() < (Long) hit[0]) {
                return (String) hit[1];
            }
            // YouTube play: Innertube client race only (~8s cap, HLS/
            // 360p first). yt-dlp fallback was the endless spinner;
            // yt-dlp remains for downloads + non-YouTube links.
            String vid = Innertube.videoIdOf(url);
            if (!vid.isEmpty()) {
                Innertube.Stream st = Innertube.playerStream(vid, false);
                STREAM_MEM.put(url, new Object[]{st.expiresAtMs, st.url});
                return st.url;
            }
            Engine.ensureBlocking(ctx);
            YoutubeDLRequest req = new YoutubeDLRequest(url);
            req.addOption("-g");
            // Progressive muxed first (plays immediately, no merge wait):
            // 720p -> 360p-ish -> any muxed -> best.
            req.addOption("-f",
                    "b[height<=360][vcodec!=none][acodec!=none]"
                            + "/b[height<=480][vcodec!=none][acodec!=none]"
                            + "/b[vcodec!=none][acodec!=none]/b");
            req.addOption("--no-playlist");
            req.addOption("--no-warnings");
            req.addOption("--socket-timeout", 12);
            req.addOption("--retries", 1);
            req.addOption("--extractor-retries", 1);
            req.addOption("--extractor-args",
                    "youtube:player_client=default,-web_embedded");
            // Watchdog: yt-dlp must never spin forever.
            String pid = "stream-" + System.nanoTime();
            java.util.concurrent.Future<YoutubeDLResponse> fut =
                    java.util.concurrent.Executors.newSingleThreadExecutor()
                            .submit(() -> YoutubeDL.getInstance().execute(
                                    req, pid,
                                    (Function3<Float, Long, String, Unit>)
                                            (pr, eta, line) -> Unit.INSTANCE));
            YoutubeDLResponse resp;
            try {
                resp = fut.get(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException te) {
                try {
                    YoutubeDL.getInstance().destroyProcessById(pid);
                } catch (Exception ignored) {}
                throw new Exception("timeout: ভিডিও আনতে বেশি সময় লাগছে");
            }
            String out = resp.getOut() == null ? "" : resp.getOut().trim();
            for (String line : out.split("\n")) {
                String t = line.trim();
                if (t.startsWith("http")) {
                    STREAM_MEM.put(url, new Object[]{
                            YtFormat.streamCacheUntilMs(t,
                                    System.currentTimeMillis()), t});
                    return t;
                }
            }
            throw new Exception(resp.getErr());
        } finally {
            lastStreamMs = System.currentTimeMillis() - t0;
            Log.i("MojahidDL", "stream " + lastStreamMs + "ms " + url);
        }
    }

    /** YouTube-style search suggestions (fast, 3s cap). */
    public static List<String> suggest(String query) throws Exception {
        return Innertube.suggest(query);
    }

    // Pre-resolve top cards' stream URLs (Innertube only, bounded).
    private static final java.util.concurrent.ExecutorService STREAM_PREFETCH =
            java.util.concurrent.Executors.newFixedThreadPool(2);

    public static void prefetchStreams(List<SearchResult> results, int count) {
        int n = Math.min(count, results.size());
        for (int i = 0; i < n; i++) {
            SearchResult r = results.get(i);
            Object[] hit = STREAM_MEM.get(r.url());
            if (hit != null
                    && System.currentTimeMillis() < (Long) hit[0]) continue;
            STREAM_PREFETCH.execute(() -> {
                try {
                    Innertube.Stream st =
                            Innertube.playerStream(r.videoId, false);
                    STREAM_MEM.put(r.url(),
                            new Object[]{st.expiresAtMs, st.url});
                } catch (Exception ignored) {}
            });
        }
    }
}
