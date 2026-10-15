package com.ccs.pcbcreator;

import static org.junit.Assert.*;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.FrameMetrics;
import android.view.MotionEvent;
import android.view.Window;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.EditorSession;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.Track;
import com.ccs.pcbcreator.ui.BoardCanvas;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Reproducible ART transaction and real-window frame measurements. Timings are observations, never
 * pass/fail thresholds: emulator GPU and host contention differ from physical devices. Correctness
 * and retention remain asserted.
 */
@RunWith(AndroidJUnit4.class)
public final class NativePerformanceTest {
    @Test
    public void measureArtTransactionsAndLargeBoardFrames() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        JSONObject report = new JSONObject();
        report.put("sdk", Build.VERSION.SDK_INT);
        report.put("device", Build.DEVICE);
        report.put("model", Build.MODEL);
        report.put("vm", System.getProperty("java.vm.name"));
        report.put("measurementUtcMillis", System.currentTimeMillis());
        report.put("timingThresholdsAsserted", false);
        JSONArray edits = new JSONArray();
        for (int count : new int[] {100, 1000}) {
            Project project = fixture(count);
            if (count == 1000) {
                Track track = new Track();
                for (int i = 0; i < 10000; i++) track.points.add(new Point(i % 100, i / 100));
                project.tracks.add(track);
            }
            for (boolean noop : new boolean[] {true, false}) {
                EditorSession editor = new EditorSession(project);
                List<Double> samples = new ArrayList<>();
                for (int i = 0; i < 36; i++) {
                    long start = System.nanoTime();
                    editor.edit(
                            "ART measurement",
                            p -> {
                                if (!noop) p.components.get(p.components.size() - 1).x += .01;
                            });
                    if (i >= 6) samples.add((System.nanoTime() - start) / 1e6);
                }
                assertTrue(editor.estimatedRetainedBytes() <= 32L * 1024 * 1024);
                if (noop) assertEquals(0, editor.historySize());
                else assertTrue(editor.historySize() > 0 && editor.historySize() <= 36);
                if (noop) assertFalse(editor.isDirty());
                else assertTrue(editor.canUndo());
                JSONObject measurement = stats(samples);
                measurement.put("components", count);
                measurement.put("trackPoints", count == 1000 ? 10000 : 0);
                measurement.put("noOp", noop);
                measurement.put("retainedEstimateBytes", editor.estimatedRetainedBytes());
                measurement.put("historyStates", editor.historySize());
                edits.put(measurement);
            }
        }
        report.put("transactions", edits);
        List<Double> frames = Collections.synchronizedList(new ArrayList<>());
        List<Double> draws = Collections.synchronizedList(new ArrayList<>());
        HandlerThread worker = new HandlerThread("pcb-frame-measurement");
        worker.start();
        CountDownLatch frameSeen = new CountDownLatch(1);
        Window.OnFrameMetricsAvailableListener listener =
                (window, metric, dropped) -> {
                    if (metric.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 0) return;
                    frames.add(metric.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6);
                    draws.add(metric.getMetric(FrameMetrics.DRAW_DURATION) / 1e6);
                    frameSeen.countDown();
                };
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitWorkspace(scenario);
            scenario.onActivity(
                    activity -> {
                        try {
                            Method load =
                                    MainActivity.class.getDeclaredMethod("load", Project.class);
                            load.setAccessible(true);
                            load.invoke(activity, fixture(1000));
                            Method mode =
                                    MainActivity.class.getDeclaredMethod("mode", boolean.class);
                            mode.setAccessible(true);
                            mode.invoke(activity, false);
                            BoardCanvas canvas = activity.findViewById(R.id.pcb_canvas);
                            canvas.setRatsnest(false);
                            canvas.setTool("pan");
                            canvas.fit();
                            activity.getWindow()
                                    .addOnFrameMetricsAvailableListener(
                                            listener, new Handler(worker.getLooper()));
                        } catch (Exception error) {
                            throw new AssertionError(error);
                        }
                    });
            for (int i = 0; i < 45; i++) {
                final int step = i;
                scenario.onActivity(
                        activity -> {
                            BoardCanvas canvas = activity.findViewById(R.id.pcb_canvas);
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
            assertTrue("Window delivered frame measurements", frameSeen.await(5, TimeUnit.SECONDS));
            scenario.onActivity(
                    activity ->
                            activity.getWindow().removeOnFrameMetricsAvailableListener(listener));
        } finally {
            worker.quitSafely();
            worker.join(2000);
        }
        synchronized (frames) {
            report.put("largeBoardFrameTotal", stats(new ArrayList<>(frames)));
        }
        synchronized (draws) {
            report.put("largeBoardDraw", stats(new ArrayList<>(draws)));
        }
        report.put("frameFixtureComponents", 1000);
        File folder = new File(context.getFilesDir(), "qa");
        assertTrue(folder.isDirectory() || folder.mkdirs());
        try (FileOutputStream stream =
                new FileOutputStream(new File(folder, "native-performance.json"))) {
            stream.write(report.toString(2).getBytes(StandardCharsets.UTF_8));
            stream.getFD().sync();
        }
        System.out.println("PCB_NATIVE_PERFORMANCE " + report.toString());
    }

    private static Project fixture(int count) {
        Project project = Project.blank("ART performance fixture");
        project.boardWidth = 260;
        project.boardHeight = 140;
        for (int i = 0; i < count; i++) {
            Component c = new Component();
            c.id = "art-component-" + i;
            c.libraryId = "resistor_0805";
            c.reference = "R" + (i + 1);
            c.x = c.sx = 5 + (i % 50) * 5;
            c.y = c.sy = 5 + (i / 50) * 5;
            project.components.add(c);
        }
        return project;
    }

    private static JSONObject stats(List<Double> samples) throws Exception {
        assertFalse("Measurement contains samples", samples.isEmpty());
        Collections.sort(samples);
        JSONObject result = new JSONObject();
        result.put("samples", samples.size());
        result.put("medianMs", samples.get(samples.size() / 2));
        result.put(
                "p95Ms",
                samples.get(
                        Math.min(samples.size() - 1, (int) Math.ceil(samples.size() * .95) - 1)));
        result.put("maximumMs", samples.get(samples.size() - 1));
        return result;
    }

    private static void touch(
            BoardCanvas canvas, long down, long time, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0);
        try {
            canvas.onTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static void awaitWorkspace(ActivityScenario<MainActivity> scenario) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] ready = {false};
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(
                    activity -> {
                        try {
                            Field field = MainActivity.class.getDeclaredField("session");
                            field.setAccessible(true);
                            ready[0] = field.get(activity) != null;
                        } catch (Exception error) {
                            throw new AssertionError(error);
                        }
                    });
            if (ready[0]) return;
            SystemClock.sleep(30);
        }
        fail("Workspace did not load");
    }
}
