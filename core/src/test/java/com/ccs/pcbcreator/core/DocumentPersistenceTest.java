package com.ccs.pcbcreator.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Controlled ordering, failure and capacity regressions for the actual production coordinator. */
public final class DocumentPersistenceTest {
    private static final class ManualExecutor implements Executor {
        final Deque<Runnable> tasks = new ArrayDeque<>();

        public void execute(Runnable task) {
            tasks.addLast(task);
        }

        void drain() {
            while (!tasks.isEmpty()) tasks.removeFirst().run();
        }
    }

    private static final class Disk implements DocumentPersistence.Saver {
        final Map<String, String> contents = new HashMap<>();
        final List<String> writes = new ArrayList<>();

        public void save(Project p) {
            contents.put(p.id, ProjectCodec.encode(p));
            writes.add(p.id + ":" + p.name);
        }

        Project load(String id) {
            return ProjectCodec.decode(contents.get(id));
        }
    }

    private static EditorSession editor(String id, String name) {
        Project p = Project.blank(name);
        p.id = id;
        return new EditorSession(p);
    }

    private static void rename(EditorSession editor, String name) {
        editor.edit("Rename", p -> p.name = name);
    }

    private static Throwable failure(CompletableFuture<?> result) {
        try {
            result.join();
            fail("Expected failed storage operation");
            return null;
        } catch (CancellationException cancelled) {
            return cancelled.getCause() == null ? cancelled : cancelled.getCause();
        } catch (CompletionException failed) {
            return failed.getCause();
        }
    }

