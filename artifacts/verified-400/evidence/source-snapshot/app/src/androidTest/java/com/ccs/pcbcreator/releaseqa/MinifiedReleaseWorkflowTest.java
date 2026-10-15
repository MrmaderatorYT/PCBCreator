package com.ccs.pcbcreator.releaseqa;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static org.hamcrest.CoreMatchers.anything;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.startsWith;
import static org.junit.Assert.*;

import android.app.Activity;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.action.GeneralClickAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Tap;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * Release-only black-box smoke: no app/core class, model, private field or reflection dependency.
 * Launch resolves the manifest launcher. All evidence comes from public native UI and Android
 * accessibility, so this exact test APK can run after the target's classes have been renamed by R8.
 */
@RunWith(AndroidJUnit4.class)
public final class MinifiedReleaseWorkflowTest {
    private static final String PACKAGE = "com.ccs.pcbcreator";
    private static final long TIMEOUT = 15000;
    private ActivityScenario<Activity> scenario;
    private final List<String> announcements = new CopyOnWriteArrayList<>();
    private boolean ukrainian;
    private int originalOrientation;

    @Before
    public void launchManifestActivityFromTheInstalledReleaseApk() {
        cancelStaleInjectedTouch();
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals(PACKAGE, context.getPackageName());
        assertEquals(
                "This suite requires a release target, not the debug app",
                0,
                context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE);
        ui().setOnAccessibilityEventListener(
                        event -> {
                            if (event.getEventType()
                                    == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED)
                                for (CharSequence text : event.getText())
                                    if (text != null) announcements.add(text.toString());
                        });
        Intent launcher = context.getPackageManager().getLaunchIntentForPackage(PACKAGE);
        assertNotNull("A manifest launcher must survive R8", launcher);
        launcher.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        scenario = ActivityScenario.launch(launcher);
        scenario.onActivity(
                activity -> {
                    originalOrientation = activity.getRequestedOrientation();
                    ukrainian =
                            "uk"
                                    .equals(
                                            activity.getResources()
                                                    .getConfiguration()
                                                    .getLocales()
                                                    .get(0)
                                                    .getLanguage());
                });
        awaitAppFocus();
        await(() -> hasText(containsString(" mm · ")), "Loaded workspace status");
    }

    @After
    public void restoreActivityOrientationAndCloseOwnedWindows() {
        cancelStaleInjectedTouch();
        ui().setOnAccessibilityEventListener(null);
        if (documentsUiVisible(null)) back();
        if (scenario != null) {
            scenario.onActivity(activity -> activity.setRequestedOrientation(originalOrientation));
            scenario.close();
        }
        // Reordering keeps earlier picker activities in the same task. They are external windows;
        // dismiss them only while their own package is active, never Back the resumed app.
        SystemClock.sleep(250);
        for (int i = 0; i < 4 && documentsUiVisible(null); i++) back();
    }

