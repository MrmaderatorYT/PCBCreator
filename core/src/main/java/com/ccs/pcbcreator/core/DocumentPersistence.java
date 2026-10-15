package com.ccs.pcbcreator.core;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * One bounded process storage ordering, independent of Activity and external provider lifetimes.
 * Only a pending checkpoint from the same editor owner may coalesce. Navigation barriers and other
 * repository operations remain ordered and cannot be cancelled by later checkpoints.
 */
public final class DocumentPersistence {
    public static final int MAX_REQUESTS = 32;
    public static final long MAX_SNAPSHOT_BYTES = 64L * 1024 * 1024;

    /** A sole supported document remains savable even when its conservative estimate is large. */
    public static final long MAX_SINGLE_SNAPSHOT_BYTES = 64L * ProjectContent.MAX_SERIALIZED_BYTES;

    public static final long MAX_NAVIGATION_SNAPSHOT_BYTES = 2 * MAX_SINGLE_SNAPSHOT_BYTES;

    @FunctionalInterface
    public interface Saver {
        void save(Project project) throws Exception;
    }

    /** Expected completion for a checkpoint replaced by a newer state of the same owner. */
    public static final class Superseded extends CancellationException {
        private Superseded() {
            super("A newer checkpoint replaced this pending state");
        }
    }

    private static final class Request<T> {
        Callable<T> work;
        EditorSession.SavePoint point;
        final boolean barrier;
        final long bytes;
        final CompletableFuture<T> result = new CompletableFuture<>();

        Request(Callable<T> work, EditorSession.SavePoint point, boolean barrier, long bytes) {
            this.work = work;
            this.point = point;
            this.barrier = barrier;
            this.bytes = bytes;
        }
    }

    private final Object lock = new Object();
    private final Executor worker;
    private final int requestLimit;
    private final long byteLimit;
    private final long singleLimit;
    private final long navigationLimit;
    private final Deque<Request<?>> pending = new ArrayDeque<>();
    private final Map<Object, String> owners = new WeakHashMap<>();
    private final Map<Object, Boolean> revoked = new WeakHashMap<>();
    private Request<?> active;
    private long retainedBytes;
    private boolean pumping;

    public DocumentPersistence(Executor worker) {
        this(
                worker,
                MAX_REQUESTS,
                MAX_SNAPSHOT_BYTES,
                MAX_SINGLE_SNAPSHOT_BYTES,
                MAX_NAVIGATION_SNAPSHOT_BYTES);
    }

    /** Explicit limits also allow deterministic small-budget verification without large boards. */
    public DocumentPersistence(Executor worker, int requestLimit, long byteLimit) {
        this(worker, requestLimit, byteLimit, byteLimit);
    }

    /** Above the ordinary budget, one exclusive request may reserve the single-document budget. */
    public DocumentPersistence(
            Executor worker, int requestLimit, long byteLimit, long singleLimit) {
        this(worker, requestLimit, byteLimit, singleLimit, singleLimit);
    }

    public DocumentPersistence(
            Executor worker,
            int requestLimit,
            long byteLimit,
            long singleLimit,
            long navigationLimit) {
        this.worker = Objects.requireNonNull(worker, "worker");
        if (requestLimit < 1
                || byteLimit < 1
                || singleLimit < byteLimit
                || navigationLimit < singleLimit)
            throw new IllegalArgumentException("Invalid storage limits");
        this.requestLimit = requestLimit;
        this.byteLimit = byteLimit;
        this.singleLimit = singleLimit;
        this.navigationLimit = navigationLimit;
    }

    public void register(EditorSession.SavePoint point) {
        Objects.requireNonNull(point, "point");
        synchronized (lock) {
            owners.put(point.ownerIdentity(), point.documentId());
        }
    }

    /** Call only after a successful ordered delete; live old owners cannot recreate the file. */
    public void invalidate(String documentId) {
        synchronized (lock) {
            for (Map.Entry<Object, String> owner : owners.entrySet())
                if (documentId.equals(owner.getValue())) revoked.put(owner.getKey(), Boolean.TRUE);
        }
    }

    public <T> CompletableFuture<T> submit(Callable<T> operation) {
        return enqueue(
                new Request<>(Objects.requireNonNull(operation, "operation"), null, true, 0));
    }

