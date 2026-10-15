package com.ccs.pcbcreator.releaseqa;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;

import static org.hamcrest.CoreMatchers.*;
import static org.junit.Assert.*;

import android.app.Activity;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.ListView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.hamcrest.Matcher;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Staged process-death probe against an exact minified APK. The host intentionally terminates each
 * seed process after a positive READY record. A terminated seed is not a passing JUnit test. Public
 * native views certify the document; Android framework storage reads separately certify
 * prepared-export metadata and spool bytes. No target classes or private fields are referenced.
 */
@RunWith(AndroidJUnit4.class)
public final class NativeProcessDeathProbe {
    private static final String PACKAGE = "com.ccs.pcbcreator";
    private static final long WAIT_MS = 15000;
    private ActivityScenario<Activity> scenario;
    private boolean ukrainian;
    private Context context;
    private File evidence;
    private String nonce, phase, name;

    @Test
    public void hostControlledPhase() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        nonce = args.getString("probe_nonce", "");
        phase = args.getString("probe_phase", "");
        assertTrue("An explicit unique fixture nonce is required", nonce.matches("[a-f0-9]{16}"));
        assertTrue(phase.matches("(?:saved|export)-(?:seed|verify)"));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals(PACKAGE, context.getPackageName());
        assertEquals(0, context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE);
        String expected = args.getString("expected_release_sha256", "");
        assertTrue(expected.matches("[a-f0-9]{64}"));
        assertEquals(expected, sha(readBytes(new File(context.getApplicationInfo().sourceDir))));
        name = "Process death " + nonce;
        evidence = new File(context.getExternalFilesDir(null), "process-death-" + nonce);
        assertTrue(evidence.isDirectory() || evidence.mkdirs());
        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(PACKAGE);
            assertNotNull(launch);
            launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            scenario = ActivityScenario.launch(launch);
            scenario.onActivity(
                    a ->
                            ukrainian =
                                    "uk"
                                            .equals(
                                                    a.getResources()
                                                            .getConfiguration()
                                                            .getLocales()
                                                            .get(0)
                                                            .getLanguage()));
            await(() -> visibleText(" mm · ", true), "Cold startup footer");
            if (phase.equals("saved-seed")) {
                command("New project", "Новий проєкт");
                input("Project name", "Назва проєкту", name);
                onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
                await(() -> visibleText(name, true), "New authored document title");
                command("Schematic document", "Документ схеми");
                command("Component library", "Бібліотека компонентів");
                input(
                        "Search components or footprints",
                        "Пошук компонентів або корпусів",
                        "Resistor");
                onData(anything())
                        .inRoot(isDialog())
                        .inAdapterView(isAssignableFrom(ListView.class))
                        .atPosition(0)
                        .perform(click());
                focus();
                SystemClock.sleep(300);
                String placementCanvas =
                        "Schematic for " + name
                                + ". Tool: place. Pinch to zoom and drag to pan.";
                await(() -> visibleDescription(placementCanvas), "Actual schematic placement canvas");
                onView(withContentDescription(placementCanvas)).perform(click());
                JSONArray rows = componentRows();
                assertEquals(1, rows.length());
                assertTrue(rows.getString(0), rows.getString(0).startsWith("R1 · "));
                command("Save", "Зберегти");
                await(
                        () -> visibleText(t("Saved locally · ", "Збережено локально · "), true),
                        "Positive committed save marker");
                write("saved-seed.json", record().put("componentRows", rows));
                readyAndWaitForHostCut();
            } else if (phase.equals("saved-verify")) {
                JSONObject before = read("saved-seed.json");
                assertTrue(
                        "Cold verification must use a new process",
                        before.getInt("pid") != Process.myPid());
                await(() -> visibleText(name, true), "Saved title after process death");
                JSONArray rows = componentRows();
                assertEquals(before.getJSONArray("componentRows").toString(), rows.toString());
                assertEquals(1, rows.length());
                write("saved-verify.json", record().put("componentRows", rows));
            } else if (phase.equals("export-seed")) {
                await(() -> visibleText(name, true), "Saved document before export preparation");
                command("KiCad project ZIP", "Проєкт KiCad у ZIP");
                await(
                        () -> pickerVisible(name + "-kicad.zip"),
                        "Actual platform create-document filename");
                write("export-seed.json", record().put("preparedExport", preparedExport()));
                readyAndWaitForHostCut();
            } else {
                JSONObject before = read("export-seed.json");
                assertTrue(
                        "Cold verification must use a new process",
                        before.getInt("pid") != Process.myPid());
                await(() -> visibleText(name, true), "Saved title after export process death");
                JSONObject restored = preparedExport();
                JSONObject prior = before.getJSONObject("preparedExport");
                assertEquals(5, restored.length());
                assertEquals(5, prior.length());
                for (String key : new String[] {"file", "name", "mime", "sha256"})
                    assertEquals(key, prior.getString(key), restored.getString(key));
                assertEquals(prior.getLong("bytes"), restored.getLong("bytes"));
                command("Resume prepared export", "Продовжити підготовлений експорт");
                await(
                        () -> pickerVisible(name + "-kicad.zip"),
                        "Resumed actual platform picker filename");
                write("export-verify.json", record().put("preparedExport", restored));
                // Cancel only this owned picker. The production cancellation contract clears it.
                ui().performGlobalAction(
                                android.accessibilityservice.AccessibilityService
                                        .GLOBAL_ACTION_BACK);
            }
        } finally {
            if (scenario != null) scenario.close();
        }
    }

    private JSONObject preparedExport() throws Exception {
        android.content.SharedPreferences prefs = context.getSharedPreferences("workspace", 0);
        String file = prefs.getString("pendingExport", "");
        assertTrue(file.matches("export-[A-Za-z0-9-]+\\.bin"));
        assertEquals(name + "-kicad.zip", prefs.getString("exportName", ""));
        assertEquals("application/zip", prefs.getString("exportMime", ""));
        byte[] bytes =
                readBytes(new File(new File(context.getFilesDir(), "prepared-exports"), file));
        assertTrue(bytes.length > 100);
        assertEquals('P', bytes[0]);
        assertEquals('K', bytes[1]);
        return new JSONObject()
                .put("file", file)
                .put("name", prefs.getString("exportName", ""))
                .put("mime", prefs.getString("exportMime", ""))
                .put("bytes", bytes.length)
                .put("sha256", sha(bytes));
    }

    private JSONArray componentRows() {
        command("Components / cross-probe", "Компоненти / перехресний вибір");
        JSONArray rows = new JSONArray();
        onView(isAssignableFrom(ListView.class))
                .inRoot(isDialog())
                .check(
                        (view, error) -> {
                            if (error != null) throw error;
                            ListView list = (ListView) view;
                            for (int i = 0; i < list.getAdapter().getCount(); i++)
                                rows.put(list.getAdapter().getItem(i).toString());
                        });
        androidx.test.espresso.Espresso.pressBack();
        return rows;
    }

    private void readyAndWaitForHostCut() throws Exception {
        Log.i("PCBCreatorDeathProbe", "READY " + nonce + " " + phase + " " + Process.myPid());
        new CountDownLatch(1).await(180, TimeUnit.SECONDS);
        fail("Host never terminated the positively seeded process");
    }

    private JSONObject record() throws Exception {
        return new JSONObject()
                .put("phase", phase)
                .put("nonce", nonce)
                .put("pid", Process.myPid())
                .put("name", name)
                .put("uptimeMillis", SystemClock.uptimeMillis());
    }

    private void write(String filename, JSONObject value) throws Exception {
        try (FileOutputStream out = new FileOutputStream(new File(evidence, filename))) {
            out.write((value.toString(2) + "\n").getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        Bitmap bitmap = ui().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream out = new FileOutputStream(new File(evidence, phase + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            bitmap.recycle();
        }
    }

    private JSONObject read(String filename) throws Exception {
        return new JSONObject(
                new String(readBytes(new File(evidence, filename)), StandardCharsets.UTF_8));
    }

    private void command(String en, String uk) {
        focus();
        onView(withText(t("Commands", "Команди"))).perform(reveal(), click());
        input("Search commands", "Пошук команд", t(en, uk));
        onData(org.hamcrest.CoreMatchers.endsWith(" · " + t(en, uk)))
                .inRoot(isDialog())
                .inAdapterView(isAssignableFrom(ListView.class))
                .perform(click());
    }

    private void input(String en, String uk, String value) {
        onView(withHint(t(en, uk)))
                .inRoot(isDialog())
                .perform(reveal(), replaceText(value), closeSoftKeyboard());
    }

    private void focus() {
        await(
                () -> {
                    boolean[] focused = {false};
                    scenario.onActivity(a -> focused[0] = a.hasWindowFocus());
                    return focused[0];
                },
                "Native app window focus");
    }

    private String t(String en, String uk) {
        return ukrainian ? uk : en;
    }

    private static UiAutomation ui() {
        return InstrumentationRegistry.getInstrumentation().getUiAutomation();
    }

    private interface Condition {
        boolean ready();
    }

    private static void await(Condition condition, String description) {
        long deadline = SystemClock.uptimeMillis() + WAIT_MS;
        do {
            if (condition.ready()) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Timed out: " + description);
    }

    private static boolean visibleText(String text, boolean contains) {
        AccessibilityNodeInfo active = ui().getRootInActiveWindow();
        if (active != null && matchesText(active, text, contains)) return true;
        for (AccessibilityWindowInfo window : ui().getWindows()) {
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null && matchesText(root, text, contains)) return true;
        }
        return false;
    }

    private static boolean matchesText(AccessibilityNodeInfo node, String text, boolean contains) {
        if (node.isVisibleToUser() && node.getText() != null) {
            String value = node.getText().toString();
            if (contains ? value.contains(text) : value.equals(text)) return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && matchesText(child, text, contains)) return true;
        }
        return false;
    }

    private static boolean visibleDescription(String description) {
        AccessibilityNodeInfo active = ui().getRootInActiveWindow();
        return active != null && matchesDescription(active, description);
    }

    private static boolean matchesDescription(AccessibilityNodeInfo node, String description) {
        if (node.isVisibleToUser() && description.contentEquals(
                node.getContentDescription() == null ? "" : node.getContentDescription())) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && matchesDescription(child, description)) return true;
        }
        return false;
    }

    private static boolean pickerVisible(String filename) {
        AccessibilityNodeInfo root = ui().getRootInActiveWindow();
        return root != null
                && root.getPackageName() != null
                && root.getPackageName().toString().contains("documentsui")
                && matchesText(root, filename, false);
    }

    private static ViewAction reveal() {
        return new ViewAction() {
            public Matcher<View> getConstraints() {
                return isAssignableFrom(View.class);
            }

            public String getDescription() {
                return "Reveal through the public parent scrolling API";
            }

            public void perform(UiController controller, View view) {
                Rect rect = new Rect();
                view.getDrawingRect(rect);
                view.requestRectangleOnScreen(rect, true);
                controller.loopMainThreadUntilIdle();
            }
        };
    }

    private static byte[] readBytes(File file) throws Exception {
        try (FileInputStream input = new FileInputStream(file);
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] block = new byte[8192];
            int n;
            while ((n = input.read(block)) != -1) {
                if (output.size() + n > 32 * 1024 * 1024)
                    throw new AssertionError("Probe input exceeds byte budget");
                output.write(block, 0, n);
            }
            return output.toByteArray();
        }
    }

    private static String sha(byte[] bytes) throws Exception {
        StringBuilder value = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
            value.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return value.toString();
    }
}
