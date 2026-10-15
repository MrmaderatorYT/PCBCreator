package com.ccs.pcbcreator.ui;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static org.hamcrest.Matchers.is;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.AlertDialog;
import android.app.LocaleManager;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.LocaleList;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.Settings;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.MainActivity;
import com.ccs.pcbcreator.core.Part;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Real framework locale, accessibility font scaling, and orientation layout qualification. */
@RunWith(AndroidJUnit4.class)
public final class LibraryEditorResponsiveTest {
    @Test
    @SdkSuppress(minSdkVersion = 33)
    public void perAppUkrainianSurvivesRecreationAndNamesTheSavedDefinition() {
        Context context = target();
        LocaleManager locales = context.getSystemService(LocaleManager.class);
        assertNotNull(locales);
        LocaleList original = locales.getApplicationLocales();
        AtomicReference<Part> saved = new AtomicReference<>();
        try {
            locales.setApplicationLocales(new LocaleList(Locale.forLanguageTag("uk")));
            try (ActivityScenario<MainActivity> scenario =
                    ActivityScenario.launch(MainActivity.class)) {
                await(scenario, activity -> "uk".equals(language(activity)));
                scenario.recreate();
                await(scenario, activity -> "uk".equals(language(activity)));
                scenario.onActivity(
                        activity -> LibraryEditorDialog.show(activity, null, false, saved::set));
                onView(withText("Створити власний компонент"))
                        .inRoot(isDialog())
                        .check(matches(isCompletelyDisplayed()));
                tagged("library.width").perform(scrollTo(), replaceText("0"), closeSoftKeyboard());
                tagged("library.save").perform(click());
                tagged("library.error").check(matches(isCompletelyDisplayed()));
                tagged("library.cancel").check(matches(isCompletelyDisplayed()));
                tagged("library.width").perform(scrollTo(), replaceText("5"), closeSoftKeyboard());
                tagged("library.save").perform(click());
                assertNotNull(saved.get());
                assertEquals("Власний компонент", saved.get().name);
            }
        } finally {
            locales.setApplicationLocales(original);
        }
    }

    @Test
    public void landscapeWithLargeFontsKeepsBothValidationFootersAndPreviewReachable() {
        float original =
                Settings.System.getFloat(
                        target().getContentResolver(), Settings.System.FONT_SCALE, 1);
        AtomicReference<AlertDialog> parent = new AtomicReference<>();
        try {
            shell("settings put system font_scale 1.5");
            try (ActivityScenario<MainActivity> scenario =
                    ActivityScenario.launch(MainActivity.class)) {
                scenario.onActivity(
                        activity ->
                                activity.setRequestedOrientation(
                                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
                await(
                        scenario,
                        activity ->
                                activity.getResources().getConfiguration().orientation
                                                == Configuration.ORIENTATION_LANDSCAPE
                                        && activity.getResources().getConfiguration().fontScale
                                                >= 1.49f);
                scenario.onActivity(
                        activity ->
                                parent.set(
                                        LibraryEditorDialog.show(
                                                activity, null, false, part -> {})));
                tagged("library.width").perform(scrollTo(), replaceText("0"), closeSoftKeyboard());
                tagged("library.save").perform(click());
                tagged("library.error").check(matches(isCompletelyDisplayed()));
                tagged("library.save").check(matches(isCompletelyDisplayed()));
                tagged("library.cancel").check(matches(isCompletelyDisplayed()));
                tagged("library.width").perform(scrollTo(), replaceText("5"), closeSoftKeyboard());
                tagged("library.preview")
                        .perform(scrollTo())
                        .check(matches(isCompletelyDisplayed()));
                tagged("library.pins.tab").perform(click());
                tagged("library.pin.edit.1").perform(click());
                tagged("pin.pad.drill").perform(scrollTo(), replaceText("2"), closeSoftKeyboard());
                tagged("pin.apply").perform(click());
                tagged("pin.error").check(matches(isCompletelyDisplayed()));
                tagged("pin.apply").check(matches(isCompletelyDisplayed()));
                tagged("pin.cancel").check(matches(isCompletelyDisplayed()));
                tagged("pin.cancel").perform(click());
                tagged("library.cancel").perform(click());
                scenario.onActivity(
                        activity -> {
                            assertTrue(!parent.get().isShowing());
                            activity.setRequestedOrientation(
                                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                        });
            }
        } finally {
            shell("settings put system font_scale " + String.format(Locale.US, "%.4f", original));
        }
    }

    private static Context target() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private static String language(MainActivity activity) {
        return activity.getResources().getConfiguration().getLocales().get(0).getLanguage();
    }

    private static androidx.test.espresso.ViewInteraction tagged(String tag) {
        return onView(withTagValue(is(tag))).inRoot(isDialog());
    }

    private static void await(
            ActivityScenario<MainActivity> scenario, Predicate<MainActivity> ready) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] accepted = new boolean[1];
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> accepted[0] = ready.test(activity));
            if (accepted[0]) return;
            SystemClock.sleep(25);
        }
        throw new AssertionError(
                "Android did not apply the requested locale, font scale, or orientation");
    }

    /** Shell operations are fixture configuration and always restore the previous setting. */
    private static void shell(String command) {
        try (ParcelFileDescriptor.AutoCloseInputStream stream =
                new ParcelFileDescriptor.AutoCloseInputStream(
                        InstrumentationRegistry.getInstrumentation()
                                .getUiAutomation()
                                .executeShellCommand(command))) {
            byte[] buffer = new byte[256];
            while (stream.read(buffer) >= 0) {}
        } catch (IOException exception) {
            throw new AssertionError("Unable to configure the Android test fixture", exception);
        }
    }
}
