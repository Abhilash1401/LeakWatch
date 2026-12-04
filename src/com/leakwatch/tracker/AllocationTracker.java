package com.leakwatch.tracker;

import com.leakwatch.agent.LeakWatchAgent;
import com.leakwatch.config.LeakWatchConfig;
import com.leakwatch.config.LeakWatchLogger;

import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Core allocation and reference tracking engine for LeakWatch.
 * <p>
 * Safely tracks allocated objects using {@link java.lang.ref.WeakReference} and
 * {@link PhantomReference} + {@link ReferenceQueue}, plus a {@link WeakHashMap}
 * for auxiliary metadata, so the tracker never prevents garbage collection.
 */
public final class AllocationTracker {

    private final LeakWatchConfig config;
    private final LeakWatchLogger logger;
    private final HeapMonitor heapMonitor;

    private final ReferenceQueue<Object> referenceQueue = new ReferenceQueue<>();
    private final Map<PhantomReference<Object>, TrackedObject> phantomIndex = new ConcurrentHashMap<>();
    private final Map<Long, TrackedObject> allTracked = new ConcurrentHashMap<>();
    private final Map<Object, String> weakLabelMap = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<String, MonitoredCollection> monitoredCollections = new ConcurrentHashMap<>();

    private final AtomicLong idGenerator = new AtomicLong(0L);
    private final AtomicLong totalAllocatedBytes = new AtomicLong(0L);
    private final AtomicLong totalCollectedCount = new AtomicLong(0L);
    private volatile long lastObservedGcCount = 0L;
    private volatile boolean allocationThresholdWarned = false;

    public AllocationTracker(
            LeakWatchConfig config,
            LeakWatchLogger logger,
            HeapMonitor heapMonitor) {
        this.config = config;
        this.logger = logger;
        this.heapMonitor = heapMonitor;
        this.lastObservedGcCount = heapMonitor.captureSnapshot().getTotalGcCount();
    }

    /**
     * Records a newly created object allocation along with its stack trace and
     * estimated memory footprint.
     *
     * @param obj   the allocated object (if {@code null}, tracking is skipped)
     * @param label optional logical label for diagnostics
     * @return the {@link TrackedObject} handle, or {@code null} if {@code obj} was {@code null}
     */
    public TrackedObject trackAllocation(Object obj, String label) {
        if (obj == null) {
            return null;
        }
        try {
            drainReferenceQueue();

            long id = idGenerator.incrementAndGet();
            long estimatedBytes = estimateObjectSize(obj);
            String stackTrace = StackTraceCapture.capture(config.getMaxStackDepth());
            long currentGc = heapMonitor.captureSnapshot().getTotalGcCount();

            TrackedObject tracked = new TrackedObject(
                    id,
                    obj,
                    estimatedBytes,
                    stackTrace,
                    currentGc,
                    referenceQueue
            );

            phantomIndex.put(tracked.getPhantomRef(), tracked);
            allTracked.put(id, tracked);
            if (label != null && !label.isBlank()) {
                weakLabelMap.put(obj, label);
            }

            long cumulative = totalAllocatedBytes.addAndGet(estimatedBytes);
            if (!allocationThresholdWarned && cumulative >= config.getAllocationThresholdBytes()) {
                allocationThresholdWarned = true;
                logger.warn("AllocationTracker",
                        String.format("Cumulative tracked allocation exceeded threshold: %.2f MB (limit: %.2f MB)",
                                cumulative / (1024.0 * 1024.0),
                                config.getAllocationThresholdBytes() / (1024.0 * 1024.0)));
            }

            return tracked;
        } catch (Throwable t) {
            logger.error("AllocationTracker", "Error tracking allocation safely ignored", t);
            return null;
        }
    }

    /**
     * Registers a {@link Collection} or {@link Map} for growth-trend inspection
     * without retaining a strong reference to it.
     *
     * @param name       logical name of the collection/cache
     * @param collection collection or map instance
     */
    public void registerCollection(String name, Object collection) {
        if (name == null || collection == null) {
            return;
        }
        monitoredCollections.put(name, new MonitoredCollection(name, collection));
    }

