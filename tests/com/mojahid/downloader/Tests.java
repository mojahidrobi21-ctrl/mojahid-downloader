package com.mojahid.downloader;

import java.util.ArrayList;
import java.util.List;

/** Plain-JVM unit tests (no JUnit needed): java Tests -> exit 0 = pass. */
public class Tests {
    private static int failures = 0;
    private static int checks = 0;

    private static void eq(Object expected, Object actual, String name) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            failures++;
            System.out.println("FAIL " + name + ": expected <" + expected + "> got <" + actual + ">");
        }
    }

    private static void isTrue(boolean cond, String name) {
        checks++;
        if (!cond) {
            failures++;
            System.out.println("FAIL " + name);
        }
    }

    private static Fmt fmt(String id, String ext, int w, int h, String vcodec, String acodec,
                           long size, double tbr, double abr) {
        Fmt f = new Fmt();
        f.formatId = id; f.ext = ext; f.width = w; f.height = h;
        f.vcodec = vcodec; f.acodec = acodec; f.fileSize = size;
        f.tbr = tbr; f.abr = abr;
        f.audioOnly = "none".equals(vcodec);
        return f;
    }

    public static void main(String[] args) throws Exception {
        // ---- URL extraction from real share texts ----
        eq("https://youtu.be/dQw4w9WgXcQ",
                UrlUtil.extractFirstUrl("Never Gonna Give You Up\nhttps://youtu.be/dQw4w9WgXcQ"),
                "youtube share title+url");
        eq("https://www.youtube.com/watch?v=abc123&feature=share",
                UrlUtil.extractFirstUrl("Check this https://www.youtube.com/watch?v=abc123&feature=share"),
                "youtube watch share");
        eq("https://fb.watch/xyzABC/",
                UrlUtil.extractFirstUrl("https://fb.watch/xyzABC/"),
                "facebook share");
        eq("https://www.facebook.com/watch/?v=123456789",
                UrlUtil.extractFirstUrl("ভিডিওটা দেখুন https://www.facebook.com/watch/?v=123456789।"),
                "facebook bengali punctuation trimmed");
        eq("https://vt.tiktok.com/ZSabc123/",
                UrlUtil.extractFirstUrl("TikTok video https://vt.tiktok.com/ZSabc123/ #fun"),
                "tiktok share");
        eq("https://www.instagram.com/reel/Cabc123/?igsh=xyz",
                UrlUtil.extractFirstUrl("https://www.instagram.com/reel/Cabc123/?igsh=xyz"),
                "instagram reel (query kept check below)");
        eq("https://t.me/channel/123",
                UrlUtil.extractFirstUrl("https://t.me/channel/123"),
                "telegram link");
        eq("https://youtu.be/abc123",
                UrlUtil.extractFirstUrl("youtu.be/abc123"),
                "bare youtu.be");
        eq(null, UrlUtil.extractFirstUrl("কোনো link নেই এখানে"), "no url");
        eq(null, UrlUtil.extractFirstUrl(null), "null text");
        eq("YouTube", UrlUtil.platformName("https://youtu.be/x"), "platform youtube");
        eq("TikTok", UrlUtil.platformName("https://vt.tiktok.com/x"), "platform tiktok");
        eq("Telegram", UrlUtil.platformName("https://t.me/x/1"), "platform telegram");

        // ---- Format dedupe: YouTube-like set ----
        List<Fmt> raw = new ArrayList<>();
        raw.add(fmt("140", "m4a", 0, 0, "none", "mp4a.40.2", 3_000_000, 128, 128));
        raw.add(fmt("251", "webm", 0, 0, "none", "opus", 4_000_000, 160, 160));
        raw.add(fmt("137", "mp4", 1920, 1080, "avc1.640028", "none", 50_000_000, 4500, 0));
        raw.add(fmt("248", "webm", 1920, 1080, "vp9", "none", 40_000_000, 3500, 0));
        raw.add(fmt("136", "mp4", 1280, 720, "avc1.4d401f", "none", 25_000_000, 2500, 0));
        raw.add(fmt("22", "mp4", 1280, 720, "avc1.64001F", "mp4a.40.2", 30_000_000, 3000, 192));
        raw.add(fmt("18", "mp4", 640, 360, "avc1.42001E", "mp4a.40.2", 12_000_000, 800, 96));
        raw.add(fmt("313", "webm", 3840, 2160, "vp9", "none", 200_000_000, 18000, 0));
        raw.add(fmt("160", "mp4", 256, 144, "avc1.4d400c", "none", 2_000_000, 200, 0));
        Fmt sb = fmt("sb0", "mhtml", 320, 180, "none", "none", 100_000, 0, 0);
        sb.note = "storyboard";
        raw.add(sb);

        List<Fmt> clean = FormatUtil.cleanFormats(raw, 200);
        // 2160,1080,720,360,144 + mp3 + m4a = 7
        eq(7, clean.size(), "clean count");
        eq("4K", clean.get(0).label(), "first is 4K");
        eq("1080p", clean.get(1).label(), "second 1080p");
        eq("137", clean.get(1).formatId, "1080 prefers avc mp4 over vp9");
        isTrue(clean.get(1).videoOnly, "1080 video-only merge flag");
        isTrue(clean.get(1).fileSize > 50_000_000, "1080 size includes audio");
        eq("720p", clean.get(2).label(), "720 present once");
        eq("144p", clean.get(4).label(), "144 present");
        eq("MP3 Audio", clean.get(5).label(), "mp3 row");
        eq("M4A Audio", clean.get(6).label(), "m4a row");
        isTrue(clean.get(1).selector().startsWith("137+bestaudio"), "merge selector");
        eq("bestaudio/best", clean.get(5).selector(), "mp3 selector");

        // Portrait (TikTok 1080x1920) labelled 1080p, not 1920p
        List<Fmt> portrait = new ArrayList<>();
        portrait.add(fmt("v", "mp4", 1080, 1920, "h264", "aac", 10_000_000, 2000, 128));
        List<Fmt> pc = FormatUtil.cleanFormats(portrait, 30);
        eq("1080p", pc.get(0).label(), "portrait label");
        isTrue(pc.get(0).subLabel().contains("1080×1920"), "portrait dims in sublabel");

        // Generic direct file: no height/codecs
        List<Fmt> generic = new ArrayList<>();
        generic.add(fmt("mp4", "mp4", 0, 0, null, null, 1_000_000, 0, 0));
        List<Fmt> gc = FormatUtil.cleanFormats(generic, 0);
        eq(1, gc.size(), "generic single row");
        eq("সেরা Quality", gc.get(0).label(), "generic label");

        // Archive.org-like: height but null codecs = progressive
        List<Fmt> arch = new ArrayList<>();
        arch.add(fmt("1", "mp4", 0, 360, null, null, 61_878_609, 0, 0));
        arch.add(fmt("2", "avi", 0, 720, null, null, 332_243_668, 0, 0));
        List<Fmt> ac = FormatUtil.cleanFormats(arch, 596);
        eq("720p", ac.get(0).label(), "archive 720 first");
        isTrue(!ac.get(0).videoOnly, "archive treated progressive");

        // Size estimate from bitrate when filesize missing
        List<Fmt> est = new ArrayList<>();
        est.add(fmt("x", "mp4", 1280, 720, "avc1", "mp4a", 0, 8000, 128));
        List<Fmt> ec = FormatUtil.cleanFormats(est, 100);
        // 8000 kbps * 100s / 8 = 100,000,000 bytes approx
        isTrue(Math.abs(ec.get(0).fileSize - 100_000_000) < 1_000_000, "size estimate");
        isTrue(ec.get(0).approxSize, "approx flag");

        // ---- Human formatting ----
        eq("1.0 MB", FormatUtil.humanSize(1024 * 1024), "human MB");
        eq("1.00 GB", FormatUtil.humanSize(1024L * 1024 * 1024), "human GB");
        eq("size জানা নেই", FormatUtil.humanSize(0), "human unknown");
        eq("3:20", FormatUtil.humanDuration(200), "duration m:ss");
        eq("1:02:03", FormatUtil.humanDuration(3723), "duration h:mm:ss");

        // ---- Bengali error mapping ----
        isTrue(Errors.friendly("ERROR: [youtube] x: Private video").contains("private"),
                "private error bn");
        isTrue(Errors.friendly("Sign in to confirm you're not a bot").contains("login"),
                "bot/login error bn");
        isTrue(Errors.friendly("ERROR: Unsupported URL: https://example.com")
                .contains("চিনতে পারছে না"), "unsupported bn");
        isTrue(Errors.friendly("Unable to download webpage: timed out")
                .contains("Internet"), "network bn");
        isTrue(Errors.friendly("HTTP Error 403: Forbidden").contains("403"), "403 bn");
        isTrue(Errors.friendly("").contains("আবার চেষ্টা"), "empty error bn");

        // ---- Split-parts updater: reassembly + SHA-256 ----
        byte[] original = new byte[100_003];
        java.util.Random rnd = new java.util.Random(42);
        rnd.nextBytes(original);
        String b64 = java.util.Base64.getMimeEncoder(76,
                "\n".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .encodeToString(original);
        // Split into uneven parts, boundaries mid-quad and mid-line.
        java.util.List<String> partTexts = new java.util.ArrayList<>();
        int[] cuts = {0, 7, 1000, 50001, 99999, b64.length()};
        for (int i = 0; i + 1 < cuts.length; i++)
            partTexts.add(b64.substring(cuts[i], cuts[i + 1]));
        java.io.ByteArrayOutputStream reassembled = new java.io.ByteArrayOutputStream();
        PartsUtil.Decoder decoder = new PartsUtil.Decoder();
        for (String part : partTexts) {
            byte[] bytes = part.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            decoder.feed(bytes, 0, bytes.length, reassembled);
        }
        decoder.finish(reassembled);
        isTrue(java.util.Arrays.equals(original, reassembled.toByteArray()),
                "parts reassembly identical");
        eq((long) original.length, decoder.written(), "parts written count");

        // Padding variants: 1-byte and 2-byte remainders across parts
        for (int len : new int[]{1, 2, 3, 4, 5}) {
            byte[] data = new byte[len];
            rnd.nextBytes(data);
            String enc = java.util.Base64.getEncoder().encodeToString(data);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            PartsUtil.Decoder d = new PartsUtil.Decoder();
            byte[] eb = enc.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            d.feed(eb, 0, 3, out);
            d.feed(eb, 3, eb.length - 3, out);
            d.finish(out);
            isTrue(java.util.Arrays.equals(data, out.toByteArray()),
                    "b64 padding len " + len);
        }

        // SHA-256 known vector + match logic
        eq("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                PartsUtil.sha256Hex("abc".getBytes(
                        java.nio.charset.StandardCharsets.UTF_8)),
                "sha256 abc vector");
        isTrue(PartsUtil.sha256Matches(
                "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD",
                PartsUtil.sha256Hex("abc".getBytes(
                        java.nio.charset.StandardCharsets.UTF_8))),
                "sha256 match case-insensitive");
        isTrue(!PartsUtil.sha256Matches("00",
                PartsUtil.sha256Hex("abc".getBytes(
                        java.nio.charset.StandardCharsets.UTF_8))),
                "sha256 mismatch detected");
        isTrue(PartsUtil.sha256Matches("", "anything"), "sha256 absent = ok");

        // Parts list validation
        isTrue(PartsUtil.isValidParts(java.util.Arrays.asList(
                "https://raw.githubusercontent.com/x/y/main/releases/v1.1/part-001.b64")),
                "valid parts list");
        isTrue(!PartsUtil.isValidParts(new java.util.ArrayList<>()), "empty parts invalid");
        isTrue(!PartsUtil.isValidParts(java.util.Arrays.asList("http://insecure/part.b64")),
                "http part invalid");
        isTrue(!PartsUtil.isValidParts(null), "null parts invalid");
        eq(750L, PartsUtil.estimateDecodedSize(1000), "decoded size estimate");

        // ---- v1.2 retry ladder / format chain / progress parsing ----
        Fmt v720 = fmt("136", "mp4", 1280, 720, "avc1", "none", 0, 0, 0);
        v720.videoOnly = true;
        isTrue(v720.selector().contains("136+bestaudio")
                && v720.selector().contains("bv*[height<=720]"),
                "720p selector has height fallback chain");
        eq("bv*[height<=720]+ba/b[height<=720]/bv*[height<=360]+ba/b",
                RetryPlan.fallbackSelector(720, false, "mp4"), "fallback selector 720");
        eq("bestaudio[ext=m4a]/bestaudio/best",
                RetryPlan.fallbackSelector(0, true, "m4a"), "fallback selector m4a");
        java.util.List<RetryPlan.Attempt> yt = RetryPlan.ladder(
                "https://www.youtube.com/watch?v=x", "136+ba", 720, false, "mp4");
        eq(5, yt.size(), "youtube ladder 5 attempts");
        isTrue(!yt.get(0).aria2, "youtube native downloader first (no aria2 403)");
        eq("default,-web_embedded", yt.get(0).playerClient, "youtube default client");
        eq("tv_samsung", yt.get(1).playerClient, "youtube tv_samsung second");
        isTrue(yt.get(4).aria2, "youtube aria2 last resort");
        java.util.List<RetryPlan.Attempt> fb = RetryPlan.ladder(
                "https://fb.watch/x/", "best", 720, false, "mp4");
        isTrue(fb.get(0).aria2, "non-youtube aria2 turbo first");
        isTrue(RetryPlan.isRefusal("ERROR: HTTP Error 403: Forbidden"), "403 is refusal");
        isTrue(!RetryPlan.isRefusal("network unreachable"), "network not refusal");
        RetryPlan.Progress p1 = RetryPlan.parseLine(
                "[download]  12.3% of   34.00MiB at  303.00KiB/s ETA 01:40");
        isTrue(Math.abs(p1.percent - 12.3f) < 0.01, "yt-dlp percent parsed");
        eq(34L * 1024 * 1024, p1.totalBytes, "yt-dlp total parsed");
        eq(303L * 1024, p1.speedBps, "yt-dlp speed parsed");
        eq(100L, p1.etaSec, "yt-dlp eta parsed");
        isTrue(p1.downloadedBytes > 4_000_000, "yt-dlp downloaded derived");
        RetryPlan.Progress p2 = RetryPlan.parseLine(
                "[#a1b2c3 4.2MiB/34MiB(12%) CN:8 DL:303KiB ETA:1m39s]");
        eq(12f, p2.percent, "aria2 percent parsed");
        eq(303L * 1024, p2.speedBps, "aria2 speed parsed");
        eq(99L, p2.etaSec, "aria2 eta parsed");
        eq(34L * 1024 * 1024, p2.totalBytes, "aria2 total parsed");

        System.out.println(checks + " checks, " + failures + " failures");
        if (failures > 0) System.exit(1);
        System.out.println("ALL TESTS PASSED");
    }
}
