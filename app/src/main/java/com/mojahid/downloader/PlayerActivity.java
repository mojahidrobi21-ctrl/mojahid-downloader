package com.mojahid.downloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.TrackSelectionDialogBuilder;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * MX-Player-like inbuilt player:
 * fullscreen, gestures (double-tap seek, swipe volume/brightness),
 * speed, aspect ratio, lock screen touches, background audio, PiP,
 * resume position, subtitle/audio track selection, sleep timer.
 */
public class PlayerActivity extends Activity {
    public static final String EXTRA_URIS = "uris";
    public static final String EXTRA_TITLES = "titles";
    public static final String EXTRA_INDEX = "index";
    public static final String EXTRA_AUDIO = "audio";
    public static final String EXTRA_THUMBS = "thumbs";
    /** Stream mode: page URL to resolve inside the player (tap = play). */
    public static final String EXTRA_PAGE_URL = "page_url";
    public static final String EXTRA_CHANNEL = "channel";

    private PlayerView playerView;
    private MediaController controller;
    private ListenableFuture<MediaController> controllerFuture;
    private LinearLayout topBar;
    private TextView titleView;
    private TextView gestureHint;
    private Button lockButton;
    private FrameLayout lockOverlay;
    private boolean locked = false;
    private boolean audioMode = false;
    private int resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable sleepRunnable;
    private String currentUri;
    private FrameLayout rootLayout;
    private FrameLayout streamOverlay;
    private volatile boolean destroyed = false;
    private AudioManager audioManager;
    private boolean swipeScrubbing = false;
    private float swipeDownX = 0, swipeDownY = 0;
    private long swipeStartPosMs = 0, scrubPreviewMs = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);

        ArrayList<String> uris = getIntent().getStringArrayListExtra(EXTRA_URIS);
        ArrayList<String> titles = getIntent().getStringArrayListExtra(EXTRA_TITLES);
        ArrayList<String> thumbs = getIntent().getStringArrayListExtra(EXTRA_THUMBS);
        int index = getIntent().getIntExtra(EXTRA_INDEX, 0);
        audioMode = getIntent().getBooleanExtra(EXTRA_AUDIO, false);
        String pageUrl = getIntent().getStringExtra(EXTRA_PAGE_URL);
        String channel = getIntent().getStringExtra(EXTRA_CHANNEL);
        if (pageUrl != null && !pageUrl.isEmpty()) {
            // Tap = play: player opens instantly with thumbnail + spinner,
            // stream URL resolves here (cached when re-tapped).
            buildUi(titles, 0);
            showStreamLoading(titles, thumbs, channel);
            resolveStream(pageUrl, titles, thumbs, channel);
            return;
        }
        if (uris == null || uris.isEmpty()) {
            finish();
            return;
        }
        currentUri = uris.get(Math.max(0, Math.min(index, uris.size() - 1)));

        // Hand the queue to the background playback service.
        PlaybackService.queueUris = uris;
        PlaybackService.queueTitles = titles == null ? new ArrayList<>() : titles;
        PlaybackService.queueThumbs = thumbs == null ? new ArrayList<>() : thumbs;
        PlaybackService.queueArtists = new ArrayList<>();
        PlaybackService.queueIndex = index;
        PlaybackService.startPositionMs = savedPosition(currentUri);
        Intent svc = new Intent(this, PlaybackService.class).setAction("LOAD_QUEUE");
        startService(svc);

        buildUi(titles, index);
        connectController();
    }

    private void buildUi(List<String> titles, int index) {
        FrameLayout root = new FrameLayout(this);
        rootLayout = root;
        root.setBackgroundColor(Color.BLACK);

        playerView = new PlayerView(this);
        playerView.setResizeMode(resizeMode);
        playerView.setShowNextButton(true);
        playerView.setShowPreviousButton(true);
        playerView.setShowFastForwardButton(true);
        playerView.setShowRewindButton(true);
        playerView.setControllerShowTimeoutMs(3500);
        root.addView(playerView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Top bar: back, title, actions
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.argb(140, 0, 0, 0));
        topBar.setPadding(dp(8), dp(6), dp(8), dp(6));

        Button back = barButton("←");
        back.setOnClickListener(v -> finish());
        topBar.addView(back);

        titleView = new TextView(this);
        titleView.setText(titles != null && index < titles.size() ? titles.get(index) : "");
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(14);
        titleView.setMaxLines(1);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setPadding(dp(8), 0, dp(8), 0);
        topBar.addView(titleView, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button speed = barButton("1x");
        speed.setOnClickListener(v -> showSpeedDialog(speed));
        topBar.addView(speed);

        Button rotate = barButton("⛶ Rotate");
        rotate.setOnClickListener(v -> {
            int cur = getRequestedOrientation();
            boolean landscape = cur
                    == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    || cur == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            setRequestedOrientation(landscape
                    ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            hint(landscape ? "Portrait" : "Landscape (fullscreen)");
        });
        topBar.addView(rotate);

        Button aspect = barButton("⛶");
        aspect.setOnClickListener(v -> cycleAspect());
        topBar.addView(aspect);

        Button tracks = barButton("CC");
        tracks.setOnClickListener(v -> showTrackDialog());
        topBar.addView(tracks);

        Button audioOnly = barButton("♪");
        audioOnly.setOnClickListener(v -> {
            toast("শুধু audio চলবে — screen বন্ধ করলেও শোনা যাবে");
            finish(); // service keeps playing in background
        });
        topBar.addView(audioOnly);

        if (Build.VERSION.SDK_INT >= 26
                && getPackageManager().hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Button pip = barButton("▣ Floating");
            pip.setOnClickListener(v -> enterPip());
            topBar.addView(pip);
        }

        Button shuffle = barButton("⇄");
        shuffle.setOnClickListener(v -> {
            if (controller == null) return;
            boolean on = !controller.getShuffleModeEnabled();
            controller.setShuffleModeEnabled(on);
            shuffle.setTextColor(on ? Color.parseColor("#a3e635") : Color.WHITE);
            hint(on ? "Shuffle চালু" : "Shuffle বন্ধ");
        });
        topBar.addView(shuffle);

        Button repeat = barButton("↻");
        repeat.setOnClickListener(v -> {
            if (controller == null) return;
            int mode = controller.getRepeatMode();
            int next = mode == Player.REPEAT_MODE_OFF ? Player.REPEAT_MODE_ALL
                    : mode == Player.REPEAT_MODE_ALL ? Player.REPEAT_MODE_ONE
                    : Player.REPEAT_MODE_OFF;
            controller.setRepeatMode(next);
            repeat.setTextColor(next == Player.REPEAT_MODE_OFF
                    ? Color.WHITE : Color.parseColor("#a3e635"));
            hint(next == Player.REPEAT_MODE_OFF ? "Repeat বন্ধ"
                    : next == Player.REPEAT_MODE_ALL ? "সব repeat হবে" : "এইটাই repeat হবে");
        });
        topBar.addView(repeat);

        Button sleep = barButton("☾");
        sleep.setOnClickListener(v -> showSleepDialog());
        topBar.addView(sleep);

        lockButton = barButton("🔒 Lock");
        lockButton.setTextColor(Color.parseColor("#052e16"));
        lockButton.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        lockButton.setBackground(Ui.rounded(this, Ui.LIME, 99));
        lockButton.setOnClickListener(v -> setLocked(true));
        topBar.addView(lockButton);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        root.addView(topBar, topLp);

        // Gesture hint (volume / brightness / seek feedback)
        gestureHint = new TextView(this);
        gestureHint.setTextColor(Color.WHITE);
        gestureHint.setTextSize(18);
        gestureHint.setBackgroundColor(Color.argb(160, 0, 0, 0));
        gestureHint.setPadding(dp(18), dp(10), dp(18), dp(10));
        gestureHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hintLp.gravity = Gravity.CENTER;
        root.addView(gestureHint, hintLp);

        // Lock overlay: eats all touches except the unlock button
        lockOverlay = new FrameLayout(this);
        lockOverlay.setBackgroundColor(Color.TRANSPARENT);
        lockOverlay.setVisibility(View.GONE);
        lockOverlay.setClickable(true);
        lockOverlay.setFocusable(true);
        // Eats every touch (video keeps playing in place); only the
        // unlock pill below works, so unlock is always deliberate.
        lockOverlay.setOnTouchListener((v, e) -> true);
        TextView lockMsg = new TextView(this);
        lockMsg.setText("🔒 Lock করা আছে — screen-এ হাত লাগলেও ভিডিও থামবে না");
        lockMsg.setTextColor(Color.WHITE);
        lockMsg.setTextSize(13);
        lockMsg.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        lockMsg.setGravity(Gravity.CENTER);
        lockMsg.setBackgroundColor(Color.argb(150, 0, 0, 0));
        lockMsg.setPadding(dp(14), dp(10), dp(14), dp(10));
        FrameLayout.LayoutParams msgLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        msgLp.gravity = Gravity.TOP;
        msgLp.setMargins(dp(14), dp(18), dp(14), 0);
        lockOverlay.addView(lockMsg, msgLp);
        Button unlock = barButton("🔓 Unlock");
        unlock.setTextColor(Color.WHITE);
        unlock.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        unlock.setBackground(Ui.rounded(this, Color.argb(200, 30, 27, 75), 99));
        unlock.setPadding(dp(22), dp(12), dp(22), dp(12));
        unlock.setOnClickListener(v -> setLocked(false));
        FrameLayout.LayoutParams unlockLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        unlockLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        unlockLp.setMargins(0, 0, 0, dp(36));
        lockOverlay.addView(unlock, unlockLp);
        root.addView(lockOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
        attachGestures();

        if (!audioMode) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
    }

    private Button barButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        return b;
    }

    // ---------------- stream mode (tap = play) ----------------

    private void showStreamLoading(List<String> titles, List<String> thumbs,
                                   String channel) {
        streamOverlay = new FrameLayout(this);
        streamOverlay.setBackgroundColor(Color.BLACK);
        if (thumbs != null && !thumbs.isEmpty() && !thumbs.get(0).isEmpty()) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setAlpha(0.55f);
            streamOverlay.addView(img, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            loadStreamThumb(thumbs.get(0), img);
        }
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(dp(24), dp(24), dp(24), dp(24));
        center.addView(new ProgressBar(this));
        TextView msg = new TextView(this);
        msg.setText("ভিডিও চালু হচ্ছে…");
        msg.setTextColor(Color.WHITE);
        msg.setTextSize(16);
        msg.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(0, dp(14), 0, 0);
        center.addView(msg);
        if (titles != null && !titles.isEmpty()) {
            TextView t = new TextView(this);
            t.setText(titles.get(0));
            t.setTextColor(Color.WHITE);
            t.setTextSize(14);
            t.setGravity(Gravity.CENTER);
            t.setMaxLines(2);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPadding(0, dp(8), 0, 0);
            center.addView(t);
        }
        if (channel != null && !channel.isEmpty()) {
            TextView c = new TextView(this);
            c.setText(channel);
            c.setTextColor(Color.parseColor("#aaaaaa"));
            c.setTextSize(13);
            c.setGravity(Gravity.CENTER);
            c.setPadding(0, dp(4), 0, 0);
            center.addView(c);
        }
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER;
        streamOverlay.addView(center, clp);
        rootLayout.addView(streamOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void loadStreamThumb(String url, ImageView img) {
        new Thread(() -> {
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                try (java.io.InputStream in = conn.getInputStream()) {
                    android.graphics.Bitmap bmp =
                            android.graphics.BitmapFactory.decodeStream(in);
                    if (bmp != null) handler.post(() -> img.setImageBitmap(bmp));
                }
            } catch (Exception ignored) {}
        }).start();
    }

    private void resolveStream(String pageUrl, List<String> titles,
                               List<String> thumbs, String channel) {
        new Thread(() -> {
            try {
                String stream = InfoFetcher.streamUrl(this, pageUrl);
                handler.post(() -> {
                    if (destroyed) return;
                    currentUri = stream;
                    ArrayList<String> uris = new ArrayList<>();
                    uris.add(stream);
                    PlaybackService.queueUris = uris;
                    PlaybackService.queueTitles =
                            titles == null ? new ArrayList<>() : titles;
                    PlaybackService.queueThumbs =
                            thumbs == null ? new ArrayList<>() : thumbs;
                    ArrayList<String> artists = new ArrayList<>();
                    artists.add(channel == null ? "" : channel);
                    PlaybackService.queueArtists = artists;
                    PlaybackService.queueIndex = 0;
                    PlaybackService.startPositionMs = 0;
                    startService(new Intent(this, PlaybackService.class)
                            .setAction("LOAD_QUEUE"));
                    if (streamOverlay != null) {
                        rootLayout.removeView(streamOverlay);
                        streamOverlay = null;
                    }
                    connectController();
                });
            } catch (Exception e) {
                String raw = String.valueOf(e.getMessage());
                handler.post(() -> {
                    if (destroyed) return;
                    new AlertDialog.Builder(this)
                            .setTitle("ভিডিও চালানো যায়নি")
                            .setMessage(Errors.friendly(raw)
                                    + "\n\nকারণ (Muse-কে পাঠান):\n"
                                    + Innertube.lastPlayerLog
                                    + "\n\nDownload করে তারপর চালাতে পারবেন।")
                            .setPositiveButton("আবার চেষ্টা করুন",
                                    (d, w) -> resolveStream(pageUrl, titles,
                                            thumbs, channel))
                            .setNeutralButton("↓ Download", (d, w) -> {
                                Intent i = new Intent(this, PopupActivity.class);
                                i.putExtra(PopupActivity.EXTRA_URL, pageUrl);
                                startActivity(i);
                                finish();
                            })
                            .setNegativeButton("ফিরে যান", (d, w) -> finish())
                            .show();
                });
            }
        }).start();
    }

    private void connectController() {
        SessionToken token = new SessionToken(this,
                new ComponentName(this, PlaybackService.class));
        controllerFuture = new MediaController.Builder(this, token).buildAsync();
        controllerFuture.addListener(() -> {
            try {
                controller = controllerFuture.get();
                playerView.setPlayer(controller);
                refreshPipParams();
                controller.addListener(new Player.Listener() {
                    @Override
                    public void onMediaItemTransition(
                            androidx.media3.common.MediaItem item, int reason) {
                        if (item != null) {
                            currentUri = item.mediaId;
                            if (item.mediaMetadata.title != null)
                                titleView.setText(item.mediaMetadata.title);
                        }
                    }

                    @Override
                    public void onPlayerError(PlaybackException error) {
                        showPlaybackError(error);
                    }

                    @Override
                    public void onVideoSizeChanged(
                            androidx.media3.common.VideoSize videoSize) {
                        refreshPipParams();
                    }

                    @Override
                    public void onIsPlayingChanged(boolean isPlaying) {
                        refreshPipParams();
                    }
                });
            } catch (Exception e) {
                toast("Player চালু করা যায়নি");
            }
        }, MoreExecutors.directExecutor());
    }

    // ---------------- gestures (MX style) ----------------

    private void attachGestures() {
        GestureDetector detector = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (controller == null || locked) return true;
                        int width = playerView.getWidth();
                        if (e.getX() < width / 3f) {
                            seekBy(-10000);
                            hint("⏪ ১০ সেকেন্ড পিছনে");
                        } else if (e.getX() > width * 2f / 3f) {
                            seekBy(10000);
                            hint("⏩ ১০ সেকেন্ড সামনে");
                        } else {
                            if (controller.isPlaying()) controller.pause();
                            else controller.play();
                        }
                        return true;
                    }

                    @Override
                    public void onLongPress(MotionEvent e) {
                        if (controller != null && !locked) {
                            controller.setPlaybackSpeed(2f);
                            hint("⏩ 2x speed (ধরে রাখুন)");
                        }
                    }

                    @Override
                    public boolean onScroll(MotionEvent e1, MotionEvent e2,
                                            float distanceX, float distanceY) {
                        if (locked || e1 == null) return false;
                        int width = playerView.getWidth();
                        float totalDx = e2.getX() - swipeDownX;
                        float totalDy = e2.getY() - swipeDownY;
                        if (controller != null
                                && controller.getDuration() > 0
                                && (swipeScrubbing
                                    || (Math.abs(totalDx) > 60
                                        && Math.abs(totalDx)
                                            > Math.abs(totalDy) * 1.5f))) {
                            swipeScrubbing = true;
                            long dur = controller.getDuration();
                            scrubPreviewMs = SeekMath.swipePosition(
                                    swipeStartPosMs, totalDx, width, dur);
                            hint((scrubPreviewMs >= swipeStartPosMs
                                    ? "⏩ " : "⏪ ")
                                    + SeekMath.fmtTime(scrubPreviewMs)
                                    + " / " + SeekMath.fmtTime(dur)
                                    + "  (" + SeekMath.fmtDelta(
                                        scrubPreviewMs - swipeStartPosMs)
                                    + ")");
                            playerView.showController();
                            return true;
                        }
                        int height = playerView.getHeight();
                        if (height == 0) return false;
                        float fraction = distanceY / height; // swipe up = positive
                        if (e1.getX() > width / 2f) {
                            adjustVolume(fraction);
                        } else {
                            adjustBrightness(fraction);
                        }
                        return true;
                    }
                });
        playerView.setOnTouchListener((v, event) -> {
            if (locked) return true;
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                swipeDownX = event.getX();
                swipeDownY = event.getY();
                swipeScrubbing = false;
                swipeStartPosMs = controller != null
                        ? controller.getCurrentPosition() : 0;
            }
            if ((event.getAction() == MotionEvent.ACTION_UP
                    || event.getAction() == MotionEvent.ACTION_CANCEL)
                    && swipeScrubbing) {
                swipeScrubbing = false;
                if (controller != null
                        && event.getAction() == MotionEvent.ACTION_UP) {
                    controller.seekTo(scrubPreviewMs);
                }
                return true;
            }
            boolean handled = detector.onTouchEvent(event);
            // Let PlayerView handle single taps (show/hide controls).
            return handled && event.getAction() != MotionEvent.ACTION_UP
                    ? true : detector.onTouchEvent(event);
        });
    }

    private void seekBy(long ms) {
        if (controller == null) return;
        long pos = Math.max(0, controller.getCurrentPosition() + ms);
        long dur = controller.getDuration();
        if (dur > 0) pos = Math.min(pos, dur);
        controller.seekTo(pos);
    }

    private void adjustVolume(float fraction) {
        if (audioManager == null) return;
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        int next = Math.round(cur + fraction * max * 1.5f);
        next = Math.max(0, Math.min(max, next));
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0);
        hint("🔊 Volume " + Math.round(next * 100f / max) + "%");
    }

    private void adjustBrightness(float fraction) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        float cur = lp.screenBrightness;
        if (cur < 0) cur = 0.5f;
        float next = Math.max(0.02f, Math.min(1f, cur + fraction * 1.5f));
        lp.screenBrightness = next;
        getWindow().setAttributes(lp);
        hint("☀ Brightness " + Math.round(next * 100) + "%");
    }

    private void hint(String text) {
        gestureHint.setText(text);
        gestureHint.setVisibility(View.VISIBLE);
        handler.removeCallbacksAndMessages("hint");
        handler.postDelayed(() -> gestureHint.setVisibility(View.GONE), 900);
    }

    // ---------------- controls ----------------

    private void setLocked(boolean lock) {
        locked = lock;
        lockOverlay.setVisibility(lock ? View.VISIBLE : View.GONE);
        topBar.setVisibility(lock ? View.GONE : View.VISIBLE);
        playerView.setUseController(!lock);
        if (lock) toast("Lock হয়েছে — screen-এ ছোঁয়া লাগলেও video থামবে না");
    }

    private void cycleAspect() {
        String name;
        if (resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT) {
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
            name = "Zoom (ভরে যাবে)";
        } else if (resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM) {
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL;
            name = "Fill (টেনে ভরবে)";
        } else {
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
            name = "Fit (আসল size)";
        }
        playerView.setResizeMode(resizeMode);
        hint(name);
    }

    private void showSpeedDialog(Button speedBtn) {
        float[] speeds = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f,
                2f, 2.5f, 3f};
        String[] labels = {"0.25x", "0.5x", "0.75x", "1x (স্বাভাবিক)",
                "1.25x", "1.5x", "1.75x", "2x", "2.5x", "3x",
                "⏩ ৩০ সেকেন্ড টানুন", "⏩ ১ মিনিট টানুন",
                "⏩ ৫ মিনিট টানুন", "⏪ ৩০ সেকেন্ড পিছনে"};
        new AlertDialog.Builder(this)
                .setTitle("Speed / টানা")
                .setItems(labels, (d, which) -> {
                    if (controller == null) return;
                    if (which < speeds.length) {
                        controller.setPlaybackSpeed(speeds[which]);
                        speedBtn.setText(labels[which]
                                .replace(" (স্বাভাবিক)", ""));
                    } else {
                        long jump = which == 10 ? 30000
                                : which == 11 ? 60000
                                : which == 12 ? 300000 : -30000;
                        seekBy(jump);
                    }
                })
                .show();
    }

    private void showTrackDialog() {
        if (controller == null) return;
        try {
            new TrackSelectionDialogBuilder(this, "Subtitle / Audio track", controller,
                    C.TRACK_TYPE_TEXT)
                    .setShowDisableOption(true)
                    .build()
                    .show();
        } catch (Exception e) {
            toast("এই file-এ subtitle/audio track বাছার কিছু নেই");
        }
    }

    private void showSleepDialog() {
        String[] labels = {"বন্ধ", "১৫ মিনিট", "৩০ মিনিট", "৬০ মিনিট"};
        int[] minutes = {0, 15, 30, 60};
        new AlertDialog.Builder(this)
                .setTitle("Sleep timer (কতক্ষণ পরে থামবে)")
                .setItems(labels, (d, which) -> {
                    if (sleepRunnable != null) handler.removeCallbacks(sleepRunnable);
                    if (minutes[which] > 0) {
                        sleepRunnable = () -> {
                            if (controller != null) controller.pause();
                        };
                        handler.postDelayed(sleepRunnable, minutes[which] * 60_000L);
                        toast(minutes[which] + " মিনিট পরে বন্ধ হবে");
                    } else {
                        toast("Sleep timer বন্ধ");
                    }
                })
                .show();
    }

    private PictureInPictureParams pipParams() {
        Rational aspect = new Rational(16, 9);
        if (controller != null && controller.getVideoSize().width > 0
                && controller.getVideoSize().height > 0) {
            int w = controller.getVideoSize().width;
            int h = controller.getVideoSize().height;
            // Android requires aspect between 1:2.39 and 2.39:1.
            float ratio = (float) w / h;
            if (ratio >= 0.42f && ratio <= 2.39f) aspect = new Rational(w, h);
        }
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder()
                .setAspectRatio(aspect);
        if (Build.VERSION.SDK_INT >= 31) {
            // Home press / gesture: shrink to floating window automatically.
            Store.init(this);
            b.setAutoEnterEnabled(!audioMode && !locked && Store.floatingVideo()
                    && controller != null && controller.isPlaying());
            b.setSeamlessResizeEnabled(true);
        }
        return b.build();
    }

    private void refreshPipParams() {
        if (Build.VERSION.SDK_INT >= 26 && !isInPictureInPictureMode()) {
            try { setPictureInPictureParams(pipParams()); } catch (Exception ignored) {}
        }
    }

    private void enterPip() {
        if (Build.VERSION.SDK_INT >= 26
                && getPackageManager().hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try {
                enterPictureInPictureMode(pipParams());
            } catch (Exception e) {
                toast("Floating window এই phone-এ চলবে না");
            }
        } else {
            toast("Floating window এই phone-এ নেই");
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Leaving to another app while a video plays -> floating window.
        // (Phone screen lock is different: audio keeps playing via the
        // background service + lock-screen controls.)
        Store.init(this);
        if (!audioMode && !locked && Store.floatingVideo()
                && controller != null && controller.isPlaying()
                && Build.VERSION.SDK_INT >= 26 && Build.VERSION.SDK_INT < 31) {
            enterPip();
        }
    }

    @Override
    public void onBackPressed() {
        if (locked) {
            toast("Lock করা আছে — আগে 🔓 Unlock চাপুন");
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPip, newConfig);
        topBar.setVisibility(inPip || locked ? View.GONE : View.VISIBLE);
        playerView.setUseController(!inPip && !locked);
    }

    private void showPlaybackError(PlaybackException error) {
        new AlertDialog.Builder(this)
                .setTitle("এই file-টা চালানো যাচ্ছে না")
                .setMessage("File-এর format/codec এই player সমর্থন করছে না। "
                        + "অন্য player দিয়ে খুলে দেখুন।")
                .setPositiveButton("অন্য player-এ খুলুন", (d, w) -> {
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(Uri.parse(currentUri),
                                audioMode ? "audio/*" : "video/*");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(i);
                    } catch (Exception e) {
                        toast("অন্য কোনো player পাওয়া যায়নি");
                    }
                    finish();
                })
                .setNegativeButton("বন্ধ করুন", (d, w) -> finish())
                .show();
    }

    // ---------------- resume position ----------------

    private SharedPreferences prefs() {
        return getSharedPreferences("mojahid_downloader", Context.MODE_PRIVATE);
    }

    private long savedPosition(String uri) {
        return prefs().getLong("pos_" + uri.hashCode(), 0);
    }

    private void savePosition() {
        if (controller == null || currentUri == null) return;
        long pos = controller.getCurrentPosition();
        long dur = controller.getDuration();
        SharedPreferences.Editor e = prefs().edit();
        if (pos > 5000 && (dur <= 0 || pos < dur - 10000)) {
            e.putLong("pos_" + currentUri.hashCode(), pos);
        } else {
            e.remove("pos_" + currentUri.hashCode());
        }
        e.apply();
    }

    @Override
    protected void onPause() {
        super.onPause();
        savePosition();
        // Phone screen lock / background: playback continues via
        // PlaybackService (lock-screen controls) when the Settings
        // toggle is ON (default). PiP keeps the video floating.
        refreshPipParams();
    }

    @Override
    protected void onStop() {
        super.onStop();
        savePosition();
        Store.init(this);
        if (!Store.backgroundAudio() && controller != null
                && !(Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode())) {
            controller.pause();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        savePosition();
        if (controllerFuture != null) {
            MediaController.releaseFuture(controllerFuture);
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
