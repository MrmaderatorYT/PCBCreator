package com.ccs.pcbcreator.data;

import android.content.Context;

import com.ccs.pcbcreator.core.DocumentPersistence;
import com.ccs.pcbcreator.core.EditorSession;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Process storage owner. Provider streams never enter its bounded private repository lane. */
public final class ProjectStore {
    private static ProjectStore instance;
    private final File files;
    private final DocumentPersistence queue;
    private ProjectRepository repository;

    @FunctionalInterface
    public interface Operation<T> {
        T run(ProjectRepository repository) throws Exception;
    }

    public static synchronized ProjectStore get(Context context) {
        if (instance == null)
            instance =
                    new ProjectStore(
                            context.getApplicationContext().getFilesDir(),
                            Executors.newSingleThreadExecutor(
                                    r -> {
                                        Thread thread = new Thread(r, "pcb-project-storage");
                                        thread.setDaemon(true);
                                        return thread;
                                    }));
        return instance;
    }

    ProjectStore(File files, Executor worker) {
        this.files = files;
        queue = new DocumentPersistence(worker);
    }

    /** Used only inside ordered jobs; direct repository callers retain the same process lock. */
    public ProjectRepository repository() throws IOException {
        if (repository == null) repository = new ProjectRepository(files);
        return repository;
    }

    public void register(EditorSession session) {
        queue.register(session.checkpoint());
    }

    public CompletableFuture<Void> save(EditorSession.SavePoint point) {
        return queue.save(point, project -> repository().save(project));
    }

    public <T> CompletableFuture<T> submit(Operation<T> operation) {
        return queue.submit(() -> operation.run(repository()));
    }

    public <T> CompletableFuture<T> barrier(
            EditorSession.SavePoint source, long targetBytes, Operation<T> operation) {
        return queue.barrier(
                source,
                project -> repository().save(project),
                targetBytes,
                () -> operation.run(repository()));
    }

    /** Delete invalidates only after the actual atomic repository versions are removed. */
    public CompletableFuture<Void> delete(String id) {
        return queue.submit(
                () -> {
                    repository().delete(id);
                    queue.invalidate(id);
                    return null;
                });
    }

    /** A current-project delete occurs inside its source-save/navigation barrier. */
    public void deleted(String id) {
        queue.invalidate(id);
    }

    public int retainedRequests() {
        return queue.retainedRequests();
    }

    public long retainedSnapshotBytes() {
        return queue.retainedSnapshotBytes();
    }
}
