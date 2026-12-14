package com.mojahid.downloader;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * In-app video/audio library. Reads the real files in
 * Downloads/MojahidDownloader via MediaStore, so the library survives
 * app update/reinstall and never shows 0 when files exist.
 */
public final class Library {
    private Library() {}

    public static class Item {
        public Uri uri;
        public String name;
        public String mime;
        public long size;
        public long dateAdded; // epoch seconds
        public long durationMs;
        public boolean isAudio;

        public String ext() {
            int dot = name == null ? -1 : name.lastIndexOf('.');
            return dot > 0 ? name.substring(dot + 1).toLowerCase() : "";
        }
    }

    public static List<Item> scan(Context ctx) {
        List<Item> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) {
            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String[] projection = {
                    MediaStore.Downloads._ID,
                    MediaStore.Downloads.DISPLAY_NAME,
                    MediaStore.Downloads.MIME_TYPE,
                    MediaStore.Downloads.SIZE,
                    MediaStore.Downloads.DATE_ADDED,
                    MediaStore.Downloads.RELATIVE_PATH,
            };
            String selection = MediaStore.Downloads.RELATIVE_PATH + " LIKE ?";
            String[] args = {"%" + Saver.FOLDER + "%"};
            try (Cursor c = ctx.getContentResolver().query(collection, projection,
                    selection, args, MediaStore.Downloads.DATE_ADDED + " DESC")) {
                if (c != null) {
                    while (c.moveToNext()) {
                        Item item = new Item();
                        long id = c.getLong(0);
                        item.uri = ContentUris.withAppendedId(collection, id);
                        item.name = c.getString(1);
                        item.mime = c.getString(2);
                        item.size = c.getLong(3);
                        item.dateAdded = c.getLong(4);
                        item.isAudio = item.mime != null && item.mime.startsWith("audio/");
                        if (item.name != null && item.size > 0) out.add(item);
                    }
                }
            } catch (Exception ignored) {}
        }
        if (out.isEmpty()) {
            // Fallback / old Android: read the folder directly.
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), Saver.FOLDER);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile() || f.length() == 0) continue;
                    Item item = new Item();
                    item.uri = Uri.fromFile(f);
                    item.name = f.getName();
                    item.size = f.length();
                    item.dateAdded = f.lastModified() / 1000;
                    String ext = item.ext();
                    item.mime = Saver.mimeFor(ext);
                    item.isAudio = item.mime.startsWith("audio/");
                    out.add(item);
                }
                Collections.sort(out, (a, b) -> Long.compare(b.dateAdded, a.dateAdded));
            }
        }
        return out;
    }

    public static long totalSize(List<Item> items) {
        long total = 0;
        for (Item i : items) total += i.size;
        return total;
    }
}
