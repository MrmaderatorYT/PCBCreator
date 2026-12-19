package com.ccs.pcbcreator.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import com.ccs.pcbcreator.R;

/** Native Material 3 controls. Resolve the palette from the view's current configuration. */
public final class Ui {
    public static final int TEXT = R.color.on_surface, MUTED = R.color.on_surface_variant;
    // The physical board and oscilloscope use a fixed dark background in both themes.
    public static final int BACKGROUND = 0xff0e1622;
    private static final int[] SELECTED = {android.R.attr.state_selected};
    private static final int[] DISABLED = {-android.R.attr.state_enabled};
    private static final int[] DEFAULT = {};
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private Ui() {}

    public static int dp(Context c, float n) {
        return Math.round(n * c.getResources().getDisplayMetrics().density);
    }

    public static TextView text(Context c, String s, int size, int colorRes) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(c.getColor(colorRes));
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        return v;
    }

    public static GradientDrawable shape(Context c, int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radius));
        return d;
    }

    private static ColorStateList colors(Context c, int normal, int selected) {
        int disabled = (c.getColor(TEXT) & 0xffffff) | 0x61000000;
        return new ColorStateList(
                new int[][] {DISABLED, SELECTED, DEFAULT},
                new int[] {disabled, c.getColor(selected), c.getColor(normal)});
    }

    private static Drawable ripple(Context c, Drawable content, int radius) {
        int ink = (c.getColor(TEXT) & 0xffffff) | 0x30000000;
        return new RippleDrawable(
                ColorStateList.valueOf(ink), content, shape(c, Color.WHITE, radius));
    }

    public static Drawable icon(Context c, int resource, int size, ColorStateList tint) {
        Drawable d = c.getDrawable(resource).mutate();
        d.setTintList(tint);
        d.setBounds(0, 0, dp(c, size), dp(c, size));
        return d;
    }

    public static void leadingIcon(TextView v, int resource, int size) {
        Context c = v.getContext();
        v.setCompoundDrawablesRelative(
                icon(c, resource, size, v.getTextColors()), null, null, null);
        v.setCompoundDrawablePadding(dp(c, 8));
    }

    private static void action(View view, String label, Runnable run) {
        view.setContentDescription(label);
        view.setOnClickListener(v -> run.run());
        int target = dp(view.getContext(), 48);
        view.setMinimumHeight(target);
        view.setMinimumWidth(target);
    }

    public static ImageButton iconButton(Context c, String label, int resource, Runnable run) {
        ImageButton b = new ImageButton(c);
        action(b, label, run);
        b.setBackground(ripple(c, null, 24));
        b.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
        b.setImageResource(resource);
        b.setImageTintList(colors(c, TEXT, R.color.primary));
        if (Build.VERSION.SDK_INT >= 26) b.setTooltipText(label);
        return b;
    }

    public static void fillIcon(ImageButton b) {
        Context c = b.getContext();
        b.setBackground(ripple(c, shape(c, c.getColor(R.color.primary), 24), 24));
        b.setImageTintList(ColorStateList.valueOf(c.getColor(R.color.on_primary)));
    }

    public enum Style {
        TEXT,
        TONAL,
        FILLED,
        SEGMENT
    }

    public static Button button(Context c, String label, Runnable run) {
        return button(c, label, 0, Style.TONAL, run);
    }

    public static Button button(Context c, String label, int image, Style style, Runnable run) {
        Button b = new Button(c);
        action(b, label, run);
        b.setText(label);
        b.setTextSize(14);
        b.setTypeface(MEDIUM);
        b.setAllCaps(false);
        b.setLetterSpacing(0);
        b.setMinWidth(dp(c, 48));
        b.setMinHeight(dp(c, 48));
        b.setStateListAnimator(null);
        b.setElevation(0);
        boolean filled = style == Style.FILLED;
        int inset = dp(c, filled ? 18 : 12);
        b.setPadding(inset, dp(c, 4), inset, dp(c, 4));
        int surface =
                filled
                        ? c.getColor(R.color.primary)
                        : style == Style.TONAL ? c.getColor(R.color.container) : Color.TRANSPARENT;
        StateListDrawable background = new StateListDrawable();
        background.addState(SELECTED, shape(c, c.getColor(R.color.primary_container), 24));
        background.addState(DEFAULT, shape(c, surface, 24));
        b.setBackground(ripple(c, background, 24));
        b.setTextColor(
                colors(
                        c,
                        filled ? R.color.on_primary : style == Style.SEGMENT ? MUTED : TEXT,
                        R.color.on_primary_container));
        if (image != 0) leadingIcon(b, image, 20);
        return b;
    }

    /** The indicator is behind the icon only. The whole labelled cell is a touch target. */
    public static Button tool(Context c, String label, int image, Runnable run) {
        Button b = button(c, label, 0, Style.TEXT, run);
        b.setTextSize(12);
        b.setPadding(dp(c, 3), dp(c, 6), dp(c, 3), dp(c, 6));
        b.setBackground(ripple(c, null, 16));
        b.setTextColor(colors(c, MUTED, TEXT));
        StateListDrawable indicator = new StateListDrawable();
        indicator.addState(SELECTED, shape(c, c.getColor(R.color.primary_container), 16));
        indicator.addState(DEFAULT, shape(c, Color.TRANSPARENT, 16));
        Drawable glyph = icon(c, image, 24, colors(c, MUTED, R.color.on_primary_container));
        LayerDrawable tile = new LayerDrawable(new Drawable[] {indicator, glyph});
        tile.setLayerGravity(1, Gravity.CENTER);
        tile.setBounds(0, 0, dp(c, 56), dp(c, 32));
        b.setCompoundDrawablesRelative(null, tile, null, null);
        b.setCompoundDrawablePadding(dp(c, 3));
        return b;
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

    private static Drawable outline(Context c, boolean focused) {
        GradientDrawable d = shape(c, Color.TRANSPARENT, 8);
        d.setStroke(
                dp(c, focused ? 2 : 1), c.getColor(focused ? R.color.primary : R.color.outline));
        // Leave breathing room even in forms that add fields without layout parameters.
        return new android.graphics.drawable.InsetDrawable(
                d, dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
    }

    public static EditText input(Context c, String value, String hint) {
        EditText e = new EditText(c);
        e.setText(value);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(16);
        e.setTextColor(c.getColor(TEXT));
        e.setHintTextColor(c.getColor(MUTED));
        e.setMinHeight(dp(c, 56));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused}, outline(c, true));
        background.addState(DEFAULT, outline(c, false));
        e.setBackground(background);
        e.setPadding(dp(c, 20), dp(c, 10), dp(c, 20), dp(c, 10));
        return e;
    }
}
