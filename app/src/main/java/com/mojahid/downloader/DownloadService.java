package com.mojahid.downloader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/**
 * Foreground download service: one active download at a time, rest queued.
 * Turbo = aria2c multi-connection (auto-fallback to yt-dlp internal
 * downloader with concurrent fragments) + pause/resume via --continue.
 */
public class DownloadService extends Service {
    private static final String CHANNEL_ID = "downloads";
    private static final int FG_ID = 1001;

    public static final String ACTION_START = "start";
    public static final String ACTION_PAUSE = "pause";
    public static final String ACTION_CANCEL = "cancel";
    private static final String EXTRA_ID = "job_id";

    private static final List<Job> JOBS = new ArrayList<>();
    private static boolean loaded = false;
    private static volatile Job current;
    private static volatile String pauseRequestedId;
    private static volatile String cancelRequestedId;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean loopRunning = false;
    private PowerManager.WakeLock wakeLock;

    // ---------------- static API used by the UI ----------------

    public static synchronized List<Job> jobs(Context ctx) {
        ensureLoaded(ctx);
        return new ArrayList<>(JOBS);
    }

    public static Job newJob(String url, String title, String thumbnail, Fmt fmt) {
        Job job = new Job();
        job.id = UUID.randomUUID().toString();
        job.url = url;
        job.title = title;
        job.thumbnail = thumbnail;
        job.formatLabel = fmt.label() + " " + (fmt.ext == null ? "" : fmt.ext.toUpperCase());
        job.selector = fmt.selector();
        job.ext = fmt.audioOnly ? fmt.ext : "mp4";
        job.audioOnly = fmt.audioOnly;
        job.expectedSize = fmt.fileSize;
        job.status = Job.QUEUED;
        job.createdAt = System.currentTimeMillis();
        return job;
    }

    public static void enqueue(Context ctx, Job job) {
        synchronized (DownloadService.class) {
            ensureLoaded(ctx);
            JOBS.add(job);
            persist();
        }
        startService(ctx);
    }

    public static void pause(Context ctx, String id) {
        Job job = find(ctx, id);
        if (job == null) return;
        if (Job.QUEUED.equals(job.status)) {
            job.status = Job.PAUSED;
            persist();
        } else if (Job.RUNNING.equals(job.status)) {
            pauseRequestedId = id;
            YoutubeDL.getInstance().destroyProcessById(id);
        }
    }

    public static void resume(Context ctx, String id) {
        Job job = find(ctx, id);
        if (job == null) return;
        if (Job.PAUSED.equals(job.status) || Job.FAILED.equals(job.status)) {
            job.status = Job.QUEUED;
            job.error = null;
            persist();
            startService(ctx);
        }
    }

    public static void cancel(Context ctx, String id) {
        Job job = find(ctx, id);
        if (job == null) return;
        if (Job.RUNNING.equals(job.status)) {
            cancelRequestedId = id;
            YoutubeDL.getInstance().destroyProcessById(id);
        } else {
            job.status = Job.CANCELLED;
            job.finishedAt = System.currentTimeMillis();
            deleteWorkDir(ctx, id);
            persist();
        }
    }

    public static void remove(Context ctx, String id) {
        synchronized (DownloadService.class) {
            ensureLoaded(ctx);
            JOBS.removeIf(j -> j.id.equals(id) && !Job.RUNNING.equals(j.status));
            persist();
        }
        deleteWorkDir(ctx, id);
    }

    public static void clearFinished(Context ctx) {
        synchronized (DownloadService.class) {
            ensureLoaded(ctx);
            JOBS.removeIf(Job::isFinished);
            persist();
        }
    }

    private static Job find(Context ctx, String id) {
        synchronized (DownloadService.class) {
            ensureLoaded(ctx);
            for (Job j : JOBS) if (j.id.equals(id)) return j;
            return null;
        }
    }

    private static synchronized void ensureLoaded(Context ctx) {
        if (!loaded) {
            Store.init(ctx);
            JOBS.clear();
            JOBS.addAll(Store.loadJobs());
            loaded = true;
        }
    }

    private static void persist() {
        synchronized (DownloadService.class) {
            Store.saveJobs(new ArrayList<>(JOBS));
        }
    }

