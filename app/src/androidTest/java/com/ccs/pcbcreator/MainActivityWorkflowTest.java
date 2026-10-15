package com.ccs.pcbcreator;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.longClick;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static org.hamcrest.Matchers.anything;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.PointF;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ListView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.Component;
import com.ccs.pcbcreator.core.EditorSession;
import com.ccs.pcbcreator.core.Geometry;
import com.ccs.pcbcreator.core.Library;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.ProjectCodec;
import com.ccs.pcbcreator.data.ProjectRepository;
import com.ccs.pcbcreator.ui.BoardCanvas;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end native editing and internal document durability, independent of external providers.
 */
@RunWith(AndroidJUnit4.class)
public final class MainActivityWorkflowTest {
    private long lastTouchTime;

    @Test
    public void malformedUtf8ImportFailsWithoutReplacingDocumentText() throws Exception {
        byte[][] invalid = {
            new byte[] {(byte) 0xc0, (byte) 0xaf},
            new byte[] {(byte) 0xc3},
            new byte[] {(byte) 0xed, (byte) 0xa0, (byte) 0x80},
            new byte[] {(byte) 0xff}
        };
        for (byte[] bytes : invalid) {
            try {
                ProjectRepository.read(new java.io.ByteArrayInputStream(bytes));
                fail("Malformed UTF-8 was silently replaced");
            } catch (java.nio.charset.CharacterCodingException expected) {
                assertNotNull(expected);
            }
        }
        String unicode = "Схема: Ω, µ, 😀";
        assertEquals(
                unicode,
                ProjectRepository.read(
                        new java.io.ByteArrayInputStream(
                                unicode.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    public void rejectedNativeRoutePreservesDraftAndDoesNotCreateHistory() throws Exception {
        resetWorkspace();
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitWorkspace(scenario);
            String[] before = new String[1];
            Point[] start = new Point[1];
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        before[0] = ProjectCodec.encode(project);
                        assertFalse(session(activity).canUndo());
                        Component connector = project.components.get(0);
                        start[0] =
                                Geometry.padPosition(
                                        connector, project.part(connector.libraryId).pad("1"));
                    });
            command(local("Copper track", "Мідна доріжка"));
            canvasTap(scenario, start[0].x, start[0].y);
            canvasTap(scenario, -1, 10);
            onView(withText(local("Finish", "Завершити"))).perform(scrollTo(), click());
            awaitCopper(scenario);
            onView(withText(local("Copper edit rejected", "Зміну міді відхилено")))
                    .check(
                            androidx.test.espresso.assertion.ViewAssertions.matches(
                                    androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            onView(withText(local("Close", "Закрити"))).perform(click());
            scenario.onActivity(
                    activity -> {
                        assertEquals(before[0], ProjectCodec.encode(session(activity).project()));
                        assertFalse(session(activity).canUndo());
                        List<?> draft = field(activity, "draft", List.class);
                        assertTrue(draft.size() >= 2);
                        assertEquals("route", field(activity, "tool", String.class));
                        assertEquals("VCC", field(activity, "routeNet", String.class));
                    });
        }
    }

    @Test
    public void nativeLayerTransitionRejectsOtherNetViaWithoutPartialTrackOrLayerChange()
            throws Exception {
        resetWorkspace();
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitWorkspace(scenario);
            String[] before = new String[1];
            Point[] start = new Point[1];
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        before[0] = ProjectCodec.encode(project);
                        Component connector = project.components.get(0);
                        start[0] =
                                Geometry.padPosition(
                                        connector, project.part(connector.libraryId).pad("1"));
                        assertEquals(0, field(activity, "activeLayer", Integer.class).intValue());
                    });
            command(local("Copper track", "Мідна доріжка"));
            canvasTap(scenario, start[0].x, start[0].y);
            // Existing LED copper passes through (36, 14); a VCC via here violates both layers.
            canvasTap(scenario, 36, 14);
            onView(withText(local("Layers", "Шари"))).perform(click());
            onData(anything())
                    .inAdapterView(isAssignableFrom(ListView.class))
                    .atPosition(1)
                    .perform(click());
            awaitCopper(scenario);
            onView(withText(local("Copper edit rejected", "Зміну міді відхилено")))
                    .check(
                            androidx.test.espresso.assertion.ViewAssertions.matches(
                                    androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            onView(withText(local("Close", "Закрити"))).perform(click());
            scenario.onActivity(
                    activity -> {
                        assertEquals(before[0], ProjectCodec.encode(session(activity).project()));
                        assertFalse(session(activity).canUndo());
                        assertEquals(0, field(activity, "activeLayer", Integer.class).intValue());
                        assertTrue(field(activity, "draft", List.class).size() >= 2);
                        assertEquals(0, session(activity).project().vias.size());
                    });
        }
    }

    @Test
    public void authoredLibrarySaveEditPlacementUndoAndBackupKeepEmbeddedDefinition()
            throws Exception {
        resetWorkspace();
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitWorkspace(scenario);
            command(local("New project", "Новий проєкт"));
            onView(withHint(local("Project name", "Назва проєкту")))
                    .perform(replaceText("Custom library workflow"), closeSoftKeyboard());
            onView(withText(local("Apply", "Застосувати"))).perform(click());
            awaitProject(scenario, "Custom library workflow");
            command(local("Create symbol and footprint", "Створити символ і корпус"));
            onView(withTagValue(is("library.name")))
                    .perform(replaceText("Native sensor"), closeSoftKeyboard());
            onView(withTagValue(is("library.prefix")))
                    .perform(scrollTo(), replaceText("S"), closeSoftKeyboard());
            onView(withTagValue(is("library.value")))
                    .perform(scrollTo(), replaceText("2.5V"), closeSoftKeyboard());
            onView(withTagValue(is("library.width")))
                    .perform(scrollTo(), replaceText("6"), closeSoftKeyboard());
            onView(withTagValue(is("library.save"))).perform(click());
            String[] definitionId = new String[1];
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        assertEquals(1, project.customParts.size());
                        definitionId[0] = project.customParts.get(0).id;
                    });
            choosePart("Native sensor", false);
            canvasTap(scenario, 25, 25);
            scenario.onActivity(
                    activity -> {
                        Component component = session(activity).project().components.get(0);
                        assertEquals(definitionId[0], component.libraryId);
                        assertEquals("S1", component.reference);
                        assertEquals("2.5V", component.value);
                    });
            choosePart("Native sensor", true);
            onData(anything())
                    .inAdapterView(isAssignableFrom(ListView.class))
                    .atPosition(2)
                    .perform(click());
            onView(withTagValue(is("library.value")))
                    .perform(scrollTo(), replaceText("3.3V"), closeSoftKeyboard());
            onView(withTagValue(is("library.width")))
                    .perform(scrollTo(), replaceText("7.5"), closeSoftKeyboard());
            onView(withTagValue(is("library.save"))).perform(click());
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        assertEquals(7.5, project.part(definitionId[0]).width, .0001);
                        assertEquals("2.5V", project.components.get(0).value);
                    });
            command(local("Undo", "Скасувати"));
            scenario.onActivity(
                    activity ->
                            assertEquals(
                                    6,
                                    session(activity).project().part(definitionId[0]).width,
                                    .0001));
            command(local("Redo", "Повторити"));
            choosePart("Native sensor", false);
            canvasTap(scenario, 45, 25);
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        assertEquals(2, project.components.size());
                        assertEquals("S2", project.components.get(1).reference);
                        assertEquals("3.3V", project.components.get(1).value);
                        Project restored = ProjectCodec.decode(ProjectCodec.encode(project));
                        assertEquals(ProjectCodec.encode(project), ProjectCodec.encode(restored));
                        assertEquals(
                                7.5,
                                restored.part(restored.components.get(0).libraryId).width,
                                .0001);
                    });
            scenario.recreate();
            awaitWorkspace(scenario);
            command(local("Undo", "Скасувати"));
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        assertEquals(1, project.components.size());
                        assertEquals(7.5, project.part(definitionId[0]).width, .0001);
                    });
            command(local("Redo", "Повторити"));
            scenario.onActivity(
                    activity -> assertEquals(2, session(activity).project().components.size()));
        }
    }

    @Test
    public void createPlaceConnectEditUndoRedoAndRecreate() throws Exception {
        // A workflow fixture starts independently of documents left by prior emulator QA.
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(
                context.getSharedPreferences("workspace", Context.MODE_PRIVATE)
                        .edit()
                        .remove("lastProject")
                        .commit());
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitWorkspace(scenario);
            String name = "Native workflow " + UUID.randomUUID().toString().substring(0, 8);
            command(local("New project", "Новий проєкт"));
            onView(withHint(local("Project name", "Назва проєкту")))
                    .perform(replaceText(name), closeSoftKeyboard());
            onView(withText(local("Apply", "Застосувати"))).perform(click());
            awaitProject(scenario, name);
            scenario.onActivity(
                    activity -> {
                        assertEquals(name, session(activity).project().name);
                        assertEquals(0, session(activity).project().components.size());
                    });

            command(local("Component library", "Бібліотека компонентів"));
            onView(
                            withHint(
                                    local(
                                            "Search components or footprints",
                                            "Пошук компонентів або корпусів")))
                    .perform(replaceText("resistor_axial"), closeSoftKeyboard());
            onData(anything())
                    .inAdapterView(isAssignableFrom(ListView.class))
                    .atPosition(0)
                    .perform(click());
            canvasTap(scenario, 20, 20);
            canvasTap(scenario, 40, 20);
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        assertEquals(2, project.components.size());
                        assertEquals("R1", project.components.get(0).reference);
                        assertEquals("R2", project.components.get(1).reference);
                    });

            command(local("Wire between pins", "Провід між виводами"));
            Point[] pins = new Point[2];
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        Component first = project.components.get(0),
                                second = project.components.get(1);
                        pins[0] =
                                Geometry.pinPosition(first, Library.get(first.libraryId).pin("2"));
                        pins[1] =
                                Geometry.pinPosition(
                                        second, Library.get(second.libraryId).pin("1"));
                    });
            canvasTap(scenario, pins[0].x, pins[0].y);
            canvasTap(scenario, pins[1].x, pins[1].y);
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        assertEquals(1, project.wires.size());
                        assertNotNull(project.components.get(0).pinNets.get("2"));
                        assertEquals(
                                project.components.get(0).pinNets.get("2"),
                                project.components.get(1).pinNets.get("1"));
                    });

            onView(withText(local("Select", "Вибір"))).perform(scrollTo(), click());
            canvasTap(scenario, 20, 20);
            onView(withText(local("Properties", "Властивості"))).perform(scrollTo(), click());
            onView(withHint(local("Value", "Значення")))
                    .perform(replaceText("2.2k"), closeSoftKeyboard());
            onView(withText(local("Apply", "Застосувати"))).perform(click());
            assertValue(scenario, "2.2k");
            command(local("Undo", "Скасувати"));
            assertValue(scenario, "10k");
            command(local("Redo", "Повторити"));
            assertValue(scenario, "2.2k");

            String[] originalId = new String[1];
            scenario.onActivity(
                    activity -> {
                        originalId[0] = session(activity).project().id;
                        assertTrue(session(activity).canUndo());
                    });
            scenario.recreate();
            awaitWorkspace(scenario);
            scenario.onActivity(
                    activity -> {
                        Project project = session(activity).project();
                        assertEquals(originalId[0], project.id);
                        assertEquals(name, project.name);
                        assertEquals(2, project.components.size());
                        assertEquals(1, project.wires.size());
                        assertEquals("2.2k", project.components.get(0).value);
                        assertTrue(
                                "Undo history must survive activity recreation",
                                session(activity).canUndo());
                    });
            command(local("Undo", "Скасувати"));
            assertValue(scenario, "10k");
            command(local("Redo", "Повторити"));
            assertValue(scenario, "2.2k");
        }
    }

    @Test
    public void atomicRepositoryRetainsValidDocumentAndSkipsCorruptFiles() throws Exception {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File root = new File(base.getCacheDir(), "repository-test-" + UUID.randomUUID());
        assertTrue(root.mkdirs());
        Context isolated =
                new ContextWrapper(base) {
                    @Override
                    public File getFilesDir() {
                        return root;
                    }
                };
        try {
            ProjectRepository repository = new ProjectRepository(isolated);
            Project first = Project.demo();
            first.name = "Saved original";
            repository.save(first);
            assertEquals(
                    ProjectCodec.encode(first), ProjectCodec.encode(repository.load(first.id)));
            first.name = "Saved replacement";
            first.modified += 1000;
            repository.save(first);
            assertEquals("Saved replacement", repository.load(first.id).name);

            File baseFile = new File(new File(root, "projects"), first.id + ".pcb.json");
            AtomicFile transaction = new AtomicFile(baseFile);
            FileOutputStream partial = transaction.startWrite();
            partial.write("{truncated transaction".getBytes(StandardCharsets.UTF_8));
            transaction.failWrite(partial);
            assertEquals("Saved replacement", repository.load(first.id).name);

            Project malformed = first.copy();
            malformed.boardWidth = Double.NaN;
            try {
                repository.save(malformed);
                fail("Malformed documents must be rejected before write");
            } catch (IllegalArgumentException expected) {
            }
            assertEquals("Saved replacement", repository.load(first.id).name);

            Project second = Project.blank("Other valid document");
            second.modified = first.modified - 100;
            repository.save(second);
            File corrupt = new File(new File(root, "projects"), "corrupt.pcb.json");
            try (FileOutputStream out = new FileOutputStream(corrupt)) {
                out.write("{broken".getBytes(StandardCharsets.UTF_8));
            }
            List<Project> documents = repository.list();
            assertEquals(2, documents.size());
            assertEquals(first.id, documents.get(0).id);
            assertTrue(corrupt.exists());
            try {
                repository.load("../../escape");
                fail("Path traversal must be rejected");
            } catch (IOException expected) {
            }
            assertFalse(new File(root.getParentFile(), "escape.pcb.json").exists());
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void providerReadRejectsMissingAndOversizedStreams() throws Exception {
        try {
            ProjectRepository.read(null);
            fail("Missing provider stream must be rejected");
        } catch (IOException expected) {
        }
        InputStream oversized =
                new InputStream() {
                    int remaining = ProjectRepository.MAX_BYTES + 1;

                    @Override
                    public int read() {
                        return remaining-- > 0 ? 'x' : -1;
                    }

                    @Override
                    public int read(byte[] bytes, int offset, int length) {
                        if (remaining <= 0) return -1;
                        int count = Math.min(remaining, length);
                        java.util.Arrays.fill(bytes, offset, offset + count, (byte) 'x');
                        remaining -= count;
                        return count;
                    }
                };
        try {
            ProjectRepository.read(oversized);
            fail("Oversized provider document must be rejected");
        } catch (IOException expected) {
        }
    }

    @Test
    public void asynchronousRatsnestKeepsNewestDocumentAndReleasesItsWorker() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(
                context.getSharedPreferences("workspace", Context.MODE_PRIVATE)
                        .edit()
                        .remove("lastProject")
                        .commit());
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            awaitWorkspace(scenario);
            BoardCanvas[] extra = new BoardCanvas[1];
            Future<?>[] work = new Future<?>[1];
            scenario.onActivity(
                    activity -> {
                        extra[0] = new BoardCanvas(activity);
                        activity.addContentView(extra[0], new FrameLayout.LayoutParams(1, 1));
                        Project older = Project.blank("Older computation");
                        for (int i = 0; i < 128; i++) {
                            Component component = new Component();
                            component.reference = "R" + (i + 1);
                            component.x = component.sx = 10 + (i % 16) * 5;
                            component.y = component.sy = 10 + (i / 16) * 5;
                            component.pinNets.put("1", "OLDER_NET");
                            older.components.add(component);
                        }
                        extra[0].setProject(older);
                        extra[0].setProject(Project.blank("Latest empty document"));
                        work[0] = field(extra[0], "connectivityTask", Future.class);
                        assertNotNull("Attached view must calculate in a background task", work[0]);
                    });
            work[0].get(5, TimeUnit.SECONDS);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(
                    activity -> {
                        assertTrue(field(extra[0], "connectivityReady", Boolean.class));
                        assertEquals(
                                "Stale nonempty results must not overwrite the latest document",
                                0,
                                field(extra[0], "connections", List.class).size());
                        ((ViewGroup) extra[0].getParent()).removeView(extra[0]);
                        assertEquals(
                                null,
                                field(
                                        extra[0],
                                        "connectivityExecutor",
                                        java.util.concurrent.ExecutorService.class));
                    });
        }
    }

    private void command(String label) {
        onView(withText(local("Commands", "Команди"))).perform(click());
        onView(withHint(local("Search commands", "Пошук команд")))
                .perform(replaceText(label), closeSoftKeyboard());
        onData(anything())
                .inAdapterView(isAssignableFrom(ListView.class))
                .atPosition(0)
                .perform(click());
    }

    private void choosePart(String query, boolean longPress) {
        command(local("Component library", "Бібліотека компонентів"));
        onView(withHint(local("Search components or footprints", "Пошук компонентів або корпусів")))
                .perform(replaceText(query), closeSoftKeyboard());
        if (longPress)
            onData(anything())
                    .inAdapterView(isAssignableFrom(ListView.class))
                    .atPosition(0)
                    .perform(longClick());
        else
            onData(anything())
                    .inAdapterView(isAssignableFrom(ListView.class))
                    .atPosition(0)
                    .perform(click());
    }

    private static void resetWorkspace() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(
                context.getSharedPreferences("workspace", Context.MODE_PRIVATE)
                        .edit()
                        .remove("lastProject")
                        .putFloat("grid", 1)
                        .putFloat("trackWidth", .3f)
                        .commit());
    }

    private static void awaitCopper(ActivityScenario<MainActivity> scenario)
            throws InterruptedException {
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] pending = new boolean[1];
        do {
            scenario.onActivity(
                    activity -> pending[0] = field(activity, "validatingCopper", Boolean.class));
            if (!pending[0]) {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                return;
            }
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Candidate copper did not finish validation within 10 seconds");
    }

    private void canvasTap(ActivityScenario<MainActivity> scenario, double x, double y) {
        scenario.onActivity(
                activity -> {
                    BoardCanvas canvas = field(activity, "canvas", BoardCanvas.class);
                    PointF pixel = canvas.screenPosition(x, y);
                    assertTrue(pixel.x >= 0 && pixel.x < canvas.getWidth());
                    assertTrue(pixel.y >= 0 && pixel.y < canvas.getHeight());
                    long down = Math.max(SystemClock.uptimeMillis(), lastTouchTime + 5);
                    MotionEvent press =
                            MotionEvent.obtain(
                                    down, down, MotionEvent.ACTION_DOWN, pixel.x, pixel.y, 0);
                    MotionEvent release =
                            MotionEvent.obtain(
                                    down, down + 20, MotionEvent.ACTION_UP, pixel.x, pixel.y, 0);
                    try {
                        canvas.dispatchTouchEvent(press);
                        canvas.dispatchTouchEvent(release);
                    } finally {
                        press.recycle();
                        release.recycle();
                    }
                    lastTouchTime = down + 20;
                });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private void assertValue(ActivityScenario<MainActivity> scenario, String value) {
        scenario.onActivity(
                activity ->
                        assertEquals(value, session(activity).project().components.get(0).value));
    }

    private static void awaitWorkspace(ActivityScenario<MainActivity> scenario)
            throws InterruptedException {
        long end = SystemClock.uptimeMillis() + 10000;
        boolean[] ready = new boolean[1];
        do {
            scenario.onActivity(
                    activity -> {
                        BoardCanvas canvas = field(activity, "canvas", BoardCanvas.class);
                        ready[0] =
                                field(activity, "session", EditorSession.class) != null
                                        && field(activity, "repository", ProjectRepository.class)
                                                != null
                                        && canvas.getWidth() > 0
                                        && canvas.getHeight() > 0;
                    });
            if (ready[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < end);
        fail("Native workspace did not open within 10 seconds");
    }

    /** A navigation barrier completes off-main; wait for the requested document, not elapsed time. */
    private static void awaitProject(ActivityScenario<MainActivity> scenario, String name)
            throws InterruptedException {
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] opened = {false};
        do {
            scenario.onActivity(
                    activity -> {
                        EditorSession current = session(activity);
                        opened[0] = current != null
                                && name.equals(current.project().name)
                                && field(activity, "pendingNavigation", Object.class) == null
                                && activity.hasWindowFocus();
                    });
            if (opened[0]) return;
            Thread.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Requested document did not finish its source-save barrier");
    }

    private static EditorSession session(MainActivity activity) {
        return field(activity, "session", EditorSession.class);
    }

    private static <T> T field(Object instance, String name, Class<T> type) {
        try {
            Field field = instance.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return type.cast(field.get(instance));
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static String local(String english, String ukrainian) {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        return "uk"
                        .equals(
                                context.getResources()
                                        .getConfiguration()
                                        .getLocales()
                                        .get(0)
                                        .getLanguage())
                ? ukrainian
                : english;
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (file.exists() && !file.delete())
            throw new AssertionError("Cannot remove test document: " + file);
    }
}
