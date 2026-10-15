package com.ccs.pcbcreator;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;

import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.widget.ListView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.pcbcreator.core.EditorSession;
import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.data.ProjectRepository;
import com.ccs.pcbcreator.data.ProjectStore;
import com.ccs.pcbcreator.ui.BoardCanvas;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.*;
import java.lang.reflect.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * Real Activity/repository/lifecycle regressions with controlled stalls on production executors.
 * Reflection is confined to the instrumentation fixture; there are no production QA hooks. A
 * stalled provider lane is simulated work on the real executor, not a claim of provider success.
 */
@RunWith(AndroidJUnit4.class)
public final class DocumentDurabilityWorkflowTest {
    private static final long WAIT_SECONDS = 15;

    private static final class Gate implements AutoCloseable {
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        Future<?> job;

        void waitInside() throws InterruptedException {
            entered.countDown();
            if (!release.await(30, TimeUnit.SECONDS))
                throw new AssertionError("Fixture gate timed out");
        }

        void awaitEntered() throws Exception {
            assertTrue(entered.await(WAIT_SECONDS, TimeUnit.SECONDS));
        }

        @Override
        public void close() throws Exception {
            release.countDown();
            if (job != null) job.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    private static final class Workspace implements AutoCloseable {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final ProjectStore store = ProjectStore.get(context);
        final Project source = Project.blank("Durability source " + UUID.randomUUID());
        final Project target = Project.blank("Durability target " + UUID.randomUUID());
        final String previous =
                context.getSharedPreferences("workspace", 0).getString("lastProject", null);
        ActivityScenario<MainActivity> scenario;

        Workspace() throws Exception {
            store.submit(
                            repo -> {
                                repo.save(source);
                                repo.save(target);
                                return null;
                            })
                    .get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertTrue(
                    context.getSharedPreferences("workspace", 0)
                            .edit()
                            .putString("lastProject", source.id)
                            .commit());
            scenario = ActivityScenario.launch(MainActivity.class);
            awaitReady(scenario, true);
        }

        Project disk(String id) throws Exception {
            return store.submit(repo -> repo.load(id)).get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        void idle() throws Exception {
            store.submit(repo -> null).get(WAIT_SECONDS, TimeUnit.SECONDS);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }

        @Override
        public void close() throws Exception {
            if (scenario != null) scenario.close();
            idle();
            store.delete(source.id).get(WAIT_SECONDS, TimeUnit.SECONDS);
            store.delete(target.id).get(WAIT_SECONDS, TimeUnit.SECONDS);
            android.content.SharedPreferences.Editor prefs =
                    context.getSharedPreferences("workspace", 0).edit();
            if (previous == null) prefs.remove("lastProject");
            else prefs.putString("lastProject", previous);
            assertTrue(prefs.commit());
        }
    }

    @Test
    public void blockedProviderCannotDelayOrCancelSourceSaveWhenOpeningAnotherProject()
            throws Exception {
        try (Workspace workspace = new Workspace();
                Gate provider = new Gate()) {
            workspace.scenario.onActivity(
                    activity -> {
                        ExecutorService io = field(activity, "io", ExecutorService.class);
                        provider.job =
                                io.submit(
                                        () -> {
                                            try {
                                                provider.waitInside();
                                            } catch (InterruptedException e) {
                                                Thread.currentThread().interrupt();
                                            }
                                        });
                    });
            provider.awaitEntered();
            String edited = "Saved source during provider stall";
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, edited);
                        call(
                                activity,
                                "switchAfterSave",
                                new Class<?>[] {Project.class},
                                workspace.target);
                    });
            awaitProject(workspace.scenario, workspace.target.id);
            workspace.scenario.onActivity(activity -> call(activity, "save"));
            workspace.idle();
            assertEquals(edited, workspace.disk(workspace.source.id).name);
            assertFalse(provider.job.isDone());
            workspace.scenario.onActivity(
                    activity -> assertEquals(workspace.target.id, session(activity).project().id));
        }
    }