    private static void startService(Context ctx) {
        Intent i = new Intent(ctx, DownloadService.class).setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    private static File workDir(Context ctx, String id) {
        File base = ctx.getExternalFilesDir(null);
        if (base == null) base = ctx.getFilesDir();
        return new File(new File(base, "work"), id);
    }

    private static void deleteWorkDir(Context ctx, String id) {
        deleteRecursively(workDir(ctx, id));
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursively(k);
        f.delete();
    }

    // ---------------- service lifecycle ----------------

    @Override
    public void onCreate() {
        super.onCreate();
        ensureLoaded(this);
        createChannel();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                "MojahidDownloader:download");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        String id = intent == null ? null : intent.getStringExtra(EXTRA_ID);
        if (ACTION_PAUSE.equals(action) && id != null) {
            pause(this, id);
            return START_STICKY;
        }
        if (ACTION_CANCEL.equals(action) && id != null) {
            cancel(this, id);
            return START_STICKY;
        }
        startForeground(FG_ID, buildNotification(null));
        if (!loopRunning) {
            loopRunning = true;
            executor.execute(this::processQueue);
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void processQueue() {
        try {
            while (true) {
                Job next = null;
                synchronized (DownloadService.class) {
                    for (Job j : JOBS) {
                        if (Job.QUEUED.equals(j.status)) { next = j; break; }
                    }
                }
                if (next == null) break;
                runJob(next);
            }
        } finally {
            current = null;
            loopRunning = false;
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            stopForeground(true);
            stopSelf();
        }
    }

    private void runJob(Job job) {
        current = job;
        job.status = Job.RUNNING;
        job.speedBps = 0;
        persist();
        updateNotification(job);
        if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(6 * 60 * 60 * 1000L);

        Exception failure = null;
        // Attempt 1: aria2c turbo. Attempt 2 (only if 1 failed): internal downloader.
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                downloadOnce(job, attempt == 0);
                failure = null;
                break;
            } catch (Exception e) {
                failure = e;
                if (isCancelOrPause(job)) break;
                // else fall through to the internal-downloader retry
            }
        }

        if (failure == null) {
            try {
                finishJob(job);
            } catch (Exception e) {
                job.status = Job.FAILED;
                job.error = String.valueOf(e.getMessage());
                job.finishedAt = System.currentTimeMillis();
                notifyDone(job, false);
            }
        } else if (cancelRequestedId != null && cancelRequestedId.equals(job.id)) {
            cancelRequestedId = null;
            job.status = Job.CANCELLED;
            job.finishedAt = System.currentTimeMillis();
            deleteWorkDir(this, job.id);
        } else if (pauseRequestedId != null && pauseRequestedId.equals(job.id)) {
            pauseRequestedId = null;
            job.status = Job.PAUSED; // .part file kept: resume continues from here
            job.speedBps = 0;
        } else {
            job.status = Job.FAILED;
            job.error = String.valueOf(failure.getMessage());
            job.finishedAt = System.currentTimeMillis();
            notifyDone(job, false);
        }
        job.speedBps = 0;
        persist();
        updateNotification(null);
    }

    private boolean isCancelOrPause(Job job) {
        return job.id.equals(pauseRequestedId) || job.id.equals(cancelRequestedId);
    }

    private void downloadOnce(Job job, boolean useAria2) throws Exception {
        Engine.ensureBlocking(this);
        File dir = workDir(this, job.id);
        if (!dir.exists()) dir.mkdirs();
        int turbo = Store.turbo();

        YoutubeDLRequest req = new YoutubeDLRequest(job.url);
        req.addOption("-o", new File(dir, "%(title).100B [%(id)s].%(ext)s").getAbsolutePath());
        req.addOption("-f", job.selector);
        req.addOption("--no-playlist");
        req.addOption("--continue");                 // resume partial files
        req.addOption("--retries", 10);              // auto-retry on network drops
        req.addOption("--fragment-retries", 10);
        req.addOption("--retry-sleep", 3);
        req.addOption("--socket-timeout", 30);
        req.addOption("--concurrent-fragments", turbo); // turbo for DASH/HLS
        req.addOption("--newline");
        req.addOption("--no-warnings");
        req.addOption("--windows-filenames");
        if (useAria2) {
            // Turbo multi-connection for direct (progressive) files.
            req.addOption("--downloader", "aria2c");
            req.addOption("--downloader-args", "aria2c:-x " + turbo + " -s " + turbo
                    + " -k 1M --file-allocation=none --summary-interval=1"
                    + " --console-log-level=warn --download-result=hide");
        }
        if (job.audioOnly) {
            req.addOption("-x");
            req.addOption("--audio-format", job.ext); // mp3 / m4a
            req.addOption("--audio-quality", 0);
        } else {
            req.addOption("--merge-output-format", "mp4"); // 4K video + best audio
        }

        final long[] lastNotify = {0};
        YoutubeDL.getInstance().execute(req, job.id,
                (Function3<Float, Long, String, Unit>) (progress, eta, line) -> {
                    parseProgress(job, progress, eta, line);
                    long now = System.currentTimeMillis();
                    if (now - lastNotify[0] > 700) {
                        lastNotify[0] = now;
                        updateNotification(job);
                    }
                    return Unit.INSTANCE;
                });
    }