    @Test
    public void demoModesRuleResultAndNumericDcAnalysisSurviveReleaseAndRotation() {
        demo();
        command("Schematic document", "Документ схеми");
        await(() -> hasDescription("Schematic for LED current limiter"), "Schematic canvas");
        command("PCB document", "Документ PCB");
        await(() -> hasDescription("PCB for LED current limiter"), "PCB canvas");
        command("3D board preview", "3D-перегляд плати");
        onView(withContentDescription(startsWith("Interactive 3D printed circuit board preview")))
                .check(matches(isDisplayed()));
        command("Flip 3D board side", "Перевернути плату в 3D");
        onView(withContentDescription(startsWith("Bottom 3D board preview")))
                .check(matches(isDisplayed()));
        command("Schematic document", "Документ схеми");
        announcements.clear();
        command("Run ERC and DRC", "Запустити ERC та DRC");
        String clean =
                t(
                        "No issues in the implemented ERC/DRC checks",
                        "Реалізовані перевірки ERC/DRC не виявили проблем");
        await(
                () -> announcements.contains(clean) || hasText(startsWith("ERC / DRC · ")),
                "Explicit ERC/DRC result dialog or accessibility announcement");
        if (hasText(startsWith("ERC / DRC · "))) {
            // The bundled demo allows warnings; an actual named result is required either way.
            onView(isAssignableFrom(ListView.class))
                    .inRoot(isDialog())
                    .check(
                            (view, error) -> {
                                if (error != null) throw error;
                                ListView rows = (ListView) view;
                                assertTrue(
                                        "A result dialog must contain real diagnostics",
                                        rows.getAdapter().getCount() > 0);
                                for (int i = 0; i < rows.getAdapter().getCount(); i++) {
                                    String issue = rows.getAdapter().getItem(i).toString();
                                    assertFalse(
                                            "Demo has a rule error: " + issue,
                                            issue.startsWith("ERROR · "));
                                    assertFalse(
                                            issue,
                                            issue.contains("DRC_LIMIT")
                                                    || issue.contains("DRC_CANCELLED"));
                                }
                            });
            closeDialog();
        } else
            assertTrue("A missing dialog alone cannot certify DRC", announcements.contains(clean));
        command("DC circuit analysis", "Аналіз кола постійного струму");
        input("Ground net", "Мережа землі", "GND");
        input("Supply net", "Мережа живлення", "VCC");
        input("Supply (V)", "Джерело (В)", "5");
        onView(withText(t("Analyze", "Аналізувати"))).inRoot(isDialog()).perform(click());
        await(() -> hasText(containsString("VCC:")), "Numeric DC result");
        String report = text(containsString("VCC:"));
        assertEquals(5, number(report, "VCC", "V"), .00001);
        assertEquals(0, number(report, "GND", "V"), .00001);
        assertTrue(report, number(report, "LED", "V") > 1.5 && number(report, "LED", "V") < 2.5);
        assertTrue(report, number(report, "R1", "mA") > 2 && number(report, "R1", "mA") < 4);
        assertTrue(report.contains("Generic diode"));
        closeDialog();
        landscape();
        await(
                () -> hasDescription("Schematic for LED current limiter"),
                "Schematic restored after rotation");
        command("PCB document", "Документ PCB");
        scenario.recreate();
        await(() -> hasDescription("PCB for LED current limiter"), "PCB restored after recreation");
    }

    @Test
    public void childComponentUndoRedoAndExplicitErcDiagnosticsUseOnlyVisibleControls() {
        demo();
        command("Schematic document", "Документ схеми");
        command("Schematic sheets", "Сторінки схем");
        onView(withText(t("New child sheet", "Нова дочірня сторінка")))
                .inRoot(isDialog())
                .perform(click());
        input("Sheet name", "Назва сторінки", "Release child");
        onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
        revealSheetButton();
        await(() -> hasText(containsString("Release child")), "Active child page");
        command("Component library", "Бібліотека компонентів");
        input("Search components or footprints", "Пошук компонентів або корпусів", "Resistor");
        row(0);
        awaitAppFocus();
        onView(withContentDescription(startsWith("Schematic for LED current limiter")))
                .perform(click());
        componentCount(4);
        command("Undo", "Скасувати");
        componentCount(3);
        onView(withText(t("Redo", "Повторити"))).check(matches(isEnabled()));
        command("Undo", "Скасувати");
        revealSheetButton();
        await(
                () -> hasText(startsWith(t("Sheet: Root schematic", "Сторінка: Головна схема"))),
                "Root page after sheet undo");
        command("Redo", "Повторити");
        command("Schematic sheets", "Сторінки схем");
        onData(containsString("Release child"))
                .inRoot(isDialog())
                .inAdapterView(isAssignableFrom(ListView.class))
                .perform(click());
        command("Redo", "Повторити");
        componentCount(4);
        scenario.recreate();
        revealSheetButton();
        await(
                () -> hasText(startsWith(t("Sheet: Release child", "Сторінка: Release child"))),
                "Child identity after recreation");
        command("Run ERC and DRC", "Запустити ERC та DRC");
        await(
                () -> hasText(startsWith("ERC / DRC · ")),
                "Explicit disconnected component diagnostics");
        onView(isAssignableFrom(ListView.class))
                .inRoot(isDialog())
                .check(
                        (view, error) -> {
                            if (error != null) throw error;
                            ListView rows = (ListView) view;
                            boolean explicitUnconnectedPin = false;
                            for (int i = 0; i < rows.getAdapter().getCount(); i++)
                                explicitUnconnectedPin |=
                                        rows.getAdapter()
                                                .getItem(i)
                                                .toString()
                                                .contains("UNCONNECTED_PIN");
                            assertTrue(
                                    "Disconnected child component must have an actual named ERC"
                                            + " diagnostic",
                                    explicitUnconnectedPin);
                        });
        closeDialog();
    }

