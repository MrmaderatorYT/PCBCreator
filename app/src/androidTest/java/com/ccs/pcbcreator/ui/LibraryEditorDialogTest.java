package com.ccs.pcbcreator.ui;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;

import static org.hamcrest.Matchers.is;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.MainActivity;
import com.ccs.pcbcreator.core.Library;
import com.ccs.pcbcreator.core.Part;
import com.ccs.pcbcreator.core.PartValidator;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Native dialog save boundaries, detached cancellation, and shared symbol/pad terminal identity.
 */
@RunWith(AndroidJUnit4.class)
public final class LibraryEditorDialogTest {
    @Test
    public void blankDefinitionSavesValidTwoTerminalPartOnce() {
        AtomicReference<Part> saved = new AtomicReference<>();
        AtomicInteger saves = new AtomicInteger();
        AtomicReference<AlertDialog> dialog = new AtomicReference<>();
        try (ActivityScenario<MainActivity> scenario = launch()) {
            scenario.onActivity(
                    activity ->
                            dialog.set(
                                    LibraryEditorDialog.show(
                                            activity,
                                            null,
                                            false,
                                            part -> {
                                                saved.set(part);
                                                saves.incrementAndGet();
                                            })));
            tagged("library.preview").perform(scrollTo());
            capture("library-editor-definition");
            tagged("library.save").perform(click());
            scenario.onActivity(
                    activity -> {
                        assertNotNull(saved.get());
                        PartValidator.validate(saved.get());
                        assertTrue(saved.get().id.startsWith("custom_"));
                        assertEquals(2, saved.get().pins.size());
                        assertEquals(2, saved.get().pads.size());
                        assertFalse(dialog.get().isShowing());
                        dialog.get().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                        assertEquals(1, saves.get());
                    });
        }
    }

    @Test
    public void cloneGetsFreshIdentityAndLeavesBuiltinUntouched() {
        Part source = Library.get("resistor_axial");
        AtomicReference<Part> saved = new AtomicReference<>();
        try (ActivityScenario<MainActivity> scenario = launch()) {
            scenario.onActivity(
                    activity -> LibraryEditorDialog.show(activity, source, false, saved::set));
            tagged("library.name")
                    .perform(replaceText("Precision custom resistor"), closeSoftKeyboard());
            tagged("library.save").perform(click());
            assertNotNull(saved.get());
            assertNotEquals(source.id, saved.get().id);
            assertEquals("Precision custom resistor", saved.get().name);
            assertEquals("resistor_axial", source.id);
            assertEquals(2, source.pins.size());
            assertEquals(source.pins.get(0).number, saved.get().pads.get(0).number);
            assertTrue(!source.name.equals(saved.get().name));
        }
    }

    @Test
    public void editRetainsIdentityAndCancelLeavesOriginalGeometry() {
        Part builtin = Library.get("resistor_axial");
        Part source =
                new Part(
                        "custom_edit_fixture",
                        "Editable",
                        "Custom",
                        "R",
                        "1k",
                        6,
                        2,
                        builtin.pins,
                        builtin.pads);
        AtomicReference<Part> saved = new AtomicReference<>();
        try (ActivityScenario<MainActivity> scenario = launch()) {
            scenario.onActivity(
                    activity -> LibraryEditorDialog.show(activity, source, true, saved::set));
            tagged("library.width").perform(scrollTo(), replaceText("9.25"), closeSoftKeyboard());
            tagged("library.cancel").perform(click());
            assertNull(saved.get());
            assertEquals(6, source.width, .0001);
            scenario.onActivity(
                    activity -> LibraryEditorDialog.show(activity, source, true, saved::set));
            tagged("library.width").perform(scrollTo(), replaceText("9.25"), closeSoftKeyboard());
            tagged("library.save").perform(click());
            assertNotNull(saved.get());
            assertEquals(source.id, saved.get().id);
            assertEquals(9.25, saved.get().width, .0001);
            assertEquals(6, source.width, .0001);
        }
    }

