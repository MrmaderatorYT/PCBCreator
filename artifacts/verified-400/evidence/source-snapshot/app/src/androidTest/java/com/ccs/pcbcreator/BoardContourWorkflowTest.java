package com.ccs.pcbcreator;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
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

import com.ccs.pcbcreator.core.BoardCutout;
import com.ccs.pcbcreator.core.BoardGeometry;
import com.ccs.pcbcreator.core.EditorSession;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.ProjectCodec;
import com.ccs.pcbcreator.data.ProjectRepository;
import com.ccs.pcbcreator.workspace.BoardContourController;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Native mechanical drafts must publish one reversible, validated document transaction. */
@RunWith(AndroidJUnit4.class)
public final class BoardContourWorkflowTest {
    private static final String L_SHAPE = "0 0\n60 0\n60 20\n30 20\n30 40\n0 40";
    private static final String CUTOUT = "4 4\n8 4\n8 8\n4 8";

    @Test
    public void concaveOutlinePreservesCutoutSurvivesRecreationAndUndoesOnce() throws Exception {
        Project p = fixture();
        p.cutouts.add(cutout());
        prepare(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Board outline");
            vertices(L_SHAPE);
            onView(withText("Apply")).perform(click());
            awaitHistory(scenario, 1);
            scenario.onActivity(
                    a -> {
                        Project result = session(a).project();
                        assertEquals(6, result.outline.size());
                        assertEquals(p.cutouts.get(0).id, result.cutouts.get(0).id);
                        assertEquals(1, session(a).historySize());
                        assertEquals(1784, BoardGeometry.of(result).area(), 1e-8);
                        assertEquals(
                                6, ProjectCodec.decode(ProjectCodec.encode(result)).outline.size());
                    });
            scenario.recreate();
            ready(scenario);
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    a -> {
                        assertTrue(session(a).project().outline.isEmpty());
                        assertEquals(1, session(a).project().cutouts.size());
                    });
            onView(withText("Redo")).perform(scrollTo(), click());
            scenario.onActivity(a -> assertEquals(6, session(a).project().outline.size()));
        }
    }

    @Test
    public void selfIntersectionRetainsDraftAndNeverChangesHistory() throws Exception {
        Project p = fixture();
        prepare(p);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Board outline");
            String crossed = "0 0\n60 40\n60 0\n0 40";
            vertices(crossed);
            onView(withText("Apply")).perform(click());
            awaitDialog("Could not complete operation");
            onView(withText("OK")).perform(click());
            onView(withHint("X Y vertices")).check(matches(isDisplayed()));
            onView(withText(crossed)).check(matches(isDisplayed()));
            scenario.onActivity(
                    a -> {
                        assertTrue(session(a).project().outline.isEmpty());
                        assertFalse(session(a).canUndo());
                    });
            vertices(L_SHAPE);
            onView(withText("Apply")).perform(click());
            awaitHistory(scenario, 1);
            scenario.onActivity(a -> assertEquals(6, session(a).project().outline.size()));
        }
    }

    @Test
    public void addThenDeleteCutoutUsesStableIdentityAndUndoRestoresMaterialVoid()
            throws Exception {
        prepare(fixture());
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            command("Mechanical cutouts");
            onView(withText("Add cutout")).perform(click());
            vertices(CUTOUT);
            onView(withText("Apply")).perform(click());
            awaitHistory(scenario, 1);
            String[] id = new String[1];
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        id[0] = p.cutouts.get(0).id;
                        assertEquals(2384, BoardGeometry.of(p).area(), 1e-8);
                    });
            command("Mechanical cutouts");
            row(0);
            onView(withText("Delete")).perform(click());
            awaitHistory(scenario, 2);
            scenario.onActivity(a -> assertTrue(session(a).project().cutouts.isEmpty()));
            onView(withText("Undo")).perform(scrollTo(), click());
            scenario.onActivity(
                    a -> {
                        Project p = session(a).project();
                        assertEquals(id[0], p.cutouts.get(0).id);
                        assertEquals(2384, BoardGeometry.of(p).area(), 1e-8);
                    });
        }
    }

    @Test
    public void cancellingPendingValidationRevokesItsPublicationGuard() throws Exception {
        prepare(fixture());
        PendingHost host = new PendingHost();
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            ready(scenario);
            scenario.onActivity(a -> new BoardContourController(a, host).showOutline());
            vertices(L_SHAPE);
            onView(withText("Apply")).perform(click());
            scenario.onActivity(
                    a -> {
                        assertNotNull(host.guard);
                        assertTrue(host.guard.getAsBoolean());
                        assertEquals(37, host.openingRevision);
                        assertEquals(6, host.outline.size());
                    });
            onView(withText("Cancel")).inRoot(isDialog()).perform(click());
            scenario.onActivity(
                    a -> {
                        assertFalse(host.guard.getAsBoolean());
                        host.completed.accept(
                                null); // A worker may finish after the owner dismisses its draft.
                        assertTrue(host.project().outline.isEmpty());
                        assertNull(host.error);
                        assertFalse(session(a).canUndo());
                    });
        }
    }

    private static Project fixture() {
        Project p = Project.blank("Mechanical workflow");
        p.boardWidth = 60;
        p.boardHeight = 40;
        return p;
    }

    private static BoardCutout cutout() {
        BoardCutout c = new BoardCutout();
        c.points.add(new Point(4, 4));
        c.points.add(new Point(8, 4));
        c.points.add(new Point(8, 8));
        c.points.add(new Point(4, 8));
        return c;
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

    private static void command(String name) {
        onView(withText("Commands")).perform(click());
        onView(withHint("Search commands")).perform(replaceText(name), closeSoftKeyboard());
        row(0);
    }

    private static void vertices(String text) {
        onView(withHint("X Y vertices"))
                .inRoot(isDialog())
                .perform(scrollTo(), replaceText(text), closeSoftKeyboard());
    }

    private static void row(int index) {
        onData(anything())
                .inAdapterView(isAssignableFrom(ListView.class))
                .atPosition(index)
                .perform(click());
    }

    private static void ready(ActivityScenario<MainActivity> scenario) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] ready = new boolean[1];
        do {
            scenario.onActivity(a -> ready[0] = session(a) != null && a.hasWindowFocus());
            if (ready[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Workspace did not open");
    }

    private static void awaitHistory(ActivityScenario<MainActivity> scenario, int size)
            throws Exception {
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] reached = new boolean[1];
        do {
            scenario.onActivity(a -> reached[0] = session(a).historySize() == size);
            if (reached[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Contour worker did not publish the expected history transaction");
    }

    private static void awaitDialog(String title) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 10000;
        do {
            try {
                onView(withText(title)).check(matches(isDisplayed()));
                return;
            } catch (androidx.test.espresso.NoMatchingViewException absent) {
                Thread.sleep(25);
            }
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Contour error dialog did not appear");
    }

    private static EditorSession session(MainActivity a) {
        try {
            Field f = MainActivity.class.getDeclaredField("session");
            f.setAccessible(true);
            return (EditorSession) f.get(a);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static final class PendingHost implements BoardContourController.Host {
        BooleanSupplier guard;
        Consumer<Exception> completed;
        List<Point> outline;
        long openingRevision;
        Exception error;

        @Override
        public Project project() {
            return fixture();
        }

        @Override
        public long revision() {
            return 37;
        }

        @Override
        public void submit(
                String label,
                long revision,
                List<Point> outline,
                List<BoardCutout> cutouts,
                BooleanSupplier stillOpen,
                Consumer<Exception> completed) {
            this.openingRevision = revision;
            this.outline = outline;
            this.guard = stillOpen;
            this.completed = completed;
        }

        @Override
        public void error(Exception error) {
            this.error = error;
        }
    }
}
