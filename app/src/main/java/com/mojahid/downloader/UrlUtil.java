package com.mojahid.downloader;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure helpers for pulling a link out of shared text. Unit-tested. */
public final class UrlUtil {
    private UrlUtil() {}

    private static final Pattern URL_PATTERN = Pattern.compile(
            "(https?://[^\\s<>\"'\\[\\]{}|\\\\^`]+)", Pattern.CASE_INSENSITIVE);

    // Bare links without scheme, e.g. "youtu.be/abc" or "www.tiktok.com/@x/video/1"
    private static final Pattern BARE_PATTERN = Pattern.compile(
            "((?:www\\.)?(?:youtube\\.com|youtu\\.be|facebook\\.com|fb\\.watch|"
                    + "tiktok\\.com|instagram\\.com|t\\.me|telegram\\.me|x\\.com|twitter\\.com|"
                    + "pinterest\\.[a-z.]+|reddit\\.com|dailymotion\\.com|vimeo\\.com|"
                    + "soundcloud\\.com)/[^\\s<>\"'\\[\\]{}|\\\\^`]+)",
            Pattern.CASE_INSENSITIVE);

    /** Returns the first http(s) URL in the text, or null if there is none. */
    public static String extractFirstUrl(String text) {
        if (text == null) return null;
        Matcher m = URL_PATTERN.matcher(text);
        if (m.find()) return trimTrailing(m.group(1));
        Matcher b = BARE_PATTERN.matcher(text);
        if (b.find()) return "https://" + trimTrailing(b.group(1));
        return null;
    }

    private static String trimTrailing(String url) {
        // Shared text often ends the URL with sentence punctuation or a bracket.
        while (!url.isEmpty()) {
            char c = url.charAt(url.length() - 1);
            if (".,;:!?)]}>\"'।".indexOf(c) >= 0) {
                // Keep a closing bracket if it is balanced inside the URL.
                if ((c == ')' && count(url, '(') >= count(url, ')'))
                        || (c == ']' && count(url, '[') >= count(url, ']'))) break;
                url = url.substring(0, url.length() - 1);
            } else break;
        }
        return url;
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }

    public static boolean looksLikeUrl(String text) {
        return extractFirstUrl(text) != null;
    }

    /** Friendly platform name for display, e.g. "YouTube". */
    public static String platformName(String url) {
        if (url == null) return "Link";
        String u = url.toLowerCase();
        if (u.contains("youtube.com") || u.contains("youtu.be")) return "YouTube";
        if (u.contains("facebook.com") || u.contains("fb.watch") || u.contains("fb.com"))
            return "Facebook";
        if (u.contains("tiktok.com")) return "TikTok";
        if (u.contains("instagram.com")) return "Instagram";
        if (u.contains("t.me/") || u.contains("telegram.")) return "Telegram";
        if (u.contains("x.com/") || u.contains("twitter.com")) return "X (Twitter)";
        if (u.contains("pinterest.")) return "Pinterest";
        if (u.contains("reddit.com")) return "Reddit";
        if (u.contains("dailymotion.com")) return "Dailymotion";
        if (u.contains("vimeo.com")) return "Vimeo";
        if (u.contains("soundcloud.com")) return "SoundCloud";
        if (u.contains("whatsapp.com")) return "WhatsApp";
        return "Website";
    }
}
