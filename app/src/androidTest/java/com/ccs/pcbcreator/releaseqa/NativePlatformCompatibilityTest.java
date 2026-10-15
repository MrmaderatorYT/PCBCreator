package com.ccs.pcbcreator.releaseqa;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;

import static org.hamcrest.CoreMatchers.*;
import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.ListView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Public native UI proof on genuine platform/tablet configurations; no app/core symbol dependency.
 */
@RunWith(AndroidJUnit4.class)
public final class NativePlatformCompatibilityTest {
    private ActivityScenario<Activity> scenario;
    private android.app.UiAutomation automation;
    private int originalLanguageChoice = -1;

    @Before
    public void launchRealManifestActivityAndRecordItsLanguageChoice() {
        int expected =
                Integer.parseInt(
                        InstrumentationRegistry.getArguments().getString("expectedApi", "24"));
        assertEquals(
                "The guest must have the actual requested API, without property overrides",
                expected,
                Build.VERSION.SDK_INT);
        // UiAutomation connects through a main-thread callback; initialize it on the test thread.
        automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.ccs.pcbcreator", target.getPackageName());
        Intent launcher =
                target.getPackageManager().getLaunchIntentForPackage(target.getPackageName());
        assertNotNull(launcher);
        launcher.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        scenario = ActivityScenario.launch(launcher);
        awaitFocus();
        command("Application language", "Мова додатка");
        onView(isAssignableFrom(ListView.class))
                .inRoot(isDialog())
                .check(
                        (v, e) -> {
                            if (e != null) throw e;
                            originalLanguageChoice = ((ListView) v).getCheckedItemPosition();
                            assertTrue(originalLanguageChoice >= 0 && originalLanguageChoice <= 2);
                        });
        onView(withText(t("Cancel", "Скасувати"))).inRoot(isDialog()).perform(click());
        chooseLanguage("English");
    }

    @After
    public void restoreOnlyTheRecordedApplicationLanguageAndCloseOwnedActivity() {
        if (scenario == null) return;
        try {
            dismissOwnedDialogs();
            if (originalLanguageChoice >= 0) {
                command("Application language", "Мова додатка");
                onData(anything())
                        .inRoot(isDialog())
                        .inAdapterView(isAssignableFrom(ListView.class))
                        .atPosition(originalLanguageChoice)
                        .perform(click());
                awaitFocus();
            }
        } finally {
            scenario.close();
        }
    }

    @Test
    public void nativeModesAndPre33ApplicationLocaleFallbackSurviveRecreation() {
        assertTrue("This case qualifies the legacy locale path", Build.VERSION.SDK_INT < 33);
        demo();
        command("Schematic document", "Документ схеми");
        onView(withContentDescription(startsWith("Schematic for LED current limiter")))
                .check(matches(isDisplayed()));
        command("PCB document", "Документ PCB");
        onView(withContentDescription(startsWith("PCB for LED current limiter")))
                .check(matches(isDisplayed()));
        command("3D board preview", "3D-перегляд плати");
        onView(withContentDescription(startsWith("Interactive 3D printed circuit board preview")))
                .check(matches(isDisplayed()));
        command("Flip 3D board side", "Перевернути плату в 3D");
        onView(withContentDescription(startsWith("Bottom 3D board preview")))
                .check(matches(isDisplayed()));
        command("Schematic document", "Документ схеми");
        chooseLanguage("Українська");
        assertEquals("uk", language());
        onView(withText("Команди")).check(matches(isDisplayed()));
        scenario.recreate();
        awaitFocus();
        assertEquals("uk", language());
        onView(withText("Команди")).check(matches(isDisplayed()));
        command("Components / cross-probe", "Компоненти / перехресний вибір");
        countComponents(3);
        androidx.test.espresso.Espresso.pressBack();
        chooseLanguage("English");
        assertEquals("en", language());
        scenario.recreate();
        awaitFocus();
        assertEquals("en", language());
    }

