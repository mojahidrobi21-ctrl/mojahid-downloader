package com.mojahid.downloader;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Settings + download history (SharedPreferences). */
public final class Store {
    private Store() {}

    private static SharedPreferences prefs;

    public static synchronized void init(Context ctx) {
        if (prefs == null)
            prefs = ctx.getApplicationContext()
                    .getSharedPreferences("mojahid_downloader", Context.MODE_PRIVATE);
    }

    // ---- Settings ----
    /** Turbo connections: 4 / 8 / 16 (default 8). */
    public static int turbo() { return prefs.getInt("turbo", 8); }
    public static void setTurbo(int n) { prefs.edit().putInt("turbo", n).apply(); }

    /** Phone screen lock / background: keep audio playing (default ON). */
    public static boolean backgroundAudio() {
        return prefs.getBoolean("background_audio", true);
    }
    public static void setBackgroundAudio(boolean on) {
        prefs.edit().putBoolean("background_audio", on).apply();
    }

    /** Floating (PiP) video when leaving the player (default ON). */
    public static boolean floatingVideo() {
        return prefs.getBoolean("floating_video", true);
    }
    public static void setFloatingVideo(boolean on) {
        prefs.edit().putBoolean("floating_video", on).apply();
    }

    // ---- yt-dlp engine auto-update bookkeeping ----
    public static long engineUpdatedAt() { return prefs.getLong("engine_updated_at", 0); }
    public static void setEngineUpdatedAt(long t) {
        prefs.edit().putLong("engine_updated_at", t).apply();
    }

    // ---- Home "আজকের জনপ্রিয়" cache (last real ytsearch results) ----
    public static String popularCache() {
        return prefs.getString("popular_cache", null);
    }
    public static void setPopularCache(String json) {
        prefs.edit().putString("popular_cache", json)
                .putLong("popular_cache_at", System.currentTimeMillis()).apply();
    }
    public static long popularCacheAt() {
        return prefs.getLong("popular_cache_at", 0);
    }

    // ---- YouTube recent searches (newest first, max 8) ----
    public static List<String> recentSearches() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("yt_recent", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String q = arr.optString(i, "");
                if (!q.isEmpty()) out.add(q);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static void addRecentSearch(String query) {
        if (query == null || query.trim().isEmpty()) return;
        List<String> list = recentSearches();
        list.remove(query.trim());
        list.add(0, query.trim());
        while (list.size() > 8) list.remove(list.size() - 1);
        JSONArray arr = new JSONArray();
        for (String q : list) arr.put(q);
        prefs.edit().putString("yt_recent", arr.toString()).apply();
    }

    // ---- Library channel names (saved file name -> channel) ----
    public static void putLibraryChannel(String savedName, String channel) {
        if (savedName == null || channel == null || channel.trim().isEmpty()) return;
        try {
            JSONObject map = new JSONObject(prefs.getString("lib_channels", "{}"));
            map.put(savedName, channel.trim());
            // Keep the map bounded.
            while (map.length() > 300) {
                java.util.Iterator<String> it = map.keys();
                if (!it.hasNext()) break;
                map.remove(it.next());
            }
            prefs.edit().putString("lib_channels", map.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static String libraryChannel(String savedName) {
        if (savedName == null) return "";
        try {
            return new JSONObject(prefs.getString("lib_channels", "{}"))
                    .optString(savedName, "");
        } catch (Exception e) {
            return "";
        }
    }

    // ---- Jobs / history ----
    public static synchronized List<Job> loadJobs() {
        List<Job> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("jobs", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(Job.fromJson(o));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static synchronized void saveJobs(List<Job> jobs) {
        JSONArray arr = new JSONArray();
        // Keep history bounded: newest 100 entries.
        int from = Math.max(0, jobs.size() - 100);
        for (int i = from; i < jobs.size(); i++) arr.put(jobs.get(i).toJson());
        prefs.edit().putString("jobs", arr.toString()).apply();
    }
}
