package com.mojahid.downloader;

import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Saves finished files into public Downloads/MojahidDownloader. */
public final class Saver {
    private Saver() {}

    public static final String FOLDER = "MojahidDownloader";

    public static class Saved {
        public String uri;
        public String name;
        public long size;
    }

    public static String mimeFor(String ext) {
        if (ext == null) return "application/octet-stream";
        switch (ext.toLowerCase()) {
            case "mp4": case "m4v": return "video/mp4";
            case "webm": return "video/webm";
            case "mkv": return "video/x-matroska";
            case "mov": return "video/quicktime";
            case "3gp": return "video/3gpp";
            case "mp3": return "audio/mpeg";
            case "m4a": return "audio/mp4";
            case "opus": return "audio/opus";
            case "ogg": return "audio/ogg";
            case "wav": return "audio/wav";
            default: return "application/octet-stream";
        }
    }

    public static Saved saveFile(Context ctx, File src, String displayName, String ext)
            throws Exception {
        try (InputStream in = new FileInputStream(src)) {
            return saveStream(ctx, in, displayName, ext, src.length());
        }
    }

    public static Saved saveStream(Context ctx, InputStream in, String displayName,
                                   String ext, long size) throws Exception {
        Saved saved = new Saved();
        saved.name = displayName;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
            values.put(MediaStore.Downloads.MIME_TYPE, mimeFor(ext));
            values.put(MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = ctx.getContentResolver()
                    .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("Downloads folder-এ save করা যায়নি।");
            long written = 0;
            try (OutputStream out = ctx.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new Exception("Downloads folder-এ save করা যায়নি।");
                byte[] buf = new byte[128 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); written += n; }
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, done, null, null);
            saved.uri = uri.toString();
            saved.size = written;
            return saved;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), FOLDER);
            if (!dir.exists()) dir.mkdirs();
            File dest = uniqueFile(dir, displayName);
            long written = 0;
            try (OutputStream out = new java.io.FileOutputStream(dest)) {
                byte[] buf = new byte[128 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); written += n; }
            }
            MediaScannerConnection.scanFile(ctx, new String[]{dest.getAbsolutePath()},
                    new String[]{mimeFor(ext)}, null);
            saved.uri = dest.getAbsolutePath();
            saved.name = dest.getName();
            saved.size = written;
            return saved;
        }
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
    }
}
