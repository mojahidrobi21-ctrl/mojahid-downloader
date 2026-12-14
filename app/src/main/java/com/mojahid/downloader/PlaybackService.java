package com.mojahid.downloader;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import java.util.ArrayList;
import java.util.List;

/**
 * Background playback service (Media3). Audio keeps playing with the
 * screen off / app minimized; media notification + lock-screen controls
 * come from the media session.
 *
 * The queue is handed over through static fields by PlayerActivity
 * (same process), which avoids huge intent extras.
 */
public class PlaybackService extends MediaSessionService {
    public static volatile List<String> queueUris = new ArrayList<>();
    public static volatile List<String> queueTitles = new ArrayList<>();
    public static volatile int queueIndex = 0;
    public static volatile long startPositionMs = 0;

    private ExoPlayer player;
    private MediaSession session;

    @Override
    public void onCreate() {
        super.onCreate();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(AudioAttributes.DEFAULT, true) // audio focus
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_LOCAL) // screen-off audio
                .build();
        session = new MediaSession.Builder(this, player).build();
        loadQueue();
    }

    private void loadQueue() {
        List<MediaItem> items = new ArrayList<>();
        for (int i = 0; i < queueUris.size(); i++) {
            String title = i < queueTitles.size() ? queueTitles.get(i) : "Video";
            items.add(new MediaItem.Builder()
                    .setUri(Uri.parse(queueUris.get(i)))
                    .setMediaId(queueUris.get(i))
                    .setMediaMetadata(new MediaMetadata.Builder()
                            .setTitle(title)
                            .setArtist("Mojahid Downloader")
                            .build())
                    .build());
        }
        if (!items.isEmpty()) {
            int index = Math.max(0, Math.min(queueIndex, items.size() - 1));
            player.setMediaItems(items, index, Math.max(0, startPositionMs));
            player.prepare();
            player.play();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        if (intent != null && "LOAD_QUEUE".equals(intent.getAction())) {
            loadQueue();
        }
        return START_STICKY;
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Keep playing in background when the app is swiped away,
        // unless playback is paused/finished.
        if (player == null || !player.isPlaying()) {
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        if (session != null) {
            session.release();
            session = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