    public CompletableFuture<Void> save(EditorSession.SavePoint point, Saver saver) {
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(saver, "saver");
        return enqueue(
                new Request<>(
                        () -> {
                            requireLive(point);
                            saver.save(point.project());
                            point.committed();
                            return null;
                        },
                        point,
                        false,
                        point.estimatedBytes()));
    }

    /** Target reads/mutations run after the source commit in the same storage request. */
    public <T> CompletableFuture<T> barrier(
            EditorSession.SavePoint point, Saver saver, long targetBytes, Callable<T> target) {
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(saver, "saver");
        Objects.requireNonNull(target, "target");
        if (targetBytes < 0 || targetBytes > Long.MAX_VALUE - point.estimatedBytes())
            throw new IllegalArgumentException("Invalid navigation snapshot budget");
        return enqueue(
                new Request<>(
                        () -> {
                            requireLive(point);
                            saver.save(point.project());
                            point.committed();
                            return target.call();
                        },
                        point,
                        true,
                        point.estimatedBytes() + targetBytes));
    }

    public int retainedRequests() {
        synchronized (lock) {
            return pending.size() + (active == null ? 0 : 1);
        }
    }

    public long retainedSnapshotBytes() {
        synchronized (lock) {
            return retainedBytes;
        }
    }

    private void requireLive(EditorSession.SavePoint point) throws IOException {
        synchronized (lock) {
            if (revoked.containsKey(point.ownerIdentity()))
                throw new IOException(
                        "This project was deleted; save a new copy to preserve edits");
        }
    }

    private <T> CompletableFuture<T> enqueue(Request<T> request) {
        Request<?> replaced = null;
        boolean launch = false;
        synchronized (lock) {
            if (request.point != null) {
                for (java.util.Iterator<Request<?>> it = pending.descendingIterator();
                        it.hasNext(); ) {
                    Request<?> candidate = it.next();
                    if (candidate.barrier) break;
                    if (!candidate.barrier
                            && candidate.point != null
                            && candidate.point.ownerIdentity() == request.point.ownerIdentity()) {
                        replaced = candidate;
                        break;
                    }
                }
            }
            int count = pending.size() + (active == null ? 0 : 1) + (replaced == null ? 1 : 0);
            long bytes = retainedBytes - (replaced == null ? 0 : replaced.bytes);
            boolean ordinaryBudget = bytes <= byteLimit && request.bytes <= byteLimit - bytes;
            long exclusiveLimit =
                    request.point != null && request.barrier ? navigationLimit : singleLimit;
            boolean exclusiveBudget = count == 1 && bytes == 0 && request.bytes <= exclusiveLimit;
            if (count > requestLimit || (!ordinaryBudget && !exclusiveBudget))
                throw new RejectedExecutionException(
                        "Local storage is busy; retry after pending saves finish");
            if (request.point != null)
                owners.put(request.point.ownerIdentity(), request.point.documentId());
            if (replaced != null) {
                pending.remove(replaced);
                retainedBytes -= replaced.bytes;
                replaced.work = null;
                replaced.point = null;
            }
            pending.addLast(request);
            retainedBytes += request.bytes;
            if (!pumping) {
                pumping = true;
                launch = true;
            }
        }
        if (replaced != null) replaced.result.completeExceptionally(new Superseded());
        if (launch) {
            try {
                worker.execute(this::pump);
            } catch (RuntimeException failure) {
                failPending(failure);
            }
        }
        return request.result;
    }

    private void pump() {
        while (true) {
            Request<?> request;
            synchronized (lock) {
                request = pending.pollFirst();
                if (request == null) {
                    pumping = false;
                    return;
                }
                active = request;
            }
            run(request);
        }
    }

    private <T> void run(Request<T> request) {
        T value = null;
        Throwable failure = null;
        try {
            value = request.work.call();
        } catch (Throwable problem) {
            failure = problem;
        }
        synchronized (lock) {
            retainedBytes -= request.bytes;
            active = null;
            request.work = null;
            request.point = null;
        }
        // Release capacity before observers enqueue the next ordered operation.
        if (failure == null) request.result.complete(value);
        else request.result.completeExceptionally(failure);
    }

    private void failPending(RuntimeException failure) {
        Deque<Request<?>> failed;
        synchronized (lock) {
            failed = new ArrayDeque<>(pending);
            pending.clear();
            retainedBytes = 0;
            pumping = false;
            for (Request<?> request : failed) {
                request.work = null;
                request.point = null;
            }
        }
        for (Request<?> request : failed) request.result.completeExceptionally(failure);
    }
}
