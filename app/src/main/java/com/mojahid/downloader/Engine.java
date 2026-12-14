package com.mojahid.downloader;

import android.content.Context;

import com.yausername.aria2c.Aria2c;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** yt-dlp + ffmpeg + aria2c engine lifecycle (init once, off the UI thread). */
public final class Engine {
    private Engine() {}

    private static volatile boolean ready = false;
    private static volatile String initError = null;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    public interface Callback {
        void onReady();
        void onError(String message);
    }

    public static boolean isReady() { return ready; }
    public static String initError() { return initError; }

    public static void warmUp(Context ctx) {
        ensure(ctx, new Callback() {
            @Override public void onReady() { autoUpdate(ctx); }
            @Override public void onError(String message) {}
        });
    }

    /**
     * Bundled yt-dlp (2025.11.12 + QuickJS) ages fast against YouTube.
     * Quietly pull the nightly engine in the background at most every
     * 3 days; never blocks the UI or the first info fetch.
     */
    public static void autoUpdate(Context ctx) {
        Context app = ctx.getApplicationContext();
        Store.init(app);
        long last = Store.engineUpdatedAt();
        if (System.currentTimeMillis() - last < 3L * 24 * 3600 * 1000) return;
        EXEC.execute(() -> {
            try {
                updateBlocking(app);
            } catch (Exception ignored) {
                // Slow/no net: keep the bundled engine, retry next launch.
            }
        });
    }

    public static void ensure(Context ctx, Callback cb) {
        if (ready) {
            if (cb != null) cb.onReady();
            return;
        }
        Context app = ctx.getApplicationContext();
        EXEC.execute(() -> {
            synchronized (Engine.class) {
                if (!ready) {
                    try {
                        YoutubeDL.getInstance().init(app);
                        FFmpeg.getInstance().init(app);
                        Aria2c.getInstance().init(app);
                        ready = true;
                        initError = null;
                    } catch (Exception e) {
                        initError = String.valueOf(e.getMessage());
                    }
                }
            }
            if (cb != null) {
                if (ready) cb.onReady();
                else cb.onError(initError);
            }
        });
    }

    /** Blocking init for background threads (service / info fetch). */
    public static void ensureBlocking(Context ctx) throws Exception {
        if (ready) return;
        synchronized (Engine.class) {
            if (ready) return;
            Context app = ctx.getApplicationContext();
            YoutubeDL.getInstance().init(app);
            FFmpeg.getInstance().init(app);
            Aria2c.getInstance().init(app);
            ready = true;
            initError = null;
        }
    }

    public static String version(Context ctx) {
        try {
            String v = YoutubeDL.getInstance().version(ctx.getApplicationContext());
            return v == null ? "জানা নেই" : v;
        } catch (Exception e) {
            return "জানা নেই";
        }
    }

    /** Download the newest yt-dlp engine (extractors) from the internet. Blocking. */
    public static String updateBlocking(Context ctx) throws Exception {
        ensureBlocking(ctx);
        // Nightly carries YouTube fixes weeks before stable.
        YoutubeDL.UpdateStatus status = YoutubeDL.getInstance().updateYoutubeDL(
                ctx.getApplicationContext(), YoutubeDL.UpdateChannel.NIGHTLY.INSTANCE);
        Store.init(ctx);
        Store.setEngineUpdatedAt(System.currentTimeMillis());
        return status == null ? "DONE" : status.name();
    }
}