    @Test
    public void pendingSourceBarrierSurvivesRecreationAndKeepsHistoryUntilCommit()
            throws Exception {
        try (Workspace workspace = new Workspace();
                Gate storage = blockStorage(workspace.store)) {
            EditorSession[] owner = new EditorSession[1];
            long[] revision = new long[1];
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, "Before blocked navigation");
                        owner[0] = session(activity);
                        revision[0] = field(activity, "revision", Long.class);
                        call(
                                activity,
                                "switchAfterSave",
                                new Class<?>[] {Project.class},
                                workspace.target);
                        assertNotNull(field(activity, "pendingNavigation", Object.class));
                        assertEquals(workspace.source.id, session(activity).project().id);
                        assertFalse(
                                (Boolean)
                                        call(
                                                activity,
                                                "history",
                                                new Class<?>[] {boolean.class},
                                                false));
                        try {
                            rename(activity, "Forbidden during navigation");
                            fail("Pending barrier accepted edit");
                        } catch (IllegalStateException expected) {
                            assertTrue(
                                    expected.getMessage()
                                            .contains(local("pending", "перемикання")));
                        }
                    });
            workspace.scenario.recreate();
            awaitReady(workspace.scenario, false);
            workspace.scenario.onActivity(
                    activity -> {
                        assertSame(owner[0], session(activity));
                        assertEquals(revision[0], (long) field(activity, "revision", Long.class));
                        assertNotNull(field(activity, "pendingNavigation", Object.class));
                        assertTrue(session(activity).canUndo());
                    });
            storage.close();
            awaitProject(workspace.scenario, workspace.target.id);
            assertEquals("Before blocked navigation", workspace.disk(workspace.source.id).name);
        }
    }

    @Test
    public void queuedOldActivitySaveCannotOverwriteNewRetainedEdit() throws Exception {
        try (Workspace workspace = new Workspace();
                Gate storage = blockStorage(workspace.store)) {
            EditorSession[] retained = new EditorSession[1];
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, "Old activity");
                        retained[0] = session(activity);
                        call(activity, "save");
                    });
            workspace.scenario.recreate();
            awaitReady(workspace.scenario, false);
            workspace.scenario.onActivity(
                    activity -> {
                        assertSame(retained[0], session(activity));
                        assertSame(workspace.store, field(activity, "storage", ProjectStore.class));
                        rename(activity, "New activity");
                        call(activity, "save");
                    });
            storage.close();
            workspace.idle();
            assertEquals("New activity", workspace.disk(workspace.source.id).name);
            workspace.scenario.onActivity(activity -> assertFalse(session(activity).isDirty()));
        }
    }

    @Test
    public void runningOldAtomicWriteIsOrderedBeforeNewActivityWrite() throws Exception {
        try (Workspace workspace = new Workspace();
                Gate fileLock = holdRepositoryLock()) {
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, "Running old write");
                        call(activity, "save");
                    });
            awaitActiveStorage(workspace.store);
            workspace.scenario.recreate();
            awaitReady(workspace.scenario, false);
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, "Later new write");
                        call(activity, "save");
                        assertTrue(session(activity).isDirty());
                    });
            fileLock.close();
            workspace.idle();
            assertEquals("Later new write", workspace.disk(workspace.source.id).name);
            workspace.scenario.onActivity(activity -> assertFalse(session(activity).isDirty()));
        }
    }

    @Test
    public void selectingCurrentIdThroughLocalPickerKeepsDirtyEditorAndUndo() throws Exception {
        try (Workspace workspace = new Workspace()) {
            EditorSession[] before = new EditorSession[1];
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, "Current unsaved editor");
                        before[0] = session(activity);
                        removeCheckpoint(activity);
                    });
            command(local("Open local project", "Відкрити локальний проєкт"));
            workspace.idle();
            onData(containsString(workspace.source.name))
                    .inAdapterView(isAssignableFrom(ListView.class))
                    .inRoot(isDialog())
                    .perform(click());
            workspace.scenario.onActivity(
                    activity -> {
                        assertSame(before[0], session(activity));
                        assertEquals("Current unsaved editor", session(activity).project().name);
                        assertTrue(session(activity).isDirty());
                        assertTrue(session(activity).canUndo());
                        call(activity, "save");
                    });
            workspace.idle();
            assertEquals("Current unsaved editor", workspace.disk(workspace.source.id).name);
        }
    }

    @Test
    public void failedSourceWritePreservesActiveEditorHistoryAndCanRetry() throws Exception {
        try (Workspace workspace = new Workspace()) {
            EditorSession[] owner = new EditorSession[1];
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, "Recoverable unsaved source");
                        removeCheckpoint(activity);
                        owner[0] = session(activity);
                    });
            File directory = new File(workspace.context.getFilesDir(), "projects");
            File backup =
                    new File(
                            workspace.context.getFilesDir(),
                            "durability-projects-" + UUID.randomUUID());
            workspace
                    .store
                    .submit(
                            repo -> {
                                assertTrue(directory.renameTo(backup));
                                return null;
                            })
                    .get(WAIT_SECONDS, TimeUnit.SECONDS);
            try {
                try (FileOutputStream blocker = new FileOutputStream(directory)) {
                    blocker.write(1);
                }
                workspace.scenario.onActivity(
                        activity ->
                                call(
                                        activity,
                                        "switchAfterSave",
                                        new Class<?>[] {Project.class},
                                        workspace.target));
                awaitNavigationFinished(workspace.scenario);
                onView(
                                withText(
                                        local(
                                                "Could not complete operation",
                                                "Не вдалося завершити операцію")))
                        .inRoot(isDialog())
                        .check(matches(isDisplayed()));
                workspace.scenario.onActivity(
                        activity -> {
                            assertSame(owner[0], session(activity));
                            assertEquals(
                                    "Recoverable unsaved source", session(activity).project().name);
                            assertTrue(session(activity).isDirty());
                            assertTrue(session(activity).canUndo());
                            removeCheckpoint(activity);
                        });
            } finally {
                assertTrue(directory.delete());
                assertTrue(backup.renameTo(directory));
            }
            onView(withText("OK")).inRoot(isDialog()).perform(click());
            awaitReady(workspace.scenario, true);
            workspace.scenario.onActivity(
                    activity -> {
                        assertTrue(
                                (Boolean)
                                        call(
                                                activity,
                                                "history",
                                                new Class<?>[] {boolean.class},
                                                false));
                        call(activity, "changed");
                        assertTrue(
                                (Boolean)
                                        call(
                                                activity,
                                                "history",
                                                new Class<?>[] {boolean.class},
                                                true));
                        call(activity, "changed");
                        call(activity, "save");
                    });
            workspace.idle();
            assertEquals("Recoverable unsaved source", workspace.disk(workspace.source.id).name);
            workspace.scenario.onActivity(activity -> assertFalse(session(activity).isDirty()));
        }
    }

    @Test
    public void failedTargetReadKeepsSavedSourceAndUndoInsteadOfReplacingEditor() throws Exception {
        try (Workspace workspace = new Workspace()) {
            EditorSession[] owner = new EditorSession[1];
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, "Saved before missing target");
                        owner[0] = session(activity);
                        call(
                                activity,
                                "openLocalProject",
                                new Class<?>[] {String.class},
                                "missing_" + UUID.randomUUID());
                    });
            awaitNavigationFinished(workspace.scenario);
            onView(withText(local("Could not complete operation", "Не вдалося завершити операцію")))
                    .inRoot(isDialog())
                    .check(matches(isDisplayed()));
            workspace.scenario.onActivity(
                    activity -> {
                        assertSame(owner[0], session(activity));
                        assertFalse(session(activity).isDirty());
                        assertTrue(session(activity).canUndo());
                        assertEquals(
                                workspace.source.id,
                                activity.getSharedPreferences("workspace", 0)
                                        .getString("lastProject", null));
                    });
            assertEquals("Saved before missing target", workspace.disk(workspace.source.id).name);
            onView(withText("OK")).inRoot(isDialog()).perform(click());
        }
    }

    @Test
    public void finishAndRelaunchReadWaitsForOldQueuedSave() throws Exception {
        try (Workspace workspace = new Workspace();
                Gate storage = blockStorage(workspace.store)) {
            workspace.scenario.onActivity(
                    activity -> {
                        rename(activity, "Saved before finish");
                        call(activity, "save");
                    });
            workspace.scenario.close();
            workspace.scenario = ActivityScenario.launch(MainActivity.class);
            workspace.scenario.onActivity(
                    activity -> assertNull(field(activity, "session", EditorSession.class)));
            storage.close();
            awaitReady(workspace.scenario, true);
            workspace.scenario.onActivity(
                    activity ->
                            assertEquals("Saved before finish", session(activity).project().name));
            assertEquals("Saved before finish", workspace.disk(workspace.source.id).name);
        }
    }

    @Test
    public void concurrentRepositoryInstanceCannotReadDuringAtomicTransaction() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Project p = Project.blank("Atomic original");
        ProjectRepository first = new ProjectRepository(context),
                second = new ProjectRepository(context);
        first.save(p);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        Gate transaction = new Gate();
        Object lock = staticField(ProjectRepository.class, "FILE_LOCK");
        try {
            transaction.job =
                    threads.submit(
                            () -> {
                                synchronized (lock) {
                                    AtomicFile file =
                                            new AtomicFile(
                                                    new File(
                                                            new File(
                                                                    context.getFilesDir(),
                                                                    "projects"),
                                                            p.id + ".pcb.json"));
                                    FileOutputStream out = null;
                                    try {
                                        out = file.startWrite();
                                        out.write(
                                                "{partial"
                                                        .getBytes(
                                                                java.nio.charset.StandardCharsets
                                                                        .UTF_8));
                                        transaction.waitInside();
                                    } catch (Exception failure) {
                                        throw new AssertionError(failure);
                                    } finally {
                                        if (out != null) file.failWrite(out);
                                    }
                                }
                            });
            transaction.awaitEntered();
            CountDownLatch reading = new CountDownLatch(1);
            Future<Project> read =
                    threads.submit(
                            () -> {
                                reading.countDown();
                                return second.load(p.id);
                            });
            assertTrue(reading.await(WAIT_SECONDS, TimeUnit.SECONDS));
            try {
                read.get(100, TimeUnit.MILLISECONDS);
                fail("Reader entered an active AtomicFile transaction");
            } catch (TimeoutException expected) {
                assertFalse(read.isDone());
            }
            transaction.close();
            assertEquals("Atomic original", read.get(WAIT_SECONDS, TimeUnit.SECONDS).name);
        } finally {
            transaction.close();
            threads.shutdownNow();
            first.delete(p.id);
        }
    }

    private static Gate blockStorage(ProjectStore store) throws Exception {
        Gate gate = new Gate();
        gate.job =
                store.submit(
                        repo -> {
                            gate.waitInside();
                            return null;
                        });
        gate.awaitEntered();
        return gate;
    }

    private static Gate holdRepositoryLock() throws Exception {
        Gate gate = new Gate();
        Object lock = staticField(ProjectRepository.class, "FILE_LOCK");
        CompletableFuture<Void> job = new CompletableFuture<>();
        gate.job = job;
        new Thread(
                        () -> {
                            synchronized (lock) {
                                try {
                                    gate.waitInside();
                                    job.complete(null);
                                } catch (Exception failure) {
                                    job.completeExceptionally(failure);
                                }
                            }
                        },
                        "qa-atomic-lock")
                .start();
        gate.awaitEntered();
        return gate;
    }

    private static void awaitActiveStorage(ProjectStore store) throws Exception {
        Object queue = field(store, "queue", Object.class);
        long end = SystemClock.uptimeMillis() + WAIT_SECONDS * 1000;
        Object lock = field(queue, "lock", Object.class);
        while (SystemClock.uptimeMillis() < end) {
            synchronized (lock) {
                if (field(queue, "active", Object.class) != null) return;
            }
            Thread.sleep(10);
        }
        fail("Save never entered the storage worker");
    }

    private static void awaitReady(ActivityScenario<MainActivity> scenario, boolean repository)
            throws Exception {
        long end = SystemClock.uptimeMillis() + WAIT_SECONDS * 1000;
        boolean[] ready = new boolean[1];
        while (SystemClock.uptimeMillis() < end) {
            scenario.onActivity(
                    activity -> {
                        BoardCanvas canvas = field(activity, "canvas", BoardCanvas.class);
                        ready[0] =
                                session(activity) != null
                                        && (!repository
                                                || field(activity, "repository", Object.class)
                                                        != null)
                                        && canvas.getWidth() > 0
                                        && canvas.getHeight() > 0
                                        && activity.hasWindowFocus();
                    });
            if (ready[0]) return;
            Thread.sleep(20);
        }
        fail("Workspace readiness/focus not reached");
    }

    private static void awaitProject(ActivityScenario<MainActivity> scenario, String id)
            throws Exception {
        long end = SystemClock.uptimeMillis() + WAIT_SECONDS * 1000;
        boolean[] opened = new boolean[1];
        while (SystemClock.uptimeMillis() < end) {
            scenario.onActivity(
                    activity ->
                            opened[0] =
                                    session(activity) != null
                                            && id.equals(session(activity).project().id));
            if (opened[0]) {
                awaitReady(scenario, true);
                return;
            }
            Thread.sleep(20);
        }
        fail("Target did not open after source-save barrier");
    }

    private static void awaitNavigationFinished(ActivityScenario<MainActivity> scenario)
            throws Exception {
        long end = SystemClock.uptimeMillis() + WAIT_SECONDS * 1000;
        boolean[] done = new boolean[1];
        while (SystemClock.uptimeMillis() < end) {
            scenario.onActivity(
                    activity ->
                            done[0] = field(activity, "pendingNavigation", Object.class) == null);
            if (done[0]) {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                return;
            }
            Thread.sleep(20);
        }
        fail("Navigation barrier did not complete");
    }

    private static void rename(MainActivity activity, String name) {
        call(
                activity,
                "commitEdit",
                new Class<?>[] {String.class, Consumer.class},
                "QA rename",
                (Consumer<Project>) p -> p.name = name);
    }

    private static void removeCheckpoint(MainActivity activity) {
        field(activity, "handler", Handler.class)
                .removeCallbacks(field(activity, "checkpoint", Runnable.class));
    }

    private static EditorSession session(MainActivity activity) {
        return field(activity, "session", EditorSession.class);
    }

    private static <T> T field(Object owner, String name, Class<T> type) {
        try {
            Field f = owner.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return type.cast(f.get(owner));
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Object staticField(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Object call(MainActivity owner, String name, Class<?>[] types, Object... args) {
        try {
            Method m = MainActivity.class.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m.invoke(owner, args);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new AssertionError(cause);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Object call(MainActivity owner, String name) {
        return call(owner, name, new Class<?>[0]);
    }

    private static String local(String english, String ukrainian) {
        return InstrumentationRegistry.getInstrumentation()
                        .getTargetContext()
                        .getResources()
                        .getConfiguration()
                        .getLocales()
                        .get(0)
                        .getLanguage()
                        .equals("uk")
                ? ukrainian
                : english;
    }

    private static void command(String label) {
        onView(withText(local("Commands", "Команди"))).perform(click());
        onView(withHint(local("Search commands", "Пошук команд")))
                .inRoot(isDialog())
                .perform(replaceText(label), closeSoftKeyboard());
        onData(anything())
                .inAdapterView(isAssignableFrom(ListView.class))
                .inRoot(isDialog())
                .atPosition(0)
                .perform(click());
    }
}
