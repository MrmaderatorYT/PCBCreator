package com.ccs.pcbcreator.workspace;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static org.hamcrest.CoreMatchers.anything;
import static org.hamcrest.CoreMatchers.containsString;
import static org.junit.Assert.*;

import android.app.Activity;
import android.os.SystemClock;
import android.widget.ListView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.ccs.pcbcreator.MainActivity;
import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.Connectivity;
import com.ccs.pcbcreator.core.EditorSession;
import com.ccs.pcbcreator.core.HierarchicalPort;
import com.ccs.pcbcreator.core.NetPort;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.ProjectCodec;
import com.ccs.pcbcreator.core.SchematicSheet;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.function.Consumer;

/** Native controller dialogs use the existing Host boundary without editing MainActivity state. */
@RunWith(AndroidJUnit4.class)
public final class SchematicMovesControllerTest {
    @Test
    public void choosingAndReviewingALocalJoinCommitsOneEditThenActivatesDestination()
            throws Exception {
        RecordingHost host = new RecordingHost(fixture(false));
        String beforeNet = host.project().components.get(0).pinNets.get("1");
        String[] apply = new String[1];
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitFocus(scenario);
            scenario.onActivity(
                    a -> {
                        apply[0] = t(a, "Apply", "Застосувати");
                        new SchematicController(a, host).moveSelection("source");
                    });
            target();
            onView(withText(containsString("• DATA"))).check(matches(isDisplayed()));
            scenario.onActivity(
                    a -> {
                        assertEquals(0, host.edits);
                        assertEquals("", host.activeSheet);
                        assertEquals("", host.project().components.get(0).sheetId);
                    });
            onView(withText(apply[0])).perform(click());
            scenario.onActivity(
                    a -> {
                        assertNull(host.error);
                        assertEquals(1, host.edits);
                        assertEquals(1, host.activations);
                        assertEquals("dest", host.activeSheet);
                        assertEquals(1, host.session.historySize());
                        Project moved = host.project();
                        assertEquals("dest", moved.components.get(0).sheetId);
                        assertEquals(NetPort.LOCAL, moved.ports.get(0).scope);
                        assertEquals(
                                moved.components.get(1).pinNets.get("1"),
                                moved.components.get(0).pinNets.get("1"));
                        assertNotEquals(beforeNet, moved.components.get(0).pinNets.get("1"));
                        assertTrue(host.session.undo());
                        assertEquals("", host.project().components.get(0).sheetId);
                        assertEquals(beforeNet, host.project().components.get(0).pinNets.get("1"));
                    });
        }
    }

    @Test
    public void cancellingFinalReviewChangesNeitherDocumentNorActivePage() throws Exception {
        RecordingHost host = new RecordingHost(fixture(false));
        String encoded = ProjectCodec.encode(host.project());
        String[] cancel = new String[1];
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitFocus(scenario);
            scenario.onActivity(
                    a -> {
                        cancel[0] = t(a, "Cancel", "Скасувати");
                        new SchematicController(a, host).moveSelection("source");
                    });
            target();
            onView(withText(cancel[0])).perform(click());
            scenario.onActivity(
                    a -> {
                        assertEquals(0, host.edits);
                        assertEquals(0, host.activations);
                        assertEquals("", host.activeSheet);
                        assertEquals(encoded, ProjectCodec.encode(host.project()));
                        assertFalse(host.session.canUndo());
                    });
        }
    }

    @Test
    public void invalidParentChildTransferReportsPreflightErrorWithoutCallingEdit()
            throws Exception {
        RecordingHost host = new RecordingHost(fixture(true));
        String encoded = ProjectCodec.encode(host.project());
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitFocus(scenario);
            scenario.onActivity(a -> new SchematicController(a, host).moveSelection("source"));
            target();
            scenario.onActivity(
                    a -> {
                        assertNotNull(host.error);
                        assertTrue(
                                host.error.getMessage(),
                                host.error
                                        .getMessage()
                                        .contains("parent/child interface ROOT_LINK"));
                        assertEquals(0, host.edits);
                        assertEquals(0, host.activations);
                        assertEquals(encoded, ProjectCodec.encode(host.project()));
                    });
        }
    }

    private static void target() {
        onData(anything())
                .inRoot(isDialog())
                .inAdapterView(isAssignableFrom(ListView.class))
                .atPosition(0)
                .perform(click());
    }

    private static void awaitFocus(ActivityScenario<MainActivity> scenario) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] focused = new boolean[1];
        do {
            scenario.onActivity(a -> focused[0] = a.hasWindowFocus());
            if (focused[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Activity did not receive window focus before opening the test-owned dialog");
    }

    private static String t(Activity activity, String en, String uk) {
        return "uk"
                        .equals(
                                activity.getResources()
                                        .getConfiguration()
                                        .getLocales()
                                        .get(0)
                                        .getLanguage())
                ? uk
                : en;
    }

    private static Project fixture(boolean bound) {
        Project p = Project.blank("Controller transfer");
        SchematicSheet sheet = new SchematicSheet();
        sheet.id = "dest";
        sheet.name = "Destination";
        p.sheets.add(sheet);
        Component first = new Component();
        first.id = "source";
        first.reference = "R1";
        first.sx = 20;
        first.sy = 20;
        first.x = 12;
        first.y = 14;
        Component second = new Component();
        second.id = "target";
        second.reference = "R2";
        second.sheetId = "dest";
        second.sx = 40;
        second.sy = 20;
        second.x = 30;
        second.y = 14;
        p.components.add(first);
        p.components.add(second);
        for (Component c : p.components) {
            NetPort port = new NetPort();
            port.componentId = c.id;
            port.pin = "1";
            port.sheetId = c.sheetId;
            port.scope = NetPort.LOCAL;
            port.name = "DATA";
            p.ports.add(port);
        }
        if (bound) {
            HierarchicalPort port = new HierarchicalPort();
            port.name = "ROOT_LINK";
            port.childSheetId = "dest";
            port.parentComponent = first.id;
            port.parentPin = "2";
            port.childComponent = second.id;
            port.childPin = "2";
            p.hierarchicalPorts.add(port);
        }
        Connectivity.rebuild(p);
        return p;
    }

    private static final class RecordingHost implements SchematicController.Host {
        final EditorSession session;
        int edits, activations;
        String activeSheet = "";
        Exception error;

        RecordingHost(Project project) {
            session = new EditorSession(project);
        }

        @Override
        public Project project() {
            return session.project();
        }

        @Override
        public String sheetId() {
            return activeSheet;
        }

        @Override
        public boolean edit(String label, Consumer<Project> change) {
            try {
                session.edit(label, change);
                edits++;
                return true;
            } catch (Exception rejected) {
                error(rejected);
                return false;
            }
        }

        @Override
        public void activateSheet(String id) {
            activeSheet = id;
            activations++;
        }

        @Override
        public void error(Exception error) {
            this.error = error;
        }
    }
}