    @Test
    public void realTabletAtDoubleFontScaleKeepsEditorValidationAndPreviewReachable() {
        scenario.onActivity(
                a -> {
                    Configuration c = a.getResources().getConfiguration();
                    assertTrue(
                            "Configure an actual tablet-sized guest before this case",
                            Math.min(c.screenWidthDp, c.screenHeightDp) >= 600);
                    assertTrue(
                            "Configure double-size accessibility fonts before this case",
                            c.fontScale >= 1.95f);
                });
        String requestedLanguage =
                InstrumentationRegistry.getArguments().getString("editorLanguage", "en");
        assertTrue(
                "Choose a supported editor language",
                requestedLanguage.equals("en") || requestedLanguage.equals("uk"));
        if (requestedLanguage.equals("uk")) chooseLanguage("Українська");
        assertEquals(requestedLanguage, language());
        demo();
        command("Create symbol and footprint", "Створити символ і корпус");
        onView(withHint(t("Body width (mm)", "Ширина корпусу (мм)")))
                .inRoot(isDialog())
                .perform(scrollTo(), replaceText("0"), closeSoftKeyboard());
        onView(withText(t("Save", "Зберегти"))).inRoot(isDialog()).perform(click());
        onView(withText(containsString("body width")))
                .inRoot(isDialog())
                .perform(settleLayout())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Save", "Зберегти")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Cancel", "Скасувати")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withHint(t("Body width (mm)", "Ширина корпусу (мм)")))
                .inRoot(isDialog())
                .perform(scrollTo(), openSoftwareIme());
        onView(withText(containsString("body width")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Save", "Зберегти")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Cancel", "Скасувати")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(containsString("body width")))
                .inRoot(isDialog())
                .perform(saveNativeScreenshot("library-ime-" + requestedLanguage));
        onView(withHint(t("Body width (mm)", "Ширина корпусу (мм)")))
                .inRoot(isDialog())
                .perform(closeSoftKeyboard());
        onView(withHint(t("Body width (mm)", "Ширина корпусу (мм)")))
                .inRoot(isDialog())
                .perform(scrollTo(), replaceText("5"), closeSoftKeyboard());
        onView(
                        withContentDescription(
                                t(
                                        "Symbol and footprint preview",
                                        "Перегляд символу та посадкового місця")))
                .inRoot(isDialog())
                .perform(scrollTo())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Pins & pads", "Виводи й майданчики")))
                .inRoot(isDialog())
                .perform(click());
        onView(withContentDescription(t("Edit terminal 1", "Змінити вивід 1")))
                .inRoot(isDialog())
                .perform(click());
        onView(withHint(t("Drill (mm), 0 = SMD", "Отвір (мм), 0 = SMD")))
                .inRoot(isDialog())
                .perform(scrollTo(), replaceText("2"), closeSoftKeyboard());
        onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
        onView(withText(containsString("drill")))
                .inRoot(isDialog())
                .perform(settleLayout())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Apply", "Застосувати")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Cancel", "Скасувати")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withHint(t("Drill (mm), 0 = SMD", "Отвір (мм), 0 = SMD")))
                .inRoot(isDialog())
                .perform(scrollTo(), openSoftwareIme());
        onView(withText(containsString("drill")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Apply", "Застосувати")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(t("Cancel", "Скасувати")))
                .inRoot(isDialog())
                .check(matches(isCompletelyDisplayed()));
        onView(withText(containsString("drill")))
                .inRoot(isDialog())
                .perform(saveNativeScreenshot("terminal-ime-" + requestedLanguage));
        onView(withHint(t("Drill (mm), 0 = SMD", "Отвір (мм), 0 = SMD")))
                .inRoot(isDialog())
                .perform(closeSoftKeyboard());
        onView(withText(t("Cancel", "Скасувати"))).inRoot(isDialog()).perform(click());
        onView(withText(t("Cancel", "Скасувати"))).inRoot(isDialog()).perform(click());
        awaitFocus();
        scenario.recreate();
        awaitFocus();
        command("Components / cross-probe", "Компоненти / перехресний вибір");
        countComponents(3);
        androidx.test.espresso.Espresso.pressBack();
    }

    /** Qualifies only the final MainActivity's independent status and assembly footer. */
    @Test
    public void finalFooterRetainsSelectedAssemblyAfterPointerStatusAtDoubleFonts() {
        scenario.onActivity(
                a -> {
                    Configuration c = a.getResources().getConfiguration();
                    assertTrue(Math.min(c.screenWidthDp, c.screenHeightDp) >= 600);
                    assertTrue(c.fontScale >= 1.95f);
                });
        String requested = InstrumentationRegistry.getArguments().getString("editorLanguage", "en");
        assertTrue(requested.equals("en") || requested.equals("uk"));
        if (requested.equals("uk")) chooseLanguage("Українська");
        assertEquals(requested, language());
        demo();
        command("Schematic document", "Документ схеми");
        command("Assembly variants", "Варіанти складання");
        onView(withText(t("Add variant", "Додати варіант"))).inRoot(isDialog()).perform(click());
        onView(withHint(t("Variant name", "Назва варіанта")))
                .inRoot(isDialog())
                .perform(scrollTo(), replaceText("QA Footer"), closeSoftKeyboard());
        onView(withText(t("Apply", "Застосувати"))).inRoot(isDialog()).perform(click());
        awaitFocus();
        String assembly = t("Assembly: QA Footer", "Складання: QA Footer");
        onView(withText(assembly)).check(matches(isCompletelyDisplayed()));
        onView(withText(startsWith(t("SCH ·", "Схема ·")))).check(matches(isCompletelyDisplayed()));
        // Autosave refresh resets the coordinate status; wait for its public completion state.
        awaitNativeText(t("Saved locally · ", "Збережено локально · "));
        onView(withContentDescription(startsWith("Schematic for LED current limiter")))
                .perform(
                        new androidx.test.espresso.action.GeneralSwipeAction(
                                androidx.test.espresso.action.Swipe.SLOW,
                                v -> screenPoint(v, .83f, .67f),
                                v -> screenPoint(v, .9f, .73f),
                                androidx.test.espresso.action.Press.FINGER));
        onView(withText(startsWith("X "))).check(matches(isCompletelyDisplayed()));
        onView(withText(assembly)).check(matches(isCompletelyDisplayed()));
        onView(withText(assembly)).perform(saveNativeScreenshot("footer-" + requested));
        scenario.recreate();
        awaitFocus();
        onView(withText(assembly)).check(matches(isCompletelyDisplayed()));
    }

    private void awaitNativeText(String prefix) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] found = {false};
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(
                    a ->
                            found[0] =
                                    nativeTextVisible(
                                            a.findViewById(android.R.id.content), prefix));
            if (found[0]) return;
            SystemClock.sleep(50);
        }
        fail("Native UI state was not visible: " + prefix);
    }

    private static boolean nativeTextVisible(View view, String prefix) {
        if (view instanceof android.widget.TextView
                && view.isShown()
                && ((android.widget.TextView) view).getText().toString().startsWith(prefix))
            return true;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                if (nativeTextVisible(group.getChildAt(i), prefix)) return true;
        }
        return false;
    }

    private static float[] screenPoint(View view, float x, float y) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return new float[] {location[0] + view.getWidth() * x, location[1] + view.getHeight() * y};
    }

    private ViewAction saveNativeScreenshot(String name) {
        return new ViewAction() {
            public Matcher<View> getConstraints() {
                return isDisplayed();
            }

            public String getDescription() {
                return "save actual native layout proof " + name;
            }

            public void perform(UiController controller, View view) {
                controller.loopMainThreadForAtLeast(100);
                android.graphics.Bitmap pixels = automation.takeScreenshot();
                assertNotNull("The actual emulator surface must be capturable", pixels);
                java.io.File dir =
                        InstrumentationRegistry.getInstrumentation()
                                .getTargetContext()
                                .getCacheDir();
                assertNotNull(dir);
                java.io.File file = new java.io.File(dir, "qa-" + name + ".png");
                try (java.io.FileOutputStream output = new java.io.FileOutputStream(file)) {
                    assertTrue(
                            pixels.compress(
                                    android.graphics.Bitmap.CompressFormat.PNG, 100, output));
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                } finally {
                    pixels.recycle();
                }
                android.util.Log.i(
                        "PCBCreatorPlatformQA", "nativeScreenshot=" + file.getAbsolutePath());
            }
        };
    }

    /** Opens the real software IME and requires an actual visible-window reduction. */
    private static ViewAction openSoftwareIme() {
        return new ViewAction() {
            public Matcher<View> getConstraints() {
                return isDisplayed();
            }

            public String getDescription() {
                return "open real software IME and observe native resize";
            }

            public void perform(UiController controller, View view) {
                Rect visible = new Rect();
                view.getWindowVisibleDisplayFrame(visible);
                int initialHeight = visible.height();
                view.requestFocus();
                android.view.inputmethod.InputMethodManager input =
                        (android.view.inputmethod.InputMethodManager)
                                view.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                assertNotNull(input);
                input.showSoftInput(
                        view, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                long deadline = SystemClock.uptimeMillis() + 10000;
                int minimumReduction =
                        Math.round(80 * view.getResources().getDisplayMetrics().density);
                do {
                    controller.loopMainThreadForAtLeast(100);
                    view.getWindowVisibleDisplayFrame(visible);
                } while (initialHeight - visible.height() < minimumReduction
                        && SystemClock.uptimeMillis() < deadline);
                assertTrue(
                        "The actual software IME must reduce the native dialog's visible area",
                        initialHeight - visible.height() >= minimumReduction);
                android.util.Log.i(
                        "PCBCreatorPlatformQA",
                        "imeVisibleHeight="
                                + visible.height()
                                + " before="
                                + initialHeight
                                + " reduction="
                                + (initialHeight - visible.height()));
            }
        };
    }

    /** Let the native dialog finish its validation-driven measurement before asserting bounds. */
    private static ViewAction settleLayout() {
        return new ViewAction() {
            public Matcher<View> getConstraints() {
                return isDisplayed();
            }

            public String getDescription() {
                return "settle native dialog validation layout";
            }

            public void perform(UiController controller, View view) {
                controller.loopMainThreadForAtLeast(500);
                Rect visible = new Rect();
                view.getGlobalVisibleRect(visible);
                Configuration c = view.getResources().getConfiguration();
                android.util.Log.i(
                        "PCBCreatorPlatformQA",
                        "api="
                                + Build.VERSION.SDK_INT
                                + " dp="
                                + c.screenWidthDp
                                + "x"
                                + c.screenHeightDp
                                + " font="
                                + c.fontScale
                                + " view="
                                + view.getWidth()
                                + "x"
                                + view.getHeight()
                                + " visible="
                                + visible);
            }
        };
    }

    private void demo() {
        command("LED demo project", "Демонстраційний проєкт LED");
        awaitFocus();
        onView(withText(startsWith("LED current limiter"))).check(matches(isDisplayed()));
    }

    private void countComponents(int expected) {
        onView(isAssignableFrom(ListView.class))
                .inRoot(isDialog())
                .check(
                        (v, e) -> {
                            if (e != null) throw e;
                            assertEquals(expected, ((ListView) v).getAdapter().getCount());
                        });
    }

    private void chooseLanguage(String value) {
        command("Application language", "Мова додатка");
        onView(withText(value)).inRoot(isDialog()).perform(click());
        awaitFocus();
    }

    private String language() {
        String[] value = {""};
        scenario.onActivity(
                a ->
                        value[0] =
                                a.getResources()
                                        .getConfiguration()
                                        .getLocales()
                                        .get(0)
                                        .getLanguage());
        return value[0];
    }

    private String t(String en, String uk) {
        return "uk".equals(language()) ? uk : en;
    }

    private void command(String en, String uk) {
        awaitFocus();
        String name = t(en, uk);
        onView(withText(t("Commands", "Команди"))).perform(reveal(), click());
        onView(withHint(t("Search commands", "Пошук команд")))
                .inRoot(isDialog())
                .perform(replaceText(name), closeSoftKeyboard());
        onData(containsString(" · " + name))
                .inRoot(isDialog())
                .inAdapterView(isAssignableFrom(ListView.class))
                .perform(click());
    }

    private void dismissOwnedDialogs() {
        for (int i = 0; i < 3; i++) {
            boolean[] focus = {false};
            scenario.onActivity(a -> focus[0] = a.hasWindowFocus());
            if (focus[0]) return;
            android.view.accessibility.AccessibilityNodeInfo root =
                    InstrumentationRegistry.getInstrumentation()
                            .getUiAutomation()
                            .getRootInActiveWindow();
            if (root == null) return;
            boolean owned;
            try {
                owned = "com.ccs.pcbcreator".contentEquals(root.getPackageName());
            } finally {
                root.recycle();
            }
            if (!owned) return;
            androidx.test.espresso.Espresso.pressBack();
            SystemClock.sleep(200);
        }
    }

    private void awaitFocus() {
        long deadline = SystemClock.uptimeMillis() + 15000;
        boolean[] focus = {false};
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(a -> focus[0] = a.hasWindowFocus());
            if (focus[0]) {
                SystemClock.sleep(350);
                return;
            }
            SystemClock.sleep(50);
        }
        throw new AssertionError("Launcher did not regain native window focus");
    }

    private static ViewAction reveal() {
        return new ViewAction() {
            public Matcher<View> getConstraints() {
                return isAssignableFrom(View.class);
            }

            public String getDescription() {
                return "Reveal native control through its scrolling parent";
            }

            public void perform(UiController c, View v) {
                v.requestRectangleOnScreen(new Rect(0, 0, v.getWidth(), v.getHeight()), true);
                c.loopMainThreadForAtLeast(250);
            }
        };
    }
}
