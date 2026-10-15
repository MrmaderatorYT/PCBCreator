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
import android.graphics.PointF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.widget.ListView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.data.ProjectRepository;
import com.ccs.pcbcreator.ui.BoardCanvas;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.*;

/**
 * Actual workspace menus, pointer snapping, bounded worker, preview and retained document history.
 */
@RunWith(AndroidJUnit4.class)
public final class InteractiveRoutingWorkflowTest {
    private long lastTouch;

    @Test
    public void offGridPhysicalPadsOnInnerLayerPreviewWithoutSavingThenUndoOnce() throws Exception {
        Project original = fixture();
        prepare(original);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Interactive copper route");
            onView(withText("Layers")).perform(click());
            row(1);
            scenario.onActivity(
                    a -> assertEquals(2, field(a, "activeLayer", Integer.class).intValue()));
            padTap(scenario, original, "start");
            padTap(scenario, original, "end");
            preview();
            scenario.onActivity(
                    a -> {
                        assertTrue(session(a).project().tracks.isEmpty());
                        assertFalse(session(a).canUndo());
                        Project displayed =
                                field(
                                        field(a, "canvas", BoardCanvas.class),
                                        "project",
                                        Project.class);
                        assertEquals(1, displayed.tracks.size());
                        assertEquals(2, displayed.tracks.get(0).layer);
                        assertEquals(
                                original.component("start").x,
                                displayed.tracks.get(0).points.get(0).x,
                                1e-8);
                        assertEquals(
                                original.component("start").y,
                                displayed.tracks.get(0).points.get(0).y,
                                1e-8);
                    });
            onView(withText("Apply route")).inRoot(isDialog()).perform(click());
            history(scenario, 1);
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        Track t = p.tracks.get(0);
                        assertEquals("SIG", t.net);
                        assertEquals(2, t.layer);
                        assertEquals(0, p.vias.size());
                        assertEquals(
                                original.component("end").x,
                                t.points.get(t.points.size() - 1).x,
                                1e-8);
                        assertEquals(
                                original.component("end").y,
                                t.points.get(t.points.size() - 1).y,
                                1e-8);
                        Connectivity.PhysicalSnapshot physical =
                                Connectivity.physicalSnapshot(p, ZoneFiller.fill(p));
                        String start =
                                Connectivity.terminalKeyForPad(
                                        p,
                                        "start",
                                        "1",
                                        new Point(p.component("start").x, p.component("start").y),
                                        2);
                        String end =
                                Connectivity.terminalKeyForPad(
                                        p,
                                        "end",
                                        "1",
                                        new Point(p.component("end").x, p.component("end").y),
                                        2);
                        assertEquals(
                                physical.terminals.get(start).group,
                                physical.terminals.get(end).group);
                    });
            scenario.recreate();
            ready(scenario);
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    a -> assertTrue(ProjectContent.matches(original, session(a).project())));
            onView(withText("Redo")).perform(scrollTo(), click());
            scenario.onActivity(a -> assertEquals(1, session(a).project().tracks.size()));
        }
    }

    @Test
    public void ninetyDegreeChoiceProducesOnlyOrthogonalCopperInTheRealWorkspace()
            throws Exception {
        Project p = fixture();
        prepare(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Interactive copper route");
            padTap(scenario, p, "start");
            padTap(scenario, p, "end");
            onView(withContentDescription("Route angles"))
                    .inRoot(isDialog())
                    .perform(scrollTo(), click());
            onData(anything()).inRoot(isPlatformPopup()).atPosition(1).perform(click());
            preview();
            onView(withText("Apply route")).inRoot(isDialog()).perform(click());
            history(scenario, 1);
            scenario.onActivity(
                    a -> {
                        List<Point> points = session(a).project().tracks.get(0).points;
                        for (int i = 1; i < points.size(); i++)
                            assertTrue(
                                    Math.abs(points.get(i).x - points.get(i - 1).x) < 1e-8
                                            || Math.abs(points.get(i).y - points.get(i - 1).y)
                                                    < 1e-8);
                    });
        }
    }

    @Test
    public void cancellingPreviewRestoresTheRealCanvasAndDoesNotCreateHistory() throws Exception {
        Project p = fixture();
        prepare(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Interactive copper route");
            padTap(scenario, p, "start");
            padTap(scenario, p, "end");
            preview();
            onView(withText("Cancel")).inRoot(isDialog()).perform(click());
            scenario.onActivity(
                    a -> {
                        assertTrue(ProjectContent.matches(p, session(a).project()));
                        assertFalse(session(a).canUndo());
                        assertTrue(
                                ProjectContent.matches(
                                        p,
                                        field(
                                                field(a, "canvas", BoardCanvas.class),
                                                "project",
                                                Project.class)));
                    });
        }
    }

    @Test
    public void differentNetDestinationPreservesTheFirstChoiceWithoutCopperOrHistory()
            throws Exception {
        Project p = fixture();
        Via other = new Via();
        other.id = "other";
        other.net = "OTHER";
        other.x = 42;
        other.y = 30;
        p.vias.add(other);
        prepare(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Interactive copper route");
            padTap(scenario, p, "start");
            tap(scenario, 42, 30);
            onView(withText("Could not complete operation"))
                    .inRoot(isDialog())
                    .check(matches(isDisplayed()));
            scenario.onActivity(
                    a -> {
                        assertNotNull(field(a, "interactiveStart", Object.class));
                        assertFalse(session(a).canUndo());
                        assertTrue(ProjectContent.matches(p, session(a).project()));
                    });
            onView(withText("OK")).inRoot(isDialog()).perform(click());
            padTap(scenario, p, "end");
            preview();
            onView(withText("Cancel")).inRoot(isDialog()).perform(click());
        }
    }

    @Test
    public void changingTheDocumentAfterStartCannotRouteFromOldCoordinates() throws Exception {
        Project p = fixture();
        prepare(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Interactive copper route");
            padTap(scenario, p, "start");
            scenario.onActivity(a -> a.onMove("start", 12.301, 8.302));
            String[] changed = {null};
            scenario.onActivity(a -> changed[0] = ProjectCodec.encode(session(a).project()));
            padTap(scenario, p, "end");
            onView(withText("Could not complete operation"))
                    .inRoot(isDialog())
                    .check(matches(isDisplayed()));
            scenario.onActivity(
                    a -> {
                        assertNull(field(a, "interactiveStart", Object.class));
                        assertEquals(1, session(a).historySize());
                        assertEquals(changed[0], ProjectCodec.encode(session(a).project()));
                        assertTrue(session(a).project().tracks.isEmpty());
                    });
            onView(withText("OK")).inRoot(isDialog()).perform(click());
        }
    }

    @Test
    public void layerChangeClearsTheFirstEndpointAndRequiresACompleteNewGesture() throws Exception {
        Project p = fixture();
        prepare(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Interactive copper route");
            padTap(scenario, p, "start");
            onView(withText("Layers")).perform(click());
            row(1);
            scenario.onActivity(
                    a -> {
                        assertNull(field(a, "interactiveStart", Object.class));
                        assertTrue(field(a, "draft", List.class).isEmpty());
                        assertFalse(session(a).canUndo());
                    });
            padTap(scenario, p, "end");
            scenario.onActivity(
                    a -> {
                        assertNotNull(field(a, "interactiveStart", Object.class));
                        assertTrue(session(a).project().tracks.isEmpty());
                    });
            padTap(scenario, p, "start");
            preview();
            onView(withText("Cancel")).inRoot(isDialog()).perform(click());
        }
    }

    private static Project fixture() {
        Project p = Project.blank("Physical route workflow");
        Layers.setStack(p, LayerStack.nominal(4, 1.6));
        Part part =
                new Part(
                        "custom_route_pad",
                        "Single PTH",
                        "Connector",
                        "J",
                        "",
                        4,
                        4,
                        Collections.singletonList(new Pin("1", "1", "passive", 0, 0)),
                        Collections.singletonList(new Pad("1", 0, 0, 1.2, 1.2, .6, true)));
        p.customParts.add(part);
        for (int i = 0; i < 2; i++) {
            Component c = new Component();
            c.id = i == 0 ? "start" : "end";
            c.libraryId = part.id;
            c.reference = "J" + (i + 1);
            c.x = i == 0 ? 10.301 : 26.733;
            c.y = i == 0 ? 8.302 : 17.444;
            c.sx = 10 + i * 20;
            c.sy = 20;
            p.components.add(c);
            NetPort port = new NetPort();
            port.componentId = c.id;
            port.pin = "1";
            port.name = "SIG";
            p.ports.add(port);
        }
        Connectivity.rebuild(p);
        return p;
    }

    private static void prepare(Project p) throws Exception {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        new ProjectRepository(c).save(p);
        assertTrue(
                c.getSharedPreferences("workspace", Context.MODE_PRIVATE)
                        .edit()
                        .putString("lastProject", p.id)
                        .putString("lastSheet", "")
                        .putString("language", "en")
                        .commit());
    }

    private static void command(String text) {
        onView(withText("Commands")).perform(click());
        onView(withHint("Search commands")).perform(replaceText(text), closeSoftKeyboard());
        row(0);
    }

    private static void row(int position) {
        onData(anything())
                .inAdapterView(isAssignableFrom(ListView.class))
                .atPosition(position)
                .perform(click());
    }

    private static void preview() throws Exception {
        onView(withText("Preview route")).inRoot(isDialog()).perform(click());
        long end = SystemClock.uptimeMillis() + 10000;
        do {
            try {
                onView(withContentDescription("Routing result"))
                        .inRoot(isDialog())
                        .check(matches(withText(startsWith("Checked preview"))));
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException waiting) {
                Thread.sleep(25);
            }
        } while (SystemClock.uptimeMillis() < end);
        fail("Real routing worker did not publish a checked preview");
    }

    private static void history(ActivityScenario<MainActivity> s, int count) throws Exception {
        long end = SystemClock.uptimeMillis() + 10000;
        boolean[] good = {false};
        do {
            s.onActivity(a -> good[0] = session(a).historySize() == count);
            if (good[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < end);
        fail("Missing routing history");
    }

    private static void ready(ActivityScenario<MainActivity> s) throws Exception {
        long end = SystemClock.uptimeMillis() + 15000;
        boolean[] good = {false};
        do {
            s.onActivity(
                    a -> {
                        BoardCanvas c = field(a, "canvas", BoardCanvas.class);
                        good[0] =
                                session(a) != null
                                        && a.hasWindowFocus()
                                        && c.getWidth() > 0
                                        && c.getHeight() > 0;
                    });
            if (good[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < end);
        fail("Workspace not ready");
    }

    private void padTap(ActivityScenario<MainActivity> s, Project p, String id) {
        Component c = p.component(id);
        tap(s, c.x, c.y);
    }

    private void tap(ActivityScenario<MainActivity> s, double x, double y) {
        s.onActivity(
                a -> {
                    BoardCanvas c = field(a, "canvas", BoardCanvas.class);
                    PointF px = c.screenPosition(x, y);
                    assertTrue(
                            px.x >= 0 && px.x < c.getWidth() && px.y >= 0 && px.y < c.getHeight());
                    long down = Math.max(SystemClock.uptimeMillis(), lastTouch + 350);
                    MotionEvent
                            press =
                                    MotionEvent.obtain(
                                            down, down, MotionEvent.ACTION_DOWN, px.x, px.y, 0),
                            up =
                                    MotionEvent.obtain(
                                            down, down + 30, MotionEvent.ACTION_UP, px.x, px.y, 0);
                    try {
                        c.dispatchTouchEvent(press);
                        c.dispatchTouchEvent(up);
                    } finally {
                        press.recycle();
                        up.recycle();
                    }
                    lastTouch = down + 30;
                });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private static EditorSession session(MainActivity a) {
        return field(a, "session", EditorSession.class);
    }

    private static <T> T field(Object object, String name, Class<T> type) {
        try {
            Field f = object.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return type.cast(f.get(object));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