    @Test
    public void thermalPropertiesRejectInvalidWidthAndPersistValidFlagsThroughRecreation() {
        command("Open local project", "Відкрити локальний проєкт");
        await(
                () -> hasText(equal("Projects · hold for options", "Проєкти · утримуйте для дій")),
                "Native repository project picker");
        // The QA repository may contain many earlier demos; onData scrolls the actual native list
        // to the persisted fixture before tapping its visible row.
        onData(startsWith("Release thermal fixture · "))
                .inRoot(isDialog())
                .inAdapterView(isAssignableFrom(ListView.class))
                .perform(click());
        await(() -> hasText(startsWith("Release thermal fixture")), "Thermal fixture loaded");
        command("PCB document", "Документ PCB");
        command("Fit board / sheet", "Вписати плату / аркуш");
        // A user-visible point inside the pour and away from its central component selects the
        // zone.
        onView(withContentDescription(startsWith("PCB for Release thermal fixture")))
                .perform(fractionClick(.75f, .5f));
        command("Selected object properties", "Властивості вибраного об'єкта");
        await(
                () -> hasText(equal("Copper zone properties", "Властивості полігона міді")),
                "Zone property dialog");
        boolean[] thermalEnabled = {false};
        onView(withText(t("Thermal relief pad connection", "Теплові перемички до майданчиків")))
                .inRoot(isDialog())
                .perform(scrollTo())
                .check(
                        (view, error) -> {
                            if (error != null) throw error;
                            thermalEnabled[0] = ((CheckBox) view).isChecked();
                        });
        if (!thermalEnabled[0])
            onView(withText(t("Thermal relief pad connection", "Теплові перемички до майданчиків")))
                    .inRoot(isDialog())
                    .perform(click());
        onView(withText(t("Thermal relief pad connection", "Теплові перемички до майданчиків")))
                .inRoot(isDialog())
                .check(matches(isChecked()));
        input("Spoke width (mm)", "Ширина перемички (мм)", "0.1");
        onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
        await(
                () ->
                        hasText(
                                containsString(
                                        t(
                                                "Spoke width must meet the minimum track width",
                                                "Ширина перемички має бути не меншою за мінімальну"
                                                        + " доріжку"))),
                "Visible invalid thermal width explanation");
        onView(withText("OK")).inRoot(isDialog()).perform(click());
        onView(withHint(t("Spoke width (mm)", "Ширина перемички (мм)")))
                .inRoot(isDialog())
                .check(matches(withText("0.1")));
        input("Spoke width (mm)", "Ширина перемички (мм)", "0.3");
        input("Thermal gap (mm)", "Тепловий зазор (мм)", "0.4");
        input("Spoke angle (°)", "Кут перемичок (°)", "17");
        input("Minimum spokes", "Мінімум перемичок", "4");
        onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
        await(
                () -> !hasText(equal("Copper zone properties", "Властивості полігона міді")),
                "Valid thermal property commit");
        scenario.recreate();
        await(
                () -> hasDescription("PCB for Release thermal fixture"),
                "Thermal PCB after recreation");
        command("Selected object properties", "Властивості вибраного об'єкта");
        onView(withText(t("Thermal relief pad connection", "Теплові перемички до майданчиків")))
                .inRoot(isDialog())
                .perform(scrollTo())
                .check(matches(isChecked()));
        onView(withHint(t("Spoke width (mm)", "Ширина перемички (мм)")))
                .inRoot(isDialog())
                .perform(scrollTo())
                .check(matches(withText("0.3")));
        onView(withHint(t("Spoke angle (°)", "Кут перемичок (°)")))
                .inRoot(isDialog())
                .perform(scrollTo())
                .check(matches(withText("17.0")));
        onView(withHint(t("Minimum spokes", "Мінімум перемичок")))
                .inRoot(isDialog())
                .perform(scrollTo())
                .check(matches(withText("4")));
        onView(withText(t("Cancel", "Скасувати"))).inRoot(isDialog()).perform(click());
    }

