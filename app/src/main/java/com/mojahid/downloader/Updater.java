package com.mojahid.downloader;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * In-app auto-update via GitHub, same system as Router Control.
 * Source: raw.githubusercontent.com/mojahidrobi21-ctrl/mojahid-downloader/main/version.json
 *   {versionCode, versionName, apk_url, apk_b64_url, notes_bn}
 * Supports a direct .apk URL and a base64-text APK (streaming decode).
 * Fails gracefully (Bengali) while the repo does not exist yet.
 */
public final class Updater {
    private Updater() {}

    public static final String VERSION_JSON_URL =
            "https://raw.githubusercontent.com/mojahidrobi21-ctrl/mojahid-downloader/main/version.json";
    private static final long CHECK_THROTTLE_MS = 6 * 60 * 60 * 1000L; // 6 hours

    public static class Info {
        public int versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String apkB64Url = "";
        public String notesBn = "";
        public boolean updateAvailable;
    }

    public interface Progress {
        void onProgress(long downloaded, long total, long speedBps);
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext()
                .getSharedPreferences("mojahid_downloader", Context.MODE_PRIVATE);
    }

    public static int currentVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            return (int) (Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Exception e) {
            return 1;
        }
    }

    public static String currentVersionName(Context ctx) {
        try {
            return ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "1.0";
        }
    }

    /** Cached result of the last check (for the badge), or null. */
    public static Info cached(Context ctx) {
        String json = prefs(ctx).getString("update_info", null);
        if (json == null) return null;
        try {
            return parse(ctx, new JSONObject(json));
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean shouldAutoCheck(Context ctx) {
        long last = prefs(ctx).getLong("update_last_check", 0);
        return System.currentTimeMillis() - last > CHECK_THROTTLE_MS;
    }

    /** Blocking network check. Throws with a Bengali message on failure. */
    public static Info check(Context ctx) throws Exception {
        HttpURLConnection conn = open(VERSION_JSON_URL);
        int code = conn.getResponseCode();
        if (code == 404) {
            throw new Exception("Update server এখনো setup হয়নি। "
                    + "GitHub-এ \"mojahid-downloader\" repo তৈরি হলে এখান থেকে automatic update আসবে।");
        }
        if (code != 200) throw new Exception("Update check করা যায়নি (HTTP " + code + ")।");
        String body = readAll(conn.getInputStream());
        JSONObject json = new JSONObject(body);
        Info info = parse(ctx, json);
        prefs(ctx).edit()
                .putString("update_info", body)
                .putLong("update_last_check", System.currentTimeMillis())
                .apply();
        return info;
    }

    private static Info parse(Context ctx, JSONObject json) {
        Info info = new Info();
        info.versionCode = json.optInt("versionCode", 0);
        info.versionName = json.optString("versionName", "");
        info.apkUrl = json.optString("apk_url", "");
        info.apkB64Url = json.optString("apk_b64_url", "");
        info.notesBn = json.optString("notes_bn", "");
        info.updateAvailable = info.versionCode > currentVersionCode(ctx)
                && (!info.apkUrl.isEmpty() || !info.apkB64Url.isEmpty());
        return info;
    }

    /**
     * Downloads the new APK (direct or base64) into external-files/updates/,
     * streaming so a large APK never sits in RAM. Verifies it is really this
     * app and really newer before returning the file.
     */
    public static File downloadApk(Context ctx, Info info, Progress progress) throws Exception {
        File dir = new File(ctx.getExternalFilesDir(null), "updates");
        if (!dir.exists()) dir.mkdirs();
        File dest = new File(dir, "MojahidDownloader-update.apk");
        File tmp = new File(dir, "update.part");

        boolean useB64 = info.apkUrl.isEmpty() && !info.apkB64Url.isEmpty();
        String url = useB64 ? info.apkB64Url : info.apkUrl;
        if (url.isEmpty()) throw new Exception("Update file-এর link পাওয়া যায়নি।");

        HttpURLConnection conn = open(url);
        int code = conn.getResponseCode();
        if (code != 200) throw new Exception("Update download হয়নি (HTTP " + code + ")।");
        long contentLength = conn.getContentLengthLong();
        final long total = (useB64 && contentLength > 0) ? contentLength * 3 / 4 : contentLength;

        long written = 0;
        long start = System.currentTimeMillis();
        try (InputStream in = conn.getInputStream();
             OutputStream out = new FileOutputStream(tmp)) {
            if (useB64) {
                written = decodeBase64Stream(in, out, (done) -> {
                    if (progress != null)
                        progress.onProgress(done, total, speed(done, start));
                });
            } else {
                byte[] buf = new byte[128 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    written += n;
                    if (progress != null)
                        progress.onProgress(written, total, speed(written, start));
                }
            }
        }

        if (written < 1024 * 1024) {
            tmp.delete();
            throw new Exception("Update file-টা ঠিকমতো নামেনি। আবার চেষ্টা করুন।");
        }
        // Verify: must be this app, and newer than the installed version.
        PackageInfo archive = ctx.getPackageManager()
                .getPackageArchiveInfo(tmp.getAbsolutePath(), 0);
        if (archive == null || !ctx.getPackageName().equals(archive.packageName)) {
            tmp.delete();
            throw new Exception("Update file-টা এই app-এর নয়। Update বন্ধ করা হলো।");
        }
        long archiveCode = Build.VERSION.SDK_INT >= 28
                ? archive.getLongVersionCode() : archive.versionCode;
        if (archiveCode <= currentVersionCode(ctx)) {
            tmp.delete();
            throw new Exception("এই update-টা নতুন নয়।");
        }
        if (dest.exists()) dest.delete();
        if (!tmp.renameTo(dest)) throw new Exception("Update file save করা যায়নি।");
        return dest;
    }

    private interface ByteCounter { void onBytes(long total); }

    /** Streaming base64 decode: constant memory regardless of APK size. */
    static long decodeBase64Stream(InputStream in, OutputStream out, ByteCounter counter)
            throws Exception {
        // Read text, keep only base64 chars, decode in 4-char aligned blocks.
        StringBuilder pending = new StringBuilder();
        byte[] buf = new byte[64 * 1024];
        long written = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            for (int i = 0; i < n; i++) {
                char c = (char) (buf[i] & 0xFF);
                if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                        || (c >= '0' && c <= '9') || c == '+' || c == '/' || c == '=') {
                    pending.append(c);
                }
            }
            int usable = pending.length() / 4 * 4;
            // Keep the final block for the end (it may contain '=' padding).
            if (usable > 4) usable -= 4;
            if (usable > 0) {
                byte[] decoded = Base64.decode(pending.substring(0, usable), Base64.DEFAULT);
                out.write(decoded);
                written += decoded.length;
                pending.delete(0, usable);
                if (counter != null) counter.onBytes(written);
            }
        }
        if (pending.length() > 0) {
            byte[] decoded = Base64.decode(pending.toString(), Base64.DEFAULT);
            out.write(decoded);
            written += decoded.length;
            if (counter != null) counter.onBytes(written);
        }
        return written;
    }

    private static long speed(long bytes, long startMs) {
        long elapsed = System.currentTimeMillis() - startMs;
        return elapsed <= 0 ? 0 : bytes * 1000 / elapsed;
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("User-Agent", "MojahidDownloader");
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
