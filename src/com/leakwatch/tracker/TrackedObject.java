package com.leakwatch.tracker;

import java.lang.ref.PhantomReference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Metadata and non-retaining reference wrapper for a tracked object allocation.
 * <p>
 * Uses both a {@link WeakReference} (to probe whether the object is still strongly
 * reachable) and a {@link PhantomReference} registered with a {@link ReferenceQueue}
 * (to receive reliable notification once the GC reclaims the object). Neither reference
 * prevents garbage collection, ensuring LeakWatch itself never causes memory leaks.
 */
public final class TrackedObject {

    private final long allocationId;
    private final String className;
    private final long creationTimeMillis;
    private final long estimatedBytes;
    private final String allocationSite;
    private final String stackTrace;
    private final long initialGcCount;

    private final WeakReference<Object> weakRef;
    private final PhantomReference<Object> phantomRef;

    private final AtomicInteger gcCyclesSurvived = new AtomicInteger(0);
    private volatile boolean collected = false;
    private volatile long collectionTimeMillis = -1L;

    public TrackedObject(
            long allocationId,
            Object target,
            long estimatedBytes,
            String stackTrace,
            long initialGcCount,
            ReferenceQueue<Object> referenceQueue) {
        this.allocationId = allocationId;
        this.className = target.getClass().getName();
        this.creationTimeMillis = System.currentTimeMillis();
        this.estimatedBytes = estimatedBytes;
        this.stackTrace = stackTrace;
        this.allocationSite = extractTopFrame(stackTrace);
        this.initialGcCount = initialGcCount;
        this.weakRef = new WeakReference<>(target);
        this.phantomRef = new PhantomReference<>(target, referenceQueue);
    }

    private static String extractTopFrame(String stackTrace) {
        if (stackTrace == null || stackTrace.isBlank()) {
            return "<unknown>";
        }
        int nl = stackTrace.indexOf('\n');
        return nl > 0 ? stackTrace.substring(0, nl) : stackTrace;
    }

    public long getAllocationId() {
        return allocationId;
    }

    public String getClassName() {
        return className;
    }

    public long getCreationTimeMillis() {
        return creationTimeMillis;
    }

    public long getEstimatedBytes() {
        return estimatedBytes;
    }

    public String getAllocationSite() {
        return allocationSite;
    }

    public String getStackTrace() {
        return stackTrace;
    }

    public long getInitialGcCount() {
        return initialGcCount;
    }

    public PhantomReference<Object> getPhantomRef() {
        return phantomRef;
    }

    public int getGcCyclesSurvived() {
        return gcCyclesSurvived.get();
    }

    public void incrementGcCyclesSurvived(int delta) {
        if (!collected && delta > 0) {
            gcCyclesSurvived.addAndGet(delta);
        }
    }

    /**
     * Checks whether the tracked object is still alive (not yet cleared by GC).
     *
     * @return {@code true} if the object has not been marked collected and its weak reference is non-null
     */
    public boolean isAlive() {
        if (collected) {
            return false;
        }
        if (weakRef.get() == null) {
            markCollected();
            return false;
        }
        return true;
    }

    public boolean isCollected() {
        return collected;
    }

    public void markCollected() {
        if (!this.collected) {
            this.collected = true;
            this.collectionTimeMillis = System.currentTimeMillis();
        }
    }

    /**
     * @return age in milliseconds from creation until now (if alive) or until collection
     */
    public long getAgeMillis() {
        long end = collected && collectionTimeMillis > 0
                ? collectionTimeMillis
                : System.currentTimeMillis();
        return Math.max(0L, end - creationTimeMillis);
    }

    public long getCollectionTimeMillis() {
        return collectionTimeMillis;
    }
}
