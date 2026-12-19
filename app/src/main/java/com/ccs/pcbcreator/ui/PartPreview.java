package com.ccs.pcbcreator.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import com.ccs.pcbcreator.R;
import com.ccs.pcbcreator.core.CircuitSimulator;
import com.ccs.pcbcreator.core.Pad;
import com.ccs.pcbcreator.core.Part;

/** Top view in local millimetres. Package details are illustrative, copper comes from Part. */
@android.annotation.SuppressLint("ViewConstructor") // Bound by the browser, never inflated.
final class PartPreview extends View {
    private static final int GOLD = 0xffffc56c,
            METAL = 0xffc5d5df,
            BLACK = 0xff202630,
            PLASTIC = 0xff495563,
            WHITE = 0xffedf4ee,
            DARK = 0xff0d171c;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private Part part;
    private PartSection section;
    private float w, h, unit;
    private final boolean footprint;
    private boolean through;
    private static final int[] BAND = {
        BLACK,
        0xff78411f,
        0xffd42b32,
        0xffed7822,
        0xffffd83d,
        0xff218c4b,
        0xff2764c8,
        0xff893bc4,
        0xff777777,
        WHITE
    };
    private String resistorCode;
    private int ledColor;

    private static String resistorCode(String value) {
        try {
            double ohms = CircuitSimulator.parseValue(value);
            int power = (int) Math.floor(Math.log10(ohms)) - 1;
            if (power < 0 || power > 9) return "";
            double digits = ohms / Math.pow(10, power);
            if (Math.abs(Math.rint(digits) - digits) > 1e-6) return "";
            return Integer.toString((int) Math.round(digits) * 10 + power);
        } catch (IllegalArgumentException unknown) {
            return "";
        }
    }

