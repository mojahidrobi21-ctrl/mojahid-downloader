package com.mojahid.downloader;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.exoplayer.DefaultLoadControl;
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
    public static volatile List<String> queueThumbs = new ArrayList<>();
    public static volatile List<String> queueArtists = new ArrayList<>();
    public static volatile int queueIndex = 0;
    public static volatile long startPositionMs = 0;

    private ExoPlayer player;
    private MediaSession session;

    @Override
    public void onCreate() {
        super.onCreate();
        // Fast start: begin playing after a small buffer instead of
        // waiting for a big one (matters on slow mobile data).
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 800, 2_000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
        androidx.media3.exoplayer.trackselection.DefaultTrackSelector
                selector = new androidx.media3.exoplayer.trackselection
                        .DefaultTrackSelector(this);
        selector.setParameters(selector.buildUponParameters()
                .setMaxVideoSize(1280, 720));
        player = new ExoPlayer.Builder(this)
                .setTrackSelector(selector)
                .setBandwidthMeter(new androidx.media3.exoplayer.upstream
                        .DefaultBandwidthMeter.Builder(this)
                        .setInitialBitrateEstimate(500_000).build())
                .setLoadControl(loadControl)
                .setAudioAttributes(AudioAttributes.DEFAULT, true) // audio focus
                .setHandleAudioBecomingNoisy(true)
                // Screen-off / phone-lock audio, incl. streamed video:
                // WAKE_MODE_NETWORK holds CPU + Wi-Fi while playing.
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        session = new MediaSession.Builder(this, player).build();
        loadQueue();
    }

    private void loadQueue() {
        List<MediaItem> items = new ArrayList<>();
        for (int i = 0; i < queueUris.size(); i++) {
            String title = i < queueTitles.size() ? queueTitles.get(i) : "Video";
            String artist = i < queueArtists.size()
                    && queueArtists.get(i) != null
                    && !queueArtists.get(i).isEmpty()
                    ? queueArtists.get(i) : "Mojahid Downloader";
            MediaMetadata.Builder meta = new MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist);
            if (i < queueThumbs.size() && queueThumbs.get(i) != null
                    && !queueThumbs.get(i).isEmpty()) {
                // Lock-screen / notification artwork.
                meta.setArtworkUri(Uri.parse(queueThumbs.get(i)));
            }
            MediaItem.Builder ib = new MediaItem.Builder()
                    .setUri(Uri.parse(queueUris.get(i)));
            if (queueUris.get(i).contains(".m3u8")) {
                ib.setMimeType(
                        androidx.media3.common.MimeTypes.APPLICATION_M3U8);
            }
            items.add(ib
                    .setMediaId(queueUris.get(i))
                    .setMediaMetadata(meta.build())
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
        // Phone-lock / background play: keep playing when the app is
        // swiped away (Settings toggle, default ON), unless paused.
        Store.init(this);
        if (!Store.backgroundAudio()) {
            if (player != null) player.pause();
            stopSelf();
            return;
        }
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
