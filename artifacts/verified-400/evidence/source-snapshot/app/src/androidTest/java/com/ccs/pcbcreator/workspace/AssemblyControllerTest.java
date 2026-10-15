package com.ccs.pcbcreator.workspace;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;

import static org.hamcrest.Matchers.anything;
import static org.junit.Assert.*;

import android.os.SystemClock;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.ccs.pcbcreator.MainActivity;
import com.ccs.pcbcreator.core.*;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.function.Consumer;

/** Explicit inheritance/empty overrides and DNP must remain real, reversible native choices. */
@RunWith(AndroidJUnit4.class)
public final class AssemblyControllerTest {
    @Test
    public void createVariantSelectsNavigationAndCommitsOnePhysicalNoop() throws Exception {
        Host host = new Host(false);
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            focus(s);
            s.onActivity(a -> new AssemblyController(a, host).editVariant(null));
            field("Variant name", "Economy");
            field("Variant description", "No LED assembly");
            apply();
            s.onActivity(
                    a -> {
                        assertNull(host.error);
                        Project p = host.project();
                        assertEquals(1, p.variants.size());
                        assertEquals(p.variants.get(0).id, host.active);
                        assertEquals(1, host.session.historySize());
                        assertEquals("BASE-MPN", Assembly.resolve(p, host.active).items.get(0).mpn);
                        assertTrue(host.session.undo());
                        assertTrue(host.project().variants.isEmpty());
                    });
        }
    }

    @Test
    public void dnpAndExplicitEmptyMpnArePreservedInsteadOfInheritingBase() throws Exception {
        Host host = new Host(true);
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            focus(s);
            s.onActivity(a -> new AssemblyController(a, host).editComponent("resistor"));
            fit(2);
            onView(withText("Override MPN")).inRoot(isDialog()).perform(scrollTo(), click());
            field("MPN", "");
            apply();
            s.onActivity(
                    a -> {
                        assertNull(host.error);
                        Project p = host.project();
                        AssemblyOverride o = p.variants.get(0).overrides.get("resistor");
                        assertEquals(Boolean.FALSE, o.fitted);
                        assertEquals("", o.mpn);
                        assertNull(o.value);
                        Assembly.Item item = Assembly.resolve(p, host.active).items.get(0);
                        assertFalse(item.fitted);
                        assertEquals("", item.mpn);
                        assertEquals("BASE-MPN", p.component("resistor").mpn);
                        assertEquals(2, p.part(p.component("resistor").libraryId).pads.size());
                        assertEquals(1, host.session.historySize());
                        AssemblyOverride decoded =
                                ProjectCodec.decode(ProjectCodec.encode(p))
                                        .variants
                                        .get(0)
                                        .overrides
                                        .get("resistor");
                        assertEquals("", decoded.mpn);
                        assertEquals(Boolean.FALSE, decoded.fitted);
                        assertTrue(host.session.undo());
                        assertTrue(host.project().variants.get(0).overrides.isEmpty());
                    });
        }
    }

    @Test
    public void returningEveryFieldToInheritanceRemovesTheRowAtomically() throws Exception {
        Host host = new Host(true);
        host.session.edit(
                "Seed",
                p -> {
                    AssemblyOverride o = new AssemblyOverride();
                    o.fitted = false;
                    o.mpn = "";
                    p.variants.get(0).overrides.put("resistor", o);
                });
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            focus(s);
            s.onActivity(a -> new AssemblyController(a, host).editComponent("resistor"));
            fit(0);
            onView(withText("Override MPN")).inRoot(isDialog()).perform(scrollTo(), click());
            apply();
            s.onActivity(
                    a -> {
                        assertNull(host.error);
                        assertTrue(host.project().variants.get(0).overrides.isEmpty());
                        Assembly.Item item =
                                Assembly.resolve(host.project(), host.active).items.get(0);
                        assertTrue(item.fitted);
                        assertEquals("BASE-MPN", item.mpn);
                        assertEquals(2, host.session.historySize());
                        assertTrue(host.session.undo());
                        assertEquals(
                                Boolean.FALSE,
                                host.project().variants.get(0).overrides.get("resistor").fitted);
                    });
        }
    }

    @Test
    public void reservedVariantNameRejectsThenTheSameDraftCanBeRepaired() throws Exception {
        Host host = new Host(false);
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            focus(s);
            s.onActivity(a -> new AssemblyController(a, host).editVariant(null));
            field("Variant name", "Base assembly");
            apply();
            onView(withHint("Variant name")).inRoot(isDialog()).check(matches(isDisplayed()));
            s.onActivity(
                    a -> {
                        assertNotNull(host.error);
                        assertFalse(host.session.canUndo());
                        assertEquals("", host.active);
                        host.error = null;
                    });
            field("Variant name", "Option A");
            apply();
            s.onActivity(
                    a -> {
                        assertNull(host.error);
                        assertEquals("Option A", host.project().variants.get(0).name);
                        assertFalse(host.active.isEmpty());
                        assertEquals(1, host.session.historySize());
                    });
        }
    }

    @Test
    public void cancelAndStaleRevisionLeaveProcurementAndFitUnchanged() throws Exception {
        Host host = new Host(false);
        String before = ProjectCodec.encode(host.project());
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            focus(s);
            s.onActivity(a -> new AssemblyController(a, host).editComponent("resistor"));
            field("Manufacturer", "New supplier");
            onView(withText("Cancel")).inRoot(isDialog()).perform(click());
            s.onActivity(
                    a -> {
                        assertEquals(before, ProjectCodec.encode(host.project()));
                        new AssemblyController(a, host).editComponent("resistor");
                    });
            field("Manufacturer", "Late supplier");
            s.onActivity(a -> host.revision++);
            apply();
            s.onActivity(
                    a -> {
                        assertNotNull(host.error);
                        assertEquals(before, ProjectCodec.encode(host.project()));
                        assertFalse(host.session.canUndo());
                    });
            onView(withText("Cancel")).inRoot(isDialog()).perform(click());
        }
    }

    @Test
    public void baseAssemblyFitValueAndProcurementCommitTogether() throws Exception {
        Host host = new Host(false);
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            focus(s);
            s.onActivity(a -> new AssemblyController(a, host).editComponent("resistor"));
            fit(1);
            field("Value", "2k");
            field("Manufacturer", "Vendor Ω");
            field("Supplier part number", "ABC-12");
            apply();
            s.onActivity(
                    a -> {
                        assertNull(host.error);
                        Component c = host.project().component("resistor");
                        assertFalse(c.fitted);
                        assertEquals("2k", c.value);
                        assertEquals("Vendor Ω", c.manufacturer);
                        assertEquals("ABC-12", c.supplierPartNumber);
                        assertEquals(1, host.session.historySize());
                        assertTrue(host.session.undo());
                        assertTrue(host.project().component("resistor").fitted);
                        assertEquals("1k", host.project().component("resistor").value);
                    });
        }
    }

    @Test
    public void deletingVariantSelectsBaseAndUndoRestoresEveryExplicitChoice() throws Exception {
        Host host = new Host(true);
        host.session.edit(
                "Seed override",
                p -> {
                    AssemblyOverride o = new AssemblyOverride();
                    o.fitted = false;
                    o.value = "2k";
                    p.variants.get(0).overrides.put("resistor", o);
                });
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            focus(s);
            s.onActivity(a -> new AssemblyController(a, host).manage());
            onView(withText("Delete variant")).inRoot(isDialog()).perform(click());
            onView(withText("Delete")).inRoot(isDialog()).perform(click());
            s.onActivity(
                    a -> {
                        assertNull(host.error);
                        assertEquals("", host.active);
                        assertTrue(host.project().variants.isEmpty());
                        assertEquals(2, host.session.historySize());
                        assertTrue(host.session.undo());
                        assertEquals(
                                "2k",
                                host.project().variants.get(0).overrides.get("resistor").value);
                        assertEquals(
                                Boolean.FALSE,
                                host.project().variants.get(0).overrides.get("resistor").fitted);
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

    private static void fit(int position) {
        onView(withContentDescription("Fit choice"))
                .inRoot(isDialog())
                .perform(scrollTo(), click());
        onData(anything()).inRoot(isPlatformPopup()).atPosition(position).perform(click());
    }

    private static void focus(ActivityScenario<MainActivity> scenario) throws Exception {
        long end = SystemClock.uptimeMillis() + 15000;
        boolean[] ready = {false};
        while (SystemClock.uptimeMillis() < end) {
            scenario.onActivity(a -> ready[0] = a.hasWindowFocus());
            if (ready[0]) return;
            SystemClock.sleep(50);
        }
        fail("Activity window not focused");
    }

    private static final class Host implements AssemblyController.Host {
        final EditorSession session;
        String active = "";
        long revision;
        Exception error;

        Host(boolean variant) {
            Project p = Project.blank("Assembly fixture");
            Component c = new Component();
            c.id = "resistor";
            c.reference = "R1";
            c.libraryId = "resistor_axial";
            c.value = "1k";
            c.mpn = "BASE-MPN";
            c.x = 20;
            c.y = 20;
            p.components.add(c);
            if (variant) {
                AssemblyVariant v = new AssemblyVariant();
                v.id = "option";
                v.name = "Option";
                p.variants.add(v);
                active = v.id;
            }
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
        public String selectedVariant() {
            return active;
        }

        @Override
        public void selectVariant(String id) {
            Assembly.resolve(project(), id);
            active = id;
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
