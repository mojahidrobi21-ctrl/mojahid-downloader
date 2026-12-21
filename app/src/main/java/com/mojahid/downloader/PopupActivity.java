package com.mojahid.downloader;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Button;
import android.widget.Toast;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Premium popup share flow (approved demo): sharing from
 * YouTube/Facebook/TikTok/Instagram/Telegram opens ONLY this translucent
 * bottom-sheet over the video app — the full app is never opened.
 * Picking a format starts the background download, shows a toast, and
 * finishes the popup so Mojahid lands back on the video.
 *
 * Runs in its own task (singleInstance + own taskAffinity) so finishing
 * returns to the sharing app even if the main app task exists behind.
 */
public class PopupActivity extends Activity {
    public static final String EXTRA_URL = "popup_url";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newCachedThreadPool();
    private LinearLayout sheet;
    private boolean finished = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        overridePendingTransition(R.anim.slide_up, 0);
        buildSheet();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    // ---------------- sheet scaffold ----------------

    private void buildSheet() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.TRANSPARENT);
        // Tap outside the sheet = close, back to the video.
        root.setOnClickListener(v -> close());

        sheet = Ui.column(this);
        sheet.setBackground(Ui.sheetBackground(this));
        sheet.setPadding(dp(16), dp(10), dp(16), dp(16));
        sheet.setClickable(true); // consume taps so they don't close

        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.82f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.setMargins(dp(10), 0, dp(10), dp(10));
        root.addView(sheet, lp);
        sheet.setMinimumHeight(dp(180));
        // Cap height via a wrapping scroll view inside setSheetContent.
        root.post(() -> {
            if (sheet.getHeight() > maxH) {
                ViewGroup.LayoutParams p = sheet.getLayoutParams();
                p.height = maxH;
                sheet.setLayoutParams(p);
            }
        });

        setContentView(root);
        addHandle();
    }

    private void addHandle() {
        View handle = new View(this);
        handle.setBackground(Ui.gradient(this,
                new int[]{Ui.VIOLET, Color.parseColor("#22d3ee"), Ui.LIME}, 99));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(5));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.setMargins(0, 0, 0, dp(12));
        sheet.addView(handle, lp);
    }

    /** Replace sheet body (below the handle), scrollable if tall. */
    private void setSheetContent(View body) {
        while (sheet.getChildCount() > 1) sheet.removeViewAt(1);
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(false);
        sv.addView(body);
        sheet.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // Re-cap height after content change.
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.82f);
        sheet.post(() -> {
            if (sheet.getHeight() > maxH) {
                ViewGroup.LayoutParams p = sheet.getLayoutParams();
                p.height = maxH;
                sheet.setLayoutParams(p);
            }
        });
    }

    private void close() {
        if (finished) return;
        finished = true;
        finish();
        overridePendingTransition(0, R.anim.slide_down);
    }

    @Override
    public void onBackPressed() {
        close();
    }

    // ---------------- intent handling ----------------

    private void handleIntent(Intent intent) {
        if (intent == null) { close(); return; }
        String direct = intent.getStringExtra(EXTRA_URL);
        if (direct != null) { fetch(direct); return; }

        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            String type = intent.getType() == null ? "" : intent.getType();
            if (type.startsWith("video/") || type.startsWith("audio/")) {
                Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (stream != null) { saveSharedFile(stream, type); return; }
            }
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (text == null) text = intent.getStringExtra(Intent.EXTRA_SUBJECT);
            String url = UrlUtil.extractFirstUrl(text);
            if (url != null) fetch(url);
            else showError(null, "Share করা লেখায় কোনো link পাওয়া যায়নি।");
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            fetch(intent.getData().toString());
        } else {
            close();
        }
    }

    private void saveSharedFile(Uri uri, String mime) {
        LinearLayout body = Ui.column(this);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(0, dp(18), 0, dp(18));
        body.addView(new ProgressBar(this));
        TextView msg = Ui.tv(this, "File save হচ্ছে…", 15, Ui.TEXT, true);
        msg.setPadding(0, dp(14), 0, 0);
        body.addView(msg);
        setSheetContent(body);

        bg.execute(() -> {
            try {
                String name = queryDisplayName(uri);
                if (name == null) name = "shared-" + System.currentTimeMillis()
                        + (mime.startsWith("audio/") ? ".mp3" : ".mp4");
                String ext = name.contains(".")
                        ? name.substring(name.lastIndexOf('.') + 1) : "mp4";
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Exception("file খোলা যায়নি");
                    Saver.saveStream(this, in, name, ext, -1);
                }
                ui(() -> {
                    toast("Save হয়েছে — \"আমার ভিডিও\"-তে আছে ✓");
                    close();
                });
            } catch (Exception e) {
                ui(() -> showError(null, "Save করা যায়নি: " + e.getMessage()));
            }
        });
    }

    private String queryDisplayName(Uri uri) {
        try (android.database.Cursor c = getContentResolver()
                .query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return null;
    }

    // ---------------- format sheet ----------------

    private void fetch(String url) {
        LinearLayout body = Ui.column(this);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(0, dp(20), 0, dp(20));
        body.addView(new ProgressBar(this));
        TextView msg = Ui.tv(this,
                UrlUtil.platformName(url) + " থেকে ভিডিওর তথ্য আনা হচ্ছে…", 15, Ui.TEXT, true);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(0, dp(14), 0, 0);
        body.addView(msg);
        TextView sub = Ui.tv(this, Engine.isReady()
                ? "একটু অপেক্ষা করুন" : "প্রথমবার setup হচ্ছে, একটু সময় লাগতে পারে",
                12, Ui.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        body.addView(sub);
        Button cancel = new Button(this);
        cancel.setText("বাতিল করুন");
        cancel.setAllCaps(false);
        cancel.setTextColor(Ui.MUTED);
        cancel.setBackground(Ui.rounded(this, Ui.CARD2, 99));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(16);
        body.addView(cancel, clp);
        setSheetContent(body);

        final long startedAt = System.currentTimeMillis();
        final boolean[] done = {false};
        cancel.setOnClickListener(v -> {
            done[0] = true;
            InfoFetcher.cancelCurrent();
            close();
        });
        // Elapsed seconds + slow-net hint so the wait never feels stuck.
        Runnable ticker = new Runnable() {
            @Override public void run() {
                if (done[0] || finished) return;
                long sec = (System.currentTimeMillis() - startedAt) / 1000;
                if (sec >= 20) {
                    sub.setText("অপেক্ষা: " + sec + " সেকেন্ড — net ধীর হলে এমন হয়। "
                            + "Settings থেকে Engine update করলেও তাড়াতাড়ি হতে পারে।");
                } else if (sec >= 3) {
                    sub.setText("একটু অপেক্ষা করুন… " + sec + " সেকেন্ড");
                }
                handler.postDelayed(this, 1000);
            }
        };
        handler.postDelayed(ticker, 1000);

        bg.execute(() -> {
            try {
                VideoMeta meta = InfoFetcher.fetch(this, url);
                done[0] = true;
                ui(() -> showFormats(meta));
            } catch (Exception e) {
                if (done[0]) return; // user cancelled
                done[0] = true;
                String raw = String.valueOf(e.getMessage());
                ui(() -> showError(url, raw));
            }
        });
    }

    private void showFormats(VideoMeta meta) {
        List<Fmt> videos = new ArrayList<>();
        List<Fmt> audios = new ArrayList<>();
        for (Fmt f : meta.formats) (f.audioOnly ? audios : videos).add(f);

        LinearLayout body = Ui.column(this);

        // Header: thumbnail + title + platform/duration
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(Ui.rounded(this, Ui.CARD2, 12));
        head.addView(thumb, new LinearLayout.LayoutParams(dp(76), dp(52)));
        loadThumbnail(meta.thumbnail, thumb);

        LinearLayout headTexts = Ui.column(this);
        headTexts.setPadding(dp(12), 0, 0, 0);
        TextView title = Ui.tv(this, meta.title, 14, Ui.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        headTexts.addView(title);
        StringBuilder sub = new StringBuilder();
        if (meta.uploader != null && !meta.uploader.trim().isEmpty())
            sub.append(meta.uploader.trim()).append(" • ");
        sub.append(UrlUtil.platformName(meta.url));
        if (meta.durationSec > 0)
            sub.append(" • ").append(FormatUtil.humanDuration(meta.durationSec));
        sub.append(" • Mojahid Downloader");
        headTexts.addView(Ui.tv(this, sub.toString(), 11, Ui.SKY, false));
        head.addView(headTexts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(head);

        if (meta.isPlaylist) {
            TextView note = Ui.tv(this, "এটা playlist link — এখন প্রথম ভিডিওটা download হবে"
                    + (meta.playlistCount > 1 ? " (মোট " + meta.playlistCount + "টা আছে)" : "")
                    + "।", 12, Ui.LIME, false);
            note.setBackground(Ui.rounded(this, Color.argb(90, 22, 29, 51), 12));
            note.setPadding(dp(12), dp(9), dp(12), dp(9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(10), 0, 0);
            body.addView(note, lp);
        }

        body.addView(Ui.tv(this, "কোন format download করবেন?", 15, Ui.TEXT, true));
        ((TextView) body.getChildAt(body.getChildCount() - 1))
                .setPadding(0, dp(12), 0, 0);

        // Tabs: Video / Audio
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(Ui.rounded(this, Color.argb(40, 255, 255, 255), 99));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.setMargins(0, dp(10), 0, dp(4));
        body.addView(tabs, tabsLp);

        LinearLayout listBox = Ui.column(this);
        body.addView(listBox);

        TextView tabVideo = tabButton("🎬 Video");
        TextView tabAudio = tabButton("🎵 Audio");
        tabs.addView(tabVideo, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabs.addView(tabAudio, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Runnable showVideo = () -> {
            styleTab(tabVideo, true);
            styleTab(tabAudio, false);
            listBox.removeAllViews();
            listBox.addView(sectionHeader("🎬 VIDEO SECTION"));
            if (videos.isEmpty()) {
                listBox.addView(Ui.tv(this, "কোনো video format পাওয়া যায়নি।",
                        13, Ui.RED, false));
            }
            for (int i = 0; i < videos.size(); i++) {
                Fmt f = videos.get(i);
                String badge = i == 0 ? "BEST"
                        : (f.height == 1080 || (f.height == 720 && videos.get(0).height < 1080))
                        ? "জনপ্রিয়" : null;
                listBox.addView(formatRow(meta, f, badge));
            }
        };
        Runnable showAudio = () -> {
            styleTab(tabVideo, false);
            styleTab(tabAudio, true);
            listBox.removeAllViews();
            listBox.addView(sectionHeader("🎵 AUDIO SECTION"));
            if (audios.isEmpty()) {
                listBox.addView(Ui.tv(this, "কোনো audio format পাওয়া যায়নি।",
                        13, Ui.RED, false));
            }
            for (int i = 0; i < audios.size(); i++) {
                listBox.addView(formatRow(meta, audios.get(i), i == 0 ? "BEST" : null));
            }
        };
        tabVideo.setOnClickListener(v -> showVideo.run());
        tabAudio.setOnClickListener(v -> showAudio.run());
        if (!videos.isEmpty()) showVideo.run(); else showAudio.run();

        // Footer
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        TextView turbo = Ui.tv(this, "⚡ Turbo " + Store.turbo() + " connection",
                11, Ui.MUTED, false);
        foot.addView(turbo, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView outside = Ui.tv(this, "বাইরে tap = বন্ধ", 11, Ui.MUTED, false);
        foot.addView(outside);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footLp.setMargins(0, dp(12), 0, 0);
        body.addView(foot, footLp);

        setSheetContent(body);
    }

    private TextView tabButton(String text) {
        TextView t = Ui.tv(this, text, 14, Ui.MUTED, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(9), 0, dp(9));
        t.setClickable(true);
        return t;
    }

    private void styleTab(TextView tab, boolean selected) {
        tab.setTextColor(selected ? Color.WHITE : Ui.MUTED);
        tab.setBackground(selected
                ? Ui.gradient(this, new int[]{Ui.VIOLET, Color.parseColor("#0891b2")}, 99)
                : null);
    }

    private TextView sectionHeader(String text) {
        TextView t = Ui.tv(this, text, 11, Ui.SKY, true);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(2), dp(12), 0, dp(2));
        return t;
    }

    private View formatRow(VideoMeta meta, Fmt fmt, String badge) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.roundedStroke(this,
                Color.argb(36, 255, 255, 255), 16, Color.argb(50, 255, 255, 255), 1));
        row.setPadding(dp(14), dp(11), dp(12), dp(11));
        row.setClickable(true);
        row.setOnClickListener(v -> startDownload(meta, fmt));

        LinearLayout texts = Ui.column(this);
        LinearLayout labelRow = new LinearLayout(this);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelRow.addView(Ui.tv(this, fmt.label(), 16,
                fmt.audioOnly ? Ui.LIME : Ui.TEXT, true));
        if (badge != null) {
            TextView b = Ui.tv(this, badge, 9, Color.parseColor("#14532d"), true);
            b.setBackground(Ui.rounded(this,
                    "BEST".equals(badge) ? Ui.LIME : Color.parseColor("#facc15"), 99));
            b.setPadding(dp(7), dp(2), dp(7), dp(2));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(dp(8), 0, 0, 0);
            labelRow.addView(b, blp);
        }
        texts.addView(labelRow);
        String size = (fmt.approxSize && fmt.fileSize > 0 ? "≈ " : "")
                + FormatUtil.humanSize(fmt.fileSize);
        texts.addView(Ui.tv(this, fmt.subLabel() + " • " + size, 11,
                Color.parseColor("#a5f3fc"), false));
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView dl = Ui.tv(this, "↓", 19, Color.parseColor("#052e16"), true);
        dl.setGravity(Gravity.CENTER);
        dl.setBackground(Ui.gradient(this,
                new int[]{Ui.LIME, Color.parseColor("#22c55e")}, 99));
        row.addView(dl, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(lp);
        return row;
    }

    private void startDownload(VideoMeta meta, Fmt fmt) {
        Job job = DownloadService.newJob(meta.downloadUrl, meta.title, meta.thumbnail, fmt, meta.uploader);
        DownloadService.enqueue(this, job);
        toast("Download শুরু হয়েছে — " + job.formatLabel
                + "। ভিডিও দেখতে থাকুন, পিছনে download চলবে ✓");
        close(); // back to the video app
    }

    private void showError(String url, String raw) {
        LinearLayout body = Ui.column(this);
        body.setPadding(0, dp(6), 0, dp(4));
        body.addView(Ui.tv(this, "দুঃখিত, এই link থেকে download করা যায়নি",
                16, Ui.TEXT, true));
        TextView friendly = Ui.tv(this, Errors.friendly(raw), 13, Ui.MUTED, false);
        friendly.setPadding(0, dp(8), 0, dp(14));
        body.addView(friendly);

        if (url != null) {
            TextView retry = actionButton("আবার চেষ্টা করুন", true);
            retry.setOnClickListener(v -> fetch(url));
            body.addView(retry);
        }
        TextView copy = actionButton("সমস্যার তথ্য copy করুন (Muse-কে পাঠাতে)", false);
        copy.setOnClickListener(v -> {
            String diag = Errors.diagnostics(
                    url == null ? "Shared file" : UrlUtil.platformName(url),
                    "popup format check", raw,
                    Updater.currentVersionName(this), Engine.version(this)
                            + " | " + InfoFetcher.timingsSummary());
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("diagnostics", diag));
            toast("Copy হয়েছে ✓");
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(9), 0, 0);
        body.addView(copy, lp);

        TextView closeBtn = actionButton("বন্ধ করুন", false);
        closeBtn.setOnClickListener(v -> close());
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.setMargins(0, dp(9), 0, 0);
        body.addView(closeBtn, lp2);

        setSheetContent(body);
    }

    private TextView actionButton(String text, boolean primary) {
        TextView t = Ui.tv(this, text, 14, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(12), 0, dp(12));
        t.setClickable(true);
        t.setBackground(primary
                ? Ui.gradient(this, new int[]{Ui.VIOLET, Color.parseColor("#0891b2")}, 14)
                : Ui.rounded(this, Color.argb(40, 255, 255, 255), 14));
        return t;
    }

    // ---------------- helpers ----------------

    private void loadThumbnail(String url, ImageView view) {
        if (TextUtils.isEmpty(url)) {
            view.setImageResource(R.mipmap.ic_launcher);
            return;
        }
        bg.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                try (InputStream in = conn.getInputStream()) {
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp != null) ui(() -> view.setImageBitmap(bmp));
                }
            } catch (Exception ignored) {}
        });
    }

    private int dp(int v) { return Ui.dp(this, v); }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void ui(Runnable r) {
        handler.post(() -> { if (!finished && !isFinishing()) r.run(); });
    }
}
