package com.mojahid.downloader;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.RecoverableSecurityException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final int C_BG = Color.parseColor("#0a0f1e");
    static final int C_CARD = Color.parseColor("#111a30");
    static final int C_CARD2 = Color.parseColor("#1f2c4d");
    static final int C_TEXT = Color.WHITE;
    static final int C_MUTED = Color.parseColor("#b8c0d8");
    static final int C_VIOLET = Color.parseColor("#7c3aed");
    static final int C_CYAN = Color.parseColor("#0891b2");
    static final int C_LIME = Color.parseColor("#a3e635");
    static final int C_RED = Color.parseColor("#f87171");

    private FrameLayout content;
    private TextView updateBadge;
    private final Map<String, Button> navButtons = new HashMap<>();
    private String currentTab = "home";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newCachedThreadPool();
    private final Map<String, Bitmap> thumbCache = new HashMap<>();
    private LinearLayout downloadsList;
    private List<Library.Item> lastLibrary = new java.util.ArrayList<>();
    private boolean downloadsVisible = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        buildUi();
        requestNotificationPermission();
        showHome();
        handleIntent(getIntent());
        autoCheckUpdate();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUpdateBadge();
        if ("library".equals(currentTab)) showLibrary();
        if ("downloads".equals(currentTab)) showDownloads();
    }

    // ---------------- UI scaffold ----------------

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        // Top bar: logo + name + Update icon (always visible)
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(10), dp(10), dp(8));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        top.addView(logo, new LinearLayout.LayoutParams(dp(38), dp(38)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(10), 0, 0, 0);
        TextView name = tv("Mojahid Downloader", 17, C_TEXT, true);
        TextView sub = tv("Share → Format → Download", 11, C_MUTED, false);
        titles.addView(name);
        titles.addView(sub);
        top.addView(titles, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout updateWrap = new FrameLayout(this);
        Button updateBtn = btn("⟳ Update", C_CARD2, C_TEXT);
        updateBtn.setOnClickListener(v -> checkUpdate(true));
        updateWrap.addView(updateBtn);
        updateBadge = tv("নতুন", 10, Color.BLACK, true);
        updateBadge.setBackground(rounded(C_LIME, 20));
        updateBadge.setPadding(dp(6), dp(1), dp(6), dp(1));
        updateBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.gravity = Gravity.TOP | Gravity.END;
        updateWrap.addView(updateBadge, badgeLp);
        top.addView(updateWrap);
        root.addView(top);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom navigation
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(Color.parseColor("#0d1526"));
        nav.setPadding(dp(6), dp(6), dp(6), dp(8));
        addNav(nav, "home", "⌂ Home", v -> showHome());
        addNav(nav, "youtube", "▶ YouTube", v -> showYoutube());
        addNav(nav, "library", "▦ আমার ভিডিও", v -> showLibrary());
        addNav(nav, "downloads", "↓ Download", v -> showDownloads());
        addNav(nav, "settings", "⚙ Settings", v -> showSettings());
        root.addView(nav);

        setContentView(root);
        refreshUpdateBadge();
    }

    private void addNav(LinearLayout nav, String tab, String label, View.OnClickListener click) {
        Button b = btn(label, Color.TRANSPARENT, C_MUTED);
        // Compact single-line: "আমার ভিডিও" must never wrap to 2 lines.
        b.setTextSize(10f);
        b.setSingleLine(true);
        b.setEllipsize(null);
        b.setIncludeFontPadding(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(1), dp(9), dp(1), dp(9));
        b.setOnClickListener(click);
        navButtons.put(tab, b);
        nav.addView(b, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void showScreen(View view, String tab) {
        currentTab = tab;
        downloadsVisible = "downloads".equals(tab);
        content.removeAllViews();
        content.addView(view);
        for (Map.Entry<String, Button> e : navButtons.entrySet()) {
            boolean sel = e.getKey().equals(tab);
            e.getValue().setTextColor(sel ? C_TEXT : C_MUTED);
            e.getValue().setBackground(sel
                    ? Ui.gradient(this, new int[]{C_VIOLET, C_CYAN}, 99) : null);
        }
    }

    private ScrollView scroll(LinearLayout inner) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        inner.setPadding(dp(14), dp(8), dp(14), dp(20));
        sv.addView(inner);
        return sv;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    // ---------------- Home ----------------

    private void showHome() {
        LinearLayout page = column();

        // Hero
        LinearLayout hero = column();
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#4c1d95"), C_VIOLET, C_CYAN});
        grad.setCornerRadius(dp(22));
        hero.setBackground(grad);
        hero.setPadding(dp(18), dp(18), dp(18), dp(18));
        hero.addView(tv("যেকোনো ভিডিও, এক tap-এ download", 20, C_TEXT, true));
        hero.addView(tv("ভিডিওতে Share চেপে \"Mojahid Downloader\" বেছে নিন — "
                + "popup-এ format আসবে, Download চাপলেই হবে। Link copy করা লাগবে না।",
                13, Color.parseColor("#e0e7ff"), false));
        hero.addView(tv("144p থেকে 4K • MP3 audio • Turbo speed", 12, C_LIME, true));
        page.addView(hero);

        // 3 steps
        page.addView(sectionTitle("কীভাবে download করবেন"));
        page.addView(stepCard("১", "ভিডিওতে Share button চাপুন"));
        page.addView(stepCard("২", "List থেকে \"Mojahid Downloader\" বেছে নিন"));
        page.addView(stepCard("৩", "Format (720p / 1080p / 4K / MP3) বেছে Download চাপুন"));

        // Platforms
        // White pill search: keyword -> YouTube search, link -> popup
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setBackground(Ui.rounded(this, Color.WHITE, 99));
        searchRow.setPadding(dp(6), dp(4), dp(4), dp(4));
        EditText homeInput = new EditText(this);
        homeInput.setHint("ভিডিওর নাম অথবা link লিখুন…");
        homeInput.setHintTextColor(Color.parseColor("#64748b"));
        homeInput.setTextColor(Color.parseColor("#0f172a"));
        homeInput.setSingleLine(true);
        homeInput.setBackgroundColor(Color.TRANSPARENT);
        homeInput.setPadding(dp(12), dp(8), dp(6), dp(8));
        homeInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchRow.addView(homeInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button homeGo = btn("খুঁজুন", C_VIOLET, C_TEXT);
        homeGo.setBackground(Ui.gradient(this, new int[]{C_VIOLET, C_CYAN}, 99));
        searchRow.addView(homeGo);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(0, dp(14), 0, 0);
        page.addView(searchRow, searchLp);
        Runnable homeSearch = () -> {
            String q = homeInput.getText().toString().trim();
            if (q.isEmpty()) { toast("আগে ভিডিওর নাম অথবা link লিখুন"); return; }
            String url = UrlUtil.extractFirstUrl(q);
            if (url != null && (q.startsWith("http") || url.length() >= q.length() - 2)) {
                openPopup(url);
            } else {
                showYoutube();
                searchYoutube(q);
            }
        };
        homeGo.setOnClickListener(v -> homeSearch.run());
        homeInput.setOnEditorActionListener((v, actionId, event) -> {
            homeSearch.run();
            return true;
        });

        // Platform icon row (SnapTube style)
        page.addView(sectionTitle("Platform"));
        LinearLayout platformRow = new LinearLayout(this);
        platformRow.setOrientation(LinearLayout.HORIZONTAL);
        // label, icon, color, url, package
        Object[][] platforms = {
                {"YouTube", "▶", "#dc2626", "https://www.youtube.com", "com.google.android.youtube"},
                {"Facebook", "f", "#1877f2", "https://www.facebook.com", "com.facebook.katana"},
                {"TikTok", "♪", "#111111", "https://www.tiktok.com", "com.zhiliaoapp.musically"},
                {"Instagram", "◎", "#c026d3", "https://www.instagram.com", "com.instagram.android"},
                {"Telegram", "➤", "#229ed9", "https://web.telegram.org", "org.telegram.messenger"},
        };
        for (Object[] pf : platforms) {
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setClickable(true);
            TextView icon = tv((String) pf[1], 20, C_TEXT, true);
            icon.setGravity(Gravity.CENTER);
            icon.setBackground(Ui.roundedStroke(this,
                    Color.parseColor((String) pf[2]), 99, C_CARD2, 1));
            cell.addView(icon, new LinearLayout.LayoutParams(dp(52), dp(52)));
            TextView label = tv((String) pf[0], 11, C_MUTED, false);
            label.setSingleLine(true);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(5), 0, 0);
            cell.addView(label);
            cell.setOnClickListener(v -> {
                if ("YouTube".equals(pf[0])) {
                    showYoutube();
                } else {
                    toast(pf[0] + "-এ ভিডিওতে Share চেপে \"Mojahid Downloader\" বেছে নিন");
                    openPlatform((String) pf[3], (String) pf[4]);
                }
            });
            platformRow.addView(cell, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        page.addView(platformRow);

        // আজকের জনপ্রিয় (real ytsearch preset, cached; honest offline state)
        page.addView(sectionTitle("আজকের জনপ্রিয়"));
        LinearLayout popularBox = column();
        page.addView(popularBox);
        loadPopular(popularBox);


        // Active download shortcut
        List<Job> jobs = DownloadService.jobs(this);
        int active = 0;
        for (Job j : jobs) if (j.isActive()) active++;
        if (active > 0) {
            Button activeBtn = btn("↓ " + active + "টা download চলছে — দেখুন", C_CARD2, C_LIME);
            activeBtn.setOnClickListener(v -> showDownloads());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(16), 0, 0);
            page.addView(activeBtn, lp);
        }

        showScreen(scroll(page), "home");
    }

    private View stepCard(String num, String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rounded(C_CARD, 16));
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView n = tv(num, 16, Color.BLACK, true);
        n.setBackground(rounded(C_LIME, 20));
        n.setPadding(dp(11), dp(4), dp(11), dp(4));
        row.addView(n);
        TextView t = tv(text, 14, C_TEXT, false);
        t.setPadding(dp(12), 0, 0, 0);
        row.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(lp);
        return row;
    }

    private void openPlatform(String url, String pkg) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.setPackage(pkg);
        try {
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e2) {
                toast("খোলা যায়নি।");
            }
        }
    }

    // ---------------- Share / link handling ----------------

    private void handleIntent(Intent intent) {
        // Share/View intents normally land in PopupActivity (manifest).
        // If one reaches here anyway, forward it to the popup sheet.
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_VIEW.equals(action)) {
            Intent popup = new Intent(this, PopupActivity.class);
            popup.setAction(action);
            popup.setType(intent.getType());
            popup.setData(intent.getData());
            if (intent.getExtras() != null) popup.putExtras(intent.getExtras());
            startActivity(popup);
        }
    }

    /** Premium popup format sheet over the current screen. */
    private void openPopup(String url) {
        Intent i = new Intent(this, PopupActivity.class);
        i.putExtra(PopupActivity.EXTRA_URL, url);
        startActivity(i);
    }

    private void saveSharedFile(Uri uri, String mime) {
        toast("File save হচ্ছে…");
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
                    showLibrary();
                });
            } catch (Exception e) {
                ui(() -> toast("Save করা যায়নি: " + e.getMessage()));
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

    // ---------------- Format screen ----------------

    private void fetchAndShow(String url) {
        LinearLayout page = column();
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(24), dp(60), dp(24), dp(24));
        ProgressBar spinner = new ProgressBar(this);
        page.addView(spinner);
        TextView msg = tv(UrlUtil.platformName(url) + " থেকে ভিডিওর তথ্য আনা হচ্ছে…\n"
                + (Engine.isReady() ? "একটু অপেক্ষা করুন" : "প্রথমবার setup হচ্ছে, একটু সময় লাগতে পারে"),
                15, C_TEXT, false);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(0, dp(16), 0, 0);
        page.addView(msg);
        showScreen(page, "home");

        bg.execute(() -> {
            try {
                VideoMeta meta = InfoFetcher.fetch(this, url);
                ui(() -> showFormats(meta));
            } catch (Exception e) {
                String raw = String.valueOf(e.getMessage());
                ui(() -> showError(url, raw));
            }
        });
    }

    private void showFormats(VideoMeta meta) {
        LinearLayout page = column();

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(rounded(C_CARD2, 18));
        LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190));
        page.addView(thumb, thumbLp);
        loadThumbnail(meta.thumbnail, thumb);

        TextView title = tv(meta.title, 17, C_TEXT, true);
        title.setPadding(0, dp(12), 0, dp(2));
        page.addView(title);

        StringBuilder sub = new StringBuilder();
        sub.append(UrlUtil.platformName(meta.url));
        if (!TextUtils.isEmpty(meta.uploader)) sub.append(" • ").append(meta.uploader);
        if (meta.durationSec > 0)
            sub.append(" • ").append(FormatUtil.humanDuration(meta.durationSec));
        page.addView(tv(sub.toString(), 12, C_MUTED, false));

        if (meta.isPlaylist) {
            TextView note = tv("এটা playlist link — এখন প্রথম ভিডিওটা download হবে"
                    + (meta.playlistCount > 1 ? " (মোট " + meta.playlistCount + "টা ভিডিও আছে)" : "")
                    + "। বাকিগুলো একে একে Share করে নামাতে পারবেন।", 12, C_LIME, false);
            note.setBackground(rounded(C_CARD, 14));
            note.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(10), 0, 0);
            page.addView(note, lp);
        }

        page.addView(sectionTitle("কোন format download করবেন?"));

        if (meta.formats.isEmpty()) {
            page.addView(tv("কোনো format পাওয়া যায়নি। এই link হয়তো login ছাড়া চলবে না।",
                    14, C_RED, false));
        }
        boolean firstVideo = true;
        for (Fmt fmt : meta.formats) {
            page.addView(formatRow(meta, fmt, firstVideo && !fmt.audioOnly));
            if (!fmt.audioOnly) firstVideo = false;
        }

        Button back = btn("← ফিরে যান", C_CARD, C_MUTED);
        back.setOnClickListener(v -> showHome());
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        backLp.setMargins(0, dp(14), 0, 0);
        page.addView(back, backLp);

        showScreen(scroll(page), "home");
    }

    private View formatRow(VideoMeta meta, Fmt fmt, boolean best) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rounded(fmt.audioOnly ? C_CARD : C_CARD2, 16));
        row.setPadding(dp(14), dp(12), dp(12), dp(12));

        LinearLayout texts = column();
        String label = fmt.label() + (best ? "  ★ সেরা" : "");
        texts.addView(tv(label, 17, fmt.audioOnly ? C_LIME : C_TEXT, true));
        texts.addView(tv(fmt.subLabel(), 11, C_MUTED, false));
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout right = column();
        right.setGravity(Gravity.END);
        String size = (fmt.approxSize && fmt.fileSize > 0 ? "≈ " : "")
                + FormatUtil.humanSize(fmt.fileSize);
        TextView sizeView = tv(size, 13, C_CYAN, true);
        sizeView.setGravity(Gravity.END);
        right.addView(sizeView);
        Button dl = btn("↓ Download", C_VIOLET, C_TEXT);
        dl.setTextSize(13);
        dl.setOnClickListener(v -> startDownload(meta, fmt));
        right.addView(dl);
        row.addView(right);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(lp);
        return row;
    }

    private void startDownload(VideoMeta meta, Fmt fmt) {
        if (Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 7);
        }
        requestNotificationPermission();
        Job job = DownloadService.newJob(meta.downloadUrl, meta.title, meta.thumbnail, fmt);
        DownloadService.enqueue(this, job);
        toast("Download শুরু হয়েছে — " + job.formatLabel);
        showDownloads();
    }

    private void showError(String url, String raw) {
        LinearLayout page = column();
        page.setPadding(dp(20), dp(40), dp(20), dp(20));
        page.addView(tv("দুঃখিত, এই link থেকে download করা যায়নি", 17, C_TEXT, true));
        TextView friendly = tv(Errors.friendly(raw), 14, C_MUTED, false);
        friendly.setPadding(0, dp(10), 0, dp(16));
        page.addView(friendly);

        Button retry = btn("আবার চেষ্টা করুন", C_VIOLET, C_TEXT);
        retry.setOnClickListener(v -> openPopup(url));
        page.addView(retry);

        Button copy = btn("সমস্যার তথ্য copy করুন (Muse-কে পাঠাতে)", C_CARD, C_TEXT);
        copy.setOnClickListener(v -> {
            String diag = Errors.diagnostics(UrlUtil.platformName(url), "format check",
                    raw, Updater.currentVersionName(this), Engine.version(this));
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("diagnostics", diag));
            toast("Copy হয়েছে ✓");
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(10), 0, 0);
        page.addView(copy, lp);

        Button back = btn("← Home", C_CARD, C_MUTED);
        back.setOnClickListener(v -> showHome());
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.setMargins(0, dp(10), 0, 0);
        page.addView(back, lp2);

        showScreen(scroll(page), "home");
    }



    /** Home "আজকের জনপ্রিয়": real ytsearch preset, cached, honest offline. */
    private void loadPopular(LinearLayout box) {
        List<InfoFetcher.SearchResult> cached =
                InfoFetcher.searchResultsFromJson(Store.popularCache());
        boolean stale = System.currentTimeMillis() - Store.popularCacheAt()
                > 6 * 60 * 60 * 1000L;
        if (!cached.isEmpty()) {
            for (InfoFetcher.SearchResult r : cached) box.addView(ytResultRow(r));
            if (!stale) return;
        } else {
            box.addView(tv("জনপ্রিয় ভিডিও আনা হচ্ছে…", 13, C_MUTED, false));
        }
        bg.execute(() -> {
            try {
                List<InfoFetcher.SearchResult> results = InfoFetcher.searchYoutube(
                        this, "বাংলাদেশ জনপ্রিয় ভিডিও", 10);
                if (!results.isEmpty()) {
                    Store.setPopularCache(InfoFetcher.searchResultsToJson(results));
                }
                ui(() -> {
                    if (!"home".equals(currentTab)) return;
                    box.removeAllViews();
                    if (results.isEmpty() && cached.isEmpty()) {
                        box.addView(popularError(box));
                    } else {
                        List<InfoFetcher.SearchResult> show =
                                results.isEmpty() ? cached : results;
                        for (InfoFetcher.SearchResult r : show) {
                            box.addView(ytResultRow(r));
                        }
                    }
                });
            } catch (Exception e) {
                ui(() -> {
                    if (!"home".equals(currentTab) || !cached.isEmpty()) return;
                    box.removeAllViews();
                    box.addView(popularError(box));
                });
            }
        });
    }

    private View popularError(LinearLayout box) {
        LinearLayout card = column();
        card.setBackground(rounded(C_CARD, 17));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.addView(tv("জনপ্রিয় ভিডিও আনা যায়নি — internet দেখুন। "
                + "Search আর Share থেকে download ঠিকই চলবে।", 13, C_MUTED, false));
        Button retry = btn("আবার চেষ্টা করুন", C_VIOLET, C_TEXT);
        retry.setOnClickListener(v -> {
            box.removeAllViews();
            loadPopular(box);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(10), 0, 0);
        card.addView(retry, lp);
        return card;
    }

    // ---------------- YouTube section (search, no sign-in) ----------------

    private LinearLayout ytResults;
    private TextView ytStatus;

    private void showYoutube() {
        LinearLayout page = column();
        page.addView(tv("▶ YouTube", 20, C_TEXT, true));
        page.addView(tv("sign-in লাগবে না — খুঁজুন, চালান, Download করুন।", 12, C_MUTED, false));

        // Search box
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText input = new EditText(this);
        input.setHint("ভিডিওর নাম লিখুন…");
        input.setHintTextColor(C_MUTED);
        input.setTextColor(C_TEXT);
        input.setSingleLine(true);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        input.setBackground(rounded(C_CARD, 14));
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        searchRow.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button go = btn("🔍 খুঁজুন", Color.parseColor("#dc2626"), C_TEXT);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.setMargins(dp(8), 0, 0, 0);
        searchRow.addView(go, goLp);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.setMargins(0, dp(12), 0, 0);
        page.addView(searchRow, rowLp);

        Runnable doSearch = () -> {
            String q = input.getText().toString().trim();
            if (q.isEmpty()) { toast("আগে ভিডিওর নাম লিখুন"); return; }
            searchYoutube(q);
        };
        go.setOnClickListener(v -> doSearch.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            doSearch.run();
            return true;
        });

        // Category shortcut chips (preset searches; no API key needed)
        page.addView(sectionTitle("তাড়াতাড়ি খুঁজুন"));
        String[][] cats = {
                {"সব", "বাংলাদেশ জনপ্রিয় ভিডিও"},
                {"🎵 গান", "বাংলা গান"},
                {"🕌 ওয়াজ", "বাংলা ওয়াজ"},
                {"📰 খবর", "বাংলাদেশ খবর"},
                {"🎬 সিনেমা", "বাংলা সিনেমা"},
                {"⚽ খেলা", "ক্রিকেট খেলা"},
        };
        LinearLayout chipRow = null;
        for (int i = 0; i < cats.length; i++) {
            if (i % 3 == 0) {
                chipRow = new LinearLayout(this);
                chipRow.setOrientation(LinearLayout.HORIZONTAL);
                page.addView(chipRow);
            }
            String[] c = cats[i];
            Button chip = btn(c[0], C_CARD, C_TEXT);
            chip.setTextSize(12.5f);
            chip.setSingleLine(true);
            chip.setOnClickListener(v -> {
                input.setText(c[1]);
                searchYoutube(c[1]);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            chipRow.addView(chip, lp);
        }

        // Recent searches
        List<String> recent = Store.recentSearches();
        if (!recent.isEmpty()) {
            page.addView(sectionTitle("আগে খুঁজেছেন"));
            LinearLayout recentRow = null;
            for (int i = 0; i < recent.size(); i++) {
                if (i % 2 == 0) {
                    recentRow = new LinearLayout(this);
                    recentRow.setOrientation(LinearLayout.HORIZONTAL);
                    page.addView(recentRow);
                }
                String q = recent.get(i);
                Button chip = btn("↺ " + q, C_CARD2, C_MUTED);
                chip.setTextSize(12);
                chip.setSingleLine(true);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setOnClickListener(v -> {
                    input.setText(q);
                    searchYoutube(q);
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                recentRow.addView(chip, lp);
            }
        }

        page.addView(sectionTitle("ফলাফল"));
        ytStatus = tv("উপরে নাম লিখে খুঁজুন, অথবা গান/ওয়াজ/খবর chip চাপুন।",
                13, C_MUTED, false);
        page.addView(ytStatus);
        ytResults = column();
        page.addView(ytResults);

        // Honest sign-in note (Google blocks sign-in inside other apps)
        TextView note = tv("ℹ Google/YouTube sign-in এই app-এ করা যাবে না — "
                + "Google নিজেই অন্য app-এর ভিতরে sign-in বন্ধ রেখেছে, আর "
                + "password দেওয়াও নিরাপদ নয়। তাই subscription list আসবে না। "
                + "তবে sign-in ছাড়াই search, ভিডিও চালানো আর download — সব চলবে।",
                12, C_MUTED, false);
        note.setBackground(rounded(C_CARD, 14));
        note.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.setMargins(0, dp(16), 0, 0);
        page.addView(note, noteLp);

        showScreen(scroll(page), "youtube");
    }

    private void searchYoutube(String query) {
        Store.addRecentSearch(query);
        if (ytStatus != null) ytStatus.setText("\"" + query + "\" খোঁজা হচ্ছে…");
        if (ytResults != null) ytResults.removeAllViews();
        bg.execute(() -> {
            try {
                List<InfoFetcher.SearchResult> results =
                        InfoFetcher.searchYoutube(this, query, 20);
                ui(() -> {
                    if (!"youtube".equals(currentTab) || ytResults == null) return;
                    ytStatus.setText(results.isEmpty()
                            ? "কিছু পাওয়া যায়নি। অন্য নাম দিয়ে খুঁজুন।"
                            : results.size() + "টা ভিডিও পাওয়া গেছে");
                    ytResults.removeAllViews();
                    for (InfoFetcher.SearchResult r : results) {
                        ytResults.addView(ytResultRow(r));
                    }
                });
            } catch (Exception e) {
                String raw = String.valueOf(e.getMessage());
                ui(() -> {
                    if (ytStatus != null) ytStatus.setText(Errors.friendly(raw));
                });
            }
        });
    }

    private View ytResultRow(InfoFetcher.SearchResult r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackground(rounded(C_CARD, 16));
        row.setPadding(dp(10), dp(10), dp(10), dp(10));
        row.setClickable(true);
        row.setOnClickListener(v -> openPopup(r.url()));

        FrameLayout thumbWrap = new FrameLayout(this);
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(rounded(C_CARD2, 12));
        thumbWrap.addView(thumb, new FrameLayout.LayoutParams(dp(112), dp(64)));
        if (r.durationSec > 0) {
            TextView dur = tv(FormatUtil.humanDuration(r.durationSec), 10, C_TEXT, true);
            dur.setBackground(rounded(Color.argb(190, 0, 0, 0), 6));
            dur.setPadding(dp(5), dp(1), dp(5), dp(1));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.gravity = Gravity.BOTTOM | Gravity.END;
            dlp.setMargins(0, 0, dp(4), dp(4));
            thumbWrap.addView(dur, dlp);
        }
        row.addView(thumbWrap);
        loadThumbnail(r.thumbnail, thumb);

        LinearLayout texts = column();
        texts.setPadding(dp(12), 0, 0, 0);
        TextView name = tv(r.title, 13, C_TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);
        if (!TextUtils.isEmpty(r.channel)) {
            texts.addView(tv(r.channel, 11, C_MUTED, false));
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button play = btn("▶ চালান", Color.parseColor("#dc2626"), C_TEXT);
        play.setTextSize(12);
        play.setOnClickListener(v -> streamPlay(r));
        actions.addView(play);
        Button dl = btn("↓ Download", C_VIOLET, C_TEXT);
        dl.setTextSize(12);
        dl.setOnClickListener(v -> openPopup(r.url()));
        actions.addView(dl);
        texts.addView(actions);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(lp);
        return row;
    }

    /** Stream-play a YouTube result in the inbuilt player (no download). */
    private void streamPlay(InfoFetcher.SearchResult r) {
        toast("ভিডিও চালু হচ্ছে…");
        bg.execute(() -> {
            try {
                String stream = InfoFetcher.streamUrl(this, r.url());
                ui(() -> {
                    java.util.ArrayList<String> uris = new java.util.ArrayList<>();
                    uris.add(stream);
                    java.util.ArrayList<String> titles = new java.util.ArrayList<>();
                    titles.add(r.title);
                    java.util.ArrayList<String> thumbs = new java.util.ArrayList<>();
                    thumbs.add(r.thumbnail == null ? "" : r.thumbnail);
                    Intent i = new Intent(this, PlayerActivity.class);
                    i.putStringArrayListExtra(PlayerActivity.EXTRA_URIS, uris);
                    i.putStringArrayListExtra(PlayerActivity.EXTRA_TITLES, titles);
                    i.putStringArrayListExtra(PlayerActivity.EXTRA_THUMBS, thumbs);
                    i.putExtra(PlayerActivity.EXTRA_INDEX, 0);
                    i.putExtra(PlayerActivity.EXTRA_AUDIO, false);
                    startActivity(i);
                });
            } catch (Exception e) {
                String raw = String.valueOf(e.getMessage());
                ui(() -> toast("চালানো যায়নি: " + Errors.friendly(raw)
                        + " Download করে দেখুন।"));
            }
        });
    }

    // ---------------- Library (আমার ভিডিও) ----------------

    private String libraryFilter = "all"; // all | video | audio

    private void showLibrary() {
        LinearLayout page = column();
        page.addView(tv("▦ আমার ভিডিও", 20, C_TEXT, true));
        TextView info = tv("তথ্য আনা হচ্ছে…", 12, C_MUTED, false);
        page.addView(info);

        // Filter chips: সব / Video / Audio
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[][] filters = {{"সব", "all"}, {"🎬 Video", "video"}, {"🎵 Audio", "audio"}};
        for (String[] f : filters) {
            boolean sel = f[1].equals(libraryFilter);
            Button chip = btn(f[0], sel ? C_VIOLET : C_CARD, C_TEXT);
            if (sel) chip.setBackground(Ui.gradient(this, new int[]{C_VIOLET, C_CYAN}, 99));
            chip.setTextSize(12.5f);
            chip.setSingleLine(true);
            chip.setOnClickListener(v -> {
                libraryFilter = f[1];
                showLibrary();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), dp(10), dp(3), dp(4));
            chips.addView(chip, lp);
        }
        page.addView(chips);

        LinearLayout list = column();
        page.addView(list);
        showScreen(scroll(page), "library");

        bg.execute(() -> {
            List<Library.Item> items = Library.scan(this);
            lastLibrary = items;
            long total = Library.totalSize(items);
            ui(() -> {
                if (!"library".equals(currentTab)) return;
                info.setText(items.size() + "টা file • মোট " + FormatUtil.humanSize(total)
                        + " • Downloads/" + Saver.FOLDER);
                list.removeAllViews();
                List<Library.Item> shown = new java.util.ArrayList<>();
                for (Library.Item it : items) {
                    if ("video".equals(libraryFilter) && it.isAudio) continue;
                    if ("audio".equals(libraryFilter) && !it.isAudio) continue;
                    shown.add(it);
                }
                if (shown.isEmpty()) {
                    TextView empty = tv(items.isEmpty()
                            ? "এখনো কোনো ভিডিও download হয়নি।\n\n"
                            + "YouTube/Facebook/TikTok-এ ভিডিওতে Share চেপে "
                            + "\"Mojahid Downloader\" বেছে নিন — download শেষ হলে ভিডিও এখানেই থাকবে।"
                            : "এই section-এ এখনো কিছু নেই।",
                            14, C_MUTED, false);
                    empty.setBackground(rounded(C_CARD, 17));
                    empty.setPadding(dp(16), dp(16), dp(16), dp(16));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMargins(0, dp(14), 0, 0);
                    list.addView(empty, lp);
                    return;
                }
                // 2-column grid
                LinearLayout gridRow = null;
                for (int i = 0; i < shown.size(); i++) {
                    if (i % 2 == 0) {
                        gridRow = new LinearLayout(this);
                        gridRow.setOrientation(LinearLayout.HORIZONTAL);
                        list.addView(gridRow);
                    }
                    View card = libraryCard(shown.get(i));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    lp.setMargins(dp(3), dp(4), dp(3), dp(4));
                    gridRow.addView(card, lp);
                }
                if (shown.size() % 2 == 1 && gridRow != null) {
                    View spacer = new View(this);
                    gridRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
                }
            });
        });
    }

    private View libraryCard(Library.Item item) {
        LinearLayout card = column();
        card.setBackground(Ui.roundedStroke(this, C_CARD, 17, C_CARD2, 1));
        card.setPadding(dp(8), dp(8), dp(8), dp(10));
        card.setClickable(true);
        card.setOnClickListener(v -> playItem(item));

        FrameLayout thumbWrap = new FrameLayout(this);
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(rounded(C_CARD2, 12));
        thumbWrap.addView(thumb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(92)));
        TextView playBadge = tv("▶", 13, C_TEXT, true);
        playBadge.setGravity(Gravity.CENTER);
        playBadge.setBackground(Ui.rounded(this, Color.argb(170, 0, 0, 0), 99));
        FrameLayout.LayoutParams pbLp = new FrameLayout.LayoutParams(dp(34), dp(34));
        pbLp.gravity = Gravity.CENTER;
        thumbWrap.addView(playBadge, pbLp);
        card.addView(thumbWrap);
        loadLibraryThumb(item, thumb);

        TextView name = tv(item.name, 12.5f, C_TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, dp(8), 0, 0);
        card.addView(name);
        card.addView(tv(item.ext().toUpperCase() + " • "
                + FormatUtil.humanSize(item.size), 11, C_MUTED, false));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button share = btn("Share", C_CARD2, C_TEXT);
        share.setTextSize(11.5f);
        share.setSingleLine(true);
        share.setPadding(dp(6), dp(6), dp(6), dp(6));
        share.setOnClickListener(v -> shareItem(item));
        actions.addView(share, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button del = btn("মুছুন", C_CARD2, C_RED);
        del.setTextSize(11.5f);
        del.setSingleLine(true);
        del.setPadding(dp(6), dp(6), dp(6), dp(6));
        del.setOnClickListener(v -> confirmDelete(item));
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        delLp.setMargins(dp(6), 0, 0, 0);
        actions.addView(del, delLp);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.setMargins(0, dp(8), 0, 0);
        card.addView(actions, actLp);
        return card;
    }


    private void loadLibraryThumb(Library.Item item, ImageView view) {
        if (item.isAudio) {
            view.setImageResource(R.mipmap.ic_launcher);
            return;
        }
        bg.execute(() -> {
            Bitmap bmp = null;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    bmp = getContentResolver().loadThumbnail(item.uri,
                            new android.util.Size(320, 200), null);
                }
            } catch (Exception ignored) {}
            Bitmap result = bmp;
            ui(() -> {
                if (result != null) view.setImageBitmap(result);
                else view.setImageResource(R.mipmap.ic_launcher);
            });
        });
    }

    private void playItem(Library.Item item) {
        // Pass the whole library as a playlist so next/previous work in the player.
        java.util.ArrayList<String> uris = new java.util.ArrayList<>();
        java.util.ArrayList<String> titles = new java.util.ArrayList<>();
        int index = 0;
        List<Library.Item> items = lastLibrary.isEmpty()
                ? java.util.Collections.singletonList(item) : lastLibrary;
        for (int i = 0; i < items.size(); i++) {
            uris.add(items.get(i).uri.toString());
            titles.add(items.get(i).name);
            if (items.get(i).uri.equals(item.uri)) index = i;
        }
        java.util.ArrayList<String> thumbs = new java.util.ArrayList<>();
        for (int k = 0; k < uris.size(); k++) thumbs.add("");
        Intent i = new Intent(this, PlayerActivity.class);
        i.putStringArrayListExtra(PlayerActivity.EXTRA_URIS, uris);
        i.putStringArrayListExtra(PlayerActivity.EXTRA_TITLES, titles);
        i.putStringArrayListExtra(PlayerActivity.EXTRA_THUMBS, thumbs);
        i.putExtra(PlayerActivity.EXTRA_INDEX, index);
        i.putExtra(PlayerActivity.EXTRA_AUDIO, item.isAudio);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(i);
    }

    private void shareItem(Library.Item item) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(item.mime == null ? "*/*" : item.mime);
        i.putExtra(Intent.EXTRA_STREAM, item.uri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Share করুন"));
    }

    private void confirmDelete(Library.Item item) {
        new AlertDialog.Builder(this)
                .setTitle("File মুছবেন?")
                .setMessage(item.name + "\n\nমুছে ফেললে আর ফেরত আসবে না।")
                .setPositiveButton("হ্যাঁ, মুছুন", (d, w) -> deleteItem(item))
                .setNegativeButton("না", null)
                .show();
    }

    private void deleteItem(Library.Item item) {
        bg.execute(() -> {
            try {
                int n = getContentResolver().delete(item.uri, null, null);
                ui(() -> {
                    toast(n > 0 ? "মুছে ফেলা হয়েছে" : "মোছা যায়নি");
                    showLibrary();
                });
            } catch (RecoverableSecurityException e) {
                if (Build.VERSION.SDK_INT >= 29) {
                    ui(() -> {
                        try {
                            startIntentSenderForResult(
                                    e.getUserAction().getActionIntent().getIntentSender(),
                                    42, null, 0, 0, 0);
                        } catch (Exception ex) {
                            toast("মোছা যায়নি");
                        }
                    });
                } else {
                    ui(() -> toast("মোছা যায়নি"));
                }
            } catch (Exception e) {
                // file:// fallback
                try {
                    File f = new File(item.uri.getPath());
                    boolean ok = f.delete();
                    ui(() -> {
                        toast(ok ? "মুছে ফেলা হয়েছে" : "মোছা যায়নি");
                        showLibrary();
                    });
                } catch (Exception ex) {
                    ui(() -> toast("মোছা যায়নি"));
                }
            }
        });
    }

    // ---------------- Downloads ----------------

    private void showDownloads() {
        LinearLayout page = column();
        page.addView(tv("Download", 20, C_TEXT, true));
        page.addView(tv("একটা করে download হয়, বাকিগুলো line-এ থাকে। "
                + "App বন্ধ করলেও download চলতে থাকে।", 12, C_MUTED, false));
        page.addView(sectionTitle("চলমান ও শেষ হওয়া download"));
        downloadsList = column();
        page.addView(downloadsList);
        Button clear = btn("শেষ হওয়া গুলো পরিষ্কার করুন", C_CARD, C_MUTED);
        clear.setOnClickListener(v -> {
            DownloadService.clearFinished(this);
            refreshDownloads();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(14), 0, 0);
        page.addView(clear, lp);
        showScreen(scroll(page), "downloads");
        refreshDownloads();
        pollDownloads();
    }

    private void pollDownloads() {
        handler.postDelayed(() -> {
            if (downloadsVisible) {
                refreshDownloads();
                pollDownloads();
            }
        }, 700);
    }

    private void refreshDownloads() {
        if (downloadsList == null) return;
        List<Job> jobs = DownloadService.jobs(this);
        downloadsList.removeAllViews();
        if (jobs.isEmpty()) {
            TextView empty = tv("এখনো কোনো download নেই।\nভিডিওতে Share চেপে শুরু করুন।",
                    14, C_MUTED, false);
            empty.setBackground(rounded(C_CARD, 16));
            empty.setPadding(dp(16), dp(16), dp(16), dp(16));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(12), 0, 0);
            downloadsList.addView(empty, lp);
            return;
        }
        // Sections: চলমান (active) / লাইনে আছে (queue) / শেষ হয়েছে (done+failed)
        List<Job> active = new java.util.ArrayList<>();
        List<Job> queued = new java.util.ArrayList<>();
        List<Job> finished = new java.util.ArrayList<>();
        for (Job j : jobs) {
            if (Job.RUNNING.equals(j.status) || Job.PAUSED.equals(j.status)) active.add(j);
            else if (Job.QUEUED.equals(j.status)) queued.add(j);
            else finished.add(j);
        }
        if (!active.isEmpty()) {
            downloadsList.addView(sectionTitle("⬇ চলমান download"));
            for (Job j : active) downloadsList.addView(jobRow(j));
        }
        if (!queued.isEmpty()) {
            downloadsList.addView(sectionTitle("লাইনে আছে"));
            for (Job j : queued) downloadsList.addView(jobRow(j));
        }
        if (!finished.isEmpty()) {
            downloadsList.addView(sectionTitle("শেষ হয়েছে"));
            for (int i = finished.size() - 1; i >= 0; i--) {
                downloadsList.addView(jobRow(finished.get(i)));
            }
        }
    }

    private View jobRow(Job job) {
        LinearLayout card = column();
        card.setBackground(Ui.roundedStroke(this, C_CARD, 17, C_CARD2, 1));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView title = tv(job.title == null ? "Video" : job.title, 14, C_TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title);

        String statusBn;
        switch (job.status) {
            case Job.RUNNING: statusBn = "Download হচ্ছে"; break;
            case Job.QUEUED: statusBn = "Line-এ আছে"; break;
            case Job.PAUSED: statusBn = "থামানো আছে"; break;
            case Job.DONE: statusBn = "শেষ ✓"; break;
            case Job.FAILED: statusBn = "হয়নি ✗"; break;
            default: statusBn = "বাতিল";
        }
        StringBuilder sub = new StringBuilder();
        sub.append(job.formatLabel).append(" • ").append(statusBn);
        if (Job.RUNNING.equals(job.status) || Job.PAUSED.equals(job.status)) {
            sub.append(" • ").append(String.format(Locale.US, "%.0f%%", job.progress));
            long totalBytes = job.totalBytes > 0 ? job.totalBytes : job.expectedSize;
            if (totalBytes > 0) {
                long doneBytes = job.downloadedBytes > 0 ? job.downloadedBytes
                        : (long) (totalBytes * job.progress / 100.0);
                sub.append(" • ").append(doneBytes > 0
                                ? FormatUtil.humanSize(doneBytes) : "0 MB")
                        .append(" / ").append(FormatUtil.humanSize(totalBytes));
            }
            if (job.speedBps > 0) sub.append(" • ").append(FormatUtil.humanSpeed(job.speedBps));
            if (job.etaSec > 0 && Job.RUNNING.equals(job.status))
                sub.append(" • বাকি ").append(FormatUtil.humanDuration(job.etaSec));
        }
        if (Job.DONE.equals(job.status) && job.savedSize > 0)
            sub.append(" • ").append(FormatUtil.humanSize(job.savedSize));
        card.addView(tv(sub.toString(), 12,
                Job.DONE.equals(job.status) || Job.RUNNING.equals(job.status) ? C_LIME
                        : Job.FAILED.equals(job.status) ? C_RED : C_MUTED, false));

        if (job.isActive() || Job.PAUSED.equals(job.status)) {
            ProgressBar bar = new ProgressBar(this, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress((int) job.progress);
            // Gradient violet -> cyan progress (approved demo)
            android.graphics.drawable.GradientDrawable fill =
                    Ui.gradient(this, new int[]{C_VIOLET, C_CYAN, C_LIME}, 99);
            android.graphics.drawable.ClipDrawable clip =
                    new android.graphics.drawable.ClipDrawable(fill,
                            Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
            android.graphics.drawable.LayerDrawable layers =
                    new android.graphics.drawable.LayerDrawable(
                            new android.graphics.drawable.Drawable[]{
                                    Ui.rounded(this, C_CARD2, 99), clip});
            layers.setId(0, android.R.id.background);
            layers.setId(1, android.R.id.progress);
            bar.setProgressDrawable(layers);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
            barLp.setMargins(0, dp(8), 0, dp(4));
            card.addView(bar, barLp);
        }
        if (Job.FAILED.equals(job.status)) {
            card.addView(tv(Errors.friendly(job.error), 12, C_RED, false));
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        if (Job.RUNNING.equals(job.status) || Job.QUEUED.equals(job.status)) {
            Button pause = btn("Pause", C_CARD2, C_TEXT);
            pause.setOnClickListener(v -> {
                DownloadService.pause(this, job.id);
                handler.postDelayed(this::refreshDownloads, 400);
            });
            actions.addView(pause);
            Button cancel = btn("Cancel", C_CARD2, C_RED);
            cancel.setOnClickListener(v -> {
                DownloadService.cancel(this, job.id);
                handler.postDelayed(this::refreshDownloads, 400);
            });
            actions.addView(cancel);
        } else if (Job.PAUSED.equals(job.status) || Job.FAILED.equals(job.status)) {
            Button resume = btn(Job.PAUSED.equals(job.status)
                    ? "▶ আবার শুরু (Resume)" : "আবার চেষ্টা করুন", C_VIOLET, C_TEXT);
            resume.setOnClickListener(v -> {
                DownloadService.resume(this, job.id);
                handler.postDelayed(this::refreshDownloads, 400);
            });
            actions.addView(resume);
            Button del = btn("মুছুন", C_CARD2, C_RED);
            del.setOnClickListener(v -> {
                DownloadService.remove(this, job.id);
                refreshDownloads();
            });
            actions.addView(del);
        } else if (Job.DONE.equals(job.status)) {
            Button play = btn("▶ চালান", C_VIOLET, C_TEXT);
            play.setOnClickListener(v -> showLibrary());
            actions.addView(play);
            Button del = btn("List থেকে সরান", C_CARD2, C_MUTED);
            del.setOnClickListener(v -> {
                DownloadService.remove(this, job.id);
                refreshDownloads();
            });
            actions.addView(del);
        } else {
            Button del = btn("মুছুন", C_CARD2, C_RED);
            del.setOnClickListener(v -> {
                DownloadService.remove(this, job.id);
                refreshDownloads();
            });
            actions.addView(del);
        }
        card.addView(actions);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        card.setLayoutParams(lp);
        return card;
    }

    // ---------------- Settings ----------------

    private void showSettings() {
        LinearLayout page = column();
        page.addView(tv("Settings", 20, C_TEXT, true));

        page.addView(sectionTitle("⚡ Turbo speed"));
        page.addView(tv("বেশি connection = বেশি speed, তবে দুর্বল net-এ ৮-ই ভালো। "
                + "App নিজে কোনো speed limit রাখে না।", 12, C_MUTED, false));
        LinearLayout turboRow = new LinearLayout(this);
        turboRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int n : new int[]{4, 8, 16}) {
            Button b = btn(n + (n == 8 ? " (সেরা)" : ""),
                    Store.turbo() == n ? C_VIOLET : C_CARD, C_TEXT);
            b.setOnClickListener(v -> {
                Store.setTurbo(n);
                toast("Turbo: " + n + " connection");
                showSettings();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), dp(6), dp(3), dp(3));
            turboRow.addView(b, lp);
        }
        page.addView(turboRow);

        page.addView(sectionTitle("🔒 Screen বন্ধ হলেও audio চলবে"));
        page.addView(tv("ভিডিও চালিয়ে phone-এর screen lock করে ফেললেও audio "
                + "চলতে থাকবে, lock screen থেকেই pause/play করা যাবে।", 12, C_MUTED, false));
        Button bgAudioBtn = btn(Store.backgroundAudio()
                ? "✓ চালু আছে (screen বন্ধ হলেও audio চলবে)"
                : "✗ বন্ধ আছে (screen বন্ধ হলে থামবে)",
                Store.backgroundAudio() ? C_VIOLET : C_CARD, C_TEXT);
        bgAudioBtn.setOnClickListener(v -> {
            Store.setBackgroundAudio(!Store.backgroundAudio());
            toast(Store.backgroundAudio()
                    ? "চালু হলো — screen lock করলেও audio চলবে"
                    : "বন্ধ হলো — screen বন্ধ হলে audio থামবে");
            showSettings();
        });
        LinearLayout.LayoutParams bgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bgLp.setMargins(0, dp(8), 0, 0);
        page.addView(bgAudioBtn, bgLp);
        page.addView(tv("যদি তবুও মাঝপথে থেমে যায়, phone-এর Settings → Apps → "
                + "Mojahid Downloader → Battery-তে গিয়ে \"Unrestricted\" / "
                + "\"কোনো বাধা নয়\" বেছে দিন। কিছু phone battery বাঁচাতে "
                + "পিছনের app বন্ধ করে দেয়।", 12, C_MUTED, false));

        page.addView(sectionTitle("🪟 Floating video"));
        page.addView(tv("ভিডিও চালিয়ে অন্য app-এ গেলে কোণায় ছোট window-তে "
                + "ভিডিও চলতে থাকবে।", 12, C_MUTED, false));
        Button floatBtn = btn(Store.floatingVideo()
                ? "✓ চালু আছে (floating window আসবে)"
                : "✗ বন্ধ আছে",
                Store.floatingVideo() ? C_VIOLET : C_CARD, C_TEXT);
        floatBtn.setOnClickListener(v -> {
            Store.setFloatingVideo(!Store.floatingVideo());
            toast(Store.floatingVideo() ? "Floating video চালু হলো"
                    : "Floating video বন্ধ হলো");
            showSettings();
        });
        LinearLayout.LayoutParams floatLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        floatLp.setMargins(0, dp(8), 0, 0);
        page.addView(floatBtn, floatLp);

        page.addView(sectionTitle("কোথায় save হয়"));
        page.addView(tv("Phone-এর Downloads/" + Saver.FOLDER + " folder-এ। "
                + "App-এর \"আমার ভিডিও\" tab-এও সব দেখা যায়।", 13, C_MUTED, false));

        page.addView(sectionTitle("⟳ App Update"));
        page.addView(tv("এখনকার version: " + Updater.currentVersionName(this)
                + " (v" + Updater.currentVersionCode(this) + ")", 13, C_MUTED, false));
        Button updateBtn = btn("⟳ Update check করুন", C_VIOLET, C_TEXT);
        updateBtn.setOnClickListener(v -> checkUpdate(true));
        LinearLayout.LayoutParams upLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        upLp.setMargins(0, dp(8), 0, 0);
        page.addView(updateBtn, upLp);

        page.addView(sectionTitle("🛠 Download engine update"));
        TextView engineInfo = tv("Engine (yt-dlp): " + Engine.version(this)
                + "\nকোনো platform হঠাৎ কাজ না করলে engine update করে দেখুন। "
                + "এটা app update থেকে আলাদা।", 13, C_MUTED, false);
        page.addView(engineInfo);
        Button engineBtn = btn("Engine update করুন", C_CARD, C_TEXT);
        engineBtn.setOnClickListener(v -> updateEngine(engineBtn, engineInfo));
        LinearLayout.LayoutParams engLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        engLp.setMargins(0, dp(8), 0, 0);
        page.addView(engineBtn, engLp);

        page.addView(sectionTitle("👤 Developer: Mujahid"));
        page.addView(tv("Mojahid Downloader\nDeveloper: Mujahid\n\n"
                + "নিজের ভিডিও, অনুমতি আছে এমন ভিডিও, আর public ভিডিও download-এর জন্য। "
                + "Private / lock করা (DRM) ভিডিও download হবে না। "
                + "App কখনো আপনার কোনো password চাইবে না।\n\n"
                + "Google/YouTube sign-in এই app-এ নেই — Google অন্য app-এর "
                + "ভিতরে sign-in বন্ধ রেখেছে। Sign-in ছাড়াই YouTube section-এ "
                + "search, চালানো আর download চলবে।", 13, C_MUTED, false));

        showScreen(scroll(page), "settings");
    }

    private void updateEngine(Button btn, TextView info) {
        btn.setEnabled(false);
        btn.setText("Engine update হচ্ছে…");
        bg.execute(() -> {
            try {
                String status = Engine.updateBlocking(this);
                ui(() -> {
                    btn.setEnabled(true);
                    btn.setText("Engine update করুন");
                    info.setText("Engine (yt-dlp): " + Engine.version(this));
                    toast("ALREADY_UP_TO_DATE".equals(status)
                            ? "Engine আগের থেকেই সবচেয়ে নতুন ✓"
                            : "Engine update হয়েছে ✓");
                });
            } catch (Exception e) {
                ui(() -> {
                    btn.setEnabled(true);
                    btn.setText("Engine update করুন");
                    toast("Engine update হয়নি — internet দেখে আবার চেষ্টা করুন।");
                });
            }
        });
    }

    // ---------------- App auto-update ----------------

    private void refreshUpdateBadge() {
        if (updateBadge == null) return;
        Updater.Info cached = Updater.cached(this);
        updateBadge.setVisibility(
                cached != null && cached.updateAvailable ? View.VISIBLE : View.GONE);
    }

    private void autoCheckUpdate() {
        refreshUpdateBadge();
        if (!Updater.shouldAutoCheck(this)) return;
        bg.execute(() -> {
            try {
                Updater.Info info = Updater.check(this);
                ui(() -> {
                    refreshUpdateBadge();
                    if (info.updateAvailable) showUpdateDialog(info);
                });
            } catch (Exception ignored) {
                // Silent on auto-check: repo may not exist yet / no internet.
            }
        });
    }

    private void checkUpdate(boolean manual) {
        if (manual) toast("Update check হচ্ছে…");
        bg.execute(() -> {
            try {
                Updater.Info info = Updater.check(this);
                ui(() -> {
                    refreshUpdateBadge();
                    if (info.updateAvailable) showUpdateDialog(info);
                    else if (manual) toast("আপনার app সবচেয়ে নতুন version-এ আছে ✓ ("
                            + Updater.currentVersionName(this) + ")");
                });
            } catch (Exception e) {
                if (manual) ui(() -> new AlertDialog.Builder(this)
                        .setTitle("Update")
                        .setMessage(e.getMessage())
                        .setPositiveButton("ঠিক আছে", null)
                        .show());
            }
        });
    }

    private void showUpdateDialog(Updater.Info info) {
        String msg = "নতুন version এসেছে: " + info.versionName
                + " (এখন আছে " + Updater.currentVersionName(this) + ")"
                + (TextUtils.isEmpty(info.notesBn) ? "" : "\n\n" + info.notesBn)
                + "\n\n\"Update করুন\" চাপলে নতুন version নিজে নিজে download হয়ে "
                + "install-এর জন্য তৈরি হবে। শেষে Android শুধু একবার \"Install\" চাপতে বলবে।";
        new AlertDialog.Builder(this)
                .setTitle("নতুন version এসেছে 🎉")
                .setMessage(msg)
                .setPositiveButton("Update করুন", (d, w) -> downloadAndInstall(info))
                .setNegativeButton("পরে", null)
                .show();
    }

    private void downloadAndInstall(Updater.Info info) {
        LinearLayout box = column();
        box.setPadding(dp(20), dp(16), dp(20), dp(8));
        TextView status = tv("নতুন version download হচ্ছে…", 14, C_TEXT, false);
        box.addView(status);
        ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(bar);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Update হচ্ছে")
                .setView(box)
                .setCancelable(false)
                .create();
        dialog.show();

        bg.execute(() -> {
            try {
                File apk = Updater.downloadApk(this, info, (done, total, speed) -> {
                    int pct = total > 0 ? (int) (done * 100 / total) : 0;
                    ui(() -> {
                        bar.setProgress(pct);
                        status.setText("Download হচ্ছে… " + pct + "% • "
                                + FormatUtil.humanSize(done)
                                + (total > 0 ? " / " + FormatUtil.humanSize(total) : "")
                                + (speed > 0 ? " • " + FormatUtil.humanSpeed(speed) : ""));
                    });
                });
                ui(() -> {
                    dialog.dismiss();
                    installApk(apk);
                });
            } catch (Exception e) {
                ui(() -> {
                    dialog.dismiss();
                    new AlertDialog.Builder(this)
                            .setTitle("Update হয়নি")
                            .setMessage(e.getMessage())
                            .setPositiveButton("ঠিক আছে", null)
                            .show();
                });
            }
        });
    }

    private void installApk(File apk) {
        if (Build.VERSION.SDK_INT >= 26
                && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("একটা অনুমতি লাগবে")
                    .setMessage("নতুন version install করতে Android-কে একবার বলতে হবে "
                            + "যে এই app থেকে install করা যাবে।\n\n"
                            + "\"অনুমতি দিন\" চাপলে Settings খুলবে — সেখানে "
                            + "\"Allow from this source\" চালু করে ফিরে আসুন, "
                            + "তারপর আবার Update চাপুন।")
                    .setPositiveButton("অনুমতি দিন", (d, w) -> {
                        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    })
                    .setNegativeButton("পরে", null)
                    .show();
            return;
        }
        Uri uri = FileProvider.getUriForFile(this,
                "com.mojahid.downloader.fileprovider", apk);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    // ---------------- helpers ----------------

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 5);
        }
    }

    private void loadThumbnail(String url, ImageView view) {
        if (TextUtils.isEmpty(url)) return;
        Bitmap cached = thumbCache.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        bg.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                try (InputStream in = conn.getInputStream()) {
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp != null) {
                        thumbCache.put(url, bmp);
                        ui(() -> view.setImageBitmap(bmp));
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    private TextView sectionTitle(String text) {
        TextView t = tv(text, 15, C_TEXT, true);
        t.setPadding(0, dp(18), 0, dp(6));
        return t;
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private Button btn(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(14);
        b.setAllCaps(false);
        if (bgColor != Color.TRANSPARENT) b.setBackground(rounded(bgColor, 14));
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        return b;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void ui(Runnable r) {
        handler.post(r);
    }
}
