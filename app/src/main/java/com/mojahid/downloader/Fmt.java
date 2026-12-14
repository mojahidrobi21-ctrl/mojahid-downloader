package com.mojahid.downloader;

/** One downloadable format choice shown to the user. */
public class Fmt {
    public String formatId;      // yt-dlp format_id (or "bestaudio" etc.)
    public String ext;           // mp4 / webm / m4a / mp3 ...
    public int height;           // 144..2160, 0 if unknown / audio
    public int width;
    public int origWidth;   // real dimensions for display
    public int origHeight;
    public int fps;
    public double tbr;           // total bitrate kbps, 0 unknown
    public double abr;           // audio bitrate kbps, 0 unknown
    public long fileSize;        // bytes, 0 unknown (already includes audio if merged)
    public boolean approxSize;   // size is an estimate
    public boolean videoOnly;    // needs best-audio merged in
    public boolean audioOnly;
    public String vcodec;
    public String acodec;
    public String note;          // format_note from yt-dlp

    /** Selector passed to yt-dlp -f for this choice. */
    public String selector() {
        if (audioOnly) {
            if ("mp3".equals(ext)) return "bestaudio/best";
            // M4A row: prefer a real m4a stream, else best audio (converted).
            return "bestaudio[ext=m4a]/bestaudio/best";
        }
        // Never pin a single format id: if YouTube refuses that stream
        // (403/SABR), yt-dlp falls through to a height-capped chain.
        String fb = RetryPlan.fallbackSelector(height, false, ext);
        if (videoOnly) {
            return formatId + "+bestaudio[ext=m4a]/" + formatId + "+bestaudio/"
                    + formatId + "/" + fb;
        }
        if (height > 0) return formatId + "/" + fb;
        return formatId + "/bv*+ba/b";
    }

    /** Big label, e.g. "1080p", "4K", "MP3 Audio". */
    public String label() {
        if (audioOnly) return ext.toUpperCase() + " Audio";
        if (height >= 2160) return "4K";
        if (height >= 1440) return "1440p";
        if (height > 0) return height + "p";
        return "সেরা Quality";
    }

    public String subLabel() {
        StringBuilder sb = new StringBuilder();
        sb.append(ext == null ? "" : ext.toUpperCase());
        int w = origWidth > 0 ? origWidth : width, h = origHeight > 0 ? origHeight : height;
        if (!audioOnly && w > 0 && h > 0) sb.append(" • ").append(w).append("×").append(h);
        if (fps > 30) sb.append(" • ").append(fps).append("fps");
        if (audioOnly && abr > 0) sb.append(" • ").append(Math.round(abr)).append(" kbps");
        if (videoOnly) sb.append(" • শব্দসহ");
        return sb.toString();
    }
}
