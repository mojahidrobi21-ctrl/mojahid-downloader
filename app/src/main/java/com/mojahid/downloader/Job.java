package com.mojahid.downloader;

import org.json.JSONObject;

/** One download job (queued / running / paused / done / failed). */
public class Job {
    public static final String QUEUED = "QUEUED";
    public static final String RUNNING = "RUNNING";
    public static final String PAUSED = "PAUSED";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    public String id;
    public String url;
    public String title;
    public String channel;        // channel/uploader name, when known
    public String thumbnail;
    public String formatLabel;   // e.g. "1080p MP4"
    public String selector;      // yt-dlp -f selector
    public String ext;           // target ext: mp4/mp3/m4a/webm...
    public boolean audioOnly;
    public long expectedSize;
    public int height;
    public long downloadedBytes;
    public long totalBytes;
    public String status = QUEUED;
    public float progress;       // 0..100
    public long speedBps;
    public long etaSec = -1;
    public String error;         // raw error (diagnostics)
    public String savedUri;      // MediaStore uri or file path when done
    public String savedName;
    public long savedSize;
    public long createdAt;
    public long finishedAt;

    public boolean isActive() { return QUEUED.equals(status) || RUNNING.equals(status); }
    public boolean isFinished() {
        return DONE.equals(status) || FAILED.equals(status) || CANCELLED.equals(status);
    }

    public JSONObject toJson() {
        JSONObject j = new JSONObject();
        try {
            j.put("id", id); j.put("url", url); j.put("title", title);
            j.put("channel", channel);
            j.put("thumbnail", thumbnail); j.put("formatLabel", formatLabel);
            j.put("selector", selector); j.put("ext", ext);
            j.put("audioOnly", audioOnly); j.put("expectedSize", expectedSize);
            j.put("height", height); j.put("downloadedBytes", downloadedBytes);
            j.put("totalBytes", totalBytes);
            j.put("status", status); j.put("progress", progress);
            j.put("error", error); j.put("savedUri", savedUri);
            j.put("savedName", savedName); j.put("savedSize", savedSize);
            j.put("createdAt", createdAt); j.put("finishedAt", finishedAt);
        } catch (Exception ignored) {}
        return j;
    }

    public static Job fromJson(JSONObject j) {
        Job job = new Job();
        job.id = j.optString("id");
        job.url = j.optString("url");
        job.title = j.optString("title");
        job.channel = j.optString("channel", "");
        job.thumbnail = j.optString("thumbnail");
        job.formatLabel = j.optString("formatLabel");
        job.selector = j.optString("selector");
        job.ext = j.optString("ext");
        job.audioOnly = j.optBoolean("audioOnly");
        job.expectedSize = j.optLong("expectedSize");
        job.height = j.optInt("height");
        job.downloadedBytes = j.optLong("downloadedBytes");
        job.totalBytes = j.optLong("totalBytes");
        job.status = j.optString("status", QUEUED);
        // A job that was RUNNING when the app died becomes PAUSED (resumable).
        if (RUNNING.equals(job.status)) job.status = PAUSED;
        job.progress = (float) j.optDouble("progress", 0);
        job.error = j.optString("error", null);
        job.savedUri = j.optString("savedUri", null);
        job.savedName = j.optString("savedName", null);
        job.savedSize = j.optLong("savedSize");
        job.createdAt = j.optLong("createdAt");
        job.finishedAt = j.optLong("finishedAt");
        return job;
    }
}