    private static final Pattern YTDLP_LINE = Pattern.compile(
            "\\[download\\]\\s+([0-9.]+)%.*?at\\s+([0-9.]+)\\s*([KMGT]?i?B)/s(?:\\s+ETA\\s+([0-9:]+))?");
    private static final Pattern ARIA2_LINE = Pattern.compile(
            "\\((\\d+)%\\).*?DL:([0-9.]+)([KMGT]?i?B)(?:\\s+ETA:([0-9hms]+))?");

    private void parseProgress(Job job, Float progress, Long eta, String line) {
        if (progress != null && progress > 0 && progress <= 100) job.progress = progress;
        if (eta != null && eta >= 0) job.etaSec = eta;
        if (line == null) return;
        Matcher m = YTDLP_LINE.matcher(line);
        if (m.find()) {
            job.progress = Float.parseFloat(m.group(1));
            job.speedBps = (long) (Double.parseDouble(m.group(2)) * unitBytes(m.group(3)));
            if (m.group(4) != null) job.etaSec = parseClock(m.group(4));
            return;
        }
        Matcher a = ARIA2_LINE.matcher(line);
        if (a.find()) {
            job.progress = Float.parseFloat(a.group(1));
            job.speedBps = (long) (Double.parseDouble(a.group(2)) * unitBytes(a.group(3)));
        }
    }

    private static double unitBytes(String unit) {
        if (unit == null) return 1;
        switch (unit.toUpperCase(Locale.US)) {
            case "KIB": return 1024;
            case "MIB": return 1024.0 * 1024;
            case "GIB": return 1024.0 * 1024 * 1024;
            case "KB": return 1000;
            case "MB": return 1000.0 * 1000;
            case "GB": return 1000.0 * 1000 * 1000;
            default: return 1;
        }
    }

    private static long parseClock(String s) {
        try {
            long total = 0;
            for (String part : s.split(":")) total = total * 60 + Long.parseLong(part);
            return total;
        } catch (Exception e) {
            return -1;
        }
    }

    private void finishJob(Job job) throws Exception {
        File dir = workDir(this, job.id);
        File best = null;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName().toLowerCase(Locale.US);
                if (n.endsWith(".part") || n.endsWith(".ytdl") || n.endsWith(".aria2")
                        || n.endsWith(".temp") || n.endsWith(".tmp")) continue;
                if (best == null || f.length() > best.length()) best = f;
            }
        }
        if (best == null || best.length() == 0)
            throw new Exception("Download শেষ হলেও file পাওয়া যায়নি।");

        String name = best.getName();
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : job.ext;
        Saver.Saved saved = Saver.saveFile(this, best, name, ext);
        job.savedUri = saved.uri;
        job.savedName = saved.name;
        job.savedSize = saved.size;
        job.progress = 100f;
        job.status = Job.DONE;
        job.finishedAt = System.currentTimeMillis();
        deleteWorkDir(this, job.id);
        notifyDone(job, true);
    }

    // ---------------- notifications ----------------

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    "Download", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Download progress");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private PendingIntent serviceIntent(String action, String id, int code) {
        Intent i = new Intent(this, DownloadService.class).setAction(action)
                .putExtra(EXTRA_ID, id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getService(this, code, i, flags);
    }

    private Notification buildNotification(Job job) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(openPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (job == null) {
            b.setContentTitle("Mojahid Downloader")
                    .setContentText("Download চলছে…");
        } else {
            StringBuilder text = new StringBuilder();
            text.append(job.formatLabel).append(" • ")
                    .append(String.format(Locale.US, "%.0f%%", job.progress));
            if (job.speedBps > 0)
                text.append(" • ").append(FormatUtil.humanSpeed(job.speedBps));
            if (job.etaSec > 0)
                text.append(" • বাকি ").append(FormatUtil.humanDuration(job.etaSec));
            b.setContentTitle(job.title == null ? "Download" : job.title)
                    .setContentText(text.toString())
                    .setProgress(100, (int) job.progress, job.progress <= 0)
                    .addAction(android.R.drawable.ic_media_pause, "Pause",
                            serviceIntent(ACTION_PAUSE, job.id, 1))
                    .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel",
                            serviceIntent(ACTION_CANCEL, job.id, 2));
        }
        return b.build();
    }

    private void updateNotification(Job job) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(FG_ID, buildNotification(job));
    }

    private void notifyDone(Job job, boolean success) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(success ? "Download শেষ ✓" : "Download হয়নি")
                .setContentText(success
                        ? (job.savedName + " • Downloads/" + Saver.FOLDER)
                        : Errors.friendly(job.error))
                .setAutoCancel(true);
        if (success && job.savedUri != null && job.savedUri.startsWith("content://")) {
            Intent view = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(job.savedUri), Saver.mimeFor(job.ext))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            b.setContentIntent(PendingIntent.getActivity(this, job.id.hashCode(), view, flags));
        }
        nm.notify(2000 + Math.abs(job.id.hashCode() % 1000), b.build());
    }
}