    /**
     * Drains the {@link ReferenceQueue} and updates GC survival counters for all
     * surviving objects whenever the JVM GC count has advanced.
     */
    public void refreshLifecycleState() {
        drainReferenceQueue();

        HeapMonitor.HeapSnapshot snapshot = heapMonitor.captureSnapshot();
        long currentGcCount = snapshot.getTotalGcCount();
        long gcDelta = currentGcCount - lastObservedGcCount;
        if (gcDelta > 0) {
            lastObservedGcCount = currentGcCount;
            int deltaInt = (int) Math.min(gcDelta, Integer.MAX_VALUE);
            for (TrackedObject obj : allTracked.values()) {
                if (obj.isAlive()) {
                    obj.incrementGcCyclesSurvived(deltaInt);
                }
            }
        }
    }

    /**
     * Processes all enqueued {@link PhantomReference} notifications from the JVM GC.
     *
     * @return number of newly reclaimed objects processed in this drain
     */
    public int drainReferenceQueue() {
        int reclaimed = 0;
        Reference<?> ref;
        while ((ref = referenceQueue.poll()) != null) {
            if (ref instanceof PhantomReference<?>) {
                TrackedObject tracked = phantomIndex.remove(ref);
                if (tracked != null) {
                    tracked.markCollected();
                    totalCollectedCount.incrementAndGet();
                    reclaimed++;
                }
            }
            ref.clear();
        }
        return reclaimed;
    }

    /**
     * Estimates object size in bytes using {@link LeakWatchAgent} if attached,
     * otherwise using pure-Java heuristics for arrays, strings, collections, and POJOs.
     */
    public static long estimateObjectSize(Object obj) {
        long agentSize = LeakWatchAgent.getShallowObjectSize(obj);
        if (agentSize > 0) {
            return agentSize;
        }

        Class<?> cls = obj.getClass();
        if (cls.isArray()) {
            int len = Array.getLength(obj);
            Class<?> component = cls.getComponentType();
            int elemSize = 4;
            if (component == byte.class || component == boolean.class) {
                elemSize = 1;
            } else if (component == short.class || component == char.class) {
                elemSize = 2;
            } else if (component == long.class || component == double.class) {
                elemSize = 8;
            }
            return 16L + (long) len * elemSize;
        }
        if (obj instanceof String s) {
            return 24L + (long) s.length() * 2L;
        }
        if (obj instanceof Collection<?> c) {
            return 32L + (long) c.size() * 16L;
        }
        if (obj instanceof Map<?, ?> m) {
            return 48L + (long) m.size() * 32L;
        }
        return 32L;
    }

    public List<TrackedObject> getAllTrackedObjects() {
        return new ArrayList<>(allTracked.values());
    }

    public List<MonitoredCollection> getMonitoredCollections() {
        return new ArrayList<>(monitoredCollections.values());
    }

    public long getTotalTrackedCount() {
        return idGenerator.get();
    }

    public long getTotalAllocatedBytes() {
        return totalAllocatedBytes.get();
    }

    public long getTotalCollectedCount() {
        return totalCollectedCount.get();
    }

    public int getWeakLabelMapSize() {
        return weakLabelMap.size();
    }

    /**
     * Weakly-referenced wrapper around a monitored {@link Collection} or {@link Map}
     * for tracking container growth over time.
     */
    public static final class MonitoredCollection {
        private final String name;
        private final java.lang.ref.WeakReference<Object> ref;
        private final int initialSize;
        private volatile int peakSize;

        MonitoredCollection(String name, Object target) {
            this.name = name;
            this.ref = new java.lang.ref.WeakReference<>(target);
            int size = measureSize(target);
            this.initialSize = size;
            this.peakSize = size;
        }

        public String getName() {
            return name;
        }

        public int getCurrentSize() {
            Object target = ref.get();
            if (target == null) {
                return -1;
            }
            int size = measureSize(target);
            if (size > peakSize) {
                peakSize = size;
            }
            return size;
        }

        public int getInitialSize() {
            return initialSize;
        }

        public int getPeakSize() {
            return peakSize;
        }

        public boolean isAlive() {
            return ref.get() != null;
        }

        private static int measureSize(Object target) {
            if (target instanceof Collection<?> c) {
                return c.size();
            }
            if (target instanceof Map<?, ?> m) {
                return m.size();
            }
            return 0;
        }
    }
}
