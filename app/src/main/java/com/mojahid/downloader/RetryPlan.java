package com.mojahid.downloader;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-logic download retry ladder + progress parsing (unit-testable).
 *
 * YouTube in 2026 frequently 403s a specific stream/client/downloader
 * combination (SABR). Instead of failing, we walk a ladder: native
 * downloader with the default client, then other player clients, then a
 * height-capped fallback selector, then aria2. Non-YouTube keeps aria2
 * turbo first, then native.
 */
public final class RetryPlan {
    private RetryPlan() {}

    public static class Attempt {
        public final boolean aria2;
        public final String playerClient; // null = no extractor-args
        public final String selector;
        public final String labelBn;

        Attempt(boolean aria2, String playerClient, String selector, String labelBn) {
            this.aria2 = aria2;
            this.playerClient = playerClient;
            this.selector = selector;
            this.labelBn = labelBn;
        }
    }

    public static boolean isYouTube(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.US);
        return u.contains("youtube.com") || u.contains("youtu.be")
                || u.contains("youtube-nocookie.com");
    }

    /** Height-capped fallback selector that never pins one format id. */
    public static String fallbackSelector(int height, boolean audioOnly, String ext) {
        if (audioOnly) {
            return "mp3".equals(ext) ? "bestaudio/best"
                    : "bestaudio[ext=m4a]/bestaudio/best";
        }
        if (height > 0) {
            return "bv*[height<=" + height + "]+ba/b[height<=" + height + "]/"
                    + "bv*[height<=" + Math.max(144, height / 2) + "]+ba/b";
        }
        return "bv*+ba/b";
    }

    public static List<Attempt> ladder(String url, String selector, int height,
                                       boolean audioOnly, String ext) {
        List<Attempt> out = new ArrayList<>();
        String fb = fallbackSelector(height, audioOnly, ext);
        if (isYouTube(url)) {
            // Native downloader first: aria2 multi-connection triggers
            // 403/throttling on googlevideo URLs.
            out.add(new Attempt(false, "default,-web_embedded", selector, "সরাসরি"));
            out.add(new Attempt(false, "tv_samsung", selector, "অন্য পথে"));
            out.add(new Attempt(false, "visionos", fb, "অন্য quality-তে"));
            out.add(new Attempt(false, null, fb, "সাধারণ পথে"));
            out.add(new Attempt(true, "default,-web_embedded", fb, "Turbo দিয়ে"));
        } else {
            out.add(new Attempt(true, null, selector, "Turbo"));
            out.add(new Attempt(false, null, selector, "সরাসরি"));
            out.add(new Attempt(false, null, fb, "অন্য quality-তে"));
        }
        return out;
    }

    /** True when the failure looks like a platform refusal worth retrying. */
    public static boolean isRefusal(String error) {
        if (error == null) return false;
        String e = error.toLowerCase(Locale.US);
        return e.contains("403") || e.contains("forbidden")
                || e.contains("http error 4") || e.contains("sabr")
                || e.contains("sign in to confirm") || e.contains("po token")
                || e.contains("requested format is not available")
                || e.contains("unable to download");
    }

    // ---- progress parsing ----

    public static class Progress {
        public float percent = -1;
        public long speedBps = 0;
        public long etaSec = -1;
        public long downloadedBytes = 0;
        public long totalBytes = 0;
    }

    // [download]  12.3% of   34.00MiB at  303.00KiB/s ETA 01:40
    // [download]  12.3% of ~ 34.00MiB at  1.20MiB/s ETA 00:25
    private static final Pattern YTDLP = Pattern.compile(
            "\\[download\\]\\s+([0-9.]+)%\\s+of\\s+~?\\s*([0-9.]+)\\s*([KMGT]?i?B)"
                    + "(?:\\s+at\\s+([0-9.]+)\\s*([KMGT]?i?B)/s)?"
                    + "(?:\\s+ETA\\s+([0-9:]+))?");
    private static final Pattern YTDLP_SIMPLE = Pattern.compile(
            "\\[download\\]\\s+([0-9.]+)%.*?at\\s+([0-9.]+)\\s*([KMGT]?i?B)/s"
                    + "(?:\\s+ETA\\s+([0-9:]+))?");
    // [#a1b2c3 4.2MiB/34MiB(12%) CN:8 DL:303KiB ETA:1m39s]
    private static final Pattern ARIA2 = Pattern.compile(
            "([0-9.]+)\\s*([KMGT]?i?B)/([0-9.]+)\\s*([KMGT]?i?B)\\((\\d+)%\\)"
                    + ".*?DL:\\s*([0-9.]+)\\s*([KMGT]?i?B)"
                    + "(?:\\s+ETA:([0-9hms]+))?");

    public static Progress parseLine(String line) {
        Progress p = new Progress();
        if (line == null) return p;
        Matcher m = YTDLP.matcher(line);
        if (m.find()) {
            p.percent = parseFloat(m.group(1));
            p.totalBytes = (long) (parseDouble(m.group(2)) * unitBytes(m.group(3)));
            if (p.percent >= 0 && p.totalBytes > 0)
                p.downloadedBytes = (long) (p.totalBytes * p.percent / 100.0);
            if (m.group(4) != null)
                p.speedBps = (long) (parseDouble(m.group(4)) * unitBytes(m.group(5)));
            if (m.group(6) != null) p.etaSec = parseClock(m.group(6));
            return p;
        }
        Matcher a = ARIA2.matcher(line);
        if (a.find()) {
            p.downloadedBytes = (long) (parseDouble(a.group(1)) * unitBytes(a.group(2)));
            p.totalBytes = (long) (parseDouble(a.group(3)) * unitBytes(a.group(4)));
            p.percent = parseFloat(a.group(5));
            p.speedBps = (long) (parseDouble(a.group(6)) * unitBytes(a.group(7)));
            if (a.group(8) != null) p.etaSec = parseAriaEta(a.group(8));
            return p;
        }
        Matcher s = YTDLP_SIMPLE.matcher(line);
        if (s.find()) {
            p.percent = parseFloat(s.group(1));
            p.speedBps = (long) (parseDouble(s.group(2)) * unitBytes(s.group(3)));
            if (s.group(4) != null) p.etaSec = parseClock(s.group(4));
        }
        return p;
    }

    static double unitBytes(String unit) {
        if (unit == null) return 1;
        switch (unit.toUpperCase(Locale.US)) {
            case "KIB": return 1024;
            case "MIB": return 1024.0 * 1024;
            case "GIB": return 1024.0 * 1024 * 1024;
            case "TIB": return 1024.0 * 1024 * 1024 * 1024;
            case "KB": return 1000;
            case "MB": return 1000.0 * 1000;
            case "GB": return 1000.0 * 1000 * 1000;
            default: return 1;
        }
    }

    private static float parseFloat(String s) {
        try { return Float.parseFloat(s); } catch (Exception e) { return -1; }
    }

    private static double parseDouble(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    static long parseClock(String s) {
        try {
            long total = 0;
            for (String part : s.split(":")) total = total * 60 + Long.parseLong(part);
            return total;
        } catch (Exception e) {
            return -1;
        }
    }

    static long parseAriaEta(String s) {
        try {
            long total = 0;
            Matcher m = Pattern.compile("(\\d+)([hms])").matcher(s);
            boolean any = false;
            while (m.find()) {
                any = true;
                long v = Long.parseLong(m.group(1));
                total += "h".equals(m.group(2)) ? v * 3600
                        : "m".equals(m.group(2)) ? v * 60 : v;
            }
            return any ? total : -1;
        } catch (Exception e) {
            return -1;
        }
    }
}