    @Test
    public void kicadZipPreparationReturnsFromSafAndSurvivesResumeThenDiscard() {
        demo();
        command("Discard prepared export", "Прибрати підготовлений експорт");
        command("KiCad project ZIP", "Проєкт KiCad у ZIP");
        await(
                () -> documentsUiVisible("LED current limiter-kicad.zip"),
                "Actual platform SAF filename");
        foregroundLauncherWithoutCancellingPicker();
        scenario.recreate();
        await(() -> hasText(containsString(" mm · ")), "Workspace recreation with prepared export");
        command("Resume prepared export", "Продовжити підготовлений експорт");
        await(
                () -> documentsUiVisible("LED current limiter-kicad.zip"),
                "Same prepared filename after Resume");
        back();
        await(() -> hasText(equal("Commands", "Команди")), "Return from resumed SAF");
        announcements.clear();
        command("Resume prepared export", "Продовжити підготовлений експорт");
        await(
                () ->
                        announcements.contains(
                                t("No prepared export", "Немає підготовленого експорту")),
                "Explicit canceled-export cleanup result");
        assertFalse("Cancelled export cannot reopen SAF", documentsUiVisible(null));
        command("KiCad project ZIP", "Проєкт KiCad у ZIP");
        await(
                () -> documentsUiVisible("LED current limiter-kicad.zip"),
                "A fresh prepared export before Discard");
        foregroundLauncherWithoutCancellingPicker();
        command("Discard prepared export", "Прибрати підготовлений експорт");
        announcements.clear();
        command("Resume prepared export", "Продовжити підготовлений експорт");
        await(
                () ->
                        announcements.contains(
                                t("No prepared export", "Немає підготовленого експорту")),
                "Explicit no-prepared-export announcement after Discard");
        assertFalse("Discarded export cannot reopen SAF", documentsUiVisible(null));
    }

