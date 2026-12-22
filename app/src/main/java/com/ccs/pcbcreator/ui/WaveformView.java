package com.ccs.pcbcreator.ui;

import android.content.Context;
import android.graphics.*;
import android.view.View;

import com.ccs.pcbcreator.core.SimulationResult;

import java.util.*;

/** Reusable native plot for bounded simulator traces; axes are seconds and volts. */
public final class WaveformView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final SimulationResult result;
    private final String node;
    private final double minimum, maximum, lastTime;

    public WaveformView(Context context, SimulationResult result, String node) {
        super(context);
        this.result = result;
        this.node = node;
        List<Double> values = result.traces.get(node);
        double min = 0, max = 0;
        for (double v : values) {
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        double padding = Math.max(.1, (max - min) * .1);
        minimum = min - padding;
        maximum = max + padding;
        lastTime = result.times.get(result.times.size() - 1);
        setContentDescription(
                "Voltage trace for "
                        + node
                        + ", "
                        + result.times.size()
                        + " samples, "
                        + lastTime
                        + " seconds");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Ui.BACKGROUND);
        float left = Ui.dp(getContext(), 58),
                right = getWidth() - Ui.dp(getContext(), 16),
                top = Ui.dp(getContext(), 20),
                bottom = getHeight() - Ui.dp(getContext(), 38);
        if (right <= left || bottom <= top) return;
        paint.setTextSize(Ui.dp(getContext(), 11));
        paint.setStrokeWidth(1);
        paint.setStyle(Paint.Style.STROKE);
        for (int i = 0; i <= 4; i++) {
            float y = top + (bottom - top) * i / 4;
            paint.setColor(0xff37484c);
            canvas.drawLine(left, y, right, y, paint);
            paint.setColor(0xffb7c9c9);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawText(
                    String.format(
                            Locale.getDefault(), "%.2f", maximum - (maximum - minimum) * i / 4),
                    Ui.dp(getContext(), 4),
                    y + 4,
                    paint);
            paint.setStyle(Paint.Style.STROKE);
        }
        paint.setColor(0xffb7c9c9);
        canvas.drawLine(left, top, left, bottom, paint);
        canvas.drawLine(left, bottom, right, bottom, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawText("0 s", left, bottom + Ui.dp(getContext(), 23), paint);
        String end = String.format(Locale.getDefault(), "%.5g s", lastTime);
        canvas.drawText(
                end, right - paint.measureText(end), bottom + Ui.dp(getContext(), 23), paint);
        canvas.drawText(node + " (V)", left, Ui.dp(getContext(), 14), paint);
        List<Double> values = result.traces.get(node);
        path.reset();
        for (int i = 0; i < values.size(); i++) {
            float x = left + (float) (result.times.get(i) / lastTime) * (right - left),
                    y =
                            bottom
                                    - (float) ((values.get(i) - minimum) / (maximum - minimum))
                                            * (bottom - top);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0xff71dfc4);
        paint.setStrokeWidth(Ui.dp(getContext(), 2));
        canvas.drawPath(path, paint);
    }
}
