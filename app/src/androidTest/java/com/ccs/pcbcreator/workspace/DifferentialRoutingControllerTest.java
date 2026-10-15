package com.ccs.pcbcreator.workspace;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;

import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.ccs.pcbcreator.MainActivity;
import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.ui.Ui;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Native controls call the actual pair/length engines; the host only isolates editor publication.
 */
@RunWith(AndroidJUnit4.class)
public final class DifferentialRoutingControllerTest {
    private String previousLanguage, previousApplicationLocales, requestedLanguage;

    @Before
    public void englishControls() {
        android.content.Context context =
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                        .getTargetContext();
        android.content.SharedPreferences prefs = context.getSharedPreferences("workspace", 0);
        previousLanguage = prefs.getString("language", null);
        if (android.os.Build.VERSION.SDK_INT >= 33)
            previousApplicationLocales =
                    context.getSystemService(android.app.LocaleManager.class)
                            .getApplicationLocales()
                            .toLanguageTags();
        chooseLanguage("en");
    }

    @After
    public void restoreLanguage() {
        android.content.SharedPreferences.Editor edit =
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                        .getTargetContext()
                        .getSharedPreferences("workspace", 0)
                        .edit();
        if (previousLanguage == null) edit.remove("language");
        else edit.putString("language", previousLanguage);
        assertTrue(edit.commit());
        if (android.os.Build.VERSION.SDK_INT >= 33 && previousApplicationLocales != null) {
            android.app.LocaleManager locales =
                    androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                            .getTargetContext()
                            .getSystemService(android.app.LocaleManager.class);
            locales.setApplicationLocales(
                    android.os.LocaleList.forLanguageTags(previousApplicationLocales));
            assertEquals(
                    previousApplicationLocales, locales.getApplicationLocales().toLanguageTags());
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .waitForIdleSync();
        }
    }

    @Test
    public void actualFourTerminalRouteCommitsBothPolaritiesAndMetadataWithUndo() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            Project before = h.project();
            show(s, h, c -> c.showRoute("pair-usb"));
            for (String label : new String[] {"Preview pair route", "Apply checked edit", "Cancel"})
                onView(withText(label))
                        .inRoot(isDialog())
                        .check(
                                (view, error) -> {
                                    if (error != null) throw error;
                                    assertTrue(
                                            view.getParent()
                                                    instanceof android.widget.LinearLayout);
                                    assertEquals(
                                            android.widget.LinearLayout.VERTICAL,
                                            ((android.widget.LinearLayout) view.getParent())
                                                    .getOrientation());
                                    ((android.widget.Button) view).setTextSize(24);
                                });
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .waitForIdleSync();
            for (String label : new String[] {"Preview pair route", "Apply checked edit", "Cancel"})
                onView(withText(label))
                        .inRoot(isDialog())
                        .check(
                                (view, error) -> {
                                    if (error != null) throw error;
                                    android.graphics.Rect visible = new android.graphics.Rect();
                                    assertTrue(view.getGlobalVisibleRect(visible));
                                    assertTrue(
                                            "Large action label clipped: " + label,
                                            (long) visible.width() * visible.height()
                                                    >= (long) view.getWidth()
                                                            * view.getHeight()
                                                            * .9);
                                    assertTrue(view.getHeight() >= Ui.dp(view.getContext(), 48));
                                });
            preview("Preview pair route");
            Job j = await(h, s);
            s.onActivity(
                    a -> {
                        assertTrue(j.offMain);
                        assertTrue(j.result.ready());
                        assertEquals(0, h.session.historySize());
                        assertEquals(2, h.preview.tracks.size());
                        assertEquals(1, h.preview.coupledRoutes.size());
                        assertEquals(25, j.result.measurements.get(0).length, 1e-8);
                        assertEquals(25, j.result.measurements.get(1).length, 1e-8);
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
            apply();
            s.onActivity(
                    a -> {
                        assertEquals(1, h.applyCalls);
                        assertEquals(1, h.session.historySize());
                        assertEquals(2, h.project().tracks.size());
                        assertEquals(1, h.project().coupledRoutes.size());
                        physical(h.project()).requirePreserves(physical(before));
                        assertNull(h.preview);
                        assertTrue(h.session.undo());
                        assertTrue(ProjectContent.matches(before, h.project()));
                        assertTrue(h.session.redo());
                        assertEquals(2, h.project().tracks.size());
                    });
        }
    }

