package com.ccs.pcbcreator;

import static org.junit.Assert.*;

import android.content.Context;
import android.os.*;
import android.view.*;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.data.ProjectStore;
import com.ccs.pcbcreator.ui.BoardCanvas;

import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Records every frame phase, with startup/warmup and positively settled input kept separate. */
@RunWith(AndroidJUnit4.class)
public final class NativeFrameProfileTest {
    private static final String[] NAMES = {
        "unknownDelay",
        "input",
        "animation",
        "layoutMeasure",
        "draw",
        "sync",
        "commandIssue",
        "swapBuffers",
        "total"
    };
    private static final int[] IDS = {
        FrameMetrics.UNKNOWN_DELAY_DURATION,
        FrameMetrics.INPUT_HANDLING_DURATION,
        FrameMetrics.ANIMATION_DURATION,
        FrameMetrics.LAYOUT_MEASURE_DURATION,
        FrameMetrics.DRAW_DURATION,
        FrameMetrics.SYNC_DURATION,
        FrameMetrics.COMMAND_ISSUE_DURATION,
        FrameMetrics.SWAP_BUFFERS_DURATION,
        FrameMetrics.TOTAL_DURATION
    };
    private volatile String phase = "startup";
    private final List<JSONObject> frames = Collections.synchronizedList(new ArrayList<>());

