package com.leakwatch.demo;

import com.leakwatch.config.LeakWatchConfig;
import com.leakwatch.config.LeakWatchLogger;
import com.leakwatch.tracker.AllocationTracker;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in simulated workload that demonstrates three distinct allocation behaviors:
 * <ol>
 *   <li><b>NormalRequestBuffer</b>: Short-lived objects that go out of scope and are cleanly reclaimed by GC.</li>
 *   <li><b>UnboundedCacheEntry</b>: A simulated cache leak where entries are added to a static map without eviction.</li>
 *   <li><b>LingeringSessionListener</b>: A simulated listener/registry leak where callbacks remain strongly referenced.</li>
 * </ol>
 */
public final class SimulatedWorkload {

    /** Simulated unbounded cache (intentional leak pattern 1: no eviction). */
    private final Map<String, UnboundedCacheEntry> leakyCache = new HashMap<>();

    /** Simulated listener registry (intentional leak pattern 2: never unregistered). */
    private final List<LingeringSessionListener> listenerRegistry = new ArrayList<>();

    private final LeakWatchConfig config;
    private final LeakWatchLogger logger;
    private final AllocationTracker tracker;

    public SimulatedWorkload(
            LeakWatchConfig config,
            LeakWatchLogger logger,
            AllocationTracker tracker) {
        this.config = config;
        this.logger = logger;
        this.tracker = tracker;

        tracker.registerCollection("SimulatedWorkload.leakyCache", leakyCache);
        tracker.registerCollection("SimulatedWorkload.listenerRegistry", listenerRegistry);
    }

    /**
     * Executes {@code config.getDemoCycles()} workload iterations, allocating both
     * normal short-lived objects and leaking objects, while triggering periodic GC.
     */
    public void run() {
        leakyCache.clear();
        listenerRegistry.clear();
        int cycles = config.getDemoCycles();
        logger.info("SimulatedWorkload", "Starting simulated workload for " + cycles + " cycles...");

        for (int cycle = 1; cycle <= cycles; cycle++) {
            // 1. Normal short-lived objects (eligible for immediate GC after method returns)
            allocateShortLivedBatch(cycle, 12);

            // 2. Intentional Leak 1: Unbounded cache without eviction
            for (int i = 0; i < 6; i++) {
                String key = "cache-key-" + cycle + "-" + i;
                UnboundedCacheEntry entry = new UnboundedCacheEntry(key, new byte[4096]);
                leakyCache.put(key, entry);
                tracker.trackAllocation(entry, "UnboundedCache");
            }

            // 3. Intentional Leak 2: Lingering listener references never unregistered
            for (int i = 0; i < 3; i++) {
                LingeringSessionListener listener = new LingeringSessionListener("session-" + cycle + "-" + i);
                listenerRegistry.add(listener);
                tracker.trackAllocation(listener, "LingeringListener");
            }

            // Periodically request GC so normal objects are collected while leaked ones survive
            if (cycle % 2 == 0) {
                System.gc();
            }

            tracker.refreshLifecycleState();
            logger.info("SimulatedWorkload", String.format(
                    "Cycle %d/%d complete | tracked=%d | collected=%d | leakyCache=%d | listeners=%d",
                    cycle,
                    cycles,
                    tracker.getTotalTrackedCount(),
                    tracker.getTotalCollectedCount(),
                    leakyCache.size(),
                    listenerRegistry.size()));

            try {
                Thread.sleep(Math.min(config.getSamplingIntervalMs(), 300L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.warn("SimulatedWorkload", "Workload interrupted; stopping early.");
                break;
            }
        }
    }

    public int getLeakyCacheSize() {
        return leakyCache.size();
    }

    public int getListenerRegistrySize() {
        return listenerRegistry.size();
    }

    private void allocateShortLivedBatch(int cycle, int count) {
        for (int i = 0; i < count; i++) {
            NormalRequestBuffer buf = new NormalRequestBuffer(cycle, i, new byte[2048]);
            tracker.trackAllocation(buf, "NormalRequest");
            // buf goes out of scope here and becomes eligible for GC
        }
    }

    /** Short-lived request buffer that should be garbage collected promptly. */
    public static final class NormalRequestBuffer {
        private final int cycle;
        private final int index;
        private final byte[] payload;

        NormalRequestBuffer(int cycle, int index, byte[] payload) {
            this.cycle = cycle;
            this.index = index;
            this.payload = payload;
        }

        public int getCycle() {
            return cycle;
        }

        public int getIndex() {
            return index;
        }

        public int getPayloadLength() {
            return payload.length;
        }
    }

    /** Leaked cache entry retained indefinitely in {@code leakyCache}. */
    public static final class UnboundedCacheEntry {
        private final String key;
        private final byte[] data;

        UnboundedCacheEntry(String key, byte[] data) {
            this.key = key;
            this.data = data;
        }

        public String getKey() {
            return key;
        }

        public int getDataLength() {
            return data.length;
        }
    }

    /** Leaked listener retained indefinitely in {@code listenerRegistry}. */
    public static final class LingeringSessionListener {
        private final String sessionId;
        private final byte[] context = new byte[1024];

        LingeringSessionListener(String sessionId) {
            this.sessionId = sessionId;
        }

        public String getSessionId() {
            return sessionId;
        }

        public int getContextSize() {
            return context.length;
        }
    }
}
