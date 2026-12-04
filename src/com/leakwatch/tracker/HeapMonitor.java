package com.leakwatch.tracker;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Interfaces with JVM management MXBeans ({@link MemoryMXBean},
 * {@link GarbageCollectorMXBean}, {@link MemoryPoolMXBean}) to capture
 * heap state snapshots and observe Garbage Collection activity.
 */
public final class HeapMonitor {

    private final MemoryMXBean memoryMXBean;
    private final List<GarbageCollectorMXBean> gcBeans;
    private final List<MemoryPoolMXBean> memoryPools;

    public HeapMonitor() {
        this.memoryMXBean = ManagementFactory.getMemoryMXBean();
        this.gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
        this.memoryPools = ManagementFactory.getMemoryPoolMXBeans();
    }

    /**
     * Captures a point-in-time snapshot of JVM heap usage, GC counts, and memory pools.
     *
     * @return immutable {@link HeapSnapshot}
     */
    public HeapSnapshot captureSnapshot() {
        MemoryUsage heap = memoryMXBean.getHeapMemoryUsage();
        long used = heap.getUsed();
        long committed = heap.getCommitted();
        long max = heap.getMax() > 0 ? heap.getMax() : committed;
        double usagePercent = max > 0 ? (used * 100.0) / max : 0.0;

        long totalGcCount = 0L;
        long totalGcTimeMs = 0L;
        for (GarbageCollectorMXBean gc : gcBeans) {
            long count = gc.getCollectionCount();
            long time = gc.getCollectionTime();
            if (count > 0) {
                totalGcCount += count;
            }
            if (time > 0) {
                totalGcTimeMs += time;
            }
        }

        Map<String, Long> poolUsedBytes = new LinkedHashMap<>();
        for (MemoryPoolMXBean pool : memoryPools) {
            if (pool.getType() == MemoryType.HEAP) {
                MemoryUsage usage = pool.getUsage();
                if (usage != null) {
                    poolUsedBytes.put(pool.getName(), usage.getUsed());
                }
            }
        }

        return new HeapSnapshot(
                System.currentTimeMillis(),
                used,
                committed,
                max,
                usagePercent,
                totalGcCount,
                totalGcTimeMs,
                Collections.unmodifiableMap(poolUsedBytes)
        );
    }

    /**
     * Requests a diagnostic Garbage Collection cycle and gives the JVM a brief
     * moment to enqueue cleared references.
     */
    public void requestDiagnosticGc() {
        System.gc();
        try {
            Thread.sleep(60L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Immutable point-in-time JVM heap and GC metrics snapshot.
     */
    public static final class HeapSnapshot {
        private final long timestampMillis;
        private final long heapUsedBytes;
        private final long heapCommittedBytes;
        private final long heapMaxBytes;
        private final double heapUsagePercent;
        private final long totalGcCount;
        private final long totalGcTimeMillis;
        private final Map<String, Long> heapPoolUsedBytes;

        public HeapSnapshot(
                long timestampMillis,
                long heapUsedBytes,
                long heapCommittedBytes,
                long heapMaxBytes,
                double heapUsagePercent,
                long totalGcCount,
                long totalGcTimeMillis,
                Map<String, Long> heapPoolUsedBytes) {
            this.timestampMillis = timestampMillis;
            this.heapUsedBytes = heapUsedBytes;
            this.heapCommittedBytes = heapCommittedBytes;
            this.heapMaxBytes = heapMaxBytes;
            this.heapUsagePercent = heapUsagePercent;
            this.totalGcCount = totalGcCount;
            this.totalGcTimeMillis = totalGcTimeMillis;
            this.heapPoolUsedBytes = heapPoolUsedBytes;
        }

        public long getTimestampMillis() {
            return timestampMillis;
        }

        public long getHeapUsedBytes() {
            return heapUsedBytes;
        }

        public long getHeapCommittedBytes() {
            return heapCommittedBytes;
        }

        public long getHeapMaxBytes() {
            return heapMaxBytes;
        }

        public double getHeapUsagePercent() {
            return heapUsagePercent;
        }

        public long getTotalGcCount() {
            return totalGcCount;
        }

        public long getTotalGcTimeMillis() {
            return totalGcTimeMillis;
        }

        public Map<String, Long> getHeapPoolUsedBytes() {
            return heapPoolUsedBytes;
        }
    }
}
