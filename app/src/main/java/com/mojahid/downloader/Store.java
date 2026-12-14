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