    @Test
    public void invalidBodyAndPrefixRemainOpenUntilCorrected() {
        AtomicReference<Part> saved = new AtomicReference<>();
        AtomicReference<AlertDialog> dialog = new AtomicReference<>();
        try (ActivityScenario<MainActivity> scenario = launch()) {
            scenario.onActivity(
                    activity ->
                            dialog.set(
                                    LibraryEditorDialog.show(activity, null, false, saved::set)));
            tagged("library.width").perform(scrollTo(), replaceText("0"), closeSoftKeyboard());
            tagged("library.save").perform(click());
            tagged("library.error").check(matches(isDisplayed()));
            assertNull(saved.get());
            scenario.onActivity(activity -> assertTrue(dialog.get().isShowing()));
            tagged("library.width").perform(scrollTo(), replaceText("5"), closeSoftKeyboard());
            tagged("library.prefix")
                    .perform(scrollTo(), replaceText("9INVALID"), closeSoftKeyboard());
            tagged("library.save").perform(click());
            assertNull(saved.get());
            tagged("library.prefix").perform(scrollTo(), replaceText("J"), closeSoftKeyboard());
            tagged("library.save").perform(click());
            assertNotNull(saved.get());
            assertEquals("J", saved.get().prefix);
        }
    }

    @Test
    public void rowRejectsDuplicateNumbersAndImpossibleDrillThenUpdatesBothIdentities() {
        AtomicReference<Part> saved = new AtomicReference<>();
        try (ActivityScenario<MainActivity> scenario = launch()) {
            scenario.onActivity(
                    activity -> LibraryEditorDialog.show(activity, null, false, saved::set));
            tagged("library.pins.tab").perform(click());
            tagged("library.pin.edit.1").perform(click());
            tagged("pin.pad.drill").perform(scrollTo(), replaceText("2"), closeSoftKeyboard());
            tagged("pin.apply").perform(click());
            tagged("pin.error").check(matches(isDisplayed()));
            capture("library-editor-pin");
            tagged("pin.pad.drill").perform(scrollTo(), replaceText("0"), closeSoftKeyboard());
            tagged("pin.number").perform(scrollTo(), replaceText("2"), closeSoftKeyboard());
            tagged("pin.apply").perform(click());
            tagged("pin.error").check(matches(isDisplayed()));
            tagged("pin.number").perform(scrollTo(), replaceText("A3"), closeSoftKeyboard());
            tagged("pin.name").perform(scrollTo(), replaceText("SIGNAL"), closeSoftKeyboard());
            tagged("pin.apply").perform(click());
            tagged("library.pin.delete.2").perform(click());
            tagged("library.pin.add").perform(click());
            tagged("pin.cancel").perform(click());
            tagged("library.save").perform(click());
            assertNotNull(saved.get());
            PartValidator.validate(saved.get());
            assertEquals(1, saved.get().pins.size());
            assertEquals(1, saved.get().pads.size());
            assertEquals("SIGNAL", saved.get().pin("A3").name);
            assertEquals(0, saved.get().pad("A3").drill, .0001);
            assertEquals("A3", saved.get().pads.get(0).number);
        }
    }

    @Test
    public void rejectedControllerTransactionDoesNotDismissOrCommitTwice() {
        AtomicInteger saves = new AtomicInteger();
        AtomicReference<AlertDialog> dialog = new AtomicReference<>();
        try (ActivityScenario<MainActivity> scenario = launch()) {
            scenario.onActivity(
                    activity ->
                            dialog.set(
                                    LibraryEditorDialog.show(
                                            activity,
                                            null,
                                            false,
                                            part -> {
                                                if (saves.incrementAndGet() == 1)
                                                    throw new IllegalArgumentException(
                                                            "Duplicate project definition");
                                            })));
            tagged("library.save").perform(click());
            tagged("library.error").check(matches(isDisplayed()));
            scenario.onActivity(activity -> assertTrue(dialog.get().isShowing()));
            tagged("library.save").perform(click());
            scenario.onActivity(activity -> assertFalse(dialog.get().isShowing()));
            assertEquals(2, saves.get());
        }
    }

    private static androidx.test.espresso.ViewInteraction tagged(String tag) {
        return onView(withTagValue(is(tag))).inRoot(isDialog());
    }

    private static void capture(String name) {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String language =
                context.getResources().getConfiguration().getLocales().get(0).getLanguage();
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap image =
                InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(image);
        try (FileOutputStream output =
                new FileOutputStream(
                        new File(
                                context.getExternalFilesDir(null),
                                name + "-" + language + ".png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } catch (IOException exception) {
            throw new AssertionError(exception);
        } finally {
            image.recycle();
        }
    }

    private static ActivityScenario<MainActivity> launch() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(
                context.getSharedPreferences("workspace", Context.MODE_PRIVATE)
                        .edit()
                        .remove("lastProject")
                        .commit());
        return ActivityScenario.launch(MainActivity.class);
    }
}
