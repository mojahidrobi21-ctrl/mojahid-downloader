package com.mojahid.downloader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Turns yt-dlp's raw format list into a clean 144p..4K + audio list. Unit-tested. */
public final class FormatUtil {
    private FormatUtil() {}

    /** Effective quality height: smaller side, so portrait 1080x1920 = 1080p. */
    public static int effectiveHeight(Fmt f) {
        if (f.width > 0 && f.height > 0) return Math.min(f.width, f.height);
        return f.height;
    }

    private static boolean isStoryboard(Fmt f) {
        return "mhtml".equalsIgnoreCase(f.ext)
                || (f.note != null && f.note.toLowerCase().contains("storyboard"));
    }

    private static boolean hasVideo(Fmt f) {
        if (f.audioOnly) return false;
        if (f.vcodec != null && !"none".equalsIgnoreCase(f.vcodec)) return true;
        // Some extractors (generic/archive.org) leave codecs null on real files.
        return f.vcodec == null && (f.height > 0 || !hasAudio(f));
    }

    private static boolean hasAudio(Fmt f) {
        if (f.audioOnly) return true;
        return f.acodec != null && !"none".equalsIgnoreCase(f.acodec);
    }

    private static long estimateSize(Fmt f, double durationSec) {
        if (f.fileSize > 0) return f.fileSize;
        double kbps = f.tbr > 0 ? f.tbr : f.abr;
        if (kbps > 0 && durationSec > 0) {
            f.approxSize = true;
            return (long) (kbps * 1000.0 / 8.0 * durationSec);
        }
        return 0;
    }

    private static int codecScore(Fmt f) {
        String v = f.vcodec == null ? "" : f.vcodec.toLowerCase();
        int s = 0;
        if (v.startsWith("avc") || v.contains("h264")) s += 30000;       // plays everywhere
        else if (v.startsWith("av01") || v.startsWith("hev") || v.startsWith("hvc")) s += 20000;
        else if (v.startsWith("vp9") || v.startsWith("vp09")) s += 10000;
        if ("mp4".equalsIgnoreCase(f.ext)) s += 5000;
        if (f.fps >= 50) s += 40000;
        s += (int) Math.min(f.tbr, 20000);
        return s;
    }

    /**
     * @param raw         every format yt-dlp reported
     * @param durationSec video duration, 0 if unknown
     * @return video rows (best quality first), then MP3 + M4A audio rows
     */
    public static List<Fmt> cleanFormats(List<Fmt> raw, double durationSec) {
        List<Fmt> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;

        // Best audio stream (for merged-size estimates and audio rows)
        Fmt bestAudio = null;
        for (Fmt f : raw) {
            if (isStoryboard(f) || !f.audioOnly) continue;
            double score = (f.abr > 0 ? f.abr : f.tbr) + ("m4a".equalsIgnoreCase(f.ext) ? 1 : 0);
            double best = bestAudio == null ? -1
                    : (bestAudio.abr > 0 ? bestAudio.abr : bestAudio.tbr)
                    + ("m4a".equalsIgnoreCase(bestAudio.ext) ? 1 : 0);
            if (score > best) bestAudio = f;
        }
        long bestAudioSize = bestAudio == null ? 0 : estimateSize(bestAudio, durationSec);

        // Video rows deduped by effective height
        Map<Integer, Fmt> byHeight = new LinkedHashMap<>();
        Fmt fallback = null; // height unknown (direct file link)
        for (Fmt f : raw) {
            if (isStoryboard(f) || !hasVideo(f)) continue;
            f.videoOnly = !hasAudio(f) && f.acodec != null;
            long size = estimateSize(f, durationSec);
            if (f.videoOnly && size > 0 && bestAudioSize > 0) {
                size += bestAudioSize;
                f.approxSize = true;
            }
            f.fileSize = size;
            int eff = effectiveHeight(f);
            if (eff <= 0) {
                if (fallback == null || codecScore(f) > codecScore(fallback)) fallback = f;
                continue;
            }
            Fmt cur = byHeight.get(eff);
            if (cur == null || codecScore(f) > codecScore(cur)) byHeight.put(eff, f);
        }

        List<Integer> heights = new ArrayList<>(byHeight.keySet());
        Collections.sort(heights, Collections.reverseOrder());
        for (int h : heights) {
            Fmt f = byHeight.get(h);
            // Show label height = effective height (portrait-safe), keep real dims in sublabel
            Fmt row = copy(f);
            row.height = h;
            out.add(row);
        }
        if (out.isEmpty() && fallback != null) out.add(copy(fallback));

        // Audio rows: MP3 (converted, works everywhere) + M4A (original quality)
        boolean anyAudio = bestAudio != null;
        if (!anyAudio) {
            for (Fmt f : raw) if (hasAudio(f)) { anyAudio = true; break; }
        }
        if (anyAudio) {
            double abr = bestAudio != null ? (bestAudio.abr > 0 ? bestAudio.abr : bestAudio.tbr) : 128;
            long audioSize = bestAudioSize;
            if (audioSize == 0 && durationSec > 0 && abr > 0)
                audioSize = (long) (abr * 1000.0 / 8.0 * durationSec);

            Fmt mp3 = new Fmt();
            mp3.audioOnly = true;
            mp3.ext = "mp3";
            mp3.formatId = "bestaudio";
            mp3.abr = Math.min(abr > 0 ? abr : 192, 320);
            mp3.fileSize = audioSize;
            mp3.approxSize = true;
            out.add(mp3);

            Fmt m4a = new Fmt();
            m4a.audioOnly = true;
            m4a.ext = "m4a";
            m4a.formatId = bestAudio != null ? bestAudio.formatId : "bestaudio";
            m4a.abr = abr;
            m4a.fileSize = audioSize;
            m4a.approxSize = bestAudio == null || bestAudio.approxSize;
            out.add(m4a);
        }
        return out;
    }

    private static Fmt copy(Fmt f) {
        Fmt r = new Fmt();
        r.formatId = f.formatId; r.ext = f.ext; r.height = f.height; r.width = f.width;
        r.fps = f.fps; r.tbr = f.tbr; r.abr = f.abr; r.fileSize = f.fileSize;
        r.approxSize = f.approxSize; r.videoOnly = f.videoOnly; r.audioOnly = f.audioOnly;
        r.vcodec = f.vcodec; r.acodec = f.acodec; r.note = f.note;
        r.origWidth = f.origWidth > 0 ? f.origWidth : f.width;
        r.origHeight = f.origHeight > 0 ? f.origHeight : f.height;
        return r;
    }

    public static String humanSize(long bytes) {
        if (bytes <= 0) return "size জানা নেই";
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, mb < 10 ? "%.1f MB" : "%.0f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    public static String humanDuration(double sec) {
        if (sec <= 0) return "";
        long s = Math.round(sec);
        long h = s / 3600, m = (s % 3600) / 60, ss = s % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, ss);
        return String.format(Locale.US, "%d:%02d", m, ss);
    }

    public static String humanSpeed(double bytesPerSec) {
        if (bytesPerSec <= 0) return "";
        return humanSize((long) bytesPerSec) + "/s";
    }
}