    @Test
    public void navigationBarrierPreservesSourceAgainstTargetAutosave() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession a = editor("source", "Original");
        disk.save(a.project());
        EditorSession b = editor("target", "Target");
        disk.save(b.project());
        rename(a, "Unsaved source");
        CompletableFuture<Void> ordinary = queue.save(a.checkpoint(), disk);
        CompletableFuture<Project> navigation =
                queue.barrier(
                        a.checkpoint(),
                        disk,
                        0,
                        () -> {
                            assertEquals("Unsaved source", disk.load("source").name);
                            return disk.load("target");
                        });
        queue.save(b.checkpoint(), disk);
        worker.drain();
        assertTrue(failure(ordinary) instanceof DocumentPersistence.Superseded);
        assertEquals("Target", navigation.join().name);
        assertEquals("Unsaved source", disk.load("source").name);
        assertFalse(a.isDirty());
        assertEquals(
                Arrays.asList(
                        "source:Original",
                        "target:Target",
                        "source:Unsaved source",
                        "target:Target"),
                disk.writes);
    }

    @Test
    public void checkpointsCoalesceOnlyWithinSameOwner() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession a = editor("a", "A"), b = editor("b", "B");
        rename(a, "A1");
        CompletableFuture<Void> old = queue.save(a.checkpoint(), disk);
        rename(b, "B1");
        queue.save(b.checkpoint(), disk);
        rename(a, "A2");
        queue.save(a.checkpoint(), disk);
        assertEquals(2, queue.retainedRequests());
        worker.drain();
        assertTrue(failure(old) instanceof DocumentPersistence.Superseded);
        assertEquals(Arrays.asList("b:B1", "a:A2"), disk.writes);
        assertFalse(a.isDirty());
        assertFalse(b.isDirty());
    }

    @Test
    public void laterSameOwnerCheckpointCannotReplaceNavigationBarrier() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession a = editor("a", "A");
        rename(a, "A1");
        CompletableFuture<Void> barrier =
                queue.barrier(
                        a.checkpoint(),
                        disk,
                        0,
                        () -> {
                            assertEquals("A1", disk.load("a").name);
                            assertTrue(a.isDirty());
                            return null;
                        });
        rename(a, "A2");
        queue.save(a.checkpoint(), disk);
        worker.drain();
        barrier.join();
        assertEquals(Arrays.asList("a:A1", "a:A2"), disk.writes);
        assertFalse(a.isDirty());
    }

    @Test
    public void retainedEditorQueuedCheckpointIsReplacedByNewActivityState() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession retained = editor("a", "Original");
        rename(retained, "Before rotation");
        CompletableFuture<Void> old = queue.save(retained.checkpoint(), disk);
        rename(retained, "After rotation");
        queue.save(retained.checkpoint(), disk);
        worker.drain();
        assertTrue(failure(old) instanceof DocumentPersistence.Superseded);
        assertEquals("After rotation", disk.load("a").name);
        assertFalse(retained.isDirty());
    }

    @Test
    public void activeOldWriteCannotFinishAfterNewWrite() throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            DocumentPersistence queue = new DocumentPersistence(worker);
            Disk disk = new Disk();
            EditorSession retained = editor("a", "Original");
            rename(retained, "Before rotation");
            CompletableFuture<Void> old =
                    queue.save(
                            retained.checkpoint(),
                            p -> {
                                started.countDown();
                                assertTrue(release.await(5, TimeUnit.SECONDS));
                                disk.save(p);
                            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            rename(retained, "After rotation");
            CompletableFuture<Void> current = queue.save(retained.checkpoint(), disk);
            assertFalse(current.isDone());
            release.countDown();
            current.get(5, TimeUnit.SECONDS);
            old.get(5, TimeUnit.SECONDS);
            assertEquals(Arrays.asList("a:Before rotation", "a:After rotation"), disk.writes);
            assertFalse(retained.isDirty());
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    public void reopeningThroughStorageReadSeesEarlierQueuedWrite() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession a = editor("a", "Old");
        disk.save(a.project());
        rename(a, "New");
        queue.save(a.checkpoint(), disk);
        CompletableFuture<Project> read = queue.submit(() -> disk.load("a"));
        worker.drain();
        assertEquals("New", read.join().name);
    }

    @Test
    public void failedSourceSaveDoesNotReadTargetOrDestroyHistory() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        EditorSession source = editor("a", "Old");
        rename(source, "Unsaved");
        AtomicInteger reads = new AtomicInteger();
        CompletableFuture<Project> navigation =
                queue.barrier(
                        source.checkpoint(),
                        p -> {
                            throw new IOException("disk full");
                        },
                        0,
                        () -> {
                            reads.incrementAndGet();
                            return Project.blank("Target");
                        });
        worker.drain();
        assertTrue(failure(navigation) instanceof IOException);
        assertEquals(0, reads.get());
        assertEquals("Unsaved", source.project().name);
        assertTrue(source.isDirty());
        assertTrue(source.undo());
        assertEquals("Old", source.project().name);
        assertTrue(source.redo());
        assertEquals("Unsaved", source.project().name);
    }

    @Test
    public void failedTargetReadLeavesSavedSourceAndHistoryRecoverable() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession source = editor("a", "Old");
        rename(source, "New");
        CompletableFuture<Project> navigation =
                queue.barrier(
                        source.checkpoint(),
                        disk,
                        0,
                        () -> {
                            throw new IOException("Missing target");
                        });
        worker.drain();
        assertTrue(failure(navigation) instanceof IOException);
        assertEquals("New", disk.load("a").name);
        assertFalse(source.isDirty());
        assertTrue(source.canUndo());
        assertTrue(source.undo());
        assertTrue(source.isDirty());
    }

    @Test
    public void failedWriteDoesNotMarkSavedOrWedgeNextRequest() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession a = editor("a", "A"), b = editor("b", "B");
        rename(a, "A1");
        rename(b, "B1");
        CompletableFuture<Void> failed =
                queue.save(
                        a.checkpoint(),
                        p -> {
                            throw new IOException("failure");
                        });
        CompletableFuture<Void> successful = queue.save(b.checkpoint(), disk);
        worker.drain();
        assertTrue(failure(failed) instanceof IOException);
        successful.join();
        assertTrue(a.isDirty());
        assertFalse(b.isDirty());
        assertEquals(0, queue.retainedRequests());
        assertEquals(0, queue.retainedSnapshotBytes());
    }

    @Test
    public void oldStateCommitCannotMarkNewerRetainedEditSaved() {
        EditorSession session = editor("a", "Original");
        rename(session, "Old");
        EditorSession.SavePoint old = session.checkpoint();
        rename(session, "New");
        old.committed();
        assertTrue(session.isDirty());
        session.undo();
        assertFalse(session.isDirty());
        session.redo();
        assertTrue(session.isDirty());
        session.checkpoint().committed();
        assertFalse(session.isDirty());
    }

    @Test
    public void differentEditorsWithSameDocumentIdHaveDifferentSaveOwnership() {
        EditorSession old = editor("a", "Original"), current = editor("a", "Original");
        rename(old, "Old");
        rename(current, "Current");
        EditorSession.SavePoint captured = old.checkpoint();
        assertFalse(captured.belongsTo(current));
        captured.committed();
        assertFalse(old.isDirty());
        assertTrue(current.isDirty());
    }

    @Test
    public void savePointAndWriterCopiesCannotMutateCapturedState() {
        EditorSession session = editor("a", "Original");
        rename(session, "Captured");
        EditorSession.SavePoint point = session.checkpoint();
        Project writer = point.project();
        writer.name = "Mutated copy";
        rename(session, "Later");
        assertEquals("Captured", point.project().name);
        assertEquals("Later", session.project().name);
    }

    @Test public void savePointDoesNotRetainOrChargeUnserializedHistoryTitle() {
        EditorSession session = editor("a", "Original");
        session.edit("X".repeat(1_000_000), p -> p.name = "Small persisted document");
        assertTrue(session.estimatedRetainedBytes() > 2_000_000);
        assertTrue(session.checkpoint().estimatedBytes() < 10_000);
        ManualExecutor worker = new ManualExecutor(); DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk(); queue.save(session.checkpoint(), disk); worker.drain();
        assertFalse(session.isDirty()); assertEquals("Small persisted document", disk.load("a").name);
    }

    @Test
    public void requestLimitRejectsWithoutDiscardingOtherDocuments() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker, 2, Long.MAX_VALUE);
        Disk disk = new Disk();
        EditorSession a = editor("a", "A"), b = editor("b", "B"), c = editor("c", "C");
        queue.save(a.checkpoint(), disk);
        queue.save(b.checkpoint(), disk);
        rename(c, "Unsaved C");
        try {
            queue.save(c.checkpoint(), disk);
            fail();
        } catch (RejectedExecutionException expected) {
            assertTrue(c.isDirty());
        }
        assertEquals(2, queue.retainedRequests());
        worker.drain();
        assertEquals(2, disk.writes.size());
        queue.save(c.checkpoint(), disk);
        worker.drain();
        assertFalse(c.isDirty());
    }

    @Test
    public void sameOwnerReplacementUsesReleasedSnapshotBudget() {
        ManualExecutor worker = new ManualExecutor();
        EditorSession a = editor("a", "A");
        long limit = a.checkpoint().estimatedBytes() + 1024;
        DocumentPersistence queue = new DocumentPersistence(worker, 1, limit);
        Disk disk = new Disk();
        CompletableFuture<Void> old = queue.save(a.checkpoint(), disk);
        rename(a, "A2");
        queue.save(a.checkpoint(), disk);
        assertEquals(a.checkpoint().estimatedBytes(), queue.retainedSnapshotBytes());
        assertEquals(1, queue.retainedRequests());
        worker.drain();
        assertTrue(failure(old) instanceof DocumentPersistence.Superseded);
        assertEquals("A2", disk.load("a").name);
    }

    @Test
    public void oversizedReplacementLeavesAcceptedCheckpointIntact() {
        ManualExecutor worker = new ManualExecutor();
        EditorSession a = editor("a", "A");
        DocumentPersistence queue =
                new DocumentPersistence(worker, 2, a.checkpoint().estimatedBytes());
        Disk disk = new Disk();
        CompletableFuture<Void> accepted = queue.save(a.checkpoint(), disk);
        rename(a, "Longer name needs more bytes");
        try {
            queue.save(a.checkpoint(), disk);
            fail();
        } catch (RejectedExecutionException expected) {
            assertTrue(a.isDirty());
        }
        worker.drain();
        accepted.join();
        assertEquals("A", disk.load("a").name);
        assertTrue(a.isDirty());
    }

    @Test
    public void navigationTargetSnapshotCountsAgainstBudget() {
        ManualExecutor worker = new ManualExecutor();
        EditorSession a = editor("a", "A");
        DocumentPersistence queue =
                new DocumentPersistence(worker, 2, a.checkpoint().estimatedBytes() + 10);
        try {
            queue.barrier(a.checkpoint(), p -> {}, 11, () -> Project.blank("Target"));
            fail();
        } catch (RejectedExecutionException expected) {
            assertEquals(0, queue.retainedRequests());
            assertEquals(0, queue.retainedSnapshotBytes());
        }
    }

    @Test
    public void completionCanEnqueueNextJobAtCapacityOne() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker, 1, Long.MAX_VALUE);
        List<Integer> order = new ArrayList<>();
        CompletableFuture<Integer> first =
                queue.submit(
                        () -> {
                            order.add(1);
                            return 1;
                        });
        CompletableFuture<Integer> second =
                first.thenCompose(
                        value ->
                                queue.submit(
                                        () -> {
                                            order.add(2);
                                            return 2;
                                        }));
        worker.drain();
        assertEquals(Integer.valueOf(2), second.join());
        assertEquals(Arrays.asList(1, 2), order);
    }

    @Test
    public void successfulDeleteRejectsQueuedAndLaterOldOwnerWrites() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession old = editor("a", "A");
        queue.register(old.checkpoint());
        queue.submit(
                () -> {
                    disk.contents.remove("a");
                    queue.invalidate("a");
                    return null;
                });
        rename(old, "Old owner edit");
        CompletableFuture<Void> rejected = queue.save(old.checkpoint(), disk);
        worker.drain();
        assertTrue(failure(rejected) instanceof IOException);
        assertFalse(disk.contents.containsKey("a"));
        assertTrue(old.isDirty());
        CompletableFuture<Void> later = queue.save(old.checkpoint(), disk);
        worker.drain();
        assertTrue(failure(later) instanceof IOException);
        EditorSession explicitNewOwner = editor("a", "New document");
        queue.save(explicitNewOwner.checkpoint(), disk);
        worker.drain();
        assertEquals("New document", disk.load("a").name);
    }

    @Test
    public void failedDeleteKeepsOwnerUsable() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession owner = editor("a", "A");
        queue.register(owner.checkpoint());
        CompletableFuture<Void> failedDelete =
                queue.submit(
                        () -> {
                            throw new IOException("cannot delete");
                        });
        rename(owner, "After failed delete");
        queue.save(owner.checkpoint(), disk);
        worker.drain();
        assertTrue(failure(failedDelete) instanceof IOException);
        assertEquals("After failed delete", disk.load("a").name);
    }

    @Test
    public void executorFailureReleasesAcceptedSnapshotsAndAllowsRetry() {
        AtomicInteger calls = new AtomicInteger();
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue =
                new DocumentPersistence(
                        task -> {
                            if (calls.getAndIncrement() == 0)
                                throw new RejectedExecutionException("offline");
                            worker.execute(task);
                        });
        Disk disk = new Disk();
        EditorSession owner = editor("a", "A");
        rename(owner, "New");
        CompletableFuture<Void> failed = queue.save(owner.checkpoint(), disk);
        assertTrue(failure(failed) instanceof RejectedExecutionException);
        assertEquals(0, queue.retainedRequests());
        assertEquals(0, queue.retainedSnapshotBytes());
        queue.save(owner.checkpoint(), disk);
        worker.drain();
        assertFalse(owner.isDirty());
        assertEquals("New", disk.load("a").name);
    }

    @Test
    public void exclusiveLargeSnapshotRemainsSavableAfterBusyQueueDrains() {
        ManualExecutor worker = new ManualExecutor();
        EditorSession large = editor("large", "Longer document name");
        long bytes = large.checkpoint().estimatedBytes();
        DocumentPersistence queue = new DocumentPersistence(worker, 3, bytes - 1, bytes + 1024);
        queue.submit(() -> null);
        try {
            queue.save(large.checkpoint(), p -> {});
            fail();
        } catch (RejectedExecutionException expected) {
            assertEquals(1, queue.retainedRequests());
        }
        worker.drain();
        Disk disk = new Disk();
        queue.save(large.checkpoint(), disk);
        assertEquals(bytes, queue.retainedSnapshotBytes());
        assertEquals(1, queue.retainedRequests());
        try {
            queue.submit(() -> null);
            fail();
        } catch (RejectedExecutionException expected) {
            assertEquals(1, queue.retainedRequests());
        }
        worker.drain();
        assertEquals("Longer document name", disk.load("large").name);
        queue.submit(() -> null);
        worker.drain();
        assertEquals(0, queue.retainedRequests());
    }

    @Test
    public void metadataMutationFenceSeesEarlierCheckpointBeforeLaterCoalescing() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession editor = editor("a", "Original");
        rename(editor, "First checkpoint");
        CompletableFuture<Void> first = queue.save(editor.checkpoint(), disk);
        CompletableFuture<Void> rename =
                queue.submit(
                        () -> {
                            assertEquals("First checkpoint", disk.load("a").name);
                            Project stored = disk.load("a");
                            stored.name = "Repository rename";
                            disk.save(stored);
                            return null;
                        });
        rename(editor, "Latest checkpoint");
        queue.save(editor.checkpoint(), disk);
        worker.drain();
        first.join();
        rename.join();
        assertEquals(
                Arrays.asList("a:First checkpoint", "a:Repository rename", "a:Latest checkpoint"),
                disk.writes);
    }

    @Test
    public void twoSupportedSnapshotsHaveExclusiveNavigationPathAfterDrain() {
        ManualExecutor worker = new ManualExecutor();
        EditorSession source = editor("source", "Source"), target = editor("target", "Target");
        long sourceBytes = source.checkpoint().estimatedBytes(),
                targetBytes = target.checkpoint().estimatedBytes();
        long single = Math.max(sourceBytes, targetBytes);
        DocumentPersistence queue =
                new DocumentPersistence(worker, 3, single - 1, single, 2 * single);
        Disk disk = new Disk();
        queue.submit(() -> null);
        try {
            queue.barrier(
                    source.checkpoint(), disk, targetBytes, () -> target.checkpoint().project());
            fail();
        } catch (RejectedExecutionException expected) {
            assertEquals(1, queue.retainedRequests());
        }
        worker.drain();
        CompletableFuture<Project> navigation =
                queue.barrier(
                        source.checkpoint(),
                        disk,
                        targetBytes,
                        () -> target.checkpoint().project());
        assertEquals(sourceBytes + targetBytes, queue.retainedSnapshotBytes());
        worker.drain();
        assertEquals("Target", navigation.join().name);
        assertEquals("Source", disk.load("source").name);
    }

    @Test
    public void deleteFenceDoesNotDiscardCheckpointThatPrecedesDeletion() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession editor = editor("a", "Original");
        rename(editor, "Before delete");
        CompletableFuture<Void> first = queue.save(editor.checkpoint(), disk);
        queue.submit(
                () -> {
                    assertEquals("Before delete", disk.load("a").name);
                    disk.contents.remove("a");
                    queue.invalidate("a");
                    return null;
                });
        rename(editor, "After delete");
        CompletableFuture<Void> later = queue.save(editor.checkpoint(), disk);
        worker.drain();
        first.join();
        assertTrue(failure(later) instanceof IOException);
        assertFalse(disk.contents.containsKey("a"));
    }

    @Test
    public void targetNavigationReadFenceObservesItsEarlierSavedTargetState() {
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        EditorSession a = editor("a", "A"), b = editor("b", "B");
        rename(a, "Target before navigation");
        CompletableFuture<Void> first = queue.save(a.checkpoint(), disk);
        CompletableFuture<Project> navigation =
                queue.barrier(b.checkpoint(), disk, 0, () -> disk.load("a"));
        rename(a, "Target after navigation");
        queue.save(a.checkpoint(), disk);
        worker.drain();
        first.join();
        assertEquals("Target before navigation", navigation.join().name);
        assertEquals("Target after navigation", disk.load("a").name);
    }

    @Test
    public void nearLimitSaveDoesNotDiscardCurrentStateOrExistingUndoRedo() {
        Project project = Project.blank("Near codec limit with history");
        String text = "A".repeat(4000);
        for (int i = 0; i < 2040; i++) {
            Label label = new Label();
            label.text = text;
            project.labels.add(label);
        }
        EditorSession editor = new EditorSession(Project.blank("Initial small board"));
        editor.edit(
                "Create near-limit content",
                p -> {
                    p.name = "Changed large board";
                    p.labels.addAll(project.labels);
                });
        assertTrue(editor.canUndo());
        int history = editor.historySize();
        long retained = editor.estimatedRetainedBytes();
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        queue.save(editor.checkpoint(), disk);
        worker.drain();
        assertFalse(editor.isDirty());
        assertEquals(history, editor.historySize());
        assertEquals(retained, editor.estimatedRetainedBytes());
        assertTrue(editor.canUndo());
        assertTrue(editor.undo());
        assertTrue(editor.isDirty());
        assertEquals(0, editor.project().labels.size());
        assertTrue(editor.redo());
        assertFalse(editor.isDirty());
        assertEquals("Changed large board", editor.project().name);
    }

    @Test
    public void nearEightMibDocumentWithClearedHistorySavesThroughProductionBudget() {
        Project project = Project.blank("Near persistence limit");
        Track track = new Track();
        for (int i = 0; i < ProjectValidator.MAX_POINTS; i++) track.points.add(new Point(1, 1));
        project.tracks.add(track);
        String text = "A".repeat(4000);
        long base =
                ProjectCodec.encode(project)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)
                        .length;
        Label sample = new Label();
        sample.text = text;
        project.labels.add(sample);
        long item =
                ProjectCodec.encode(project)
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8)
                                .length
                        - base
                        + 1;
        project.labels.clear();
        int count = (int) ((ProjectContent.MAX_SERIALIZED_BYTES - base - 5000) / item);
        for (int i = 0; i < count; i++) {
            Label label = new Label();
            label.text = text;
            project.labels.add(label);
        }
        long encoded =
                ProjectCodec.encode(project)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)
                        .length;
        assertTrue(encoded > ProjectContent.MAX_SERIALIZED_BYTES - 12000);
        EditorSession editor = new EditorSession(project);
        System.out.println(
                "nearLimitGeometry encoded="
                        + encoded
                        + " snapshotEstimate="
                        + editor.checkpoint().estimatedBytes());
        assertTrue(editor.checkpoint().estimatedBytes() > EditorSession.HISTORY_BUDGET_BYTES / 2);
        rename(editor, "Edited near persistence limit");
        assertEquals(0, editor.historySize());
        ManualExecutor worker = new ManualExecutor();
        DocumentPersistence queue = new DocumentPersistence(worker);
        Disk disk = new Disk();
        queue.save(editor.checkpoint(), disk);
        worker.drain();
        assertFalse(editor.isDirty());
        assertEquals("Edited near persistence limit", disk.load(project.id).name);
        assertEquals(
                ProjectValidator.MAX_POINTS, disk.load(project.id).tracks.get(0).points.size());
        assertEquals(0, queue.retainedRequests());
        assertEquals(0, queue.retainedSnapshotBytes());
    }
}