    @Test
    public void authoredNinetySpineUsesOneActualMitredPairAndFiniteCornerProof() throws Exception {
        Project p = board();
        p.differentialPairs.get(0).skewTolerance = 2;
        p.differentialPairs.get(0).maxFanoutLength = 0;
        p.components.get(0).x = 5;
        p.components.get(0).y = 10.3;
        p.components.get(1).x = 24.7;
        p.components.get(1).y = 25;
        p.components.get(2).x = 5;
        p.components.get(2).y = 9.7;
        p.components.get(3).x = 25.3;
        p.components.get(3).y = 25;
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(p)) {
            show(s, h, c -> c.showRoute("pair-usb"));
            select("Route angles", "90°");
            select("Shared spine", "Authored coordinates");
            field("Spine x,y; x,y; … (mm)", "5,10;25,10;25,25");
            preview("Preview pair route");
            await(h, s);
            s.onActivity(
                    a -> {
                        assertNotNull(h.preview);
                        CoupledRoute c = h.preview.coupledRoutes.get(0);
                        PairGeometry.Coupling proof = PairGeometry.check(h.preview, c);
                        assertEquals(0, proof.positiveFanout, 1e-8);
                        assertEquals(.3, proof.minimumGap, 1e-8);
                        assertEquals(3, h.preview.tracks.get(0).points.size());
                        assertEquals(
                                1.2,
                                Math.abs(
                                        h.jobs.get(0).result.measurements.get(0).length
                                                - h.jobs.get(0).result.measurements.get(1).length),
                                1e-8);
                    });
            apply();
            s.onActivity(a -> assertEquals(1, h.session.historySize()));
        }
    }

    @Test
    public void nativePostureElbowAndSpineChangesInvalidateCheckedCopper() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            show(s, h, c -> c.showRoute("pair-usb"));
            preview("Preview pair route");
            await(h, s);
            select("Route angles", "90°");
            disabledApply();
            s.onActivity(a -> assertNull(h.preview));
            preview("Preview pair route");
            await(h, s);
            select("Fanout elbow", "Opposite posture");
            disabledApply();
            preview("Preview pair route");
            await(h, s);
            select("Shared spine", "Authored coordinates");
            field("Spine x,y; x,y; … (mm)", "5,15;30,15");
            disabledApply();
            preview("Preview pair route");
            await(h, s);
            apply();
            s.onActivity(
                    a -> {
                        assertEquals(4, h.jobs.size());
                        assertEquals(1, h.session.historySize());
                        assertNull(h.error);
                    });
        }
    }

    @Test
    public void swappedSideCannotCrossForeignPolarityAndPublishPartialCopper() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            Project before = h.project();
            show(s, h, c -> c.showRoute("pair-usb"));
            preview("Preview pair route");
            await(h, s);
            select("Swap sides", "Swapped side");
            disabledApply();
            preview("Preview pair route");
            Job j = await(h, s);
            disabledApply();
            s.onActivity(
                    a -> {
                        assertFalse(j.result.ready());
                        assertNull(h.preview);
                        assertEquals(0, h.applyCalls);
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
        }
    }

    @Test
    public void foreignBarrierBlocksBothPathsWithoutAnyEditorMutation() throws Exception {
        Project p = board();
        pin(p, "OTHER", 15, 5);
        pin(p, "OTHER", 15, 25);
        Connectivity.rebuild(p);
        Track barrier = line("fixed-other", "OTHER", 0, new Point(15, 5), new Point(15, 25));
        p.tracks.add(barrier);
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(p)) {
            Project before = h.project();
            show(s, h, c -> c.showRoute("pair-usb"));
            preview("Preview pair route");
            Job j = await(h, s);
            disabledApply();
            s.onActivity(
                    a -> {
                        assertFalse(j.result.ready());
                        assertNull(h.preview);
                        assertEquals(0, h.session.historySize());
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
        }
    }

    @Test
    public void invalidAuthoredSpineNeverSubmitsOrEnablesAnApply() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            show(s, h, c -> c.showRoute("pair-usb"));
            select("Shared spine", "Authored coordinates");
            field("Spine x,y; x,y; … (mm)", "5,NaN;30,15");
            preview("Preview pair route");
            disabledApply();
            s.onActivity(
                    a -> {
                        assertTrue(h.jobs.isEmpty());
                        assertNotNull(h.error);
                        assertEquals(0, h.session.historySize());
                    });
        }
    }

    @Test
    public void fullPolicyFieldsReachStrictWorkerValidationAndUndoAsOneEdit() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            Project before = h.project();
            show(s, h, c -> c.showPolicy("pair-usb"));
            field("Pair name", "USB High speed");
            field("Pair width (mm)", "0.4");
            field("Coupled gap (mm)", "0.4");
            field("Gap tolerance (mm)", "0.02");
            field("Maximum full-path skew (mm)", "0.03");
            field("Target length; 0 disables (mm)", "30");
            field("Length tolerance (mm)", "0.005");
            field("Maximum total terminal fanout (mm)", "5");
            preview("Preview policy");
            Job j = await(h, s);
            assertTrue(j.offMain);
            apply();
            s.onActivity(
                    a -> {
                        DifferentialPair d = h.project().differentialPairs.get(0);
                        assertEquals("pair-usb", d.id);
                        assertEquals("USB High speed", d.name);
                        assertEquals(.4, d.width, 0);
                        assertEquals(.4, d.gap, 0);
                        assertEquals(.02, d.gapTolerance, 0);
                        assertEquals(.03, d.skewTolerance, 0);
                        assertEquals(30, d.targetLength, 0);
                        assertEquals(.005, d.lengthTolerance, 0);
                        assertEquals(5, d.maxFanoutLength, 0);
                        assertEquals(1, h.session.historySize());
                        assertTrue(h.session.undo());
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
        }
    }

    @Test
    public void collapsedOrOrphanPolarityIsAVisibleAtomicPolicyFailure() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            Project before = h.project();
            show(s, h, c -> c.showPolicy("pair-usb"));
            field("Negative net", "USB_P");
            preview("Preview policy");
            Job j = await(h, s);
            disabledApply();
            s.onActivity(
                    a -> {
                        assertNotNull(j.failure);
                        assertNotNull(h.error);
                        assertEquals(0, h.session.historySize());
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
            field("Negative net", "DOES_NOT_EXIST");
            preview("Preview policy");
            await(h, s);
            disabledApply();
            s.onActivity(a -> assertEquals(0, h.applyCalls));
        }
    }

    @Test
    public void cancellationSuppressesHeldActualReadyResult() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            h.hold = true;
            show(s, h, c -> c.showRoute("pair-usb"));
            preview("Preview pair route");
            Job j = engine(h);
            assertTrue(j.result.ready());
            cancel();
            s.onActivity(
                    a -> {
                        j.deliver();
                        assertEquals(1, h.cancelCalls);
                        assertEquals(0, h.readyPreviews);
                        assertNull(h.preview);
                        assertEquals(0, h.applyCalls);
                        assertNull(h.error);
                    });
        }
    }

    @Test
    public void staleRevisionCompletionNeverDisplaysOrCommitsWork() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            h.hold = true;
            show(s, h, c -> c.showRoute("pair-usb"));
            preview("Preview pair route");
            Job j = engine(h);
            s.onActivity(
                    a -> {
                        h.revision++;
                        j.deliver();
                        assertNull(h.preview);
                        assertEquals(0, h.applyCalls);
                        assertNotNull(h.error);
                        assertTrue(h.error.getMessage().contains("Design changed"));
                    });
            disabledApply();
        }
    }

    @Test
    public void exactContentDriftWithoutRevisionStillRejectsPreview() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            h.hold = true;
            show(s, h, c -> c.showRoute("pair-usb"));
            preview("Preview pair route");
            Job j = engine(h);
            s.onActivity(
                    a -> {
                        h.session.edit("External", p -> p.name = "Changed outside revision");
                        j.deliver();
                        assertNull(h.preview);
                        assertEquals(0, h.applyCalls);
                        assertNotNull(h.error);
                    });
            disabledApply();
        }
    }

    @Test
    public void staleApplyClearsTheDisplayedProposalAndNeverCallsHostApply() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            show(s, h, c -> c.showRoute("pair-usb"));
            preview("Preview pair route");
            await(h, s);
            s.onActivity(a -> h.revision++);
            apply();
            disabledApply();
            s.onActivity(
                    a -> {
                        assertNull(h.preview);
                        assertEquals(0, h.applyCalls);
                        assertNotNull(h.error);
                        assertEquals(0, h.session.historySize());
                    });
        }
    }

    @Test
    public void controllerCloseCancelsAndSuppressesAnActualLateCallback() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            h.hold = true;
            show(s, h, c -> c.showRoute("pair-usb"));
            preview("Preview pair route");
            Job j = engine(h);
            s.onActivity(
                    a -> {
                        h.controller.close();
                        assertEquals(1, h.cancelCalls);
                        h.controller.close();
                        j.deliver();
                        assertEquals(1, h.cancelCalls);
                        assertNull(h.preview);
                        assertEquals(0, h.readyPreviews);
                        assertEquals(0, h.applyCalls);
                    });
        }
    }

    @Test
    public void singleNetMeasurementReportsUsedViaHeightAndHasNoCommitAction() throws Exception {
        Project p = single();
        p.stackup = LayerStack.nominal(4, 1.6);
        p.copperLayers = 4;
        p.components.get(1).bottom = true;
        p.tracks.clear();
        Via via = new Via();
        via.id = "via-used";
        via.net = "USB_P";
        via.x = 15;
        via.y = 15.3;
        via.diameter = .7;
        via.drill = .3;
        p.vias.add(via);
        p.tracks.add(line("track-top", "USB_P", 0, new Point(5, 15.3), new Point(15, 15.3)));
        p.tracks.add(line("track-bottom", "USB_P", 1, new Point(15, 15.3), new Point(30, 15.3)));
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(p)) {
            show(s, h, c -> c.showLength("track-top"));
            preview("Measure / preview tuning");
            Job j = await(h, s);
            disabledApply();
            s.onActivity(
                    a -> {
                        assertTrue(j.offMain);
                        assertFalse(j.result.ready());
                        assertEquals(26.565, j.result.measurements.get(0).length, 1e-8);
                        assertEquals(1.565, j.result.measurements.get(0).viaLength, 1e-8);
                        assertEquals(0, h.applyCalls);
                        assertNull(h.preview);
                    });
        }
    }

    @Test
    public void actualSingleTrackNinetyTuningReachesMeasuredTargetAndUndo() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(single())) {
            Project before = h.project();
            show(s, h, c -> c.showLength("track-single"));
            select("Length operation", "Tune selected segment");
            select("Route angles", "90°");
            field("Target full-path length (mm)", "29");
            field("Target tolerance (mm)", "0.000001");
            preview("Measure / preview tuning");
            Job j = await(h, s);
            assertEquals(29, j.result.measurements.get(0).length, 1e-8);
            apply();
            s.onActivity(
                    a -> {
                        assertEquals(1, h.session.historySize());
                        assertEquals("track-single", h.project().tracks.get(0).id);
                        physical(h.project()).requirePreserves(physical(before));
                        assertTrue(h.session.undo());
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
        }
    }

    @Test
    public void actualJointTuningReachesBothFullPathTargetsAsOneEdit() throws Exception {
        Project p = routed();
        p.differentialPairs.get(0).targetLength = 27;
        p.differentialPairs.get(0).lengthTolerance = .001;
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(p)) {
            Project before = h.project();
            show(s, h, c -> c.showPairTune("route-usb"));
            field("Target tolerance (mm)", "0.000001");
            preview("Preview pair tuning");
            Job j = await(h, s);
            assertEquals(27, j.result.measurements.get(0).length, 1e-8);
            assertEquals(27, j.result.measurements.get(1).length, 1e-8);
            apply();
            s.onActivity(
                    a -> {
                        assertEquals(1, h.session.historySize());
                        assertEquals(2, h.project().tracks.size());
                        assertEquals(1, h.project().coupledRoutes.size());
                        assertTrue(
                                RulesChecker.check(h.project()).stream().noneMatch(Issue::isError));
                        assertTrue(h.session.undo());
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
        }
    }

    @Test
    public void independentCoupledMemberTuningIsExplicitlyRejected() throws Exception {
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(routed())) {
            Project before = h.project();
            show(s, h, c -> c.showLength("track-positive"));
            select("Length operation", "Tune selected segment");
            field("Target full-path length (mm)", "27");
            preview("Measure / preview tuning");
            Job j = await(h, s);
            disabledApply();
            s.onActivity(
                    a -> {
                        assertFalse(j.result.ready());
                        assertNull(h.preview);
                        assertEquals(0, h.applyCalls);
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
        }
    }

    @Test
    public void branchMeasurementDoesNotInventAUniqueLength() throws Exception {
        Project p = single();
        pin(p, "USB_P", 15, 25);
        Connectivity.rebuild(p);
        p.tracks.add(line("branch", "USB_P", 0, new Point(15, 15.3), new Point(15, 25)));
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(p)) {
            show(s, h, c -> c.showLength("track-single"));
            preview("Measure / preview tuning");
            Job j = await(h, s);
            disabledApply();
            s.onActivity(
                    a -> {
                        assertNotNull(j.failure);
                        assertNotNull(h.error);
                        assertEquals(0, h.applyCalls);
                        assertNull(h.preview);
                    });
        }
    }

    @Test
    public void physicalInnerLayerSpinnerRetainsActualStableCopperIdentity() throws Exception {
        Project p = board();
        Part old = p.customParts.get(0);
        p.customParts.set(
                0,
                new Part(
                        old.id,
                        old.name,
                        old.category,
                        old.prefix,
                        old.defaultValue,
                        old.width,
                        old.height,
                        old.pins,
                        Arrays.asList(new Pad("1", 0, 0, .3, .3, .1, true))));
        p.rules.minDrill = .1;
        p.stackup = LayerStack.nominal(4, 1.6);
        p.copperLayers = 4;
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(p)) {
            show(s, h, c -> c.showRoute("pair-usb"));
            select("Copper layer", "In1.Cu");
            preview("Preview pair route");
            await(h, s);
            apply();
            s.onActivity(
                    a -> {
                        assertEquals(2, h.project().tracks.get(0).layer);
                        assertEquals(2, h.project().tracks.get(1).layer);
                        assertEquals(1, h.session.historySize());
                    });
        }
    }

    @Test
    public void ukrainianFourTerminalLabelsReachTheActualCoupledEngineAndAtomicApply()
            throws Exception {
        ukrainian();
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            Project before = h.project();
            show(s, h, c -> c.showRoute("pair-usb"));
            for (String label :
                    new String[] {
                        "Шар міді", "Позитивний початковий контакт", "Позитивний кінцевий контакт",
                        "Негативний початковий контакт", "Негативний кінцевий контакт",
                                "Кути траси",
                        "Поворот відводів", "Поміняти сторони", "Спільна вісь"
                    }) {
                onView(withContentDescription(label))
                        .inRoot(isDialog())
                        .perform(scrollTo())
                        .check(matches(isDisplayed()));
            }
            preview("Переглянути трасу пари");
            Job j = await(h, s);
            onView(withContentDescription("Результат пари та довжини"))
                    .inRoot(isDialog())
                    .perform(scrollTo())
                    .check(
                            matches(
                                    withText(
                                            org.hamcrest.Matchers.containsString(
                                                    "Перекіс повної траси:"))));
            onView(withText("Зберегти перевірену зміну")).inRoot(isDialog()).perform(click());
            s.onActivity(
                    a -> {
                        assertTrue(j.offMain);
                        assertTrue(j.result.ready());
                        assertEquals(2, h.project().tracks.size());
                        assertEquals(1, h.project().coupledRoutes.size());
                        assertEquals(1, h.session.historySize());
                        assertTrue(h.session.undo());
                        assertTrue(ProjectContent.matches(before, h.project()));
                    });
        }
    }

    @Test
    public void malformedAuthoredCoordinatesHaveAnAccessibleUkrainianErrorBeforeWorkerSubmission()
            throws Exception {
        ukrainian();
        try (ActivityScenario<MainActivity> s = open();
                Host h = new Host(board())) {
            show(s, h, c -> c.showRoute("pair-usb"));
            select("Спільна вісь", "Власні координати");
            field("Вісь x,y; x,y; … (мм)", "abc,15;30,15");
            preview("Переглянути трасу пари");
            onView(withContentDescription("Результат пари та довжини"))
                    .inRoot(isDialog())
                    .perform(scrollTo())
                    .check(matches(withText("Укажіть коректні координати осі x,y")));
            onView(withText("Зберегти перевірену зміну"))
                    .inRoot(isDialog())
                    .check(matches(not(isEnabled())));
            s.onActivity(
                    a -> {
                        assertTrue(h.jobs.isEmpty());
                        assertNotNull(h.error);
                        assertEquals(0, h.applyCalls);
                        assertEquals(0, h.session.historySize());
                        assertNull(h.preview);
                    });
        }
    }

    private void ukrainian() {
        chooseLanguage("uk");
    }

    /** Native app locales are authoritative on API33+, matching the actual language menu. */
    private void chooseLanguage(String language) {
        requestedLanguage = language;
        android.content.Context context =
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                        .getTargetContext();
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.app.LocaleManager locales =
                    context.getSystemService(android.app.LocaleManager.class);
            locales.setApplicationLocales(android.os.LocaleList.forLanguageTags(language));
            assertEquals(language, locales.getApplicationLocales().toLanguageTags());
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .waitForIdleSync();
        } else {
            assertTrue(
                    context.getSharedPreferences("workspace", 0)
                            .edit()
                            .putString("language", language)
                            .commit());
        }
    }

    private ActivityScenario<MainActivity> open() throws Exception {
        ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        long deadline = SystemClock.uptimeMillis() + 15000;
        boolean[] ready = {false};
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(
                    a ->
                            ready[0] =
                                    a.hasWindowFocus()
                                            && requestedLanguage.equals(
                                                    a.getResources()
                                                            .getConfiguration()
                                                            .getLocales()
                                                            .get(0)
                                                            .getLanguage()));
            if (ready[0]) return scenario;
            SystemClock.sleep(50);
        }
        scenario.close();
        throw new AssertionError(
                "Activity did not gain focus with requested app locale " + requestedLanguage);
    }

    private static void show(
            ActivityScenario<MainActivity> s,
            Host h,
            Consumer<DifferentialRoutingController> show) {
        s.onActivity(
                a -> {
                    h.controller = new DifferentialRoutingController(a, h);
                    show.accept(h.controller);
                });
    }

    private static void field(String hint, String value) {
        onView(withHint(hint))
                .inRoot(isDialog())
                .perform(scrollTo(), replaceText(value), closeSoftKeyboard());
    }

    private static void select(String label, String value) {
        onView(withContentDescription(label)).inRoot(isDialog()).perform(scrollTo(), click());
        onView(withText(value)).inRoot(isPlatformPopup()).perform(click());
    }

    private static void preview(String label) {
        onView(withText(label)).inRoot(isDialog()).perform(click());
    }

    private static void apply() {
        onView(withText("Apply checked edit")).inRoot(isDialog()).perform(click());
    }

    private static void disabledApply() {
        onView(withText("Apply checked edit")).inRoot(isDialog()).check(matches(not(isEnabled())));
    }

    private static void cancel() {
        onView(withText("Cancel")).inRoot(isDialog()).perform(click());
    }

    private static Job engine(Host h) throws Exception {
        assertFalse("No worker submitted; " + h.error, h.jobs.isEmpty());
        Job j = h.jobs.get(h.jobs.size() - 1);
        assertTrue(j.done.await(20, TimeUnit.SECONDS));
        return j;
    }

    private static Job await(Host h, ActivityScenario<MainActivity> s) throws Exception {
        Job j = engine(h);
        long end = SystemClock.uptimeMillis() + 15000;
        boolean[] delivered = {false};
        while (SystemClock.uptimeMillis() < end) {
            s.onActivity(a -> delivered[0] = j.delivered);
            if (delivered[0]) return j;
            SystemClock.sleep(20);
        }
        throw new AssertionError("Callback not delivered");
    }

    private static Connectivity.PhysicalSnapshot physical(Project p) {
        return Connectivity.physicalSnapshot(p, ZoneFiller.fill(p));
    }

    private static Project board() {
        Project p = Project.blank("Native pair/length");
        p.id = "native-pair-proof";
        p.boardWidth = 40;
        p.boardHeight = 35;
        p.customParts.add(
                new Part(
                        "custom_native_pair",
                        "Terminal",
                        "Connector",
                        "J",
                        "",
                        .5,
                        .5,
                        Arrays.asList(new Pin("1", "", "passive", 0, 0)),
                        Arrays.asList(new Pad("1", 0, 0, .3, .3, 0, true))));
        pin(p, "USB_P", 5, 15.3);
        pin(p, "USB_P", 30, 15.3);
        pin(p, "USB_N", 5, 14.7);
        pin(p, "USB_N", 30, 14.7);
        Connectivity.rebuild(p);
        DifferentialPair d = new DifferentialPair();
        d.id = "pair-usb";
        d.name = "USB";
        d.positiveNet = "USB_P";
        d.negativeNet = "USB_N";
        p.differentialPairs.add(d);
        return p;
    }

    private static void pin(Project p, String net, double x, double y) {
        Component c = new Component();
        c.id = "component-" + p.components.size();
        c.libraryId = "custom_native_pair";
        c.reference = "J" + (p.components.size() + 1);
        c.x = c.sx = x;
        c.y = c.sy = y;
        p.components.add(c);
        NetPort port = new NetPort();
        port.id = "port-" + p.ports.size();
        port.componentId = c.id;
        port.pin = "1";
        port.name = net;
        p.ports.add(port);
    }

    private static Track line(String id, String net, int layer, Point... points) {
        Track t = new Track();
        t.id = id;
        t.net = net;
        t.layer = layer;
        t.width = .3;
        t.points.addAll(Arrays.asList(points));
        return t;
    }

    private static Project single() {
        Project p = board();
        p.differentialPairs.clear();
        p.components.subList(2, 4).clear();
        p.ports.subList(2, 4).clear();
        Connectivity.rebuild(p);
        p.tracks.add(line("track-single", "USB_P", 0, new Point(5, 15.3), new Point(30, 15.3)));
        return p;
    }

    private static Project routed() {
        Project p = board();
        CopperEditResult r =
                CoupledRouter.route(
                        p,
                        new PairRoutingRequest(
                                "pair-usb",
                                0,
                                Arrays.asList(new Point(5, 15), new Point(30, 15)),
                                Connectivity.padTerminal(p.components.get(0).id, 0),
                                Connectivity.padTerminal(p.components.get(1).id, 0),
                                Connectivity.padTerminal(p.components.get(2).id, 0),
                                Connectivity.padTerminal(p.components.get(3).id, 0),
                                RoutingRequest.Posture.FORTY_FIVE,
                                RoutingRequest.Elbow.FIRST,
                                true,
                                "track-positive",
                                "track-negative",
                                "route-usb"));
        assertTrue(r.issues.toString(), r.ready());
        r.applyTo(p);
        return p;
    }

    private static final class Job {
        final Consumer<DifferentialRoutingController.Outcome> completed;
        final Consumer<Exception> failed;
        final CountDownLatch done = new CountDownLatch(1);
        volatile DifferentialRoutingController.Outcome result;
        volatile Exception failure;
        volatile boolean offMain;
        boolean delivered;
        Future<?> future;

        Job(Consumer<DifferentialRoutingController.Outcome> completed, Consumer<Exception> failed) {
            this.completed = completed;
            this.failed = failed;
        }

        void deliver() {
            assertSame(Looper.getMainLooper(), Looper.myLooper());
            delivered = true;
            if (failure != null) failed.accept(failure);
            else completed.accept(result);
        }
    }

    private static final class Host implements DifferentialRoutingController.Host, AutoCloseable {
        final EditorSession session;
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        final Handler main = new Handler(Looper.getMainLooper());
        final List<Job> jobs = new ArrayList<>();
        volatile boolean hold;
        long revision;
        Exception error;
        Project preview;
        int readyPreviews, applyCalls, cancelCalls;
        DifferentialRoutingController controller;

        Host(Project p) {
            session = new EditorSession(p);
        }

        public Project project() {
            return session.project();
        }

        public long revision() {
            return revision;
        }

        public Runnable analyze(
                Supplier<DifferentialRoutingController.Outcome> work,
                Consumer<DifferentialRoutingController.Outcome> completed,
                Consumer<Exception> failed) {
            assertSame(Looper.getMainLooper(), Looper.myLooper());
            Job j = new Job(completed, failed);
            jobs.add(j);
            j.future =
                    executor.submit(
                            () -> {
                                j.offMain = Looper.myLooper() != Looper.getMainLooper();
                                try {
                                    j.result = work.get();
                                } catch (Exception e) {
                                    j.failure = e;
                                } finally {
                                    j.done.countDown();
                                }
                                if (!hold) main.post(j::deliver);
                            });
            return () -> {
                assertSame(Looper.getMainLooper(), Looper.myLooper());
                cancelCalls++;
                j.future.cancel(true);
            };
        }

        public void preview(Project p) {
            assertSame(Looper.getMainLooper(), Looper.myLooper());
            preview = p == null ? null : p.copy();
            if (p != null) readyPreviews++;
        }

        public boolean apply(
                String label, long expected, Project source, Consumer<Project> mutation) {
            applyCalls++;
            if (expected != revision || !ProjectContent.matches(source, project()))
                throw new IllegalArgumentException("Host rejected stale result");
            session.edit(label, mutation);
            revision++;
            return true;
        }

        public void error(Exception e) {
            error = e;
        }

        public void close() {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .runOnMainSync(
                            () -> {
                                if (controller != null) controller.close();
                            });
            main.removeCallbacksAndMessages(null);
            executor.shutdownNow();
        }
    }
}
