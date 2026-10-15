package com.ccs.pcbcreator;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static org.hamcrest.Matchers.anything;
import static org.junit.Assert.*;

import android.content.Context;
import android.os.SystemClock;
import android.widget.ListView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.data.ProjectRepository;
import com.ccs.pcbcreator.ui.BoardCanvas;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;

/** Native workflow proof: page state is separate from undoable electrical document state. */
@RunWith(AndroidJUnit4.class)
public final class SchematicWorkflowTest {
    @Test
    public void createChildPlaceComponentRecreateAndUndoKeepSheetIdentity() throws Exception {
        prepare(Project.demo());
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            await(scenario);
            command("Schematic sheets");
            onView(withText("New child sheet")).perform(click());
            onView(withHint("Sheet name")).perform(replaceText("Power stage"), closeSoftKeyboard());
            onView(withText("Apply")).perform(click());
            String[] sheet = new String[1];
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertEquals(1, p.sheets.size());
                        sheet[0] = p.sheets.get(0).id;
                        assertEquals(sheet[0], field(a, "activeSheet", String.class));
                        assertEquals(sheet[0], field(a, "canvas", BoardCanvas.class).getSheet());
                    });
            command("Component library");
            onView(withHint("Search components or footprints"))
                    .perform(replaceText("Resistor"), closeSoftKeyboard());
            row(0);
            scenario.onActivity(a -> a.onTap(20, 20));
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertEquals(4, p.components.size());
                        assertEquals(sheet[0], p.components.get(3).sheetId);
                    });
            scenario.recreate();
            await(scenario);
            scenario.onActivity(a -> assertEquals(sheet[0], field(a, "activeSheet", String.class)));
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    a -> {
                        assertEquals(3, session(a).project().components.size());
                        assertEquals(1, session(a).project().sheets.size());
                        assertEquals(sheet[0], field(a, "activeSheet", String.class));
                    });
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    a -> {
                        assertTrue(session(a).project().sheets.isEmpty());
                        assertEquals("", field(a, "activeSheet", String.class));
                        assertEquals("", field(a, "canvas", BoardCanvas.class).getSheet());
                    });
        }
    }

    @Test
    public void junctionSplitAndTerminalWireAreSingleUndoTransactions() throws Exception {
        Project project = Project.demo();
        prepare(project);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            await(scenario);
            command("Explicit wire junction");
            scenario.onActivity(a -> a.onTap(20, 20));
            String[] junction = new String[1];
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertEquals(1, p.junctions.size());
                        assertEquals(4, p.wires.size());
                        junction[0] = p.junctions.get(0).id;
                        assertEquals("VCC", p.junctions.get(0).net);
                        assertEquals(1, session(a).historySize());
                    });
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    a -> {
                        assertTrue(session(a).project().junctions.isEmpty());
                        assertEquals(3, session(a).project().wires.size());
                    });
            onView(withText("Redo")).perform(scrollTo(), click());
            onView(withText("Wire")).perform(scrollTo(), click());
            scenario.onActivity(
                    a -> {
                        a.onJunction(junction[0]);
                        a.onPin(project.components.get(1).id, "1");
                    });
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertEquals(5, p.wires.size());
                        Wire added = p.wires.get(4);
                        assertEquals(junction[0], added.fromJunction);
                        assertEquals("", added.fromComponent);
                        assertEquals("VCC", added.net);
                        assertEquals(2, session(a).historySize());
                    });
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(a -> assertEquals(4, session(a).project().wires.size()));
        }
    }

    @Test
    public void parentChildWizardJoinsChosenPinsOnlyAfterFinalApplyAndUndoSeparates()
            throws Exception {
        Project project = Project.blank("Hierarchy fixture");
        SchematicSheet child = new SchematicSheet();
        child.name = "Power";
        project.sheets.add(child);
        Component root = component("R1", "", 20), leaf = component("R2", child.id, 30);
        project.components.add(root);
        project.components.add(leaf);
        NetPort first = local(root, "DATA"), second = local(leaf, "DATA");
        project.ports.add(first);
        project.ports.add(second);
        Connectivity.rebuild(project);
        assertNotEquals(root.pinNets.get("1"), leaf.pinNets.get("1"));
        prepare(project);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            await(scenario);
            command("Sheet interfaces");
            row(0);
            onView(withHint("Interface name"))
                    .perform(replaceText("POWER_LINK"), closeSoftKeyboard());
            onView(withText("Apply")).perform(click());
            row(0);
            row(0);
            row(0); // parent component, R1, pin 1
            row(0);
            row(0);
            row(0); // child component, R2, pin 1
            onView(withText("Connect sheet interfaces")).check(matches(isDisplayed()));
            scenario.onActivity(a -> assertTrue(session(a).project().hierarchicalPorts.isEmpty()));
            onView(withText("Apply")).perform(click());
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertEquals(1, p.hierarchicalPorts.size());
                        assertEquals(
                                p.components.get(0).pinNets.get("1"),
                                p.components.get(1).pinNets.get("1"));
                        assertEquals("DATA", p.ports.get(0).name);
                        assertEquals("DATA", p.ports.get(1).name);
                        assertEquals(1, session(a).historySize());
                    });
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertTrue(p.hierarchicalPorts.isEmpty());
                        assertNotEquals(
                                p.components.get(0).pinNets.get("1"),
                                p.components.get(1).pinNets.get("1"));
                    });
        }
    }

    @Test
    public void thermalPropertiesRejectInvalidDraftRetainFormAndPersistValidSettings()
            throws Exception {
        Project project = Project.demo();
        Zone zone = new Zone();
        zone.net = "GND";
        zone.points.add(new Point(1, 1));
        zone.points.add(new Point(59, 1));
        zone.points.add(new Point(59, 39));
        zone.points.add(new Point(1, 39));
        project.zones.add(zone);
        prepare(project);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            await(scenario);
            scenario.onActivity(a -> a.onSelect(zone.id));
            onView(withText("Properties")).perform(scrollTo(), click());
            onView(withText("Thermal relief pad connection")).perform(scrollTo(), click());
            onView(withHint("Spoke width (mm)"))
                    .perform(scrollTo(), replaceText("0.001"), closeSoftKeyboard());
            onView(withText("Apply")).perform(click());
            onView(withText("OK")).perform(click());
            onView(withHint("Spoke width (mm)")).check(matches(isDisplayed()));
            scenario.onActivity(
                    a -> {
                        assertFalse(session(a).canUndo());
                        assertEquals(
                                Zone.ConnectionMode.SOLID,
                                session(a).project().zones.get(0).connectionMode);
                    });
            onView(withHint("Spoke width (mm)")).perform(replaceText("0.4"), closeSoftKeyboard());
            onView(withHint("Thermal gap (mm)"))
                    .perform(scrollTo(), replaceText("0.3"), closeSoftKeyboard());
            onView(withText("Apply")).perform(click());
            scenario.onActivity(
                    a -> {
                        Zone saved = session(a).project().zones.get(0);
                        assertEquals(Zone.ConnectionMode.THERMAL, saved.connectionMode);
                        assertEquals(.4, saved.thermalSpokeWidth, 0);
                        assertEquals(.3, saved.thermalGap, 0);
                        assertEquals(1, session(a).historySize());
                        assertEquals(
                                Zone.ConnectionMode.THERMAL,
                                ProjectCodec.decode(ProjectCodec.encode(session(a).project()))
                                        .zones
                                        .get(0)
                                        .connectionMode);
                    });
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    a ->
                            assertEquals(
                                    Zone.ConnectionMode.SOLID,
                                    session(a).project().zones.get(0).connectionMode));
        }
    }

    @Test
    public void wireInspectorRetainsRejectedDraftAndRenamesLocalScopeWithCopper() throws Exception {
        Project project = Project.blank("Local net inspector");
        Component a = component("R1", "", 20), b = component("R2", "", 40);
        project.components.add(a);
        project.components.add(b);
        Wire wire = new Wire();
        wire.fromComponent = a.id;
        wire.fromPin = "2";
        wire.toComponent = b.id;
        wire.toPin = "1";
        project.wires.add(wire);
        NetPort owner = local(a, "DATA");
        owner.pin = "2";
        project.ports.add(owner);
        Connectivity.rebuild(project);
        String original = wire.net;
        Track track = new Track();
        track.net = original;
        track.points.add(new Point(10, 10));
        track.points.add(new Point(15, 10));
        project.tracks.add(track);
        prepare(project);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            await(scenario);
            scenario.onActivity(activity -> activity.onSelect(wire.id));
            onView(withText("Properties")).perform(scrollTo(), click());
            onView(withHint("Net name"))
                    .perform(
                            replaceText(new String(new char[129]).replace((char) 0, 'X')),
                            closeSoftKeyboard());
            onView(withText("Apply")).perform(click());
            onView(withText("Could not complete operation")).check(matches(isDisplayed()));
            onView(withText("OK")).perform(click());
            onView(withHint("Net name")).check(matches(isDisplayed()));
            scenario.onActivity(
                    activity -> {
                        assertFalse(session(activity).canUndo());
                        assertEquals(original, session(activity).project().wires.get(0).net);
                    });
            onView(withHint("Net name")).perform(replaceText("BUS_DATA"), closeSoftKeyboard());
            onView(withText("Apply")).perform(click());
            scenario.onActivity(
                    activity -> {
                        Project p = session(activity).project();
                        assertEquals("BUS_DATA", p.ports.get(0).name);
                        assertEquals(NetPort.LOCAL, p.ports.get(0).scope);
                        assertNotEquals(original, p.wires.get(0).net);
                        assertTrue(p.wires.get(0).net.startsWith("N$L"));
                        assertEquals(p.wires.get(0).net, p.tracks.get(0).net);
                        assertEquals(1, session(activity).historySize());
                    });
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    activity ->
                            assertEquals(original, session(activity).project().tracks.get(0).net));
        }
    }

    private static Component component(String ref, String sheet, double x) {
        Component c = new Component();
        c.reference = ref;
        c.sheetId = sheet;
        c.x = c.sx = x;
        c.y = c.sy = 20;
        return c;
    }

    private static NetPort local(Component c, String name) {
        NetPort p = new NetPort();
        p.scope = NetPort.LOCAL;
        p.sheetId = c.sheetId;
        p.componentId = c.id;
        p.pin = "1";
        p.name = name;
        return p;
    }

    private static void prepare(Project p) throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ProjectRepository repository = new ProjectRepository(context);
        repository.save(p);
        assertTrue(
                context.getSharedPreferences("workspace", Context.MODE_PRIVATE)
                        .edit()
                        .putString("lastProject", p.id)
                        .putString("lastSheet", "")
                        .putFloat("grid", 1)
                        .commit());
    }

    private static void command(String name) {
        onView(withText("Commands")).perform(click());
        onView(withHint("Search commands")).perform(replaceText(name), closeSoftKeyboard());
        row(0);
    }

    private static void row(int index) {
        onData(anything())
                .inAdapterView(isAssignableFrom(ListView.class))
                .atPosition(index)
                .perform(click());
    }

    private static void await(ActivityScenario<MainActivity> scenario) throws Exception {
        boolean landscape =
                "true".equals(InstrumentationRegistry.getArguments().getString("pcbLandscape"));
        if (landscape)
            scenario.onActivity(
                    activity ->
                            activity.setRequestedOrientation(
                                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
        String expectedFont = InstrumentationRegistry.getArguments().getString("pcbFontScale");
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] ready = new boolean[1];
        do {
            scenario.onActivity(
                    activity ->
                            ready[0] =
                                    session(activity) != null
                                            && field(activity, "canvas", BoardCanvas.class)
                                                            .getWidth()
                                                    > 0
                                            && (!landscape
                                                    || activity.getResources()
                                                                    .getConfiguration()
                                                                    .orientation
                                                            == android.content.res.Configuration
                                                                    .ORIENTATION_LANDSCAPE)
                                            && (expectedFont == null
                                                    || Math.abs(
                                                                    activity.getResources()
                                                                                    .getConfiguration()
                                                                                    .fontScale
                                                                            - Float.parseFloat(
                                                                                    expectedFont))
                                                            < .01f));
            if (ready[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Workspace did not become ready with the requested orientation/font scale");
    }

    private static EditorSession session(MainActivity a) {
        return field(a, "session", EditorSession.class);
    }

    private static <T> T field(Object o, String name, Class<T> type) {
        try {
            Field f = o.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return type.cast(f.get(o));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
