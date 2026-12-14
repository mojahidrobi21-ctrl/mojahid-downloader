package com.mojahid.downloader;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared colors + small view builders (MainActivity + PopupActivity). */
final class Ui {
    private Ui() {}

    static final int BG = Color.parseColor("#0b1020");
    static final int CARD = Color.parseColor("#161d33");
    static final int CARD2 = Color.parseColor("#1e2745");
    static final int TEXT = Color.WHITE;
    static final int MUTED = Color.parseColor("#b8c0d8");
    static final int VIOLET = Color.parseColor("#7c3aed");
    static final int CYAN = Color.parseColor("#06b6d4");
    static final int LIME = Color.parseColor("#a3e635");
    static final int RED = Color.parseColor("#f87171");
    static final int SKY = Color.parseColor("#7dd3fc");

    static int dp(Context ctx, int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density);
    }

    static TextView tv(Context ctx, String text, int sp, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static Button btn(Context ctx, String text, int bgColor, int textColor) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(14);
        b.setAllCaps(false);
        if (bgColor != Color.TRANSPARENT) b.setBackground(rounded(ctx, bgColor, 14));
        b.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        return b;
    }

    static GradientDrawable rounded(Context ctx, int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(ctx, radiusDp));
        return d;
    }

    static GradientDrawable roundedStroke(Context ctx, int color, int radiusDp,
                                          int strokeColor, int strokeDp) {
        GradientDrawable d = rounded(ctx, color, radiusDp);
        d.setStroke(dp(ctx, strokeDp), strokeColor);
        return d;
    }

    /** Premium glass sheet: violet → deep blue → teal, 28dp corners, sky border. */
    static GradientDrawable sheetBackground(Context ctx) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#1e1b4b"),
                        Color.parseColor("#082f49"),
                        Color.parseColor("#064e3b")});
        d.setCornerRadius(dp(ctx, 28));
        d.setStroke(dp(ctx, 1), Color.parseColor("#38bdf8"));
        return d;
    }

    static GradientDrawable gradient(Context ctx, int[] colors, int radiusDp) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors);
        d.setCornerRadius(dp(ctx, radiusDp));
        return d;
    }

    static LinearLayout column(Context ctx) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
}