    PartPreview(Context c, boolean footprint) {
        super(c);
        this.footprint = footprint;
        setBackground(Ui.shape(c, c.getColor(R.color.container), 14));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void bind(Part part, String value) {
        this.part = part;
        section = PartSection.of(part);
        if (section == PartSection.RESISTORS) resistorCode = resistorCode(value);
        if (section == PartSection.LED) {
            switch (value.toLowerCase(java.util.Locale.ROOT)) {
                case "green":
                case "зелений":
                    ledColor = 0xff42d890;
                    break;
                case "blue":
                case "синій":
                    ledColor = 0xff409aff;
                    break;
                case "yellow":
                case "жовтий":
                    ledColor = 0xffffd649;
                    break;
                case "white":
                case "білий":
                    ledColor = WHITE;
                    break;
                default:
                    ledColor = 0xfffc524c;
            }
        }
        w = (float) part.width;
        h = (float) part.height;
        unit = Math.min(w, h);
        bounds.set(-w / 2, -h / 2, w / 2, h / 2);
        through = false;
        for (Pad pad : part.pads) {
            through |= pad.drill > 0;
            bounds.union(
                    (float) (pad.x - pad.width / 2), (float) (pad.y - pad.height / 2),
                    (float) (pad.x + pad.width / 2), (float) (pad.y + pad.height / 2));
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (part == null) return;
        float scale = .8f * Math.min(getWidth() / bounds.width(), getHeight() / bounds.height());
        c.save();
        c.translate(getWidth() / 2f, getHeight() / 2f);
        c.scale(scale, scale);
        c.translate(-bounds.centerX(), -bounds.centerY());
        if (footprint || section == PartSection.CUSTOM) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f / scale, Math.min(w, h) * .018f));
            paint.setColor(getContext().getColor(R.color.primary));
            c.drawRect(-w / 2, -h / 2, w / 2, h / 2, paint);
            paint.setStyle(Paint.Style.FILL);
            for (Pad pad : part.pads) land(c, pad, scale);
        } else {
            drawBody(c);
        }
        c.restore();
    }

    private void land(Canvas c, Pad pad, float scale) {
        float x = (float) pad.x,
                y = (float) pad.y,
                a = (float) pad.width / 2,
                b = (float) pad.height / 2;
        float r = pad.round ? Math.min(a, b) : 0;
        paint.setColor(0xff87531d);
        c.drawRoundRect(x - a, y - b, x + a, y + b, r, r, paint);
        float edge = Math.min(.75f / scale, Math.min(a, b) * .15f);
        paint.setColor(GOLD);
        c.drawRoundRect(x - a + edge, y - b + edge, x + a - edge, y + b - edge, r, r, paint);
        if (pad.drill > 0) dot(c, x, y, (float) pad.drill / 2, DARK);
        if (footprint) {
            if ((section == PartSection.LOGIC
                            || section == PartSection.IC
                            || section == PartSection.MCU)
                    && part.pins.size() > 4) {
                float size = Math.min(through ? 1.8f : .98f, w * .24f);
                if (size * scale >= Ui.dp(getContext(), 6)) {
                    label(
                            c,
                            pad.number,
                            Math.copySign(w * .24f, x),
                            y,
                            w * .38f,
                            size,
                            getContext().getColor(R.color.on_surface));
                }
                return;
            }
            float size =
                    Math.min(
                                    (pad.drill > 0 ? (float) pad.drill : 2 * b),
                                    2 * a / Math.max(1, pad.number.length() * .7f))
                            * .72f;
            if (size * scale >= Ui.dp(getContext(), 7)) {
                label(c, pad.number, x, y, a * 1.6f, size, pad.drill > 0 ? WHITE : BLACK);
            }
        }
    }

    private void dot(Canvas c, float x, float y, float r, int color) {
        paint.setColor(color);
        c.drawCircle(x, y, r, paint);
    }

    private void box(
            Canvas c, float x, float y, float width, float height, float radius, int color) {
        paint.setColor(color);
        c.drawRoundRect(
                x - width / 2,
                y - height / 2,
                x + width / 2,
                y + height / 2,
                radius,
                radius,
                paint);
    }

    private void body(Canvas c, int color) {
        box(c, 0, 0, w, h, unit * .1f, BLACK);
        box(c, 0, -unit * .035f, w - unit * .06f, h - unit * .12f, unit * .08f, color);
    }

    private void drawBody(Canvas c) {
        // Leads sit behind the package, at the actual pad centres.
        for (Pad pad : part.pads) {
            float x = (float) pad.x, y = (float) pad.y;
            if (Math.abs(x) > w * .4) {
                float end = Math.copySign(w * .37f, x);
                float thickness = (float) Math.min(pad.height * .75, unit * .29);
                box(
                        c,
                        (x + end) / 2,
                        y,
                        Math.abs(x - end) + (float) pad.width * .55f,
                        thickness,
                        .06f,
                        METAL);
            }
        }
        switch (section) {
            case RESISTORS:
                if (through) {
                    box(c, 0, 0, w, h, h * .36f, 0xffdfbd88);
                    for (int i = 0; i < resistorCode.length(); i++)
                        box(
                                c,
                                w * (-.26f + i * .22f),
                                0,
                                w * .085f,
                                h * .98f,
                                .02f,
                                BAND[resistorCode.charAt(i) - '0']);
                    break;
                }
                chip(c, BLACK);
                mark(c, resistorCode, w * .53f, h * .55f);
                break;
            case CAPACITORS:
                if (part.id.contains("electrolytic")) {
                    dot(c, 0, 0, unit * .5f, 0xff366c9c);
                    dot(c, 0, 0, unit * .38f, METAL);
                    box(c, 0, 0, w * .52f, h * .035f, 0, PLASTIC);
                    box(c, 0, 0, w * .035f, h * .52f, 0, PLASTIC);
                    box(c, .426f * w, 0, w * .09f, h * .33f, .03f, WHITE);
                } else if (through) body(c, part.id.contains("film") ? 0xffdb5b3a : 0xffe69b39);
                else chip(c, 0xffcc9157);
                break;
            case LED:
                if (through) {
                    dot(c, 0, 0, unit * .5f, DARK);
                    dot(c, 0, 0, unit * .39f, ledColor);
                    dot(c, -unit * .12f, -unit * .14f, unit * .1f, WHITE);
                } else {
                    chip(c, WHITE);
                    dot(c, 0, 0, unit * .29f, ledColor);
                    box(c, -w * .25f, 0, w * .08f, h * .8f, 0, 0xff1a7754);
                }
                break;
            case DIODES:
                body(c, part.id.endsWith("do35") ? 0xffcc6127 : PLASTIC);
                box(c, -w * .28f, 0, w * .12f, h * .96f, 0, WHITE);
                break;
            case FUSES:
                chip(c, 0xff74ba84);
                break;
            case INDUCTORS:
                chip(c, 0xff59667a);
                for (int i = -1; i <= 1; i++)
                    box(c, i * w * .15f, 0, w * .06f, h * .7f, .02f, 0xffe58b53);
                break;
            case SWITCHES:
                body(c, METAL);
                dot(c, 0, 0, unit * .32f, BLACK);
                dot(c, 0, 0, unit * .24f, PLASTIC);
                break;
            case CRYSTALS:
                box(c, 0, 0, w, h, unit * .45f, 0xff748c99);
                box(c, 0, 0, w * .91f, h * .83f, unit * .4f, METAL);
                break;
            case HEADERS:
            case TERMINALS:
                boolean terminal = section == PartSection.TERMINALS;
                body(c, terminal ? 0xff297eba : PLASTIC);
                for (Pad pad : part.pads) {
                    float x = (float) pad.x, y = (float) pad.y;
                    if (terminal) {
                        dot(c, x, y, 1.8f, BLACK);
                        dot(c, x, y, 1.52f, METAL);
                        box(c, x, y, 2.7f, .4f, 0, PLASTIC);
                    } else {
                        box(c, x, y, 2.25f, 2.25f, .36f, BLACK);
                        box(c, x, y, .86f, .86f, .05f, GOLD);
                    }
                }
                break;
            case MODULES:
                body(c, 0xff287da9);
                for (Pad pad : part.pads) {
                    dot(c, (float) pad.x, (float) pad.y, .87f, GOLD);
                    dot(c, (float) pad.x, (float) pad.y, .47f, BLACK);
                }
                box(c, 0, -h * .4f, 8, 8, .6f, METAL);
                c.save();
                c.rotate(45);
                box(c, 0, 0, 8, 8, .4f, BLACK);
                c.restore();
                box(c, 0, h * .3f, 5, 4, .4f, PLASTIC);
                break;
            case TRANSISTORS:
            case REGULATORS:
                if (part.id.endsWith("to220")) {
                    body(c, PLASTIC);
                    box(c, 0, -h * .4f, w, h * .2f, 0, METAL);
                } else if (through) {
                    paint.setColor(PLASTIC);
                    c.drawArc(-w / 2, -h / 2, w / 2, h * .85f, 156, 228, false, paint);
                } else body(c, PLASTIC);
                break;
            default:
                body(c, PLASTIC);
                dot(c, -w * .29f, -h * .32f, unit * .085f, WHITE);
                if (through) dot(c, 0, -h * .47f, unit * .12f, DARK);
                c.save();
                c.rotate(-90);
                mark(c, part.defaultValue, h * .55f, w * .32f);
                c.restore();
        }
    }

    private void mark(Canvas c, String text, float width, float height) {
        label(c, text, 0, 0, width, height, WHITE);
    }

    private void label(
            Canvas c, String text, float x, float y, float width, float height, int color) {
        if (text.isEmpty()) return;
        // Android rounds glyph advances for subpixel font sizes. Measure in pixels first.
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(64);
        paint.setColor(color);
        float factor = Math.min(height / 64, width / paint.measureText(text));
        c.save();
        c.translate(x, y);
        c.scale(factor, factor);
        c.drawText(text, 0, 21, paint);
        c.restore();
    }

    private void chip(Canvas c, int color) {
        box(c, 0, 0, w, h, unit * .09f, METAL);
        box(c, 0, 0, w * .64f, h, unit * .03f, color);
    }
}
