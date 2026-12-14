package com.mojahid.downloader;

import android.app.Application;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Store.init(this);
        // Warm up the yt-dlp engine in the background so the first
        // Share -> format list is as fast as possible.
        Engine.warmUp(this);
    }
}
