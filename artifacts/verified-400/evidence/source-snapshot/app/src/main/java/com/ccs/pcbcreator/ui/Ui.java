package com.ccs.pcbcreator.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.*;

/** Small native view factory; shared sizes and contrast keep phone/tablet controls consistent. */
public final class Ui {
    public static final int BACKGROUND = Color.rgb(14, 22, 34),
            PANEL = Color.rgb(24, 36, 51),
            TEXT = Color.rgb(225, 234, 245),
            MUTED = Color.rgb(151, 171, 192),
            ACCENT = Color.rgb(64, 214, 181);

    private Ui() {}

    public static int dp(Context c, float n) {
        return Math.round(n * c.getResources().getDisplayMetrics().density);
    }

    public static TextView text(Context c, String s, int size, int color) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        return v;
    }

    public static Button button(Context c, String s, Runnable action) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setMinWidth(dp(c, 48));
        b.setMinimumWidth(dp(c, 48));
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        b.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        b.setBackground(background(PANEL));
        b.setContentDescription(s);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    public static GradientDrawable background(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(8);
        return d;
    }

    public static LinearLayout column(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    public static LinearLayout row(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    public static EditText input(Context c, String value, String hint) {
        EditText e = new EditText(c);
        e.setText(value);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        return e;
    }

    public static void addButton(LinearLayout row, String label, Runnable runnable) {
        Button b = button(row.getContext(), label, runnable);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(row.getContext(), 48));
        p.setMargins(
                dp(row.getContext(), 2),
                dp(row.getContext(), 2),
                dp(row.getContext(), 2),
                dp(row.getContext(), 2));
        row.addView(b, p);
    }
}