    @Test
    public void profileStartupAndSettledThousandComponentPanning() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        HandlerThread collector = new HandlerThread("pcb-frame-phase-profiler");
        collector.start();
        CountDownLatch observed = new CountDownLatch(1);
        Window.OnFrameMetricsAvailableListener listener =
                (window, metrics, dropped) -> {
                    try {
                        JSONObject row = new JSONObject();
                        row.put("phase", phase);
                        row.put("elapsedRealtimeNanos", SystemClock.elapsedRealtimeNanos());
                        row.put("droppedCallbacks", dropped);
                        row.put("firstDraw", metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME));
                        for (int i = 0; i < IDS.length; i++)
                            row.put(NAMES[i] + "Nanos", metrics.getMetric(IDS[i]));
                        frames.add(row);
                        observed.countDown();
                    } catch (JSONException error) {
                        throw new AssertionError(error);
                    }
                };
        boolean[] savedMarker = {false};
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            await(scenario, false, savedMarker);
            scenario.onActivity(
                    activity -> {
                        activity.getWindow()
                                .addOnFrameMetricsAvailableListener(
                                        listener, new Handler(collector.getLooper()));
                        invoke(activity, "load", new Class<?>[] {Project.class}, fixture());
                        invoke(activity, "mode", new Class<?>[] {boolean.class}, false);
                        BoardCanvas canvas = field(activity, "canvas", BoardCanvas.class);
                        canvas.setRatsnest(false);
                        canvas.setTool("pan");
                        canvas.fit();
                    });
            await(scenario, true, savedMarker);
            assertTrue(
                    "Actual local-save marker and completed private write observed",
                    savedMarker[0]);
            phase = "warmup";
            pan(scenario, 16);
            phase = "settled";
            pan(scenario, 60);
            assertTrue("Window produced actual frame metrics", observed.await(5, TimeUnit.SECONDS));
            scenario.onActivity(
                    activity ->
                            activity.getWindow().removeOnFrameMetricsAvailableListener(listener));
        } finally {
            collector.quitSafely();
            collector.join(2000);
        }
        JSONArray raw = new JSONArray();
        synchronized (frames) {
            for (JSONObject row : frames) raw.put(row);
        }
        int settled = 0;
        for (int i = 0; i < raw.length(); i++)
            if (raw.getJSONObject(i).getString("phase").equals("settled")) settled++;
        assertTrue("At least 30 positively settled frames", settled >= 30);
        JSONObject report = new JSONObject();
        report.put("sdk", Build.VERSION.SDK_INT);
        report.put("device", Build.DEVICE);
        report.put("model", Build.MODEL);
        report.put("components", 1000);
        report.put("steadyGestures", 60);
        report.put("savedMarkerObserved", savedMarker[0]);
        report.put("timingThresholdsAsserted", false);
        report.put("frames", raw);
        report.put(
                "scope",
                "Debug actual window phases, including startup and all captured first-draw frames;"
                    + " not startup/energy certification");
        File folder = new File(context.getExternalFilesDir(null), "pcbcreator-frame-profile");
        assertTrue(folder.isDirectory() || folder.mkdirs());
        try (FileOutputStream stream =
                new FileOutputStream(new File(folder, "native-frame-profile.json"))) {
            stream.write(report.toString(2).getBytes(StandardCharsets.UTF_8));
            stream.getFD().sync();
        }
        System.out.println("PCB_FRAME_PROFILE frames=" + raw.length() + " settled=" + settled);
    }

    private static void await(
            ActivityScenario<MainActivity> scenario, boolean afterSave, boolean[] marker)
            throws Exception {
        long deadline = SystemClock.uptimeMillis() + 20000;
        boolean[] ready = {false};
        do {
            scenario.onActivity(
                    activity -> {
                        EditorSession session = field(activity, "session", EditorSession.class);
                        BoardCanvas canvas = field(activity, "canvas", BoardCanvas.class);
                        if (session == null
                                || !activity.hasWindowFocus()
                                || canvas.getWidth() == 0
                                || canvas.getHeight() == 0) return;
                        if (!afterSave) {
                            ready[0] = true;
                            return;
                        }
                        ProjectStore storage = field(activity, "storage", ProjectStore.class);
                        Future<?> fill = field(activity, "fillTask", Future.class);
                        Future<?> calculation = field(activity, "calculationTask", Future.class);
                        String text = field(activity, "hint", TextView.class).getText().toString();
                        marker[0] =
                                text.startsWith("Saved locally")
                                        || text.startsWith("Збережено локально");
                        ready[0] =
                                marker[0]
                                        && storage != null
                                        && storage.retainedRequests() == 0
                                        && !session.isDirty()
                                        && (fill == null || fill.isDone())
                                        && (calculation == null || calculation.isDone());
                    });
            if (ready[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Actual settled workspace was not observed");
    }

    private static void pan(ActivityScenario<MainActivity> scenario, int steps) {
        for (int i = 0; i < steps; i++) {
            final int step = i;
            scenario.onActivity(
                    activity -> {
                        BoardCanvas canvas = field(activity, "canvas", BoardCanvas.class);
                        long now = SystemClock.uptimeMillis();
                        float x = canvas.getWidth() * .4f, y = canvas.getHeight() * .4f;
                        touch(canvas, now, now, MotionEvent.ACTION_DOWN, x, y);
                        touch(
                                canvas,
                                now,
                                now + 8,
                                MotionEvent.ACTION_MOVE,
                                x + (step % 2 == 0 ? 12 : -12),
                                y + 3);
                        touch(
                                canvas,
                                now,
                                now + 16,
                                MotionEvent.ACTION_UP,
                                x + (step % 2 == 0 ? 12 : -12),
                                y + 3);
                    });
            SystemClock.sleep(32);
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private static void touch(
            BoardCanvas canvas, long down, long now, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, now, action, x, y, 0);
        try {
            canvas.onTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static Project fixture() {
        Project project = Project.blank("Frame profile fixture");
        project.boardWidth = 260;
        project.boardHeight = 140;
        for (int i = 0; i < 1000; i++) {
            Component c = new Component();
            c.id = "frame-" + i;
            c.libraryId = "resistor_0805";
            c.reference = "R" + (i + 1);
            c.x = c.sx = 5 + (i % 50) * 5;
            c.y = c.sy = 5 + (i / 50) * 5;
            project.components.add(c);
        }
        return project;
    }

    private static <T> T field(Object value, String name, Class<T> type) {
        try {
            Field f = value.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return type.cast(f.get(value));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void invoke(Object value, String name, Class<?>[] types, Object argument) {
        try {
            Method method = value.getClass().getDeclaredMethod(name, types);
            method.setAccessible(true);
            method.invoke(value, argument);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
