package com.ccs.pcbcreator.workspace;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;

import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.*;

import android.os.SystemClock;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.ccs.pcbcreator.MainActivity;
import com.ccs.pcbcreator.core.*;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.function.Consumer;

/**
 * Real native forms verify bounded drafts, atomic history, orphan-layer protection and policies.
 */
@RunWith(AndroidJUnit4.class)
public final class BoardPolicyControllerTest {
    @Test
    public void nominalFourLayerStackCommitsOnceAndUndoRestoresLegacy() throws Exception {
        Host host = new Host(Project.blank("Stack"));
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            focus(scenario);
            scenario.onActivity(a -> new BoardPolicyController(a, host).showNominalStack());
            field("Even copper count (2..32)", "4");
            field("Total thickness (mm)", "1,8");
            apply();
            scenario.onActivity(
                    a -> {
                        assertNull(host.error);
                        assertEquals(1, host.session.historySize());
                        assertEquals(4, host.project().copperLayers);
                        assertEquals(1.8, Layers.of(host.project()).thickness, 1e-9);
                        assertEquals(
                                java.util.Arrays.asList(0, 2, 3, 1),
                                Layers.of(host.project()).physicalOrder);
                        assertEquals(
                                4,
                                ProjectCodec.decode(ProjectCodec.encode(host.project()))
                                        .copperLayers);
                        assertTrue(host.session.undo());
                        assertNull(host.project().stackup);
                        assertEquals(2, host.project().copperLayers);
                        assertTrue(host.session.redo());
                        assertEquals(4, host.project().copperLayers);
                    });
        }
    }

    @Test
    public void usedInnerLayerShrinkRejectsAndRetainsEditableDraft() throws Exception {
        Project p = Project.blank("Used inner");
        Layers.setStack(p, LayerStack.nominal(4, 1.6));
        Track tr = new Track();
        tr.layer = 2;
        tr.points.add(new Point(10, 10));
        tr.points.add(new Point(20, 10));
        p.tracks.add(tr);
        Host host = new Host(p);
        String before = ProjectCodec.encode(host.project());
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            focus(scenario);
            scenario.onActivity(a -> new BoardPolicyController(a, host).showNominalStack());
            field("Even copper count (2..32)", "2");
            apply();
            onView(allOf(withHint("Even copper count (2..32)"), withText("2")))
                    .inRoot(isDialog())
                    .check(matches(isDisplayed()));
            scenario.onActivity(
                    a -> {
                        assertNotNull(host.error);
                        assertEquals(before, ProjectCodec.encode(host.project()));
                        assertFalse(host.session.canUndo());
                        host.error = null;
                    });
            field("Even copper count (2..32)", "6");
            apply();
            scenario.onActivity(
                    a -> {
                        assertNull(host.error);
                        assertEquals(6, host.project().copperLayers);
                        assertEquals(tr.id, host.project().tracks.get(0).id);
                        assertEquals(2, host.project().tracks.get(0).layer);
                        assertEquals(1, host.session.historySize());
                    });
        }
    }

    @Test
    public void materialAndCopperNamesPersistWithoutImplicitNominalReset() throws Exception {
        Host host = new Host(Project.blank("Authored"));
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            focus(scenario);
            scenario.onActivity(a -> new BoardPolicyController(a, host).showStack());
            onView(allOf(withHint("Copper name"), withText("Top")))
                    .inRoot(isDialog())
                    .perform(scrollTo(), replaceText("Signal top"));
            onView(allOf(withHint("Copper name"), withText("Signal top")))
                    .inRoot(isDialog())
                    .perform(closeSoftKeyboard());
            field("Material", "FR408");
            field("Relative permittivity", "3.66");
            field("Loss tangent", "0.009");
            apply();
            scenario.onActivity(
                    a -> {
                        assertNull(host.error);
                        Project result = host.project();
                        assertEquals("Signal top", result.stackup.copper.get(0).name);
                        assertEquals("FR408", result.stackup.dielectric.get(0).material);
                        assertEquals(3.66, result.stackup.dielectric.get(0).epsilonR, 1e-9);
                        assertEquals(.009, result.stackup.dielectric.get(0).lossTangent, 1e-9);
                        assertEquals(1.6, Layers.of(result).thickness, 1e-9);
                        Project copy = ProjectCodec.decode(ProjectCodec.encode(result));
                        assertEquals("FR408", copy.stackup.dielectric.get(0).material);
                        assertEquals(1, host.session.historySize());
                    });
        }
    }

    @Test
    public void invalidClassCanBeRepairedBelowDefaultWithoutHiddenFloor() throws Exception {
        Project p = Project.blank("Classes");
        p.rules.minTrack = .8;
        Host host = new Host(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            focus(scenario);
            scenario.onActivity(a -> new BoardPolicyController(a, host).editClass(null, true));
            field("Class name", "Fine signals");
            field("Minimum track (mm)", "NaN");
            apply();
            onView(withHint("Class name")).inRoot(isDialog()).check(matches(isDisplayed()));
            scenario.onActivity(
                    a -> {
                        assertNotNull(host.error);
                        assertTrue(host.project().netClasses.isEmpty());
                        assertFalse(host.session.canUndo());
                        host.error = null;
                    });
            field("Minimum track (mm)", "0.15");
            field("Clearance (mm)", "0.1");
            apply();
            scenario.onActivity(
                    a -> {
                        assertNull(host.error);
                        NetClass result = host.project().netClasses.get(0);
                        assertEquals(.15, result.rules.minTrack, 1e-9);
                        assertEquals(.8, host.project().rules.minTrack, 1e-9);
                        assertEquals(1, host.session.historySize());
                    });
        }
    }

    @Test
    public void staleStackDraftCannotReplaceANewerDocument() throws Exception {
        Host host = new Host(Project.blank("Stale"));
        String before = ProjectCodec.encode(host.project());
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            focus(scenario);
            scenario.onActivity(a -> new BoardPolicyController(a, host).showNominalStack());
            field("Even copper count (2..32)", "4");
            scenario.onActivity(a -> host.revision++);
            apply();
            scenario.onActivity(
                    a -> {
                        assertNotNull(host.error);
                        assertTrue(host.error.getMessage().contains("Design changed"));
                        assertEquals(before, ProjectCodec.encode(host.project()));
                        assertFalse(host.session.canUndo());
                    });
            onView(withText("Cancel")).inRoot(isDialog()).perform(click());
        }
    }

    @Test
    public void assigningAndDeletingAClassRestoresDefaultInOneReversibleEdit() throws Exception {
        Project p = Project.blank("Bus policy");
        SchematicBus bus =
                BusTopology.alias(
                        "BUS", "", NetPort.GLOBAL, java.util.Collections.singletonList("SIGNAL"));
        bus.points.add(new Point(10, 10));
        bus.points.add(new Point(20, 10));
        p.buses.add(bus);
        Connectivity.rebuild(p);
        NetClass cls = new NetClass();
        cls.id = "fine";
        cls.name = "Fine";
        cls.rules.minTrack = .15;
        p.netClasses.add(cls);
        Host host = new Host(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            focus(scenario);
            scenario.onActivity(a -> new BoardPolicyController(a, host).assignNet("SIGNAL"));
            onView(withText("Fine")).inRoot(isDialog()).perform(click());
            scenario.onActivity(
                    a -> {
                        assertNull(host.error);
                        assertEquals("fine", host.project().netClassAssignments.get("SIGNAL"));
                        assertEquals(
                                .15, NetRules.of(host.project()).forNet("SIGNAL").minTrack, 1e-9);
                        new BoardPolicyController(a, host).showClassActions("fine");
                    });
            onView(withText("Delete and return assigned nets to Default"))
                    .inRoot(isDialog())
                    .perform(click());
            onView(withText("Delete")).inRoot(isDialog()).perform(click());
            scenario.onActivity(
                    a -> {
                        assertNull(host.error);
                        assertTrue(host.project().netClasses.isEmpty());
                        assertTrue(host.project().netClassAssignments.isEmpty());
                        assertEquals(2, host.session.historySize());
                        assertTrue(host.session.undo());
                        assertEquals("fine", host.project().netClassAssignments.get("SIGNAL"));
                        assertEquals(1, host.project().netClasses.size());
                    });
        }
    }

    @Test
    public void cancellingStackDraftDoesNotAuthorMetadataOrHistory() throws Exception {
        Host host = new Host(Project.blank("Cancel"));
        String before = ProjectCodec.encode(host.project());
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            focus(scenario);
            scenario.onActivity(a -> new BoardPolicyController(a, host).showNominalStack());
            field("Even copper count (2..32)", "32");
            onView(withText("Cancel")).inRoot(isDialog()).perform(click());
            scenario.onActivity(
                    a -> {
                        assertEquals(before, ProjectCodec.encode(host.project()));
                        assertFalse(host.session.canUndo());
                        assertNull(host.error);
                    });
        }
    }

    private static void field(String hint, String value) {
        onView(withHint(hint))
                .inRoot(isDialog())
                .perform(scrollTo(), replaceText(value), closeSoftKeyboard());
    }

    private static void apply() {
        onView(withText("Apply")).inRoot(isDialog()).perform(click());
    }

    private static void focus(ActivityScenario<MainActivity> scenario) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 15000;
        boolean[] ready = {false};
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(a -> ready[0] = a.hasWindowFocus());
            if (ready[0]) return;
            SystemClock.sleep(50);
        }
        fail("Native Activity did not gain window focus");
    }

    private static final class Host implements BoardPolicyController.Host {
        final EditorSession session;
        long revision;
        Exception error;

        Host(Project p) {
            session = new EditorSession(p);
        }

        @Override
        public Project project() {
            return session.project();
        }

        @Override
        public long revision() {
            return revision;
        }

        @Override
        public boolean edit(String label, Consumer<Project> mutation) {
            try {
                session.edit(label, mutation);
                revision++;
                return true;
            } catch (Exception e) {
                error = e;
                return false;
            }
        }

        @Override
        public void error(Exception e) {
            error = e;
        }
    }
}
