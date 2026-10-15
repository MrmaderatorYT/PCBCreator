package com.ccs.pcbcreator;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;

import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.widget.ListView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.data.ProjectRepository;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.*;

/** Full Design-menu, Main bounded-worker, transient-canvas and real EditorSession publication. */
@RunWith(AndroidJUnit4.class)
public final class DifferentialRoutingWorkflowTest {
    private String previousLanguage, previousProject;
    private SharedPreferences preferences;

    @Before
    public void setup() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        preferences = context.getSharedPreferences("workspace", Context.MODE_PRIVATE);
        previousLanguage = preferences.getString("language", null);
        previousProject = preferences.getString("lastProject", null);
        assertTrue(preferences.edit().putString("language", "en").commit());
    }

    @After
    public void teardown() {
        SharedPreferences.Editor edit = preferences.edit();
        if (previousLanguage == null) edit.remove("language");
        else edit.putString("language", previousLanguage);
        if (previousProject == null) edit.remove("lastProject");
        else edit.putString("lastProject", previousProject);
        assertTrue(edit.commit());
    }

    @Test
    public void designMenuRoutesTheRealPairThenUndoRedoRestoresBothTracksAndDeclarations()
            throws Exception {
        Project fixture = board();
        seed(fixture);
        try (ActivityScenario<MainActivity> scenario = open(fixture.id)) {
            command("Differential pairs");
            onView(withText("USB · USB_P / USB_N")).inRoot(isDialog()).perform(click());
            onView(withText("Route four terminals")).inRoot(isDialog()).perform(click());
            onView(withText("Preview pair route")).inRoot(isDialog()).perform(click());
            awaitReady(scenario);
            scenario.onActivity(
                    a -> {
                        assertEquals(0, session(a).project().tracks.size());
                        assertEquals(0, session(a).historySize());
                    });
            onView(withText("Apply checked edit")).inRoot(isDialog()).perform(click());
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertEquals(2, p.tracks.size());
                        assertEquals(1, p.coupledRoutes.size());
                        assertEquals(1, session(a).historySize());
                        assertTrue(RulesChecker.check(p).stream().noneMatch(Issue::isError));
                    });
            command("Undo");
            scenario.onActivity(
                    a -> assertTrue(ProjectContent.matches(fixture, session(a).project())));
            command("Redo");
            scenario.onActivity(
                    a -> {
                        assertEquals(2, session(a).project().tracks.size());
                        assertEquals(1, session(a).project().coupledRoutes.size());
                    });
        }
    }

    @Test
    public void designMenuMeasuresAndTunesActualSelectedNetAndMaintainsOneUndoStep()
            throws Exception {
        Project fixture = board();
        fixture.differentialPairs.clear();
        fixture.components.subList(2, 4).clear();
        fixture.ports.subList(2, 4).clear();
        Connectivity.rebuild(fixture);
        Track track = new Track();
        track.id = "main-single-track";
        track.net = "USB_P";
        track.width = .3;
        track.points.add(new Point(5, 15.3));
        track.points.add(new Point(30, 15.3));
        fixture.tracks.add(track);
        seed(fixture);
        try (ActivityScenario<MainActivity> scenario = open(fixture.id)) {
            command("Track lengths and tuning");
            onView(withText("USB_P · F.Cu · 1")).inRoot(isDialog()).perform(click());
            select("Length operation", "Tune selected segment");
            select("Route angles", "90°");
            onView(withHint("Target full-path length (mm)"))
                    .inRoot(isDialog())
                    .perform(scrollTo(), replaceText("29"), closeSoftKeyboard());
            onView(withText("Measure / preview tuning")).inRoot(isDialog()).perform(click());
            awaitReady(scenario);
            scenario.onActivity(
                    a -> assertTrue(ProjectContent.matches(fixture, session(a).project())));
            onView(withText("Apply checked edit")).inRoot(isDialog()).perform(click());
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertEquals(1, session(a).historySize());
                        assertEquals(track.id, p.tracks.get(0).id);
                        assertEquals(
                                29,
                                TrackLengths.measure(
                                                p,
                                                Connectivity.padTerminal(p.components.get(0).id, 0),
                                                Connectivity.padTerminal(p.components.get(1).id, 0),
                                                ZoneFiller.fill(p))
                                        .length,
                                1e-8);
                    });
            command("Undo");
            scenario.onActivity(
                    a -> assertTrue(ProjectContent.matches(fixture, session(a).project())));
        }
    }

    @Test
    public void emptyTrackCommandShowsAnExplicitErrorRatherThanCrashingMain() throws Exception {
        Project fixture = board();
        seed(fixture);
        try (ActivityScenario<MainActivity> scenario = open(fixture.id)) {
            command("Track lengths and tuning");
            onView(withText("No tracks to measure or tune"))
                    .inRoot(isDialog())
                    .check(matches(isDisplayed()));
            onView(withText("OK")).inRoot(isDialog()).perform(click());
            scenario.onActivity(
                    a -> {
                        assertEquals(0, session(a).historySize());
                        assertTrue(ProjectContent.matches(fixture, session(a).project()));
                    });
        }
    }

    private void seed(Project p) throws Exception {
        new ProjectRepository(InstrumentationRegistry.getInstrumentation().getTargetContext())
                .save(p);
        assertTrue(preferences.edit().putString("lastProject", p.id).putFloat("grid", 1).commit());
    }

    private static ActivityScenario<MainActivity> open(String id) throws Exception {
        ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        boolean[] ready = {false};
        long end = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < end) {
            scenario.onActivity(
                    a -> {
                        EditorSession session = field(a, "session", EditorSession.class);
                        ready[0] =
                                session != null
                                        && session.project().id.equals(id)
                                        && a.hasWindowFocus();
                    });
            if (ready[0]) return scenario;
            SystemClock.sleep(30);
        }
        scenario.close();
        throw new AssertionError("Fixture did not load");
    }

    private static void awaitReady(ActivityScenario<MainActivity> scenario) throws Exception {
        long end = SystemClock.uptimeMillis() + 20000;
        boolean[] busy = {true};
        while (SystemClock.uptimeMillis() < end) {
            scenario.onActivity(a -> busy[0] = field(a, "calculating", Boolean.class));
            if (!busy[0]) {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                onView(withText("Apply checked edit"))
                        .inRoot(isDialog())
                        .check(matches(isEnabled()));
                return;
            }
            SystemClock.sleep(25);
        }
        throw new AssertionError("Pair/length calculation timed out");
    }

    private static void command(String label) {
        onView(withText("Commands")).perform(click());
        onView(withHint("Search commands"))
                .inRoot(isDialog())
                .perform(replaceText(label), closeSoftKeyboard());
        onData(anything())
                .inAdapterView(isAssignableFrom(ListView.class))
                .atPosition(0)
                .perform(click());
    }

    private static void select(String label, String value) {
        onView(withContentDescription(label)).inRoot(isDialog()).perform(scrollTo(), click());
        onView(withText(value)).inRoot(isPlatformPopup()).perform(click());
    }

    private static EditorSession session(MainActivity a) {
        return field(a, "session", EditorSession.class);
    }

    private static <T> T field(MainActivity a, String name, Class<T> type) {
        try {
            Field field = MainActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return type.cast(field.get(a));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static Project board() {
        Project p = Project.blank("Native main pair/length");
        p.id = "native-main-pair-length-proof";
        p.boardWidth = 40;
        p.boardHeight = 35;
        p.customParts.add(
                new Part(
                        "custom_main_pair",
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
        c.reference = "J" + (p.components.size() + 1);
        c.libraryId = "custom_main_pair";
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
}