    private void foregroundLauncherWithoutCancellingPicker() {
        scenario.onActivity(
                activity -> {
                    Intent launcher =
                            activity.getPackageManager().getLaunchIntentForPackage(PACKAGE);
                    assertNotNull(launcher);
                    launcher.setFlags(
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    activity.startActivity(launcher);
                });
        awaitAppFocus();
        await(
                () -> hasText(equal("Commands", "Команди")),
                "App foreground with outstanding picker");
    }

    private void demo() {
        command("LED demo project", "Демонстраційний проєкт LED");
        await(() -> hasText(startsWith("LED current limiter")), "Bundled demo title");
        componentCount(3);
    }

    private void componentCount(int expected) {
        command("Components / cross-probe", "Компоненти / перехресний вибір");
        onView(isAssignableFrom(ListView.class))
                .inRoot(isDialog())
                .check(
                        (view, error) -> {
                            if (error != null) throw error;
                            assertEquals(
                                    "Native component list",
                                    expected,
                                    ((ListView) view).getAdapter().getCount());
                        });
        back();
        awaitAppFocus();
    }

    private void command(String en, String uk) {
        awaitAppFocus();
        onView(withText(t("Commands", "Команди"))).perform(revealControl(), click());
        input("Search commands", "Пошук команд", t(en, uk));
        onData(containsString(" · " + t(en, uk)))
                .inRoot(isDialog())
                .inAdapterView(isAssignableFrom(ListView.class))
                .perform(click());
    }

    private void input(String en, String uk, String value) {
        onView(withHint(t(en, uk)))
                .inRoot(isDialog())
                .perform(revealInput(), replaceText(value), closeSoftKeyboard());
    }

    private void closeDialog() {
        onView(withText(t("Close", "Закрити"))).inRoot(isDialog()).perform(click());
    }

    private static void row(int index) {
        onData(anything())
                .inRoot(isDialog())
                .inAdapterView(isAssignableFrom(ListView.class))
                .atPosition(index)
                .perform(click());
    }

    private String t(String en, String uk) {
        return ukrainian ? uk : en;
    }

    private Matcher<String> equal(String en, String uk) {
        return org.hamcrest.CoreMatchers.equalTo(t(en, uk));
    }

    private static boolean hasText(Matcher<String> matcher) {
        AccessibilityNodeInfo root = ui().getRootInActiveWindow();
        if (root == null) return false;
        try {
            return nodeMatchesText(root, matcher);
        } finally {
            root.recycle();
        }
    }

    private static boolean nodeMatchesText(AccessibilityNodeInfo node, Matcher<String> matcher) {
        if (node.isVisibleToUser()
                && node.getText() != null
                && matcher.matches(node.getText().toString())) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                if (nodeMatchesText(child, matcher)) return true;
            } finally {
                child.recycle();
            }
        }
        return false;
    }

    private void revealSheetButton() {
        awaitAppFocus();
        onView(withContentDescription(t("Sheets", "Сторінки"))).perform(revealControl());
    }

    private static boolean hasDescription(String prefix) {
        try {
            onView(withContentDescription(startsWith(prefix))).check(matches(isDisplayed()));
            return true;
        } catch (NoMatchingViewException absent) {
            return false;
        }
    }

    private static String text(Matcher<String> matcher) {
        String[] value = new String[1];
        onView(withText(matcher))
                .check(
                        (view, error) -> {
                            if (error != null) throw error;
                            value[0] = ((TextView) view).getText().toString();
                        });
        return value[0];
    }

    private static double number(String report, String name, String unit) {
        java.util.regex.Matcher match =
                Pattern.compile(
                                "(?m)^"
                                        + Pattern.quote(name)
                                        + ":\\s*([-+0-9.,Ee]+) "
                                        + Pattern.quote(unit)
                                        + "$",
                                Pattern.MULTILINE)
                        .matcher(report);
        assertTrue("Missing numeric result: " + name + "\n" + report, match.find());
        return Double.parseDouble(match.group(1).replace(',', '.'));
    }

    private void awaitAppFocus() {
        await(
                () -> {
                    boolean[] focused = new boolean[1];
                    scenario.onActivity(
                            activity ->
                                    focused[0] =
                                            activity.getWindow().getDecorView().hasWindowFocus());
                    return focused[0];
                },
                "Launcher activity window focus");
        try {
            ui().waitForIdle(500, TIMEOUT);
        } catch (java.util.concurrent.TimeoutException interrupted) {
            throw new AssertionError("Native window accessibility did not settle", interrupted);
        }
    }

    private void landscape() {
        scenario.onActivity(
                activity ->
                        activity.setRequestedOrientation(
                                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
        await(
                () -> {
                    boolean[] ready = new boolean[1];
                    scenario.onActivity(
                            activity ->
                                    ready[0] =
                                            activity.getResources().getConfiguration().orientation
                                                    == Configuration.ORIENTATION_LANDSCAPE);
                    return ready[0];
                },
                "Real landscape configuration");
    }

    private static ViewAction fractionClick(float x, float y) {
        return new GeneralClickAction(
                Tap.SINGLE,
                view -> {
                    int[] position = new int[2];
                    view.getLocationOnScreen(position);
                    return new float[] {
                        position[0] + view.getWidth() * x, position[1] + view.getHeight() * y
                    };
                },
                Press.FINGER,
                0,
                0);
    }

    /**
     * Works in both plain native dialogs and scrollable property forms without private view APIs.
     */
    private static ViewAction revealInput() {
        return reveal(EditText.class);
    }

    private static ViewAction revealControl() {
        return reveal(View.class);
    }

    private static ViewAction reveal(Class<? extends View> type) {
        return new ViewAction() {
            @Override
            public Matcher<View> getConstraints() {
                return isAssignableFrom(type);
            }

            @Override
            public String getDescription() {
                return "Reveal native input through its public parent scrolling API";
            }

            @Override
            public void perform(UiController controller, View view) {
                Rect rectangle = new Rect();
                view.getDrawingRect(rectangle);
                view.requestRectangleOnScreen(rectangle, true);
                controller.loopMainThreadUntilIdle();
            }
        };
    }

    private interface Condition {
        boolean ready();
    }

    private static void await(Condition condition, String evidence) {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        do {
            if (condition.ready()) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Timed out waiting for UI evidence: " + evidence);
    }

    private static UiAutomation ui() {
        return InstrumentationRegistry.getInstrumentation().getUiAutomation();
    }

    /** A failed Espresso DOWN must not poison the next test's platform input stream. */
    private static void cancelStaleInjectedTouch() {
        long now = SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
        cancel.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            ui().injectInputEvent(cancel, true);
        } finally {
            cancel.recycle();
        }
    }

    /** The platform DocumentsUI window and visible filename prove an actual SAF handoff. */
    private static boolean documentsUiVisible(String filename) {
        AccessibilityNodeInfo root = ui().getRootInActiveWindow();
        if (root == null) return false;
        try {
            CharSequence name = root.getPackageName();
            return name != null
                    && name.toString().endsWith("documentsui")
                    && (filename == null || nodeHasText(root, filename));
        } finally {
            root.recycle();
        }
    }

    private static boolean nodeHasText(AccessibilityNodeInfo node, String expected) {
        if (node.getText() != null && node.getText().toString().contains(expected)) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                if (nodeHasText(child, expected)) return true;
            } finally {
                child.recycle();
            }
        }
        return false;
    }

    private static void back() {
        if (documentsUiVisible(null)) {
            // Espresso owns the app's view roots; the external picker needs a platform key event.
            for (int i = 0; i < 3 && documentsUiVisible(null); i++) {
                long down = SystemClock.uptimeMillis();
                int flags = KeyEvent.FLAG_FROM_SYSTEM | KeyEvent.FLAG_VIRTUAL_HARD_KEY;
                assertTrue(
                        ui().injectInputEvent(
                                        new KeyEvent(
                                                down,
                                                down,
                                                KeyEvent.ACTION_DOWN,
                                                KeyEvent.KEYCODE_BACK,
                                                0,
                                                0,
                                                KeyCharacterMap.VIRTUAL_KEYBOARD,
                                                0,
                                                flags,
                                                InputDevice.SOURCE_KEYBOARD),
                                        true));
                assertTrue(
                        ui().injectInputEvent(
                                        new KeyEvent(
                                                down,
                                                SystemClock.uptimeMillis(),
                                                KeyEvent.ACTION_UP,
                                                KeyEvent.KEYCODE_BACK,
                                                0,
                                                0,
                                                KeyCharacterMap.VIRTUAL_KEYBOARD,
                                                0,
                                                flags,
                                                InputDevice.SOURCE_KEYBOARD),
                                        true));
                SystemClock.sleep(250);
            }
            await(() -> !documentsUiVisible(null), "External picker dismissal, including its IME");
        } else androidx.test.espresso.Espresso.pressBackUnconditionally();
    }
}
